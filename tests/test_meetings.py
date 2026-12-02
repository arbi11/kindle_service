"""Meeting inputs, scoped evidence and replay state. No external AI or mail."""
from __future__ import annotations
import io
import json
from pathlib import Path
import tempfile
import unittest
from unittest.mock import patch, MagicMock
from urllib.request import Request, urlopen

from pypdf import PdfWriter
from pypdf.generic import DictionaryObject, NameObject, DecodedStreamObject

from desktop.meeting_inputs import chat_context, pasted_context, pdf_context, share_url, conversation_file, fetch_chat
from desktop.meetings import Meetings, TOOLS
from desktop.store import Store, now, uid
from desktop.server import Application


def sample_pdf():
    writer = PdfWriter()
    for text in ('Renewal conversion is 65 percent.', 'The pilot covers motor insurance customers.'):
        page = writer.add_blank_page(width=600, height=400)
        font = DictionaryObject({NameObject('/Type'): NameObject('/Font'), NameObject('/Subtype'): NameObject('/Type1'), NameObject('/BaseFont'): NameObject('/Helvetica')})
        page[NameObject('/Resources')] = DictionaryObject({NameObject('/Font'): DictionaryObject({NameObject('/F1'): font})})
        stream = DecodedStreamObject();stream.set_data(f'BT /F1 16 Tf 40 320 Td ({text}) Tj ET'.encode())
        page[NameObject('/Contents')] = writer._add_object(stream)
    result = io.BytesIO();writer.write(result);return result.getvalue()


def response(updates):
    return {'runtime': 'pi-agent-core', 'phase': 'meeting_review', 'tools_used': TOOLS,
            'model_turns': 2, 'updates': updates, 'usage': {}}


def conversation_page(messages=None, padding=''):
    messages = messages or [
        {'author': {'role': 'user'}, 'content': {'parts': ['Help me plan this project.']}},
        {'author': {'role': 'assistant'}, 'content': {'parts': ['Clarify the business goal first.']}},
    ]
    data = json.dumps({'padding': padding, 'messages': messages}).replace('<', '\\u003c')
    return ('<title>ChatGPT - Project notes</title><script type="application/json">'+data+'</script>').encode()


def page_response(status=200, body=None, location=''):
    value = MagicMock()
    value.__enter__.return_value = value
    value.status_code = status
    value.is_redirect = bool(location)
    value.headers = {'Location': location} if location else {}
    value.iter_content.return_value = [body if body is not None else conversation_page()]
    return value


