"""Exercise recovery navigation, naming and cost reports in the APK, offline."""
from playwright.sync_api import expect

from android_meeting_ui import BASE, run_ui

BRIDGE = r"""
(() => {
 const id=n=>n.toString(16).padStart(32,'0');
 const start=new Date(2026,11,21,16,21).getTime();
 const projects=['Product design','Client onboarding'].map((title,i)=>({
   title,id:id(i+1),meetings:i?2:3,last_call:start,brief:'',web_mode:'ask'
 }));
 const calls=['Launch readiness','Meeting · 2026-12-21 15:21','Pricing review',
    'Meeting · 2026-12-21 13:21','Support handoff'].map((title,i)=>({
    id:id(i+3),title,project_id:projects[i%2].id,project_title:projects[i%2].title,
    timed_title:i%2===1,transcript_revision:1,primary:'original',mode:'microphone',created_at:start-i*3600000,
    status:i===0?'listening':i===4?'interrupted':'done',capture_active:i===0?1:0,
    duration:[4066,1684,1182,758,345][i],meeting_context:1,project_context:0,web_mode:'ask'
 }));
 const find=id=>calls.find(m=>m.id===id);
 const history=x=>{
  const list=calls.filter(m=>!x.project_id||m.project_id===x.project_id);
  const i=x.before_id?list.indexOf(find(x.before_id))+1:0;
  if(i&&list[i-1].created_at!==x.before_start)throw Error('Incorrect pagination cursor');
  return {sessions:list.slice(i,i+3),has_more:i+3<list.length,session_count:list.length};
 };
 const category=(kind,requests,estimated_usd,counts={})=>({
   kind,requests,estimated_usd,priced_requests:requests,unreported:0,unpriced:0,pending:0,...counts
 });
 const rows=[category('transcription',79,.0887,{audio_seconds:1182}),
   category('suggestions',28,.0762,{input_tokens:31400,output_tokens:1340}),
   category('discussion',6,.0421,{input_tokens:14400,output_tokens:1330}),
   category('web_search',1,.013,{input_tokens:730,output_tokens:154})];
 const meta={tracking_since:start-86400000,older:false};
 window.finish=()=>{calls[0].status='done'};
 window.requests=[];
 function respond(x){
  switch(x.op){
   case 'home':return {active:calls.filter(m=>m.capture_active||m.status==='processing'),projects,shared:[]};
   case 'project':return {project:projects.find(p=>p.id===x.id),...history({project_id:x.id}),contexts:[]};
   case 'meeting_history':return history(x);
   case 'meeting':return {meeting:find(x.id),cards:[],card_total:0,questions:[],files:[],
       project_file_count:0,segments:[],pending:0,transcription_pending:0};
   case 'stop':
    if(x.id!==calls[0].id||x.capture!==true)throw Error('Stop must target the recording');
    Object.assign(calls[0],{status:'processing',capture_active:0});
    return {};
   case 'meeting_rename':
    Object.assign(find(x.meeting_id),{title:x.title,timed_title:false});
    return find(x.meeting_id);
   case 'meeting_usage': {
    const meeting_id=x.meeting_id;
    if(meeting_id===calls[1].id)return {...meta,meeting_id,older:true,total:category('',0,null),by_kind:[]};
    if(window.partial)return {...meta,meeting_id,older:true,
     total:category('',4,.109,{priced_requests:1,unreported:2,pending:1}),
     by_kind:[category('scribe',1,.109,{audio_seconds:1962}),
       category('retranscription',3,null,{unreported:2,pending:1,priced_requests:0})]};
    return {...meta,meeting_id,total:category('',114,.22),by_kind:rows};
   }
   default:throw Error('Unexpected command '+x.op);
  }
 }
 window.NativeHost={route(){},request(id,text){
  const x=JSON.parse(text);requests.push(x);
  const value=structuredClone(respond(x));
  if(x.op==='stop'){window.releaseStop=()=>nativeReply(id,{ok:true,value});return;}
  queueMicrotask(()=>nativeReply(id,{ok:true,value}));
 }};
})();
"""


def exercise(page, screens, width):
    errors = []
    page.on('pageerror', lambda error: errors.append(str(error)))
    page.add_init_script(BRIDGE)
    page.goto(BASE + 'index.html')
    rows = page.locator('.history-row')

    def shot(name):
        assert page.evaluate("""[...document.querySelectorAll(
          'html,header,main,dialog[open],.history-row,.usage-breakdown')].every(
          el=>el.scrollWidth<=el.clientWidth+1)""")
        if screens:
            page.screenshot(path=screens / f'{width}-{name}.png')

    expect(page.locator('.active-call')).to_be_visible()
    shot('project-index')
    page.click('.active-call')
    page.click('[data-stop]')
    page.click('#back')
    expect(rows.first).to_contain_text('Processing')
    page.evaluate('releaseStop()')
    expect(page.locator('#notice')).to_be_hidden()
    page.evaluate('finish();poll()')
    expect(rows.first).not_to_contain_text('Processing')
    expect(rows.first).to_contain_text('1h 7m 46s')
    expect(rows.last).to_contain_text('Interrupted')
    page.click('#back')
    page.click('a[href="#meetings"]')
    expect(rows).to_have_count(3)
    page.click('[data-more-meetings]')
    expect(rows).to_have_count(5)
    expect(rows.nth(1)).to_contain_text('Client onboarding')
    assert rows.nth(1).locator('strong').inner_text() != rows.nth(3).locator('strong').inner_text()
    shot('all-meetings')
    rows.nth(2).click()
    page.click('#meeting-menu')
    expect(page.locator('[data-tx=enhance]')).to_be_visible()
    shot('meeting-actions')
    page.click('[data-meeting-costs]')
    costs = page.locator('#cost-panel')
    expect(costs).to_contain_text('$0.22')
    expect(costs).to_contain_text('19.7 min')
    expect(costs).to_contain_text('Live suggestions')
    expect(costs).to_contain_text('Web research')
    shot('meeting-costs')
    page.evaluate('window.partial=true')
    page.click('[data-refresh-costs]')
    expect(costs).to_contain_text('Partial estimate')
    expect(costs).to_contain_text('Scribe')
    expect(costs).to_contain_text('OpenAI retranscription')
    expect(costs).to_contain_text('2 requests have no price')
    expect(costs).to_contain_text('1 request pending')
    page.click('[data-menu-back]')
    page.click('[data-rename-meeting]')
    page.fill('#new-title','   ')
    page.click('#rename-form [type=submit]')
    expect(page.locator('#rename-form [role=alert]')).to_be_visible()
    page.fill('#new-title','Revised pricing & scope')
    page.click('#rename-form [type=submit]')
    expect(page.locator('h1')).to_have_text('Revised pricing & scope')
    page.click('#back')
    expect(rows.nth(2)).to_contain_text('Revised pricing & scope')
    page.fill('#history-filter','Support')
    expect(rows).to_have_count(1)
    expect(rows.first).to_contain_text('Support handoff')
    page.fill('#history-filter','2026-12-21')
    expect(rows).to_have_count(5)
    page.fill('#history-filter','onboarding')
    expect(rows).to_have_count(2)
    rows.first.click()
    page.click('#meeting-menu')
    page.click('[data-meeting-costs]')
    expect(costs).to_contain_text('No earlier cost records')
    expect(costs).not_to_contain_text('$0.00')
    assert not errors, errors


if __name__ == '__main__':
    run_ui(exercise, __doc__)
