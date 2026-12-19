'use strict';
const $=s=>document.querySelector(s),esc=v=>String(v??'').replace(/[&<>"']/g,c=>({'&':'&amp;','<':'&lt;','>':'&gt;','"':'&quot;',"'":'&#39;'}[c]));
const marks={
 timeline:'<path d="M8 6h12M8 12h12M8 18h12M3 6h.5M3 12h.5M3 18h.5" stroke-width="2.2"/>',
 split:'<rect x="3" y="4" width="18" height="16" rx="2"/><path d="M3 12h18"/>',
 back:'<path d="m15.5 5-7 7 7 7" stroke-width="2.35"/>',
 next:'<path d="m9 5 7 7-7 7"/>',up:'<path d="m5 14 7-7 7 7"/>',down:'<path d="m5 9 7 7 7-7"/>',
 expand:'<path d="M8 4H4v4m12-4h4v4M4 16v4h4m8 0h4v-4"/>',
 shrink:'<path d="M4 8h4V4m12 4h-4V4M4 16h4v4m12-4h-4v4"/>',
 wave:'<path d="M2 10v4m4-8v12m4-15v18m4-13v8m4-10v12m4-8v4" stroke-width="2"/>',
 prompt:'<path d="M13 3a9 9 0 0 0-9 9c0 1.6.4 3 1.1 4.3L3 21l5.1-1.8a9 9 0 1 0 4.9-16.2"/><path d="M10 9a2.3 2.3 0 1 1 3 2.2c-.8.4-1 .8-1 1.4m0 2.7h.02"/>',
 book:'<path d="M12 6c-3-2-6-2-10-1v14c4-1 7-1 10 1 3-2 6-2 10-1V5c-4-1-7-1-10 1Zm0 0v14"/>',
 impact:'<path d="m3 17 7-7 4 4 7-8m-6 0h6v6"/>',
 send:'<path d="M12 20V4m-7 7 7-7 7 7" stroke-width="2.3"/>',
 close:'<path d="M6 6l12 12M6 18 18 6"/>',plus:'<path d="M4 12h16M12 4v16" stroke-width="2.1"/>',
 mic:'<rect x="8.5" y="2.5" width="7" height="12.5" rx="3.5"/><path d="M5 11.5a7 7 0 0 0 14 0m-7 7V22"/>',
 upload:'<path d="M4 15v4c0 1 .8 2 2 2h12c1 0 2-1 2-2v-4M12 15V3m-5 5 5-5 5 5"/>',
 edit:'<path d="m5 15 12-12a2.1 2.1 0 0 1 3 3L8 18l-5 2 2-5Zm10-10 3 3"/>',
 clip:'<path d="m20.6 11.2-8.7 8.6a5.8 5.8 0 0 1-8.2-8.2L13 2.8a3.9 3.9 0 0 1 5.6 5.5l-9.1 9a2 2 0 0 1-2.8-2.8L15 6.3"/>',
 file:'<path d="M6 2h8l5 5v13a2 2 0 0 1-2 2H6a2 2 0 0 1-2-2V4a2 2 0 0 1 2-2ZM14 2v6h5M8 12h7m-7 4h5"/>',
 settings:'<circle cx="12" cy="12" r="3"/><path d="m9.6 3 .6-1h3.6l.7 2.1 2 .9 2.2-.9 2.2 2.5-.9 2 .9 2 2 .7v2.4l-2 .7-.9 2 .9 2-2.2 2.3-2.2-.9-2 .8-.7 1.7h-3.6l-.7-1.8-2-.8-2 .9L3 18.3l.9-2-1-2-1.8-.7v-3l2-.7.8-2-.9-2L5.4 4l2 .8 1.8-.7Z" transform="translate(1.2 1.1) scale(.9)"/>',
 play:'<path d="m8 5 11 7-11 7Z" fill="currentColor" stroke-width="1.2"/>',
 spark:'<path d="M10 3c.8 6 2.5 8 8 9-5.5 1-7.2 3-8 9-1-6-2.9-8-8-9 5.1-1 7-3 8-9Z" fill="currentColor" stroke-width="1.2"/><path d="M19 2v6m-3-3h6" stroke-width="2"/>',
}
const icon=(name,size=18)=>'<svg aria-hidden="true" width="'+size+'" height="'+size+'" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.75" stroke-linecap="round" stroke-linejoin="round">'+marks[name]+'</svg>'

const pending=new Map(),drafts=new Map(),transcriptOpen=new Map(),finishedShares=new Set();let seq=0,home=null,usage=null,project=null,session=null,incoming=null,openSharedProject='',route='',loading=false,polling=false,feedSignature='',controlsSignature='',transcriptSignature='',olderCards=[],olderSegments=[];let noticeTimer;
const clock=v=>`${Math.floor(Math.max(0,v||0)/60)}:${String(Math.floor(Math.max(0,v||0)%60)).padStart(2,'0')}`;
const labels={ask:'Ask this',understand:'Understand',relate:'Connection to your work',check:'Possible mismatch',clarify:'Clarify a task',commitment:'Your commitment'};
function notice(message,error=false){clearTimeout(noticeTimer);$('#notice').hidden=!message;$('#notice span').textContent=message;$('#notice').classList.toggle('error',error);}
function toast(message){notice(message);noticeTimer=setTimeout(()=>{if($('#notice span').textContent===message&&!$('#notice').classList.contains('error'))notice('');},3000);}
window.nativeReply=(id,packet)=>{const p=pending.get(id);if(!p)return;pending.delete(id);packet.ok?p.resolve(packet.value):p.reject(new Error(packet.error));};
window.nativeProgress=(_id,message)=>notice(message);
function api(op,values={}){return new Promise((resolve,reject)=>{const id=String(++seq);pending.set(id,{resolve,reject});try{NativeHost.request(id,JSON.stringify({op,...values}));}catch(e){pending.delete(id);reject(e);}});}
function stateText(m){if(m.capture_active)return 'Listening';return ({ready:'Ready to analyse',processing:'Processing',importing:'Preparing audio',starting:'Starting microphone',paused:'Processing paused',done:'Meeting saved',error:'Needs attention',interrupted:'Interrupted'})[m.status]||m.status;}
const date=v=>new Date(v).toLocaleDateString(undefined,{month:'short',day:'numeric'});
function setComposer(){
 const composer=$('#composer');if(!composer)return;
 if(!home?.key_present){composer.innerHTML='<p class="meta">Add your OpenAI API key in <a href="#settings">Settings</a> to ask questions.</p>';return;}
 if($('#ask-form'))return;
 composer.innerHTML=`<div class="quick-asks"><button data-ask="What should I ask next?" aria-label="What should I ask next?">${icon("prompt",15)}Ask next</button><button data-ask="Explain the last point in plain language." aria-label="Explain the last point in plain language">${icon("book",15)}Explain</button><button data-ask="How does the last point affect our project?" aria-label="How does the last point affect our project?">${icon("impact",15)}Impact</button></div><form id="ask-form"><label class="sr" for="question">Ask your assistant</label><textarea id="question" name="question" rows="1" maxlength="2000" placeholder="Ask about this meeting…">${esc(drafts.get(route)||'')}</textarea><button type="submit" aria-label="Send question">${icon("send",19)}</button></form>`;
}
function sharedInbox(){return home.shared?.length?`<section class="panel panel-context"><h2>Shared imports</h2>${home.shared.map(s=>`<a class="meeting-row" href="#share/${s.id}"><strong>${esc(s.title)}</strong><span class="meta">${esc(s.status==='error'?'Needs attention':s.status==='ready'?'Choose a project':s.progress||'Importing…')}</span></a>`).join('')}</section>`:'';}
function renderBar(){
 const projectOpen=route.startsWith('#project/'),meetingOpen=route.startsWith('#meeting/');
 const title=!route?'Projects':projectOpen?project.project.title:meetingOpen?session.meeting.title:route==='#settings'?'Settings':route==='#new'?'New project':route.startsWith('#edit/')?'Project brief':'Shared imports';
 $('#back').innerHTML=icon('back',25);
 $('#bar-content').innerHTML=`${!route?`<img class="q-mark" src="icon.svg" alt="Quib27">`:''}<h1>${esc(title)}</h1>`+
 (!route?`<a class="plain" href="#new" aria-label="New project">${icon('plus')}New</a><a class="tool" href="#settings" aria-label="Settings">${icon('settings',22)}</a>`:
 projectOpen?`<a class="plain" href="#edit/${project.project.id}" aria-label="Edit project brief">${icon('edit',16)}Brief</a>`:
 meetingOpen?'<div id="live-meta"></div><div id="meeting-controls"></div>':'');
}
function homePage(){
 return `<div id="shared-inbox">${sharedInbox()}</div>
 ${home.active.length?`<div class="callout">${home.active.map(m=>`<a href="#meeting/${m.id}">${esc(m.title)}</a> · ${esc(stateText(m))}`).join('<br>')}</div>`:''}
 ${home.projects.length?`<div class="directory">
  <div class="columns"><span>Name</span><span>Calls</span><span>Last call</span></div>
  ${home.projects.map(p=>`<a class="project" href="#project/${p.id}"><strong>${esc(p.title)}</strong><span>${p.meetings||0}</span><span>${p.last_call?date(p.last_call):'—'}</span></a>`).join('')}
 </div>`:'<div class="empty"><p>What are you working on?</p><a href="#new" class="button">Create a project</a></div>'}`;
}
function meetingRow(m){
 const meta=[date(m.created_at),m.status!=='done'?esc(stateText(m)):'',m.duration?clock(m.duration):''].filter(Boolean);
 return `<a href="#meeting/${m.id}" class="history-row meeting-row"><span><strong>${esc(m.title)}</strong><span class="meta">${meta.join(' · ')}</span></span>${icon('next',15)}</a>`;
}
function meetingHistory(){
 return `<h2 class="section-line">Meetings<span>${project.sessions.length}</span></h2>
 ${project.sessions.length?project.sessions.map(meetingRow).join(''):'<p class="empty-history">No meetings yet.</p>'}`;
}
function startDialog(){
 $('#meeting-title').placeholder='Meeting · '+new Date().toLocaleDateString();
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
 return `<div class="page-title"><h1>${busy?'Importing…':'Save to Quib27'}</h1></div><p class="lead">${esc(s.title)}</p>${busy?`<section class="panel panel-context"><p id="shared-progress" role="status">${esc(s.progress||'Preparing…')}</p>${destination?`<p class="meta">${esc(destination.title)}</p>`:''}</section><a href="#" class="button secondary wide">Your projects</a>`:s.status==='cancelled'?'<p class="meta">Shared import removed.</p><a href="#" class="button secondary wide">Your projects</a>':`
 ${archivePicker(s)}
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
async function beginShared(projectId,id=incoming.id,current=route){const value=await api('shared_import',{id,project_id:projectId,choices:selectedChats()});if(route===current&&incoming?.id===id){incoming=value;renderShared();}}
window.checkIncoming=async()=>{const value=await api('home');if(value.share_error)notice(value.share_error,true);};
function projectForm(p={}){return `<form id="project-form"><input type="hidden" name="id" value="${esc(p.id||'')}"><div class="field"><label for="project-title">Project name</label><input id="project-title" name="title" maxlength="160" required value="${esc(p.title||'')}" placeholder="For example, TVS"></div><div class="field"><label for="project-brief">Your role and goals</label><textarea id="project-brief" name="brief" maxlength="10000" rows="8" placeholder="My name is… I’m working on… During meetings I want help understanding…">${esc(p.brief||'')}</textarea></div><button class="wide" type="submit">Save project</button></form>`;}
const routineOcrNote='OCR text can contain errors. Charts and diagrams are not interpreted; verify numbers against the PDF.';
function contextFile(c){
 let d={};try{d=JSON.parse(c.detail);}catch{}
 const pdf=c.kind==='pdf',text=d.format==='text'||d.import_method==='paste',meta=pdf?(d.pages?`${d.pages} page${d.pages===1?'':'s'}`:'PDF'):text?'Text':d.messages?`${d.messages} messages`:'Conversation';
 const warning=d.warning&&d.warning!==routineOcrNote?`<p class="source-alert">${esc(d.warning)}</p>`:'';
 return `<div class="source-row"><span class="file-kind" aria-hidden="true">${pdf?'PDF':text?'TXT':'CHAT'}</span><div class="file-info"><strong>${esc(c.title)}</strong><span class="meta">${d.format?.startsWith('claude-')?'Claude · ':''}${esc(meta)}</span>${warning}</div></div>`;
}
async function refreshProjectContext(clear=''){
 const current=route,url=$('#chat-link')?.value||'',text=$('#chat-paste')?.value||'',open=$('#paste-details')?.open;
 await load();if(route!==current||!$('#context-details'))return;
 $('#context-details').open=true;$('#chat-link').value=clear==='link'?'':url;$('#chat-paste').value=clear==='text'?'':text;$('#paste-details').open=!!open;
}
function projectPage(){
 const count=project.contexts.length;
 return `<div class="start-actions">
 <button data-new-meeting>${icon('mic')}Start listening</button>
 <button class="secondary" data-choose="recording" aria-label="Import a recording">${icon('upload',17)}Import</button></div>
 <details id="context-details"><summary>${icon('clip',17)}Project context<span>${count} file${count===1?'':'s'}</span>${icon('next',14)}</summary><div class="context-content">${project.contexts.length?project.contexts.map(contextFile).join(''):'<p class="meta empty-context">No files yet.</p>'}<div class="actions"><button class="secondary" data-choose="pdf">Attach PDFs</button><button class="secondary" data-choose="conversation">Text / chat files</button></div><p class="meta">For a Claude export, choose the ZIP or conversations.json in Text / chat files.</p><details class="paste-notes" id="paste-details"><summary>Paste text</summary><form id="paste-form"><div class="field"><label class="sr" for="chat-paste">Text</label><textarea id="chat-paste" name="text" maxlength="1000000" required placeholder="Paste notes, a transcript or a conversation…"></textarea></div><button class="secondary wide" type="submit">Add text</button></form></details><form id="link-form"><div class="field"><label for="chat-link">ChatGPT or Claude share link</label><input id="chat-link" name="url" type="url" placeholder="Paste a public share link…" maxlength="2000" required></div><button class="secondary wide" type="submit">Add conversation</button></form></div></details>
 <section id="meeting-history" aria-label="Meetings">${meetingHistory()}</section>`;
}

function citations(list){if(!list?.length)return '';return `<details class="citations"><summary>Supporting passages (${list.length})</summary>${list.map(c=>`<blockquote>${esc(c.quote)}<button class="plain" data-source="${esc(c.id)}">${c.id.startsWith('seg_')?'Read or play recording passage':'View project passage'}</button></blockquote>`).join('')}</details>`;}
function card(c){const status=c.status==='resolved'?'Resolved':c.human_confirmed?'Confirmed by you':c.kind==='commitment'?(c.stage==='agreement'?'Apparent agreement · review':'Request · awaiting agreement'):'AI suggestion';return `<article class="hint ${c.status==='resolved'?'resolved':''}" data-feed-id="${c.id}"><span class="badge">${icon("spark",14)}${labels[c.kind]||esc(c.kind)}</span><span class="meta"> · ${status}</span><h3>${esc(c.title)}</h3><p>${esc(c.text)}</p>${c.owner||c.due?`<p class="meta">${esc([c.owner&&'Owner: '+c.owner,c.due&&'Due: '+c.due].filter(Boolean).join(' · '))}</p>`:''}${citations(c.citations)}<div class="hint-actions">${c.kind==='commitment'&&!c.human_confirmed&&c.status==='open'?`<button class="plain" data-card="${c.id}" data-action="confirm">Confirm my commitment</button>`:''}<button class="plain" data-card="${c.id}" data-action="dismiss">Dismiss</button></div></article>`;}
function question(q){return `<div class="chat user" data-feed-id="${q.id}"><p>${esc(q.question)}</p></div><article class="chat" data-feed-id="answer-${q.id}"><span class="badge"><img src="icon.svg" alt="" width="20" height="20"> Quib27</span>${q.status==='done'?`<span class="answer-time" aria-label="Through ${clock(q.elapsed)}">${icon("wave",14)}${clock(q.elapsed).padStart(5,"0")}</span><p class="answer-text">${esc(q.answer)}</p>${citations(q.citations)}`:q.status==='error'?`<p class="inline-error">${esc(q.error)}</p><button class="plain" data-retry-question="${q.id}">Retry question</button>`:`<p class="muted">${q.status==='thinking'?'Thinking…':'Your question is queued…'}</p>`}</article>`;}
function feed(){
 const cards=[...session.cards,...olderCards].filter(c=>c.status!=='dismissed');
 const current=cards.filter(c=>c.status!=='resolved').slice().sort((a,b)=>b.updated_at-a.updated_at).slice(0,5);
 const currentIds=new Set(current.map(c=>c.id));
 const items=[...(mixed()?spoken().map(s=>({time:s.captured_at||session.meeting.created_at+s.end*1000,html:segmentItem(s,true)})):[]),...current.map(c=>({time:c.updated_at,html:card(c)})),...session.questions.map(q=>({time:q.created_at,html:question(q)}))].sort((a,b)=>a.time-b.time);
 const empty=`<div class="empty"><p>${session.meeting.capture_active?'Listening along. Ask a question any time.':session.meeting.status==='ready'?'Your recording is ready to analyse.':'Ask about this meeting.'}</p></div>`;
 const earlier=cards.filter(c=>!currentIds.has(c.id));
 return `${mixed()?earlierButton():""}${items.length?items.map(i=>i.html).join(''):empty}${earlier.length?`<details id="earlier-notes"><summary>Earlier notes and resolved questions (${earlier.length})</summary>${earlier.map(card).join('')}</details>`:''}${session.card_total>cards.length?'<button class="plain" data-more-cards>Load earlier notes</button>':''}`;
}
function transcriptParts(){const all=new Map();for(const s of [...olderSegments,...session.segments])all.set(s.id,s);return [...all.values()].sort((a,b)=>a.ordinal-b.ordinal);}
const layouts=new Map();
const layout=()=>layouts.get(route)||'split';
const mixed=()=>layout()==='all';
function segmentItem(s,combined=false){
 const stamp=clock(s.start).padStart(5,'0');
 return `<div class="transcript" data-segment-id="${esc(s.id)}" ${combined?`data-feed-id="${esc(s.id)}"`:''}><strong aria-label="${esc(s.locator)}">${stamp}</strong><span>${esc(s.text||(s.transcribed?'No speech transcribed.':'Awaiting transcription…'))}</span></div>`;
}
function spoken(){
 return transcriptParts().filter(s=>!(s.transcribed&&!s.text&&s.end-s.start<.1));
}
function earlierButton(){
 const first=transcriptParts()[0];
 return first?.ordinal>1?`<button class="plain" data-more-transcript="${first.ordinal}">Load earlier transcript</button>`:'';
}
function transcript(){
 const visible=spoken();
 return earlierButton()+(visible.length?visible.map(s=>segmentItem(s)).join(''):`<p class="meta">${session.meeting.capture_active?'Waiting for the first words…':session.transcription_pending?'Waiting for transcription…':'No speech transcribed.'}</p>`);
}
function meetingPage(){
 return `<div id="meeting-error"></div><div id="view-tools"></div>
 <section id="transcript-details" aria-label="Transcript"><div id="transcript-body" tabindex="0" aria-label="Meeting transcript"></div></section>
 <section class="assistant-workspace" aria-label="Assistant"><div id="assistant-feed" tabindex="0" aria-label="Assistant conversation"></div><div id="composer"></div></section>`;
}
function viewTools(){
 const mode=layout(),open=transcriptOpen.get(route)!==false,split=mode==='split';
 const control=(name,label,mark)=>`<button class="tool" data-layout="${name}" aria-label="${label}">${icon(mark,17)}</button>`;
 $('#view-tools').innerHTML=split?
 `<button id="toggle-transcript" data-toggle-transcript aria-expanded="${open}" aria-controls="transcript-body">${icon('wave',17)}Transcript<span id="transcript-meta"></span></button>
 ${control('all','Combined timeline','timeline')}${control('transcript','Expand transcript','expand')}
 <button class="tool" aria-label="${open?'Collapse':'Show'} transcript" data-toggle-transcript>${icon(open?'up':'down')}</button>`:
 `<div class="filters" role="group" aria-label="Meeting view">${['all','transcript','assistant'].map(k=>`<button data-layout="${k}" aria-pressed="${mode===k}">${k==='all'?icon('wave',16):''}${k[0].toUpperCase()+k.slice(1)}</button>`).join('')}</div>${control('split','Split view','split')}`;
 $('#main').dataset.view=mode;
 $('#transcript-details').hidden=mode!=='transcript'&&!(split&&open);
 $('#assistant-feed').hidden=mode==='transcript';
 $('#assistant-feed').setAttribute('aria-label',mixed()?'Transcript and assistant':'Assistant conversation');
}
function setLayout(mode){
 if(!['all','split','transcript','assistant'].includes(mode))return;
 layouts.set(route,mode);
 if(mode==='split')transcriptOpen.set(route,true);
 viewTools();renderTranscript(true);renderFeed(true);
}
function feedState(){
 return JSON.stringify([session.cards,session.questions,session.meeting.capture_active,session.meeting.status]);
}

function scrollAnchor(el,selector){const edge=el.getBoundingClientRect().top;const item=[...el.querySelectorAll(selector)].find(n=>n.getBoundingClientRect().bottom>edge);return item?{id:item.dataset.segmentId||item.dataset.feedId,top:item.getBoundingClientRect().top}:null;}
function restoreAnchor(el,anchor,selector){if(!anchor)return;const item=[...el.querySelectorAll(selector)].find(n=>(n.dataset.segmentId||n.dataset.feedId)===anchor.id);if(item)el.scrollTop+=item.getBoundingClientRect().top-anchor.top;}
function renderTranscript(initial=false,keepPosition=false){
 const body=$('#transcript-body');if(!body)return;
 const meta=$('#transcript-meta');if(meta)meta.textContent=session.transcription_pending?session.transcription_pending+' pending':transcriptOpen.get(route)===false?clock(session.transcribed_through):'';
 const signature=JSON.stringify(transcriptParts());if(!initial&&signature===transcriptSignature)return;
 const follow=!keepPosition&&(initial||body.scrollHeight-body.scrollTop-body.clientHeight<48),anchor=scrollAnchor(body,'[data-segment-id]');
 transcriptSignature=signature;
 if(mixed()){if(!initial)renderFeed(false,keepPosition);return;}
 body.innerHTML=transcript();
 if(follow)body.scrollTop=body.scrollHeight;else restoreAnchor(body,anchor,'[data-segment-id]');
}
function renderFeed(initial=false,keepPosition=false){const el=$('#assistant-feed');if(!el)return;const follow=initial||!keepPosition&&el.scrollHeight-el.scrollTop-el.clientHeight<90,anchor=scrollAnchor(el,'[data-feed-id]');
 const open=[...el.querySelectorAll('details[open]')].map(d=>d.closest('[data-feed-id]')?.dataset.feedId||d.id);
 el.innerHTML=feed();for(const d of el.querySelectorAll('details'))if(open.includes(d.closest('[data-feed-id]')?.dataset.feedId||d.id))d.open=true;
 if(follow)el.scrollTop=el.scrollHeight;else restoreAnchor(el,anchor,'[data-feed-id]');
}
function meetingStatus(){
 if(!session||!$('#live-meta')||!$('#meeting-error'))return;
 const m=session.meeting;
 if(!m.capture_active&&['done','paused','error','interrupted'].includes(m.status)&&['Finishing up…','Analysing recording…'].includes($('#notice span').textContent))notice('');
 const duration=m.capture_active?Math.max(m.duration,(Date.now()-m.created_at)/1000):m.duration;
 $('#live-meta').innerHTML=`<span class="sr">${esc(stateText(m))}</span>${m.capture_active?'<span class="live-dot"></span>':''}${clock(duration).padStart(5,'0')}`;
 $('#meeting-error').innerHTML=`${!m.capture_active&&!['ready','done'].includes(m.status)?`<p>${esc(stateText(m))}</p>`:''}${m.capture_error?`<p class="inline-error">Microphone: ${esc(m.capture_error)}</p>`:''}${m.capture_note?`<p class="source-note">${esc(m.capture_note)}</p>`:''}${m.error?`<p class="inline-error">${esc(m.error)}</p>`:''}`;
 const controls=m.capture_active?'<button class="danger" data-stop>Stop</button>':['processing','importing','starting'].includes(m.status)?'<button class="secondary" data-stop>Pause</button>':m.status!=='done'||session.pending?'<button data-resume aria-label="Analyse recording">Analyse</button>':'';
 if(controlsSignature!==controls){$('#meeting-controls').innerHTML=controls;controlsSignature=controls;}
}

const money=n=>new Intl.NumberFormat('en-US',{style:'currency',currency:'USD',minimumFractionDigits:2,maximumFractionDigits:4}).format(n||0);
const number=n=>new Intl.NumberFormat().format(n||0);
function usageAmount(row){return row.requests>0&&!row.priced_requests?'—':money(row.estimated_usd);}
function usagePanel(){
 if(!usage)return '<p class="meta">Usage unavailable. <button class="plain" data-refresh-usage>Try again</button></p>';
 const m=usage.month,total=usage.total,group=kind=>usage.by_kind.find(g=>g.kind===kind)||{requests:0,priced_requests:0,estimated_usd:0,input_tokens:0,output_tokens:0,audio_seconds:0};
 const assistant=group('assistant'),test=group('connection_test'),audio=group('transcription'),unknown=total.unpriced+total.unreported;
 return `<p class="meta usage-period">${esc(new Date(usage.month_start).toLocaleDateString(undefined,{month:'long',year:'numeric'}))} · this phone</p><div class="usage-amount">${usageAmount(m)}<span>${m.unpriced+m.unreported?'Partial estimate':'Estimated spend'} · USD</span></div><dl class="usage-breakdown"><div><dt>Assistant<span>${number(m.input_tokens)} input · ${number(m.output_tokens)} output tokens</span></dt><dd>${usageAmount({requests:assistant.requests+test.requests,priced_requests:assistant.priced_requests+test.priced_requests,estimated_usd:assistant.estimated_usd+test.estimated_usd})}</dd></div><div><dt>Transcription<span>${(audio.audio_seconds/60).toLocaleString(undefined,{maximumFractionDigits:1})} min · ${number(audio.requests)} requests</span></dt><dd>${usageAmount(audio)}</dd></div></dl><p class="meta">${usageAmount(total)} tracked since ${esc(new Date(usage.tracking_since).toLocaleDateString())}. Earlier usage and other devices aren’t included.</p>${unknown?`<p class="meta">${number(unknown)} request${unknown===1?' has':'s have'} no price estimate. Check OpenAI for final charges.</p>`:''}${total.pending?`<p class="meta">${number(total.pending)} request${total.pending===1?'':'s'} pending.</p>`:''}<div class="usage-actions"><button class="plain" data-refresh-usage>Refresh</button><button class="plain" data-open-dashboard="pricing">OpenAI pricing ↗</button></div><details id="usage-info" class="usage-info"><summary>How usage is counted</summary><p class="meta">Estimates use standard prices checked ${esc(usage.pricing_date)}. Connection tests are included. Unrecognised models, service tiers and missing billing data stay unpriced.</p></details><div class="account-usage"><h3>Your OpenAI account</h3><div class="actions"><button class="secondary" data-open-dashboard="usage">Account usage ↗</button><button class="secondary" data-open-dashboard="credits">Credit balance ↗</button></div></div>`;
}
async function refreshUsage(){const value=await api('usage');usage=value;if(route==='#settings'&&$('#usage-panel')){const open=$('#usage-info')?.open;$('#usage-panel').innerHTML=usagePanel();if(open)$('#usage-info').open=true;}}
function settingsPage(){return `<section class="panel panel-record" aria-labelledby="openai-heading"><h2 id="openai-heading">OpenAI</h2><form id="settings-form"><div class="field"><label for="api-key">API key</label><input id="api-key" name="api_key" type="password" autocomplete="off" spellcheck="false" maxlength="6000" placeholder="${home.key_present?'Saved · leave blank to keep':'Paste your OpenAI API key'}"></div><div class="field"><label for="model">Assistant model</label><input id="model" name="model" value="${esc(home.model)}" maxlength="100" required autocapitalize="off" spellcheck="false"></div><button class="wide" type="submit">Save settings</button></form><button class="secondary wide" data-test-connection ${home.key_present?'':'disabled'}>Test connection</button></section>
 <section class="panel panel-context usage-section" aria-labelledby="usage-heading"><h2 id="usage-heading">API usage</h2><div id="usage-panel">${usagePanel()}</div></section>
 <details class="panel panel-history app-info" id="data-info"><summary><h2>Data &amp; app info</h2></summary><div class="data-notes"><p>Projects and recordings stay on this phone. Audio and selected context go directly to OpenAI for transcription and replies. API calls use your OpenAI account.</p><p>Your API key is encrypted using Android Keystore.</p><p>PDFs are read on this phone. Google ML Kit may send diagnostic and usage metrics to Google. OCR can misread text; check important numbers in the original. Charts and diagrams aren’t interpreted.</p><p>Import limits: PDFs 50 MB / 300 pages; recordings 300 MB / 6 hours; conversation files 32 MB.</p>${home.key_present?'<button class="plain" data-clear-key>Remove API key</button>':''}</div></details><p class="meta app-version">quib27 · ${esc(home.version)}</p>`;}
async function load(){if(loading)return;loading=true;const requestedRoute=location.hash;pauseEvidence();$('#start-dialog').close();olderCards=[];olderSegments=[];feedSignature='';controlsSignature='';transcriptSignature='';
 try{home=await api('home');if(home.share_error)notice(home.share_error,true);route=requestedRoute;NativeHost.route(route);$('#back').hidden=!route;
  let html;
  if(route==='#settings'){try{usage=await api('usage');}catch{usage=null;}html=settingsPage();}else if(route==='#new')html=projectForm();
  else if(/^#share\/[0-9a-f]{32}$/.test(route)){incoming=await api('shared_item',{id:route.split('/')[1]});html=sharedPage();}
  else if(/^#(project|edit)\/[0-9a-f]{32}$/.test(route)){project=await api('project',{id:route.split('/')[1]});html=route.startsWith('#edit/')?projectForm(project.project):projectPage();}
  else if(/^#meeting\/[0-9a-f]{32}$/.test(route)){session=await api('meeting',{id:route.split('/')[1]});html=meetingPage();}
  else{route='';html=homePage();}
  renderBar();$('#main').className=route.startsWith('#meeting/')?'meeting-main':route.startsWith('#project/')?'project-main':!route?'home-main':'';$('#main').innerHTML=html;$('#main').scrollTop=0;setComposer();if(route===openSharedProject&&$('#context-details')){$('#context-details').open=true;openSharedProject='';}if(route.startsWith('#share/'))finishShared();if(route.startsWith('#meeting/')){viewTools();meetingStatus();renderTranscript(true);renderFeed(true);feedSignature=feedState();}
 }catch(e){notice(e.message,true);$('#main').classList.remove('meeting-main');$('#main').innerHTML='<p>The page could not be loaded. <a href="#">Return to projects</a>.</p>';}
 finally{loading=false;if(location.hash!==requestedRoute)queueMicrotask(load);}}
async function poll(){if(loading||polling||document.hidden)return;polling=true;
 try{if(route.startsWith('#meeting/')){
   const id=route.split('/')[1],next=await api('meeting',{id});if(route!=='#meeting/'+id)return;session=next;meetingStatus();
   const signature=feedState();if(signature!==feedSignature){renderFeed();feedSignature=signature;}
   renderTranscript();
  }else if(route.startsWith('#share/')){const current=route,value=await api('shared_item',{id:route.split('/')[1]});if(route===current){const changed=incoming.status!==value.status;incoming=value;if(changed)renderShared();else if($('#shared-progress'))$('#shared-progress').textContent=value.progress||'Preparing…';finishShared();}}
  else if(route==='#settings'&&(!usage||Date.now()-usage.updated_at>10000)){await refreshUsage();}else if(!route){home=await api('home');if($('#shared-inbox'))$('#shared-inbox').innerHTML=sharedInbox();}
 }catch(e){notice(e.message,true);}finally{polling=false;}}
window.pauseEvidence=()=>{const audio=$('#source-dialog audio');if(audio){audio.pause();audio.removeAttribute('src');audio.load();}if($('#source-dialog').open)$('#source-dialog').close();};
window.goBack=()=>{const dialog=$('dialog[open]');if(dialog&&dialog.id!=='source-dialog'){dialog.close();return;}if($('#source-dialog').open){pauseEvidence();return;}if(route.startsWith('#meeting/')&&session)location.hash='#project/'+session.meeting.project_id;else if(route.startsWith('#edit/'))location.hash='#project/'+project.project.id;else if(route==='#settings'&&history.length>1)history.back();else location.hash='';};
$('#back').onclick=goBack;$('#clear-notice').onclick=()=>notice('');$('#close-source').onclick=pauseEvidence;$('#source-dialog').addEventListener('close',()=>{$('#source-dialog audio')?.pause();});
$('#cancel-start').onclick=()=>$('#start-dialog').close();
$('#start-dialog').addEventListener('close',()=>$('#listen-form').reset());
document.addEventListener('input',e=>{if(e.target.id==='question')drafts.set(route,e.target.value);});
document.addEventListener('submit',async e=>{e.preventDefault();const form=e.target,formId=form.getAttribute('id'),button=form.querySelector('button[type="submit"]');if(button?.disabled)return;button&&(button.disabled=true);notice('');
 try{const v=Object.fromEntries(new FormData(form));
  if(formId==='project-form'){const r=await api('project_save',v);location.hash='#project/'+r.id;}
  else if(formId==='shared-project-form'){selectedChats();const id=incoming.id,current=route;const r=await api('project_save',{id:'',title:v.title,brief:''});home=await api('home');await beginShared(r.id,id,current);}
  else if(formId==='listen-form'){$('#start-dialog').close();notice('Opening the microphone…');const r=await api('start',{project_id:project.project.id,title:v.title.trim()||'Meeting · '+new Date().toLocaleDateString()});notice('');location.hash='#meeting/'+r.meeting_id;}
  else if(formId==='settings-form'){home=await api('settings_save',v);$('#api-key').value='';toast('Settings saved.');await load();}
  else if(formId==='link-form'){notice('Reading the shared conversation…');const r=await api('chat_link',{project_id:project.project.id,url:v.url});toast(`${r.title||'Conversation'}${r.messages?' · '+r.messages+' messages':''} added.`);if(form.isConnected)await refreshProjectContext('link');}
  else if(formId==='paste-form'){await api('chat_paste',{project_id:project.project.id,text:v.text});toast('Text added.');if(form.isConnected)await refreshProjectContext('text');}
  else if(formId==='ask-form'){if(!v.question.trim())return;if(layout()==='transcript')setLayout('split');const askedRoute=route;await api('ask',{meeting_id:session.meeting.id,question:v.question});drafts.delete(askedRoute);if(route===askedRoute){$('#question').value='';await poll();if($('#assistant-feed'))$('#assistant-feed').scrollTop=$('#assistant-feed').scrollHeight;}}
 }catch(error){if(formId==='link-form'&&$('#paste-details'))$('#paste-details').open=true;notice(error.message,true);}finally{if(button?.isConnected)button.disabled=false;}});
document.addEventListener('click',async e=>{const b=e.target.closest('[data-new-meeting],[data-layout],[data-share-project],[data-share-discard],[data-choose],[data-source],[data-card],[data-stop],[data-resume],[data-ask],[data-retry-question],[data-test-connection],[data-clear-key],[data-more-transcript],[data-more-cards],[data-toggle-transcript],[data-open-dashboard],[data-refresh-usage]');if(!b||b.disabled)return;e.preventDefault();b.disabled=true;
 try{
  if(b.dataset.shareProject){await beginShared(b.dataset.shareProject);}
  else if(b.hasAttribute('data-share-discard')){await api('shared_discard',{id:incoming.id});location.hash='';}
  else if(b.hasAttribute('data-new-meeting'))startDialog();
  else if(b.dataset.layout)setLayout(b.dataset.layout);
  else if(b.hasAttribute('data-toggle-transcript')){
   transcriptOpen.set(route,transcriptOpen.get(route)===false);
   viewTools();renderTranscript(true);
  }
  else if(b.dataset.choose){const importRoute=route;notice(b.dataset.choose==='recording'?'Choose a recording…':'Choose files…');const r=await api('choose',{kind:b.dataset.choose,project_id:project.project.id});
   if(r.cancelled)notice('');else {const added=r.added||((r.source_id||r.meeting_id)?[r]:[]),errors=r.errors||[];
    if(r.archives?.length){
     if(route===importRoute)location.hash='#share/'+r.archives[0];
     const pending=r.archives.length>1?'Other exports are in Shared imports.':'Choose a Claude conversation.';
     notice([added.length?'Added '+added.length+' files.':'',pending,...errors.map(e=>e.name+': '+e.message)].filter(Boolean).join(' '),!!errors.length);
     return;
    }
    if(route===importRoute){if(r.meeting_id)location.hash='#meeting/'+r.meeting_id;else if(added.length)await refreshProjectContext();}
    if(errors.length)notice(`${added.length?`Added ${added.length} of ${r.selected} files. `:''}${errors.map(e=>`${e.name}: ${e.message}`).join('\n')}`,true);else toast(added.length===1?'Added.':`Added ${added.length} files.`);
   }}
  else if(b.dataset.source){const s=await api('source',{id:b.dataset.source});pauseEvidence();$('#source-content').innerHTML=`<h2>${esc(s.source_title||'Recording passage')}</h2><p class="meta">${esc(s.locator)} · ${s.role==='assistant'?'Earlier AI response · unverified':s.meeting_id?'Transcript':esc(s.role)}</p>${s.audio_url?`<audio controls preload="none" src="${esc(s.audio_url)}"></audio>`:''}<div class="evidence-text">${esc(s.text)}</div>`;$('#source-dialog').showModal();}
  else if(b.hasAttribute('data-stop')){await api('stop');notice('Finishing up…');await poll();}
  else if(b.hasAttribute('data-resume')){await api('resume',{id:session.meeting.id});notice('Analysing recording…');await poll();}
  else if(b.dataset.card){await api('card_action',{id:b.dataset.card,action:b.dataset.action});await poll();}
  else if(b.dataset.ask){$('#question').value=b.dataset.ask;drafts.set(route,b.dataset.ask);$('#ask-form').requestSubmit();}
  else if(b.dataset.retryQuestion){await api('retry_question',{id:b.dataset.retryQuestion});await poll();}
  else if(b.hasAttribute('data-test-connection')){notice('Checking your API connection…');try{const r=await api('test_connection');toast(r.message);}finally{await refreshUsage();}}
  else if(b.dataset.openDashboard){await api('open_dashboard',{target:b.dataset.openDashboard});}
  else if(b.hasAttribute('data-refresh-usage')){await refreshUsage();}
  else if(b.hasAttribute('data-clear-key')){if(confirm('Remove the OpenAI API key from this phone?')){await api('settings_save',{model:home.model,clear_key:true});await load();toast('API key removed.');}}
  else if(b.hasAttribute('data-more-transcript')){const list=await api('older_transcript',{meeting_id:session.meeting.id,before:Number(b.dataset.moreTranscript)});olderSegments.push(...list);renderTranscript(false,true);}
  else if(b.hasAttribute('data-more-cards')){const list=await api('older_cards',{meeting_id:session.meeting.id,offset:session.cards.length+olderCards.length});olderCards.push(...list);renderFeed();}
 }catch(error){notice(error.message,true);}finally{if(b.isConnected)b.disabled=false;}});
window.addEventListener('hashchange',load);document.addEventListener('visibilitychange',()=>{if(document.hidden)pauseEvidence();else poll();});
setInterval(poll,2200);setInterval(()=>{if(route.startsWith('#meeting/')&&session&&!loading)meetingStatus();},1000);load();
