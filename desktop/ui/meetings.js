/* Project-scoped recording tests. No microphone capture or background imports. */
const MeetingWorkspace = (() => {
  let projects=[],projectId='',workspace=null,meetingId='',session=null,loading=false,chatJobId='';
  let draft={title:'',brief:'',url:'',chatTitle:'',chatText:'',minutes:5};
  const labels={understand:'Understand',relate:'Connection to my work',ask:'Ask this',check:'Possible mismatch',commitment:'My commitments',clarify:'Clarify a task'};
  const clock=value=>`${Math.floor((value||0)/60)}:${String(Math.floor((value||0)%60)).padStart(2,'0')}`;
  async function load() {
    projects=(await api('/meeting-projects')).projects;
    if(!projects.some(p=>p.id===projectId))projectId=projects[0]?.id||'';
    workspace=projectId?await api('/meeting-projects/'+projectId):null;
    if(workspace&&!workspace.sessions.some(s=>s.id===meetingId))meetingId=workspace.sessions[0]?.id||'';
    session=meetingId?await api('/meeting-sessions/'+meetingId):null;
    if(session?.meeting.processed>draft.minutes*60)draft.minutes=Math.min(120,Math.ceil(session.meeting.processed/60));
  }
  function projectForm() {
    return `<form id="meeting-project-form" class="meeting-form"><div class="field"><label for="meeting-project-title">Project name</label><input id="meeting-project-title" name="title" maxlength="160" required placeholder="For example, TVS" value="${esc(draft.title)}"></div><div class="field"><label for="meeting-new-brief">Your role and what you want help with</label><textarea id="meeting-new-brief" name="brief" maxlength="10000" placeholder="Your name, responsibilities, goals and questions…">${esc(draft.brief)}</textarea></div><button class="btn small" type="submit">Create project</button><p class="form-feedback" role="status"></p></form>`;
  }
  function render() {
    const header=heading('Meetings','Use your project context to test an assistant against a saved recording.');
    if(!workspace)return header+`<section class="meeting-section"><h2>Start with a project</h2><p class="description">Keep the presentation, relevant conversations and meeting together.</p>${projectForm()}</section>`;
    const w=workspace,active=state.jobs.some(j=>['queued','running'].includes(j.status));
    const complete=session&&session.meeting.processed+.1>=session.meeting.duration;
    return header+`<div class="meeting-project-bar"><div class="field"><label for="meeting-project-choice">Project</label><select id="meeting-project-choice">${projects.map(p=>`<option value="${p.id}" ${p.id===projectId?'selected':''}>${esc(p.title)}</option>`).join('')}</select></div><button class="text-btn" data-meeting-action="new-project">New project</button></div>
      <section class="meeting-section"><details><summary>Project brief</summary><form id="meeting-brief-form" class="meeting-form"><div class="field"><label for="meeting-project-brief">Your role, goals and background</label><textarea id="meeting-project-brief" name="brief" maxlength="10000">${esc(draft.savedBrief??w.project.brief)}</textarea></div><button class="btn secondary small" type="submit">Save brief</button><p class="form-feedback" role="status"></p></form></details></section>
      <section class="meeting-section"><details id="meeting-context-details" ${w.sessions.length?'':'open'}><summary class="meeting-section-title">Project context · ${w.contexts.length} sources</summary><div class="meeting-context-list">${w.contexts.length?w.contexts.map(c=>`<div class="meeting-source"><strong>${esc(c.title)}</strong><span class="hint">${c.kind==='pdf'?`${c.detail.pages} pages`:c.detail.import_method==='paste'?'Pasted conversation':`${c.detail.messages} messages · ${c.detail.import_method==='conversation_file'?'imported file':'shared snapshot'}`}</span>${c.detail.warning?`<p class="hint">${esc(c.detail.warning)}</p>`:''}</div>`).join(''):'<p class="hint">Attach a PDF or import a conversation to give the assistant background.</p>'}</div>
        <label class="btn secondary small meeting-file-label">Attach PDF<input type="file" id="meeting-pdf-file" accept=".pdf,application/pdf"></label><span class="hint">Slides or documents · up to 25 MB / 300 pages · text extraction</span>
        <label class="btn secondary small meeting-file-label">Import conversation file<input type="file" id="meeting-conversation-file" accept=".json,.html,.htm"></label><p class="hint">Use a saved ChatGPT page or a single-conversation JSON file. Roles are preserved when present.</p><form id="meeting-chat-form" class="meeting-form"><div class="field"><label for="meeting-chat-title">Conversation title</label><input id="meeting-chat-title" name="chatTitle" maxlength="200" placeholder="For example, TVS planning" value="${esc(draft.chatTitle)}"></div><div class="field"><label for="meeting-chat-url">ChatGPT share link</label><input id="meeting-chat-url" name="url" type="url" placeholder="https://chatgpt.com/share/…" value="${esc(draft.url)}"></div>
          <details id="meeting-paste"><summary>Paste conversation if the link cannot be read</summary><div class="field"><label for="meeting-chat-text">Conversation text</label><textarea id="meeting-chat-text" name="chatText" maxlength="1000000" placeholder="Copy the conversation from ChatGPT and paste it here.">${esc(draft.chatText)}</textarea></div><p class="hint">Pasted text takes precedence over the link. It is labelled as pasted context; speaker roles are not guessed.</p></details>
          <button class="btn secondary small" type="submit" ${active?'disabled':''}>Import conversation</button><p class="form-feedback" role="status"></p></form>
        <p class="hint">Imports are saved snapshots. No ChatGPT password or account connection is required.</p></details></section>
      <section class="meeting-section"><details id="meeting-recording-details" ${session?.meeting.processed?'':'open'}><summary class="meeting-section-title">Test with a recording${session?' · '+clock(session.meeting.duration):''}</summary><p class="hint">Attaching a file stores it locally. Starting a test sends audio segments and selected project context to your configured OpenAI models.</p><label class="btn secondary small meeting-file-label">Attach recording<input type="file" id="meeting-recording-file" accept=".mp3,.m4a,.mp4,.wav,.webm,.ogg,.flac,.aac"></label><span class="hint">Audio or video · up to 300 MB · FFmpeg required</span>
        ${w.sessions.length?`<div class="field"><label for="meeting-recording-choice">Recording</label><select id="meeting-recording-choice">${w.sessions.map(s=>`<option value="${s.id}" ${s.id===meetingId?'selected':''}>${esc(s.title)} · ${clock(s.duration)}</option>`).join('')}</select></div><form id="meeting-replay-form" class="meeting-replay"><div class="field"><label for="meeting-minutes">Test through minute</label><input id="meeting-minutes" name="minutes" type="number" min="1" max="120" value="${draft.minutes}" required></div><button class="btn small" type="submit" ${active||complete?'disabled':''}>${complete?'Recording complete':session?.meeting.processed||session?.meeting.status!=='ready'?'Continue test':'Start test'}</button></form><p class="hint">Starts at the beginning, then resumes completed work. Processes up to this minute, without waiting in real time. Uses ${esc(state.settings.model)} for assistance and OpenAI transcription.</p>`:'<p class="hint">Choose a saved meeting recording when you are ready.</p>'}
        <p id="meeting-upload-feedback" role="status" class="hint"></p></details></section><div id="meeting-output">${output()}</div>`;
  }
  function card(c) {
    return `<article class="meeting-card ${c.status==='resolved'?'is-resolved':''}"><div class="meeting-card-meta"><strong>${labels[c.kind]}</strong><span>${c.status==='resolved'?'Resolved':c.human_confirmed?'Confirmed by you':c.kind==='commitment'?(c.stage==='agreement'?'Apparent agreement · review':'Request · awaiting agreement'):'AI suggestion'}</span></div><h3>${esc(c.title)}</h3><p>${esc(c.text)}</p>${c.owner||c.due?`<p class="hint">${c.owner?'Owner: '+esc(c.owner):''}${c.owner&&c.due?' · ':''}${c.due?'Due: '+esc(c.due):''}</p>`:''}<details class="meeting-citations" data-card-sources="${c.id}"><summary>Supporting passages (${c.citations.length})</summary>${c.citations.map(e=>`<blockquote>${esc(e.quote)}<br><button class="text-btn" data-meeting-evidence="${esc(e.id)}">${e.id.startsWith('seg_')?'View recording passage':'View project passage'}</button></blockquote>`).join('')}</details><div class="inline-actions">${c.kind==='commitment'&&!c.human_confirmed&&c.status==='open'?`<button class="text-btn" data-meeting-action="confirm" data-card="${c.id}">Confirm my commitment</button>`:''}<button class="text-btn" data-meeting-action="dismiss" data-card="${c.id}">Dismiss</button></div></article>`;
  }
  function output() {
    if(!session)return '';
    const m=session.meeting,cards=session.cards.filter(c=>c.status!=='dismissed'),open=cards.filter(c=>c.status!=='resolved'),resolved=cards.filter(c=>c.status==='resolved');
    return `<section class="meeting-section"><div class="meeting-status"><h2>Assistant</h2><span class="hint">${esc(m.status==='done'?(m.processed+.1>=m.duration?'Complete':'Test limit reached'):m.status)} · ${clock(m.processed)} of ${clock(m.duration)}</span>${m.status==='running'?'<button class="text-btn" data-meeting-action="stop">Stop test</button>':''}</div>${m.error?`<p class="modal-error">${esc(m.error)}</p>`:''}${open.length?open.map(card).join(''):cards.length?'<p class="hint">No outstanding suggestions.</p>':'<p class="hint">Useful explanations, questions and commitments will appear here as the recording is processed.</p>'}${resolved.length?`<details class="meeting-resolved" data-card-sources="resolved"><summary>Resolved questions and notes (${resolved.length})</summary>${resolved.map(card).join('')}</details>`:''}<details class="meeting-transcript" data-transcript><summary>Transcript used for this test (${session.segments.length} segments)</summary>${session.segments.map(s=>`<p><strong>${esc(s.locator)}</strong>${s.reviewed?'':' · awaiting review'}<br>${esc(s.text||'No speech detected.')}</p>`).join('')}</details></section>`;
  }
  async function redraw() {await load();if(view==='meetings'&&!currentItem)$('#main-content').innerHTML=render();}
  async function poll() {
    if(view!=='meetings'||currentItem||loading)return;
    loading=true;
    try {
      if(!meetingId)return;
      session=await api('/meeting-sessions/'+meetingId);
      const root=$('#meeting-output');
      if(root) {
        const expanded=[...root.querySelectorAll('details[open]')].map(d=>d.dataset.cardSources||'transcript');
        root.innerHTML=output();
        root.querySelectorAll('details').forEach(d=>d.open=expanded.includes(d.dataset.cardSources||'transcript'));
      }
      const active=state.jobs.some(j=>['queued','running'].includes(j.status));
      document.querySelectorAll('#meeting-chat-form button').forEach(b=>b.disabled=active);
      const replay=$('#meeting-replay-form button');
      if(replay){
        const complete=session.meeting.processed+.1>=session.meeting.duration;
        replay.disabled=active||complete;
        replay.textContent=complete?'Recording complete':session.meeting.processed||session.meeting.status!=='ready'?'Continue test':'Start test';
      }
    } finally {loading=false;}
  }
  async function finished(jobs) {
    if(view!=='meetings')return;
    const job=jobs.find(j=>j.id===chatJobId);
    if(job?.status==='done'){chatJobId='';draft.url='';draft.chatTitle='';draft.chatText='';await redraw();}
    else if(job?.status==='failed') {
      $('#meeting-context-details')?.setAttribute('open','');$('#meeting-paste')?.setAttribute('open','');
      const feedback=$('#meeting-chat-form .form-feedback');if(feedback)feedback.textContent=job.message;
    }
  }
  document.addEventListener('input',e=>{
    if(e.target.id==='meeting-project-brief')draft.savedBrief=e.target.value;
    else if(e.target.closest('[id^="meeting-"]')&&e.target.name&&e.target.type!=='file')draft[e.target.name]=e.target.type==='number'?Number(e.target.value):e.target.value;
  });
  document.addEventListener('submit',async e=>{
    const form=e.target;if(!form.id.startsWith('meeting-'))return;
    e.preventDefault();e.stopImmediatePropagation();
    const button=form.querySelector('[type="submit"]');if(button)button.disabled=true;
    const feedback=form.querySelector('.form-feedback');if(feedback)feedback.textContent='';
    try {
      const v=Object.fromEntries(new FormData(form));
      if(form.id==='meeting-project-form') {
        projectId=(await api('/meeting-projects','POST',{title:v.title,brief:v.brief})).id;
        draft={title:'',brief:'',url:'',chatTitle:'',chatText:'',minutes:5};meetingId='';dialog.close();await redraw();
      } else if(form.id==='meeting-brief-form') {
        await api('/meeting-projects/'+projectId,'PATCH',{brief:v.brief});delete draft.savedBrief;toast('Project brief saved.');
      } else if(form.id==='meeting-chat-form') {
        chatJobId=(await startTask('meeting_chat',{project_id:projectId,title:v.chatTitle,url:v.url,text:v.chatText})).job_id;
      } else if(form.id==='meeting-replay-form') {
        await startTask('meeting_replay',{meeting_id:meetingId,minutes:Number(v.minutes)});
        $('#meeting-context-details').open=false;$('#meeting-recording-details').open=false;
        $('#meeting-output').scrollIntoView({behavior:'smooth',block:'start'});
      }
    } catch(error){if(feedback)feedback.textContent=error.message;else toast(error.message,true);}
    finally {if(button?.isConnected)button.disabled=false;}
  });
  document.addEventListener('click',async e=>{
    const button=e.target.closest('[data-meeting-action],[data-meeting-evidence]');if(!button)return;
    e.preventDefault();e.stopImmediatePropagation();
    try {
      if(button.dataset.meetingEvidence) {
        const source=await api('/meeting-evidence/'+button.dataset.meetingEvidence);
        modal(`<h2 id="modal-title">${esc(source.source_title||'Recording passage')}</h2><p class="description">${esc(source.locator)} · ${esc(source.role==='assistant'?'Prior AI response · not a verified fact':source.meeting_id?'Automatic transcript · verify with audio':source.role)}</p>${source.meeting_id?`<audio class="meeting-audio" controls preload="none" src="/api/meeting-evidence/${esc(source.id)}/audio"></audio>`:''}<div class="meeting-evidence-text">${esc(source.text)}</div>`,'SUPPORTING EVIDENCE');
      } else if(button.dataset.meetingAction==='new-project')modal(`<h2 id="modal-title">New meeting project</h2>${projectForm()}`);
      else if(button.dataset.meetingAction==='stop') {await api('/meeting-sessions/'+meetingId+'/stop','POST',{});toast('Stopping after the current request.');}
      else {await api('/meeting-cards/'+button.dataset.card,'PATCH',{action:button.dataset.meetingAction});await poll();}
    }catch(error){toast(error.message,true);}
  });
  document.addEventListener('change',async e=>{
    const input=e.target;
    try {
      if(input.id==='meeting-project-choice'){projectId=input.value;meetingId='';delete draft.savedBrief;draft.url='';draft.chatTitle='';draft.chatText='';await redraw();}
      else if(input.id==='meeting-recording-choice'){meetingId=input.value;await redraw();}
      else if(['meeting-pdf-file','meeting-recording-file','meeting-conversation-file'].includes(input.id)&&input.files[0]) {
        const file=input.files[0],pdf=input.id==='meeting-pdf-file',conversation=input.id==='meeting-conversation-file',maximum=(pdf?25:conversation?32:300)*1024*1024;
        if(file.size>maximum)throw new Error(`Choose a file smaller than ${pdf?25:conversation?32:300} MB.`);
        const feedback=$('#meeting-upload-feedback');if(feedback)feedback.textContent='Uploading and checking '+file.name+'…';
        input.disabled=true;
        const response=await fetch('/api/meeting-upload/'+(pdf?'pdf':conversation?'conversation':'recording')+'?'+new URLSearchParams({project_id:projectId,filename:file.name}),{method:'POST',credentials:'same-origin',headers:{'Content-Type':'application/octet-stream','X-Daily-Edition':'1'},body:file});
        const result=await response.json();if(!response.ok)throw new Error(result.error||'The upload could not finish.');
        if(conversation){chatJobId='';draft.url='';draft.chatTitle='';draft.chatText='';}
        if(!pdf&&!conversation)meetingId=result.id;await redraw();toast(result.message);
      }
    }catch(error){toast(error.message,true);const f=$('#meeting-upload-feedback');if(f)f.textContent=error.message;}
    finally {if(input.type==='file'){input.value='';input.disabled=false;}}
  });
  return {load,render,poll,finished};
})();
