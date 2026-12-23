"""Test the APK's settings screen offline, using a simulated Android bridge.

python tests/android_settings_ui.py --apk path/to/app.apk [--screens path/to/folder]
"""
import argparse
from pathlib import Path
import shutil
from zipfile import ZipFile

from playwright.sync_api import expect, sync_playwright

from android_meeting_ui import BASE, SIZES, serve


BRIDGE = r"""
(() => {
  const assistant = {
    models:[
      {id:'gpt-6.3-astra',label:'GPT-6.3 Astra',instant:'low'},
      {id:'gpt-6.2-sol',label:'GPT-6.2 Sol',instant:'low'},
      {id:'gpt-6.1-terra',label:'GPT-6.1 Terra',instant:'none'},
      {id:'gpt-6-luna',label:'GPT-6 Luna',instant:'none'}
    ],
    suggestions_model:'gpt-6.2-sol', suggestions_effort:'instant',
    discussion_model:'gpt-6.2-sol', discussion_effort:'instant'
  };
  const home = {version:'0.2.7',projects:[],shared:[],active:[],key_present:true,assistant};
  window.driveState=home.drive={connected:false,pending:0,blocked:0,updated:0,issue:''};
  // The combined assistant entry predates separate billing for suggestions and Q&A.
  // Keep each amount distinct to catch switched labels or accidental double counting.
  window.unpricedWeb = false;
  function usage() {
    const by_kind = [
      {kind:'assistant',requests:4,estimated_usd:0.29,input_tokens:87000,output_tokens:1100},
      {kind:'suggestions',requests:7,estimated_usd:0.08,input_tokens:17000,output_tokens:600},
      {kind:'discussion',requests:5,estimated_usd:0.20,input_tokens:12000,output_tokens:2000},
      {kind:'connection_test',requests:1,estimated_usd:0.01,input_tokens:56,output_tokens:100},
      {kind:'web_search',requests:3,estimated_usd:window.unpricedWeb?0:0.06,input_tokens:7400,output_tokens:700},
      {kind:'transcription',requests:55,estimated_usd:0.18,audio_seconds:2400}
    ].map(row=>({audio_seconds:0,input_tokens:0,output_tokens:0,
      priced_requests:window.unpricedWeb && row.kind==='web_search'?0:row.requests,...row}));
    const month = {requests:75,priced_requests:window.unpricedWeb?72:75,
      estimated_usd:window.unpricedWeb?0.76:0.82,input_tokens:123456,output_tokens:4500,
      unpriced:window.unpricedWeb?3:0,unreported:0,pending:0};
    const total = {...month,requests:85,priced_requests:month.priced_requests+10,
      estimated_usd:month.estimated_usd+0.30};
    return {month,total,by_kind,month_start:Date.now(),tracking_since:Date.now()-40*86400000,
      pricing_date:'2026-12-19',updated_at:Date.now()};
  }
  window.requests = [];
  window.useLegacyModel = () => {
    assistant.suggestions_model = 'gpt-custom-1';
    assistant.suggestions_effort = 'low';
  };
  function respond(x) {
    switch (x.op) {
      case 'home': return home;
      case 'drive_status': return home.drive;
      case 'drive_connect':
        if(!home.drive.connected)Object.assign(home.drive,{connected:true,pending:2});
        return {};
      case 'drive_retry':
        Object.assign(home.drive,{pending:0,blocked:0,updated:Date.now(),issue:''});
        return {};
      case 'drive_disconnect':
        if(window.cancelDisconnect)return {cancelled:true};
        home.drive.connected=false;
        return {};
      case 'usage': return usage();
      case 'settings_save':
        if(x.clear_key){home.key_present=false;return home;}
        for(const field of ['suggestions_model','suggestions_effort','discussion_model','discussion_effort']){
          assistant[field] = x[field];
        }
        return home;
      case 'test_connection': return {message:'Connection successful.'};
      default: throw Error('Unexpected native request '+x.op);
    }
  }
  window.NativeHost = {route(){},request(id,payload){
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
    page.add_init_script(BRIDGE)
    page.goto(BASE + 'index.html')
    settings = page.locator('a[href="#settings"]')
    settings.click()
    form = page.locator('#settings-form')
    key = form.locator('#api-key')
    test = page.locator('[data-test-connection]')
    save = form.locator('[type=submit]')
    model_ids = ['gpt-6.3-astra', 'gpt-6.2-sol', 'gpt-6.1-terra', 'gpt-6-luna']
    efforts = ['instant', 'medium', 'high', 'max']

    def select(name):
        return form.locator(f'select[name="{name}"]')

    def options(name):
        return select(name).evaluate('s=>Array.from(s.options,o=>o.value)')

    def layout(stage):
        overflow = page.evaluate("""() => Array.from(document.querySelectorAll(
          'html, body, main, #settings-form, #settings-form *, #usage-panel, #drive-settings, #drive-settings *'))
          .filter(e=>!e.matches('.sr') && e.clientWidth && e.scrollWidth>e.clientWidth+1)
          .map(e=>e.id||e.name||e.tagName)""")
        assert not overflow, (width, stage, overflow)
        assert not errors, errors
        if screens:
            page.locator('main').evaluate('el=>el.scrollTop=0')
            if stage == 'drive':
                page.locator('#drive-settings').evaluate('el=>el.scrollIntoView()')
            page.screenshot(path=str(screens / f'{width}-{stage}.png'))

    def check_usage(partial=False):
        panel = page.locator('#usage-panel')
        amounts = {'Live suggestions':'$0.08', 'Discussion':'$0.20',
                   'Connection tests':'$0.01', 'Transcription':'$0.18',
                   'Web research':'—' if partial else '$0.06', 'Earlier assistant':'$0.29'}
        rows = panel.locator('.usage-breakdown > div')
        expect(rows).to_have_count(len(amounts))
        for label, amount in amounts.items():
            expect(rows.filter(has_text=label).locator('dd')).to_have_text(amount)
        expect(panel.locator('.usage-amount')).to_contain_text('$0.76' if partial else '$0.82')
        expect(panel).to_contain_text('$1.06' if partial else '$1.12')
        if partial:
            expect(panel.locator('.usage-amount')).to_contain_text('Partial estimate')
            expect(panel).to_contain_text('3 requests have no price estimate')
        else:
            expect(panel).not_to_contain_text('Partial estimate')
        if screens:
            page.locator('#usage-heading').evaluate('el=>el.scrollIntoView()')
            name = 'usage-partial' if partial else 'usage'
            page.screenshot(path=str(screens / f'{width}-{name}.png'))
            page.locator('main').evaluate('el=>el.scrollTop=0')

    expect(form.locator('select')).to_have_count(4)
    expect(form.locator('input[name*=model]')).to_have_count(0)
    expect(key).to_have_attribute('type', 'password')
    expect(key).to_have_value('')
    expect(test).to_be_enabled()
    check_usage()
    for role in ('suggestions', 'discussion'):
        model, effort = role + '_model', role + '_effort'
        expect(select(model)).to_have_value('gpt-6.2-sol')
        expect(select(effort)).to_have_value('instant')
        assert options(model) == model_ids
        select(effort).select_option('medium')
        for value in model_ids:
            select(model).select_option(value)
            assert options(effort) == efforts
            expect(select(effort)).to_have_value('medium')
        select(model).select_option('gpt-6.2-sol')
        select(effort).select_option('instant')
    expect(test).to_be_enabled()
    layout('settings')
    key.fill('offline-test')
    expect(test).to_be_disabled()
    drive = page.locator('#drive-settings')
    expect(drive).to_contain_text('My Drive → meeting notes')
    expect(drive).to_contain_text('Sync is on by default for existing and new meetings')
    expect(drive).to_contain_text('Turn it off for any meeting')
    expect(drive).to_contain_text('Assistant.json')
    expect(drive).to_contain_text('suggestions, questions and replies')
    expect(drive.locator('[data-drive=retry]')).to_have_count(0)
    drive.get_by_role('button', name='Connect Google Drive').click()
    expect(drive).to_contain_text('2 pending')
    page.evaluate("""() => {
        Object.assign(driveState,{blocked:1,issue:'Check <b>folder</b>'});
        return poll();
    }""")
    expect(drive).to_contain_text('1 blocked')
    expect(drive).to_contain_text('1 pending')
    expect(drive).to_contain_text('Check <b>folder</b>')
    expect(drive.locator('b')).to_have_count(0)
    drive.get_by_role('button', name='Reconnect').click()
    drive.get_by_role('button', name='Sync now').click()
    expect(drive).to_contain_text('Last sync')
    expect(drive).not_to_contain_text('blocked')
    layout('drive')
    page.evaluate('window.cancelDisconnect=true')
    drive.get_by_role('button', name='Disconnect').click()
    expect(drive).to_contain_text('Connected')
    page.evaluate('window.cancelDisconnect=false')
    drive.get_by_role('button', name='Disconnect').click()
    expect(drive).to_contain_text('Connect Google Drive')
    expect(key).to_have_value('offline-test')
    assert page.evaluate("requests.filter(x=>x.op.startsWith('drive_')).every(x=>Object.keys(x).length===1)")
    key.fill('')
    key.blur()
    expect(test).to_be_enabled()
    select('discussion_model').select_option('gpt-6.3-astra')
    select('discussion_effort').select_option('medium')
    expect(form.locator('.effort-hint')).to_contain_text('Medium')
    expect(select('suggestions_effort')).to_have_value('instant')
    layout('medium')
    select('discussion_effort').select_option('high')
    layout('independent')
    select('discussion_model').select_option('gpt-6.2-sol')
    select('discussion_effort').select_option('instant')
    select('suggestions_model').select_option('gpt-6-luna')
    expect(test).to_be_disabled()
    expect(select('discussion_model')).to_have_value('gpt-6.2-sol')
    select('discussion_model').select_option('gpt-6.3-astra')
    select('discussion_effort').select_option('max')
    expect(select('suggestions_effort')).to_have_value('instant')
    select('suggestions_effort').select_option('medium')
    # A usage refresh must not reset a draft or send any settings automatically.
    page.evaluate('() => {window.unpricedWeb=true; return refreshUsage();}')
    check_usage(partial=True)
    page.evaluate('() => {window.unpricedWeb=false; return refreshUsage();}')
    expected = dict(suggestions_model='gpt-6-luna', suggestions_effort='medium',
                    discussion_model='gpt-6.3-astra', discussion_effort='max')
    for name, value in expected.items():
        expect(select(name)).to_have_value(value)
    assert not page.evaluate("requests.some(x=>['test_connection','settings_save'].includes(x.op))")
    layout('selected')
    save.click()
    expect(test).to_be_enabled()
    sent = page.evaluate("requests.filter(x=>x.op==='settings_save')")
    assert len(sent) == 1 and sent[0].get('api_key') == '' and not sent[0].get('clear_key')
    assert {k:sent[0][k] for k in expected} == expected
    page.click('#back')
    settings.click()
    for name, value in expected.items():
        expect(select(name)).to_have_value(value)
    expect(key).to_have_value('')
    layout('reopened')
    test.click()
    expect(test).to_be_enabled()
    assert page.evaluate("requests.filter(x=>x.op==='test_connection').length") == 1

    # An old manually entered model stays available until replaced explicitly.
    page.click('#back')
    expect(settings).to_be_visible()
    page.evaluate('useLegacyModel()')
    settings.click()
    expect(select('suggestions_model')).to_have_value('gpt-custom-1')
    assert options('suggestions_effort') == ['low']
    expect(select('discussion_effort')).to_have_value('max')
    layout('legacy')
    select('suggestions_model').select_option('gpt-6.1-terra')
    assert options('suggestions_effort') == efforts
    expect(test).to_be_disabled()
    page.click('#data-info summary')
    page.once('dialog', lambda dialog: dialog.accept())
    page.click('[data-clear-key]')
    expect(page.locator('[data-clear-key]')).to_have_count(0)
    expect(test).to_be_disabled()
    expect(select('suggestions_model')).to_have_value('gpt-custom-1')
    expect(select('discussion_effort')).to_have_value('max')
    assert page.evaluate("requests.filter(x=>x.op==='settings_save').at(-1)") == {
        'op': 'settings_save', 'clear_key': True}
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
