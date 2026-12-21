"""Saved-meeting enhancements and backups in APK assets, using an offline bridge."""
from playwright.sync_api import expect
from android_meeting_ui import BASE, BRIDGE, run_ui

FAKE = BRIDGE.replace('function respond(x) {', r"""
  let saved=false, revision=0;
  const versions=[];
  Object.assign(meetings[0],{transcript_revision:0,primary:'original'});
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
    if(x.op==='transcripts')return {revision,primary:'original',clips:segments,
      versions:versions.map(({id,model,created_at})=>({id,model,created_at}))};
    if(x.op==='transcript_version')return {...versions.find(v=>v.id===x.version),revision};
    if(x.op==='retranscribe'){
      if(!x.confirmed||x.model!=='scribe_v3'||!saved||x.scope!=='full'||x.revision!==revision)
        throw Error('Unexpected enhancement');
      const speaker=x.diarize?'Speaker A':'',id=String(versions.length+3).repeat(32);
      versions.unshift({id,model:x.model,created_at:now,text:'The balance is twelve million.',diarize:x.diarize,
        turns:[{text:'The balance is twelve million.',speaker,start:3.2,end:7}]});
      meetings[0].transcript_revision=++revision;
      return {revision,version:id};
    }
    if(x.op==='transcript_change'&&x.action==='rename'){
      for(const t of versions.find(v=>v.id===x.version).turns)t.speaker=x.names[t.speaker];
      meetings[0].transcript_revision=++revision;
      return {revision,primary:'original'};
    }
    if(x.op==='backup_library')return {message:'Backup saved.'};
    if(x.op==='restore_library'){window.blank=false;return {message:'Library restored.'};}
""").replace('window.requests.push(x);',r"""
    window.requests.push(x);
    if(x.op==='retranscribe'&&window.fail){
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
        page.click('#meeting-sheet [data-tx=enhance]')
        if sheet.locator('#tx-model').input_value() != 'scribe_v3':
            sheet.locator('#tx-model').select_option('scribe_v3')

    menu()
    expect(sheet).to_contain_text('ElevenLabs')
    expect(sheet).to_contain_text('$0.029')
    expect(page.locator('#speaker-labels')).to_be_checked()
    page.click('#meeting-sheet [data-close]')
    assert not page.evaluate("requests.some(x=>x.op==='retranscribe')")
    menu()
    page.fill('#enhance-key', 'synthetic-test')
    page.click('[data-tx=send]')
    expect(page.locator('.enhanced-turn')).to_contain_text('Speaker A')
    assert page.evaluate("requests.filter(x=>x.op==='retranscribe'&&x.diarize&&x.confirmed).length") == 1
    page.click('[data-tx=names]')
    page.fill('[data-speaker]', 'Rae <test>')
    page.click('[data-save-names]')
    expect(page.locator('.enhanced-turn strong')).to_have_text('Rae <test>')
    expect(page.locator('.enhanced-turn test')).to_have_count(0)
    snap('enhanced')
    page.click('[data-tx=versions]')
    page.click('[data-tx=version][data-id=original]')
    expect(page.locator('#assistant-feed')).to_contain_text('last two balances')
    page.click('[data-tx=versions]')
    page.click('[data-tx=version][data-id="' + '3' * 32 + '"]')
    expect(page.locator('#assistant-feed')).to_contain_text('Rae <test>')
    page.click('[data-layout=all]')
    expect(page.locator('#version-tools')).to_be_hidden()
    expect(page.locator('#assistant-feed')).to_contain_text('last two balances')
    menu()
    expect(sheet.locator('input[type=password]')).to_have_count(0)
    page.evaluate('window.fail=true')
    snap('enhance')
    page.click('[data-tx=send]')
    expect(sheet).to_contain_text('Upload unavailable')
    page.click('#meeting-sheet [data-close]')
    page.click('[data-layout=transcript]')
    expect(page.locator('#assistant-feed')).to_contain_text('Rae <test>')
    page.evaluate('window.fail=false')
    menu()
    page.uncheck('#speaker-labels')
    page.click('[data-tx=send]')
    expect(sheet).to_be_hidden()
    expect(page.locator('[data-tx=names]')).to_have_count(0)
    expect(page.locator('.enhanced-turn')).to_contain_text('twelve million')
    assert not page.evaluate("requests.filter(x=>x.op==='retranscribe').at(-1).diarize")
    page.click('[data-tx=versions]')
    expect(sheet.locator('[data-tx=version]')).to_have_count(3)
    page.click('[data-tx=version][data-id="' + '3' * 32 + '"]')
    expect(page.locator('.enhanced-turn strong')).to_have_text('Rae <test>')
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
