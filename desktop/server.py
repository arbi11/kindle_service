from __future__ import annotations

from datetime import datetime, timedelta, timezone
from http import cookies
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
import json
import mimetypes
import os
from pathlib import Path
import re
import secrets as random_secrets
import subprocess
import sys
import threading
from urllib.parse import parse_qs, urlparse
from zoneinfo import ZoneInfo

from . import __version__
from .content import render_newsletter
from .demo import seed
from .engine import Engine
from .medium import freedium_address
from .publications import publication_values
from .knowledge import load as load_knowledge, graph as knowledge_graph, PILOT_FILE
from .secrets import Secrets, NAMES
from .store import DEFAULTS, Store, now, private_write, uid
from .meeting_inputs import MAX_PDF, MAX_RECORDING, MAX_CHAT_PAGE, AUDIO_SUFFIXES

ASSETS = Path(__file__).resolve().parent / "ui"


def validate_settings(values):
    result = {}
    for key, value in values.items():
        if key not in DEFAULTS or key.startswith("last_schedule_"):
            continue
        default = DEFAULTS[key]
        if isinstance(default, bool):
            if not isinstance(value, bool):
                raise ValueError(f"{key} must be on or off")
        elif isinstance(default, int):
            if type(value) is not int:
                raise ValueError(f"{key} must be a whole number")
        elif isinstance(default, str):
            if not isinstance(value, str) or len(value) > 6000:
                raise ValueError(f"Invalid value for {key}")
            value = value.strip()
        if key == "provider" and value not in ("openai", "openrouter"):
            raise ValueError("Choose OpenAI or OpenRouter")
        if key == "model" and (not value or len(value) > 200 or "\n" in value):
            raise ValueError("Enter a valid model ID")
        bounds = {"summary_words": (150, 2000), "reading_minutes": (5, 180), "lookback_days": (1, 30),
                  "max_items_per_run": (1, 20), "audio_minutes_per_video": (1, 60), "smtp_port": (1, 65535), "reader_size": (16, 28)}
        if key in bounds and not bounds[key][0] <= value <= bounds[key][1]:
            raise ValueError(f"{key.replace('_', ' ')} must be between {bounds[key][0]} and {bounds[key][1]}")
        if key == "timezone":
            try:
                ZoneInfo(value)
            except Exception:
                raise ValueError("Use a timezone such as Asia/Kolkata or Europe/London")
        if key == "reader_theme" and value not in ("light", "sepia", "dark"):
            raise ValueError("Choose a reader theme")
        if key == "delivery_times":
            if not isinstance(value, list) or not 1 <= len(value) <= 4 or any(not isinstance(t, str) or not re.fullmatch(r"(?:[01]\d|2[0-3]):[0-5]\d", t) for t in value):
                raise ValueError("Choose one to four delivery times in HH:MM format")
            value = sorted(set(value))
        if key in ("email_to", "kindle_to", "smtp_sender", "smtp_username") and value:
            addresses = re.split(r"[,;\n]", value) if key.endswith("_to") else [value]
            for address in addresses:
                if not re.fullmatch(r"[^\s<>@,;]+@[^\s<>@,;]+\.[^\s<>@,;]+", address.strip()):
                    raise ValueError("Enter a valid email address")
            value = ", ".join(a.strip() for a in addresses)
        if key == "smtp_host" and ("/" in value or re.search(r"\s", value) or len(value) > 253):
            raise ValueError("Enter the mail server hostname, such as smtp.gmail.com")
        result[key] = value
    return result


