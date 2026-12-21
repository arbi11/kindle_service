"""Exercise the APK's export sheet with synthetic catalog and delivery results.

python tests/android_export_ui.py --apk path/to/app.apk [--screens path/to/folder]
"""
from playwright.sync_api import expect

from android_meeting_ui import BASE, run_ui


BRIDGE = r"""
(() => {
 const project={id:'1'.repeat(32),title:'Atlas',web_mode:'ask',brief:'Test'};
 const other={id:'2'.repeat(32),title:'Quarterly planning',web_mode:'ask',brief:'Other test'};
 const meetings=['Pricing review', 'Pricing review', 'Next steps'].map((title,i)=>({
  title,id:String(i+3).repeat(32),project_id:i===2?other.id:project.id,
  created_at:Date.now()-1000*i,status:'done',capture_active:0,duration:300
 }));
 const assistant={models:[{id:'test',label:'Test'}],suggestions_model:'test',suggestions_effort:'instant',
                  discussion_model:'test',discussion_effort:'medium'};
 const items=[];
 function add(kind,title,idx,bytes=1024,p=project){
  items.push({id:String(items.length+1),kind,title,project_id:p.id,
    meeting_ids:idx.map(i=>meetings[i].id),bytes,wav_bytes:8*bytes,
    applies_text_format:!['audio','metadata','attachment'].includes(kind)});
 }
 add('audio','Audio recording',[0],8*1024*1024);
 add('transcript','Transcript',[0]);
 add('enhanced','Enhanced transcript',[0]);
 add('discussion','Assistant discussion',[0]);
 add('insights','Suggestions & insights',[0]);
 add('references','References & citations',[0]);
 add('metadata','Meeting information',[0]);
 add('attachment','Loan tape.xlsx',[0,1]);
 add('attachment','<img src=x> '+ 'd'.repeat(100)+'.pdf',[0]);
 add('transcript','Transcript',[1]);
 items.at(-1).partial=true;
 add('context','Project brief',[]);
 add('context','Imported conversation',[],1024,other);
 add('transcript','Transcript',[2],1024,other);
 window.exportsSent=[];
 window.behavior='success';
 window.NativeHost={route(){},request(id,raw){
  const x=JSON.parse(raw);
  const result=(value,error)=>queueMicrotask(()=>nativeReply(id,{ok:!error,value,error}));
  switch(x.op){
   case 'home':return result({key_present:true,projects:[{...project,meetings:2}],active:[],shared:[],assistant});
   case 'project':return result({project,sessions:meetings.slice(0,2),contexts:[]});
   case 'meeting':return result({meeting:{...meetings[0],web_mode:'ask'},files:[],segments:[],questions:[],
    cards:[],card_total:0,pending:0,transcribed_through:0,transcription_pending:0});
   case 'usage':return result(null);
   case 'export_catalog':{
    const one=x.scope==='meeting',every=x.scope==='all';
    if(x.id!==(one?meetings[0].id:every?'':project.id))return result(null,'Wrong scope');
    if(window.empty)return result({items:[]});
    if(window.failCatalog)return result(null,'Finish recording first');
    const filtered=items.filter(i=>every||(one?i.meeting_ids.includes(x.id):i.project_id===x.id));
    if(window.showVersions){
     filtered[1]={...items[1],title:'Primary transcript · Scribe v3 · Dec 21 2026, 09:43:01'};
     filtered[2]={...items[2],id:'enhanced:m:a:5',title:'GPT-Transcribe · Dec 21 2026, 09:42:12'};
     filtered.push({...items[1],id:'original:m:5',kind:'original',title:'Original transcript'},
                   {...items[1],id:'corrected:m:5',kind:'corrected',title:'Corrected transcript'},
                   {...items[2],id:'enhanced:m:b:5',title:'Scribe v3 · Dec 21 2026, 09:41:00'});
    }
    return result({projects:every?[project,other]:[project],
      meetings:meetings.slice(0,one?1:every?3:2),items:filtered,skipped:every?1:0,missing:every?2:0});
   }
   case 'export_files':
    exportsSent.push(x);
    if(behavior==='hold'){window.release=()=>result({cancelled:true});return;}
    if(behavior==='error')return result(null,'Storage unavailable');
    return result({message:'Files saved'});
   default:throw Error('Unexpected '+x.op);
  }
 }};
})();
"""


