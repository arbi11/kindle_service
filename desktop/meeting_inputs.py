"""Bounded, local meeting context readers. Source material is never executable."""
from __future__ import annotations

import json
from pathlib import Path
import re
import time
from urllib.parse import urlparse, urljoin

MAX_PDF = 25 * 1024 * 1024
MAX_PDF_PAGES = 300
MAX_RECORDING = 300 * 1024 * 1024
MAX_CONTEXT = 250_000
MAX_CHAT_TEXT = 1_000_000
MAX_CHAT_PAGE = 32 * 1024 * 1024
MAX_CHAT_DATA_ENTRIES = 300_000
CHAT_PAGE_HEADERS = {
    'User-Agent': 'Mozilla/5.0 (X11; Linux x86_64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/143.0.0.0 Safari/537.36',
    'Accept': 'text/html,application/xhtml+xml,application/xml;q=0.9,image/avif,image/webp,*/*;q=0.8',
    'Accept-Language': 'en-US,en;q=0.9',
}
AUDIO_SUFFIXES = {'.mp3', '.m4a', '.mp4', '.wav', '.webm', '.ogg', '.flac', '.aac'}


def share_url(value):
    if not isinstance(value, str) or len(value) > 2000:
        raise ValueError('Paste a ChatGPT shared conversation link.')
    parsed = urlparse(value.strip())
    if (parsed.scheme != 'https' or parsed.netloc != 'chatgpt.com'
            or not re.fullmatch(r'/share/[0-9a-fA-F-]{36}/?', parsed.path)):
        raise ValueError('Use a public https://chatgpt.com/share/… link, without account credentials.')
    return 'https://chatgpt.com' + parsed.path.rstrip('/')