class Application:
    def __init__(self, root, *, port=0, use_keyring=True, scheduler=True, seed_samples=True):
        self.store = Store(Path(root))
        self.secrets = Secrets(self.store.root, use_keyring=use_keyring)
        if seed_samples:
            seed(self.store)
        self.engine = Engine(self.store, self.secrets)
        self.token = random_secrets.token_urlsafe(32)
        self.http = ThreadingHTTPServer(("127.0.0.1", port), Handler)
        self.http.daemon_threads = True
        self.http.app = self
        self.port = self.http.server_address[1]
        self.origin = f"http://127.0.0.1:{self.port}"
        self.url = self.origin + "/?session=" + self.token
        self.thread = threading.Thread(target=self.http.serve_forever, daemon=True, name="local-reader")
        self.thread.start()
        private_write(self.store.root / "runtime.json", json.dumps({"pid": os.getpid(), "port": self.port, "token": self.token}))
        if scheduler:
            threading.Thread(target=self.engine.scheduler, daemon=True, name="edition-scheduler").start()

    def bootstrap(self):
        settings = self.store.settings()
        sources, editions = self.store.sources(), self.store.editions()
        stats = self.store.query("""SELECT COUNT(*) AS total,COALESCE(SUM(is_read=0),0) AS unread,
             COALESCE(SUM(starred),0) AS saved,COALESCE(SUM(words),0) AS words FROM items
             WHERE is_sample=CASE WHEN EXISTS(SELECT 1 FROM items WHERE is_sample=0) THEN 0 ELSE 1 END""", one=True)
        zone = ZoneInfo(settings["timezone"])
        local = datetime.now(zone)
        slots = []
        for offset in (0, 1):
            day = local.date() + timedelta(days=offset)
            for t in settings["delivery_times"]:
                h, m = map(int, t.split(":"))
                slot = datetime(day.year, day.month, day.day, h, m, tzinfo=zone)
                if slot > local:
                    slots.append(slot)
        legacy = (Path.home() / ".config/raindrop-kindle/config.toml").exists()
        return {"version": __version__, "settings": settings, "secrets": self.secrets.status(),
                "catalogue": self.engine.catalogue.public(sources),
                "sources": sources, "editions": editions, "stats": stats,
                "reading_connections": self.store.connection_counts(),
                "jobs": self.store.query("SELECT * FROM jobs ORDER BY created_at DESC LIMIT 8"),
                "deliveries": self.store.query("SELECT d.*,e.title AS edition_title FROM deliveries d LEFT JOIN editions e ON e.id=d.edition_id ORDER BY d.created_at DESC LIMIT 30"),
                "next_run": min(slots).isoformat() if slots and settings["schedule_enabled"] else None,
                "legacy_available": legacy, "data_directory": str(self.store.root),
                "autostart": sys.platform.startswith('linux') and self.autostart_path().exists(),
                "autostart_supported": sys.platform.startswith('linux'),
                "knowledge_available": (self.store.root / PILOT_FILE).is_file()}

    def autostart_path(self):
        return Path(os.environ.get("XDG_CONFIG_HOME", Path.home() / ".config")) / "autostart/daily-edition.desktop"

    def set_autostart(self, enabled):
        path = self.autostart_path()
        if not enabled:
            path.unlink(missing_ok=True)
            return
        if not sys.platform.startswith("linux"):
            raise ValueError("Launch at login is currently available in the Linux desktop build")
        args = [sys.executable] if getattr(sys, "frozen", False) else [sys.executable, str(Path(__file__).resolve().parent.parent / "daily_edition.py")]
        args += ["--background", "--data-dir", str(self.store.root)]
        command = " ".join('"' + a.replace("\\", "\\\\").replace('"', '\\"').replace("`", "\\`").replace("$", "\\$") + '"' for a in args)
        private_write(path, f"[Desktop Entry]\nType=Application\nName=Quib27\nExec={command}\nTerminal=false\nX-GNOME-Autostart-enabled=true\n")

    def close(self):
        self.engine.close()
        self.http.shutdown()
        self.http.server_close()
        runtime = self.store.root / "runtime.json"
        try:
            if runtime.exists() and json.loads(runtime.read_text()).get("pid") == os.getpid():
                runtime.unlink()
        except OSError:
            pass


