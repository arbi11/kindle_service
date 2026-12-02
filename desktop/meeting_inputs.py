"""Bounded, local meeting context readers. Source material is never executable."""
from __future__ import annotations

import json
from pathlib import Path
import re
from urllib.parse import urlparse

MAX_PDF = 25 * 1024 * 1024
MAX_PDF_PAGES = 300
MAX_RECORDING = 300 * 1024 * 1024
MAX_CONTEXT = 250_000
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


def _conversation(value):
    """Find structured messages in Next.js / React Router shared-page data."""
    if isinstance(value, dict):
        mapping = value.get('mapping')
        if isinstance(mapping, dict) and mapping:
            current = value.get('current_node')
            if current not in mapping:
                parents = {n.get('parent') for n in mapping.values() if isinstance(n, dict)}
                current = next((k for k in reversed(mapping) if k not in parents), None)
            messages, seen = [], set()
            while current in mapping and current not in seen:
                seen.add(current)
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
                found = _conversation(value[key])
                if found:
                    return found
        for child in value.values():
            if isinstance(child, (list, dict)):
                found = _conversation(child)
                if found:
                    return found
    elif isinstance(value, list):
        messages = []
        for child in value:
            messages.extend(_conversation(child))
        return messages
    return []


def _unflatten(values):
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
            return {(str(values[int(k[1:])]) if re.fullmatch(r'_\d+', k) and int(k[1:]) < len(values) else k): expand(v, depth + 1)
                    for k, v in value.items()}
        if isinstance(value, list):
            return [expand(v, depth + 1) for v in value]
        return value
    return expand(0)


def chat_context(content):
    from lxml import html
    if len(content) > 4 * 1024 * 1024:
        raise ValueError('The shared conversation is too large. Paste the relevant part instead.')
    try:
        doc = html.fromstring(content)
    except Exception as exc:
        raise ValueError('ChatGPT did not return a readable conversation.') from exc
    messages = []
    for script in doc.xpath('//script'):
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
                found = _conversation(data)
                if not found and isinstance(data, list) and len(data) < 100_000:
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
    if sum(len(text) for _, text in pairs) > MAX_CONTEXT:
        raise ValueError('The conversation is too long. Paste the relevant discussion instead.')
    units = []
    for number, (role, text) in enumerate(pairs, 1):
        for part, text in enumerate(chunks(text), 1):
            units.append({'locator': f'Message {number} · {role}' + (f' · passage {part}' if part > 1 else ''),
                          'role': role, 'text': text})
    return units, {'messages': len(pairs)}


def fetch_chat(session, url):
    url = share_url(url)
    for _ in range(3):
        with session.get(url, timeout=15, stream=True, allow_redirects=False,
                         headers={'User-Agent': 'Mozilla/5.0 (compatible; Quib27/0.5)'}) as response:
            if response.is_redirect:
                url = share_url(response.headers.get('Location', ''))
                continue
            if response.status_code != 200:
                raise ValueError(f'ChatGPT link import returned HTTP {response.status_code}. Import a saved conversation file (HTML/JSON), or paste the conversation. The link has not been imported.')
            content = bytearray()
            for part in response.iter_content(65536):
                content.extend(part)
                if len(content) > 4 * 1024 * 1024:
                    raise ValueError('The shared chat is too large. Paste the relevant discussion.')
            return chat_context(bytes(content))
    raise ValueError('The shared chat redirected too many times. Paste the conversation instead.')


def pasted_context(text):
    if not isinstance(text, str) or not 80 <= len(text.strip()) <= MAX_CONTEXT:
        raise ValueError('Paste 80–250,000 characters of conversation text.')
    # Do not guess who spoke when the pasted format omits explicit role labels.
    return [{'locator': f'Pasted conversation · passage {i}', 'role': 'pasted', 'text': part}
            for i, part in enumerate(chunks(text), 1)], {'import_method': 'paste'}


def conversation_file(path):
    """A saved shared page, a single-conversation export, or a Quib27 snapshot."""
    if path.stat().st_size > 4 * 1024 * 1024:
        raise ValueError('Choose a single conversation file smaller than 4 MB.')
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
            messages = [{'author': {'role': m['role']}, 'content': {'parts': [m.get('text') or m.get('content') or '']}}
                        for m in value['messages']]
            value = {'messages': messages}
        # Reuse the same role filtering and selected-branch reader as share pages.
        content = '<script type="application/json">' + json.dumps(value).replace('<', '\\u003c') + '</script>'
    units, detail = chat_context(content)
    detail['import_method'] = 'conversation_file'
    return title, url, units, detail
