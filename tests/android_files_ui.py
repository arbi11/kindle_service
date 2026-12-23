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
  window.finishMigration=i=>{
    const c=state.contexts.find(c=>c.id===ids[i]);
    Object.assign(c,{markdown:'ready',indexing:0,first_id:'ctx_'+ids[i]+'_3'});
  };
  function respond(x){
    switch(x.op){
      case 'home':return {key_present:true,shared:[],active:[],
        projects:[{...project,meetings:state.meetings.length,last_call:now}]};
      case 'shared_item':return state.shared||{id:x.id,title:'Recording',status:'ready',
        items:[{kind:'recording',name:'Lecture.m4a'}]};
      case 'shared_import':return state.shared={id:x.id,project_id:x.project_id,title:'Recording',
        status:'error',error:'Please retry',drive_sync:x.drive_sync,assistant_enabled:x.assistant_enabled,items:[{kind:'recording',name:'Lecture.m4a'}]};
      case 'context_review':return state.meetings.filter(m=>!m.project_context||!m.meeting_context);
      case 'context_enable':
        for(const selection of x.meetings)Object.assign(find(selection.id),{meeting_context:1,project_context:1});
        return {updated:x.meetings.length};
      case 'export_knowledge':return {cancelled:false};
      case 'retry_markdown':{
        const c=state.contexts.find(s=>s.id===x.source_id);
        if(x.project_id!==pid||x.meeting_id&&!find(x.meeting_id))throw Error('Wrong source scope');
        c.markdown='pending';
        return {queued:true};
      }
      case 'meeting_takeaways':return [{key:'due',kind:'commitment',state:'tentative',revision:12,
           text:'Target is Friday',citation_ids:['ctx_'+ids[1]+'_1']}];
      case 'edit_takeaway':return [{...x,user_reviewed:true,kind:'commitment',citation_ids:['ctx_'+ids[1]+'_1']}];
      case 'project':return {project,sessions:state.meetings,contexts:state.contexts};
      case 'meeting_history':return {sessions:state.meetings,session_count:state.meetings.length,has_more:false};
      case 'prepare_meeting':{
        if(x.project_id!==pid||find(meetings[0].id))throw Error('Unexpected prepared meeting');
        const draft={...meetings[0],project_context:1,title:x.title,status:'draft',capture_active:0,duration:0,
          assistant_enabled:Number(x.assistant_enabled!==false)};
        state.meetings.unshift(draft);
        return {meeting_id:draft.id};
      }
      case 'meeting_assistant':{
        find(x.meeting_id).assistant_enabled=Number(x.enabled);
        return {enabled:x.enabled};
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
          project_files:state.contexts.filter(c=>!belongs(c,m.id)),project_file_count:state.contexts.length-files.length,
          segments:[],cards,card_total:cards.length,questions:questions.filter(q=>q.meeting_id===m.id),
          transcribed_through:m.duration,transcription_pending:0,pending:0};
      }
      case 'set_topic':
        find(x.meeting_id).focus=x.discussion_id?{id:card.id,title:card.title}:null;
        return {};
      case 'chat_link':
      case 'chat_paste':{
        const m=find(x.meeting_id);
        if(x.project_id!==pid||x.meeting_id&&!m)throw Error('Wrong chat destination');
        const paste=x.op==='chat_paste',claude=x.url?.startsWith('https://claude.ai/');
        const id=(paste?'7':claude?'8':'9').repeat(32);
        let file=state.contexts.find(c=>c.id===id);
        if(!file){
          file={id,kind:'chat',title:paste?'Pasted text':claude?'Claude review':'Launch plan & risks',meetings:[],
                markdown:'ready',first_id:'ctx_'+id+'_1',created_at:now+10,detail:JSON.stringify({
                    format:paste?'text':claude?'claude-json':'json',messages:paste?0:4,
                    import_method:paste?'paste':'share_link'})};
          state.contexts.push(file);
        }
        if(m&&!belongs(file,m.id))file.meetings.push({id:m.id,title:m.title});
        return {id,title:file.title,messages:paste?0:4};
      }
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
              markdown:['ready','saved_text','failed'][i],first_id:'ctx_'+ids[i]+'_1',created_at:now+i,detail:JSON.stringify({passages:5})};
            state.contexts.push(file);
          }
          if(m&&!belongs(file,m.id))file.meetings.push({id:m.id,title:m.title});
          return {name:file.title,source_id:file.id};
        });
        return {added,selected:added.length,errors:[],archives:[]};
      }
      case 'source':{
        const [,id,no]=x.id.split('_'),ordinal=Number(no),source=state.contexts.find(c=>c.id===id);
        const current=Number(source.first_id.split('_')[2]),historical=ordinal<current;
        if(ordinal>current+1)throw Error('Past last passage');
        return {id:x.id,document:{...source,original:1,passages:2,historical:Number(historical),
          first_ordinal:historical?1:current,current_id:source.first_id},ordinal,source_title:source.title,
          role:'document',locator:'Balances · A1:B2',
          text:ordinal>=3?'Reprocessed text '+ordinal:'Calculated balance 12500'};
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
    if(x.op==='chat_link'&&x.url.includes('/c/')){
      queueMicrotask(()=>window.nativeReply(id,{ok:false,error:'This chat is private. Use Share in ChatGPT.'}));
      return;
    }
    if(x.op==='chat_link'&&window.delayChat){
      window.delayChat=false;
      window.nativeProgress(id,'Reading all conversation messages…');
      window.finishChat=()=>{
        const value=structuredClone(respond(x));
        sessionStorage.setItem('filesFixture',JSON.stringify(state));
        window.nativeProgress(id,'Saving 4 messages…');
        window.nativeReply(id,{ok:true,value});
      };
      return;
    }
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
    rows = feed.locator('.source-row[data-file][data-scope=meeting]')
    bolt = page.locator('#prompts')
    sheet = page.locator('#meeting-sheet')
    draft = page.locator('#question')
    topic = page.locator('#topic')
    details = page.locator('#context-details')
    web = sheet.locator('[data-web]')
    meeting = sheet.locator('[data-context=meeting]')
    project = sheet.locator('[data-context=project]')
    add_chat = feed.locator('[data-meeting-chat]')
    chat_url = sheet.locator('#meeting-chat-url')
    submit_chat = sheet.locator('#meeting-chat-form [type=submit]')
    chat_link = 'https://chatgpt.com/share/01234567-89ab-cdef-0123-456789abcdef'
    claude_link = chat_link.replace('chatgpt.com', 'claude.ai')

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

    # Project-only attachments appear once and stay outside the meeting group.
    details.locator('summary').first.click()
    choose([2])
    policy = details.locator('.source-row', has_text='Investment policy.docx')
    preview = page.locator('#source-dialog')
    expect(policy).to_contain_text('Conversion failed')
    policy.click()
    expect(preview).to_contain_text('saved text and citations')
    page.click('[data-kb=retry-markdown]')
    expect(preview).to_contain_text('Retry queued')
    expect(policy).to_contain_text('Preparing Markdown')
    assert requests('retry_markdown') == [{'op':'retry_markdown','source_id':'c'*32,'project_id':'1'*32}]
    page.evaluate('finishMigration(2)')
    page.evaluate('poll()')
    expect(policy).to_contain_text('Markdown ready')
    expect(preview).to_contain_text('Earlier citation')
    expect(preview).to_contain_text('Calculated balance')
    expect(preview.locator('[data-kb=md]')).to_have_text('Save current Markdown')
    close()
    page.click('[data-new-meeting]')
    page.fill('#meeting-title', 'Tape review')
    sync = page.locator('#listen-form').get_by_role('switch', name='Sync to Google Drive')
    expect(sync).to_be_checked()
    expected = {'op':'prepare_meeting', 'project_id':'1'*32, 'title':'Tape review'}
    if width == 320:
        sync.click()
        expected['drive_sync'] = False
    if width == 740:
        page.locator('#listen-form').get_by_role('switch',name='Assistant',exact=True).click()
        expected['assistant_enabled'] = False
    page.click('#prepare-meeting')
    expect(tab).to_have_attribute('aria-pressed', 'true')
    assert requests('prepare_meeting') == [expected]
    if width == 740:
        expect(bolt).to_have_count(0)
        page.click('#meeting-menu')
        control = sheet.get_by_role('switch',name='Assistant',exact=True)
        expect(control).to_have_attribute('aria-checked','false')
        control.click()
        close()
        expect(bolt).to_be_visible()
    expect(rows).to_have_count(0)
    choose([], mid)
    expect(rows).to_have_count(0)
    choose([1], mid)
    expect(rows).to_have_count(1)
    bolt.click()
    switches(True, True)
    edit(project, True, False, False)
    edit(meeting, False, False, False)
    close()
    expect(page.locator('#file-access')).to_contain_text('off')
    assert not requests('start')
    check('prepared-files')
    expect(rows.first).to_contain_text('Markdown from saved text')
    rows.first.click()
    expect(preview).to_contain_text('Markdown uses the saved text')
    expect(preview.locator('[data-kb=refresh]')).to_have_text('Reprocess with OCR')
    check('markdown-retry')
    page.click('[data-kb=retry-markdown]')
    expect(preview).to_contain_text('Retry queued')
    assert requests('retry_markdown')[-1]=={
        'op':'retry_markdown','project_id':'1'*32,'source_id':'b'*32,'meeting_id':mid}
    page.evaluate('poll()')
    expect(rows.first).to_contain_text('Preparing Markdown')
    page.evaluate('finishMigration(1)')
    page.evaluate('poll()')
    expect(rows.first).to_contain_text('Markdown ready')
    expect(preview).to_contain_text('Earlier citation')
    expect(preview).to_contain_text('Calculated balance')
    check('markdown-earlier')
    preview.get_by_role('button',name='Open current version').click()
    expect(preview).to_contain_text('Reprocessed text 3')
    expect(preview.locator('.kb-pager')).to_contain_text('1 / 2')
    expect(preview.get_by_role('button',name='Previous')).to_be_disabled()
    preview.get_by_role('button',name='Next').click()
    expect(preview).to_contain_text('Reprocessed text 4')
    expect(preview.locator('.kb-pager')).to_contain_text('2 / 2')
    expect(preview.get_by_role('button',name='Next')).to_be_disabled()
    preview.get_by_role('button',name='Previous').click()
    expect(preview).to_contain_text('Reprocessed text 3')
    close()
    expect(page.locator('#file-access')).to_contain_text('off')
    assert not requests('refresh_source') and not requests('export_knowledge')
    # The Files action is available before recording. Invalid private chat links
    # keep the field available, and attaching a chat doesn't re-enable context.
    expect(add_chat).to_contain_text('ChatGPT link')
    add_chat.click()
    private = chat_link.replace('/share/', '/c/')
    chat_url.fill(private)
    submit_chat.click()
    expect(sheet.locator('[role=alert]')).to_contain_text('Use Share in ChatGPT')
    expect(chat_url).to_have_value(private)
    expect(rows).to_have_count(1)
    chat_url.fill(chat_link)
    page.evaluate('poll()')
    expect(chat_url).to_have_value(chat_link)
    page.evaluate('window.delayChat=true')
    submit_chat.click()
    expect(sheet.locator('[role=status]')).to_contain_text('Reading all conversation messages')
    expect(submit_chat).to_be_disabled()
    page.evaluate('window.finishChat()')
    expect(sheet).to_be_hidden()
    expect(rows).to_have_count(2)
    expect(rows.filter(has_text="Launch plan")).to_contain_text('Launch plan & risks')
    expect(rows.filter(has_text="Launch plan")).to_contain_text('ChatGPT · 4 messages')
    expect(page.locator('#file-access')).to_contain_text('off')
    assert requests('chat_link') == [
        {'op':'chat_link','project_id':'1'*32,'meeting_id':mid,'url':url}
        for url in [private,chat_link]]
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
    expect(rows).to_have_count(2)
    expect(feed).to_contain_text('Review deck.pdf')
    choose([0, 1], mid)
    expect(tab).to_contain_text('4')
    expect(rows).to_have_count(3)
    expect(feed.locator('[data-scope=project]')).to_contain_text('Investment policy')
    expect(page.locator('[data-stop]')).to_be_visible()
    check('meeting-files')
    first = rows.filter(has_text='Exceptions & adjustments')
    first.click()
    expect(page.locator('#source-dialog')).to_contain_text('Calculated balance')
    assert requests('source')[-1]['id'] == 'ctx_' + 'a'*32 + '_1'
    expect(page.locator('[data-kb=original]')).to_be_visible()
    page.click('[data-kb=md]')
    expect(page.locator('.kb-source [role=status]')).to_have_text('Saved')
    assert requests('export_knowledge')[-1]['source_id']=='a'*32
    assert requests('export_knowledge')[-1]['original'] is False
    close()
    choose([0], mid)
    expect(rows).to_have_count(3)
    expect(page.locator('#notice')).to_contain_text('Already attached.')
    page.click('#clear-notice')
    add_chat.click()
    check('meeting-chat-link')
    chat_url.fill(chat_link)
    submit_chat.click()
    expect(sheet).to_be_hidden()
    expect(rows).to_have_count(3)
    expect(draft).to_have_value(question)
    expect(page.locator('#notice')).to_contain_text('Already attached.')
    expect(page.locator('#notice')).to_be_hidden(timeout=5000)

    bolt.click()
    switches(True, False)
    expect(meeting.locator('small')).to_contain_text('3')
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
    expect(topic).to_be_hidden()
    page.click('[data-layout=assistant]')
    expect(topic).to_contain_text('Who will check')
    expect(draft).to_have_value(question)
    assert not requests('ask') and not requests('confirm_web')
    page.locator('#ask-form [type=submit]').click()
    expect(feed).to_have_attribute('data-view', 'assistant')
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
    expect(rows).to_have_count(3)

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
    expect(project.locator('small')).to_contain_text('4')
    close()
    tab.click()
    expect(rows).to_have_count(0)
    choose([1], other)
    expect(rows).to_have_count(1)
    expect(feed).to_contain_text('Review deck.pdf')
    other_files=feed.locator('[data-scope=project]')
    expect(other_files).to_have_count(3)
    expect(other_files.filter(has_text='Launch plan')).to_contain_text('Project off')
    expect(feed.locator('.kb-group').nth(1)).to_contain_text('Off')
    # A project chat becomes a file for the second meeting only when attached.
    add_chat.click()
    chat_url.fill(chat_link)
    submit_chat.click()
    expect(rows).to_have_count(2)
    assert requests('chat_link')[-1]['meeting_id'] == other
    add_chat.click()
    chat_url.fill(chat_link)
    sheet.locator('[data-chat-mode]').click()
    sheet.locator('#meeting-chat-text').fill('Only this excerpt')
    submit_chat.click()
    expect(rows).to_have_count(3)
    expect(feed).to_contain_text('Pasted text')
    assert requests('chat_paste') == [{
        'op':'chat_paste','project_id':'1'*32,'meeting_id':other,'text':'Only this excerpt'}]
    assert len(requests('chat_link')) == 1

    # The project lists each source once, with all the meeting origins it links to.
    page.click('#back')
    details.locator('summary').first.click()
    files = details.locator('.source-row[data-file]')
    expect(files).to_have_count(5)
    chat = files.filter(has_text='Launch plan & risks')
    expect(chat).to_have_count(1)
    expect(chat).to_contain_text('Tape review')
    expect(chat).to_contain_text('Investor call')
    expect(files.filter(has_text='Pasted text')).not_to_contain_text('Tape review')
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
    # A completed import must stay bound to its original meeting if the user
    # continues working elsewhere while the share is being downloaded.
    meetings.nth(1).click()
    tab.click()
    add_chat.click()
    chat_url.fill(claude_link)
    page.evaluate('window.delayChat=true')
    submit_chat.click()
    close()
    page.click('#back')
    meetings.first.click()
    tab.click()
    add_chat.click()
    chat_url.fill(chat_link)
    page.evaluate('window.finishChat()')
    page.evaluate('poll()')
    expect(chat_url).to_have_value(chat_link)
    expect(rows.filter(has_text='Claude review')).to_have_count(0)
    expect(feed.locator('[data-scope=project]').filter(has_text='Claude review')).to_have_count(1)
    expect(page.locator('#notice')).not_to_contain_text('Saving 4 messages')
    close()
    page.click('#back')
    meetings.nth(1).click()
    tab.click()
    expect(feed).to_contain_text('Claude review')
    expect(feed).to_contain_text('Claude · 4 messages')
    page.click('#meeting-menu')
    page.click('[data-kb=notes]')
    expect(sheet).to_contain_text('Target is Friday')
    sheet.locator('[data-file]').click()
    expect(preview).to_contain_text('Calculated balance')
    expect(preview).to_contain_text('Earlier citation')
    preview.get_by_role('button',name='Next').click()
    expect(preview.get_by_role('button',name='Next')).to_be_disabled()
    expect(preview).to_contain_text('Earlier citation')
    page.click('#close-source')
    sheet.locator('[data-correct]').click()
    page.fill('#note-text','Awaiting sign-off on date')
    page.select_option('#note-state','open')
    page.click('[data-save-note]')
    expect(sheet).to_contain_text('Awaiting sign-off on date')
    expect(sheet).to_contain_text('Reviewed')
    close()
    page.click('#back')
    details.locator('summary').first.click()
    details.locator('[data-kb=review]').click()
    expect(sheet.locator('input')).to_have_count(1)
    expect(sheet.locator('[data-enable]')).to_be_disabled()
    sheet.locator('input').check()
    sheet.locator('[data-enable]').click()
    expect(sheet).to_be_hidden()
    assert requests('context_enable')[-1]['meetings']==[{'id':other,'meeting_context':1,'project_context':0}]
    assert not requests('ask') and not requests('confirm_web')
    # A recording shared into the app must keep a pre-import opt-out on retry.
    page.evaluate("location.hash='#share/'+'d'.repeat(32)")
    shared_assistant = page.locator('#shared-assistant')
    expect(shared_assistant).to_be_checked()
    shared_assistant.click()
    sync = page.locator('#shared-drive')
    expect(sync).to_be_checked()
    sync.click()
    page.locator('[data-share-project]').click()
    expect(page.get_by_role('button', name='Retry import')).to_be_visible()
    expect(sync).not_to_be_checked()
    expect(shared_assistant).not_to_be_checked()
    assert requests('shared_import') == [{'op':'shared_import','id':'d'*32,
        'project_id':'1'*32,'choices':{},'drive_sync':False,'assistant_enabled':False}]
    assert not errors, errors


if __name__ == '__main__':
    run_ui(exercise, __doc__)
