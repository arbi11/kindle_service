"""Saved-meeting enhancements and backups in APK assets, using an offline bridge."""
from playwright.sync_api import expect
from android_meeting_ui import BASE, BRIDGE, run_ui

FAKE = BRIDGE.replace('function respond(x) {', r"""
  let saved=false, enhanced, revision=0;
  window.blank=false;
  function respond(x) {
    if(x.op==='home'){
      const model='gpt-6.2-sol';
      return {key_present:true,eleven_present:saved,shared:[],active:[],
        projects:blank?[]:[project],assistant:{
        models:[{id:model,label:'GPT-6.2 Sol'}],suggestions_model:model,discussion_model:model,
        suggestions_effort:'instant',discussion_effort:'medium'}};
    }
    if(x.op==='usage')return null;
    if(x.op==='eleven_save'){saved=!x.clear_key;return {present:saved};}
    if(x.op==='enhance'){
      const speaker=x.diarize?'Speaker A':'';
      enhanced={text:'The balance is twelve million.',diarize:x.diarize,revision:++revision,
        turns:[{text:'The balance is twelve million.',speaker,start:3.2,end:7}]};
      meetings[0].enhanced_at=revision;
      return {revision};
    }
    if(x.op==='enhanced')return enhanced;
    if(x.op==='speaker_names'){
      for(const t of enhanced.turns)t.speaker=x.names[t.speaker];
      enhanced.revision=meetings[0].enhanced_at=++revision;
      return {revision};
    }
    if(x.op==='backup_library')return {message:'Backup saved.'};
    if(x.op==='restore_library'){window.blank=false;return {message:'Library restored.'};}
""").replace('window.requests.push(x);',r"""
    window.requests.push(x);
    if(x.op==='enhance'&&window.fail){
      queueMicrotask(()=>window.nativeReply(id,{ok:false,error:'Upload unavailable'}));
      return;
    }
""")


def exercise(page, screens, width):
    errors = []
    page.on('pageerror', lambda error: errors.append(str(error)))
    page.add_init_script(FAKE)
    page.goto(BASE + 'index.html#meeting/' + '2' * 32)
    sheet = page.locator('#meeting-sheet')

    def snap(name):
        assert page.evaluate('document.documentElement.scrollWidth<=innerWidth')
        if screens:
            page.screenshot(path=screens / f'{width}-{name}.png')

    def menu():
        page.click('#meeting-menu')
        page.click('[data-enhance-menu]')

    menu()
    expect(sheet).to_contain_text('ElevenLabs')
    expect(sheet).to_contain_text('$0.03')
    expect(page.locator('#speaker-labels')).to_be_checked()
    page.click('#meeting-sheet [data-close]')
    assert not page.evaluate("requests.some(x=>x.op==='enhance')")
    menu()
    page.fill('#enhance-key', 'synthetic-test')
    page.click('[data-enhance-now]')
    expect(page.locator('.enhanced-turn')).to_contain_text('Speaker A')
    assert page.evaluate("requests.filter(x=>x.op==='enhance'&&x.diarize&&x.confirmed).length") == 1
    page.click('[data-names]')
    page.fill('[data-speaker]', 'Rae <test>')
    page.click('[data-save-names]')
    expect(page.locator('.enhanced-turn strong')).to_have_text('Rae <test>')
    expect(page.locator('.enhanced-turn test')).to_have_count(0)
    snap('enhanced')
    page.click('[data-copy=original]')
    expect(page.locator('#assistant-feed')).to_contain_text('last two balances')
    page.click('[data-copy=enhanced]')
    expect(page.locator('#assistant-feed')).to_contain_text('Rae <test>')
    page.click('[data-layout=all]')
    expect(page.locator('#version-tools')).to_be_hidden()
    expect(page.locator('#assistant-feed')).to_contain_text('last two balances')
    menu()
    expect(sheet.locator('input[type=password]')).to_have_count(0)
    page.evaluate('window.fail=true')
    snap('enhance')
    page.click('[data-enhance-now]')
    expect(sheet).to_contain_text('Upload unavailable')
    page.click('#meeting-sheet [data-close]')
    page.click('[data-layout=transcript]')
    expect(page.locator('#assistant-feed')).to_contain_text('Rae <test>')
    page.evaluate('window.fail=false')
    menu()
    page.uncheck('#speaker-labels')
    page.click('[data-enhance-now]')
    expect(sheet).to_be_hidden()
    expect(page.locator('[data-names]')).to_have_count(0)
    expect(page.locator('.enhanced-turn')).to_contain_text('twelve million')
    assert not page.evaluate("requests.filter(x=>x.op==='enhance').at(-1).diarize")
    page.evaluate("location.hash='#settings'")
    page.click('#scribe-settings summary')
    expect(page.locator('#eleven-key')).to_have_value('')
    page.click('[data-library=restore]')
    expect(sheet).to_contain_text('empty library')
    expect(sheet.locator('[data-transfer]')).to_have_count(0)
    page.click('[data-close-library]')
    page.click('[data-library=backup]')
    expect(sheet).to_contain_text('unencrypted')
    snap('backup')
    page.click('[data-transfer=backup]')
    expect(page.locator('#notice')).to_contain_text('Backup saved')
    page.evaluate("window.blank=true;load()")
    page.click('[data-library=restore]')
    page.click('[data-transfer=restore]')
    expect(page.locator('#notice')).to_contain_text('Library restored')
    assert page.evaluate("requests.filter(x=>x.op==='restore_library'&&x.confirmed).length") == 1
    assert not errors, errors


if __name__ == '__main__':
    run_ui(exercise, __doc__)
