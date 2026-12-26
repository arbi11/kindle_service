'use strict';
const $=s=>document.querySelector(s),esc=v=>String(v??'').replace(/[&<>"']/g,c=>({'&':'&amp;','<':'&lt;','>':'&gt;','"':'&quot;',"'":'&#39;'}[c]));
const marks={
 cloud:'<path d="M6.5 19a5 5 0 0 1-.6-10 6.5 6.5 0 0 1 12.6 1.7A4.2 4.2 0 0 1 18 19Z"/>',
 cost:'<circle cx="12" cy="12" r="9.5"/><path d="M15 8.5c-1.6-1.2-6-1.4-6 1.2 0 3 6 1.6 6 4.6 0 2.5-4.4 2.5-6 1.2M12 6v1.6m0 8.8V18"/>',
 download:'<path d="M4 15v4c0 1 .8 2 2 2h12c1 0 2-1 2-2v-4M12 3v12m-5-5 5 5 5-5"/>',
 folder:'<path d="M2.5 6V5a2 2 0 0 1 2-2H10l2 3h7.5a2 2 0 0 1 2 2v10a2 2 0 0 1-2 2h-15a2 2 0 0 1-2-2ZM3 10h18"/>',
 external:'<path d="M6 18 18 6M7 6h11v11" stroke-width="2.25"/>',
 globe:'<circle cx="12" cy="12" r="9.5"/><ellipse cx="12" cy="12" rx="4" ry="9.5"/><path d="M3 12h18"/>',
  done:'<circle cx="12" cy="12" r="9"/><path d="m8 12 2.5 2.5L16 9"/>',
  menu:'<g fill="currentColor" stroke="none"><circle cx="5" cy="12" r="1.7"/><circle cx="12" cy="12" r="1.7"/><circle cx="19" cy="12" r="1.7"/></g>',
  history:'<path d="M3.5 5.5v5h5M3.5 10.5a8.6 8.6 0 1 1 1.9 7.1M12 7v5l3 2"/>',
  talk:'<path d="M5 18a8 8 0 0 1-2-5.5V11C3 6.5 6.6 3 11 3h2c4.4 0 8 3.5 8 8v.5a8.5 8.5 0 0 1-8.5 8.5H11a8 8 0 0 1-3.1-.6L3 21Z"/>',
  bolt:'<path d="M14 2 4 14h7l-1 8 10-12h-7Z" stroke-width="2"/>',
 back:'<path d="m15.5 5-7 7 7 7" stroke-width="2.35"/>',
 next:'<path d="m9 5 7 7-7 7"/>',up:'<path d="m5 14 7-7 7 7"/>',down:'<path d="m5 9 7 7 7-7"/>',

 wave:'<path d="M2 10v4m4-8v12m4-15v18m4-13v8m4-10v12m4-8v4" stroke-width="2"/>',
 prompt:'<path d="M13 3a9 9 0 0 0-9 9c0 1.6.4 3 1.1 4.3L3 21l5.1-1.8a9 9 0 1 0 4.9-16.2"/><path d="M10 9a2.3 2.3 0 1 1 3 2.2c-.8.4-1 .8-1 1.4m0 2.7h.02"/>',
 book:'<path d="M12 6c-3-2-6-2-10-1v14c4-1 7-1 10 1 3-2 6-2 10-1V5c-4-1-7-1-10 1Zm0 0v14"/>',
 impact:'<path d="m3 17 7-7 4 4 7-8m-6 0h6v6"/>',
 challenge:'<path d="M12 4 2 21h20ZM12 10v4m0 3h.01"/>',
 angle:'<path d="M5 20v-7a7 7 0 0 1 7-7h8m-4-4 4 4-4 4M5 13a7 7 0 0 0 7 7h8m-4-4 4 4-4 4" transform="translate(0 -1)"/>',
 person:'<circle cx="12" cy="7" r="4"/><path d="M4 21v-2a6 6 0 0 1 6-6h4a6 6 0 0 1 6 6v2"/>',
 send:'<path d="M12 20V4m-7 7 7-7 7 7" stroke-width="2.3"/>',
 close:'<path d="M6 6l12 12M6 18 18 6"/>',plus:'<path d="M4 12h16M12 4v16" stroke-width="2.1"/>',
 mic:'<rect x="8.5" y="2.5" width="7" height="12.5" rx="3.5"/><path d="M5 11.5a7 7 0 0 0 14 0m-7 7V22"/>',
 upload:'<path d="M4 15v4c0 1 .8 2 2 2h12c1 0 2-1 2-2v-4M12 15V3m-5 5 5-5 5 5"/>',
 edit:'<path d="m5 15 12-12a2.1 2.1 0 0 1 3 3L8 18l-5 2 2-5Zm10-10 3 3"/>',
 clip:'<path d="m20.6 11.2-8.7 8.6a5.8 5.8 0 0 1-8.2-8.2L13 2.8a3.9 3.9 0 0 1 5.6 5.5l-9.1 9a2 2 0 0 1-2.8-2.8L15 6.3"/>',
 link:'<path d="M10 13a5 5 0 0 0 7.5.5l3-3a5 5 0 0 0-7-7l-1.8 1.8M14 11a5 5 0 0 0-7.5-.5l-3 3a5 5 0 0 0 7 7l1.8-1.8"/>',
 file:'<path d="M6 2h8l5 5v13a2 2 0 0 1-2 2H6a2 2 0 0 1-2-2V4a2 2 0 0 1 2-2ZM14 2v6h5M8 12h7m-7 4h5"/>',
 settings:'<circle cx="12" cy="12" r="3"/><path d="m9.6 3 .6-1h3.6l.7 2.1 2 .9 2.2-.9 2.2 2.5-.9 2 .9 2 2 .7v2.4l-2 .7-.9 2 .9 2-2.2 2.3-2.2-.9-2 .8-.7 1.7h-3.6l-.7-1.8-2-.8-2 .9L3 18.3l.9-2-1-2-1.8-.7v-3l2-.7.8-2-.9-2L5.4 4l2 .8 1.8-.7Z" transform="translate(1.2 1.1) scale(.9)"/>',
 play:'<path d="m8 5 11 7-11 7Z" fill="currentColor" stroke-width="1.2"/>',
 spark:'<path d="M10 3c.8 6 2.5 8 8 9-5.5 1-7.2 3-8 9-1-6-2.9-8-8-9 5.1-1 7-3 8-9Z" fill="currentColor" stroke-width="1.2"/><path d="M19 2v6m-3-3h6" stroke-width="2"/>',
}
const icon=(name,size=18)=>'<svg aria-hidden="true" width="'+size+'" height="'+size+'" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.75" stroke-linecap="round" stroke-linejoin="round">'+marks[name]+'</svg>'

const pending=new Map(),drafts=new Map(),finishedShares=new Set();let seq=0,home=null,usage=null,project=null,session=null,incoming=null,openSharedProject='',route='',loading=false,polling=false,feedSignature='',controlsSignature='',olderCards=[],olderSegments=[];let noticeTimer;
const clock=v=>`${Math.floor(Math.max(0,v||0)/60)}:${String(Math.floor(Math.max(0,v||0)%60)).padStart(2,'0')}`;
const labels={ask:'Ask this',say:'Say this',observe:'Observe',challenge:'Challenge',clarify:'Clarify',
 understand:'Explain',relate:'Connect',commitment:'Remember',check:'Check'};
function notice(message,error=false){clearTimeout(noticeTimer);$('#notice').hidden=!message;$('#notice span').textContent=message;$('#notice').classList.toggle('error',error);}
function toast(message){notice(message);noticeTimer=setTimeout(()=>{if($('#notice span').textContent===message&&!$('#notice').classList.contains('error'))notice('');},3000);}
window.nativeReply=(id,packet)=>{
 const p=pending.get(id);
 if(!p){
  // Android may recreate the WebView while the picker or permission prompt is open.
  if(id.startsWith('restored-transfer-')){
   ready.then(async()=>{
    if(!packet.ok)return notice(packet.error,true);
    if(packet.value.cancelled)return;
    if(id==='restored-transfer-restore_library')await load();
    toast(packet.value.message);
   });return;
  }
  const restored=/^restored-(picker|start)-(#(?:project|meeting)\/[0-9a-f]{32})$/.exec(id);
  if(restored)ready.then(()=>restoreResult(restored[1],restored[2],packet)).catch(e=>notice(e.message,true));
  return;
 }
 pending.delete(id);packet.ok?p.resolve(packet.value):p.reject(new Error(packet.error));
};
window.nativeProgress=(id,message)=>{
 const report=pending.get(id)?.progress;
 if(report)return report(message);
 if(!message.startsWith('Transcribing clip '))return notice(message);
 const feedback=$('#meeting-sheet[open][data-page=tx-confirm] #tx-status');
 if(feedback&&recovery.writing())feedback.textContent=message;
};
function api(op,values={},progress){return new Promise((resolve,reject)=>{const id=String(++seq);pending.set(id,{resolve,reject,progress});try{NativeHost.request(id,JSON.stringify({op,...values}));}catch(e){pending.delete(id);reject(e);}});}
function stateText(m){if(m.status==='starting')return 'Starting microphone';if(m.capture_active)return 'Listening';return ({draft:'Draft',ready:'Ready to analyse',processing:'Processing',importing:'Preparing audio',starting:'Starting microphone',paused:'Processing paused',done:'Meeting saved',error:'Needs attention',interrupted:'Interrupted'})[m.status]||m.status;}
const date=v=>new Date(v).toLocaleDateString(undefined,{month:'short',day:'numeric'});
// Drafts and follow-up targets belong to one meeting, independently of its view.
const topics=new Map();
// A discussion belongs to Assistant. The other tabs always start an
// independent question, even if a thread is still open in Assistant.
const assistantEnabled=(m=session?.meeting)=>Boolean(m?.assistant_enabled??1);
const currentTopic=()=>view==='assistant'?topics.get(route):null;
const expandedReplies=new Set();
let olderQuestions=[],threadPage=null,changes=[];
const changedReplies=new Set();
function uniqueRows(rows){
 return [...new Map(rows.map(row=>[row.id,row])).values()];
}
function allQuestions(){
 return uniqueRows([...olderQuestions,...session.questions]);
}
function shownQuestions(){
 const topic=currentTopic();
 if(!topic)return allQuestions();
 const older=threadPage?.id===topic.id?threadPage.rows:[];
 const matches=allQuestions().filter(q=>q.discussion_id?q.discussion_id===topic.id:q.discussion_title===topic.title);
 return uniqueRows([...older,...matches]).sort((a,b)=>a.created_at-b.created_at);
}
function loadedQuestions(){
 return uniqueRows([...(threadPage?.rows||[]),...allQuestions()]);
}
function scrollKey(){return currentTopic()?.id||view;}
const shortcuts=[
 ['prompt','Ask next','Suggest a follow-up','What should I ask next?','What should I ask next about this topic?'],
 ['talk','What to say','A line I can use','What can I say here?','What can I say about this topic?'],
 ['book','Explain','In plain language','Explain the last point in plain language.','Explain this suggestion in plain language.'],
 ['challenge','Challenge','Test a premise','Which assumption should I challenge?','Which assumption should I challenge about this topic?'],
 ['spark','Clarify','Spot ambiguity','What should I clarify?','What should I clarify about this topic?'],
 ['impact','Impact','Effect on our project','How does the last point affect our project?','How does this suggestion affect our project?']
];
function setComposer(){
 const composer=$('#composer');if(!composer)return;
 composer.hidden=!assistantEnabled();
 if(composer.hidden){composer.replaceChildren();return;}
 if(!home?.key_present){composer.innerHTML='<p class="meta">Add your OpenAI API key in <a href="#settings">Settings</a> to ask questions.</p>';return;}
 composer.innerHTML=`<div id="topic" hidden></div>
  <form id="ask-form">
   <button type="button" class="tool" id="prompts" aria-label="Quick prompts" aria-haspopup="dialog">${icon('bolt',19)}</button>
   <label class="sr" for="question">Ask about this meeting</label>
   <textarea id="question" name="question" rows="1" maxlength="2000">${esc(drafts.get(route)||'')}</textarea>
   <button type="submit" aria-label="Send question">${icon('send',20)}</button>
  </form>`;
 renderTopic();resizeDraft();
}
function resizeDraft(){
 const input=$('#question');if(!input)return;
 input.style.height='40px';
 input.style.height=Math.min(100,input.scrollHeight)+'px';
}
function renderTopic(){
 const el=$('#topic');if(!el)return;
 const topic=currentTopic();
 el.hidden=!topic;
 el.innerHTML=topic?`${icon('talk',16)}<span>${esc(topic.title)}</span>
  <button class="plain" type="button" data-clear-topic>${icon('plus',14)}New question</button>`:'';
 $('#question').placeholder=topic?'Ask a follow-up…':'Ask about this meeting…';
 document.querySelectorAll('[data-discuss]').forEach(b=>b.setAttribute('aria-pressed',b.dataset.discuss===topic?.id));
 syncFollowUp();
}
let savingTopic=false;
async function chooseTopic(card,focus=true){
 if(savingTopic||card?.prior_transcript)return;
 const key=route,revision=session.meeting.transcript_revision;
 savingTopic=true;
 try{
  await api('set_topic',{meeting_id:session.meeting.id,discussion_id:card?.id||''});
  if(key!==route||revision!==session.meeting.transcript_revision)return;
  $('#meeting-sheet').close();
  positions.set(scrollKey(),position($('#assistant-feed')));
  if(card)topics.set(key,{id:card.id,title:card.title});else topics.delete(key);
  session.meeting.focus=topics.get(key)||null;contextRevision++;
  threadPage=null;
  if(view!=='assistant')setLayout('assistant');
  else{renderTopic();renderFeed(positions.get(scrollKey())||{follow:true});}
  if(focus)$('#question')?.focus();
  if(card)await ensureThread();
 }finally{savingTopic=false;}
}
function insertPrompt(prompt){
 $('#meeting-sheet').close();
 const input=$('#question');
 const next=input.value.trim()?input.value.trimEnd()+' '+prompt:prompt;
 if(next.length>input.maxLength){notice('Your draft is too long to add that prompt.',true);return;}
 input.value=next;drafts.set(route,next);resizeDraft();input.focus();
 input.setSelectionRange(next.length,next.length);
}
// Permission lives only on this composer. The saved focus is independent of it.
function allowWeb(on){
 const bolt=$('#prompts');
 if(!bolt)return;
 const allowed=on&&session.meeting.web_mode==='ask';
 bolt.toggleAttribute('data-web-on',allowed);
 bolt.setAttribute('aria-label',allowed?'Quick prompts, web search allowed for this question':'Quick prompts');
 const control=$('#meeting-sheet [data-web]');
 if(control)control.setAttribute('aria-checked',String(allowed));
}
function reviewWeb(id){
 const pending=loadedQuestions().find(q=>q.id===id&&q.status==='awaiting_web');
 if(!pending||session.meeting.web_mode!=='ask')return;
 sheet('web','Review search',`<form id="web-form">
  <input type="hidden" name="id" value="${esc(id)}">
  <label for="web-query">Public search query</label>
  <textarea rows="3" id="web-query" name="query" required maxlength="300"></textarea>
  <p class="meta">Only this query goes to web search. Remove any private details before sending.</p>
  <div class="actions"><button type="button" class="secondary" data-cancel-web>Cancel</button>
   <button type="submit">${icon('globe',16)}Search</button></div>
 </form>`);
 $('#web-query').value=pending.web_query;
}
function webSources(q){
 const seen=new Set(),links=[];
 for(const [index,source] of q.web_links.entries()){
  if(seen.has(source.url))continue;
  let host;
  try{const u=new URL(source.url);if(u.protocol!=='https:')continue;host=u.hostname.replace(/^www\./,'');}catch{continue;}
  seen.add(source.url);
  links.push(`<button type="button" class="web-source" data-web-source="${index}" data-question-id="${esc(q.id)}"
    aria-label="Open ${esc(source.title||host)} on ${esc(host)}">${esc(host)} ${icon('external',13)}</button>`);
 }
 return `<div class="web-links">${links.join('')}</div>`;
}
function webAnswer(q,follow){
 // The server attaches source ranges. Never turn a URL in generated prose
 // into an active link or pass an arbitrary URL to the Android bridge.
 const text=String(q.answer||'');
 const links=(q.citations||[]).map((c,index)=>({...c,index})).sort((a,b)=>a.end_index-b.end_index);
 let at=0,result='';
 for(const c of links){
  let host;
  try{const u=new URL(c.url);if(u.protocol!=='https:')continue;host=u.hostname.replace(/^www\./,'');}catch{continue;}
  let end=c.end_index,start=c.start_index;
  if(!Number.isInteger(start)||!Number.isInteger(end)||start<0||end<start||end>text.length)end=start=text.length;
  const range=text.slice(start,end);
  // Replace standalone citation markers and Markdown links, preserving any cited prose.
  if(start>=at&&/^(?:\[\d{1,3}\]|\[[^\]\n]*\]\(https:\/\/[^\n]+\))$/.test(range)){
   result+=esc(text.slice(at,start));
  }else if(end>at)result+=esc(text.slice(at,end));
  at=Math.max(at,end);
  result+=` <button type="button" class="web-source" data-web-source="${c.index}" data-question-id="${esc(q.id)}"
    aria-label="Open ${esc(c.title||host)} on ${esc(host)}">${esc(host)} ${icon('external',13)}</button>`;
 }
 return '<p>'+result+esc(text.slice(at))+follow+'</p>';
}
async function askQuestion(text){
 if(!text.trim()||savingTopic||!assistantEnabled()||assistantWrites.has(route))return;
 const key=route,input=$('#question');
 const original=input.value;
 // Closing the sheet can race the native write. Never ask with stale permissions.
 if(contextWrite){
  await contextWrite;
  if(key!==route||!input.isConnected||input.value!==original)return;
 }
 const topic=currentTopic(),data={meeting_id:session.meeting.id,question:text};
 if(!topic&&topics.has(key)){
  await api('set_topic',{meeting_id:session.meeting.id,discussion_id:''});
  if(route!==key||!input.isConnected||input.value!==original)return;
  topics.delete(key);session.meeting.focus=null;threadPage=null;contextRevision++;
 }
 if(!assistantEnabled()||assistantWrites.has(key))return;
 if(topic)data.discussion_id=topic.id;
 if($('#prompts').hasAttribute('data-web-on')&&session.meeting.web_mode==='ask')data.web_allowed=true;
 await api('ask',data);
 // Don't erase a new draft if the native reply arrives after another edit.
 if(drafts.get(key)===original)drafts.delete(key);

 if(route!==key||!input.isConnected)return;
 allowWeb(false);
 if(input.value===original)input.value='';
 renderTopic();resizeDraft();
 if(view!=='assistant')setLayout('assistant');
 await poll();
 const feed=$('#assistant-feed');
 if(route===key&&feed)feed.scrollTop=feed.scrollHeight;
}

function sharedInbox(){return home.shared?.length?`<section class="panel panel-context"><h2>Shared imports</h2>${home.shared.map(s=>`<a class="meeting-row" href="#share/${s.id}"><strong>${esc(s.title)}</strong><span class="meta">${esc(s.status==='error'?'Needs attention':s.status==='ready'?'Choose a project':s.progress||'Importing…')}</span></a>`).join('')}</section>`:'';}
function renderBar(){
 const projectOpen=route.startsWith('#project/'),meetingOpen=route.startsWith('#meeting/');
 const title=!route?'Projects':projectOpen?project.project.title:meetingOpen?meetingLabel(session.meeting):route==='#meetings'?'All meetings':route==='#settings'?'Settings':route==='#new'?'New project':route.startsWith('#edit/')?'Project settings':'Shared imports';
 $('#back').innerHTML=icon('back',25);
 $('#bar-content').innerHTML=`${!route?`<img class="q-mark" src="icon.svg" alt="The Quib">`:''}<h1>${esc(title)}</h1>`+
 (!route?`<a class="plain" href="#new" aria-label="New project">${icon('plus')}New</a><a class="tool all-calls" href="#meetings" aria-label="All meetings" title="All meetings">${icon('history',20)}<span>Meetings</span></a><a class="tool" href="#settings" aria-label="Settings">${icon('settings',22)}</a>`:
 projectOpen?`<a class="plain" href="#edit/${project.project.id}" aria-label="Project settings and brief">${icon('edit',16)}Edit</a><button class="tool" id="project-menu" aria-label="Project menu" aria-haspopup="dialog">${icon('menu',20)}</button>`:
 meetingOpen?`<div id="live-meta"></div><div id="meeting-controls"></div><button class="tool" id="meeting-menu" aria-label="Meeting menu" aria-haspopup="dialog">${icon('menu',20)}</button>`:'');
}
function homePage(){
 return `<div id="shared-inbox">${sharedInbox()}</div>
 <div id="active-meetings">${activeMeetings()}</div>
 ${home.projects.length?`<div class="directory">
  <div class="columns"><span>Name</span><span>Calls</span><span>Last call</span></div>
  ${home.projects.map(p=>`<a class="project" href="#project/${p.id}"><strong>${esc(p.title)}</strong><span>${p.meetings||0}</span><span>${p.last_call?date(p.last_call):'—'}</span></a>`).join('')}
 </div>`:'<div class="empty"><p>What are you working on?</p><a href="#new" class="button">Create a project</a></div>'}`;
}
const meetingTime=v=>new Date(v).toLocaleTimeString(undefined,{hour:'numeric',minute:'2-digit'});
function calendarDate(v){
 const d=new Date(v);
 return [d.getFullYear(),String(d.getMonth()+1).padStart(2,'0'),String(d.getDate()).padStart(2,'0')].join('-');
}
const meetingDate=v=>new Date(v).toLocaleDateString(undefined,{month:'short',day:'numeric',year:'numeric'});
function meetingDuration(v){
 const t=Math.max(0,Math.floor(v)),h=Math.floor(t/3600),m=Math.floor(t/60)%60,s=t%60;
 return [h?h+'h':'',m||h?m+'m':'',s||!t?s+'s':''].filter(Boolean).join(' ');
}
function meetingLabel(m){
 return m.timed_title?(m.timed_label||'Meeting · '+meetingTime(m.created_at)):m.title;
}
function meetingDetails(m,showProject=true,showTime=true){
 const status=m.capture_issue?'Check audio':m.status!=='done'?stateText(m):'';
 const time=showTime?((m.mode==='import'?'Imported ':'')+meetingTime(m.created_at)):'';
 return [showProject?m.project_title:'',meetingDate(m.created_at),time,status].filter(Boolean).join(' · ');
}
function activeMeetings(){
 return home.active.map(m=>`<a class="callout active-call" href="#meeting/${m.id}">${icon('wave')}
  <strong>${esc(home.projects.find(p=>p.id===m.project_id)?.title||m.title)}</strong>
  <span>${esc(stateText(m))} · ${clock(m.duration)}</span>${icon('next',15)}</a>`).join('');
}
function meetingRow(m,all){
 return `<a href="#meeting/${m.id}" class="history-row meeting-row">
   <span><strong>${esc(meetingLabel(m))}</strong>
    <span class="meta">${esc(meetingDetails(m,all,!m.timed_title))}</span></span>
   ${m.duration?`<time class="duration" aria-label="Duration ${meetingDuration(m.duration)}">${meetingDuration(m.duration)}</time>`:''}
   ${icon('next',15)}</a>`;
}
let allMeetings,backToAll=false,historyFilter='';
function meetingHistory(){
 const all=route==='#meetings',page=all?allMeetings:project;
 const query=all?historyFilter.trim().toLocaleLowerCase():'';
 const rows=query?page.sessions.filter(m=>[m.title,meetingLabel(m),meetingDetails(m),calendarDate(m.created_at),meetingDuration(m.duration),clock(m.duration)]
   .join(' ').toLocaleLowerCase().includes(query)):page.sessions;
 return `<h2 class="section-line">${query?'Matches':all?'All projects':'Meetings'}<span>${query?rows.length:page.session_count??rows.length}</span></h2>
 ${rows.length?rows.map(m=>meetingRow(m,all)).join(''):`<p class="empty-history">${query?(page.has_more?'Searching older meetings…':'No matching meetings.'):'No meetings yet.'}</p>`}
 ${page.has_more?`<button type="button" class="plain wide" data-more-meetings>${page.requesting?'Loading…':'Show older meetings'}</button>`:''}`;
}
function allMeetingsPage(){
 return `<input type="search" id="history-filter" aria-label="Search all meetings" placeholder="Search by meeting, project or date" value="${esc(historyFilter)}">
   <section id="meeting-history" aria-label="All meetings">${meetingHistory()}</section>`;
}
function updateHistory(){
 const target=$('#meeting-history');
 if(target)target.innerHTML=meetingHistory();
}
function processingMeeting(m){return m.capture_active||['processing','starting','importing','listening'].includes(m.status);}
async function historyPage(older){
 const key=route,all=key==='#meetings',page=all?allMeetings:project;
 if(!page||page.requesting||loading||!$('#meeting-history'))return;
 page.requesting=true;
 const current=()=>key===route&&!loading&&page===(all?allMeetings:project);
 try{
  do{
   const cursor=older?page.sessions.at(-1):null;
   const data=await api('meeting_history',{project_id:all?'':page.project.id,
     before_id:cursor?.id||'',before_start:cursor?.created_at||0});
   if(!current())return;
   // Preserve loaded pages while the head changes (including a started draft).
   const known=new Map((older?page.sessions:data.sessions).map(m=>[m.id,m]));
   for(const m of (older?data.sessions:page.sessions))if(!known.has(m.id))known.set(m.id,m);
   const rows=[...known.values()];
   const changed=JSON.stringify(page.sessions)!==JSON.stringify(rows)||page.session_count!==data.session_count;
   page.sessions=rows;page.session_count=data.session_count;
   page.has_more=older?data.has_more:rows.length<data.session_count;
   if(changed)updateHistory();
   if(older&&data.has_more&&cursor?.id===rows.at(-1)?.id)throw new Error('Could not load more meetings. Try again.');
   older=true;
  }while(all&&historyFilter.trim()&&page.has_more);
 }catch(error){if(current())notice(error.message,true);}
 finally{
  page.requesting=false;
  if(current()&&$('[data-more-meetings]'))$('[data-more-meetings]').textContent='Show older meetings';
 }
}
document.addEventListener('input',e=>{
 if(e.target.id!=='history-filter')return;
 historyFilter=e.target.value;
 updateHistory();
 if(historyFilter.trim()&&allMeetings.has_more)historyPage(true);
});
function startDialog(){
 $('#listen-form').reset();
 $('#meeting-title').placeholder='Automatic · '+meetingTime(Date.now());
 $('#start-dialog').showModal();
}

function archiveOptions(item,query=''){
 const search=query.trim().toLowerCase();
 const options=item.options.map((chat,i)=>{
  const label=[chat.name,chat.date,'#'+(i+1)].filter(Boolean).join(' · ');
  return label.toLowerCase().includes(search)?`<option value="${i}"${item.index===i?' selected':''}>${esc(label)}</option>`:'';
 }).join('');
 return '<option value="">'+(options?'Select a conversation…':'No matches')+'</option>'+options;
}
function archivePicker(s){
 return (s.items||[]).map((item,i)=>!item.options?.length||item.retained?'':`
  <section class="panel panel-context"><label for="archive-${i}">Claude · ${item.options.length} conversations</label>
   ${s.items.length>1?`<p class="meta">${esc(item.name)}</p>`:''}
   ${item.options.length>8?`<input type="search" data-find-chat="${i}" aria-label="Search Claude conversations" placeholder="Find a title or date…">`:''}
   <select class="archive-choice" data-archive="${i}" id="archive-${i}" required>${archiveOptions(item)}</select>
   <p class="meta">Only the selected conversation is added. The export stays on this phone until import or removal.</p>
  </section>`).join('');
}
function selectedChats(){
 const choices={};
 for(const item of document.querySelectorAll('[data-archive]')){
  if(!item.value){item.focus();throw new Error('Choose a Claude conversation first.');}
  choices[item.dataset.archive]=Number(item.value);
 }
 return choices;
}
document.addEventListener('change',e=>{
 if(e.target.matches('[data-archive]')&&e.target.value)notice('');
});
document.addEventListener('input',e=>{
 const i=e.target.dataset.findChat;
 if(i!==undefined&&incoming?.items?.[i])$('#archive-'+i).innerHTML=archiveOptions(incoming.items[i],e.target.value);
});
function sharedPage(){
 const s=incoming,busy=['importing','preparing'].includes(s.status),destination=home.projects.find(p=>p.id===s.project_id);
 if(s.status==='done')return `<div class="page-title"><h1>Imported</h1></div><section class="panel panel-context">${(s.added||[]).map(a=>`<p>${esc(a.title)}${a.messages?` · ${a.messages} messages`:''}</p>`).join('')}</section><a class="button wide" href="#project/${s.project_id}">Open project</a>`;
 return `<div class="page-title"><h1>${busy?'Importing…':'Save to The Quib'}</h1></div><p class="lead">${esc(s.title)}</p>${busy?`<section class="panel panel-context"><p id="shared-progress" role="status">${esc(s.progress||'Preparing…')}</p>${destination?`<p class="meta">${esc(destination.title)}</p>`:''}</section><a href="#" class="button secondary wide">Your projects</a>`:s.status==='cancelled'?'<p class="meta">Shared import removed.</p><a href="#" class="button secondary wide">Your projects</a>':`
 ${archivePicker(s)}
 ${s.items?.some(item=>item.kind==='recording'&&!item.retained)?`
 <label class="meeting-choice">Assistant<input type="checkbox" id="shared-assistant" role="switch" ${s.assistant_enabled===false?'':'checked'}></label>
 <label class="meeting-choice">Sync to Google Drive<input type="checkbox" id="shared-drive" role="switch" ${s.drive_sync===false?'':'checked'}></label>`:''}
 ${s.error?`<section class="panel panel-history"><p class="inline-error">${esc(s.error)}</p>${destination&&!s.invalid?`<button class="wide" data-share-project="${destination.id}">Retry import</button>`:''}</section>`:''}
 ${s.invalid||s.status==='error'&&destination?'':destination&&s.status==='ready'?`<button class="wide" data-share-project="${destination.id}">Add to ${esc(destination.title)}</button>`:`<section class="panel panel-record"><h2>Add to a project</h2>${home.projects.map(p=>`<button class="secondary wide share-project-choice" data-share-project="${p.id}">${esc(p.title)}</button>`).join('')}${home.projects.length?'<details><summary>New project</summary>':''}<form id="shared-project-form"><div class="field"><label for="shared-project-title">Project name</label><input id="shared-project-title" name="title" maxlength="160" required placeholder="Name your project"></div><button class="wide" type="submit">Create project &amp; import</button></form>${home.projects.length?'</details>':''}</section>`}
 <button class="plain" data-share-discard>Remove shared import</button>`}`;
}
function finishShared(){
 const s=incoming;if(s.status!=='done'||route!=='#share/'+s.id||finishedShares.has(s.id))return;
 finishedShares.add(s.id);const added=s.added||[],errors=s.errors||[],first=added[0];
 const message=added.length===1?`${first.title}${first.messages?' · '+first.messages+' messages':''} added.`:`Added ${added.length} shared files.`;
 if(errors.length)notice(message+'\n'+errors.map(e=>`${e.name}: ${e.message}`).join('\n'),true);else toast(message);
 openSharedProject='#project/'+s.project_id;location.hash=added.length===1&&first.meeting_id?'#meeting/'+first.meeting_id:openSharedProject;
}
function renderShared(){if(!route.startsWith('#share/'))return;$('#main').innerHTML=sharedPage();finishShared();}
async function beginShared(projectId,id=incoming.id,current=route){
 if(current!==route||incoming?.id!==id)return;
 const args={id,project_id:projectId,choices:selectedChats()};
 if($('#shared-drive')?.checked===false)args.drive_sync=false;
 if($('#shared-assistant')?.checked===false)args.assistant_enabled=false;
 const value=await api('shared_import',args);
 if(route===current&&incoming?.id===id){incoming=value;renderShared();}
}
window.checkIncoming=async()=>{const value=await api('home');if(value.share_error)notice(value.share_error,true);};
function projectForm(p={}){return `<form id="project-form"><input type="hidden" name="id" value="${esc(p.id||'')}"><div class="field"><label for="project-title">Project name</label><input id="project-title" name="title" maxlength="160" required value="${esc(p.title||'')}" placeholder="For example, Launch plan"></div><div class="field"><label for="project-brief">Your role and goals</label><textarea id="project-brief" name="brief" maxlength="10000" rows="5" placeholder="My name is… I’m working on… During meetings I want help understanding…">${esc(p.brief||'')}</textarea></div><div class="field web-pref">
 <label for="web-mode">${icon('globe',16)} Web search</label>
 <div class="picker"><select name="web_mode" id="web-mode" aria-describedby="web-help">
  ${option('ask','On request',p.web_mode||'ask')}${option('off','Off',p.web_mode)}
 </select>${icon('down',17)}</div>
 <p id="web-help" class="meta">When enabled, review each query before it leaves this project. No automatic searches.</p></div>
 <button class="wide" type="submit">Save project</button></form>`;}
const routineOcrNote='OCR text can contain errors. Charts and diagrams are not interpreted; verify numbers against the PDF.';
function contextFile(c,showOrigin=false,scopeLabel=""){
 let d={};try{d=JSON.parse(c.detail)||{};}catch{}
 const text=d.format==='text'||d.import_method==='paste';
 const type=c.kind==='image'?d.format||'img':c.kind==='text'&&d.format==='md'?'md':
  c.kind==='text'||text?'txt':['pdf','docx','pptx','xlsx','csv','html'].includes(c.kind)?c.kind:'chat';
 const summary=d.pages?`${d.pages} page${d.pages===1?'':'s'}`:d.messages?`${d.messages} messages`:'';
 const origins=showOrigin?c.meetings?.map(m=>m.title).join(' · '):'';
 const locator=origins||c.first_locator||(d.passages?`${d.passages} passage${d.passages===1?'':'s'}`:'');
 const provider=d.import_method==='codex_drive'?'Codex':d.format?.startsWith('claude-')?'Claude':d.import_method==='share_link'?'ChatGPT':'';
 const date=d.import_method==='codex_drive'?d.codex_updated_at:c.created_at;
 const imported=date?new Date(date).toLocaleDateString():'';
 const meta=[provider,summary,scopeLabel,showOrigin?locator:d.last_locator||locator,d.messages?'':d.coverage,imported,markdownLabel(c)].filter(Boolean).join(' · ');
 const warning=d.import_method!=='codex_drive'&&d.warning&&d.warning!==routineOcrNote?`<span class="source-alert">${esc(d.warning)}</span>`:'';
 const info=`<span class="file-kind${d.import_method==='codex_drive'?' codex-kind':''}">${d.import_method==='codex_drive'?'CODEX':esc(type.toUpperCase())}</span>
  <span class="file-info"><strong dir="auto">${esc(c.title)}</strong><span class="meta">${esc(meta)}</span>${warning}</span>`;
 return c.first_id?`<button type="button" class="source-row" data-scope="${esc(c.scope)}" aria-haspopup="dialog" data-file="${esc(c.first_id)}">${info}${icon('next',15)}</button>`:
  `<div class="source-row">${info}</div>`;
}
const chatImports=new Set();
function meetingFiles(){
 const files=[...(session.files||[])].sort((a,b)=>(b.added_at??b.created_at)-(a.added_at??a.created_at));
 return `<div class="files-bar">
   <div class="file-actions">
    <button type="button" data-choose="attachment">${icon('plus',16)}Add files</button>
    <button type="button" class="secondary" data-meeting-chat aria-haspopup="dialog">${icon('link',16)}ChatGPT link</button>
   </div>
   <p class="meta file-help"><span id="file-access">${fileAccessLabel()}</span> · <button class="plain" data-kb="access">Manage access</button></p>
  </div>
  ${knowledgeGroups(files)}`;
}
function showMeetingChat(){
 if(chatImports.has(route)){toast('Adding this conversation…');return;}
 sheet('meeting-chat','Add a conversation',`<form id="meeting-chat-form" autocomplete="off">
   <div>
    <label for="meeting-chat-url">ChatGPT or Claude share link</label>
    <input id="meeting-chat-url" name="url" type="url" maxlength="2000" required spellcheck="false"
      autocapitalize="off" placeholder="https://chatgpt.com/share/…" aria-describedby="link-help">
    <p class="meta" id="link-help">Use Share → Copy link. Anyone with the link can read the shared conversation.</p>
   </div>
   <div hidden>
    <label for="meeting-chat-text">Conversation text</label>
    <textarea id="meeting-chat-text" name="text" rows="4" maxlength="1000000" required disabled
      placeholder="Paste the parts you want to include…"></textarea>
   </div>
   <p class="inline-error" role="alert" hidden></p>
   <p class="meta" role="status" hidden></p>
   <button class="wide" type="submit">Add to meeting</button>
   <button class="plain wide" type="button" data-chat-mode>Paste text instead</button>
  </form>`);
}
function toggleChatMode(button){
 const {url,text}=button.form.elements,paste=text.disabled;
 url.disabled=url.parentElement.hidden=paste;
 text.disabled=text.parentElement.hidden=!paste;
 button.textContent=paste?'Use a share link':'Paste text instead';
 button.form.querySelector('[role=alert]').hidden=true;
 (paste?text:url).focus();
}
async function addMeetingChat(form,values){
 const key=route,m=session.meeting;
 if(chatImports.has(key))return;
 const open=()=>key===route&&!loading&&form.isConnected&&$('#meeting-sheet').open;
 const error=form.querySelector('[role=alert]'),status=form.querySelector('[role=status]');
 const input=form.querySelector(':is(input,textarea):enabled'),toggle=form.querySelector('[data-chat-mode]');
 const known=new Set((session.files||[]).map(file=>file.id));
 chatImports.add(key);
 input.readOnly=toggle.disabled=true;
 status.hidden=false;
 error.hidden=true;
 status.textContent=values.url?'Reading the conversation…':'Adding text…';
 try{
  const result=await api(values.url?'chat_link':'chat_paste',
   {project_id:m.project_id,meeting_id:m.id,...values},message=>{if(open())status.textContent=message;});
  if(key!==route||loading)return;
  if(open())$('#meeting-sheet').close();
  if(view==='files')$('#assistant-feed').scrollTop=0;
  contextRevision++;
  await poll();
  if(key===route&&!loading)toast(known.has(result.id)?'Already attached.':
    result.messages?`Added ${result.messages} messages.`:'Text added.');
 }catch(e){
  if(open()){error.textContent=e.message;error.hidden=false;}
  else if(key===route&&!loading)notice(e.message,true);
 }finally{
  chatImports.delete(key);
  status.hidden=true;
  input.readOnly=toggle.disabled=false;
 }
}
async function refreshProjectContext(clear=''){
 const current=route,url=$('#chat-link')?.value||'',text=$('#chat-paste')?.value||'',open=$('#paste-details')?.open;
 await load();if(route!==current||!$('#context-details'))return;
 $('#context-details').open=true;$('#chat-link').value=clear==='link'?'':url;$('#chat-paste').value=clear==='text'?'':text;$('#paste-details').open=!!open;
}
async function restoreResult(action,key,packet){
 if(!packet.ok){notice(packet.error,true);return;}
 if(action==='picker'){
  if(key===route&&key.startsWith('#meeting/'))setLayout('files');
  await finishPicker(key,packet.value);
 }else if(key===route){
  notice('');
  if(key.startsWith('#meeting/')){setLayout('all');await poll();}
  else location.hash='#meeting/'+packet.value.meeting_id;
 }
}
async function finishPicker(key,r,known=new Set()){
 if(r.cancelled){notice('');return;}
 const added=r.added||((r.source_id||r.meeting_id)?[r]:[]),errors=r.errors||[];
 if(r.archives?.length){
  if(route===key)location.hash='#share/'+r.archives[0];
  const pending=r.archives.length>1?'Other exports are in Shared imports.':'Choose a Claude conversation.';
  notice([added.length?'Added '+added.length+' files.':'',pending,...errors.map(e=>e.name+': '+e.message)].filter(Boolean).join(' '),!!errors.length);
  return;
 }
 const fromMeeting=key.startsWith('#meeting/');
 if(key===route&&added.length){
  if(fromMeeting){
   if(view==='files')$('#assistant-feed').scrollTop=0;
   await poll();
  }else if(r.meeting_id)location.hash='#meeting/'+r.meeting_id;
  else await refreshProjectContext();
 }
 if(errors.length){
  const prefix=added.length?'Added '+added.length+' of '+r.selected+' files. ':'';
  notice(prefix+errors.map(e=>e.name+': '+e.message).join('\n'),true);
 }else if(added.length&&added.every(item=>known.has(item.source_id))){
  toast(added.length===1?'Already attached.':'These files are already attached.');
 }else if(fromMeeting&&key===route&&view==='files'){
  // The updated tab count and rows already show the result.
  notice('');
 }else toast(added.length===1?'Added.':'Added '+added.length+' files.');
}
function codexSummary(page){
 const note=page?.codex?.message||'';
 return note?'Codex · '+note:'';
}
async function refreshCodex(page){
 if(!page?.codex||!('revision' in page.codex)||page!==project||loading)return;
 const key=route;
 const state=await api('codex_status',{title:page.project.title});
 if(page!==project||key!==route||loading)return;
 page.codex=state;
 const text=$('#codex-summary');
 if(text){text.textContent=codexSummary(page);text.hidden=!text.textContent;}
 if(state.revision==null||page.codex_revision===state.revision)return;
 const next=await api('project',{id:page.project.id});
 if(page!==project||key!==route||loading)return;
 const rows=$('#context-rows'),count=$('#context-count');
 if(!rows||!count)return;
 page.contexts=next.contexts;
 page.codex_revision=next.codex_revision;
 rows.innerHTML=contextRows(page);
 count.textContent=page.contexts.length+' file'+(page.contexts.length===1?'':'s');
}
function contextRows(page){
 return page.contexts.length?page.contexts.map(c=>contextFile(c,true)).join(''):'<p class="meta empty-context">No files yet.</p>';
}
function projectPage(){
 const count=project.contexts.length;
 return `<div class="start-actions">
 <button data-new-meeting>${icon('mic')}Start listening</button>
 <button class="secondary" data-choose="recording" aria-label="Import a recording">${icon('upload',17)}Import</button></div>
 <details id="context-details"><summary>${icon('clip',17)}Project context<span id="context-count">${count} file${count===1?'':'s'}</span>${icon('next',14)}</summary><div class="context-content"><button class="plain" data-kb="review">Review meeting access</button><p class="meta" role="status" id="codex-summary" ${codexSummary(project)?'':'hidden'}>${esc(codexSummary(project))}</p><div id="context-rows">${contextRows(project)}</div><div class="actions"><button class="secondary" data-choose="attachment">Add files</button><button class="secondary" data-choose="conversation">Text / chat files</button></div><p class="meta">For a Claude export, choose the ZIP or conversations.json in Text / chat files.</p><details class="paste-notes" id="paste-details"><summary>Paste text</summary><form id="paste-form"><div class="field"><label class="sr" for="chat-paste">Text</label><textarea id="chat-paste" name="text" maxlength="1000000" required placeholder="Paste notes, a transcript or a conversation…"></textarea></div><button class="secondary wide" type="submit">Add text</button></form></details><form id="link-form"><div class="field"><label for="chat-link">ChatGPT or Claude share link</label><input id="chat-link" name="url" type="url" placeholder="Paste a public share link…" maxlength="2000" required></div><button class="secondary wide" type="submit">Add conversation</button></form></div></details>
 <section id="meeting-history" aria-label="Meetings">${meetingHistory()}</section>`;
}

// The timeline, its filters and the files view share the same composer.
let view='all';
const positions=new Map();
const views={all:'All',transcript:'Transcript',assistant:'Assistant',files:'Files'};
function meetingPage(){
 return `<div id="meeting-error"></div>
  <nav id="view-tools" aria-label="Meeting view">${Object.entries(views).map(([key,title])=>
   `<button data-layout="${key}" aria-controls="assistant-feed" aria-pressed="${key===view}">${key==='all'?icon('wave',17):''}${title}${key==='files'?` <span id="file-count" aria-live="polite">${fileTotal()}</span>`:''}</button>`).join('')}</nav>
  <div id="gap-summary" hidden></div>
  <div id="version-tools" role="group" aria-label="Transcript version" hidden></div>
  <div id="feed-window">
   <section id="assistant-feed" tabindex="0"></section>
   <button type="button" id="jump-live" hidden>${icon('down',15)}<span></span></button>
  </div>
  <div id="revert" hidden><span role="status">Suggestion dismissed</span><button id="undo">Undo</button></div>
  <div id="composer"></div>`;
}
function sourceCount(item,inline=false){
 const n=item.citations?.length;
 if(!n)return '';
 const label=n===1?'source':'sources';
 return `<button class="${inline?'cite':'passage-link'}" data-refs="${esc(item.id)}" aria-haspopup="dialog"
   aria-label="Read ${n} supporting ${n===1?'passage':'passages'}">${icon('file',inline?13:14)}${n}${inline?'':item.source_end>0?' · '+clock(item.source_end).padStart(5,'0'):' '+label}</button>`;
}
function briefNote(c){
 const detail=c.text?.trim();
 if(!detail||detail===c.title.trim())return '';
 if(c.status!=='resolved'||c.proposal_count>1){
  if(['ask','say','observe','challenge','clarify','relate'].includes(c.kind))return '';
  if(c.kind==='understand'){
   const first=detail.match(/^.{1,150}?[.!?。！？](?=\s|$)/u)?.[0];
   if(first&&first!==c.title.trim())return '<p>'+esc(first)+'</p>';
   if(detail.length>150||first)return '';
  }
 }
 return '<p>'+esc(detail)+'</p>';
}
function card(c,inThread=false){
 const id=esc(c.id),resolved=c.status==='resolved',commitment=c.kind==='commitment';
 const kind=resolved?'resolved':c.kind;
 const title=labels[c.kind]||c.kind;
 const status=c.human_confirmed?'Confirmed by you':commitment?(c.stage==='agreement'?'Apparent agreement · review':'Request · awaiting agreement'):'';
 const details=[c.prior_transcript&&'Earlier transcript',status,c.owner&&'Owner: '+c.owner,c.due&&'Due: '+c.due].filter(Boolean);
 const mark=({resolved:'done',say:'talk',challenge:'challenge',clarify:'prompt',
  understand:'book',relate:'impact',check:'prompt',commitment:'file'})[kind]||'spark';
 return `<article class="hint" data-feed-id="note-${id}">
  <div class="note-bar">
   <span class="category ${esc(kind)}">${icon(mark,16)}${esc(title)}</span>
   ${sourceCount(c)}
   <button class="hide-note" data-card="${id}" data-action="dismiss">Dismiss ${icon('close',15)}</button>
  </div>
  <div class="title-line"><h3>${esc(c.title)}</h3>
   ${assistantEnabled()&&home.key_present&&!c.prior_transcript&&!inThread?`<button class="talk" data-discuss="${id}" aria-pressed="${currentTopic()?.id===c.id}">${icon('talk',14)}Discuss</button>`:''}
  </div>
  ${briefNote(c)}
  ${c.proposal_count>1?`<button class="plain changes" data-changes="${id}" aria-haspopup="dialog">${icon(resolved?'done':'history',14)}${resolved?'Resolved':'Updated'} · View history${icon('next',13)}</button>`:resolved?'<p class="meta">Resolved</p>':''}
  ${details.length?`<p class="meta">${esc(details.join(' · '))}</p>`:''}
  ${commitment&&!c.prior_transcript&&!c.human_confirmed&&c.status==='open'?`<button class="plain" data-card="${id}" data-action="confirm">Confirm my commitment</button>`:''}
 </article>`;
}
function question(q,showTopic,last){
 const id=esc(q.id);
 const linked=showTopic&&q.discussion_title;
 const canOpen=linked&&q.discussion_id&&!q.prior_transcript&&
   notes().active.some(c=>c.id===q.discussion_id);
 const topicLabel=linked?`${icon('talk',13)}${esc(q.discussion_title)}`:'';
 const context=canOpen?`<button class="plain linked" data-discuss="${esc(q.discussion_id)}">${topicLabel}</button>`:
  linked?`<div class="linked">${topicLabel}</div>`:'';
 const searched=q.web_search&&q.status==='done';
 const badge=searched?`<div class="search-used">${icon('globe',13)}Web searched</div>`:'';
 const prior=q.prior_transcript?'<div class="meta">Earlier transcript</div>':'';
 const follow=assistantEnabled()&&home.key_present&&!q.prior_transcript&&last&&q.status==='done'&&q.answer&&q.can_follow_up!==false?
  `<button class="plain" data-follow-up="${id}" aria-haspopup="dialog">Follow up ${icon('next',14)}</button>`:'';
 let reply;
 if(q.prior_transcript&&!q.answer)reply='<p class="muted">No reply was saved.</p>';
 else if(searched&&!q.web_links?.length)reply=webAnswer(q,follow);
 else if(q.status==='done'||q.prior_transcript){
  const answer=String(q.answer||'').trim();
  const split=answer.search(/\n\s*\n/);
  const fold=answer.length>300&&split>0;
  const expanded=expandedReplies.has(q.id);
  const visible=fold&&!expanded?answer.slice(0,split):answer;
  const lead=visible.match(/^.{8,72}?[.!?](?=\s+\S)/u)?.[0]||'';
  const body=lead?`<strong>${esc(lead)}</strong>${esc(visible.slice(lead.length))}`:esc(visible);
  const more=fold?`<button class="plain" data-expand-reply="${id}" aria-expanded="${expanded}">${expanded?'Show less':'Read more'}${icon(expanded?'up':'down',14)}</button>`:'';
  reply=`<p>${body}${more}${q.citations?.length?'&nbsp;'+sourceCount(q,true):''}${follow}</p>${searched?webSources(q):''}`;
 }else if(!assistantEnabled()){
  reply=`<p class="muted">${esc(q.error||'Assistant is off.')}</p>`;
 }else if(q.status==='awaiting_web'){
  reply=`<p class="muted">${esc(q.error||'A web search could help verify this.')}</p>
   <div class="search-actions"><button data-review-web="${id}" ${session.meeting.web_mode==='ask'?'':'disabled'}>${icon('globe',15)}Review search</button>
   <button class="plain" data-skip-web="${id}">Skip search</button></div>`;
 }else if(q.status==='error'){
  reply=`<p class="inline-error">${esc(q.error)}</p><button class="plain" data-retry-question="${id}">${q.web_search?'Retry web search':'Retry question'}</button>`;
 }else reply=`<p class="muted">${q.web_approved||q.web_search?(q.status==='thinking'?'Checking web sources…':'Web search queued…'):q.status==='thinking'?'Thinking…':'Your question is queued…'}</p>`;
 return `<div class="chat user" aria-label="Your question" data-feed-id="${id}">${context}<p>${esc(q.question)}</p></div>
  <article class="chat answer" data-feed-id="answer-${id}" aria-label="Reply through ${clock(q.elapsed)}">${prior}${badge}${recovery.coverage?.(q)||''}${reply}</article>`;
}
function notes(){
 const active=uniqueRows([...olderCards,...session.cards]).filter(c=>c.status!=='dismissed');
 return {active,earlier:active.filter(c=>c.earlier||c.status==='resolved'||c.prior_transcript)
   .sort((a,b)=>b.source_end-a.source_end),
  more:Math.max(0,session.card_total-active.length)||0};
}
function loadedCard(id){
 return session.cards.find(c=>c.id===id)||olderCards.find(c=>c.id===id)||
  (session.meeting.focused_card?.id===id?session.meeting.focused_card:null);
}
function transcriptParts(){
 const all=new Map();
 for(const s of [...olderSegments,...session.segments])all.set(s.id,s);
 return [...all.values()].sort((a,b)=>a.ordinal-b.ordinal);
}
function speechRows(parts){
 const rows=[];
 for(const s of parts){
  const text=s.text?.trim();
  const gap=text?'':s.transcribed?'silent':'pending';
  const failed=s.reason==='exhausted'||s.reason==='failed';
  if(gap==='silent'&&!failed&&(view==='all'||s.end-s.start<.09999999))continue;
  const last=rows.at(-1);
  if(gap&&last?.gap===gap&&last.reason===s.reason&&last.ordinal+1===s.ordinal){
   last.end=s.end;last.ordinal=s.ordinal;
  }else rows.push({...s,text,gap});
 }
 return rows.map(s=>{
  const start=s.start==null?'':clock(s.start).padStart(5,'0');
  const stamp=s.gap&&start&&s.end!=null?start+'–'+clock(s.end).padStart(5,'0'):start;
  const text=s.text||recovery.reason(s);
  return {time:s.end??0,
   html:`<div class="transcript ${s.gap}" data-feed-id="${esc(s.id)}"><time>${stamp}</time><span>${esc(text)}</span></div>`};
 });
}
function feed(){
 if(view==='transcript'&&recovery.available())return recovery.transcript();
 if(view==='files')return meetingFiles();
 const {active,more}=notes(),topic=currentTopic();
 const parts=view==='assistant'?[]:transcriptParts();
 const before=parts[0]?.ordinal;
 let loadMore='';
 const items=speechRows(parts);
 if(view!=='transcript'&&!topic){
  if(more)loadMore+='<button class="plain" data-more-cards>Load earlier suggestions</button>';
  for(const c of active){
   // Recording offsets stay stable even for imported audio, late backfills
   // and original ideas whose speech page is not loaded yet.
   const wall=c.timeline_at||c.created_at||c.updated_at;
   const time=view==='all'?(c.source_end||Math.max(0,(wall-session.meeting.created_at)/1000)):wall;
   items.push({time,html:card(c)});
  }
 }
 if(before>1)items.push({time:parts[0].start,html:
  `<button class="plain" data-more-transcript="${before}">Load earlier transcript</button>`});
 if(view==='assistant'){
  const turns=shownQuestions();
  if(topic){
   const root=loadedCard(topic.id);
   loadMore=root?card(root,true):`<h3>${esc(topic.title)}</h3>`;
  }
  if(topic?threadPage?.more:session.question_total>turns.length)
   loadMore+='<button class="plain" data-more-questions>Load earlier replies</button>';
  let previousTopic;
  for(const q of turns){
   const linked=q.discussion_id||q.discussion_title;
   items.push({time:q.created_at,html:question(q,!topic&&previousTopic!==linked,q===turns.at(-1))});
   previousTopic=linked;
  }
 }
 items.sort((a,b)=>a.time-b.time);
 if(items.length)return loadMore+items.map(i=>i.html).join('');
 if(topic)return loadMore;
 const m=session.meeting;
 const message=view==='assistant'&&!assistantEnabled()?'Assistant is off. Turn it on in the ⋯ menu.':
  m.status==='ready'?'Your recording is ready to analyse.':
  view==='transcript'||!assistantEnabled()?(m.capture_active?'Waiting for the first words…':'No speech transcribed.'):
  m.capture_active?'Listening along. Ask a question any time.':'Ask about this meeting.';
 return loadMore+`<p class="empty">${message}</p>`;
}
function feedState(){
 if(view==='transcript')return JSON.stringify([session.meeting.status,session.meeting.transcript_revision,session.meeting.enhancing,session.segments]);
 if(view==='files')return JSON.stringify([session.files,session.project_files,contextEnabled('meeting'),contextEnabled('project')]);
 return JSON.stringify([assistantEnabled(),session.cards,session.card_total,view==='assistant'?session.questions:null,currentTopic(),session.meeting.capture_active,session.meeting.status,
  view==='assistant'?null:session.segments]);
}
function position(el){
 const edge=el.getBoundingClientRect().top;
 const first=[...el.querySelectorAll('[data-feed-id]')].find(row=>row.getBoundingClientRect().bottom>edge);
 return {id:first?.dataset.feedId,offset:first?.getBoundingClientRect().top-edge,top:el.scrollTop,
  follow:el.scrollHeight-el.scrollTop-el.clientHeight<48};
}
function renderFeed(saved){
 const el=$('#assistant-feed');if(!el)return;
 const target=saved||position(el);
 recovery.summary();
 versionTools();
 el.dataset.view=view;
 el.setAttribute('aria-label',view==='all'?'Meeting timeline':views[view]);
 el.innerHTML=feed();
 syncFollowUp();
 feedSignature=feedState();
 if(view==='files')el.scrollTop=target.top||0;
 else if(target.follow)el.scrollTop=el.scrollHeight;
 else{
  const row=target.id&&[...el.querySelectorAll('[data-feed-id]')].find(r=>r.dataset.feedId===target.id);
  if(row)el.scrollTop+=row.getBoundingClientRect().top-el.getBoundingClientRect().top-target.offset;
  else el.scrollTop=target.top||0;
 }
 syncJump();
}
function syncJump(){
 const el=$('#assistant-feed'),button=$('#jump-live');if(!el||!button)return;
 button.hidden=view==='files'||el.scrollHeight-el.scrollTop-el.clientHeight<100;
 if(!button.hidden){
  const live=session.meeting.capture_active&&(view==='all'||view==='transcript');
  button.querySelector('span').textContent=live?'Jump to live':'Latest';
 }
}
function setLayout(mode){
 if(!Object.hasOwn(views,mode)||view===mode)return;
 positions.set(scrollKey(),position($('#assistant-feed')));
 recovery.stop();
 view=mode;
 document.querySelectorAll('#view-tools button').forEach(b=>b.setAttribute('aria-pressed',b.dataset.layout===view));
 renderTopic();
 renderFeed(positions.get(scrollKey())||{follow:true});
 if(currentTopic())ensureThread().catch(e=>notice(e.message,true));
}

function sheet(name,title,html){
 recovery.stop();
 const d=$('#meeting-sheet');d.dataset.page=name;
 $('#sheet-title').textContent=title;
 $('#sheet-content').innerHTML=html;
 if(!d.open)d.showModal();
 d.scrollTop=0;
}
function driveStamp(updated){
 return updated?'Last sync '+date(updated)+' · '+meetingTime(updated):'';
}
const driveWrites=new Set(),assistantWrites=new Set();
function meetingAssistant(){
 const toggle=$('#meeting-sheet[open] [data-meeting-assistant]');
 if(!toggle)return;
 const enabled=assistantEnabled(),saving=assistantWrites.has(route);
 toggle.setAttribute('aria-checked',String(enabled));
 toggle.setAttribute('aria-disabled',String(saving));
 toggle.querySelector('small').textContent=saving?'Saving…':enabled?'Suggestions and replies':'Suggestions and replies off';
}
function assistantChanged(){
 // Keep the thread and draft. Close controls that start new work.
 $('#meeting-sheet[open]:is([data-page=web],[data-page=prompts],[data-page=follow])')?.close();
 setComposer();
 meetingAssistant();
 if($('#meeting-sheet[open][data-page=history]'))showHistory(true);
}
function meetingDrive(){
 const panel=$('#meeting-sheet[open] #meeting-drive');
 if(!panel)return;
 const d=session.drive||{},enabled=d.enabled!==false,saving=driveWrites.has(route);
 const toggle=panel.querySelector('[role=switch]');
 toggle.setAttribute('aria-checked',String(enabled));
 toggle.setAttribute('aria-disabled',String(saving));
 const state=saving?'Saving…':!enabled?'No new uploads. Existing copies stay in Drive.':
  !d.connected?'Connect Drive in Settings to sync.':
  d.issue||(d.pending?'Sync pending':driveStamp(d.updated))||'Waiting for sync';
 panel.querySelector('small').textContent=state;
 for(const link of panel.querySelectorAll('.usage-actions button')){
  link.hidden=saving||!enabled||!d.connected||!(link.dataset.drive==='open_assistant'?d.assistant_available:d.available);
 }
}
async function changeMeetingSwitch(type){
 const key=route,id=session.meeting.id,assistant=type==='assistant';
 const writes=assistant?assistantWrites:driveWrites;
 const updateSwitch=assistant?meetingAssistant:meetingDrive;
 if(loading||key!=='#meeting/'+id||writes.has(key))return;
 writes.add(key);
 $('#meeting-'+type+'-error').hidden=true;
 updateSwitch();
 try{
  const enabled=assistant?!assistantEnabled():session.drive?.enabled===false;
  const result=await api(assistant?'meeting_assistant':'drive_meeting',{meeting_id:id,enabled});
  if(key!==route||session?.meeting?.id!==id)return;
  if(assistant){
   session.meeting.assistant_enabled=Number(result.enabled);
   assistantChanged();
   if(feedState()!==feedSignature)renderFeed();
  }else session.drive=result;
 }catch(e){
  if(key!==route)return;
  const error=$('#meeting-sheet[open] #meeting-'+type+'-error');
  if(error){error.hidden=false;error.textContent=e.message;}
  else notice(e.message,true);
 }finally{
  writes.delete(key);
  // A poll started before the preference was saved can still carry the old value.
  if(key===route){contextRevision++;updateSwitch();}
 }
}
function showChatGptPrompt({prompt,has_assistant:both}){
 sheet('chatgpt','Open in ChatGPT',`
  <label for="chatgpt-prompt">Paste this into ChatGPT with Google Drive connected.</label>
  <textarea id="chatgpt-prompt" data-both="${!!both}" readonly rows="3" spellcheck="false" dir="ltr"></textarea>
  <div id="prompt-sync" class="meta" role="status"></div>
  <div class="chatgpt-actions">
   <button class="secondary" data-drive="copy">${icon('link',16)}${both?'Copy links':'Copy link'}</button>
   <button data-drive="copy_prompt">Copy prompt</button>
  </div>`);
 const field=$('#chatgpt-prompt');
 field.value=prompt;
 field.style.height=field.scrollHeight+2+'px';
 promptSync(session.drive);
}
function promptSync(d){
 const note=$('#meeting-sheet[open][data-page=chatgpt] #prompt-sync');
 if(!note)return;
 if(!d?.connected||d.enabled===false||!d.available){$('#meeting-sheet').close();return;}
 const both=$('#chatgpt-prompt').dataset.both==='true';
 note.textContent=d.issue||(d.pending?'Sync pending. Recent changes may be missing.':
   !both&&d.assistant_available?'Assistant.json is ready. Reopen this box to include it.':'');
}
function driveSettings(d){
 if(!d)return '';
 const pending=d.pending-d.blocked;
 const status=[pending?pending+' pending':'',d.blocked?d.blocked+' blocked':'',driveStamp(d.updated)];
 return `<div class="row"><h2 id="drive-heading">Google Drive</h2>
  <span class="meta">${d.connected?'Connected':'Optional'}</span></div>
  <p class="meta">${d.connected?'Syncing to':'Choose the private folder'} <strong>My Drive → meeting notes</strong>.
   Sync is on by default for existing and new meetings. Turn it off for any meeting in its ⋯ menu. Transcript saves speech and Assistant.json saves private suggestions, questions and replies. Folders follow name changes. Audio stays out of Drive. Matching Codex sessions from your PC are added to Project context and can be used by the assistant.</p>
  ${d.connected?`<div role="status" class="meta">${esc(status.filter(Boolean).join(' · ')||'Ready to sync')}
   ${d.issue?`<div class="inline-error">${esc(d.issue)}</div>`:''}${d.codex_issue?`<div class="meta">${esc(d.codex_issue)}</div>`:''}</div>
   <div class="usage-actions">
    <button class="plain" data-drive="retry">Sync now</button>
    <button class="plain" data-drive="connect">Reconnect</button>
    <button class="plain" data-drive="disconnect">Disconnect</button>
   </div>`:`<button class="wide secondary" data-drive="connect">${icon('folder')}Connect Google Drive</button>`}
 `;
}
async function refreshDrive(){
 const panel=$('#drive-settings');
 if(!panel||route!=='#settings')return;
 const d=await api('drive_status');
 if(!panel.isConnected||loading||JSON.stringify(home.drive)===JSON.stringify(d))return;
 home.drive=d;
 panel.innerHTML=driveSettings(d);
}
async function driveAction(b){
 const action=b.dataset.drive,key=route;
 if(action==='meeting')return changeMeetingSwitch('drive');
 b.disabled=true;
 try{
  if(['open','open_assistant','copy','prompt','copy_prompt'].includes(action)){
   if(!key.startsWith('#meeting/')||!session.drive?.connected||session.drive.enabled===false||driveWrites.has(key))return;
   if(action==='open_assistant'?!session.drive.assistant_available:!session.drive.available)return;
   const dialog=b.closest('#meeting-sheet[open]');
   if(!dialog)return;
   const args={meeting_id:session.meeting.id};
   if(action==='copy')args.has_assistant=$('#chatgpt-prompt').dataset.both==='true';
   if(action==='copy_prompt')args.prompt=$('#chatgpt-prompt').value;
   const r=await api('drive_'+action,args);
   if(key!==route||r.cancelled||!dialog.open||!b.isConnected)return;
   if(action==='prompt')return showChatGptPrompt(r);
   dialog.close();
   if(action==='copy')toast(args.has_assistant?'Meeting links copied.':'Transcript link copied.');
   if(action==='copy_prompt')toast('Prompt copied. Paste it into ChatGPT.');
  }else if(key==='#settings'&&['connect','disconnect','retry'].includes(action)){
   const r=await api('drive_'+action);
   if(key!==route||r.cancelled)return;
   await refreshDrive();
   if(action==='retry')toast('Sync requested.');
  }
 }catch(error){
  if(key===route){$('#meeting-sheet[open]')?.close();notice(error.message,true);}
 }finally{if(b.isConnected)b.disabled=false;}
}
function showMenu(){
 const {earlier,more}=notes(),m=session.meeting;
 sheet('menu',meetingLabel(m),`<p class="meta menu-details">${esc(meetingDetails(m,true,!m.timed_title))}</p>
  <div id="meeting-switches" class="permissions">
   <button type="button" class="prompt-choice" role="switch" data-meeting-assistant aria-label="Assistant" aria-describedby="meeting-assistant-status">
    ${icon('spark')}<strong>Assistant<small id="meeting-assistant-status" role="status"></small></strong><i aria-hidden="true"></i>
   </button>
   <p class="inline-error" id="meeting-assistant-error" role="alert" hidden></p>
   <div id="meeting-drive">
   <button type="button" class="prompt-choice" role="switch" data-drive="meeting" aria-label="Sync to Google Drive" aria-describedby="meeting-drive-status">
    ${icon('cloud')}<strong>Sync to Google Drive<small id="meeting-drive-status" role="status"></small></strong><i aria-hidden="true"></i>
   </button>
   <p class="inline-error" id="meeting-drive-error" role="alert" hidden></p>
   <div class="usage-actions">
    <button class="plain" data-drive="open" aria-label="Open transcript in Drive" hidden>Transcript${icon('external',14)}</button>
    <button class="plain" data-drive="open_assistant" aria-label="Open Assistant.json in Drive" hidden>Assistant.json${icon('external',14)}</button>
    <button class="plain" data-drive="prompt" hidden>Open in ChatGPT</button>
   </div>
   </div>
  </div>
  <button class="prompt-choice" data-rename-meeting>${icon('edit')}Rename meeting</button>
  <button class="prompt-choice" data-intent>${icon('person')}My role and goal<span>${m.user_role||m.user_goal?'Edit':'Set'}</span></button>
  <button class="prompt-choice" data-kb="notes">${icon("done")}Decisions &amp; next steps</button>
  ${meetingTools()}<button class="prompt-choice" data-meeting-costs>${icon('cost')}Meeting costs<span>${icon('next',16)}</span></button>
  <button class="prompt-choice" data-history>${icon('history')}Earlier suggestions<span>${earlier.length+more}</span></button>`);
 meetingDrive();meetingAssistant();
}
function renameMeeting(){
 const m=session.meeting;
 sheet('rename','Rename meeting',`<form id="rename-form" autocomplete="off">
  <label for="new-title">${esc(meetingDetails(m))}</label>
  <input id="new-title" required name="title" maxlength="200" aria-label="Meeting name" placeholder="Meeting name" value="${esc(meetingLabel(m))}">
  <p class="inline-error" role="alert" hidden></p>
  <div class="actions"><button type="button" class="secondary" data-menu-back>Cancel</button><button type="submit">Save</button></div>
 </form>`);
 $('#new-title').select();
}
async function saveName(form,values){
 const id=session.meeting.id;
 try{
  const title=values.title.trim();
  if(!title)throw new Error('Enter a meeting name.');
  const result=await api('meeting_rename',{meeting_id:id,title});
  if(route!=='#meeting/'+id||session.meeting.id!==id)return;
  contextRevision++;
  Object.assign(session.meeting,{title:result.title,timed_title:false,auto_title:0});
  $('#bar-content h1').textContent=result.title;
  if(form.isConnected)$('#meeting-sheet').close();
 }catch(e){
  if(!form.isConnected)return;
  const field=form.querySelector('[role=alert]');
  field.hidden=false;field.textContent=e.message;
 }
}
function costPanel(data){
 const t=data.total,unknown=t.unreported+t.unpriced;
 const partial=data.older||unknown||t.pending;
 const count=t.requests,priced=t.priced_requests;
 const amount=priced?money(t.estimated_usd):'—';
 const since=new Date(data.tracking_since).toLocaleDateString(undefined,{month:'short',day:'numeric',year:'numeric'});
 const description=!count?(data.older?'No earlier cost records':'No tracked requests yet'):
  !priced?'Estimate unavailable':partial?'Partial estimate · USD':'Estimated total · USD';
 return `<div class="usage-amount">${amount}<span>${description}</span></div>
  ${count?`<dl class="usage-breakdown">${usageRows(data)}</dl>`:''}
  ${unknown?`<p class="meta">${number(unknown)} request${unknown===1?' has':'s have'} no price estimate.</p>`:''}
  ${t.pending?`<p class="meta">${number(t.pending)} request${t.pending===1?'':'s'} pending.</p>`:''}
  ${data.older?'<p class="meta">This meeting predates cost tracking. Earlier charges can’t be assigned to it.</p>':''}
  <p class="meta">This phone only, since ${esc(since)}. Restored backups exclude costs. Provider charges may differ.</p>
  ${data.by_kind.some(row=>row.kind==='scribe')?'<p class="meta">Scribe uses $0.20 per hour before credits.</p>':''}`;
}
function showCosts(){
 const m=session.meeting;
 sheet('costs','Meeting costs',`<p class="meta cost-name">${esc(meetingLabel(m))} · ${esc(meetingDate(m.created_at))}</p>
   <div id="cost-panel" role="status">Loading…</div>
   <div class="usage-actions"><button class="plain" data-menu-back>${icon('back',16)}Meeting menu</button>
   <button class="plain" data-refresh-costs>Refresh</button></div>`);
 refreshCosts();
}
async function refreshCosts(){
 const el=$('#meeting-sheet[open] #cost-panel'),id=session.meeting.id;
 if(!el||el.hasAttribute('aria-busy'))return;
 el.setAttribute('aria-busy','true');
 try{
  const data=await api('meeting_usage',{meeting_id:id});
  if(data.meeting_id!==id)throw new Error('Reopen the meeting to check costs.');
  if(el.isConnected&&route==='#meeting/'+id){
   const html=costPanel(data);
   if(el.innerHTML!==html)el.innerHTML=html;
  }
 }catch(e){el.textContent=e.message||'Could not load costs. Tap Refresh to retry.';}
 finally{el.removeAttribute('aria-busy');el.dataset.checked=String(Date.now());}
}
function showIntent(){
 const m=session.meeting;
 sheet('intent','My role and goal',`<form id="intent-form" autocomplete="off">
  <p class="meta">Both are optional and guide suggestions and replies for this meeting only.</p>
  <div class="field"><label for="user-role">My role</label>
   <input id="user-role" name="user_role" maxlength="80" placeholder="e.g. Presenting to a client" value="${esc(m.user_role)}"></div>
  <div class="field"><label for="user-goal">What I want to achieve</label>
   <textarea id="user-goal" name="user_goal" maxlength="240" rows="3" placeholder="e.g. Agree on a pilot and who will run it">${esc(m.user_goal)}</textarea></div>
  <p class="inline-error" role="alert" hidden></p>
  <button class="wide" type="submit">Save for this meeting</button>
 </form>`);
}
async function saveIntent(form,values){
 const key=route;
 const intent={user_role:values.user_role.trim(),user_goal:values.user_goal.trim()};
 const error=form.querySelector('[role=alert]');
 error.hidden=true;
 try{
  await api('meeting_intent',{meeting_id:session.meeting.id,...intent});
 }catch(e){
  if(form.isConnected&&$('#meeting-sheet').open){error.textContent=e.message;error.hidden=false;}
  else notice(e.message,true);
  return;
 }
 if(key!==route)return;
 contextRevision++;
 Object.assign(session.meeting,intent);
 if(form.isConnected)$('#meeting-sheet').close();
 toast(intent.user_role||intent.user_goal?'Meeting preferences saved.':'Meeting preferences cleared.');
}
// Follow-up prompts refer to the last answer. Don't offer them when the composer
// is pinned to a different topic or that answer is outside the current file scope.
function syncFollowUp(){
 const b=$('#assistant-feed [data-follow-up]');
 if(b){
  const q=shownQuestions().at(-1),topic=currentTopic();
  b.hidden=b.dataset.followUp!==q?.id||(q.discussion_id?topic?.id!==q.discussion_id:(topic?.title||'')!==(q.discussion_title||''));
 }
 const open=$('#meeting-sheet[open][data-page=follow]');
 if(open&&(!b||b.hidden||b.dataset.followUp!==open.dataset.reply))open.close();
}
function showFollowUp(id){
 sheet('follow','Follow up',`<div class="shortcuts">
  <button class="prompt-choice" data-kb="retry">${icon('folder')}<strong>Search again</strong><span>Reuse this question</span></button>
  <button type="button" class="prompt-choice" data-ask="Go deeper.">${icon('book')}<strong>Go deeper</strong><span>Explore the reasoning</span></button>
  <button type="button" class="prompt-choice" data-ask="Give me another angle.">${icon('angle')}<strong>Another angle</strong><span>A fresh perspective</span></button>
 </div>`);
 $('#meeting-sheet').dataset.reply=id;
}
function showHistory(keep=false){
 const {earlier,more}=notes(),el=$('#meeting-sheet');
 const top=keep?el.scrollTop:0;
 sheet('history','Earlier suggestions',
  (earlier.length?earlier.map(c=>card(c)).join(''):'<p>No earlier suggestions.</p>')+
  (more?'<button class="plain" data-more-cards>Load earlier suggestions</button>':''));
 el.scrollTop=top;
}
let contextWrite=null,contextRevision=0;
function contextEnabled(scope){
 return !!(session.meeting[scope+'_context']??(scope==='meeting'));
}
function fileAccessLabel(){
 return contextEnabled('meeting')?'Meeting context on':'Meeting context off';
}
function syncContext(){
 const files=session.files?.length||0;
 const badge=$('#file-count'),access=$('#file-access');
 if(badge&&badge.textContent!==String(fileTotal()))badge.textContent=fileTotal();
 if(access&&access.textContent!==fileAccessLabel())access.textContent=fileAccessLabel();
 for(const b of document.querySelectorAll('#meeting-sheet [data-context]')){
  const scope=b.dataset.context;
  const count=scope==='meeting'?files:session.project_file_count||0;
  const detail=(scope==='meeting'?'Files in this meeting':'Other project files and chats')+' · '+count;
  if(b.querySelector('small').textContent!==detail)b.querySelector('small').textContent=detail;
  b.setAttribute('aria-checked',String(contextEnabled(scope)));
  b.disabled=!!contextWrite;
 }
}
async function changeContext(scope){
 if(contextWrite)return;
 const key=route,values={meeting_id:session.meeting.id,
  meeting_context:contextEnabled('meeting'),project_context:contextEnabled('project')};
 values[scope+'_context']=!values[scope+'_context'];
 $('#context-error').hidden=true;
 contextWrite=api('set_context',values).then(async()=>{
  if(key!==route)return;
  session.meeting.meeting_context=Number(values.meeting_context);
  session.meeting.project_context=Number(values.project_context);
  // Revoking files may clear a discussion focus or a pending web proposal.
  if(!values[scope+'_context']){
   const next=await api('meeting',{id:values.meeting_id});
   if(key===route&&!loading)refreshMeeting(next);
  }
 });
 syncContext();
 try{
  await contextWrite;
 }catch(error){
  const message=$('#meeting-sheet[open] #context-error');
  if(key===route&&message){message.textContent=error.message;message.hidden=false;}
  else notice(error.message,true);
 }finally{
  contextWrite=null;contextRevision++;
  if(route.startsWith('#meeting/')){syncContext();if(view==='files')renderFeed();}
 }
}
function showPrompts(){
 const locked=session.meeting.web_mode!=='ask';
 const active=!locked&&$('#prompts')?.hasAttribute('data-web-on');
 const web=`<button class="prompt-choice" type="button" data-web role="switch" aria-checked="${active}" ${locked?'disabled':''}>
  ${icon('globe')}<strong>Allow web search<small>${locked?'Off in project settings':'For this question only'}</small></strong><i aria-hidden="true"></i></button>`;
 const switches=[['meeting','clip'],['project','folder']].map(([scope,mark])=>
   `<button class="prompt-choice" type="button" data-context="${scope}" role="switch"
     aria-checked="${contextEnabled(scope)}" aria-describedby="context-help">
    ${icon(mark)}<strong>Add ${scope} context<small></small></strong><i aria-hidden="true"></i></button>`).join('');
 if(!$('#prompts')){
  sheet('prompts','File access',`<div class="permissions">${switches}<p class="meta" id="context-help">File access is saved for this meeting.</p><p id="context-error" class="inline-error" role="alert" hidden></p></div>`);
  syncContext();return;
 }
 sheet('prompts','Quick prompts',`<div class="permissions">${web}${switches}
   <p class="meta" id="context-help">File access is saved for this meeting.</p>
   <p id="context-error" class="inline-error" role="alert" hidden></p></div>
   <div class="shortcuts">${shortcuts.map(([mark,label,hint,prompt,focused])=>
    `<button type="button" class="prompt-choice" data-ask="${esc(currentTopic()?focused:prompt)}"
      aria-label="${label}" aria-describedby="hint-${mark}">${icon(mark)}<strong>${label}</strong><span id="hint-${mark}">${hint}</span></button>`).join('')}</div>`);
 syncContext();
}
async function showChanges(id){
 const key=route,revision=session.meeting.transcript_revision;
 const rows=await api('suggestion_changes',{meeting_id:session.meeting.id,id});
 if(key!==route||revision!==session.meeting.transcript_revision)return;
 changes=rows;
 sheet('changes','Suggestion history',rows.map((item,i)=>{
  const title=i===rows.length-1?'Original':item.status==='resolved'?'Resolved':'Updated';
  return `<article class="hint"><div class="note-bar"><span class="category">${title}</span>
    ${sourceCount(item)}</div><div class="title-line"><h3>${esc(item.title)}</h3></div>
    ${item.text!==item.title?`<p>${esc(item.text)}</p>`:''}</article>`;
 }).join('')||'<p>No earlier versions available.</p>');
}
function showPassages(id){
 const item=loadedCard(id)||loadedQuestions().find(x=>x.id===id)||changes.find(x=>x.id===id);
 if(!item?.citations?.length)return;
 $('#passages .passages').innerHTML=item.citations.map(c=>{
  const audio=c.id.startsWith('seg_');
  return `<article><blockquote>${esc(c.quote)}</blockquote>
   <button class="plain" data-source="${esc(c.id)}">${icon(audio?'wave':'file',15)}
    ${audio?'Read or play recording passage':c.id.startsWith('segv_')?'Read transcript passage':'View project passage'}${icon('next',14)}
   </button></article>`;
 }).join('');
 $('#passages').showModal();$('#passages').scrollTop=0;
}
async function showSource(id,fromFiles=false){
 const key=route,s=await api('source',{id});
 if(route!==key||!fromFiles&&!$('#passages').open)return;
 pauseEvidence();
 $('#source-content').innerHTML=`<h2 id="source-title">${esc(s.source_title||'Recording passage')}</h2>
  <p class="meta">${esc(s.locator)} · ${s.role==='assistant'?'Earlier AI response · unverified':s.meeting_id?'Transcript':esc(s.role)}</p>
  ${sourceTools(s)}
  ${s.audio_url?`<audio controls preload="none" src="${esc(s.audio_url)}"></audio>`:''}
  <div class="evidence-text">${esc(s.text)}</div>
  ${s.original_text!=null?`<details><summary>Original transcript</summary>
    <div class="evidence-text">${esc(s.original_text||'No transcript')}</div></details>`:''}`;
 $('#source-dialog').showModal();
 $('#source-dialog').scrollTop=0;
}
let undoTimer,dismissedCard;
async function changeCard(id,action){
 const key=route;
 await api('card_action',{id,action});
 if(key!==route)return;
 contextRevision++;
 feedSignature='';
 const undo=$('#revert');
 if(action==='dismiss'){
  dismissedCard=loadedCard(id);
  if(topics.get(route)?.id===id){topics.delete(route);threadPage=null;renderTopic();}
  $('#meeting-sheet').close();
  clearTimeout(undoTimer);
  $('#undo').dataset.undo=id;undo.hidden=false;
  undoTimer=setTimeout(()=>{undo.hidden=true;dismissedCard=null;},10000);
  olderCards=olderCards.filter(c=>c.id!==id);
  session.cards=session.cards.filter(c=>c.id!==id);
 }else if(action==='undo'){
  undo.hidden=true;
  // A dismissal from an older page may not be in the next native snapshot.
  if(dismissedCard?.id===id)olderCards.push(dismissedCard);
  dismissedCard=null;
 }
 await poll();
}
async function loadSegments(before){
 const key=route,previous=olderSegments;
 const list=await api('older_transcript',{meeting_id:session.meeting.id,before});
 if(key!==route||previous!==olderSegments)return;
 const anchor=position($('#assistant-feed'));
 olderSegments.push(...list);
 renderFeed({...anchor,follow:false});
}
let backfillPage=null,backfillOrdinal=0;
// Polls contain only the latest 50 clips. If a previously loaded gap has
// since finished, replace that page in place without discarding the scroll
// anchor, jumping to a new transcript, or re-requesting any transcription.
async function refreshOlderGaps(previous){
 const cache=olderSegments;
 if(!cache.length||backfillPage===cache)return;
 const waiting=cache.filter(s=>!s.transcribed).sort((a,b)=>a.ordinal-b.ordinal);
 if(!waiting.length)return;
 const count=waiting.length+session.segments.filter(s=>!s.transcribed).length;
 if(count<=session.transcription_pending&&previous.transcription_pending===session.transcription_pending&&
    previous.meeting.retry_count===session.meeting.retry_count&&
    previous.meeting.failed_count===session.meeting.failed_count&&
    previous.meeting.status===session.meeting.status)return;
 const start=waiting.find(s=>s.ordinal>backfillOrdinal)||waiting[0];
 const before=start.ordinal+50;
 backfillPage=cache;
 try{
  const rows=await api('older_transcript',{meeting_id:session.meeting.id,before});
  if(cache!==olderSegments)return;
  backfillOrdinal=before-1;
  const byId=new Map(rows.map(s=>[s.id,s]));
  let changed=false;
  for(const clip of waiting){
   const row=byId.get(clip.id);
   if(row&&(row.transcribed||row.reason!==clip.reason)){
    Object.assign(clip,row);changed=true;
   }
  }
  if(changed&&(view==='all'||view==='transcript'&&!recovery.available()))renderFeed();
 }finally{if(cache===backfillPage)backfillPage=null;}
}
async function loadCards(){
 const key=route,previous=olderCards;
 const list=await api('older_cards',{meeting_id:session.meeting.id,offset:notes().active.length});
 const el=$('#meeting-sheet');
 if(key!==route||previous!==olderCards)return;
 olderCards=uniqueRows([...olderCards,...list]);
 if(el.open&&el.dataset.page==='history')showHistory(true);
 renderFeed({...position($('#assistant-feed')),follow:false});
}
async function ensureThread(){
 const topic=currentTopic();
 if(!topic||threadPage?.id===topic.id||!(session.question_total>allQuestions().length))return;
 // A reopened discussion can be older than the entire first page of the meeting.
 threadPage={id:topic.id,rows:[],more:false};
 try{await loadQuestions(true);}
 catch(error){if(threadPage?.id===topic.id){threadPage.more=true;renderFeed();}throw error;}
}
async function loadQuestions(first=false){
 const key=route,topic=currentTopic(),tag=threadPage,revision=contextRevision;
 const before=first?'':shownQuestions()[0]?.id||'';
 const rows=await api('older_questions',{meeting_id:session.meeting.id,before,discussion_id:topic?.id||''});
 if(key!==route||tag!==threadPage)return;
 if(revision!==contextRevision){
  if(tag)tag.more=true;
  if(view==='assistant')renderFeed();
  return;
 }
 if(topic){
  threadPage.rows=uniqueRows([...rows,...threadPage.rows]);
  threadPage.more=rows.length===40;
 }else olderQuestions=uniqueRows([...rows,...olderQuestions]);
 const el=$('#assistant-feed');
 if(view==='assistant'&&currentTopic()?.id===topic?.id)renderFeed(first?position(el):{...position(el),follow:false});
}
// A retry or web decision may affect a turn outside the regular meeting
// snapshot. Refresh only its page until the request reaches a terminal state.
function questionChanged(id){
 if(!session.questions.some(q=>q.id===id))changedReplies.add(id);
 return poll();
}
async function refreshChangedReply(){
 if(!changedReplies.size||view!=='assistant')return;
 const id=changedReplies.values().next().value;
 const key=route,revision=contextRevision,cache=olderQuestions,thread=threadPage;
 const scoped=!cache.some(q=>q.id===id);
 const turns=scoped?thread?.rows||[]:allQuestions();
 const index=turns.findIndex(q=>q.id===id);
 if(index<0){changedReplies.delete(id);return;}
 const rows=await api('older_questions',{meeting_id:session.meeting.id,
  before:turns[index+1]?.id||'',discussion_id:scoped?thread.id:''});
 if(key!==route||revision!==contextRevision||cache!==olderQuestions||thread!==threadPage)return;
 changedReplies.delete(id);
 const row=rows.find(q=>q.id===id);
 if(!row)return;
 if(row.status==='queued'||row.status==='thinking')changedReplies.add(id);
 if(JSON.stringify(row)===JSON.stringify(turns[index]))return;
 for(const q of [...cache,...(thread?.rows||[])])if(q.id===id)Object.assign(q,row);
 if(view==='assistant')renderFeed();
}
let paging=false;
async function pageFeed(button){
 if(paging)return;
 paging=true;
 try{
  if(button.hasAttribute('data-more-cards'))await loadCards();
  else if(button.hasAttribute('data-more-questions'))await loadQuestions();
  else await loadSegments(Number(button.dataset.moreTranscript));
 }finally{paging=false;}
}
function bindFeed(){
 const el=$('#assistant-feed'),jump=$('#jump-live');
 if(!el||!jump)return;
 jump.onclick=()=>{el.scrollTop=el.scrollHeight;syncJump();};
 let top=el.scrollTop;
 el.addEventListener('scroll',()=>{
  syncJump();
  const up=el.scrollTop<top;top=el.scrollTop;
  if(!up||paging||view==='files')return;
  const transcript=el.querySelector('[data-more-transcript]');
  // A speech page may begin between two already-visible suggestions.
  const next=transcript&&transcript.getBoundingClientRect().bottom>=el.getBoundingClientRect().top-70?
   transcript:top<=70&&el.querySelector('[data-more-cards],[data-more-questions]');
  if(next)pageFeed(next).catch(e=>notice(e.message,true));
 },{passive:true});
}
function handleMeetingClick(b){
 if(b.dataset.layout)return setLayout(b.dataset.layout);
 if(b.id==='meeting-menu'||b.hasAttribute('data-menu-back'))return showMenu();
 if(b.hasAttribute('data-rename-meeting'))return renameMeeting();
 if(b.hasAttribute('data-meeting-costs'))return showCosts();
 if(b.hasAttribute('data-refresh-costs'))return refreshCosts();
 if(b.hasAttribute('data-intent'))return showIntent();
 if(b.dataset.followUp)return showFollowUp(b.dataset.followUp);
 if(b.dataset.changes)return showChanges(b.dataset.changes);
 if(b.dataset.expandReply){
  const id=b.dataset.expandReply;
  if(expandedReplies.has(id))expandedReplies.delete(id);else expandedReplies.add(id);
  renderFeed({...position($('#assistant-feed')),follow:false});
  return;
 }
 if(b.id==='prompts')return showPrompts();
 if(b.hasAttribute('data-web'))return allowWeb(b.getAttribute('aria-checked')!=='true');
 if(b.dataset.reviewWeb)return reviewWeb(b.dataset.reviewWeb);
 if(b.dataset.skipWeb)return api('skip_web',{id:b.dataset.skipWeb}).then(()=>questionChanged(b.dataset.skipWeb));
 if(b.hasAttribute('data-cancel-web'))return $('#meeting-sheet').close();
 if(b.hasAttribute('data-web-source'))return api('open_web_source',{meeting_id:session.meeting.id,question_id:b.dataset.questionId,index:Number(b.dataset.webSource)});
 if(b.dataset.ask)return insertPrompt(b.dataset.ask);
 if(b.dataset.refs)return showPassages(b.dataset.refs);
 if(b.dataset.source)return showSource(b.dataset.source);
 if(b.dataset.card)return changeCard(b.dataset.card,b.dataset.action);
 if(b.dataset.undo)return changeCard(b.dataset.undo,'undo');
 if(b.dataset.discuss){
  const item=loadedCard(b.dataset.discuss);
  if(item)return chooseTopic(item);
  return;
 }
 if(b.hasAttribute('data-clear-topic'))return chooseTopic(null);
 if(b.hasAttribute('data-history'))return showHistory();
 if(b.matches('[data-more-cards],[data-more-transcript],[data-more-questions]'))return pageFeed(b);
}
for(const d of document.querySelectorAll('.sheet')){
 const close=d.querySelector('[data-close]');
 close.innerHTML=icon('close',20);close.onclick=()=>d.close();
 d.addEventListener('click',e=>{
  if(e.target===d&&e.clientY<d.getBoundingClientRect().top)d.close();
 });
}
// Both polling and local transcript edits replace the meeting. A new preview
// invalidates paged data, but only a change to the active text resets guidance.
function adoptMeeting(next,initial=false){
 const revised=!initial&&session.meeting.transcript_revision!==next.meeting.transcript_revision;
 if(initial||revised)changedReplies.clear();
 if(revised){
  olderSegments=[];olderCards=[];olderQuestions=[];threadPage=null;changes=[];
  if(session.meeting.reset_at!==next.meeting.reset_at){
   allowWeb(false);
   $('#meeting-sheet[open]:is([data-page=web],[data-page=prompts],[data-page=follow])')?.close();
  }
 }
 const switchChanged=!initial&&assistantEnabled()!==assistantEnabled(next.meeting);
 session=next;
 if(switchChanged)assistantChanged();
 if(savingTopic&&!initial&&!revised)return;
 const focus=next.meeting.focus;
 const active=focus&&!focus.prior_transcript&&!next.cards.some(c=>c.id===focus.id&&c.prior_transcript)?focus:null;
 if(JSON.stringify(topics.get(route)||null)===JSON.stringify(active))return;
 if(active)topics.set(route,active);else topics.delete(route);
 threadPage=null;
 if(!initial)renderTopic();
}
function refreshMeeting(next){
 const prev=session;
 if(recovery.writing()||prev.meeting.transcript_revision>next.meeting.transcript_revision)return;
 const revised=prev.meeting.transcript_revision!==next.meeting.transcript_revision;
 if(revised||prev.meeting.status!==next.meeting.status)recovery.invalidate();
 adoptMeeting(next);meetingStatus();
 if(JSON.stringify(prev.drive)!==JSON.stringify(next.drive))meetingDrive();
 promptSync(next.drive);
 if(meetingLabel(next.meeting)!==meetingLabel(prev.meeting))$('#bar-content h1').textContent=meetingLabel(next.meeting);
 if($('#meeting-sheet[open][data-page=menu]')&&(prev.meeting.status!==next.meeting.status||
    prev.meeting.enhancing!==next.meeting.enhancing||revised))showMenu();
 syncContext();
 if(next.meeting.web_mode!=='ask')allowWeb(false);
 if(revised||prev.card_total!==next.card_total||JSON.stringify(prev.cards)!==JSON.stringify(next.cards)){
  if(!revised){
   const current=new Set(next.cards.map(c=>c.id));
   olderCards=uniqueRows([...olderCards,...prev.cards]).filter(c=>!current.has(c.id));
  }
  const d=$('#meeting-sheet');
  if(d.open&&d.dataset.page==='menu')showMenu();
  if(d.open&&d.dataset.page==='history')showHistory(true);
 }
 // Keep a contiguous window when another entry scrolls off the first page.
 if(!revised&&next.segments.length){
  const first=Math.min(...next.segments.map(s=>s.ordinal));
  olderSegments.push(...prev.segments.filter(s=>s.ordinal<first));
  refreshOlderGaps(prev).catch(e=>notice(e.message,true));
 }
 if(!revised&&next.questions.length&&prev.questions[0]?.id!==next.questions[0]?.id){
  const ids=new Set(next.questions.map(q=>q.id));
  olderQuestions=uniqueRows([...olderQuestions,...prev.questions.filter(q=>!ids.has(q.id))]);
 }
 if(feedState()!==feedSignature)renderFeed();
}

function meetingStatus(){
 if(!session||!$('#live-meta')||!$('#meeting-error'))return;
 const m=session.meeting;
 const message=$('#notice span').textContent;
 if(!m.capture_active&&(message==='Stopping recording…'||
    !processingMeeting(m)&&['Pausing…','Analysing recording…'].includes(message)))notice('');
 const duration=m.capture_active?Math.max(m.duration,(Date.now()-m.created_at)/1000):m.duration;
 $('#live-meta').innerHTML=m.status==='draft'?'Draft':`<span class="sr">${esc(stateText(m))}</span>${m.capture_active?'<span class="live-dot"></span>':''}${clock(duration).padStart(5,'0')}`;
 $('#meeting-error').innerHTML=`${!m.capture_active&&!['ready','done','draft'].includes(m.status)?`<p>${esc(stateText(m))}</p>`:''}${m.capture_error?`<p class="inline-error">Microphone: ${esc(m.capture_error)}</p>`:''}${m.capture_note?`<p class="source-note">${esc(m.capture_note)}</p>`:''}${m.error?`<p class="inline-error">${esc(m.error)}</p>`:''}`;
 const retry=recovery.retryBanner?.()||'';
 if(retry)$('#meeting-error').insertAdjacentHTML('beforeend',retry);
 const controls=m.status==='draft'?'<button type="button" data-start-prepared aria-label="Start listening">Start</button>':m.capture_active?'<button class="danger" data-stop>Stop</button>':['processing','importing','starting'].includes(m.status)?'<button class="secondary" data-stop>Pause</button>':m.status!=='done'||session.pending?'<button data-resume aria-label="Analyse recording">Analyse</button>':'';
 if(controlsSignature!==controls){$('#meeting-controls').innerHTML=controls;controlsSignature=controls;}
}

const money=n=>new Intl.NumberFormat('en-US',{style:'currency',currency:'USD',minimumFractionDigits:2,maximumFractionDigits:4}).format(n||0);
const number=n=>new Intl.NumberFormat().format(n||0);
function usageAmount(row){return row.requests>0&&!row.priced_requests?'—':money(row.estimated_usd);}
function usageRows(meetingUsage=null){
 const groups=[
  ['transcription','Transcription'],['retranscription','OpenAI retranscription'],['scribe','Scribe v3 · ElevenLabs'],['suggestions','Live suggestions'],['discussion','Discussion'],
  ['web_search','Web research'],['connection_test','Connection tests'],['assistant','Earlier assistant']
 ];
 return groups.map(([kind,label])=>{
  const row=(meetingUsage||usage).by_kind.find(g=>g.kind===kind);
  if(!row&&(meetingUsage||['assistant','connection_test','scribe','retranscription'].includes(kind)))return '';
  const count=row?.requests||0;
  const requests=number(count)+(count===1?' request':' requests');
  const info=meetingUsage&&row.unreported+row.pending===count?'':['transcription','retranscription','scribe'].includes(kind)?((row?.audio_seconds||0)/60).toLocaleString(undefined,{maximumFractionDigits:1})+' min':
    number(row?.input_tokens)+' in · '+number(row?.output_tokens)+' out';
  const partial=row&&row.priced_requests>0&&row.priced_requests<count;
  return `<div><dt>${label}<span>${requests}${count&&info?' · '+info:''}${partial?' · Partial':''}</span></dt>
   <dd>${row?usageAmount(row):money(0)}</dd></div>`;
 }).join('');
}
function usagePanel(){
 if(!usage)return '<p class="meta">Usage unavailable. <button class="plain" data-refresh-usage>Try again</button></p>';
 const m=usage.month,total=usage.total,unknown=total.unpriced+total.unreported;
 return `<p class="meta usage-period">${esc(new Date(usage.month_start).toLocaleDateString(undefined,{month:'long',year:'numeric'}))} · this phone</p><div class="usage-amount">${usageAmount(m)}<span>${m.unpriced+m.unreported?'Partial estimate':'Estimated spend'} · USD</span></div><dl class="usage-breakdown">${usageRows()}</dl><p class="meta">${usageAmount(total)} tracked since ${esc(new Date(usage.tracking_since).toLocaleDateString())}. Earlier usage and other devices aren’t included.</p>${unknown?`<p class="meta">${number(unknown)} request${unknown===1?' has':'s have'} no price estimate. Check your provider for final charges.</p>`:''}${total.pending?`<p class="meta">${number(total.pending)} request${total.pending===1?'':'s'} pending.</p>`:''}<div class="usage-actions"><button class="plain" data-refresh-usage>Refresh</button><button class="plain" data-open-dashboard="pricing">OpenAI pricing ${icon('external',13)}</button></div><details id="usage-info" class="usage-info"><summary>How usage is counted</summary><p class="meta">Estimates use standard prices checked ${esc(usage.pricing_date)}. Input and output counts are in tokens. Scribe v3 uses an estimated $0.20 per hour before credits. Earlier assistant totals combine older reviews and answers. Web research includes known search fees. Unrecognised models, service tiers and missing billing data stay unpriced.</p></details><div class="account-usage"><h3>Your OpenAI account</h3><div class="actions"><button class="secondary" data-open-dashboard="usage">Account usage ${icon('external',13)}</button><button class="secondary" data-open-dashboard="credits">Credit balance ${icon('external',13)}</button></div></div>`;
}
async function refreshUsage(){const value=await api('usage');usage=value;if(route==='#settings'&&$('#usage-panel')){const open=$('#usage-info')?.open;$('#usage-panel').innerHTML=usagePanel();if(open)$('#usage-info').open=true;}}
const effortLabels={instant:'Instant',medium:'Medium',high:'High',max:'Max',low:'Low'};
function option(value,label,current){
 return `<option value="${esc(value)}"${value===current?' selected':''}>${esc(label)}</option>`;
}
function effortOptions(role,id,preferred){
 const saved=home.assistant;
 const known=saved.models.some(m=>m.id===id);
 const choices=known?['instant','medium','high','max']:[];
 if(id===saved[role+'_model']&&saved[role+'_effort']==='low')choices.unshift('low');
 const selected=choices.includes(preferred)?preferred:choices[0];
 return choices.map(value=>option(value,effortLabels[value],selected)).join('');
}
function modelFields(role,title,mark){
 const saved=home.assistant,id=saved[role+'_model'];
 const models=saved.models.map(m=>option(m.id,m.label,id));
 if(!saved.models.some(m=>m.id===id))models.unshift(option(id,id+' (saved)',id));
 return `<div class="model-row">
  <label for="${role}-model">${icon(mark,16)}${title}<span class="sr"> model</span></label>
  <label for="${role}-effort"><span class="sr">${title} </span>Effort</label>
  <div class="picker"><select id="${role}-model" name="${role}_model" data-model-role="${role}">${models.join('')}</select>${icon('down',17)}</div>
  <div class="picker"><select id="${role}-effort" name="${role}_effort">${effortOptions(role,id,saved[role+'_effort'])}</select>${icon('down',17)}</div>
 </div>`;
}
function syncSettings(form){
 const dirty=[...form.querySelectorAll('select')].some(s=>s.value!==home.assistant[s.name])||
  !!form.elements.api_key.value.trim();
 const test=form.querySelector('[data-test-connection]');
 test.disabled=!home.key_present||dirty||test.getAttribute('aria-busy')==='true';
 const choices=[form.elements.suggestions_effort.value,form.elements.discussion_effort.value];
 const hint=choices.some(v=>v==='high'||v==='max')?'Higher effort can take longer and cost more.':
  choices.includes('medium')?'Medium gives the model more time to reason than Instant.':
  choices.every(v=>v==='low')?'Low keeps your previous setting.':'Instant uses each model’s lowest supported effort.';
 form.querySelector('.effort-hint').textContent=hint;
}
document.addEventListener('change',e=>{
 const field=e.target,form=field.form;
 if(form?.id!=='settings-form')return;
 const role=field.dataset.modelRole;
 if(role){
  const effort=form.elements[role+'_effort'];
  effort.innerHTML=effortOptions(role,field.value,effort.value);
 }
 syncSettings(form);
});
function settingsPage(){return `<section class="model-settings" aria-labelledby="openai-heading">
 <div class="row"><h2 id="openai-heading">OpenAI</h2>
 ${home.key_present?'<span class="key-saved">'+icon('done',15)+' Key saved</span>':''}</div>
 <form id="settings-form">
  <label class="sr" for="api-key">OpenAI API key</label>
  <input id="api-key" name="api_key" type="password" autocomplete="off" spellcheck="false" maxlength="6000" placeholder="${home.key_present?'API key · Leave blank to keep':'Paste your OpenAI API key'}">
  ${modelFields('suggestions','Live suggestions','spark')}
  ${modelFields('discussion','Discussion','talk')}
  <p class="effort-hint" aria-live="polite"></p>
  <div class="audio-model">${icon('wave',16)}Transcription<span>gpt-transcribe</span></div>
  <div class="actions">
   <button type="submit">Save settings</button>
   <button type="button" class="secondary" data-test-connection>Test connection</button>
  </div>
 </form>
 </section>
 ${home.drive?`<section class="panel panel-context usage-section" id="drive-settings" aria-labelledby="drive-heading">${driveSettings(home.drive)}</section>`:''}
 ${librarySettings()}
 <section class="panel panel-context usage-section" aria-labelledby="usage-heading"><h2 id="usage-heading">API usage</h2><div id="usage-panel">${usagePanel()}</div></section>
 <details class="panel panel-history app-info" id="data-info"><summary><h2>Data &amp; app info</h2></summary><div class="data-notes"><p>Projects and recordings are stored on this phone. Optional Drive sync copies project and meeting names, transcripts, suggestions and private assistant conversations into your Google Drive. Audio and attachments are excluded from sync. Disconnecting leaves existing Drive copies in place. Audio and selected context go directly to OpenAI for transcription and replies. Web search sends only the query you review. Sources open in your browser. Manual retranscription sends only the audio you confirm to OpenAI or ElevenLabs. Exports stay local until you choose where to send them.</p><p>Your API keys are encrypted using Android Keystore.</p><p>Files are read on this phone. Google ML Kit may send diagnostic and usage metrics to Google. OCR can misread text; check important numbers in the original. Charts and diagrams aren’t interpreted.</p><p>Up to 150 unique files or chats per project, including meeting files. PDFs support up to 50 MB and 300 pages. Other files support up to 32 MB. Text extraction is limited to 500,000 characters per document. Recordings support up to 300 MB and 6 hours.</p>${home.key_present?'<button class="plain" data-clear-key>Remove API key</button>':''}</div></details><p class="meta app-version">The Quib · ${esc(home.version)}</p>`;}
async function load(){if(loading)return;loading=true;const requestedRoute=location.hash;pauseEvidence();
 if(requestedRoute!==route){
  if(requestedRoute.startsWith('#meeting/'))backToAll=route==='#meetings';
  if(!requestedRoute)historyFilter='';
  if(['Stopping recording…','Pausing…','Analysing recording…','Opening the microphone…'].includes($('#notice span').textContent))notice('');
 }
 for(const d of document.querySelectorAll('dialog[open]'))d.close();
 recovery.reset();clearTimeout(undoTimer);dismissedCard=null;positions.clear();view='all';olderCards=[];olderSegments=[];olderQuestions=[];threadPage=null;changes=[];expandedReplies.clear();feedSignature='';controlsSignature='';
 try{home=await api('home');if(home.share_error)notice(home.share_error,true);route=requestedRoute;NativeHost.route(route);$('#back').hidden=!route;
  let html;
  if(route==='#settings'){try{usage=await api('usage');}catch{usage=null;}html=settingsPage();}else if(route==='#new')html=projectForm();
  else if(route==='#meetings'){allMeetings=await api('meeting_history');html=allMeetingsPage();}
  else if(/^#share\/[0-9a-f]{32}$/.test(route)){incoming=await api('shared_item',{id:route.split('/')[1]});html=sharedPage();}
  else if(/^#(project|edit)\/[0-9a-f]{32}$/.test(route)){project=await api('project',{id:route.split('/')[1]});html=route.startsWith('#edit/')?projectForm(project.project):projectPage();}
  else if(/^#meeting\/[0-9a-f]{32}$/.test(route)){adoptMeeting(await api('meeting',{id:route.split('/')[1]}),true);
   if(session.meeting.status==='draft')view='files';
   html=meetingPage();}
  else{route='';html=homePage();}
  renderBar();$('#main').className=route.startsWith('#meeting/')?'meeting-main':(route.startsWith('#project/')||route==='#meetings')?'project-main':!route?'home-main':'';$('#main').innerHTML=html;$('#main').scrollTop=0;if(route==='#settings')syncSettings($('#settings-form'));setComposer();if(route===openSharedProject&&$('#context-details')){$('#context-details').open=true;openSharedProject='';}if(route.startsWith('#share/'))finishShared();if(route.startsWith('#meeting/')){meetingStatus();renderFeed({follow:true});bindFeed();}
 }catch(e){notice(e.message,true);$('#main').classList.remove('meeting-main');$('#main').innerHTML='<p>The page could not be loaded. <a href="#">Return to projects</a>.</p>';}
 finally{loading=false;if(location.hash!==requestedRoute)queueMicrotask(load);
  else if(route==='#meetings'&&historyFilter.trim()&&allMeetings?.has_more)historyPage(true);}}
let pollAgain=false;
async function poll(){
 if(loading||document.hidden)return;
 if(polling){pollAgain=true;return;}
 polling=true;
 try{if(route.startsWith('#meeting/')){
   const key=route,revision=contextRevision,next=await api('meeting',{id:key.split('/')[1]});
   if(route===key&&!loading&&revision===contextRevision&&!contextWrite&&!driveWrites.has(key)&&!assistantWrites.has(key)){
    refreshMeeting(next);
    await refreshMarkdownPreview(next.files,next.project_files);
    await refreshChangedReply();
    const costs=$('#meeting-sheet[open] #cost-panel');
    if(costs&&Date.now()-Number(costs.dataset.checked||0)>5000)refreshCosts();
   }
  }else if(route.startsWith('#share/')){const current=route,value=await api('shared_item',{id:route.split('/')[1]});if(route===current){const changed=incoming.status!==value.status;incoming=value;if(changed)renderShared();else if($('#shared-progress'))$('#shared-progress').textContent=value.progress||'Preparing…';finishShared();}}
  else if(route.startsWith('#project/')||route==='#meetings'){
   const page=route==='#meetings'?allMeetings:project;
   if(page?.sessions.some(processingMeeting))await historyPage(false);
   if(route.startsWith('#project/')&&page===project){await refreshCodex(page);await refreshProjectMarkdown(page);}
  }
  else if(route==='#settings'){
   await refreshDrive();
   if(route==='#settings'&&(!usage||Date.now()-usage.updated_at>10000))await refreshUsage();
  }else if(!route){
   const next=await api('home');
   if(!route&&!loading&&$('#shared-inbox')){
    const changed=JSON.stringify(home.projects)!==JSON.stringify(next.projects);
    home=next;
    if(changed)$('#main').innerHTML=homePage();
    else{$('#shared-inbox').innerHTML=sharedInbox();$('#active-meetings').innerHTML=activeMeetings();}
   }
  }
 }catch(e){notice(e.message,true);}finally{polling=false;if(pollAgain){pollAgain=false;queueMicrotask(poll);}}}
window.pauseEvidence=()=>{recovery.stop();const audio=$('#source-dialog audio');if(audio){audio.pause();audio.removeAttribute('src');audio.load();}if($('#source-dialog').open)$('#source-dialog').close();};
window.goBack=()=>{
 if($('#source-dialog').open){pauseEvidence();return;}
 const dialog=$('#passages').open?$('#passages'):$('dialog[open]');
 if(dialog){dialog.close();return;}
 if(route.startsWith('#meeting/')&&currentTopic()){
  chooseTopic(null,false).catch(error=>notice(error.message,true));return;
 }

if(route.startsWith('#meeting/')&&session)location.hash=backToAll?'#meetings':'#project/'+session.meeting.project_id;else if(route.startsWith('#edit/'))location.hash='#project/'+project.project.id;else if(route==='#settings'&&history.length>1)history.back();else location.hash='';};
$('#back').onclick=goBack;$('#clear-notice').onclick=()=>notice('');$('#close-source').onclick=pauseEvidence;$('#source-dialog').addEventListener('close',()=>{$('#source-dialog audio')?.pause();});
$('#cancel-start').onclick=()=>$('#start-dialog').close();
document.addEventListener('input',e=>{if(e.target.id==='api-key')syncSettings(e.target.form);if(e.target.id==='question'){drafts.set(route,e.target.value);resizeDraft();}});
document.addEventListener('submit',async e=>{e.preventDefault();const form=e.target,formId=form.getAttribute('id'),button=form.querySelector('button[type="submit"]');if(button?.disabled)return;button&&(button.disabled=true);notice('');
 try{const v=Object.fromEntries(new FormData(form));
  if(formId==='project-form'){const r=await api('project_save',v);location.hash='#project/'+r.id;}
  else if(formId==='shared-project-form'){selectedChats();const id=incoming.id,current=route;const r=await api('project_save',{id:'',title:v.title,brief:''});home=await api('home');await beginShared(r.id,id,current);}
  else if(formId==='listen-form'){
   const prepare=e.submitter?.id==='prepare-meeting';
   $('#start-dialog').close();if(!prepare)notice('Opening the microphone…');
   const args={project_id:project.project.id,title:v.title.trim()};
   if(!v.drive_sync)args.drive_sync=false;
   if(!v.assistant_enabled)args.assistant_enabled=false;
   const r=await api(prepare?'prepare_meeting':'start',args);
   notice('');location.hash='#meeting/'+r.meeting_id;
  }
  else if(formId==='settings-form'){home=await api('settings_save',v);$('#api-key').value='';toast('Settings saved.');await load();}
  else if(formId==='meeting-chat-form')await addMeetingChat(form,v);
  else if(formId==='link-form'){notice('Reading the shared conversation…');const r=await api('chat_link',{project_id:project.project.id,url:v.url});toast(`${r.title||'Conversation'}${r.messages?' · '+r.messages+' messages':''} added.`);if(form.isConnected)await refreshProjectContext('link');}
  else if(formId==='paste-form'){await api('chat_paste',{project_id:project.project.id,text:v.text});toast('Text added.');if(form.isConnected)await refreshProjectContext('text');}
  else if(formId==='ask-form')await askQuestion(v.question);
  else if(formId==='rename-form')await saveName(form,v);
  else if(formId==='intent-form')await saveIntent(form,v);
  else if(formId==='web-form'){
   if(!assistantEnabled()||assistantWrites.has(route)||!v.query.trim())return;
   await api('confirm_web',{id:v.id,query:v.query.trim()});
   if(form.isConnected)$('#meeting-sheet').close();
   await questionChanged(v.id);
  }
 }catch(error){if(formId==='web-form')$('#meeting-sheet').close();if(formId==='link-form'&&$('#paste-details'))$('#paste-details').open=true;notice(error.message,true);}finally{if(button?.isConnected)button.disabled=false;}});
document.addEventListener('click',async e=>{
 const b=e.target.closest('button');
 if(!b||b.disabled||b.type==='submit'&&b.form||b.hasAttribute('data-close'))return;
 if(b.hasAttribute('data-more-meetings'))return historyPage(true);
 if(b.hasAttribute('data-meeting-assistant'))return changeMeetingSwitch('assistant');
 if(b.dataset.drive)return driveAction(b);
 if((!assistantEnabled()||assistantWrites.has(route))&&b.matches('#prompts,[data-retry-question],[data-follow-up],[data-review-web],[data-skip-web],[data-ask],[data-kb=retry]'))return;
 if(b.dataset.kb)return knowledgeClick(b);
 if(b.dataset.context){await changeContext(b.dataset.context);return;}
 if(b.hasAttribute('data-meeting-chat'))return showMeetingChat();
 if(b.hasAttribute('data-chat-mode'))return toggleChatMode(b);
 const meetingAction=b.matches('#prompts,#meeting-menu,[data-menu-back],[data-rename-meeting],[data-meeting-costs],[data-refresh-costs],[data-intent],[data-follow-up],[data-web],[data-review-web],[data-skip-web],[data-web-source],[data-cancel-web],[data-clear-topic],[data-layout],[data-discuss],[data-refs],[data-history],[data-source],[data-card],[data-undo],[data-ask],[data-changes],[data-expand-reply],[data-more-questions],[data-more-cards],[data-more-transcript]');
 if(!meetingAction&&!b.matches('[data-start-prepared],[data-file],[data-new-meeting],[data-share-project],[data-share-discard],[data-choose],[data-stop],[data-resume],[data-retry-question],[data-test-connection],[data-clear-key],[data-open-dashboard],[data-refresh-usage]'))return;
 e.preventDefault();
 if(meetingAction&&!b.matches('[data-discuss],[data-clear-topic],[data-skip-web],[data-web-source],[data-card],[data-undo],[data-changes],[data-more-questions],[data-more-transcript],[data-more-cards],[data-source]')){
  handleMeetingClick(b);return;
 }
 b.disabled=true;
 try{
  if(meetingAction){await handleMeetingClick(b);return;}
  if(b.dataset.shareProject){await beginShared(b.dataset.shareProject);}
  else if(b.hasAttribute('data-share-discard')){await api('shared_discard',{id:incoming.id});location.hash='';}
  else if(b.hasAttribute('data-new-meeting'))startDialog();

  else if(b.dataset.file)await showSource(b.dataset.file,true);
  else if(b.hasAttribute('data-start-prepared')){
   const key=route,m=session.meeting;
   if(contextWrite)await contextWrite;
   if(route!==key||!b.isConnected)return;
   notice('Opening the microphone…');
   await api('start',{meeting_id:m.id,project_id:m.project_id,title:m.title});
   notice('');
   if(route===key){setLayout('all');await poll();}
  }
  else if(b.dataset.choose){
   const importRoute=route,fromMeeting=route.startsWith('#meeting/');
   const args={kind:b.dataset.choose,project_id:fromMeeting?session.meeting.project_id:project.project.id};
   if(fromMeeting)args.meeting_id=session.meeting.id;
   notice(b.dataset.choose==='recording'?'Choose a recording…':'Choose files…');
   const existing=fromMeeting?session.files:project.contexts;
   const known=new Set((existing||[]).map(file=>file.id));
   await finishPicker(importRoute,await api('choose',args),known);
  }
  else if(b.hasAttribute('data-stop')){
   const key=route,m=session.meeting;
   await api('stop',{id:m.id,capture:!!m.capture_active});
   if(route===key&&!loading){toast(m.capture_active?'Stopping recording…':'Pausing…');await poll();}
  }
  else if(b.hasAttribute('data-resume')){
   const key=route;await api('resume',{id:session.meeting.id});
   if(route===key&&!loading){toast('Analysing recording…');await poll();}
  }
  else if(b.dataset.retryQuestion){await api('retry_question',{id:b.dataset.retryQuestion});await questionChanged(b.dataset.retryQuestion);}
  else if(b.hasAttribute('data-test-connection')){b.setAttribute('aria-busy','true');notice('Checking your API connection…');try{const r=await api('test_connection');toast(r.message);}finally{await refreshUsage();}}
  else if(b.dataset.openDashboard){await api('open_dashboard',{target:b.dataset.openDashboard});}
  else if(b.hasAttribute('data-refresh-usage')){await refreshUsage();}
  else if(b.hasAttribute('data-clear-key')){if(confirm('Remove the OpenAI API key from this phone?')){await api('settings_save',{clear_key:true});await load();toast('API key removed.');}}
 }catch(error){if(meetingAction)document.querySelectorAll('.sheet[open]').forEach(d=>d.close());notice(error.message,true);}finally{if(b.isConnected){if(b.hasAttribute('data-test-connection')){b.removeAttribute('aria-busy');syncSettings(b.form);}else b.disabled=false;}}});
window.addEventListener('hashchange',load);document.addEventListener('visibilitychange',()=>{if(document.hidden)pauseEvidence();else poll();});
setInterval(poll,2200);setInterval(()=>{if(route.startsWith('#meeting/')&&session&&!loading)meetingStatus();},1000);
const ready=load();
