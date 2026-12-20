"""Check attachment and context controls from an APK with a simulated Android bridge.

python tests/android_files_ui.py --apk path/to/app.apk [--screens path/to/folder]
"""
from playwright.sync_api import expect

from android_meeting_ui import BASE, run_ui


# sessionStorage simulates the native meeting record across a WebView reload.
# The app is responsible for requesting attachment links, persisting the two
# preferences via the bridge and handling both success and failure.
BRIDGE = r"""
(() => {
  const now=Date.now(), pid='1'.repeat(32);
  const project={id:pid,title:'Portfolio review',brief:'Monthly review',web_mode:'ask'};
  const meetings=['Tape review','Investor call'].map((title,i)=>({
    id:String(i+2).repeat(32),title,project_id:pid,created_at:now-i*86400000,
    status:i?'done':'listening',capture_active:i?0:1,duration:300,
    meeting_context:1,project_context:0,focus:null
  }));
  const card={id:'6'.repeat(32),kind:'ask',title:'Who will check the totals?',text:'',
              status:'open',citations:[],updated_at:now};
  const state=JSON.parse(sessionStorage.getItem('filesFixture'))||{meetings:meetings.slice(1),contexts:[]};
  const find=id=>state.meetings.find(m=>m.id===id);
  const belongs=(source,id)=>source.meetings.some(m=>m.id===id);
  const ids=['a','b','c'].map(id=>id.repeat(32));
  const titles=['Exceptions & adjustments.xlsx','Review deck.pdf','Investment policy.docx'];
  const questions=[];
  window.requests=[];
  window.pick=[];
  function respond(x){
    switch(x.op){
      case 'home':return {key_present:true,shared:[],active:[],
        projects:[{...project,meetings:state.meetings.length,last_call:now}]};
      case 'project':return {project,sessions:state.meetings,contexts:state.contexts};
      case 'prepare_meeting':{
        if(x.project_id!==pid||find(meetings[0].id))throw Error('Unexpected prepared meeting');
        const draft={...meetings[0],title:x.title,status:'draft',capture_active:0,duration:0};
        state.meetings.unshift(draft);
        return {meeting_id:draft.id};
      }
      case 'start':{
        const m=find(x.meeting_id);
        if(!m||m.status!=='draft'||x.project_id!==pid)throw Error('Unexpected recording');
        Object.assign(m,{capture_active:1,status:'listening',duration:300});
        return {meeting_id:m.id};
      }
      case 'meeting':{
        const m=find(x.id);
        if(!m)throw Error('Unknown meeting');
        const files=state.contexts.filter(c=>belongs(c,m.id));
        const cards=m.status==='draft'?[]:[card];
        return {meeting:{...m,web_mode:project.web_mode},files,
          project_file_count:state.contexts.length-files.length,
          segments:[],cards,card_total:cards.length,questions:questions.filter(q=>q.meeting_id===m.id),
          transcribed_through:m.duration,transcription_pending:0,pending:0};
      }
      case 'set_topic':
        find(x.meeting_id).focus=x.discussion_id?{id:card.id,title:card.title}:null;
        return {};
      case 'choose':{
        if(x.kind!=='attachment'||x.project_id!==pid)throw Error('Wrong picker');
        const m=find(x.meeting_id);
        if(x.meeting_id&&!m)throw Error('Unknown meeting');
        const picks=window.pick;
        window.pick=[];
        if(!picks.length)return {cancelled:true};
        const added=picks.map(i=>{
          let file=state.contexts.find(c=>c.id===ids[i]);
          if(!file){
            file={id:ids[i],kind:['xlsx','pdf','docx'][i],title:titles[i],meetings:[],
              first_id:'ctx_'+ids[i]+'_1',created_at:now+i,detail:JSON.stringify({passages:5})};
            state.contexts.push(file);
          }
          if(m&&!belongs(file,m.id))file.meetings.push({id:m.id,title:m.title});
          return {name:file.title,source_id:file.id};
        });
        return {added,selected:added.length,errors:[],archives:[]};
      }
      case 'source':{
        const source=state.contexts.find(c=>c.first_id===x.id);
        return {id:x.id,source_title:source.title,role:'document',locator:'Balances · A1:B2',
          text:'Calculated balance 12500'};
      }
      case 'set_context':{
        if([x.project_context,x.meeting_context].some(v=>typeof v!=='boolean'))
          throw Error('Expected explicit Boolean switches');
        const m=find(x.meeting_id);
        m.meeting_context=Number(x.meeting_context);
        m.project_context=Number(x.project_context);
        return {};
      }
      case 'ask':{
        const m=find(x.meeting_id);
        const id='f'.repeat(32);
        questions.push({id,meeting_id:m.id,question:x.question,status:'done',elapsed:300,
           created_at:Date.now(),answer:'Look at the revised totals.',citations:[],
           discussion_title:m.focus?.title,web_search:0});
        return {question_id:id};
      }
      default: throw Error('Unexpected native request '+x.op);
    }
  }
  window.NativeHost={route(){},request(id,payload){
    const x=JSON.parse(payload);
    requests.push(x);
    if(x.op==='set_context'&&window.failOnce){
      window.failOnce=false;
      queueMicrotask(()=>window.nativeReply(id,{ok:false,error:'Could not save context'}));
      return;
    }
    const value=structuredClone(respond(x));
    sessionStorage.setItem('filesFixture',JSON.stringify(state));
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
    page.locator('.project').click()
    mid, other = '2'*32, '3'*32
    meetings = page.locator('.history-row')
    tab = page.locator('[data-layout=files]')
    feed = page.locator('#assistant-feed')
    rows = feed.locator('.source-row[data-file]')
    bolt = page.locator('#prompts')
    sheet = page.locator('#meeting-sheet')
    draft = page.locator('#question')
    topic = page.locator('#topic')
    details = page.locator('#context-details')
    web = sheet.locator('[data-web]')
    meeting = sheet.locator('[data-context=meeting]')
    project = sheet.locator('[data-context=project]')

    def requests(op):
        return page.evaluate('op=>requests.filter(x=>x.op===op)', op)

    def check(stage):
        assert not errors, errors
        overflow = page.evaluate("""() => [...document.querySelectorAll(
          'html,body,header,main,#view-tools,#assistant-feed,.source-row,#composer,#ask-form,dialog[open],.prompt-choice')]
          .filter(e=>e.clientWidth && e.scrollWidth>e.clientWidth+1).map(e=>e.id||e.className||e.tagName)""")
        assert not overflow, (width, stage, overflow)
        if screens:
            page.screenshot(path=str(screens / f'{width}-{stage}.png'))

    def choose(picks, meeting_id=None):
        page.evaluate('picks=>window.pick=picks', picks)
        button = page.locator('[data-choose=attachment]')
        button.click()
        expected = {'op':'choose', 'project_id':'1'*32, 'kind':'attachment'}
        if meeting_id:
            expected['meeting_id'] = meeting_id
        assert requests('choose')[-1] == expected
        expect(button).to_be_enabled()

    def switches(meeting_on, project_on, web_on=False):
        for button, label, enabled in [(meeting, 'Add meeting context', meeting_on),
                                        (project, 'Add project context', project_on),
                                        (web, 'Allow web search', web_on)]:
            expect(button).to_have_attribute('role', 'switch')
            expect(button).to_have_attribute('aria-checked', str(enabled).lower())
            expect(button).to_contain_text(label)

    def close():
        page.evaluate('window.goBack()')
        expect(page.locator('dialog[open]')).to_have_count(0)

    def edit(button, meeting_on, project_on, web_on=True):
        n = len(requests('set_context'))
        button.click()
        switches(meeting_on, project_on, web_on)
        assert requests('set_context')[n:] == [{
            'op':'set_context', 'meeting_id':mid,
            'meeting_context':meeting_on, 'project_context':project_on}]
        expect(button).to_be_enabled()

    # A project-only attachment must not appear in either meeting's Files list.
    details.locator('summary').first.click()
    choose([2])
    expect(details).to_contain_text('Investment policy.docx')
    page.click('[data-new-meeting]')
    page.fill('#meeting-title', 'Tape review')
    page.click('#prepare-meeting')
    expect(tab).to_have_attribute('aria-pressed', 'true')
    assert requests('prepare_meeting') == [
        {'op':'prepare_meeting', 'project_id':'1'*32, 'title':'Tape review'}]
    expect(rows).to_have_count(0)
    choose([], mid)
    expect(rows).to_have_count(0)
    choose([1], mid)
    expect(rows).to_have_count(1)
    bolt.click()
    switches(True, False)
    edit(meeting, False, False, False)
    close()
    expect(page.locator('#file-access')).to_contain_text('off')
    assert not requests('start')
    check('prepared-files')
    page.locator('[data-start-prepared]').click()
    expect(feed).to_have_attribute('data-view', 'all')
    assert requests('start') == [{'op':'start', 'meeting_id':mid,
                                  'project_id':'1'*32, 'title':'Tape review'}]
    bolt.click()
    switches(False, False)
    edit(meeting, True, False, False)
    close()
    feed.locator('[data-discuss]').click()
    expect(topic).to_contain_text('Who will check')
    question = 'What do the totals mean?'
    draft.fill(question)
    tab.click()
    expect(rows).to_have_count(1)
    expect(feed).to_contain_text('Review deck.pdf')
    choose([0, 1], mid)
    expect(tab).to_contain_text('2')
    expect(rows).to_have_count(2)
    expect(feed).not_to_contain_text('Investment policy')
    expect(page.locator('[data-stop]')).to_be_visible()
    check('meeting-files')
    first = rows.filter(has_text='Exceptions & adjustments')
    first.click()
    expect(page.locator('#source-dialog')).to_contain_text('Calculated balance')
    assert requests('source')[-1]['id'] == 'ctx_' + 'a'*32 + '_1'
    close()
    choose([0], mid)
    expect(rows).to_have_count(2)
    expect(draft).to_have_value(question)
    expect(page.locator('#notice')).to_contain_text('Already attached.')
    expect(page.locator('#notice')).to_be_hidden(timeout=5000)

    bolt.click()
    switches(True, False)
    expect(meeting.locator('small')).to_contain_text('2')
    expect(project.locator('small')).to_contain_text('1')
    check('context-defaults')
    web.click()
    edit(project, True, True)
    edit(meeting, False, True)
    edit(project, False, False)
    edit(meeting, True, False)
    edit(project, True, True)
    check('context-permissions')
    close()
    expect(topic).to_contain_text('Who will check')
    expect(draft).to_have_value(question)
    assert not requests('ask') and not requests('confirm_web')
    page.locator('#ask-form [type=submit]').click()
    expect(feed).to_have_attribute('data-view', 'all')
    expect(feed).to_contain_text('Look at the revised totals.')
    assert requests('ask') == [{'op':'ask', 'meeting_id':mid, 'question':question,
                                'discussion_id':'6'*32, 'web_allowed':True}]
    bolt.click()
    switches(True, True)
    close()
    page.reload()
    bolt.click()
    switches(True, True)
    close()
    tab.click()
    expect(rows).to_have_count(2)

    # A failed context write must not leave a misleading switch state.
    bolt.click()
    page.evaluate('window.failOnce=true')
    project.click()
    assert requests('set_context')[-1]['project_context'] is False
    expect(sheet.locator('[role=alert]')).to_have_text('Could not save context')
    expect(project).to_be_enabled()
    switches(True, True)
    close()
    page.click('#back')
    meetings.nth(1).click()
    bolt.click()
    switches(True, False)
    expect(meeting.locator('small')).to_contain_text('0')
    expect(project.locator('small')).to_contain_text('3')
    close()
    tab.click()
    expect(rows).to_have_count(0)
    choose([1], other)
    expect(rows).to_have_count(1)
    expect(feed).to_contain_text('Review deck.pdf')
    expect(feed).not_to_contain_text('Exceptions & adjustments')
    expect(feed).not_to_contain_text('Investment policy')

    # The project lists each source once, with all the meeting origins it links to.
    page.click('#back')
    details.locator('summary').first.click()
    files = details.locator('.source-row[data-file]')
    expect(files).to_have_count(3)
    deck = files.filter(has_text='Review deck.pdf')
    expect(deck).to_contain_text('Tape review')
    expect(deck).to_contain_text('Investor call')
    expect(files.filter(has_text='Investment policy')).not_to_contain_text('Tape review')
    sheet_file = files.filter(has_text='Exceptions & adjustments')
    expect(sheet_file).to_contain_text('Tape review')
    expect(sheet_file).not_to_contain_text('Investor call')
    check('project-files')
    sheet_file.click()
    expect(page.locator('#source-dialog')).to_contain_text('Calculated balance')
    close()
    assert not errors, errors


if __name__ == '__main__':
    run_ui(exercise, __doc__)
