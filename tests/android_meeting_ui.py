"""Exercise the actual WebView UI from an APK with a synthetic native bridge.

Requires Python Playwright and Chromium. No Android device or network needed.
python tests/android_meeting_ui.py --apk path/to/app.apk [--screens path/to/folder]
"""
import argparse
from pathlib import Path
import shutil
from zipfile import ZipFile

from playwright.sync_api import expect, sync_playwright


BASE = 'https://appassets.androidplatform.net/assets/'
MIME = {'html': 'text/html', 'js': 'application/javascript', 'css': 'text/css', 'svg': 'image/svg+xml'}
VIEWS = ['all', 'transcript', 'assistant', 'files']
SIZES = [(390, 690, 'dark'), (320, 650, 'light'), (740, 360, 'dark')]

# NativeHost only supplies data and records operations. All rendering, interaction,
# state management and routing come from the app in the supplied APK.
BRIDGE = r"""
(() => {
  const now = Date.now(), started = now - 522000, pid = '1'.repeat(32);
  const project = {id:pid, title:'Portfolio review', web_mode:'ask', brief:'Hidden brief for regression test'};
  const meetings = ['Pricing exceptions','Weekly review','Data handoff'].map((title,i) => ({
    id:String(i+2).repeat(32), title, project_id:pid, status:'done', capture_active:0,
    created_at:started-(i+1)*86400000, duration:522
  }));
  const phrases = [
    'We’re waiting for the last two balances.',
    'If the file lands by noon, we can still make Friday’s upload.',
    'Can someone confirm who signs off if those numbers change?'
  ];
  const segments = phrases.map((text,i) => ({
    text, id:'seg_'+i, ordinal:i+1, locator:'Recording', start:480+15*i,
    end:Math.min(522,495+15*i), captured_at:started+[495000,510000,520000][i], transcribed:1
  }));
  const cite = i => ({id:segments[i].id, quote:segments[i].text});
  const questions = [{
    id:'7'.repeat(32), created_at:started+511000, elapsed:510, status:'done',
    question:'What’s blocking Friday’s upload?',
    answer:'Two balances are still missing. The team needs the file by noon to verify them before Friday.',
    citations:[cite(0),cite(1)]
  }];
  const cards = [
    {id:'9'.repeat(32), kind:'ask', status:'open', updated_at:started+521000,
     timeline_at:segments[2].captured_at, source_end:segments[2].end, earlier:false,
     title:'Who signs off if the balances change after noon?', text:'Confirm the reviewer before the upload.',
     citations:[cite(2)]},
    {id:'e'.repeat(32), kind:'ask', status:'open', updated_at:started+521500,
     timeline_at:started+60000, source_end:60, earlier:true,
     title:'Who maintains the inventory?', text:'Confirm the owner.', citations:[]},
    {id:'a'.repeat(32), kind:'ask', status:'resolved', updated_at:started+490000,
     timeline_at:segments[1].captured_at, source_end:segments[1].end, earlier:true,
     title:'When is the file due?', text:'By noon.', citations:[cite(1)]}
  ];
  window.requests = [];
  window.moreCards = [];
  window.extraIdeas = () => {
    ['say','observe','challenge','clarify','understand','relate','commitment','check'].forEach((kind,i)=>{
      cards.push({...cards[0],id:'f'.repeat(31)+i,kind,source_end:390+i*15,title:'An earlier '+kind+' idea',
        earlier:true,text:'Background for '+kind,timeline_at:started+390000+i*15000});
    });
  };
  window.reviseIdea = () => Object.assign(cards[0],{proposal_count:2,status:'resolved'});
  window.longHistory = () => {
    for(let i=0;i<64;i++) questions.push({...questions[0],id:(i+100).toString(16).padStart(32,'0'),
      question:'Private topic '+i,created_at:Date.now()+i,answer:i!==63?'Short answer.':
        'The deadline is noon.\n\n'+'Check the file before the cutoff. '.repeat(13)});
    Object.assign(questions[12],{status:'error',error:'Service unavailable',answer:''});
    window.finishRetry=()=>Object.assign(questions[12],{status:'done',answer:'Recovered private answer.'});
  };
  window.replay = () => {
    // Generic clips, suggestions and private exchanges. No customer data.
    Object.assign(meetings[0],{duration:2100,capture_active:1,status:'listening'});
    const clips=Array.from({length:140},(_,i)=>({id:'seg_replay_'+i,ordinal:i+1,
      start:i*15,end:(i+1)*15,transcribed:1,captured_at:started+(i+1)*15000,text:'Line '+(i+1)}));
    segments.splice(0,segments.length,...clips);
    Object.assign(segments[59],{transcribed:0,text:'',reason:'retrying'});
    window.backfill=()=>Object.assign(segments[59],{transcribed:1,text:'A recovered line. '.repeat(22),reason:'speech'});
    const ideas=Array.from({length:28},(_,i)=>({...cards[0],id:(i+201).toString(16).padStart(32,'0'),
      title:'Idea '+(i+1),proposal_count:1,status:'open',earlier:i<26,
      citations:[cite(i*5)],source_end:clips[i*5].end,timeline_at:clips[i*5].captured_at}));
    cards.splice(0,cards.length,...ideas.reverse());
    const turns=Array.from({length:9},(_,i)=>({...questions[0],id:(i+301).toString(16).padStart(32,'0'),
      question:'Private follow-up '+i,discussion_id:i<7?cards[i].id:null,
      discussion_title:i<7?cards[i].title:null,created_at:Date.now()+i}));
    questions.splice(0,questions.length,...turns);
  };
  window.allowReply = allowed => questions.at(-1).can_follow_up = allowed;
  window.addSilence = () => {
    for (let i=0;i<4;i++) segments.push({
      id:'silence_'+i, ordinal:i+4, text:'', transcribed:i===3 ? 0 : 1,
      start:522+i*15, end:537+i*15, captured_at:started+(537+i*15)*1000
    });
    meetings[0].duration = 582;
  };
  function respond(x) {
    switch (x.op) {
      case 'home': return {key_present:true, shared:[], active:[], projects:[
        {...project, meetings:meetings.length, last_call:meetings[0].created_at},
        {id:'b'.repeat(32), title:'Operations', meetings:0, last_call:0},
        {id:'c'.repeat(32), title:'Quarterly planning and cross-team resource allocation',
         meetings:12, last_call:now-259200000}
      ]};
      case 'project': return {project, sessions:meetings, contexts:[
        {id:'8'.repeat(32),kind:'chat',title:'Planning',first_id:'ctx_plan',meetings:[],
         detail:'{"format":"claude-json","messages":10}'}
      ]};
      case 'start':
        meetings.unshift({id:'0'.repeat(32), title:x.title, project_id:pid,
          created_at:started, duration:522, status:'listening', capture_active:1});
        return {meeting_id:meetings[0].id};
      case 'meeting': {
        const shown = cards.filter(c => c.status !== 'dismissed');
        const waiting = segments.filter(s => !s.transcribed).length;
        return {meeting:{focus:null,web_mode:project.web_mode,meeting_context:1,project_context:0,
          ...meetings.find(m=>m.id===x.id)},files:[],project_file_count:1,questions:questions.slice(-40),
          question_total:questions.length,cards:shown,
          card_total:shown.length+window.moreCards.filter(c=>c.status!=='dismissed').length, segments:segments.slice(-50).reverse(),
          transcribed_through:waiting ? 567 : meetings[0].duration,
          transcription_pending:waiting, pending:waiting};
      }
      case 'older_transcript':
        return segments.filter(s=>s.ordinal<x.before).slice(-50).reverse();
      case 'retry_question':
        if(x.id!==questions[12].id)throw Error('Retry targeted the wrong question');
        questions[12].status='queued';
        return {};
      case 'older_questions': {
        const end=x.before?questions.findIndex(q=>q.id===x.before):questions.length;
        if(end<0)throw Error('Bad question cursor');
        return questions.slice(0,end).filter(q=>!x.discussion_id||q.discussion_id===x.discussion_id).slice(-40);
      }
      case 'suggestion_changes': return [
        {...cards[0],id:'update',title:'The reviewer confirmed.',citations:[cite(1)]},
        {...cards[0],id:'original',status:'open'}];
      case 'older_cards': return window.moreCards.filter(c=>c.status!=='dismissed');
      case 'source': return {...segments.find(s=>s.id===x.id), meeting_id:meetings[0].id,
                             role:'meeting', source_title:'Tape review'};
      case 'meeting_intent':
        Object.assign(meetings.find(m=>m.id===x.meeting_id),{user_role:x.user_role,user_goal:x.user_goal});
        return {ok:true};
      case 'set_topic': {
        const m=meetings.find(m=>m.id===x.meeting_id);
        const card=cards.find(c=>c.id===x.discussion_id);
        if (!m || (x.discussion_id!=='' && !card)) throw Error('Unknown selection');
        m.focus=card ? {id:card.id,title:card.title} : null;
        return {};
      }
      case 'ask':
        questions.push({...questions[0], id:String(questions.length+4).repeat(32),
          question:x.question, created_at:Date.now(),
          answer:'Ask the reviewer to confirm before noon.', citations:[cite(2)],
          discussion_id:x.discussion_id,
          discussion_title:cards.find(c=>c.id===x.discussion_id)?.title});
        // Reprocessing the original suggestion must not move it after this follow-up.
        cards[0].updated_at=Date.now()+500;
        return {question_id:questions.at(-1).id};
      case 'card_action':
        if (!['dismiss','undo'].includes(x.action)) throw Error(x.action);
        [...cards,...window.moreCards].find(c=>c.id===x.id).status = x.action==='dismiss' ? 'dismissed' : 'open';
        if (x.action==='dismiss' && meetings[0].focus?.id===x.id) meetings[0].focus=null;
        return {};
      case 'stop':
        Object.assign(meetings[0], {capture_active:0, status:'done'});
        segments.forEach(s=>{s.transcribed=1});
        return {};
      default: throw Error('Unexpected bridge operation '+x.op);
    }
  }
  window.NativeHost = {route(){}, request(id, payload) {
    const x = JSON.parse(payload);
    window.requests.push(x);
    if (x.op==='meeting_intent' && window.failIntent) {
      window.failIntent=false;
      return queueMicrotask(()=>window.nativeReply(id, {ok:false,error:'Could not save role'}));
    }
    const value = structuredClone(respond(x));
    queueMicrotask(()=>window.nativeReply(id, {ok:true, value}));
  }};
})();
"""


