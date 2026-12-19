"""Exercise web research and project controls from an APK with offline fixtures.

python tests/android_web_ui.py --apk path/to/app.apk [--screens path/to/folder]
"""
import argparse
from pathlib import Path
import shutil
from zipfile import ZipFile

from playwright.sync_api import expect, sync_playwright

from android_meeting_ui import BASE, SIZES, serve


BRIDGE = r"""
(() => {
  const now=Date.now();
  const project={id:'1'.repeat(32),title:'Mobile project',brief:'Internal planning notes',web_mode:'ask'};
  const meeting={id:'2'.repeat(32),project_id:project.id,title:'Mobile review',status:'listening',
                 capture_active:1,created_at:now-118000,duration:118};
  const segment={id:'seg_1',ordinal:1,start:60,end:75,captured_at:now-43000,transcribed:1,
                 text:'The internal build is on the test phone.'};
  const citation={id:segment.id,quote:segment.text};
  const cards=[{id:'3'.repeat(32),status:'open',kind:'ask',updated_at:now-40000,
      title:'Can we test the Android build now?',
      text:'A speaker mentioned an internal build. Can we test the Android build now?',
      citations:[citation]}];
  const questions=[{id:'4'.repeat(32),created_at:now-20000,elapsed:95,status:'done',web_search:0,
      question:'What do I need for iPhone development?',
      answer:'The meeting mentioned a Mac and an Apple account.',citations:[citation]}];
  window.requests=[];
  function respond(x){
    switch(x.op){
      case 'home': return {key_present:true,active:[],shared:[],
          projects:[{...project,meetings:1,last_call:meeting.created_at}]};
      case 'project': return {project,sessions:[meeting],contexts:[]};
      case 'project_save':
        project.web_mode=x.web_mode;
        return {id:project.id};
      case 'meeting': return {meeting:{...meeting,web_mode:project.web_mode},questions,cards,
          card_total:cards.length,segments:[segment],transcribed_through:75,transcription_pending:0,pending:0};
      case 'search_web': {
        const id='5'.repeat(32);
        // Non-BMP character before the citations exercises the native UTF-16 offsets.
        const answer='📱 Review device requirements [1] and enrollment options [2].';
        const citations=['Device requirements','Enrollment options'].map((title,index)=>{
          const start_index=answer.indexOf('['+(index+1)+']');
          return {title,url:'https://docs.example.org/guide/'+index,start_index,end_index:start_index+3};
        });
        questions.push({id,created_at:Date.now(),elapsed:118,status:'done',web_search:1,
                        question:x.question,answer,citations});
        return {question_id:id};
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
    meeting = page.locator('.history-row').first
    meeting.click()
    feed = page.locator('#assistant-feed')
    draft = page.locator('#question')
    send = page.locator('#ask-form [type=submit]')
    web = page.locator('#web-form')
    query = page.locator('#web-query')
    prompt = page.locator('[data-web]:visible')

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

    hint = feed.locator('.hint')
    expect(hint.locator('[data-discuss]')).to_be_visible()
    assert hint.inner_text().count('Can we test the Android build now?') == 1
    assert 'A speaker mentioned' not in hint.inner_text()
    check('compact-ask')

    # Opening or editing a proposed search must never send a question.
    original = 'Keep this local draft'
    draft.fill(original)
    page.click('#prompts')
    prompt.click()
    expect(web).to_be_visible()
    query.fill('A different search')
    page.evaluate('window.goBack()')
    expect(web).to_be_hidden()
    expect(draft).to_have_value(original)
    assert not requests('ask', 'search_web', 'open_web_source')

    # Don't turn ordinary product names into searches.
    assert page.evaluate("webIntent('Google Cloud pricing came up. Why?')") is None
    assert page.evaluate("webIntent('Search the web for cloud pricing')") == 'cloud pricing'

    # Generic follow-ups should propose only the preceding user question.
    followup = 'Check online buddy'
    draft.fill(followup)
    send.click()
    expect(query).to_have_value('What do I need for iPhone development?')
    check('web-confirm')
    page.evaluate('window.goBack()')
    expect(web).to_be_hidden()
    expect(draft).to_have_value(followup)
    send.click()
    public = 'What does Apple require for testing an iPhone app?'
    query.fill(public)
    assert not requests('ask', 'search_web', 'open_web_source')
    web.locator('[type=submit]').click()
    expect(web).to_be_hidden()
    expect(feed).to_contain_text(public)
    assert requests('ask', 'search_web') == [
        {'op':'search_web', 'meeting_id':'2'*32, 'question':public}]

    sources = feed.locator('[data-web-source]')
    expect(sources).to_have_count(2)
    expect(feed).to_contain_text('Review device requirements')
    expect(feed).to_contain_text('and enrollment options')
    expect(feed.locator('a[href^="http"]')).to_have_count(0)
    assert '[1]' not in feed.inner_text() and '[2]' not in feed.inner_text()
    check('web-answer')
    for index in (1, 0):
        sources.nth(index).click()
        assert requests('open_web_source')[-1] == {
            'op':'open_web_source', 'meeting_id':'2'*32, 'question_id':'5'*32, 'index':index}

    page.click('#back')
    page.locator('a[href^="#edit/"]').click()
    mode = page.locator('select[name=web_mode]')
    expect(mode).to_have_value('ask')
    assert set(mode.evaluate('s=>Array.from(s.options,o=>o.value)')) == {'ask','off'}
    mode.select_option('off')
    check('web-project')
    page.click('#project-form [type=submit]')
    meeting.click()
    saved = requests('project_save')
    assert len(saved) == 1 and saved[0]['id'] == '1'*32 and saved[0]['web_mode'] == 'off'
    page.click('#prompts')
    expect(page.locator('dialog[open] [data-ask]').first).to_be_visible()
    expect(prompt).to_have_count(0)
    page.evaluate('window.goBack()')
    draft.fill(followup)
    send.click()
    expect(page.locator('#notice')).to_be_visible()
    expect(web).to_be_hidden()
    expect(draft).to_have_value(followup)
    assert len(requests('ask', 'search_web')) == 1
    check('web-disabled')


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
