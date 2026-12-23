"""Exercise web research and project controls from an APK with offline fixtures.

python tests/android_web_ui.py --apk path/to/app.apk [--screens path/to/folder]
"""
import argparse
from pathlib import Path
import re
import shutil
from zipfile import ZipFile

from playwright.sync_api import expect, sync_playwright

from android_meeting_ui import BASE, SIZES, serve


BRIDGE = r"""
(() => {
  const now=Date.now(), pid='1'.repeat(32), mid='2'.repeat(32), android='3'.repeat(32);
  const project={id:pid,title:'Mobile project',brief:'Internal planning notes',web_mode:'ask'};
  const meeting={id:mid,project_id:pid,title:'Release review',status:'listening',
                 capture_active:1,created_at:now-118000,duration:118,meeting_context:1,project_context:0};
  const archive={...meeting,id:'4'.repeat(32),title:'Past review',status:'done',capture_active:0};
  const segments=[{id:'seg_1',ordinal:1,start:60,end:75,captured_at:now-43000,transcribed:1,
                   text:'The internal Android build is on our test phone.'}];
  const citation={id:segments[0].id,quote:segments[0].text};
  const cards=[{id:android,status:'open',kind:'ask',updated_at:now-40000,
      title:'Can we test the Android build now?',
      text:'A speaker mentioned an internal build. Can we test the Android build now?',
      citations:[citation],timeline_at:now-43000,source_end:75,earlier:false}];
  const questions=[];
  const links=['Target API levels','Publishing requirements'].map((title,i)=>
    ({title,url:'https://docs.example.org/android/'+i}));
  // An older saved answer used inline UTF-16 ranges, including after a non-BMP character.
  const answer='📱 Review device requirements [1] and enrollment options [2].';
  const legacy={id:'5'.repeat(32),created_at:now-20000,elapsed:95,status:'done',web_search:1,
    question:'What do I need for iPhone development?',answer,
    citations:links.map((link,i)=>{
      const start_index=answer.indexOf('['+(i+1)+']');
      return {...link,start_index,end_index:start_index+3};
    })};
  // sessionStorage here only emulates the native store across a page reload.
  // The APK must set a topic through NativeHost and restore it from meeting.focus.
  const focus=()=>cards.find(c=>c.id===sessionStorage.getItem('fixtureFocus'));
  window.requests=[];
  window.changeSubject=()=>{
    cards[0].earlier=true;
    const text='The REI team still needs to confirm a delivery date.';
    segments.push({id:'seg_2',ordinal:2,start:115,end:130,captured_at:now,transcribed:1,text});
    cards.push({id:'6'.repeat(32),kind:'ask',title:'When will REI confirm delivery?',
      text:'Confirm the delivery date.',citations:[{id:'seg_2',quote:text}],status:'open',
      updated_at:now,timeline_at:now,source_end:130,earlier:false});
    meeting.duration=130;
  };
  function respond(x){
    switch(x.op){
      case 'home': return {key_present:true,active:[],shared:[],
          projects:[{...project,meetings:2,last_call:meeting.created_at}]};
      case 'project': return {project,sessions:[meeting,archive],contexts:[]};
      case 'project_save':
        project.web_mode=x.web_mode;
        return {id:pid};
      case 'meeting': {
        if(x.id===archive.id)return {meeting:{...archive,web_mode:project.web_mode,focus:null},
          questions:[legacy],cards:[],segments:[],files:[],project_file_count:0,card_total:0,pending:0};
        if(x.id!==mid)throw Error('Wrong meeting');
        const card=focus();
        return {meeting:{...meeting,web_mode:project.web_mode,
            focus:card?{id:card.id,title:card.title}:null},
          questions,cards,card_total:cards.length,segments,files:[],project_file_count:0,
          transcribed_through:segments.at(-1).end,
          transcription_pending:0,pending:0};
      }
      case 'set_topic':
        if(x.meeting_id!==mid)throw Error('Wrong meeting for topic');
        sessionStorage.setItem('fixtureFocus',x.discussion_id);
        return {};
      case 'ask': {
        if(x.meeting_id!==mid || (x.web_allowed && project.web_mode==='off'))
          throw Error('Unexpected question or permission');
        // The mock supplies the outcome. No prompt parsing, network or model calls.
        const propose=Boolean(window.propose && x.web_allowed);
        const q={id:(questions.length+10).toString(16).padStart(32,'0'),
          created_at:Date.now(),question:x.question,status:propose?'awaiting_web':'done',
          elapsed:meeting.duration,answer:'The team has an Android build for internal testing.',
          citations:[citation],discussion_title:cards.find(c=>c.id===x.discussion_id)?.title,
          web_allowed:Number(Boolean(x.web_allowed)),web_search:0,web_links:[],
          web_query:propose?'Android target API requirements for Google Play':''};
        questions.push(q);
        return {question_id:q.id};
      }
      case 'confirm_web':
      case 'skip_web': {
        const q=questions.find(q=>q.id===x.id);
        if(q?.status!=='awaiting_web' || project.web_mode==='off')throw Error('No pending proposal');
        q.status='done';
        if(x.op==='confirm_web'){
          q.web_query=x.query;
          q.answer='Check the target API level before publishing the Android update.';
          q.web_search=1;
          q.web_links=links;
        }
        return {};
      }
      case 'open_web_source': return {};
      default: throw Error('Unexpected native request '+x.op);
    }
  }
  window.NativeHost={route(){},request(id,payload){
    const x=JSON.parse(payload);
    window.requests.push(x);
    const value=structuredClone(respond(x));
    queueMicrotask(()=>window.nativeReply(id,{ok:true,value}));
  }};
})();
"""