def serve(route, apk):
    url = route.request.url.split('#')[0].split('?')[0]
    key = 'assets/' + url.removeprefix(BASE)
    if not url.startswith(BASE) or key not in apk.namelist():
        route.abort()
        return
    route.fulfill(body=apk.read(key), content_type=MIME.get(key.rsplit('.', 1)[-1], 'application/octet-stream'))


def exercise(page, screens, width):
    errors = []
    page.on('pageerror', lambda error: errors.append(str(error)))
    page.add_init_script(BRIDGE)
    page.goto(BASE + 'index.html')
    feed = page.locator('#assistant-feed')
    tools = page.locator('#view-tools')
    latest = feed.locator('.hint').filter(has_text='Who signs off')
    question = page.locator('#question')

    def check(stage):
        assert not errors, errors
        expect(page.locator('[data-delete], #delete-dialog')).to_have_count(0)
        overflow = page.evaluate("""() => [...document.querySelectorAll(
            'html,body,#app,header,main,#view-tools,#assistant-feed,.note-bar,.title-line,'+
            '.hint,.chat,.transcript,.project,#composer,#ask-form,dialog[open]')]
            .filter(e=>e.clientWidth && e.scrollWidth>e.clientWidth+1).map(e=>e.id||e.className||e.tagName)""")
        assert not overflow, (stage, width, overflow)
        if screens:
            page.screenshot(path=str(screens / f'{width}-{stage}.png'))

    def view(name, stage):
        expect(tools.locator('button')).to_have_count(len(VIEWS))
        assert tools.locator('[data-layout]').evaluate_all('els=>els.map(e=>e.dataset.layout)') == VIEWS
        for tab in VIEWS:
            button = tools.locator(f'[data-layout="{tab}"]')
            expect(button).to_be_visible()
            expect(button).to_have_attribute('aria-pressed', str(name == tab).lower())
        expect(page.locator('[data-toggle-transcript], [data-layout=split], .reply-bar, .chat img')).to_have_count(0)
        expect(page.locator('[data-ask]:visible')).to_have_count(0)
        assert page.locator('#ask-form').evaluate('e=>e.offsetHeight<=50'), 'Keep empty composer to one row'
        text = feed.inner_text().lower()
        for removed in ('quib27', 'the quib', 'ai suggestion', 'supporting passages',
                        'earlier notes'):
            assert removed not in text, (stage, removed)
        if name == 'files':
            expect(feed.locator('.transcript,.hint,.chat')).to_have_count(0)
            expect(feed.locator('[data-choose=attachment]')).to_be_visible()
            check(stage)
            return
        if name == 'transcript':
            expect(feed.locator('.hint,.chat')).to_have_count(0)
        else:
            expect(feed.locator('.hint')).to_have_count(3)
            expect(feed).to_contain_text('When is the file due?')
            expect(feed).to_contain_text('Who maintains the inventory?')
            expect(latest.locator('.note-bar [data-action=dismiss]')).to_be_visible()
            expect(latest.locator('.note-bar [data-refs]')).to_be_visible()
            expect(latest.locator('.note-bar [data-refs]')).to_contain_text('08:42')
            expect(latest.locator('.title-line [data-discuss]')).to_be_visible()
            assert latest.locator('.note-bar').evaluate('e=>e.offsetHeight<=46'), 'Suggestion actions wrapped'
        if name == 'assistant':
            expect(feed.locator('.chat.answer [data-refs]').first).to_be_visible()
            expect(feed.locator('.transcript')).to_have_count(0)
        else:
            expect(feed.locator('.chat')).to_have_count(0)
            expect(feed).to_contain_text('the last two balances')
        check(stage)

    def close_dialogs():
        for _ in range(3):
            if not page.locator('dialog[open]').count():
                return
            page.evaluate('window.goBack()')
        expect(page.locator('dialog[open]')).to_have_count(0)

    projects = page.locator('.project')
    expect(projects).to_have_count(3)
    expect(page.locator('.columns')).to_contain_text('Last call')
    expect(page.locator('main')).not_to_contain_text('Hidden brief')
    assert projects.evaluate_all("""rows=>rows.every(row=>{
      const cells = [...row.children];
      return cells.length===3 && cells.every(c=>c.innerText.trim() &&
        c.clientHeight <= parseFloat(getComputedStyle(c).lineHeight)+1);
    })"""), 'Expected a single line for each name, call count and date'
    expect(projects.first.locator('span').first).to_have_text('3')
    check('projects')
    projects.first.click()
    expect(page.locator('.history-row')).to_have_count(3)
    expect(page.locator('#back svg')).to_be_visible()
    check('project')
    page.click('#context-details summary')
    expect(page.locator('.source-row')).to_contain_text('Claude')
    expect(page.locator('#chat-link')).to_be_visible()
    page.click('#back')
    projects.first.click()
    page.click('[data-new-meeting]')
    page.fill('#meeting-title', 'Tape review')
    page.click('#listen-form [type=submit]')
    expect(page.locator('[data-stop]')).to_be_visible()
    view('all', 'all')
    assert not page.evaluate("requests.some(x=>x.op==='meeting_intent')")
    order = feed.locator('.transcript,.chat,.hint').evaluate_all("""els=>els.map(e=>
        ['transcript','chat.user','chat.answer','hint'].find(k=>e.matches('.'+k)))""")
    assert order == ['hint','transcript','transcript','hint','transcript','hint'], order

    for tab in VIEWS[1:]:
        tools.locator(f'[data-layout={tab}]').click()
        view(tab, tab)
    tools.locator('[data-layout=assistant]').click()
    page.click('#meeting-menu')
    page.click('[data-intent]')
    role, goal = 'Presenter & lead', 'Agree who will run the pilot.'
    page.fill('#user-role', role)
    page.fill('#user-goal', goal)
    page.evaluate('poll()')
    expect(page.locator('#user-role')).to_have_value(role)
    expect(page.locator('#user-goal')).to_have_value(goal)
    check('role')
    page.evaluate('window.failIntent=true')
    page.click('#intent-form [type=submit]')
    expect(page.locator('#intent-form [role=alert]')).to_have_text('Could not save role')
    page.click('#intent-form [type=submit]')
    expect(page.locator('#meeting-sheet')).to_be_hidden()
    expect(page.locator('[data-stop]')).to_be_visible()
    assert page.evaluate("requests.filter(x=>x.op==='meeting_intent').at(-1)") == {
        'op':'meeting_intent', 'meeting_id':'0'*32, 'user_role':role, 'user_goal':goal}
    page.click('#meeting-menu')
    page.click('[data-history]')
    expect(page.locator('dialog[open]').last).to_contain_text('When is the file due?')
    expect(page.locator('dialog[open]').last).to_contain_text('Who maintains the inventory?')
    check('history')
    close_dialogs()
    feed.locator('.chat.answer [data-refs]').click()
    choices = page.locator('dialog[open] [data-source]')
    expect(choices).to_have_count(2)
    check('passages')
    choices.first.click()
    expect(page.locator('#source-dialog')).to_contain_text('the last two balances')
    close_dialogs()

    page.click('#prompts')
    prompts = page.locator('dialog[open] [data-ask]')
    expect(prompts).to_have_count(6)
    for index, (label, hint) in enumerate([
        ('Ask next', 'Suggest a follow-up'),
        ('What to say', 'A line I can use'),
        ('Explain', 'In plain language'),
        ('Challenge', 'Test a premise'),
        ('Clarify', 'Spot ambiguity'),
        ('Impact', 'Effect on our project'),
    ]):
        button = prompts.nth(index)
        expect(button).to_have_accessible_name(label)
        expect(button.locator('span')).to_have_text(hint)
        # Both parts need to fit in full on the same line, including landscape.
        assert button.evaluate("""button => {
            const [a,b] = Array.from(button.querySelectorAll('strong,span'));
            const x = a.getBoundingClientRect(), y = b.getBoundingClientRect();
            return x.right < y.left && Math.abs(x.top+x.bottom-y.top-y.bottom) < 3
                && b.clientWidth > 0 && b.scrollWidth <= b.clientWidth + 1
                && button.scrollWidth <= button.clientWidth + 1;
        }"""), (width, label, hint)
    generic_prompts = prompts.evaluate_all('els=>els.map(e=>e.dataset.ask)')
    assert generic_prompts == ['What should I ask next?', 'What can I say here?',
                               'Explain the last point in plain language.',
                               'Which assumption should I challenge?', 'What should I clarify?',
                               'How does the last point affect our project?']
    check('prompts')
    prompts.first.locator('span').click()
    expect(question).to_have_value('What should I ask next?')
    question.fill('Which reviewer should we contact? ' * 10)
    assert question.evaluate('e=>40<e.offsetHeight && e.offsetHeight<=100')
    question.fill('')
    assert question.evaluate('e=>e.offsetHeight===40')
    draft = 'Who should we check with?'
    question.fill(draft)
    for tab in VIEWS:
        tools.locator(f'[data-layout={tab}]').click()
        expect(question).to_have_value(draft)
    tools.locator('[data-layout=assistant]').click()
    follow = feed.locator('[data-follow-up]')
    expect(follow).to_be_visible()
    latest.locator('[data-discuss]').click()
    expect(page.locator('#topic')).to_contain_text('Who signs off')
    expect(follow).to_be_hidden()
    expect(question).to_have_value(draft)
    page.click('[data-clear-topic]')
    expect(page.locator('#topic')).to_be_hidden()
    expect(question).to_have_value(draft)
    # Select an earlier topic and switch back without losing the current draft.
    page.click('#meeting-menu')
    page.click('[data-history]')
    page.locator('dialog[open] .hint').filter(has_text='Who maintains').locator('[data-discuss]').click()
    expect(page.locator('#topic')).to_contain_text('Who maintains')
    page.click('[data-clear-topic]')
    latest.locator('[data-discuss]').click()
    expect(page.locator('#topic')).to_contain_text('Who signs off')
    expect(question).to_have_value(draft)
    assert [r['discussion_id'] for r in page.evaluate("requests.filter(x=>x.op==='set_topic')")] == [
        '9'*32, '', 'e'*32, '', '9'*32]
    assert not page.evaluate("requests.some(x=>x.op==='ask')"), 'Draft sent without a user submit'
    check('discuss')
    page.click('#ask-form [type=submit]')
    expect(feed).to_contain_text(draft)
    sent = page.evaluate("requests.filter(x=>x.op==='ask')")
    assert len(sent) == 1 and sent[0]['question'] == draft and sent[0]['discussion_id'] == '9'*32, sent
    expect(question).to_have_value('')
    expect(feed.locator('.chat.user .linked')).to_have_count(0)
    expect(page.locator('#topic')).to_contain_text('Who signs off')
    assert feed.locator('.hint,.chat.user').evaluate_all(
        "els=>els.map(e=>e.matches('.hint'))") == [True, False], 'Updated card jumped to the bottom'
    check('follow-up')
    expect(follow).to_have_count(1)
    for index, text in enumerate(['Go deeper.', 'Give me another angle.']):
        follow.click()
        expect(prompts).to_have_count(2)
        check('reply-options')
        prompts.nth(index).click()
        expect(question).to_have_value(text)
        expect(page.locator('#topic')).to_contain_text('Who signs off')
        assert page.evaluate("requests.filter(x=>x.op==='ask').length") == 1
        question.fill('')
    follow.click()
    page.click('dialog[open] [data-kb=retry]')
    expect(question).to_have_value(draft)
    assert page.evaluate("requests.filter(x=>x.op==='ask').length") == 1
    question.fill('')
    # A file-backed answer becomes ineligible for a follow-up when access is revoked.
    follow.click()
    page.evaluate('window.allowReply(false)')
    page.evaluate('poll()')
    expect(page.locator('#meeting-sheet')).to_be_hidden()
    expect(follow).to_have_count(0)
    page.evaluate('window.allowReply(true)')
    page.evaluate('poll()')
    expect(follow).to_be_visible()
    for index, original in enumerate(generic_prompts):
        page.click('#prompts')
        prompts.nth(index).click()
        expect(question).not_to_have_value('')
        assert question.input_value() != original, 'Expected a prompt about the selected discussion'
        assert page.evaluate("requests.filter(x=>x.op==='ask').length") == 1
        question.fill('')
    follow_up = 'What should we ask that reviewer?'
    question.fill(follow_up)
    page.click('#ask-form [type=submit]')
    expect(feed).to_contain_text(follow_up)
    sent = page.evaluate("requests.filter(x=>x.op==='ask')")
    assert len(sent) == 2 and sent[-1]['discussion_id'] == '9'*32
    expect(page.locator('#topic')).to_contain_text('Who signs off')
    expect(feed.locator('.chat.user .linked')).to_have_count(0)
    tools.locator('[data-layout=all]').click()
    expect(feed.locator('.chat')).to_have_count(0)
    expect(feed.locator('.hint')).to_have_count(3)
    expect(page.locator('#topic')).to_be_hidden()
    latest.locator('[data-discuss]').click()
    expect(tools.locator('[data-layout=assistant]')).to_have_attribute('aria-pressed','true')
    expect(feed.locator('.chat.answer')).to_have_count(2)
    expect(feed.locator('.hint')).to_have_count(1)
    feed.locator('[data-action=dismiss]').click()
    expect(feed.locator('.hint')).to_have_count(2)
    expect(page.locator('#topic')).to_be_hidden()
    page.click('#undo')
    expect(feed.locator('.hint')).to_have_count(3)

    tools.locator('[data-layout=all]').click()
    page.evaluate('window.addSilence()')
    page.evaluate('poll()')
    expect(feed.locator('.transcript.pending')).to_have_count(1)
    expect(feed.locator('.transcript.silent')).to_have_count(0)
    tools.locator('[data-layout=transcript]').click()
    expect(feed.locator('.transcript.silent')).to_have_count(1)
    expect(feed.locator('.transcript.silent time')).to_have_text('08:42–09:27')
    expect(feed.locator('.transcript.pending')).to_have_count(1)
    check('pending')
    tools.locator('[data-layout=all]').click()
    page.click('[data-stop]')
    expect(page.locator('[data-stop]')).to_have_count(0)
    page.click('#back')
    history = page.locator('.history-row')
    expect(history).to_have_count(4)
    history.first.click()
    expect(feed).not_to_contain_text(draft)
    tools.locator('[data-layout=assistant]').click()
    expect(feed).to_contain_text(draft)
    tools.locator('[data-layout=all]').click()
    expect(page.locator('[data-stop]')).to_have_count(0)
    expect(feed.locator('.transcript.silent,.transcript.pending')).to_have_count(0)
    view('all', 'saved')
    page.click('#meeting-menu')
    page.click('[data-intent]')
    expect(page.locator('#user-role')).to_have_value(role)
    expect(page.locator('#user-goal')).to_have_value(goal)
    page.fill('#user-role', '')
    page.fill('#user-goal', '')
    page.click('#intent-form [type=submit]')
    expect(page.locator('#meeting-sheet')).to_be_hidden()
    page.evaluate('window.extraIdeas()')
    page.evaluate('poll()')
    expect(feed.locator('.hint')).to_have_count(11)
    expect(latest).to_have_count(1)
    page.click('#meeting-menu')
    page.click('[data-history]')
    earlier = page.locator('#sheet-content .hint')
    expect(earlier).to_have_count(10)
    assert earlier.locator('.category').all_text_contents()[1:-1] == [
        'Check','Remember','Connect','Explain','Clarify','Challenge','Observe','Say this']
    expect(earlier.filter(has_text='An earlier say')).not_to_contain_text('Background')
    expect(earlier.locator('[data-action=confirm]')).to_have_count(1)
    expect(earlier.locator('[data-discuss]')).to_have_count(10)
    check('earlier-ideas')
    close_dialogs()

    # A resolved version is inspectable without replacing the original idea.
    page.evaluate('window.reviseIdea()')
    page.evaluate('poll()')
    expect(latest.locator('[data-changes]')).to_contain_text('Resolved')
    latest.locator('[data-changes]').click()
    expect(page.locator('#sheet-content')).to_contain_text('The reviewer confirmed.')
    expect(page.locator('#sheet-content')).to_contain_text('Who signs off')
    page.locator('#sheet-content [data-refs]').first.click()
    expect(page.locator('#passages')).to_contain_text('the file lands')
    close_dialogs()

    # On reopen, older private replies are beyond the first page. The thread
    # query fetches just this discussion. The index loads the rest on demand.
    page.click('#back')
    page.evaluate('window.longHistory()')
    history.first.click()
    latest.locator('[data-discuss]').click()
    expect(feed.locator('.chat.answer')).to_have_count(2)
    expect(feed).not_to_contain_text('Private topic')
    assert page.evaluate("requests.some(x=>x.op==='older_questions'&&x.discussion_id==='9'.repeat(32))")
    page.click('#back')
    expect(page.locator('#topic')).to_be_hidden()
    expect(feed.locator('.chat.answer')).to_have_count(40)
    expand = feed.locator('[data-expand-reply]')
    expect(feed).not_to_contain_text('Check the file before')
    expand.click()
    expect(feed).to_contain_text('Check the file before')
    feed.evaluate('e=>e.scrollTop=0')
    expect(feed.locator('.chat.answer')).to_have_count(67)
    feed.locator('[data-retry-question]').click()
    expect(feed).to_contain_text('Your question is queued')
    page.evaluate('window.finishRetry()')
    page.evaluate('poll()')
    expect(feed).to_contain_text('Recovered private answer.')
    fetches = page.evaluate("requests.filter(x=>x.op==='older_questions').length")
    page.evaluate('poll()')
    assert page.evaluate("requests.filter(x=>x.op==='older_questions').length") == fetches
    expect(page.locator('#jump-live')).to_be_visible()
    page.click('#jump-live')
    expect(page.locator('#jump-live')).to_be_hidden()
    expect(feed.locator('.chat.answer').last).to_be_in_viewport()
    check('long-history')
    page.click('#back')
    expect(history).to_have_count(4)
    if width == 390:
        page.evaluate('window.replay()')
        history.first.click()
        ideas = feed.locator('.hint h3')
        expected = [f'Idea {i+1}' for i in range(28)]
        expect(ideas).to_have_text(expected)
        expect(feed.locator('.chat')).to_have_count(0)
        expect(feed.locator('.transcript')).to_have_count(50)
        feed.evaluate('e=>e.scrollTop=0')
        expect(feed.locator('.transcript')).to_have_count(100)
        expect(ideas).to_have_text(expected)
        expect(page.locator('#jump-live')).to_have_text('Jump to live')
        feed.locator('[data-more-transcript]').evaluate('button=>button.click()')
        expect(feed.locator('.transcript')).to_have_count(140)
        expect(ideas).to_have_text(expected)
        line = feed.locator('[data-feed-id=seg_replay_75]')
        line.evaluate("el=>el.scrollIntoView({block:'center'})")
        anchor = line.bounding_box()['y']
        page.evaluate('window.backfill()')
        page.evaluate('poll()')
        expect(feed).to_contain_text('A recovered line.')
        assert abs(line.bounding_box()['y']-anchor) <= 1
        expect(ideas).to_have_text(expected)
        tools.locator('[data-layout=assistant]').click()
        expect(feed.locator('.chat.user')).to_have_count(9)
        expect(feed.locator('.chat.user .linked')).to_have_count(7)
        tools.locator('[data-layout=all]').click()
        assert abs(line.bounding_box()['y']-anchor) <= 1
        feed.locator('[data-discuss]').last.click()
        expect(feed.locator('.chat.user')).to_have_count(1)
        tools.locator('[data-layout=all]').click()
        question.fill('New standalone question')
        page.click('#ask-form [type=submit]')
        expect(feed).to_have_attribute('data-view','assistant')
        expect(feed.locator('.chat.user')).to_have_count(10)
        assert 'discussion_id' not in page.evaluate("requests.filter(x=>x.op==='ask').at(-1)")
        tools.locator('[data-layout=all]').click()
        expect(ideas).to_have_text(expected)
        expect(feed.locator('.chat')).to_have_count(0)
        check('replay')
        page.click('#back')
        expect(history).to_have_count(4)
    assert not page.evaluate("requests.some(x=>x.op==='meeting_delete')")
    assert not errors, errors


def run_ui(exercise, description):
    parser = argparse.ArgumentParser(description=description)
    parser.add_argument('--apk', required=True, type=Path)
    parser.add_argument('--screens', type=Path)
    parser.add_argument('--chromium', default=shutil.which('chromium'))
    args = parser.parse_args()
    if args.screens:
        args.screens.mkdir(parents=True, exist_ok=True)
    with ZipFile(args.apk) as apk, sync_playwright() as playwright:
        browser = playwright.chromium.launch(executable_path=args.chromium, headless=True)
        try:
            for width, height, scheme in SIZES:
                page = browser.new_page(viewport={'width':width, 'height':height},
                                        color_scheme=scheme, is_mobile=True, has_touch=True,
                                        device_scale_factor=2, service_workers='block', offline=True)
                try:
                    page.route('**/*', lambda route: serve(route, apk))
                    page.set_default_timeout(4000)
                    exercise(page, args.screens, width)
                    print(f'{width} x {height} {scheme} OK', flush=True)
                finally:
                    page.close()
        finally:
            browser.close()


if __name__ == '__main__':
    run_ui(exercise, __doc__)
