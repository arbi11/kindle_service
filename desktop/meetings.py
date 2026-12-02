"""Project context and chronological recording replay, independent of reading delivery."""
from __future__ import annotations

from collections import Counter
import hashlib
import json
import math
import os
from pathlib import Path
import re
import shutil
import subprocess
import tempfile

import ai_client
import raindrop_kindle as rk
from .meeting_inputs import pdf_context, fetch_chat, pasted_context, share_url, conversation_file
from .store import now, uid

KINDS = {'understand', 'relate', 'ask', 'check', 'commitment', 'clarify'}
TOOLS = ['propose_meeting_updates']
SEGMENT_SECONDS = 90


def text(value, label, maximum, *, required=False):
    if not isinstance(value, str) or len(value) > maximum or required and not value.strip():
        raise ValueError(f'Enter a valid {label} (up to {maximum} characters).')
    return value.strip()


def normalize(value):
    return ' '.join(value.split())


class Meetings:
    def __init__(self, store):
        self.store = store
        with store.connect() as db:
            db.executescript('''
            CREATE TABLE IF NOT EXISTS meeting_projects(
                id TEXT PRIMARY KEY,title TEXT NOT NULL,brief TEXT NOT NULL,created_at TEXT NOT NULL);
            CREATE TABLE IF NOT EXISTS meeting_contexts(
                id TEXT PRIMARY KEY,project_id TEXT NOT NULL REFERENCES meeting_projects(id),
                kind TEXT NOT NULL,title TEXT NOT NULL,url TEXT NOT NULL DEFAULT '',file TEXT NOT NULL DEFAULT '',
                digest TEXT NOT NULL,detail TEXT NOT NULL,created_at TEXT NOT NULL,UNIQUE(project_id,kind,digest));
            CREATE TABLE IF NOT EXISTS meeting_sessions(
                id TEXT PRIMARY KEY,project_id TEXT NOT NULL REFERENCES meeting_projects(id),title TEXT NOT NULL,
                file TEXT NOT NULL,duration REAL NOT NULL,status TEXT NOT NULL DEFAULT 'ready',
                processed REAL NOT NULL DEFAULT 0,stop_requested INTEGER NOT NULL DEFAULT 0,
                error TEXT NOT NULL DEFAULT '',created_at TEXT NOT NULL);
            CREATE TABLE IF NOT EXISTS meeting_evidence(
                id TEXT PRIMARY KEY,project_id TEXT NOT NULL REFERENCES meeting_projects(id),
                context_id TEXT REFERENCES meeting_contexts(id),meeting_id TEXT REFERENCES meeting_sessions(id),
                ordinal INTEGER NOT NULL,locator TEXT NOT NULL,role TEXT NOT NULL,text TEXT NOT NULL,
                start REAL,end REAL,reviewed INTEGER NOT NULL DEFAULT 0,UNIQUE(meeting_id,ordinal));
            CREATE INDEX IF NOT EXISTS meeting_evidence_project ON meeting_evidence(project_id);
            CREATE TABLE IF NOT EXISTS meeting_cards(
                id TEXT PRIMARY KEY,meeting_id TEXT NOT NULL REFERENCES meeting_sessions(id),subject_key TEXT NOT NULL,
                kind TEXT NOT NULL,title TEXT NOT NULL,text TEXT NOT NULL,status TEXT NOT NULL,stage TEXT NOT NULL,
                owner TEXT NOT NULL,due TEXT NOT NULL,citations TEXT NOT NULL,human_confirmed INTEGER NOT NULL DEFAULT 0,
                created_at TEXT NOT NULL,updated_at TEXT NOT NULL,UNIQUE(meeting_id,subject_key));
            CREATE TABLE IF NOT EXISTS meeting_card_events(
                id TEXT PRIMARY KEY,card_id TEXT NOT NULL REFERENCES meeting_cards(id),
                origin TEXT NOT NULL,before_data TEXT NOT NULL,after_data TEXT NOT NULL,created_at TEXT NOT NULL);
            CREATE TABLE IF NOT EXISTS meeting_runs(
                id TEXT PRIMARY KEY,meeting_id TEXT NOT NULL REFERENCES meeting_sessions(id),
                evidence_id TEXT NOT NULL,model TEXT NOT NULL,receipt TEXT NOT NULL,created_at TEXT NOT NULL);
            ''')
            db.execute("UPDATE meeting_sessions SET status='interrupted',error='Replay stopped when the app closed. Resume to continue.' WHERE status='running'")

    def project(self, project_id):
        value = self.store.query('SELECT * FROM meeting_projects WHERE id=?', (project_id,), one=True)
        if not value:
            raise ValueError('Choose an existing meeting project.')
        return value

    def projects(self):
        return self.store.query('SELECT * FROM meeting_projects ORDER BY created_at DESC')

    def create_project(self, values):
        project_id = uid()
        self.store.execute('INSERT INTO meeting_projects VALUES(?,?,?,?)', (project_id,
            text(values.get('title'), 'project name', 160, required=True),
            text(values.get('brief', ''), 'project brief', 10000), now()))
        return project_id

    def save_brief(self, project_id, values):
        self.project(project_id)
        self.store.execute('UPDATE meeting_projects SET brief=? WHERE id=?',
                           (text(values.get('brief', ''), 'project brief', 10000), project_id))

    def workspace(self, project_id):
        project = self.project(project_id)
        contexts = self.store.query('SELECT id,kind,title,url,detail,created_at FROM meeting_contexts WHERE project_id=? ORDER BY created_at', (project_id,))
        for context in contexts:
            context['detail'] = json.loads(context['detail'])
        sessions = self.store.query('SELECT id,title,duration,status,processed,error,created_at FROM meeting_sessions WHERE project_id=? ORDER BY created_at DESC', (project_id,))
        return {'project': project, 'contexts': contexts, 'sessions': sessions}

    def add_context(self, project_id, kind, title, units, detail, *, url='', file=''):
        self.project(project_id)
        if not units or len(units) > 1000:
            raise ValueError('Attach a smaller context source with readable text.')
        digest = hashlib.sha256(json.dumps(units, ensure_ascii=False).encode()).hexdigest()
        with self.store.lock, self.store.connect() as db:
            existing = db.execute('SELECT id FROM meeting_contexts WHERE project_id=? AND kind=? AND digest=?', (project_id, kind, digest)).fetchone()
            if existing:
                if file:
                    Path(file).unlink(missing_ok=True)
                return existing['id']
            if db.execute('SELECT COUNT(*) FROM meeting_contexts WHERE project_id=?', (project_id,)).fetchone()[0] >= 20:
                raise ValueError('Use up to 20 context sources per project in this preview.')
            context_id = uid()
            db.execute('INSERT INTO meeting_contexts VALUES(?,?,?,?,?,?,?,?,?)',
                       (context_id, project_id, kind, title[:200], url, file, digest, json.dumps(detail), now()))
            db.executemany('INSERT INTO meeting_evidence(id,project_id,context_id,ordinal,locator,role,text) VALUES(?,?,?,?,?,?,?)',
                [(f'ctx_{context_id}_{i}', project_id, context_id, i, unit['locator'], unit['role'], unit['text'])
                 for i, unit in enumerate(units, 1)])
        return context_id

    def attach_pdf(self, project_id, path, title):
        units, detail = pdf_context(path)
        return self.add_context(project_id, 'pdf', title, units, detail, file=str(path))

    def attach_chat(self, project_id, values):
        self.project(project_id)
        url = share_url(values.get('url', '')) if values.get('url') else ''
        title = text(values.get('title') or 'ChatGPT conversation', 'conversation title', 200, required=True)
        if values.get('text'):
            units, detail = pasted_context(values['text'])
        else:
            if not url:
                raise ValueError('Paste a ChatGPT share link or conversation text.')
            with rk.http() as session:
                units, detail = fetch_chat(session, url)
            detail['import_method'] = 'share_link'
            if not values.get('title') and detail.get('title'):
                title = detail['title']
        return self.add_context(project_id, 'chat', title, units, detail, url=url)

    def attach_conversation_file(self, project_id, path):
        title, url, units, detail = conversation_file(path)
        return self.add_context(project_id, 'chat', title, units, detail, url=url, file=str(path))

    def audio_clip(self, evidence_id):
        source = self.evidence(evidence_id)
        if not source['meeting_id'] or source['start'] is None or not 0 < source['end'] - source['start'] <= 95:
            raise ValueError('This passage has no playable recording segment.')
        recording = self.meeting(source['meeting_id'])
        folder = self.store.root / 'meeting-clips'
        folder.mkdir(mode=0o700, exist_ok=True)
        path = folder / (source['id'] + '.wav')
        if not path.exists():
            executable = shutil.which('ffmpeg')
            if not executable:
                raise ValueError('Install FFmpeg to play recording passages.')
            temporary = folder / (uid() + '.wav')
            try:
                subprocess.run([executable, '-nostdin', '-v', 'error', '-ss', str(source['start']),
                    '-protocol_whitelist', 'file,pipe', '-i', recording['file'], '-t', str(source['end'] - source['start']),
                    '-vn', '-ac', '1', '-ar', '16000', '-y', str(temporary)], capture_output=True, check=True, timeout=30)
                temporary.chmod(0o600)
                temporary.replace(path)
            finally:
                temporary.unlink(missing_ok=True)
        return path

    def attach_recording(self, project_id, path, title):
        self.project(project_id)
        probe = shutil.which('ffprobe')
        if not probe:
            raise ValueError('Install FFmpeg (including ffprobe) to test recordings.')
        try:
            run = subprocess.run([probe, '-v', 'error', '-protocol_whitelist', 'file,pipe', '-show_entries', 'format=duration', '-of', 'json', str(path)],
                                 capture_output=True, text=True, timeout=20, check=True)
            duration = float(json.loads(run.stdout)['format']['duration'])
            if not math.isfinite(duration) or not 1 <= duration <= 21600:
                raise ValueError()
        except Exception as exc:
            raise ValueError('The recording could not be read. Use an audio/video file between 1 second and 6 hours.') from exc
        meeting_id = uid()
        self.store.execute('INSERT INTO meeting_sessions(id,project_id,title,file,duration,created_at) VALUES(?,?,?,?,?,?)',
                           (meeting_id, project_id, title[:200], str(path), duration, now()))
        return meeting_id

    def meeting(self, meeting_id):
        record = self.store.query('SELECT * FROM meeting_sessions WHERE id=?', (meeting_id,), one=True)
        if not record:
            raise ValueError('Choose an existing recording.')
        return record

    def cards(self, meeting_id):
        cards = self.store.query('SELECT * FROM meeting_cards WHERE meeting_id=? ORDER BY created_at', (meeting_id,))
        for card in cards:
            card['citations'] = json.loads(card['citations'])
        return cards

    def view(self, meeting_id):
        meeting = self.meeting(meeting_id)
        meeting.pop('file')
        return {'meeting': meeting, 'cards': self.cards(meeting_id),
                'segments': self.store.query('SELECT id,locator,text,reviewed,start,end FROM meeting_evidence WHERE meeting_id=? ORDER BY ordinal', (meeting_id,))}

    def evidence(self, evidence_id):
        record = self.store.query('''SELECT e.*,c.title AS source_title,c.url AS source_url FROM meeting_evidence e
            LEFT JOIN meeting_contexts c ON c.id=e.context_id WHERE e.id=?''', (evidence_id,), one=True)
        if not record:
            raise ValueError('This source passage could not be found.')
        return record

    def context_for(self, meeting_id, segment):
        meeting = self.meeting(meeting_id)
        project = self.project(meeting['project_id'])
        history = self.store.query('SELECT * FROM meeting_evidence WHERE meeting_id=? AND ordinal<=? ORDER BY ordinal DESC LIMIT 3',
                                   (meeting_id, segment['ordinal']))
        sources = self.store.query('''SELECT e.*,c.title AS source_title,c.kind AS source_kind FROM meeting_evidence e
            JOIN meeting_contexts c ON c.id=e.context_id WHERE e.project_id=? ORDER BY c.created_at,e.ordinal''', (project['id'],))
        tokens = lambda value: {word.casefold() for word in re.findall(r'\w{3,}', value)}
        query = tokens(segment['text'] + ' ' + project['brief'][:2000])
        frequency = Counter(word for source in sources for word in tokens(source['text']))
        def score(source):
            return sum(1 / frequency[word] for word in tokens(source['text']) & query)
        ranked = sorted(sources, key=score, reverse=True)
        selected = ranked[:12]
        # Keep the opening of each source available even for broad introductory speech.
        seen = {source['context_id'] for source in selected}
        for source in sources:
            if source['context_id'] not in seen and len(selected) < 20:
                selected.append(source);seen.add(source['context_id'])
        evidence = [{key: row.get(key) for key in ('id', 'text', 'role', 'locator', 'source_title', 'source_kind')}
                    for row in reversed(history)]
        evidence += [{key: row.get(key) for key in ('id', 'text', 'role', 'locator', 'source_title', 'source_kind')}
                     for row in selected]
        cards = [{key: row[key] for key in ('id', 'subject_key', 'kind', 'title', 'text', 'status', 'stage', 'owner', 'due', 'human_confirmed')}
                 for row in self.cards(meeting_id)]
        # Long recordings retain their full card history in SQLite. The model gets
        # a bounded, relevant working set rather than an ever-growing prompt.
        cards.sort(key=lambda c: (c['status'] == 'open', len(tokens(c['title'] + ' ' + c['text']) & query)), reverse=True)
        retained, archived = cards[:40], [c['subject_key'] for c in cards[40:]]
        result = {'project_brief': project['brief'], 'project_title': project['title'],
                'current_segment_id': segment['id'], 'elapsed_seconds': segment['end'],
                'cards': retained, 'archived_subject_keys': archived, 'evidence': evidence}
        while len(json.dumps(result, ensure_ascii=False)) > 90000:
            if len(result['cards']) > 12:
                result['archived_subject_keys'].append(result['cards'].pop()['subject_key'])
            elif len(result['evidence']) > 6:
                result['evidence'].pop()
            else:
                raise ValueError('The selected project context is too large. Shorten the project brief.')
        return result

    def apply_updates(self, meeting_id, segment, context, response, model):
        if (not isinstance(response, dict) or response.get('runtime') != 'pi-agent-core'
                or response.get('phase') != 'meeting_review' or response.get('tools_used') != TOOLS
                or type(response.get('model_turns')) is not int or not 1 <= response['model_turns'] <= 3
                or not isinstance(response.get('updates'), list) or len(response['updates']) > 6):
            raise ValueError('The meeting agent did not follow its proposal-tool protocol.')
        evidence = {row['id']: row for row in context['evidence']}
        fields = {'target_id', 'key', 'kind', 'title', 'text', 'status', 'stage', 'owner', 'due', 'citations'}
        updates, touched = [], set()
        for update in response['updates']:
            if not isinstance(update, dict) or set(update) != fields:
                raise ValueError('The meeting agent returned an invalid card.')
            for field, maximum in [('target_id', 32), ('key', 80), ('title', 160), ('text', 900), ('owner', 100), ('due', 120)]:
                text(update.get(field), field, maximum, required=field in ('key', 'title', 'text'))
            if (not re.fullmatch(r'[a-z0-9][a-z0-9_-]{1,79}', update['key']) or update['key'] in touched
                    or update['kind'] not in KINDS or update['status'] not in ('open', 'resolved')
                    or update['stage'] not in (('request', 'agreement') if update['kind'] == 'commitment' else ('none',))):
                raise ValueError('The meeting agent returned an invalid state change.')
            touched.add(update['key'])
            citations = update['citations']
            if not isinstance(citations, list) or not 1 <= len(citations) <= 4:
                raise ValueError('Every meeting suggestion needs supporting evidence.')
            for citation in citations:
                if not isinstance(citation, dict) or set(citation) != {'id', 'quote'}:
                    raise ValueError('Invalid meeting citation.')
                quote = text(citation['quote'], 'source quote', 500, required=True)
                source = evidence.get(citation['id']) if isinstance(citation['id'], str) else None
                if not source or len(quote) < 8 or normalize(quote) not in normalize(source['text']):
                    raise ValueError('A meeting citation does not match the supplied source text.')
            cited = [evidence[c['id']] for c in citations]
            has_meeting = any(c['id'].startswith('seg_') for c in cited)
            if not has_meeting:
                raise ValueError('A meeting suggestion must cite the discussion.')
            if update['kind'] in ('relate', 'check') and not any(c['id'].startswith('ctx_') for c in cited):
                raise ValueError('A connection or discrepancy must also cite project context.')
            updates.append(update)
        with self.store.lock, self.store.connect() as db:
            for update in updates:
                old = db.execute('SELECT * FROM meeting_cards WHERE meeting_id=? AND ' + ('id=?' if update['target_id'] else 'subject_key=?'),
                                 (meeting_id, update['target_id'] or update['key'])).fetchone()
                if update['target_id'] and not old:
                    raise ValueError('A meeting update targets an unknown card.')
                if old and (old['kind'] != update['kind'] or old['subject_key'] != update['key']):
                    raise ValueError('An update cannot change a card\'s identity.')
                if old and (old['human_confirmed'] or old['status'] == 'dismissed'):
                    continue
                if not old and update['status'] == 'resolved':
                    raise ValueError('Only an existing open card can be resolved.')
                card_id = old['id'] if old else uid()
                if not old and db.execute('SELECT COUNT(*) FROM meeting_cards WHERE meeting_id=?', (meeting_id,)).fetchone()[0] >= 400:
                    raise ValueError('This recording has reached its 400-card history limit.')
                values = (update['title'], update['text'], update['status'], update['stage'], update['owner'], update['due'],
                          json.dumps(update['citations']), now())
                if old:
                    db.execute('UPDATE meeting_cards SET title=?,text=?,status=?,stage=?,owner=?,due=?,citations=?,updated_at=? WHERE id=?', (*values, card_id))
                else:
                    db.execute('INSERT INTO meeting_cards(id,meeting_id,subject_key,kind,title,text,status,stage,owner,due,citations,updated_at,created_at) VALUES(?,?,?,?,?,?,?,?,?,?,?,?,?)',
                               (card_id, meeting_id, update['key'], update['kind'], *values, now()))
                db.execute('INSERT INTO meeting_card_events VALUES(?,?,?,?,?,?)',
                           (uid(), card_id, 'ai_suggestion', json.dumps(dict(old)) if old else '{}', json.dumps(update), now()))
            receipt = {key: response[key] for key in ('runtime', 'tools_used', 'model_turns', 'usage') if key in response}
            receipt['accepted'] = True
            db.execute('INSERT INTO meeting_runs VALUES(?,?,?,?,?,?)', (uid(), meeting_id, segment['id'], model, json.dumps(receipt), now()))
            db.execute('UPDATE meeting_evidence SET reviewed=1 WHERE id=?', (segment['id'],))
            db.execute('UPDATE meeting_sessions SET processed=? WHERE id=?', (segment['end'], meeting_id))

    def card_action(self, card_id, action):
        with self.store.lock, self.store.connect() as db:
            old = db.execute('SELECT * FROM meeting_cards WHERE id=?', (card_id,)).fetchone()
            if not old:
                raise ValueError('This meeting suggestion could not be found.')
            if action == 'confirm' and old['kind'] == 'commitment':
                db.execute("UPDATE meeting_cards SET human_confirmed=1,stage='agreement',updated_at=? WHERE id=?", (now(), card_id))
            elif action == 'dismiss':
                db.execute("UPDATE meeting_cards SET status='dismissed',updated_at=? WHERE id=?", (now(), card_id))
            else:
                raise ValueError('Choose confirm or dismiss.')
            db.execute('INSERT INTO meeting_card_events VALUES(?,?,?,?,?,?)', (uid(), card_id, 'user', json.dumps(dict(old)), json.dumps({'action': action}), now()))

    def replay(self, meeting_id, minutes, cfg, key, model, progress, closed):
        if type(minutes) is not int or not 1 <= minutes <= 120:
            raise ValueError('Choose 1–120 minutes to test.')
        meeting = self.meeting(meeting_id)
        if ai_client.provider(cfg) != 'openai' or not key:
            raise ValueError('Set up OpenAI in Settings → Preferences to test recording transcription.')
        if not shutil.which('ffmpeg'):
            raise ValueError('Install FFmpeg to process recordings.')
        end = min(meeting['duration'], minutes * 60)
        self.store.execute("UPDATE meeting_sessions SET status='running',stop_requested=0,error='' WHERE id=?", (meeting_id,))
        try:
            while self.meeting(meeting_id)['processed'] < end:
                if closed() or self.meeting(meeting_id)['stop_requested']:
                    self.store.execute("UPDATE meeting_sessions SET status='paused' WHERE id=?", (meeting_id,))
                    return {'message': 'Recording test paused. Existing suggestions are saved.'}
                start = self.meeting(meeting_id)['processed']
                ordinal = self.store.query('SELECT COUNT(*) AS n FROM meeting_evidence WHERE meeting_id=? AND reviewed=1', (meeting_id,), one=True)['n'] + 1
                segment = self.store.query('SELECT * FROM meeting_evidence WHERE meeting_id=? AND ordinal=?', (meeting_id, ordinal), one=True)
                if not segment:
                    stop = min(end, start + SEGMENT_SECONDS)
                    audio_start = max(0, start - 2)
                    progress(f'Listening to {int(start)//60}:{int(start)%60:02d}–{int(stop)//60}:{int(stop)%60:02d}…', int(95 * start / end))
                    with tempfile.TemporaryDirectory(prefix='meeting-audio-', dir=self.store.root) as folder:
                        audio = Path(folder) / 'segment.wav'
                        subprocess.run([shutil.which('ffmpeg'), '-nostdin', '-v', 'error', '-ss', str(audio_start), '-protocol_whitelist', 'file,pipe', '-i', meeting['file'],
                                        '-t', str(stop - audio_start), '-vn', '-ac', '1', '-ar', '16000', '-y', str(audio)],
                                       capture_output=True, timeout=45, check=True)
                        project = self.project(meeting['project_id'])
                        previous = self.store.query('SELECT text FROM meeting_evidence WHERE meeting_id=? ORDER BY ordinal DESC LIMIT 1', (meeting_id,), one=True)
                        prompt = ('Transcribe only audible speech; mark unclear speech rather than inventing it. '
                                  'Context and name spellings: ' + project['title'] + '. ' + project['brief'][:700]
                                  + '\nPrevious speech for continuity: ' + ((previous or {}).get('text', '')[-300:]))
                        with rk.http() as session:
                            transcript = ai_client.transcribe(session, cfg, audio, ai_client.DEFAULT_OPENAI_TRANSCRIBE_MODEL, prompt=prompt)['text']
                    transcript = text(transcript, 'transcript segment', 12000)
                    evidence_id = f'seg_{meeting_id}_{ordinal}'
                    self.store.execute('INSERT INTO meeting_evidence(id,project_id,meeting_id,ordinal,locator,role,text,start,end) VALUES(?,?,?,?,?,?,?,?,?)',
                        (evidence_id, meeting['project_id'], meeting_id, ordinal,
                         f'Recording {int(audio_start)//60}:{int(audio_start)%60:02d}–{int(stop)//60}:{int(stop)%60:02d}', 'meeting', transcript, audio_start, stop))
                    segment = self.evidence(evidence_id)
                if closed() or self.meeting(meeting_id)['stop_requested']:
                    continue
                if segment['end'] > end:
                    raise ValueError(f'A retained segment ends after your test limit. Choose at least {math.ceil(segment["end"] / 60)} minutes to resume it.')
                if segment['text'].strip():
                    progress('Reviewing the discussion against your project context…', int(95 * start / end))
                    context = self.context_for(meeting_id, segment)
                    for attempt in range(2):
                        response = None
                        try:
                            response = run_agent(context, key=key, model=model)
                            self.apply_updates(meeting_id, segment, context, response, model)
                            break
                        except ValueError as exc:
                            receipt = {k: response[k] for k in ('runtime', 'tools_used', 'model_turns', 'usage') if response and k in response}
                            receipt.update(accepted=False, failure_kind='validation' if response is not None else 'model', validation_error=str(exc))
                            self.store.execute('INSERT INTO meeting_runs VALUES(?,?,?,?,?,?)',
                                (uid(), meeting_id, segment['id'], model, json.dumps(receipt), now()))
                            if closed() or self.meeting(meeting_id)['stop_requested']:
                                break  # The outer loop saves the paused state without another request.
                            if attempt:
                                raise
                            context = {**context, 'validation_feedback': 'The previous proposal was rejected: ' + str(exc)
                                       + ' Return a corrected proposal using exact evidence quotes and valid existing IDs.'}
                else:
                    self.store.execute('UPDATE meeting_evidence SET reviewed=1 WHERE id=?', (segment['id'],))
                    self.store.execute('UPDATE meeting_sessions SET processed=? WHERE id=?', (segment['end'], meeting_id))
            self.store.execute("UPDATE meeting_sessions SET status='done' WHERE id=?", (meeting_id,))
            return {'message': f'Recording processed through {int(end)//60}:{int(end)%60:02d}.', 'meeting_id': meeting_id,
                    'recording_complete': end >= meeting['duration']}
        except Exception:
            self.store.execute("UPDATE meeting_sessions SET status='interrupted',error='Replay could not finish. See the task message; resume to keep completed work.' WHERE id=?", (meeting_id,))
            raise