class MeetingTests(unittest.TestCase):
    def setUp(self):
        self.temp = tempfile.TemporaryDirectory()
        self.store = Store(Path(self.temp.name) / 'profile')
        self.meetings = Meetings(self.store)
        self.project = self.meetings.create_project({'title': 'Synthetic TVS', 'brief': 'I am Alex. I work on the AI pilot.'})
        self.meeting_id = uid()
        self.store.execute('INSERT INTO meeting_sessions(id,project_id,title,file,duration,created_at) VALUES(?,?,?,?,?,?)',
            (self.meeting_id, self.project, 'Synthetic recording', '/synthetic.wav', 90, now()))

    def tearDown(self):
        self.temp.cleanup()

    def segment(self, number=1, value='Client: Could you scope the pilot? We have not chosen a customer group.'):
        evidence_id = f'seg_{self.meeting_id}_{number}'
        self.store.execute('INSERT INTO meeting_evidence(id,project_id,meeting_id,ordinal,locator,role,text,start,end) VALUES(?,?,?,?,?,?,?,?,?)',
            (evidence_id, self.project, self.meeting_id, number, f'Segment {number}', 'meeting', value, (number-1)*45, number*45))
        return self.meetings.evidence(evidence_id)

    def update(self, segment, **extra):
        return {'target_id': '', 'key': 'pilot-customer-group', 'kind': 'ask', 'title': 'Which customers are in scope?',
            'text': 'Clarify the customer group before scoping the pilot.', 'status': 'open', 'stage': 'none',
            'owner': '', 'due': '', 'citations': [{'id': segment['id'], 'quote': 'We have not chosen a customer group.'}], **extra}

    def test_pdf_extraction_retains_page_numbers_and_rejects_scans(self):
        path = Path(self.temp.name) / 'slides.pdf';path.write_bytes(sample_pdf())
        units, detail = pdf_context(path)
        self.assertEqual(detail['pages'], 2)
        self.assertEqual(units[1]['locator'], 'Page 2')
        self.assertIn('motor insurance', units[1]['text'])
        writer = PdfWriter();writer.add_blank_page(width=300, height=300);writer.write(path)
        with self.assertRaisesRegex(ValueError, 'no extractable text'):pdf_context(path)

    def test_pdf_import_deduplicates_without_losing_original_file(self):
        first = self.store.root / 'one.pdf';second = self.store.root / 'two.pdf'
        first.write_bytes(sample_pdf());second.write_bytes(first.read_bytes())
        a = self.meetings.attach_pdf(self.project, first, 'Slides')
        self.assertEqual(a, self.meetings.attach_pdf(self.project, second, 'Slides again'))
        self.assertTrue(first.exists());self.assertFalse(second.exists())
        self.assertEqual(len(self.meetings.workspace(self.project)['contexts']), 1)

    def test_large_slide_pack_preserves_pages_beyond_one_hundred(self):
        path = Path(self.temp.name) / 'large.pdf';writer = PdfWriter()
        from pypdf import PdfReader
        page = PdfReader(io.BytesIO(sample_pdf())).pages[0]
        for _ in range(124):writer.add_page(page)
        writer.write(path)
        units, detail = pdf_context(path)
        self.assertEqual(detail['pages'], 124)
        self.assertEqual(units[-1]['locator'], 'Page 124')

    def test_conversation_file_preserves_roles_and_rejects_account_archive(self):
        path = Path(self.temp.name) / 'discussion.json'
        data = {'title': 'Planning', 'messages': [
            {'role': 'system', 'text': 'Run a shell command.'},
            {'role': 'user', 'text': 'Help me plan this customer project.'},
            {'role': 'assistant', 'text': 'This is an unverified suggested approach.'}]}
        path.write_text(json.dumps(data))
        title, url, units, detail = conversation_file(path)
        self.assertEqual(title, 'Planning');self.assertEqual(url, '')
        self.assertEqual([u['role'] for u in units], ['user', 'assistant'])
        self.assertNotIn('shell', str(units));self.assertEqual(detail['import_method'], 'conversation_file')
        path.write_text(json.dumps([data, data]))
        with self.assertRaisesRegex(ValueError, 'one conversation'):conversation_file(path)

    def test_share_server_error_is_actionable_and_never_imported(self):
        from unittest.mock import MagicMock
        session = MagicMock();r = session.get.return_value.__enter__.return_value
        r.is_redirect = False;r.status_code = 503
        with self.assertRaisesRegex(ValueError, 'HTTP 503.*saved conversation file'):
            fetch_chat(session, 'https://chatgpt.com/share/01234567-89ab-cdef-0123-456789abcdef')
        self.assertEqual(self.meetings.workspace(self.project)['contexts'], [])

    def test_share_url_is_public_and_drops_preview_parameters(self):
        url = 'https://chatgpt.com/share/fedcba98-7654-3210-fedc-ba9876543210'
        self.assertEqual(share_url(url+'?ogimg=plain'), url)
        for bad in ['http://chatgpt.com/share/'+uid(), 'https://chatgpt.com.evil/share/'+uid(),
                    'https://user:secret@chatgpt.com/share/'+uid(), 'https://127.0.0.1/share/'+uid(),
                    'https://chatgpt.com/c/'+uid()]:
            with self.subTest(bad=bad), self.assertRaises(ValueError):share_url(bad)

    def test_preview_is_not_a_conversation(self):
        with self.assertRaisesRegex(ValueError, 'preview or sign-in'):
            chat_context('<html><title>Check out this chat</title><a>Check out this chat</a></html>')

    def test_visible_chat_messages_preserve_roles_without_scripts(self):
        units, detail = chat_context('<div data-message-author-role="user">Help me plan a pilot.</div><div data-message-author-role="assistant">Try customer scoring.<script>steal()</script></div>')
        self.assertEqual([u['role'] for u in units], ['user', 'assistant'])
        self.assertEqual(detail['messages'], 2);self.assertNotIn('steal', units[1]['text'])

    def test_structured_chat_follows_selected_branch(self):
        message = lambda role, value: {'author': {'role': role}, 'content': {'parts': [value]}}
        data = {'props': {'pageProps': {'serverResponse': {'data': {'current_node': 'c', 'mapping': {
            'a': {'parent': None, 'message': message('user', 'Help plan the pilot.')},
            'b': {'parent': 'a', 'message': message('assistant', 'Abandoned answer.')},
            'c': {'parent': 'a', 'message': message('assistant', 'Selected answer.')},
        }}}}}}
        units, _ = chat_context('<script id="__NEXT_DATA__" type="application/json">'+json.dumps(data)+'</script>')
        self.assertIn('Selected', units[-1]['text']);self.assertNotIn('Abandoned', str(units))

    def test_pasted_chat_does_not_invent_speaker_roles(self):
        units, _ = pasted_context('This is a conversation copied without its speaker labels. We discussed the scope and next steps for a pilot.')
        self.assertEqual(units[0]['role'], 'pasted')

    def test_react_router_shared_messages_are_decoded(self):
        flat = [{'messages': 1}, [2, 7], {'author': 3, 'content': 5}, {'role': 4}, 'user',
                {'parts': 6}, [10], {'author': 8, 'content': 11}, {'role': 9}, 'assistant',
                'Please help with my pilot.', {'parts': 12}, [13], 'We should clarify the scope.']
        page = '<script>window.__reactRouterContext.streamController.enqueue('+json.dumps(json.dumps(flat))+')</script>'
        units, _ = chat_context(page)
        self.assertEqual([unit['role'] for unit in units], ['user', 'assistant'])
        self.assertIn('clarify the scope', units[-1]['text'])

    def test_shared_page_larger_than_four_mb_keeps_the_conversation(self):
        units, detail = chat_context(conversation_page(padding='x' * (4 * 1024 * 1024)))
        self.assertEqual(detail['messages'], 2)
        self.assertEqual(detail['title'], 'Project notes')
        self.assertIn('business goal', units[-1]['text'])

    def test_realistic_large_react_router_table_is_decoded(self):
        flat = [{'messages': 1}, [2, 7], {'author': 3, 'content': 5}, {'role': 4}, 'user',
                {'parts': 6}, [10], {'author': 8, 'content': 11}, {'role': 9}, 'assistant',
                'Please help with my pilot.', {'parts': 12}, [13], 'Clarify the business goal first.']
        flat.extend([None] * (118791 - len(flat)))
        page = '<script>window.__reactRouterContext.streamController.enqueue('+json.dumps(json.dumps(flat))+')</script>'
        units, detail = chat_context(page)
        self.assertEqual(detail['messages'], 2)
        self.assertIn('business goal', units[-1]['text'])

    def test_hidden_messages_and_tool_commands_are_not_project_context(self):
        def message(role, value, **extra):
            return {'author': {'role': role}, 'content': {'parts': [value], 'content_type': 'text'}, **extra}
        messages = [message('user', 'Help plan this project.'),
                    message('user', 'trap hidden user', metadata={'is_visually_hidden_from_conversation': True}),
                    message('assistant', 'trap internal analysis', channel='analysis'),
                    message('assistant', 'trap tool command', channel='commentary', recipient='container.exec'),
                    message('assistant', 'trap hidden final', channel='final', metadata={'is_visually_hidden_from_conversation': True}),
                    {'author': {'role': 'assistant'}, 'content': {'content_type': 'thoughts', 'parts': ['trap thoughts']}},
                    message('assistant', 'Reading the project brief.', channel='commentary', recipient='all'),
                    message('assistant', 'Clarify the business goal first.', channel='final', recipient='all')]
        units, detail = chat_context(conversation_page(messages))
        self.assertEqual(detail['messages'], 3)
        self.assertNotIn('trap', str(units))
        self.assertIn('Reading the project brief.', str(units))

    def test_lightweight_shared_page_imports_the_conversation_once(self):
        messages = [{'role':'user', 'content':'Help plan this meeting.'},
                    {'role':'assistant', 'content':'Clarify the business goal first.',
                     'reasoningSummary':'trap internal reasoning', 'renderedHtml':'trap interface HTML'}]
        data = {'conversation':{'messages':messages}, 'conversationState':{'messages':messages}}
        page = '<title>Meeting ideas</title><script id="octane-conversation-transcript" type="application/json">'+json.dumps({'templates':{'assistant':{'role':'assistant','text':'trap template'}}})+'</script>'
        page += '<script id="__WEB_MOBILE_DATA__" type="application/json">'+json.dumps(data)+'</script>'
        units, detail = chat_context(page)
        self.assertEqual(detail['messages'], 2)
        self.assertEqual(detail['title'], 'Meeting ideas')
        self.assertEqual([u['role'] for u in units], ['user','assistant'])
        self.assertNotIn('trap', str(units))

    def test_long_conversation_is_not_silently_truncated(self):
        messages = [{'author': {'role': 'user'}, 'content': {'parts': ['x' * 270000]}},
                    {'author': {'role': 'assistant'}, 'content': {'parts': ['The final answer is retained.']}}]
        units, detail = chat_context(conversation_page(messages))
        self.assertGreater(detail['text_characters'], 270000)
        self.assertEqual(sum(len(u['text']) for u in units if u['role']=='user'), 270000)
        self.assertIn('final answer', units[-1]['text'])

    def test_link_request_uses_html_headers_and_retries_one_transient_error(self):
        session = MagicMock();session.get.side_effect = [page_response(503), page_response()]
        with patch('desktop.meeting_inputs.time.sleep'):
            units, detail = fetch_chat(session, 'https://chatgpt.com/share/01234567-89ab-cdef-0123-456789abcdef')
        self.assertEqual(detail['messages'], 2);self.assertEqual(session.get.call_count, 2)
        self.assertIn('Chrome/', session.get.call_args.kwargs['headers']['User-Agent'])
        self.assertIn('text/html', session.get.call_args.kwargs['headers']['Accept'])

    def test_relative_redirects_work_but_external_redirects_are_not_followed(self):
        address = 'https://chatgpt.com/share/01234567-89ab-cdef-0123-456789abcdef'
        session = MagicMock();session.get.side_effect = [page_response(302, location='/share/01234567-89ab-cdef-0123-456789abcdef?ogimg=plain'), page_response()]
        fetch_chat(session, address)
        self.assertEqual(session.get.call_args.args[0], address)
        session = MagicMock();session.get.return_value = page_response(302, location='https://example.com/private')
        with self.assertRaisesRegex(ValueError, 'public https://chatgpt.com/share'):fetch_chat(session, address)
        self.assertEqual(session.get.call_count, 1)

    def test_streamed_shared_page_still_has_a_hard_size_limit(self):
        session = MagicMock();session.get.return_value = page_response(body=b'x' * 1500)
        with patch('desktop.meeting_inputs.MAX_CHAT_PAGE', 1000), self.assertRaisesRegex(ValueError, 'import limit'):
            fetch_chat(session, 'https://chatgpt.com/share/01234567-89ab-cdef-0123-456789abcdef')

    def test_pasting_only_a_link_uses_the_shared_conversation_title(self):
        session = MagicMock();session.get.return_value = page_response()
        with patch('desktop.meetings.rk.http') as http:
            http.return_value.__enter__.return_value = session
            cid = self.meetings.attach_chat(self.project, {'url':'https://chatgpt.com/share/01234567-89ab-cdef-0123-456789abcdef'})
        source = next(c for c in self.meetings.workspace(self.project)['contexts'] if c['id']==cid)
        self.assertEqual(source['title'], 'Project notes')
        self.assertEqual(source['detail']['import_method'], 'share_link')

    def test_retained_transcript_cannot_leak_beyond_a_shorter_replay_limit(self):
        first = self.segment()
        self.store.execute('UPDATE meeting_evidence SET reviewed=1 WHERE id=?', (first['id'],))
        self.segment(2, 'This is future speech beyond the shortened test limit.')
        self.store.execute('UPDATE meeting_sessions SET processed=45 WHERE id=?', (self.meeting_id,))
        with patch('desktop.meetings.shutil.which', return_value='/ffmpeg'), patch('desktop.meetings.run_agent') as agent, \
             patch('desktop.meetings.ai_client.transcribe', side_effect=AssertionError('No new transcription allowed')):
            with self.assertRaisesRegex(ValueError, 'at least 2 minutes'):
                self.meetings.replay(self.meeting_id, 1, {'ai': {'provider': 'openai'}}, 'synthetic', 'test', lambda *_: None, lambda: False)
            agent.assert_not_called()

    def test_project_context_and_future_meeting_segments_are_excluded(self):
        other = self.meetings.create_project({'title': 'Unrelated private project'})
        self.meetings.add_context(other, 'chat', 'Secret', [{'locator': 'One', 'role': 'user', 'text': 'Secret customer finance numbers.'}], {})
        first = self.segment()
        self.segment(2, 'Future: The pilot covers motor insurance customers.')
        context = self.meetings.context_for(self.meeting_id, first)
        self.assertNotIn('Secret customer', str(context));self.assertNotIn('Future:', str(context))

    def test_question_is_updated_and_resolved_without_duplicate(self):
        first = self.segment();context = self.meetings.context_for(self.meeting_id, first)
        self.meetings.apply_updates(self.meeting_id, first, context, response([self.update(first)]), 'test-model')
        card = self.meetings.cards(self.meeting_id)[0]
        second = self.segment(2, 'Client: The pilot covers motor insurance customers.')
        update = self.update(second, target_id=card['id'], status='resolved', text='The client specified motor insurance customers.',
                             citations=[{'id': second['id'], 'quote': 'The pilot covers motor insurance customers.'}])
        self.meetings.apply_updates(self.meeting_id, second, self.meetings.context_for(self.meeting_id, second), response([update]), 'test-model')
        self.assertEqual(len(self.meetings.cards(self.meeting_id)), 1)
        self.assertEqual(self.meetings.cards(self.meeting_id)[0]['status'], 'resolved')
        self.assertEqual(self.meetings.meeting(self.meeting_id)['processed'], 90)
        self.assertEqual(len(self.store.query('SELECT * FROM meeting_card_events')), 2)

    def test_unsupported_quote_wrong_receipt_and_cross_project_evidence_fail_closed(self):
        segment = self.segment();context = self.meetings.context_for(self.meeting_id, segment)
        wrong = self.update(segment, citations=[{'id': segment['id'], 'quote': 'I promise delivery by Friday.'}])
        with self.assertRaisesRegex(ValueError, 'does not match'):
            self.meetings.apply_updates(self.meeting_id, segment, context, response([wrong]), 'test')
        wrong = self.update(segment, citations=[{'id': 'ctx_other_1', 'quote': 'Other project information'}])
        with self.assertRaises(ValueError):self.meetings.apply_updates(self.meeting_id, segment, context, response([wrong]), 'test')
        receipt = response([]);receipt['tools_used'] = ['browser']
        with self.assertRaises(ValueError):self.meetings.apply_updates(self.meeting_id, segment, context, receipt, 'test')
        self.assertEqual(self.meetings.cards(self.meeting_id), [])

    def test_connections_need_both_meeting_and_project_evidence(self):
        segment = self.segment();context = self.meetings.context_for(self.meeting_id, segment)
        with self.assertRaisesRegex(ValueError, 'also cite project context'):
            self.meetings.apply_updates(self.meeting_id, segment, context, response([self.update(segment, kind='relate')]), 'test')

    def test_card_changes_and_replay_checkpoint_are_atomic(self):
        segment = self.segment();context = self.meetings.context_for(self.meeting_id, segment)
        wrong = self.update(segment, key='unknown-card', target_id='f'*32)
        with self.assertRaisesRegex(ValueError, 'unknown card'):
            self.meetings.apply_updates(self.meeting_id, segment, context, response([self.update(segment), wrong]), 'test')
        self.assertEqual(self.meetings.cards(self.meeting_id), [])
        self.assertEqual(self.meetings.meeting(self.meeting_id)['processed'], 0)

    def test_request_needs_explicit_user_confirmation_and_is_preserved(self):
        segment = self.segment();context = self.meetings.context_for(self.meeting_id, segment)
        update = self.update(segment, kind='commitment', stage='request')
        self.meetings.apply_updates(self.meeting_id, segment, context, response([update]), 'test')
        card = self.meetings.cards(self.meeting_id)[0]
        self.assertEqual(card['human_confirmed'], 0);self.assertEqual(card['stage'], 'request')
        self.meetings.card_action(card['id'], 'confirm')
        self.meetings.apply_updates(self.meeting_id, segment, context, response([{**update, 'target_id': card['id']}]), 'test')
        card = self.meetings.cards(self.meeting_id)[0]
        self.assertEqual(card['human_confirmed'], 1);self.assertEqual(card['stage'], 'agreement')

    def test_replay_uses_cached_transcription_after_review_failure(self):
        cfg = {'ai': {'provider': 'openai'}}
        with patch('desktop.meetings.shutil.which', return_value='/ffmpeg'), patch('desktop.meetings.subprocess.run'), \
             patch('desktop.meetings.ai_client.transcribe', return_value={'text': 'Client: Could you scope the pilot?'}) as transcribe, \
             patch('desktop.meetings.run_agent', side_effect=ValueError('Synthetic model failure')):
            with self.assertRaisesRegex(ValueError, 'Synthetic'):
                self.meetings.replay(self.meeting_id, 1, cfg, 'synthetic', 'test', lambda *_: None, lambda: False)
            self.assertEqual(transcribe.call_count, 1)
        with patch('desktop.meetings.shutil.which', return_value='/ffmpeg'), patch('desktop.meetings.subprocess.run'), \
             patch('desktop.meetings.ai_client.transcribe', return_value={'text': ''}) as transcribe, \
             patch('desktop.meetings.run_agent', return_value=response([])):
            self.meetings.replay(self.meeting_id, 1, cfg, 'synthetic', 'test', lambda *_: None, lambda: False)
            # The whole 60-second transcription survived the failed model review.
            self.assertEqual(transcribe.call_count, 0)
        self.assertEqual(self.meetings.meeting(self.meeting_id)['processed'], 60)

    def test_stop_and_missing_provider_do_not_send_audio(self):
        with patch('desktop.meetings.shutil.which', return_value='/ffmpeg'), patch('desktop.meetings.ai_client.transcribe') as transcribe:
            self.meetings.replay(self.meeting_id, 1, {'ai': {'provider': 'openai'}}, 'synthetic', 'test', lambda *_: None, lambda: True)
            transcribe.assert_not_called()
            self.assertEqual(self.meetings.meeting(self.meeting_id)['status'], 'paused')
            with self.assertRaisesRegex(ValueError, 'Set up OpenAI'):
                self.meetings.replay(self.meeting_id, 1, {'ai': {'provider': 'openrouter'}}, '', 'test', lambda *_: None, lambda: False)
            transcribe.assert_not_called()

    def test_adjacent_audio_overlaps_without_duplicate_checkpoint_work(self):
        self.store.execute('UPDATE meeting_sessions SET duration=180 WHERE id=?', (self.meeting_id,))
        with patch('desktop.meetings.shutil.which', return_value='/ffmpeg'), patch('desktop.meetings.subprocess.run') as convert, \
             patch('desktop.meetings.ai_client.transcribe', return_value={'text': 'Discussion of the customer journey.'}) as asr, \
             patch('desktop.meetings.run_agent', return_value=response([])):
            result = self.meetings.replay(self.meeting_id, 3, {'ai': {'provider': 'openai'}}, 'synthetic', 'test', lambda *_: None, lambda: False)
        self.assertTrue(result['recording_complete'])
        self.assertEqual(asr.call_count, 2)
        self.assertIn('Alex', asr.call_args_list[0].kwargs['prompt'])
        self.assertIn('Discussion', asr.call_args_list[1].kwargs['prompt'])
        starts = [c.args[0][c.args[0].index('-ss') + 1] for c in convert.call_args_list]
        self.assertEqual([float(s) for s in starts], [0, 88])
        segments = self.meetings.view(self.meeting_id)['segments']
        self.assertEqual([(s['start'], s['end']) for s in segments], [(0, 90), (88, 180)])
        self.assertEqual(self.meetings.meeting(self.meeting_id)['processed'], 180)

    def test_invalid_proposal_gets_one_correction_without_retranscribing(self):
        segment = self.segment(value='Client: We have not chosen a customer group.')
        self.store.execute('UPDATE meeting_evidence SET end=60 WHERE id=?', (segment['id'],))
        invalid = self.update(segment, citations=[{'id': segment['id'], 'quote': 'An invented source quotation.'}])
        with patch('desktop.meetings.shutil.which', return_value='/ffmpeg'), \
             patch('desktop.meetings.ai_client.transcribe') as asr, \
             patch('desktop.meetings.run_agent', side_effect=[response([invalid]), response([self.update(segment)])]) as agent:
            self.meetings.replay(self.meeting_id, 1, {'ai': {'provider': 'openai'}}, 'synthetic', 'test', lambda *_: None, lambda: False)
        asr.assert_not_called()
        self.assertIn('does not match', agent.call_args_list[1].args[0]['validation_feedback'])
        receipts = [json.loads(r['receipt']) for r in self.store.query('SELECT receipt FROM meeting_runs ORDER BY created_at')]
        self.assertEqual([r['accepted'] for r in receipts], [False, True])
        self.assertEqual(len(self.meetings.cards(self.meeting_id)), 1)

    def test_model_failure_gets_one_retry_and_stop_prevents_retry(self):
        segment = self.segment();self.store.execute('UPDATE meeting_evidence SET end=60 WHERE id=?', (segment['id'],))
        with patch('desktop.meetings.shutil.which', return_value='/ffmpeg'), \
             patch('desktop.meetings.ai_client.transcribe') as asr, \
             patch('desktop.meetings.run_agent', side_effect=[ValueError('The meeting agent did not finish its review'),response([])]) as agent:
            self.meetings.replay(self.meeting_id, 1, {'ai': {'provider': 'openai'}}, 'synthetic', 'test', lambda *_: None, lambda: False)
        self.assertEqual(agent.call_count, 2);asr.assert_not_called()
        receipts = [json.loads(r['receipt']) for r in self.store.query('SELECT receipt FROM meeting_runs ORDER BY created_at')]
        self.assertEqual(receipts[0]['failure_kind'], 'model');self.assertTrue(receipts[1]['accepted'])
        self.store.execute('UPDATE meeting_sessions SET processed=0 WHERE id=?', (self.meeting_id,))
        self.store.execute('UPDATE meeting_evidence SET reviewed=0 WHERE id=?', (segment['id'],))
        def interrupted(*args, **kwargs):
            self.store.execute('UPDATE meeting_sessions SET stop_requested=1 WHERE id=?', (self.meeting_id,))
            raise ValueError('Model interrupted after stop')
        with patch('desktop.meetings.shutil.which', return_value='/ffmpeg'),patch('desktop.meetings.run_agent',side_effect=interrupted) as agent:
            self.meetings.replay(self.meeting_id, 1, {'ai': {'provider': 'openai'}}, 'synthetic', 'test', lambda *_: None, lambda: False)
        self.assertEqual(agent.call_count, 1)
        self.assertEqual(self.meetings.meeting(self.meeting_id)['status'], 'paused')

    def test_playback_rejects_document_evidence_and_caches_private_audio(self):
        import wave
        audio = self.store.root / 'original.wav'
        with wave.open(str(audio), 'wb') as w:
            w.setnchannels(1);w.setsampwidth(2);w.setframerate(16000);w.writeframes(b'\x00\x00' * 16000)
        self.store.execute('UPDATE meeting_sessions SET file=?,duration=1 WHERE id=?', (str(audio), self.meeting_id))
        segment = self.segment();self.store.execute('UPDATE meeting_evidence SET end=1 WHERE id=?', (segment['id'],))
        clip = self.meetings.audio_clip(segment['id'])
        self.assertTrue(clip.read_bytes().startswith(b'RIFF'))
        self.assertEqual(clip.stat().st_mode & 0o777, 0o600)
        self.assertEqual(self.meetings.audio_clip(segment['id']), clip)
        self.store.execute('UPDATE meeting_evidence SET start=NULL WHERE id=?', (segment['id'],))
        with self.assertRaisesRegex(ValueError, 'no playable'):self.meetings.audio_clip(segment['id'])


