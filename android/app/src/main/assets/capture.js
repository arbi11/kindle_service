'use strict';
// All untrusted text is escaped or assigned to textContent/value. Only the user can save a review.
const capture = (() => {
  let state, projectData, selected, requestedThread, retry;
  const byId = id => document.getElementById(id);
  const current = () => /^#codex(?:\/[0-9a-f]{32})?$/.test(route);
  const threads = () => (projectData?.contexts || []).filter(c => c.kind === 'codex').map(c => ({
    ...JSON.parse(c.detail), title:c.title, enabled:c.enabled===1
  }));
  const key = () => byId('cx-id').value.trim().toLowerCase();
  const title = () => byId('cx-title').value.trim();
  const target = () => ({project_id:projectData.project.id, thread_id:key(), title:title()});
  const identity = d => [d?.token, d?.phase].join('/');
  function row(c){
    const d = JSON.parse(c.detail);
    return `<a class="source-row cx-row" data-cx-target="${esc(c.id)}" href="#codex/${project.project.id}">
      <span class="file-kind">CODEX</span><span class="file-info"><strong>${esc(c.title)}</strong>
      <span class="meta">${d.passages} passages · ${c.enabled?'Meeting context':'On phone only'} · ${date(d.updated_at)}</span></span></a>`;
  }
  function pendingLink(){
    return home.codex_pending?'<a href="#codex" class="meeting-row"><strong>Pending Codex capture</strong><span class="meta">Open to review or discard</span></a>':'';
  }
  function controls(){
    const d=state.draft;
    if (!projectData) return '';
    const options=threads().sort((a,b)=>b.updated_at-a.updated_at);
    const prior=retry?.project_id===projectData.project.id?retry:null;
    const source=projectData.contexts.find(c=>c.id===requestedThread);
    const requested=source?.kind==='codex'?JSON.parse(source.detail).thread_id:undefined;
    selected=options.find(t=>t.thread_id===(d?.thread_id||requested||prior?.thread_id));
    retry=null;requestedThread=null;
    const existing=!!selected, fixed=!!d?.thread_id;
    const id=selected?.thread_id||d?.thread_id||prior?.thread_id||'', name=selected?.title||d?.title||prior?.title||'';
    return `<section class="panel panel-context">
      <h2>${esc(projectData.project.title)}</h2>
      ${options.length&&!fixed?`<label for="cx-thread">Codex thread</label>
      <select id="cx-thread"><option value="">New thread</option>${options.map(t=>`<option value="${esc(t.thread_id)}" ${t===selected?'selected':''}>${esc(t.title)} · …${esc(t.thread_id.slice(-6))}</option>`).join('')}</select>`:''}
      <div class="field"><label for="cx-title">Exact conversation title</label>
      <input id="cx-title" value="${esc(name)}" placeholder="As shown in the Codex header" maxlength="160" autocomplete="off" ${fixed||existing?'readonly':''}></div>
      <div class="field"><label for="cx-id">Thread ID</label>
      <input id="cx-id" value="${esc(id)}" placeholder="Paste from Copy thread ID" maxlength="50" autocomplete="off" autocapitalize="none" spellcheck="false" ${fixed||existing?'readonly':''}>
      <p class="meta">Used only to group excerpts on this phone. Check the ID when two titles match.</p></div>
      <div id="cx-existing">${summary(existing?selected:null)}</div></section>`;
  }
  function summary(t){
    if (!t) return '';
    return `<div class="cx-saved"><strong>${t.passages} active passages</strong>
      <p class="meta">${t.revision} imports · ${date(t.updated_at)} · ${t.enabled?'Used in meetings':'On phone only'}</p>
      <button class="plain" data-cx="read">Read saved passages</button>
      ${t.enabled?'<button class="plain" data-cx="pause">Pause meeting use</button>':'<button class="plain" data-cx="allow">Use in meetings…</button>'}
      ${state.draft?'':'<button class="plain" data-cx="retitle">Update local title…</button>'}
      <div id="cx-read"></div></div>`;
  }
  function pick(t){
    selected=t;
    byId('cx-id').value=t?.thread_id||'';
    byId('cx-title').value=t?.title||'';
    byId('cx-id').readOnly=byId('cx-title').readOnly=!!t;
    byId('cx-existing').innerHTML=summary(t);
    byId('cx-enable').checked=!!t?.enabled;
    byId('cx-replace').checked=false;
    byId('cx-replace-label').hidden=!t;
    if(byId('cx-fast-label'))byId('cx-fast-label').hidden=!t;
    byId('cx-review').checked=false;
  }
  function methods(){
    return `<section class="panel panel-context">
      <h2>Collect several messages</h2>
      <p>Open the conversation at the latest reply after you arm capture. Tap <b>Start</b> in ChatGPT. Keep it open while Quib27 scrolls up. Tap <b>Stop</b> to finish early, then return to review.</p>
      <p class="meta">Optional Android Accessibility access lets Quib27 inspect screen content. The service checks the ChatGPT app and title, then reads visible text and scrolls. It cannot confirm the ID or guarantee a full conversation. No automatic saving or sending.</p>
      <label class="cx-check" id="cx-fast-label" ${selected?'':'hidden'}><input type="checkbox" id="cx-fast" checked><span>Stop at a match with the last three saved passages. Turn off to check older edits.</span></label>
      <button data-cx="arm" class="wide">Arm scroll capture</button>
      <button data-cx="settings" class="plain wide">Open Accessibility settings</button>
      <p class="meta" id="cx-service">${serviceLabel()}</p>
      <details><summary>Use a scrolling screenshot instead</summary>
      <p class="meta">Crop or redact first. Read one PNG, JPEG or WebP up to 16 MB on this phone. OCR can miss words, speakers or numbers. The original image is not added to the project.</p>
      <button data-cx="photo" class="secondary wide">Choose screenshot</button></details>
      </section>`;
  }
  function serviceLabel(){return state.service?'Capture service connected. Turn it off in Android settings when finished.':'For scrolling only, enable Quib27 · Codex capture in Accessibility. You can always use paste or a screenshot.';}
  function review(){
    const d=state.draft;
    return `<section class="panel panel-context">
      <h2>${d?'Review capture':'Paste an excerpt'}</h2>
      <p class="meta">Remove code, secrets and any work text you cannot store. Only approved excerpts belong here. Blank lines separate passages. Speaker identity is unknown.</p>
      <label class="sr" for="cx-text">Editable text</label>
      <textarea id="cx-text" rows="10" maxlength="240000" spellcheck="false" autocomplete="off" placeholder="Paste text here…">${esc(d?.text||'')}</textarea>
      <p id="cx-count" class="meta">${(d?.text||'').length.toLocaleString()} characters</p>
      <label class="cx-check" id="cx-replace-label" ${selected?'':'hidden'}><input type="checkbox" id="cx-replace"><span>Replace all active passages. Earlier citations stay readable. Leave off to add only new passages.</span></label>
      <label class="cx-check"><input id="cx-enable" type="checkbox" ${selected?.enabled?'checked':''}><span>Include this thread in meetings. Quib27 can send the title and relevant excerpts to OpenAI during assistance.</span></label>
      <label class="cx-check"><input type="checkbox" id="cx-review"><span>I reviewed the text and the destination.</span></label>
      <button data-cx="save" class="wide">Save reviewed text</button></section>`;
  }
  async function page(){
    state=await api('codex_state',{text:true});
    const d=state.draft, pid=d?.project_id||route.split('/')[1], busy=d&&d.phase!=='review';
    projectData=pid?await api('project',{id:pid}):null;
    selected=null;
    return `<div id="cx">
      <h1>Codex memory</h1>
      ${d?`<div role="status" class="callout"><strong>${esc(d.title||'Selected text')}</strong>
      <p id="cx-status">${esc(d.status)}</p>${!busy?'<p class="meta">Temporary draft. Review within 30 minutes. Closing the app process clears it.</p>':''}
      <button class="secondary" data-cx="discard">Discard</button></div>`:''}
      ${busy?'':!projectData?`<h2>Choose a project</h2>${home.projects.map(p=>`<a class="meeting-row" href="#codex/${p.id}">${esc(p.title)}</a>`).join('')}<a href="#new" class="button secondary wide">New project</a>`:
        controls()+(!d?methods():'')+(d&&!d.text?'<button data-cx="discard" class="wide">Clear and try again</button>':review())}
      </div>`;
  }
  async function refresh(){
    if(!current()||!byId('cx')||!state)return;
    const before=state, next=await api('codex_state');
    if(!current()||before!==state||!byId('cx'))return;
    if(identity(before.draft)!==identity(next.draft)){await load();return;}
    state.service=next.service;
    if(byId('cx-service'))byId('cx-service').textContent=serviceLabel();
    if(byId('cx-status'))byId('cx-status').textContent=next.draft.status;
  }
  function validate(){
    if(!title()||!key())throw new Error('Choose a saved thread or enter its title and ID.');
    if(!selected&&threads().some(t=>t.thread_id===key()))throw new Error('Choose this ID in the saved thread list.');
  }
  function back(){return projectData?'#project/'+projectData.project.id:'';}
  async function action(op){
    if(op==='discard'){
      const d=state.draft;
      if(d?.text&&!confirm('Discard this unsaved capture?'))return;
      if(d?.project_id)retry={project_id:d.project_id,thread_id:d.thread_id,title:d.title};
      await api('codex_discard',{token:state.draft.token});
      if(d.project_id&&route==='#codex')location.hash='#codex/'+d.project_id;
      else await load();
      return;
    }
    if(op==='settings'){await api('codex_settings');return;}
    validate();
    const dest=target();
    if(op==='retitle'){
      const new_title=prompt('Enter the new Codex title for this thread ID. This changes only the local label. If meeting use is on, the updated label can accompany excerpts.',dest.title)?.trim();
      if(!new_title||new_title===dest.title)return;
      const t=selected,source=projectData.contexts.find(c=>c.kind==='codex'&&JSON.parse(c.detail).thread_id===t.thread_id);
      const renamed=await api('codex_retitle',{...dest,new_title});
      source.title=renamed.title;
      if(t===selected&&byId('cx-title')){
        t.title=renamed.title;
        byId('cx-title').value=t.title;
        byId('cx-thread').selectedOptions[0].textContent=t.title+' · …'+t.thread_id.slice(-6);
        byId('cx-review').checked=false;
      }
    }else if(op==='read'){
      const pane=byId('cx-read');
      if(pane.childElementCount){pane.replaceChildren();return;}
      const saved=await api('codex_view',dest);
      if(!pane.isConnected)return;
      const box=document.createElement('div');box.className='cx-excerpts';
      box.textContent=saved.passages.map(p=>p.locator+'\n'+p.text).join('\n\n');
      pane.append(box);
    }else if(op==='allow'||op==='pause'){
      const enabled=op==='allow';
      const ok=enabled?confirm('Use this thread in meetings? Relevant text and the title may go to OpenAI for assistance.'):
        confirm('Pause this source for future requests? Earlier answers and cards may still be included in meeting history.');
      if(!ok)return;
      const t=selected;
      await api('codex_access',{...dest,enabled});
      t.enabled=enabled;
      if(t===selected&&byId('cx-existing')){
        byId('cx-existing').innerHTML=summary(t);
        if(byId('cx-enable'))byId('cx-enable').checked=enabled;
        if(byId('cx-review'))byId('cx-review').checked=false;
        projectData.contexts.find(c=>c.title===t.title&&c.kind==='codex'&&JSON.parse(c.detail).thread_id===t.thread_id).enabled=Number(enabled);
      }
    }else if(op==='arm'||op==='photo'){
      if(byId('cx-text').value.trim()&&!confirm('Clear pasted text and start a new capture?'))return;
      await api('codex_'+op,{...dest,incremental:!!selected&&!!byId('cx-fast')?.checked});
      await load();
    }else if(op==='save'){
      const text=byId('cx-text').value;
      if(!text.trim())throw new Error('Enter some text first.');
      if(!byId('cx-review').checked)throw new Error('Review the text and destination before saving.');
      const replace=byId('cx-replace').checked;
      if(replace&&!confirm('Use only this capture for future retrieval from this thread? Earlier passages will stay available for old citations.'))return;
      const r=await api('codex_save',{...dest,text,token:state.draft?.token||'',enabled:byId('cx-enable').checked,
        replace,revision:selected?.revision||0});
      toast(`${r.added} added · ${r.matched} matched · ${r.active} active · ${r.enabled?'Meeting context':'On phone only'}`);
      openSharedProject='#project/'+dest.project_id;
      state=null;
      location.hash=openSharedProject;
    }
  }
  document.addEventListener('click',async e=>{
    const link=e.target.closest('[data-cx-target]');
    if(link?.dataset.cxTarget){requestedThread=link.dataset.cxTarget;return;}
    const b=e.target.closest('[data-cx]');
    if(!b||b.disabled)return;
    b.disabled=true;notice('');
    try{await action(b.dataset.cx);}catch(err){notice(err.message,true);}
    finally{if(b.isConnected)b.disabled=false;}
  });
  document.addEventListener('change',e=>{
    if(e.target.id==='cx-thread')pick(threads().find(t=>t.thread_id===e.target.value));
  });
  document.addEventListener('input',e=>{
    if(e.target.id==='cx-text')byId('cx-count').textContent=e.target.value.length.toLocaleString()+' characters';
    if(e.target.id.startsWith('cx-')&&e.target.id!=='cx-review'&&byId('cx-review'))byId('cx-review').checked=false;
  });
  function leave(){state=null;selected=null;projectData=null;}
  return {current, page, refresh, row, pendingLink, back, leave};
})();