def run_agent(context, *, key, model):
    folder = Path(__file__).resolve().parent.parent / 'agent'
    bundled = folder / ('runtime/node.exe' if os.name == 'nt' else 'runtime/node')
    node = str(bundled) if bundled.is_file() else shutil.which('node')
    script = folder / 'dist/reader-agent.mjs'
    if not node or not script.is_file():
        raise ValueError('The meeting agent is missing. Rebuild Quib27 with its agent runtime.')
    try:
        run = subprocess.run([node, str(script)], input=json.dumps({'phase': 'meeting_review', 'provider': 'openai',
            'model': model, 'api_key': key, 'context': context}), text=True, capture_output=True, timeout=105)
        if len(run.stdout) > 50000:
            raise ValueError('The meeting agent returned too much output.')
        result = json.loads(run.stdout)
        if not isinstance(result, dict):
            raise ValueError('The meeting agent returned an invalid result.')
        if run.returncode or result.get('error'):
            raise ValueError(str(result.get('error') or 'The meeting agent failed.').replace(key, '[credential hidden]')[:700])
        return result
    except subprocess.TimeoutExpired:
        raise ValueError('The meeting review timed out. Completed suggestions are saved; resume to retry.') from None
    except (json.JSONDecodeError, OSError):
        raise ValueError('The meeting agent could not start in this build.') from None
