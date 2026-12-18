'use strict';
const $=s=>document.querySelector(s),esc=v=>String(v??'').replace(/[&<>"']/g,c=>({'&':'&amp;','<':'&lt;','>':'&gt;','"':'&quot;',"'":'&#39;'}[c]));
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
 composer.innerHTML=`<div class="quick-asks"><button data-ask="What should I ask next?" aria-label="What should I ask next?">Ask next</button><button data-ask="Explain the last point in plain language." aria-label="Explain the last point in plain language">Explain</button><button data-ask="How does the last point affect our project?" aria-label="How does the last point affect our project?">Impact</button></div><form id="ask-form"><label class="sr" for="question">Ask your assistant</label><textarea id="question" name="question" rows="1" maxlength="2000" placeholder="Ask your assistant…">${esc(drafts.get(route)||'')}</textarea><button type="submit">Ask</button></form>`;
}
function sharedInbox(){return capture.pendingLink()+(home.shared?.length?`<section class="panel panel-context"><h2>Shared imports</h2>${home.shared.map(s=>`<a class="meeting-row" href="#share/${s.id}"><strong>${esc(s.title)}</strong><span class="meta">${esc(s.status==='error'?'Needs attention':s.status==='ready'?'Choose a project':s.progress||'Importing…')}</span></a>`).join('')}</section>`:'');}
function homePage(){return `<div class="row page-title"><h1>Your projects</h1><a href="#new" class="button secondary">New project</a></div><div id="shared-inbox">${sharedInbox()}</div>${home.active.length?`<div class="callout">${home.active.map(m=>`<a href="#meeting/${m.id}">${esc(m.title)}</a> · ${esc(stateText(m))}`).join('<br>')}</div>`:''}${home.projects.length?`<div class="project-list">${home.projects.map(p=>`<a class="project" href="#project/${p.id}"><strong>${esc(p.title)}</strong><span class="meta">${p.meetings} meeting${p.meetings===1?'':'s'}</span>${p.brief?`<p class="lead">${esc(p.brief.slice(0,160))}${p.brief.length>160?'…':''}</p>`:''}</a>`).join('')}</div>`:`<div class="empty panel panel-record"><p>What are you working on?</p><a href="#new" class="button">Create a project</a></div>`}`;}
function sharedPage(){
 const s=incoming,busy=['importing','preparing'].includes(s.status),destination=home.projects.find(p=>p.id===s.project_id);
 if(s.status==='done')return `<div class="page-title"><h1>Imported</h1></div><section class="panel panel-context">${(s.added||[]).map(a=>`<p>${esc(a.title)}${a.messages?` · ${a.messages} messages`:''}</p>`).join('')}</section><a class="button wide" href="#project/${s.project_id}">Open project</a>`;
 return `<div class="page-title"><h1>${busy?'Importing…':'Save to Quib27'}</h1></div><p class="lead">${esc(s.title)}</p>${busy?`<section class="panel panel-context"><p id="shared-progress" role="status">${esc(s.progress||'Preparing…')}</p>${destination?`<p class="meta">${esc(destination.title)}</p>`:''}</section><a href="#" class="button secondary wide">Your projects</a>`:s.status==='cancelled'?'<p class="meta">Shared import removed.</p><a href="#" class="button secondary wide">Your projects</a>':`
 ${s.error?`<section class="panel panel-history"><p class="inline-error">${esc(s.error)}</p>${destination&&!s.invalid?`<button class="wide" data-share-project="${destination.id}">Retry import</button>`:''}</section>`:''}
 ${s.invalid||s.status==='error'&&destination?'':`<section class="panel panel-record"><h2>Add to a project</h2>${home.projects.map(p=>`<button class="secondary wide share-project-choice" data-share-project="${p.id}">${esc(p.title)}</button>`).join('')}${home.projects.length?'<details><summary>New project</summary>':''}<form id="shared-project-form"><div class="field"><label for="shared-project-title">Project name</label><input id="shared-project-title" name="title" maxlength="160" required placeholder="Name your project"></div><button class="wide" type="submit">Create project &amp; import</button></form>${home.projects.length?'</details>':''}</section>`}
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
async function beginShared(projectId,id=incoming.id,current=route){const value=await api('shared_import',{id,project_id:projectId});if(route===current&&incoming?.id===id){incoming=value;renderShared();}}
window.checkIncoming=async()=>{const value=await api('home');if(value.share_error)notice(value.share_error,true);};
function projectForm(p={}){return `<h1>${p.id?'Edit project':'New project'}</h1><form id="project-form"><input type="hidden" name="id" value="${esc(p.id||'')}"><div class="field"><label for="project-title">Project name</label><input id="project-title" name="title" maxlength="160" required value="${esc(p.title||'')}" placeholder="For example, TVS"></div><div class="field"><label for="project-brief">Your role and goals</label><textarea id="project-brief" name="brief" maxlength="10000" rows="8" placeholder="My name is… I’m working on… During meetings I want help understanding…">${esc(p.brief||'')}</textarea></div><button class="wide" type="submit">Save project</button></form>`;}
const routineOcrNote='OCR text can contain errors. Charts and diagrams are not interpreted; verify numbers against the PDF.';
function contextFile(c){
 if(c.kind==='codex')return capture.row(c);
 let d={};try{d=JSON.parse(c.detail);}catch{}
 const pdf=c.kind==='pdf',text=d.format==='text'||d.import_method==='paste',meta=pdf?(d.pages?`${d.pages} page${d.pages===1?'':'s'}`:'PDF'):text?'Text':d.messages?`${d.messages} messages`:'Conversation';
 const warning=d.warning&&d.warning!==routineOcrNote?`<p class="source-alert">${esc(d.warning)}</p>`:'';
 return `<div class="source-row"><span class="file-kind" aria-hidden="true">${pdf?'PDF':text?'TXT':'CHAT'}</span><div class="file-info"><strong>${esc(c.title)}</strong><span class="meta">${esc(meta)}</span>${warning}</div></div>`;
}
async function refreshProjectContext(clear=''){
 const current=route,url=$('#chat-link')?.value||'',text=$('#chat-paste')?.value||'',open=$('#paste-details')?.open;
 await load();if(route!==current||!$('#context-details'))return;
 $('#context-details').open=true;$('#chat-link').value=clear==='link'?'':url;$('#chat-paste').value=clear==='text'?'':text;$('#paste-details').open=!!open;
}
function projectPage(){const p=project.project;return `<div class="row page-title"><h1>${esc(p.title)}</h1><a href="#edit/${p.id}" class="plain">Edit brief</a></div>${p.brief?`<p class="lead project-brief">${esc(p.brief.slice(0,220))}${p.brief.length>220?'…':''}</p>`:''}
 <section class="panel panel-record" aria-labelledby="start-heading"><h2 id="start-heading">New meeting</h2><form id="listen-form"><div class="field"><label for="meeting-title">Meeting title</label><input id="meeting-title" name="title" maxlength="200" placeholder="Meeting · ${esc(new Date().toLocaleDateString())}"></div><button type="submit" class="wide">Start listening</button></form><button class="secondary wide" data-choose="recording">Import a recording</button></section>
 <details id="context-details" class="panel panel-context"><summary><h2>Project context <span class="count">${project.contexts.length}</span></h2></summary><div class="context-content"><a href="#codex/${p.id}" class="button secondary wide">Codex memory</a>${project.contexts.length?project.contexts.map(contextFile).join(''):'<p class="meta empty-context">No files yet.</p>'}<div class="actions"><button class="secondary" data-choose="pdf">Attach PDFs</button><button class="secondary" data-choose="conversation">Text / chat files</button></div><details class="paste-notes" id="paste-details"><summary>Paste text</summary><form id="paste-form"><div class="field"><label class="sr" for="chat-paste">Text</label><textarea id="chat-paste" name="text" maxlength="1000000" required placeholder="Paste notes, a transcript or a conversation…"></textarea></div><button class="secondary wide" type="submit">Add text</button></form></details><form id="link-form"><div class="field"><label for="chat-link">ChatGPT link</label><input id="chat-link" name="url" type="url" placeholder="https://chatgpt.com/share/…" maxlength="2000" required></div><button class="secondary wide" type="submit">Add conversation</button></form></div></details>
 <section class="panel panel-history" aria-labelledby="meetings-heading"><h2 id="meetings-heading">Meetings</h2>${project.sessions.length?project.sessions.map(m=>`<a href="#meeting/${m.id}" class="meeting-row"><strong>${esc(m.title)}</strong><span class="meta">${date(m.created_at)} · ${esc(stateText(m))}${m.duration?' · '+clock(m.duration):''}</span></a>`).join(''):'<p class="meta empty-history">No meetings yet.</p>'}</section>`;}
function citations(list){if(!list?.length)return '';return `<details class="citations"><summary>Supporting passages (${list.length})</summary>${list.map(c=>`<blockquote>${esc(c.quote)}<button class="plain" data-source="${esc(c.id)}">${c.id.startsWith('seg_')?'Read or play recording passage':'View project passage'}</button></blockquote>`).join('')}</details>`;}
function card(c){const status=c.status==='resolved'?'Resolved':c.human_confirmed?'Confirmed by you':c.kind==='commitment'?(c.stage==='agreement'?'Apparent agreement · review':'Request · awaiting agreement'):'AI suggestion';return `<article class="hint ${c.status==='resolved'?'resolved':''}" data-feed-id="${c.id}"><span class="badge">${labels[c.kind]||esc(c.kind)}</span><span class="meta"> · ${status}</span><h3>${esc(c.title)}</h3><p>${esc(c.text)}</p>${c.owner||c.due?`<p class="meta">${esc([c.owner&&'Owner: '+c.owner,c.due&&'Due: '+c.due].filter(Boolean).join(' · '))}</p>`:''}${citations(c.citations)}<div class="hint-actions">${c.kind==='commitment'&&!c.human_confirmed&&c.status==='open'?`<button class="plain" data-card="${c.id}" data-action="confirm">Confirm my commitment</button>`:''}<button class="plain" data-card="${c.id}" data-action="dismiss">Dismiss</button></div></article>`;}
function question(q){return `<div class="chat user" data-feed-id="${q.id}"><p>${esc(q.question)}</p></div><article class="chat"><span class="badge">quib27</span>${q.status==='done'?`<p class="answer-text">${esc(q.answer)}</p><p class="meta">Through ${clock(q.elapsed)} · project context</p>${citations(q.citations)}`:q.status==='error'?`<p class="inline-error">${esc(q.error)}</p><button class="plain" data-retry-question="${q.id}">Retry question</button>`:`<p class="muted">${q.status==='thinking'?'Thinking…':'Your question is queued…'}</p>`}</article>`;}
function feed(){
 const cards=[...session.cards,...olderCards].filter(c=>c.status!=='dismissed');
 const current=cards.filter(c=>c.status!=='resolved').slice().sort((a,b)=>b.updated_at-a.updated_at).slice(0,5);
 const currentIds=new Set(current.map(c=>c.id));
 const items=[...current.map(c=>({time:c.updated_at,html:card(c)})),...session.questions.map(q=>({time:q.created_at,html:question(q)}))].sort((a,b)=>a.time-b.time);
 const empty=`<div class="empty"><p>${session.meeting.capture_active?'Listening along. Ask a question any time.':session.meeting.status==='ready'?'Your recording is ready to analyse.':'Ask about this meeting.'}</p></div>`;
 const earlier=cards.filter(c=>!currentIds.has(c.id));
 return `${items.length?items.map(i=>i.html).join(''):empty}${earlier.length?`<details id="earlier-notes"><summary>Earlier notes and resolved questions (${earlier.length})</summary>${earlier.map(card).join('')}</details>`:''}${session.card_total>cards.length?'<button class="plain" data-more-cards>Load earlier notes</button>':''}`;
}
function transcriptParts(){const all=new Map();for(const s of [...olderSegments,...session.segments])all.set(s.id,s);return [...all.values()].sort((a,b)=>a.ordinal-b.ordinal);}
function transcript(){const parts=transcriptParts(),visible=parts.filter(s=>!(s.transcribed&&!s.text&&s.end-s.start<.1));return `${parts[0]?.ordinal>1?`<button class="plain" data-more-transcript="${parts[0].ordinal}">Load earlier transcript</button>`:''}${visible.length?visible.map(s=>`<div class="transcript" data-segment-id="${esc(s.id)}"><strong>${esc(s.locator)}${s.transcribed?'':' · awaiting transcription'}</strong><span>${esc(s.text||(s.transcribed?'No speech transcribed.':'Awaiting transcription…'))}</span></div>`).join(''):parts.length?'<p class="meta">No speech transcribed.</p>':'<p class="meta">Waiting for the first words…</p>'}`;}
function scrollAnchor(el,selector){const edge=el.getBoundingClientRect().top;const item=[...el.querySelectorAll(selector)].find(n=>n.getBoundingClientRect().bottom>edge);return item?{id:item.dataset.segmentId||item.dataset.feedId,top:item.getBoundingClientRect().top}:null;}
function restoreAnchor(el,anchor,selector){if(!anchor)return;const item=[...el.querySelectorAll(selector)].find(n=>(n.dataset.segmentId||n.dataset.feedId)===anchor.id);if(item)el.scrollTop+=item.getBoundingClientRect().top-anchor.top;}
function renderTranscript(initial=false,keepPosition=false){
 const body=$('#transcript-body');if(!body)return;
 $('#transcript-meta').textContent=`Through ${clock(session.transcribed_through)}${session.transcription_pending?' · '+session.transcription_pending+' pending':''}`;
 const signature=JSON.stringify(transcriptParts());if(!initial&&signature===transcriptSignature)return;
 const follow=!keepPosition&&(initial||body.scrollHeight-body.scrollTop-body.clientHeight<48),anchor=scrollAnchor(body,'[data-segment-id]');
 body.innerHTML=transcript();transcriptSignature=signature;
 if(follow)body.scrollTop=body.scrollHeight;else restoreAnchor(body,anchor,'[data-segment-id]');
}
function renderFeed(initial=false){const el=$('#assistant-feed');if(!el)return;const follow=initial||el.scrollHeight-el.scrollTop-el.clientHeight<90,anchor=scrollAnchor(el,'[data-feed-id]');
 const open=[...el.querySelectorAll('details[open]')].map(d=>d.closest('[data-feed-id]')?.dataset.feedId||d.id);
 el.innerHTML=feed();for(const d of el.querySelectorAll('details'))if(open.includes(d.closest('[data-feed-id]')?.dataset.feedId||d.id))d.open=true;
 if(follow)el.scrollTop=el.scrollHeight;else restoreAnchor(el,anchor,'[data-feed-id]');
}
function meetingPage(){const m=session.meeting,open=transcriptOpen.get(route)!==false;return `<div class="meeting-top"><div class="row"><div class="meeting-title"><h1>${esc(m.title)}</h1><div id="live-meta"></div></div><div id="meeting-controls"></div></div><div id="meeting-error"></div></div><section id="transcript-details" class="transcript-strip ${open?'':'collapsed'}" aria-label="Transcript"><button id="toggle-transcript" class="transcript-heading" data-toggle-transcript aria-expanded="${open}" aria-controls="transcript-body"><span><strong>Transcript</strong><span id="transcript-meta">Through ${clock(session.transcribed_through)}</span></span><span class="chevron" aria-hidden="true">⌃</span></button><div id="transcript-body" tabindex="0" aria-label="Meeting transcript" ${open?'':'hidden'}></div></section><section class="assistant-workspace" aria-label="Assistant"><div class="workspace-heading"><h2>Assistant</h2></div><div id="assistant-feed" tabindex="0" aria-label="Assistant conversation"></div><div id="composer"></div></section>`;}
function meetingStatus(){if(!session)return;const m=session.meeting;
 if(!m.capture_active&&['done','paused','error','interrupted'].includes(m.status)&&['Finishing up…','Analysing recording…'].includes($('#notice span').textContent))notice('');
 const duration=m.capture_active?Math.max(m.duration,(Date.now()-m.created_at)/1000):m.duration;
 $('#live-meta').innerHTML=`<span class="${m.capture_active?'live-dot':''}"></span><strong>${esc(stateText(m))}</strong> · ${clock(duration)}`;
 $('#meeting-error').innerHTML=`${m.capture_error?`<p class="inline-error">Microphone: ${esc(m.capture_error)}</p>`:''}${m.capture_note?`<p class="source-note">${esc(m.capture_note)}</p>`:''}${m.error?`<p class="inline-error">${esc(m.error)}</p>`:''}`;
 const controls=m.capture_active?'<button class="danger" data-stop>Stop</button>':['processing','importing','starting'].includes(m.status)?'<button class="secondary" data-stop>Pause</button>':m.status!=='done'||session.pending?'<button data-resume>Analyse recording</button>':'';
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
function settingsPage(){return `<div class="page-title"><h1>Settings</h1></div><section class="panel panel-record" aria-labelledby="openai-heading"><h2 id="openai-heading">OpenAI</h2><form id="settings-form"><div class="field"><label for="api-key">API key</label><input id="api-key" name="api_key" type="password" autocomplete="off" spellcheck="false" maxlength="6000" placeholder="${home.key_present?'Saved · leave blank to keep':'Paste your OpenAI API key'}"></div><div class="field"><label for="model">Assistant model</label><input id="model" name="model" value="${esc(home.model)}" maxlength="100" required autocapitalize="off" spellcheck="false"></div><button class="wide" type="submit">Save settings</button></form><button class="secondary wide" data-test-connection ${home.key_present?'':'disabled'}>Test connection</button></section>
 <section class="panel panel-context usage-section" aria-labelledby="usage-heading"><h2 id="usage-heading">API usage</h2><div id="usage-panel">${usagePanel()}</div></section>
 <details class="panel panel-history app-info" id="data-info"><summary><h2>Data &amp; app info</h2></summary><div class="data-notes"><p>Projects and recordings stay on this phone. Audio and selected context go directly to OpenAI for transcription and replies. API calls use your OpenAI account.</p><p>Your API key is encrypted using Android Keystore.</p><p>PDFs are read on this phone. Google ML Kit may send diagnostic and usage metrics to Google. OCR can misread text; check important numbers in the original. Charts and diagrams aren’t interpreted.</p><p>Import limits: PDFs 50 MB / 300 pages; recordings 300 MB / 6 hours; conversation files 32 MB.</p>${home.key_present?'<button class="plain" data-clear-key>Remove API key</button>':''}</div></details><p class="meta app-version">quib27 · ${esc(home.version)}</p>`;}
async function load(){if(loading)return;loading=true;const requestedRoute=location.hash;pauseEvidence();olderCards=[];olderSegments=[];feedSignature='';controlsSignature='';transcriptSignature='';
 try{home=await api('home');if(home.share_error)notice(home.share_error,true);route=requestedRoute;if(!capture.current())capture.leave();NativeHost.route(route);$('#back').hidden=!route;
  let html;
  if(route==='#settings'){try{usage=await api('usage');}catch{usage=null;}html=settingsPage();}else if(route==='#new')html=projectForm();
  else if(capture.current())html=await capture.page();
  else if(/^#share\/[0-9a-f]{32}$/.test(route)){incoming=await api('shared_item',{id:route.split('/')[1]});html=sharedPage();}
  else if(/^#(project|edit)\/[0-9a-f]{32}$/.test(route)){project=await api('project',{id:route.split('/')[1]});html=route.startsWith('#edit/')?projectForm(project.project):projectPage();}
  else if(/^#meeting\/[0-9a-f]{32}$/.test(route)){session=await api('meeting',{id:route.split('/')[1]});html=meetingPage();}
  else{route='';html=homePage();}
  $('#main').classList.toggle('meeting-main',route.startsWith('#meeting/'));$('#main').innerHTML=html;$('#main').scrollTop=0;setComposer();if(route===openSharedProject&&$('#context-details')){$('#context-details').open=true;openSharedProject='';}if(route.startsWith('#share/'))finishShared();if(route.startsWith('#meeting/')){meetingStatus();renderFeed(true);renderTranscript(true);feedSignature=JSON.stringify([session.cards,session.questions,session.meeting.capture_active]);}
 }catch(e){notice(e.message,true);$('#main').classList.remove('meeting-main');$('#main').innerHTML='<p>The page could not be loaded. <a href="#">Return to projects</a>.</p>';}
 finally{loading=false;if(location.hash!==requestedRoute)queueMicrotask(load);}}
async function poll(){if(loading||polling||document.hidden)return;polling=true;
 try{if(route.startsWith('#meeting/')){
   const id=route.split('/')[1],next=await api('meeting',{id});if(route!=='#meeting/'+id)return;session=next;meetingStatus();
   const signature=JSON.stringify([session.cards,session.questions,session.meeting.capture_active]);if(signature!==feedSignature){renderFeed();feedSignature=signature;}
   renderTranscript();
  }else if(capture.current()){await capture.refresh();}
  else if(route.startsWith('#share/')){const current=route,value=await api('shared_item',{id:route.split('/')[1]});if(route===current){const changed=incoming.status!==value.status;incoming=value;if(changed)renderShared();else if($('#shared-progress'))$('#shared-progress').textContent=value.progress||'Preparing…';finishShared();}}
  else if(route==='#settings'&&(!usage||Date.now()-usage.updated_at>10000)){await refreshUsage();}else if(!route){home=await api('home');if($('#shared-inbox'))$('#shared-inbox').innerHTML=sharedInbox();}
 }catch(e){notice(e.message,true);}finally{polling=false;}}
window.pauseEvidence=()=>{const audio=$('#source-dialog audio');if(audio){audio.pause();audio.removeAttribute('src');audio.load();}if($('#source-dialog').open)$('#source-dialog').close();};
window.goBack=()=>{if($('#source-dialog').open){pauseEvidence();return;}if(capture.current())location.hash=capture.back();else if(route.startsWith('#meeting/')&&session)location.hash='#project/'+session.meeting.project_id;else if(route==='#settings'&&history.length>1)history.back();else location.hash='';};
$('#back').onclick=goBack;$('#clear-notice').onclick=()=>notice('');$('#close-source').onclick=pauseEvidence;$('#source-dialog').addEventListener('close',()=>{$('#source-dialog audio')?.pause();});
document.addEventListener('input',e=>{if(e.target.id==='question')drafts.set(route,e.target.value);});
document.addEventListener('submit',async e=>{e.preventDefault();const form=e.target,formId=form.getAttribute('id'),button=form.querySelector('button[type="submit"]');if(button?.disabled)return;button&&(button.disabled=true);notice('');
 try{const v=Object.fromEntries(new FormData(form));
  if(formId==='project-form'){const r=await api('project_save',v);location.hash='#project/'+r.id;}
  else if(formId==='shared-project-form'){const id=incoming.id,current=route;const r=await api('project_save',{id:'',title:v.title,brief:''});home=await api('home');await beginShared(r.id,id,current);}
  else if(formId==='listen-form'){notice('Opening the microphone…');const r=await api('start',{project_id:project.project.id,title:v.title||'Meeting · '+new Date().toLocaleDateString()});notice('');location.hash='#meeting/'+r.meeting_id;}
  else if(formId==='settings-form'){home=await api('settings_save',v);$('#api-key').value='';toast('Settings saved.');await load();}
  else if(formId==='link-form'){notice('Reading the shared conversation…');const r=await api('chat_link',{project_id:project.project.id,url:v.url});toast(`${r.title||'Conversation'}${r.messages?' · '+r.messages+' messages':''} added.`);if(form.isConnected)await refreshProjectContext('link');}
  else if(formId==='paste-form'){await api('chat_paste',{project_id:project.project.id,text:v.text});toast('Text added.');if(form.isConnected)await refreshProjectContext('text');}
  else if(formId==='ask-form'){if(!v.question.trim())return;const askedRoute=route;await api('ask',{meeting_id:session.meeting.id,question:v.question});drafts.delete(askedRoute);if(route===askedRoute){$('#question').value='';await poll();if($('#assistant-feed'))$('#assistant-feed').scrollTop=$('#assistant-feed').scrollHeight;}}
 }catch(error){notice(error.message,true);}finally{if(button?.isConnected)button.disabled=false;}});
document.addEventListener('click',async e=>{const b=e.target.closest('[data-share-project],[data-share-discard],[data-choose],[data-source],[data-card],[data-stop],[data-resume],[data-ask],[data-retry-question],[data-test-connection],[data-clear-key],[data-more-transcript],[data-more-cards],[data-toggle-transcript],[data-open-dashboard],[data-refresh-usage]');if(!b||b.disabled)return;e.preventDefault();b.disabled=true;
 try{
  if(b.dataset.shareProject){await beginShared(b.dataset.shareProject);}
  else if(b.hasAttribute('data-share-discard')){await api('shared_discard',{id:incoming.id});location.hash='';}
  else if(b.hasAttribute('data-toggle-transcript')){const open=b.getAttribute('aria-expanded')!=='true';transcriptOpen.set(route,open);b.setAttribute('aria-expanded',String(open));$('#transcript-details').classList.toggle('collapsed',!open);$('#transcript-body').hidden=!open;if(open)renderTranscript(true);}
  else if(b.dataset.choose){const importRoute=route;notice(b.dataset.choose==='recording'?'Choose a recording…':'Choose files…');const r=await api('choose',{kind:b.dataset.choose,project_id:project.project.id});
   if(r.cancelled)notice('');else {const added=r.added||((r.source_id||r.meeting_id)?[r]:[]),errors=r.errors||[];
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