def exercise(page, screens, width):
    errors = []
    page.on('pageerror', lambda error: errors.append(str(error)))
    page.on('request', lambda req: None if req.url.startswith(BASE) else errors.append(req.url))
    page.add_init_script(BRIDGE)
    page.goto(BASE + 'index.html')
    page.locator('.project').first.click()
    rows = page.locator('.history-row')
    rows.first.click()
    feed = page.locator('#assistant-feed')
    topic = page.locator('#topic')
    draft = page.locator('#question')
    bolt = page.locator('#prompts')
    sheet = page.locator('#meeting-sheet')
    switch = sheet.locator('[data-web]')
    web = page.locator('#web-form')
    query = page.locator('#web-query')
    review = feed.locator('[data-review-web]')
    mid, android = '2'*32, '3'*32

    def requests(*ops):
        return page.evaluate('ops=>requests.filter(x=>ops.includes(x.op))', list(ops))

    def check(stage):
        assert not errors, errors
        overflow = page.evaluate("""() => [...document.querySelectorAll(
            'html,body,main,.hint,#assistant-feed,.chat,#project-form,#ask-form,dialog[open],#web-form')]
            .filter(el=>el.clientWidth && el.scrollWidth>el.clientWidth+1)
            .map(el=>el.id||el.className||el.tagName)""")
        assert not overflow, (width, stage, overflow)
        if screens:
            page.screenshot(path=str(screens / f'{width}-{stage}.png'))

    def close_sheet():
        page.evaluate('window.goBack()')
        expect(sheet).to_be_hidden()

    def check_switch(on):
        expect(switch).to_be_visible()
        expect(switch).to_have_attribute('role', 'switch')
        expect(switch).to_have_attribute('aria-checked', str(on).lower())
        expect(switch).to_contain_text('Allow web search')
        expect(page.locator('#prompts[data-web-on]')).to_have_count(int(on))
        if on:
            expect(bolt).to_have_attribute('aria-label', re.compile('web search', re.I))
        expect(web).to_be_hidden()

    def allow_once():
        bolt.click()
        check_switch(False)
        switch.click()
        check_switch(True)
        close_sheet()

    def ask(text, allow=False, selected=True):
        prior = len(requests('ask'))
        draft.fill(text)
        page.locator('#ask-form [type=submit]').click()
        expect(draft).to_have_value('')
        sent = requests('ask')
        expected = {'op':'ask', 'meeting_id':mid, 'question':text}
        if selected:
            expected['discussion_id'] = android
        if allow:
            expected['web_allowed'] = True
        assert len(sent) == prior + 1 and sent[-1] == expected, sent
        expect(page.locator('#prompts[data-web-on]')).to_have_count(0)
        expect(web).to_be_hidden()
        assert not requests('search_web')

    hint = feed.locator('.hint')
    expect(hint.locator('[data-discuss]')).to_be_visible()
    assert hint.inner_text().count('Can we test the Android build now?') == 1
    assert 'A speaker mentioned' not in hint.inner_text()
    check('compact-ask')
    hint.locator('[data-discuss]').click()
    expect(topic).to_contain_text('Android')
    assert requests('set_topic')[-1] == {'op':'set_topic','meeting_id':mid,'discussion_id':android}
    page.reload()
    expect(topic).to_be_hidden()
    page.click('[data-layout=assistant]')
    expect(topic).to_contain_text('Android')
    page.evaluate('window.changeSubject()')
    page.evaluate('poll()')
    expect(hint).to_contain_text('Android')
    expect(feed.locator('.hint')).to_have_count(1)
    page.click('[data-layout=all]')
    expect(topic).to_be_hidden()
    expect(hint).to_have_count(2)
    expect(hint.first).to_contain_text('Android')
    expect(hint.last).to_contain_text('REI')
    page.click('[data-layout=assistant]')
    expect(topic).to_contain_text('Android')
    page.click('#meeting-menu')
    page.click('[data-history]')
    expect(sheet).to_contain_text('Can we test the Android build now?')
    close_sheet()
    check('focus-after-change')

    # The switch edits one permission in place. It cannot submit or replace a draft.
    draft.fill('Keep this draft')
    bolt.click()
    check_switch(False)
    switch.click()
    check_switch(True)
    check('web-switch')
    switch.click()
    check_switch(False)
    close_sheet()
    expect(draft).to_have_value('Keep this draft')
    assert not requests('ask', 'search_web', 'confirm_web', 'open_web_source')
    ask('Check online buddy')
    expect(feed).to_contain_text('internal testing')
    expect(review).to_have_count(0)

    # The assistant may simply answer despite permission.
    allow_once()
    ask('What did we decide about testing?', allow=True)
    expect(feed.locator('.chat.answer')).to_have_count(2)
    expect(feed).not_to_contain_text('Web searched')
    expect(review).to_have_count(0)
    expect(topic).to_contain_text('Android')
    check('web-unused')

    # A pending proposal requires a second explicit action to search. Neither
    # typing a draft nor dismissing the review dialog approves the query.
    page.evaluate('window.propose=true')
    allow_once()
    ask('Check online buddy', allow=True)
    expect(review).to_be_visible()
    expect(feed).not_to_contain_text('Web searched')
    check('web-proposed')
    draft.fill('Keep my next question')
    review.click()
    expect(query).to_have_value('Android target API requirements for Google Play')
    expect(query).to_have_attribute('maxlength', '300')
    query.fill('Unapproved edit')
    close_sheet()
    expect(draft).to_have_value('Keep my next question')
    expect(review).to_be_visible()
    assert not requests('confirm_web','skip_web')
    feed.locator('[data-skip-web]').click()
    expect(review).to_have_count(0)
    expect(web).to_be_hidden()
    expect(feed.locator('.chat.answer').last).to_contain_text('internal testing')
    expect(feed).not_to_contain_text('Web searched')
    assert requests('skip_web') == [{'op':'skip_web','id':f'{12:032x}'}]
    assert not requests('confirm_web')

    allow_once()
    ask('Verify the Android publishing rules.', allow=True)
    review.click()
    query.fill('   ')
    web.locator('[type=submit]').click()
    expect(web).to_be_visible()
    assert not requests('confirm_web')
    web.locator('[data-cancel-web]').click()
    expect(web).to_be_hidden()
    expect(review).to_be_visible()
    assert not requests('confirm_web')
    review.click()
    public = 'Android API level for publishing a Google Play update'
    query.fill(public)
    check('web-confirm')
    assert not requests('confirm_web', 'search_web', 'open_web_source')
    web.locator('[type=submit]').click()
    expect(web).to_be_hidden()
    expect(feed).to_contain_text('Web searched')
    qid = f'{13:032x}'
    assert requests('confirm_web') == [{'op':'confirm_web', 'id':qid, 'query':public}]
    answer = feed.locator('.chat.answer').last
    expect(answer).to_contain_text('Check the target API level')
    expect(answer.locator('[data-refs]')).to_have_count(1)
    expect(answer.locator('[data-follow-up]')).to_be_visible()
    answer.locator('[data-follow-up]').click()
    sheet.locator('[data-ask]').last.click()
    expect(draft).to_have_value('Give me another angle.')
    expect(page.locator('#prompts[data-web-on]')).to_have_count(0)
    assert len(requests('ask')) == 4 and len(requests('confirm_web')) == 1
    draft.fill('')
    sources = feed.locator('[data-web-source]')
    expect(sources).to_have_count(2)
    expect(feed.locator('a[href^="http"]')).to_have_count(0)
    check('web-answer')
    for index in (1, 0):
        sources.nth(index).click()
        assert requests('open_web_source')[-1] == {
            'op':'open_web_source', 'meeting_id':mid, 'question_id':qid, 'index':index}
    answer.locator('[data-refs]').click()
    expect(page.locator('#passages [data-source]')).to_have_count(1)
    expect(page.locator('#passages')).to_contain_text('internal Android build')
    page.evaluate('window.goBack()')
    expect(topic).to_contain_text('Android')

    # A different meeting must have independent focus and no inherited permission.
    allow_once()
    answer.locator('[data-follow-up]').click()
    sheet.locator('[data-ask]').first.click()
    expect(draft).to_have_value('Go deeper.')
    expect(page.locator('#prompts[data-web-on]')).to_have_count(1)
    assert len(requests('ask')) == 4 and len(requests('confirm_web')) == 1
    page.click('[data-layout=all]')
    page.click('#back')
    rows.nth(1).click()
    page.click('[data-layout=assistant]')
    expect(feed).to_contain_text('Review device requirements')
    expect(topic).to_be_hidden()
    expect(page.locator('#prompts[data-web-on]')).to_have_count(0)
    expect(feed).to_contain_text('and enrollment options')
    assert '[1]' not in feed.inner_text() and '[2]' not in feed.inner_text()
    expect(sources).to_have_count(2)
    expect(feed.locator('[data-refs]')).to_have_count(0)
    sources.last.click()
    assert requests('open_web_source')[-1] == {
        'op':'open_web_source', 'meeting_id':'4'*32, 'question_id':'5'*32, 'index':1}
    check('legacy-links')
    page.click('#back')
    rows.first.click()
    expect(topic).to_be_hidden()
    page.click('[data-layout=assistant]')
    expect(topic).to_contain_text('Android')
    expect(page.locator('#prompts[data-web-on]')).to_have_count(0)
    page.click('[data-clear-topic]')
    expect(topic).to_be_hidden()
    assert requests('set_topic')[-1]['discussion_id'] == ''

    page.click('#back')
    page.locator('a[href^="#edit/"]').click()
    mode = page.locator('select[name=web_mode]')
    expect(mode).to_have_value('ask')
    assert set(mode.evaluate('s=>Array.from(s.options,o=>o.value)')) == {'ask','off'}
    mode.select_option('off')
    check('web-project')
    page.click('#project-form [type=submit]')
    rows.first.click()
    saved = requests('project_save')
    assert len(saved) == 1 and saved[0]['id'] == '1'*32 and saved[0]['web_mode'] == 'off'
    expect(topic).to_be_hidden()
    bolt.click()
    expect(sheet.locator('[data-ask]').first).to_be_visible()
    check_switch(False)
    expect(switch).to_be_disabled()
    check('web-disabled')
    close_sheet()
    ask('Check online buddy', selected=False)
    expect(review).to_have_count(0)
    expect(sources).to_have_count(2)
    assert len(requests('confirm_web')) == 1
    assert not errors, errors


def main():
    parser = argparse.ArgumentParser(description=__doc__)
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
                page = browser.new_page(viewport={'width':width,'height':height},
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
    main()
