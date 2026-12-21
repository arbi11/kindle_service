"""Review, correct and switch saved transcripts with a simulated, offline Android bridge."""
import io
import wave

from playwright.sync_api import expect

from android_meeting_ui import BASE, BRIDGE, run_ui


# A 4:20 recording. The first gap has six empty clips, the second includes
# the final five seconds. The only text between the gaps starts at 03:30.
FAKE = BRIDGE.replace('function respond(x) {', r"""
  const meeting=meetings[0], versions=[];
  const originals=[
    'The numbers from the last quarter are ready.',
    'Can we refresh the pricing report this morning?',
    'I’ll check when the data arrives.',
    'Let’s confirm the final file before we send it.',
    'I’m running the regression now.',
    'Three accounts are still using estimates.',
    'Will the updated asset tape affect those exceptions?',
    'I’ll send the results after the next run.'
  ];
  const clips=Array.from({length:18},(_,i)=>{
    const text=originals[i]||(i===14?'Can you also send them to both teams?':'');
    return {id:'seg_'+meeting.id+'_'+(i+1),ordinal:i+1,start:i*15,end:Math.min(i*15+15,260),
      transcribed:1,reason:text?'speech':i>=15?'empty':'signal',text};
  });
  Object.assign(meeting,{duration:260,transcript_revision:0,primary:'original',enhancing:false});
  function refresh() {
    const blank=c=>!c.text&&!c.fix;
    const gaps=clips.filter(blank);
    meeting.has_fixes=clips.some(c=>!!c.fix);
    meeting.gap_count=gaps.filter((c,i)=>!i||c.start!==gaps[i-1].end).length;
    meeting.gap_seconds=gaps.reduce((total,c)=>total+c.end-c.start,0);
    const current=versions.find(v=>v.id===meeting.primary);
    const rows=current?current.turns.map((turn,i)=>({...turn,transcribed:1,ordinal:i+1,id:'segv_'+current.id+'_'+i})):
      clips.map(c=>({...c,text:meeting.primary==='corrected'&&c.fix?c.fix:c.text}));
    segments.splice(0,segments.length,...rows);
  }
  refresh();
  window.changeMeeting=fields=>{Object.assign(meeting,fields);refresh();};
  function respond(x) {
    const revision=meeting.transcript_revision;
    const getClip=id=>clips.find(c=>c.id===id);
    if(x.op==='home')return {key_present:true,eleven_present:true,projects:[project],active:[]};
    if(x.op==='transcripts')return {revision,primary:meeting.primary,clips,
      versions:versions.map(({id,model,created_at})=>({id,model,created_at}))};
    if(x.op==='transcript_version')return {...versions.find(v=>v.id===x.version),revision};
    if(x.op==='retranscribe'||x.op==='transcript_change'){
      if(x.id!==meeting.id||x.revision!==revision)throw Error('Stale or wrong meeting');
      if(x.op==='retranscribe'){
        if(!x.confirmed)throw Error('Unconfirmed request');
        if(x.scope!=='full'){
          const results=x.clips.map((id,i)=>window.partial&&i>0?
            {id,text:'',error:'Connection lost. Check usage before retrying.'}:
            {id,text:'Please rerun the pilot with a fresh asset tape.'});
          return {revision,results};
        }
        const id=String(versions.length+3).repeat(32);
        const text='The client approved a second pilot.';
        versions.unshift({id,model:x.model,diarize:x.diarize,created_at:now,text,
          turns:[{text,speaker:x.diarize?'Speaker A':'',start:120,end:134}]});
        return {revision:++meeting.transcript_revision,version:id};
      }
      switch(x.action){
        case 'apply':
          for(const c of x.changes)Object.assign(getClip(c.id),{fix:c.text,fix_model:x.model});
          meeting.primary='corrected';break;
        case 'undo':
          for(const id of x.clips)delete getClip(id).fix;
          if(!clips.some(c=>c.fix))meeting.primary='original';break;
        case 'primary': meeting.primary=x.version;break;
        case 'rename':
          for(const t of versions.find(v=>v.id===x.version).turns)t.speaker=x.names[t.speaker];break;
        default:throw Error(x.action);
      }
      refresh();
      return {revision:++meeting.transcript_revision,primary:meeting.primary};
    }
""")