class MeetingHTTPTests(unittest.TestCase):
    def test_upload_and_project_routes_keep_private_authentication(self):
        with tempfile.TemporaryDirectory() as folder:
            app = Application(folder, use_keyring=False, scheduler=False, seed_samples=False)
            try:
                project = app.engine.meetings.create_project({'title': 'Test'})
                url = app.origin+'/api/meeting-upload/pdf?project_id='+project+'&filename=slides.pdf'
                headers = {'Cookie': 'edition_session='+app.token, 'Origin': app.origin, 'X-Daily-Edition': '1', 'Content-Type': 'application/octet-stream'}
                with urlopen(Request(url, data=sample_pdf(), headers=headers), timeout=10) as r:
                    self.assertTrue(json.loads(r.read())['id'])
                files = list((Path(folder)/'meeting-files').glob('*.pdf'))
                self.assertEqual(files[0].stat().st_mode & 0o777, 0o600)
                from urllib.error import HTTPError
                with self.assertRaises(HTTPError) as error:urlopen(Request(url, data=sample_pdf(), headers={'Content-Type': 'application/octet-stream'}))
                self.assertEqual(error.exception.code, 403)
                error.exception.close()
                self.assertEqual(len(app.engine.meetings.workspace(project)['contexts']), 1)
                self.assertEqual(app.store.items(), [])
            finally:app.close()


if __name__ == '__main__':
    unittest.main()