def exercise(page, screens, width):
    errors = []
    page.on('pageerror', lambda error: errors.append(str(error)))
    page.on('request', lambda req: None if req.url.startswith(BASE) else errors.append(req.url))
    page.add_init_script(BRIDGE)
    page.goto(BASE+'index.html')
    sheet = page.locator('#meeting-sheet')
    status = sheet.locator('#export-status')
    save = sheet.locator('[data-deliver=save]')
    share = sheet.locator('[data-deliver=share]')
    master = sheet.locator('.export-master > label input')
    group = sheet.locator('.export-group')
    close = sheet.locator('[data-close]')

    def item(number):
        return sheet.locator(f'[data-item="{number-1}"]')

    def check(stage):
        assert not errors, errors
        assert page.evaluate("""()=>[...document.querySelectorAll('dialog[open], #export-panel, .export-scroll, .export-row, .export-group, .export-buttons')]
          .every(el=>!el.clientWidth||el.scrollWidth <= el.clientWidth+1)"""), (stage, width)
        if screens:
            page.screenshot(path=str(screens / f'{width}-export-{stage}.png'))

    page.locator('.project').first.click()
    page.locator('.history-row').first.click()
    page.click('#meeting-menu')
    page.click('[data-export=meeting]')
    expect(save).to_be_disabled()
    expect(share).to_be_disabled()
    expect(sheet.locator('img')).to_have_count(0)
    item(1).check()
    expect(status).to_contain_text('1 file · ≈ 8 MB')
    item(2).check()
    expect(status).to_contain_text('2 files · ≈ 8 MB · Separate files')
    item(4).check()
    expect(status).to_contain_text('3 files · ≈ 8 MB before ZIP')
    check('meeting')
    sheet.locator('[name=audio]').select_option('wav')
    sheet.locator('[name=text]').select_option('md')
    expect(status).to_contain_text('64 MB')
    group.locator('summary').click()
    item(9).check()
    expect(status).to_contain_text('4 files')
    check('attachments')
    page.evaluate("behavior='hold'")
    share.click()
    expect(share).to_be_disabled()
    expect(save).to_be_disabled()
    expect(item(1)).to_be_disabled()
    assert page.evaluate('exportsSent') == [
        dict(op='export_files', scope='meeting', id='3'*32, items=['1','2','4','9'],
             audio='wav', text='md', action='share')]
    page.evaluate('release()')
    expect(share).to_be_enabled()
    expect(item(9)).to_be_checked()
    page.evaluate("behavior='error'")
    save.click()
    expect(status).to_have_text('Storage unavailable')
    expect(save).to_be_enabled()
    master.check()
    expect(status).to_contain_text('9 files')
    master.uncheck()
    expect(share).to_be_disabled()
    page.evaluate("behavior='success'")
    item(2).check()
    save.click()
    expect(sheet).to_be_hidden()
    assert page.evaluate('exportsSent.at(-1).items') == ['2']

    page.click('#back')
    page.click('#project-menu')
    page.click('[data-export=project]')
    outer = sheet.locator('fieldset > .export-group')
    expect(outer).to_have_count(3)
    titles = outer.locator(':scope > details > summary > span').all_inner_texts()
    assert titles[0] != titles[1], titles
    outer.nth(0).locator('input').first.check()
    expect(status).to_contain_text('9 files')
    outer.nth(1).locator('summary').first.click()
    expect(outer.nth(1)).to_contain_text('Partial transcript')
    outer.nth(1).locator('input').first.check()
    expect(status).to_contain_text('10 files')
    check('project')
    share.click()
    x = page.evaluate('exportsSent.at(-1)')
    assert x == dict(op='export_files', id='1'*32, scope='project', action='share',
                     audio='m4a', text='txt', items=[str(i) for i in range(1,11)])

    page.click('#back')
    page.click('[href="#settings"]')
    page.locator('[data-export=all]').evaluate(
        "el=>{for(const d of document.querySelectorAll('details'))if(d.contains(el))d.open=true}")
    page.click('[data-export=all]')
    expect(sheet).to_contain_text('1 busy meeting skipped.')
    expect(sheet).to_contain_text('2 files unavailable.')
    expect(outer).to_have_count(2)
    sheet.locator('.export-types summary').click()
    sheet.locator('.export-types label').filter(has_text='Transcript').first.click()
    expect(status).to_contain_text('3 files')
    check('types')
    # Select all must count each shared file only once.
    master.check()
    expect(status).to_contain_text('13 files')
    master.uncheck()
    expect(share).to_be_disabled()
    sheet.locator('.export-types label').filter(has_text='Transcript').first.click()
    share.click()
    assert page.evaluate('exportsSent.at(-1)') == dict(op='export_files',id='',scope='all',
             action='share',audio='m4a',text='txt',items=['2','10','13'])
    page.click('[data-export=all]')
    outer.first.locator('summary').first.click()
    calls = outer.first.locator(':scope > details > .export-nested > .export-group')
    calls.nth(0).locator('summary').first.click()
    calls.nth(0).locator('.export-group summary').click()
    item(8).first.check()
    # A shared attachment checked in one meeting is also selected in its other meeting.
    expect(item(8).nth(1)).to_be_checked()
    item(2).check()
    check('library')
    expect(status).to_contain_text('Separate files')
    save.click()
    assert page.evaluate('exportsSent.at(-1)') == dict(op='export_files', id='', scope='all',
            action='save', audio='m4a', text='txt', items=['2','8'])
    page.evaluate("window.showVersions=true")
    page.click('[data-export=all]')
    sheet.locator('.export-types summary').click()
    sheet.locator('.export-types label').filter(has_text='Transcript · Primary').click()
    expect(status).to_contain_text('3 files')
    sheet.locator('.export-types label').filter(has_text='Original transcript').click()
    sheet.locator('.export-types label').filter(has_text='Corrected transcript').click()
    sheet.locator('.export-types label').filter(has_text='Other full transcripts').click()
    expect(status).to_contain_text('7 files')
    check('versions')
    save.click()
    expect(sheet).to_be_hidden()
    assert page.evaluate('exportsSent.at(-1).items') == [
        '2', 'enhanced:m:a:5', '10', '13', 'original:m:5', 'corrected:m:5', 'enhanced:m:b:5']
    page.evaluate("window.failCatalog=true")
    page.click('[data-export=all]')
    expect(sheet).to_contain_text('Finish recording first')
    expect(save).to_have_count(0)
    close.click()
    page.evaluate("window.empty=true")
    page.click('[data-export=all]')
    expect(sheet).to_contain_text('No files available')
    expect(share).to_have_count(0)
    assert not errors, errors


if __name__ == '__main__':
    run_ui(exercise, __doc__)