class Handler(BaseHTTPRequestHandler):
    server_version = "Quib27"

    def log_message(self, *_):
        pass  # Never write session URLs, source text or credentials into request logs.

    @property
    def app(self):
        return self.server.app

    def headers_common(self, content_type, length, extra=None):
        self.send_response(200)
        self.send_header("Content-Type", content_type)
        self.send_header("Content-Length", str(length))
        self.send_header("Cache-Control", "no-store")
        self.send_header("X-Content-Type-Options", "nosniff")
        self.send_header("Referrer-Policy", "no-referrer")
        self.send_header("X-Frame-Options", "DENY")
        self.send_header("Content-Security-Policy", "default-src 'self'; script-src 'self'; style-src 'self' 'unsafe-inline'; img-src 'self' data:; connect-src 'self'; object-src 'none'; base-uri 'none'; frame-ancestors 'none'")
        for key, value in (extra or {}).items():
            self.send_header(key, value)
        self.end_headers()

    def json(self, data, status=200):
        payload = json.dumps(data, ensure_ascii=False).encode()
        if status == 200:
            self.headers_common("application/json; charset=utf-8", len(payload))
        else:
            self.send_response(status)
            self.send_header("Content-Type", "application/json")
            self.send_header("Content-Length", str(len(payload)))
            self.send_header("Cache-Control", "no-store")
            self.end_headers()
        self.wfile.write(payload)

    def authorized(self):
        if self.headers.get("Host") != f"127.0.0.1:{self.app.port}":
            return False
        jar = cookies.SimpleCookie()
        try:
            jar.load(self.headers.get("Cookie", ""))
        except cookies.CookieError:
            return False
        cookie = jar.get("edition_session")
        return bool(cookie and random_secrets.compare_digest(cookie.value, self.app.token))

    def do_GET(self):
        parsed = urlparse(self.path)
        params = parse_qs(parsed.query)
        if parsed.path == "/" and "session" in params and self.headers.get("Host") == f"127.0.0.1:{self.app.port}":
            token = params["session"][0]
            if random_secrets.compare_digest(token, self.app.token):
                self.send_response(303)
                self.send_header("Location", "/")
                self.send_header("Set-Cookie", f"edition_session={self.app.token}; HttpOnly; SameSite=Strict; Path=/")
                self.send_header("Cache-Control", "no-store")
                self.send_header("Referrer-Policy", "no-referrer")
                self.end_headers()
                return
        if not self.authorized():
            self.json({"error": "Open Quib27 from its desktop launcher to start a private session."}, 401)
            return
        try:
            path = parsed.path
            if path == "/api/bootstrap":
                self.json(self.app.bootstrap())
            elif path == "/api/connections":
                self.json({"connections": self.app.engine.catalogue.public(self.app.store.sources())})
            elif path == '/api/meeting-projects':
                self.json({'projects': self.app.engine.meetings.projects()})
            elif re.fullmatch(r'/api/meeting-projects/[a-f0-9]{32}', path):
                self.json(self.app.engine.meetings.workspace(path.rsplit('/', 1)[1]))
            elif re.fullmatch(r'/api/meeting-sessions/[a-f0-9]{32}', path):
                self.json(self.app.engine.meetings.view(path.rsplit('/', 1)[1]))
            elif re.fullmatch(r'/api/meeting-evidence/(?:ctx|seg)_[a-f0-9]{32}_\d+', path):
                self.json(self.app.engine.meetings.evidence(path.rsplit('/', 1)[1]))
            elif re.fullmatch(r'/api/meeting-evidence/seg_[a-f0-9]{32}_\d+/audio', path):
                payload = self.app.engine.meetings.audio_clip(path.split('/')[-2]).read_bytes()
                self.headers_common('audio/wav', len(payload))
                self.wfile.write(payload)
            elif path == "/api/knowledge":
                self.json(load_knowledge(self.app.store))
            elif path == "/api/knowledge/graph":
                self.json(knowledge_graph(self.app.store, connection=params.get("connection", ["all"])[0],
                          start=params.get("from", [""])[0], end=params.get("to", [""])[0]))
            elif path == "/api/items":
                limit = max(1, min(int(params.get("limit", ["200"])[0]), 500))
                offset = max(0, min(int(params.get("offset", ["0"])[0]), 2**31 - 1))
                items = self.app.store.items(params.get("q", [""])[0], params.get("kind", ["all"])[0],
                                             params.get("status", ["all"])[0], limit=limit, offset=offset)
                self.json({"items": items, "has_more": len(items) == limit, "next_offset": offset + len(items)})
            elif re.fullmatch(r"/api/items/[\w-]+", path):
                item = self.app.store.query("SELECT * FROM items WHERE id=?", (path.rsplit("/", 1)[1],), one=True)
                if not item:
                    raise ValueError("This piece could not be found")
                self.json(item)
            elif re.fullmatch(r"/api/editions/[\w-]+(?:/(?:epub|html))?", path):
                parts = path.split("/")
                edition = self.app.store.edition(parts[3])
                if len(parts) == 4:
                    self.json(edition)
                elif parts[4] == "epub":
                    payload = self.app.engine.export_epub(parts[3]).read_bytes()
                    self.headers_common("application/epub+zip", len(payload), {"Content-Disposition": 'attachment; filename="Daily-Edition.epub"'})
                    self.wfile.write(payload)
                else:
                    payload = render_newsletter(edition).encode()
                    self.headers_common("text/html; charset=utf-8", len(payload), {"Content-Disposition": 'attachment; filename="Daily-Edition.html"'})
                    self.wfile.write(payload)
            else:
                assets = {"/": "index.html", "/app.css": "app.css", "/theme.css": "theme.css", "/workspace.css": "workspace.css", "/app.js": "app.js", "/icon.svg": "icon.svg",
                          "/knowledge-graph.js": "knowledge-graph.js", "/meetings.js": "meetings.js", "/meetings.css": "meetings.css",
                          "/vendor/vis-network.min.js": "vendor/vis-network/vis-network.min.js"}
                if path not in assets:
                    self.json({"error": "Not found"}, 404)
                    return
                file = ASSETS / assets[path]
                payload = file.read_bytes()
                if path == '/':
                    theme = self.app.store.settings()['reader_theme']
                    theme = theme if theme in ('light', 'dark', 'sepia') else 'light'
                    payload = payload.replace(b'data-theme="light"', ('data-theme="' + theme + '"').encode())
                    if theme == 'dark':
                        payload = payload.replace(b'name="color-scheme" content="light"', b'name="color-scheme" content="dark"')
                media = mimetypes.guess_type(file.name)[0] or "application/octet-stream"
                self.headers_common(media + ("; charset=utf-8" if media.startswith("text/") else ""), len(payload))
                self.wfile.write(payload)
        except (ValueError, KeyError) as exc:
            self.json({"error": self.app.secrets.redact(exc)}, 400)
        except (BrokenPipeError, ConnectionResetError):
            pass
        except Exception as exc:
            self.json({"error": self.app.secrets.redact(exc)}, 500)

    def meeting_upload(self):
        file = None
        try:
            parsed = urlparse(self.path)
            params = parse_qs(parsed.query)
            project_id = params.get('project_id', [''])[0]
            self.app.engine.meetings.project(project_id)
            name = Path(params.get('filename', [''])[0].replace('\\', '/')).name
            if not name or len(name) > 200:
                raise ValueError('Choose a file with a name shorter than 200 characters.')
            suffix = Path(name).suffix.lower()
            pdf, conversation = parsed.path.endswith('/pdf'), parsed.path.endswith('/conversation')
            maximum = MAX_PDF if pdf else MAX_CHAT_PAGE if conversation else MAX_RECORDING
            if suffix not in ({'.pdf'} if pdf else {'.json', '.html', '.htm'} if conversation else AUDIO_SUFFIXES):
                raise ValueError('Choose a PDF.' if pdf else 'Choose a saved conversation HTML or JSON file.' if conversation else 'Choose an MP3, M4A, MP4, WAV, WebM, Ogg, FLAC or AAC recording.')
            length = int(self.headers.get('Content-Length', 0))
            if not 1 <= length <= maximum:
                raise ValueError(f'Choose a file smaller than {maximum // (1024 * 1024)} MB.')
            folder = self.app.store.root / 'meeting-files'
            folder.mkdir(mode=0o700, exist_ok=True)
            file = folder / (uid() + suffix)
            self.connection.settimeout(45)
            fd = os.open(file, os.O_WRONLY | os.O_CREAT | os.O_EXCL, 0o600)
            with os.fdopen(fd, 'wb') as target:
                remaining = length
                while remaining:
                    data = self.rfile.read(min(65536, remaining))
                    if not data:
                        raise ValueError('The upload stopped before the file was complete.')
                    target.write(data)
                    remaining -= len(data)
            if pdf:
                record_id = self.app.engine.meetings.attach_pdf(project_id, file, name)
            elif conversation:
                record_id = self.app.engine.meetings.attach_conversation_file(project_id, file)
            else:
                record_id = self.app.engine.meetings.attach_recording(project_id, file, name)
            file = None
            self.json({'id': record_id, 'message': 'PDF attached.' if pdf else 'Conversation imported.' if conversation else 'Recording attached. Start a test when ready.'})
        except Exception as exc:
            if file:
                file.unlink(missing_ok=True)
            self.json({'error': self.app.secrets.redact(exc)}, 400)

    def do_POST(self):
        self.mutate("POST")

    def do_PATCH(self):
        self.mutate("PATCH")

    def do_DELETE(self):
        self.mutate("DELETE")

    def mutate(self, method):
        if not self.authorized() or self.headers.get("Origin", self.app.origin) != self.app.origin or self.headers.get("X-Daily-Edition") != "1":
            self.json({"error": "This request did not come from your app session."}, 403)
            return
        if method == 'POST' and urlparse(self.path).path in ('/api/meeting-upload/pdf', '/api/meeting-upload/recording', '/api/meeting-upload/conversation'):
            self.meeting_upload()
            return
        if self.headers.get("Content-Type", "").split(";")[0] != "application/json":
            self.json({"error": "Use a JSON request"}, 415)
            return
        try:
            length = int(self.headers.get("Content-Length", 0))
            if length < 0 or length > 36 * 1024 * 1024:
                raise ValueError("The request is too large")
            data = json.loads(self.rfile.read(length) or b"{}")
            if not isinstance(data, dict):
                raise ValueError("Invalid request")
            path = urlparse(self.path).path
            store = self.app.store
            if path == '/api/meeting-projects' and method == 'POST':
                self.json({'id': self.app.engine.meetings.create_project(data), 'message': 'Project created.'})
            elif re.fullmatch(r'/api/meeting-projects/[a-f0-9]{32}', path) and method == 'PATCH':
                self.app.engine.meetings.save_brief(path.rsplit('/', 1)[1], data)
                self.json({'message': 'Project brief saved.'})
            elif re.fullmatch(r'/api/meeting-sessions/[a-f0-9]{32}/stop', path) and method == 'POST':
                meeting_id = path.split('/')[3]
                self.app.engine.meetings.meeting(meeting_id)
                store.execute('UPDATE meeting_sessions SET stop_requested=1 WHERE id=?', (meeting_id,))
                self.json({'message': 'Stopping after the current request. Completed work is saved.'})
            elif re.fullmatch(r'/api/meeting-cards/[a-f0-9]{32}', path) and method == 'PATCH':
                self.app.engine.meetings.card_action(path.rsplit('/', 1)[1], data.get('action'))
                self.json({'message': 'Meeting suggestion updated.'})
            elif path == "/api/settings" and method == "POST":
                settings = validate_settings(data.get("settings", {}))
                merged = {**store.settings(), **settings}
                if merged["auto_send"] and not (merged["email_enabled"] and merged["email_to"] or merged["kindle_enabled"] and merged["kindle_to"]):
                    raise ValueError("Choose at least one delivery address before enabling automatic sending")
                credentials = data.get("credentials", {})
                if not isinstance(credentials, dict) or any(k not in NAMES or not isinstance(v, str) or len(v) > 6000 for k, v in credentials.items()):
                    raise ValueError("Invalid credentials")
                for key, value in credentials.items():
                    self.app.secrets.set(key, value)
                if settings.get("schedule_enabled") and not store.settings()["schedule_enabled"]:
                    zone = ZoneInfo(merged["timezone"])
                    current = datetime.now(zone)
                    # Enabling starts with the next scheduled slot; catch-up applies after that.
                    settings["last_schedule_slot"] = current.isoformat()
                store.save_settings(settings)
                self.json({"message": "Settings saved", "settings": store.settings(), "secrets": self.app.secrets.status()})
            elif path == "/api/autostart" and method == "POST":
                if type(data.get("enabled")) is not bool:
                    raise ValueError("Choose on or off")
                self.app.set_autostart(data["enabled"])
                self.json({"message": "Launch at login updated"})
            elif path == "/api/jobs" and method == "POST":
                if data.get("kind") == "import_epub":
                    raise ValueError("Use the EPUB file picker to import an edition")
                job_id = self.app.engine.submit(data.get("kind"), data.get("payload", {}))
                self.json({"job_id": job_id})
            elif path == "/api/sources" and method == "POST":
                kind = data.get("kind")
                connection = self.app.engine.catalogue.get(kind)
                if kind == "youtube":
                    self.json({"job_id": self.app.engine.submit("add_youtube", data)})
                elif kind in ("substack", "websites", "medium"):
                    self.json({"job_id": self.app.engine.submit("add_subscription", data)})
                elif kind == "publications":
                    values = publication_values(data)
                    values["detail"]["connection_version"] = connection.definition["version"]
                    source_id = store.add_source(kind, values["title"], values["url"], values["detail"])
                    self.json({"id": source_id, "message": "Publication added. Sign in if needed, then fetch articles."})
                elif kind == "raindrop":
                    if not self.app.secrets.get("raindrop_token"):
                        raise ValueError("Connect your Raindrop account first")
                    cid = int(data.get("collection_id", 0))
                    if cid < -1:
                        raise ValueError("Invalid collection ID")
                    tags = [str(t).strip()[:100] for t in data.get("tags", [])][:20]
                    title = str(data.get("title", "Saved articles"))[:200]
                    source_id = store.add_source(kind, title, str(cid), {"collection_id": cid, "tags": tags})
                    self.json({"id": source_id, "message": "Raindrop collection added"})
                elif kind == "article":
                    url = str(data.get("url", "")).strip()
                    parsed = urlparse(url)
                    if parsed.scheme not in ("http", "https") or not parsed.hostname or len(url) > 2000:
                        raise ValueError("Enter a full article URL starting with https://")
                    self.json({"id": store.add_source(kind, parsed.hostname.removeprefix("www."), url), "message": "Article added. Prepare an edition to read it."})
                elif connection.definition["adapter"] == "rss":
                    definition = connection.definition
                    source_id = store.add_source(kind, definition["name"] + " · Recently Unlocked" if kind == "freedium" else definition["name"],
                                                 definition["feed_url"], {"connection_version": definition["version"]})
                    self.json({"id": source_id, "message": definition["name"] + " connected"})
                else:
                    raise ValueError("Choose a source type")
            elif path == "/api/freedium/import" and method == "POST":
                address = freedium_address(data.get("url", ""))
                self.json({"job_id": self.app.engine.submit("import_freedium", {"url": address["url"]})})
            elif re.fullmatch(r"/api/publications/[a-f0-9]{32}/login", path) and method == "POST":
                source_id = path.split("/")[3]
                if not store.query("SELECT 1 FROM sources WHERE id=? AND kind='publications'", (source_id,), one=True):
                    raise ValueError("Choose a saved publication")
                self.json({"job_id": self.app.engine.submit("login_publication", {"source_id": source_id})})
            elif re.fullmatch(r"/api/sources/[\w-]+", path):
                source_id = path.rsplit("/", 1)[1]
                source = next((s for s in store.sources() if s["id"] == source_id), None)
                if not source:
                    raise ValueError("This source could not be found")
                if method == "DELETE":
                    if source["kind"] == "publications":
                        if store.query("SELECT 1 FROM jobs WHERE status IN ('queued','running') LIMIT 1", one=True):
                            raise ValueError("Let the current task finish before removing a publication")
                        import shutil
                        shutil.rmtree(store.root / "publication-browser/profiles" / source_id, ignore_errors=True)
                    store.execute("DELETE FROM sources WHERE id=?", (source_id,))
                elif method == "PATCH" and isinstance(data.get("enabled"), bool):
                    store.execute("UPDATE sources SET enabled=? WHERE id=?", (int(data["enabled"]), source_id))
                elif method == "PATCH" and source["kind"] == "publications":
                    values = publication_values(data)
                    if urlparse(values["url"]).hostname != urlparse(source["url"]).hostname:
                        raise ValueError("Add a separate publication to connect a different website")
                    detail = {**source["detail"], **values["detail"]}
                    store.execute("UPDATE sources SET title=?,url=?,detail=? WHERE id=?",
                                  (values["title"], values["url"], json.dumps(detail), source_id))
                else:
                    raise ValueError("Invalid source update")
                self.json({"message": "Source updated"})
            elif re.fullmatch(r"/api/items/[\w-]+", path) and method == "PATCH":
                item_id = path.rsplit("/", 1)[1]
                for key in ("is_read", "starred"):
                    if key in data:
                        if type(data[key]) is not bool:
                            raise ValueError("Choose on or off")
                        store.execute(f"UPDATE items SET {key}=? WHERE id=?", (int(data[key]), item_id))
                self.json({"message": "Reading updated"})
            elif re.fullmatch(r"/api/deliveries/[\w-]+/resolve", path) and method == "POST":
                delivery_id = path.split("/")[3]
                resolution = data.get("resolution")
                if resolution not in ("sent", "retry"):
                    raise ValueError("Confirm receipt or explicitly allow a retry")
                store.execute("UPDATE deliveries SET status=?,message=? WHERE id=? AND status='uncertain'",
                              ("sent" if resolution == "sent" else "failed",
                               "Receipt confirmed by you" if resolution == "sent" else "Retry explicitly allowed by you", delivery_id))
                self.json({"message": "Delivery updated"})
            elif path == "/api/import-epub" and method == "POST":
                import base64
                try:
                    payload = base64.b64decode(data.get("content", ""), validate=True)
                except Exception:
                    raise ValueError("Choose a valid EPUB file")
                if len(payload) > 25 * 1024 * 1024:
                    raise ValueError("Choose an EPUB smaller than 25 MB")
                path = store.root / "imports" / (uid() + ".epub")
                path.parent.mkdir(parents=True, exist_ok=True)
                path.write_bytes(payload)
                try:
                    job_id = self.app.engine.submit("import_epub", {"path": str(path)})
                except Exception:
                    path.unlink(missing_ok=True)
                    raise
                self.json({"job_id": job_id})
            else:
                self.json({"error": "Not found"}, 404)
        except (ValueError, KeyError, TypeError, json.JSONDecodeError) as exc:
            self.json({"error": self.app.secrets.redact(exc)}, 400)
        except Exception as exc:
            self.json({"error": self.app.secrets.redact(exc)}, 500)