def exercise(page, screens, width):
    errors = []
    page.on('pageerror', lambda error: errors.append(str(error)))
    page.add_init_script(FAKE)
    mid = '2' * 32
    wav = io.BytesIO()
    with wave.open(wav, 'wb') as audio:
        audio.setparams((1, 2, 16000, 0, 'NONE', ''))
        audio.writeframes(bytes(15 * 32000))
    origin = BASE.removesuffix('assets/')
    page.route(origin + 'audio/*', lambda r: r.fulfill(body=wav.getvalue(), content_type='audio/wav'))
    page.add_init_script("""
        window.playback=[];
        const originalPlay=HTMLMediaElement.prototype.play;
        HTMLMediaElement.prototype.play=function(){
          window.playback.push(this);
          return originalPlay.call(this);
        };
    """)
    page.goto(BASE + 'index.html#meeting/' + mid)
    sheet = page.locator('#meeting-sheet')
    feed = page.locator('#assistant-feed')

    def check(stage):
        assert not errors, errors
        overflow = page.evaluate("""()=>[...document.querySelectorAll(
            'html,body,#app,#main,#version-tools,#assistant-feed,.tx-gap,.tx-gap-summary,dialog[open],#sheet-content'
        )].filter(e=>e.clientWidth && e.scrollWidth>e.clientWidth+1).map(e=>e.id||e.className||e.tagName)""")
        assert not overflow, (stage, width, overflow)
        if screens:
            page.screenshot(path=screens / f'{width}-{stage}.png')

    def click(action):
        page.locator(f'[data-tx="{action}"]:visible').click()

    def uploads():
        return page.evaluate("requests.filter(x=>x.op==='retranscribe')")

    def clip(n):
        return f'seg_{mid}_{n}'

    def version(name):
        click('versions')
        page.click(f'[data-tx=version][data-id="{name}"]')

    expect(page.locator('.tx-gap-summary')).to_contain_text('2:05')
    check('gaps-summary')
    click('gaps')
    gaps = feed.locator('[data-tx=gap]')
    expect(gaps.first).to_have_attribute('aria-expanded', 'true')
    page.click('[data-layout=all]')
    click('dismiss')
    expect(page.locator('.tx-gap-summary')).to_be_hidden()
    page.click('[data-layout=transcript]')
    feed.locator('.tx-row > span').first.click()
    expect(sheet).to_contain_text('last quarter')
    click('multi')
    expect(feed.locator('input[data-clip]:checked')).to_have_count(1)
    click('clear')
    assert not uploads()
    expect(gaps).to_have_count(2)
    expect(gaps.first).to_contain_text('02:00–03:30')
    expect(gaps.last).to_contain_text('03:45–04:20')
    expect(feed.locator('.tx-gap input[data-clip]:visible')).to_have_count(6)
    play = feed.locator('.tx-gap [data-tx=play]:visible').first
    play.click()
    assert page.evaluate("""async()=>{
      const audio=playback[0];
      if(!audio.currentTime)await new Promise(done=>{
        audio.addEventListener('timeupdate',done,{once:true});
        setTimeout(done,3000);
      });
      return audio.currentTime>0;
    }""")
    assert page.evaluate("playback[0].src") == origin + "audio/" + clip(9)
    play.click()
    assert page.evaluate("playback[0].paused")
    assert not uploads()
    feed.locator(f'input[data-clip="{clip(11)}"]').check()
    feed.locator(f'input[data-clip="{clip(12)}"]').check()
    check('expanded-gaps')
    click('selected')
    expect(sheet.locator('input[name=scope][value=clips]')).to_be_checked()
    expect(sheet).to_contain_text('0:30')
    sheet.locator('#tx-model').select_option('gpt-transcribe')
    expect(sheet.locator('#tx-cost')).to_contain_text('$0.002')
    expect(sheet.locator('#speaker-labels')).not_to_be_visible()
    assert not uploads(), 'A selection alone must not submit audio'
    check('selected-clips')
    page.evaluate('window.partial=true')
    click('send')
    expect(sheet).to_contain_text('Please rerun')
    expect(sheet).to_contain_text('Connection lost')
    expect(sheet.locator(f'input[data-result="{clip(11)}"]')).to_be_checked()
    sent = uploads()
    assert len(sent) == 1 and sent[0]['scope'] == 'clips' and sent[0]['confirmed']
    assert sent[0]['clips'] == [clip(11), clip(12)] and not sent[0]['diarize']
    assert sent[0]['model'] == 'gpt-transcribe'
    assert not page.evaluate("requests.some(x=>x.op==='transcript_change')")
    check('partial-review')
    click('apply')
    expect(feed).to_contain_text('Please rerun')
    applied = page.evaluate("requests.find(x=>x.op==='transcript_change')")
    assert applied['action'] == 'apply' and applied['changes'] == [
        {'id': clip(11), 'text': 'Please rerun the pilot with a fresh asset tape.'}]
    page.click('[data-layout=all]')
    expect(feed).to_contain_text('Please rerun')
    page.click('[data-layout=transcript]')
    version('original')
    expect(feed).not_to_contain_text('Please rerun')
    version('corrected')
    feed.locator(f'[data-tx=clip][data-id="{clip(11)}"]').click()
    click('undo')
    expect(feed).not_to_contain_text('Please rerun')
    assert len(uploads()) == 1, 'Failed clips must not be auto-retried'

    # A pending confirmation becomes invalid if another operation changes the transcript.
    click('enhance')
    expect(sheet.locator('[data-tx=send]')).to_be_visible()
    page.evaluate("changeMeeting({transcript_revision:3}); poll()")
    expect(sheet).to_be_hidden()
    assert len(uploads()) == 1

    # Check full pass, price preview and speaker labels. Switching versions
    # to read or rename speakers must not change the primary on its own.
    page.evaluate('window.partial=false')
    click('enhance')
    expect(sheet.locator('#tx-model')).to_have_value('scribe_v3')
    expect(sheet.locator('input[name=scope][value=full]')).to_be_checked()
    expect(sheet.locator('#speaker-labels')).to_be_checked()
    expect(sheet.locator('#tx-cost')).to_contain_text('$0.014')
    check('full-enhancement')
    click('send')
    expect(feed).to_contain_text('Speaker A')
    assert len(uploads()) == 2
    full = uploads()[-1]
    assert full['model'] == 'scribe_v3' and full['scope'] == 'full' and full['diarize'] and not full['clips']
    click('names')
    sheet.locator('[data-speaker]').fill('Rae <test>')
    sheet.locator('[data-save-names]').click()
    expect(feed).to_contain_text('Rae <test>')
    expect(feed.locator('test')).to_have_count(0)
    check('full-preview')
    page.click('[data-layout=all]')
    expect(feed).not_to_contain_text('approved a second pilot')
    page.click('[data-layout=transcript]')
    version('3' * 32)
    click('primary')
    page.click('[data-layout=all]')
    expect(feed).to_contain_text('approved a second pilot')
    expect(feed).not_to_contain_text('quarter are ready')
    page.click('[data-layout=transcript]')
    version('original')
    click('primary')
    expect(feed).to_contain_text('quarter are ready')

    # All blanks includes the short last clip, even if its original pass was silent.
    click('enhance')
    sheet.locator('input[name=scope][value=gaps]').check()
    expect(sheet).to_contain_text('2:05')
    expect(sheet.locator('#speaker-labels')).not_to_be_visible()
    assert len(uploads()) == 2
    click('send')
    expect(sheet.locator('input[data-result]:checked')).to_have_count(9)
    assert len(uploads()) == 3
    batch = uploads()[-1]
    assert batch['scope'] == 'gaps' and not batch['diarize']
    assert batch['clips'] == [clip(n) for n in [9, 10, 11, 12, 13, 14, 16, 17, 18]]
    assert all(x['confirmed'] and x['id'] == mid for x in uploads())
    check('gap-review')


if __name__ == '__main__':
    run_ui(exercise, __doc__)