def chunks(text, maximum=1800):
    text = re.sub(r'\s+', ' ', text).strip()
    result = []
    while text:
        end = len(text) if len(text) <= maximum else text.rfind(' ', maximum // 2, maximum)
        if end <= 0:
            end = maximum
        result.append(text[:end])
        text = text[end:].lstrip()
    return result


def pdf_context(path):
    from pypdf import PdfReader
    if path.stat().st_size > MAX_PDF or not path.read_bytes()[:1024].lstrip().startswith(b'%PDF-'):
        raise ValueError('Choose a PDF smaller than 25 MB.')
    try:
        reader = PdfReader(path)
        if reader.is_encrypted and not reader.decrypt(''):
            raise ValueError('This PDF is password-protected. Attach an unlocked copy.')
        if not 1 <= len(reader.pages) <= MAX_PDF_PAGES:
            raise ValueError(f'Attach a PDF with 1–{MAX_PDF_PAGES} pages.')
        units, blank, total = [], [], 0
        for number, page in enumerate(reader.pages, 1):
            # Text extraction cannot interpret an image-only slide or a chart.
            content = page.get_contents()
            if content is not None and len(content.get_data()) > 10 * 1024 * 1024:
                raise ValueError('A PDF page is too complex to extract. Try a smaller PDF.')
            text = page.extract_text() or ''
            total += len(text)
            if total > MAX_CONTEXT:
                raise ValueError('This PDF has too much text. Attach the relevant pages separately.')
            if not text.strip():
                blank.append(number)
            for part, text in enumerate(chunks(text), 1):
                units.append({'locator': f'Page {number}' + (f' · passage {part}' if part > 1 else ''),
                              'page': number, 'role': 'document', 'text': text})
        if not units:
            raise ValueError('This PDF has no extractable text. Export slides with text or use an OCR-processed PDF.')
        return units, {'pages': len(reader.pages), 'pages_without_text': blank,
                       'warning': f'{len(blank)} page(s) have no readable text; charts and images are not interpreted.' if blank
                       else 'Text extracted by page. Charts and images are not interpreted.'}
    except ValueError:
        raise
    except Exception as exc:
        raise ValueError('The PDF could not be read. Try exporting a fresh PDF.') from exc


def _conversation(value, seen=None):
    """Find structured messages in Next.js / React Router shared-page data."""
    if seen is None:
        seen = set()
    if isinstance(value, (dict, list)):
        if id(value) in seen:
            return []
        seen.add(id(value))
    if isinstance(value, dict):
        mapping = value.get('mapping')
        if isinstance(mapping, dict) and mapping:
            current = value.get('current_node')
            if current not in mapping:
                parents = {n.get('parent') for n in mapping.values() if isinstance(n, dict)}
                current = next((k for k in reversed(mapping) if k not in parents), None)
            messages, branch_seen = [], set()
            while current in mapping and current not in branch_seen:
                branch_seen.add(current)
                node = mapping[current]
                if not isinstance(node, dict):
                    break
                if isinstance(node.get('message'), dict):
                    messages.append(node['message'])
                current = node.get('parent')
            if messages:
                return list(reversed(messages))
        if isinstance(value.get('message'), dict) and isinstance(value['message'].get('author'), dict):
            return [value['message']]
        if isinstance(value.get('author'), dict) and value['author'].get('role') in ('user', 'assistant'):
            return [value]
        for key in ('linear_conversation', 'messages', 'data', 'serverResponse', 'props', 'pageProps', 'loaderData'):
            if key in value:
                found = _conversation(value[key], seen)
                if found:
                    return found
        for child in value.values():
            if isinstance(child, (list, dict)):
                found = _conversation(child, seen)
                if found:
                    return found
    elif isinstance(value, list):
        messages = []
        for child in value:
            messages.extend(_conversation(child, seen))
        return messages
    return []


def _unflatten(values):
    if len(values) > MAX_CHAT_DATA_ENTRIES:
        raise ValueError('The shared page has too much embedded data to import.')
    cache, active = {}, set()
    def expand(value, depth=0):
        if depth > 70:
            return None
        if type(value) is int and 0 <= value < len(values):
            if value in cache:
                return cache[value]
            if value in active:
                return None
            active.add(value)
            result = expand(values[value], depth + 1)
            active.remove(value)
            cache[value] = result
            return result
        if isinstance(value, dict):
            return {(values[int(k[1:])] if re.fullmatch(r'_\d+', k) and int(k[1:]) < len(values)
                     and isinstance(values[int(k[1:])], str) else k): expand(v, depth + 1)
                    for k, v in value.items()}
        if isinstance(value, list):
            return [expand(v, depth + 1) for v in value]
        return value
    return expand(0)


def _mobile_conversation(value):
    """The lightweight shared-page format carries rendered messages separately."""
    if not isinstance(value, dict):
        return []
    conversation = value.get('conversation') or value.get('conversationState')
    if not isinstance(conversation, dict) or not isinstance(conversation.get('messages'), list):
        return []
    messages = []
    for message in conversation['messages']:
        if not isinstance(message, dict):
            continue
        content = message.get('content')
        if isinstance(content, str):
            content = {'content_type': 'text', 'parts': [content]}
        if not isinstance(content, dict) or not isinstance(content.get('parts'), list):
            continue
        messages.append({**{key: message[key] for key in ('channel', 'recipient', 'metadata') if key in message},
                         'author': {'role': message.get('role')}, 'content': content})
    return messages


def chat_context(content):
    from lxml import html
    if len(content) > MAX_CHAT_PAGE:
        raise ValueError('The shared conversation is too large. Paste the relevant part instead.')
    try:
        doc = html.fromstring(content, parser=html.HTMLParser(huge_tree=True, no_network=True))
    except Exception as exc:
        raise ValueError('ChatGPT did not return a readable conversation.') from exc
    messages = []
    scripts = sorted(doc.xpath('//script'), key=lambda s: s.get('id') != '__WEB_MOBILE_DATA__')
    for script in scripts:
        text = script.text or ''
        candidates = [text] if script.get('type') == 'application/json' or script.get('id') == '__NEXT_DATA__' else []
        for match in re.finditer(r'\.enqueue\(("(?:[^"\\]|\\.)*")\)', text):
            try:
                candidates.append(json.loads(match[1]))
            except ValueError:
                pass
        for candidate in candidates:
            try:
                data = json.loads(candidate)
                found = _mobile_conversation(data) if script.get('id') == '__WEB_MOBILE_DATA__' else _conversation(data)
                if not found and isinstance(data, list) and len(data) <= MAX_CHAT_DATA_ENTRIES:
                    found = _conversation(_unflatten(data))
                if found:
                    messages = found
                    break
            except (ValueError, TypeError, RecursionError):
                continue
        if messages:
            break
    pairs = []
    for message in messages:
        author, body = message.get('author'), message.get('content')
        if not isinstance(author, dict) or not isinstance(body, dict) or not isinstance(body.get('parts'), list):
            continue
        role = author.get('role')
        metadata = message.get('metadata') or {}
        if (role not in ('user', 'assistant') or message.get('recipient') not in (None, 'all')
                or message.get('channel') not in (None, 'final', 'commentary')
                or body.get('content_type') not in (None, 'text', 'multimodal_text')
                or not isinstance(metadata, dict) or metadata.get('is_visually_hidden_from_conversation')
                or metadata.get('is_user_system_message')):
            continue
        parts = body['parts']
        text = '\n'.join(part for part in parts if isinstance(part, str))
        if role in ('user', 'assistant') and text.strip():
            pairs.append((role, text))
    if not pairs:
        for node in doc.xpath('//*[@data-message-author-role="user" or @data-message-author-role="assistant"]'):
            for extra in node.xpath('.//script | .//style | .//button'):
                extra.drop_tree()
            pairs.append((node.get('data-message-author-role'), node.text_content()))
    if not any(role == 'user' for role, _ in pairs) or not any(role == 'assistant' for role, _ in pairs):
        raise ValueError('ChatGPT returned a preview or sign-in page, not the conversation. Open the link, copy the conversation, and use Paste conversation below.')
    if sum(len(text) for _, text in pairs) > MAX_CHAT_TEXT:
        raise ValueError('The conversation is too long. Paste the relevant discussion instead.')
    units = []
    for number, (role, text) in enumerate(pairs, 1):
        for part, text in enumerate(chunks(text), 1):
            units.append({'locator': f'Message {number} · {role}' + (f' · passage {part}' if part > 1 else ''),
                          'role': role, 'text': text})
    title = re.sub(r'^ChatGPT\s*[-–—:]\s*', '', doc.xpath('string(//title)')).strip()[:200]
    detail = {'messages': len(pairs), 'text_characters': sum(len(text) for _, text in pairs)}
    if title and title != 'ChatGPT':
        detail['title'] = title
    return units, detail


def fetch_chat(session, url):
    url = share_url(url)
    import requests
    redirects = retries = 0
    deadline = time.monotonic() + 60
    while True:
        try:
            with session.get(url, timeout=20, stream=True, allow_redirects=False, headers=CHAT_PAGE_HEADERS) as response:
                if response.is_redirect:
                    if redirects >= 3:
                        raise ValueError('The shared chat redirected too many times. Paste the conversation instead.')
                    url = share_url(urljoin(url, response.headers.get('Location', '')))
                    redirects += 1
                    continue
                if response.status_code in (429, 500, 502, 503, 504) and not retries:
                    retries += 1
                    time.sleep(.3)
                    continue
                if response.status_code != 200:
                    raise ValueError(f'ChatGPT link import returned HTTP {response.status_code}. Import a saved conversation file (HTML/JSON), or paste the conversation. The link has not been imported.')
                content = bytearray()
                for part in response.iter_content(65536):
                    content.extend(part)
                    if len(content) > MAX_CHAT_PAGE:
                        raise ValueError('The shared chat page exceeds the 32 MB import limit.')
                    if time.monotonic() > deadline:
                        raise ValueError('The shared chat took too long to download. Try again.')
                return chat_context(bytes(content))
        except requests.RequestException as exc:
            if not retries and time.monotonic() < deadline:
                retries += 1
                time.sleep(.3)
                continue
            raise ValueError('The ChatGPT page could not be reached. Try importing the link again, or use a saved conversation file.') from exc


def pasted_context(text):
    if not isinstance(text, str) or not 80 <= len(text.strip()) <= MAX_CHAT_TEXT:
        raise ValueError('Paste 80–1,000,000 characters of conversation text.')
    # Do not guess who spoke when the pasted format omits explicit role labels.
    return [{'locator': f'Pasted conversation · passage {i}', 'role': 'pasted', 'text': part}
            for i, part in enumerate(chunks(text), 1)], {'import_method': 'paste'}


def conversation_file(path):
    """A saved shared page, a single-conversation export, or a Quib27 snapshot."""
    if path.stat().st_size > MAX_CHAT_PAGE:
        raise ValueError('Choose a single conversation file smaller than 32 MB.')
    content = path.read_text(encoding='utf-8-sig')
    title, url = path.stem, ''
    if path.suffix.lower() == '.json':
        try:
            value = json.loads(content)
        except ValueError as exc:
            raise ValueError('The conversation JSON could not be read.') from exc
        if isinstance(value, list):
            if len(value) != 1:
                raise ValueError('Choose a file containing one conversation, rather than the whole account archive.')
            value = value[0]
        if not isinstance(value, dict):
            raise ValueError('Choose a conversation JSON object.')
        title = str(value.get('title') or title)[:200]
        if value.get('source_url'):
            url = share_url(value['source_url'])
        if isinstance(value.get('messages'), list) and all(isinstance(m, dict) and 'role' in m for m in value['messages']):
            messages = [{**{k: m[k] for k in ('channel', 'recipient', 'metadata') if k in m},
                         'author': {'role': m['role']}, 'content': {'parts': [m.get('text') or m.get('content') or '']}}
                        for m in value['messages']]
            value = {'messages': messages}
        # Reuse the same role filtering and selected-branch reader as share pages.
        content = '<script type="application/json">' + json.dumps(value).replace('<', '\\u003c') + '</script>'
    units, detail = chat_context(content)
    detail['import_method'] = 'conversation_file'
    return title, url, units, detail
