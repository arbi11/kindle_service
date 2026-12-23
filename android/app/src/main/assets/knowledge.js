'use strict';
// Keep access in the meeting. A source can be visible for preview while excluded from model requests.
function sourceInfo(c){
 try{return JSON.parse(c.detail)||{};}catch{return {};}
}
function fileTotal(){return (session.files?.length||0)+(session.project_files?.length||0);}
function knowledgeGroups(files){
 const grouped={Meeting:[],Project:[],Chats:[]};
 for(const [scope,items] of [['Meeting',files],['Project',session.project_files||[]]]){
  for(const c of items){
   const isChat=c.kind==='chat'&&!!(sourceInfo(c).messages||c.url);
   grouped[isChat?'Chats':scope].push({...c,scope:scope.toLowerCase()});
  }
 }
 const label=scope=>contextEnabled(scope)?'On':'Off';
 const groups=Object.entries(grouped).map(([title,items])=>{
  const state=title==='Chats'?'':label(title.toLowerCase());
  return '<section class="kb-group"><h3>'+title+' · '+items.length+
   (state?'<span>'+state+'</span>':'')+'</h3>'+items.map(c=>contextFile(c,false,title==='Chats'?
     (c.scope==='meeting'?'Meeting':'Project')+' '+label(c.scope).toLowerCase():'')).join('')+'</section>';
 }).join('');
 return groups+(fileTotal()?'':'<div class="no-files">'+icon('clip',26)+'<strong>No meeting files yet</strong><span>PDF, Word, PowerPoint, Excel, CSV, HTML, text, Markdown or images</span></div>');
}
function markdownLabel(c){
 switch(c.markdown){
  case 'pending':return 'Preparing Markdown';
  case 'ready':return c.indexing?'Markdown · basic search':'Markdown ready';
  case 'saved_text':return 'Markdown from saved text';
  case 'failed':return 'Conversion failed';
  default:return c.indexing?'Indexing · search available':c.first_id?'Ready':'Needs attention';
 }
}
function markdownNote(c){
 switch(c.markdown){
  case 'pending':return 'Preparing Markdown on this phone. You can still use the saved text.';
  case 'ready':return c.indexing?'Markdown ready. Basic search is available.':'Markdown ready for search and export on this phone.';
  case 'saved_text':return 'Couldn’t read the original again. Markdown uses the saved text.';
  case 'failed':return 'Conversion failed. Your saved text and citations are still available.';
  default:return '';
 }
}
function sourceTools(s){
 const c=s.document;
 if(!c)return '';
 // Ordinals are permanent citation IDs. A new extraction can begin after the last old passage.
 const d=sourceInfo(c),first=Number(c.first_ordinal)||1,page=Number(s.ordinal)-first+1,total=Number(c.passages);
 const step=(n,label)=>'<button class="plain" '+(n<1||n>total?'disabled':'data-file="ctx_'+esc(c.id)+'_'+(first+n-1)+'"')+'>'+label+'</button>';
 const method=[d.method,d.coverage,c.created_at?new Date(c.created_at).toLocaleString():'',d.last_locator?'Through '+d.last_locator:''].filter(Boolean).join(' · ');
 const note=markdownNote(c),retry=c.markdown==='failed'||c.markdown==='saved_text';
 const historical=c.historical?'<div class="kb-actions"><span class="meta">Earlier citation</span>'+
  (c.current_id?'<button class="plain" data-file="'+esc(c.current_id)+'">Open current version</button>':'')+'</div>':'';
 return '<section class="kb-source" data-id="'+esc(c.id)+'" data-passage="'+esc(s.id)+'" data-markdown="'+esc(c.markdown)+'">'+
  historical+
  (total>1?'<div class="kb-pager">'+step(page-1,'Previous')+'<span>'+page+' / '+total+'</span>'+step(page+1,'Next')+'</div>':'')+
  (!c.historical&&method?'<p class="meta">'+esc(method)+'</p>':'')+
  (!c.historical&&d.warning?'<p class="source-alert">'+esc(d.warning)+'</p>':'')+
  (note?'<p class="meta kb-state">'+esc(note)+'</p>':'')+
  '<div class="kb-actions">'+(retry?'<button class="plain" data-kb="retry-markdown">Retry conversion</button>':'')+
  '<button class="plain" data-kb="md">'+(c.historical?'Save current Markdown':'Save Markdown')+'</button>'+
  (c.original?'<button class="plain" data-kb="original">Save original</button>':'')+
  (c.shared||c.original&&c.kind!=='chat'?'<button class="plain" data-kb="refresh">'+
    (c.shared?'Refresh link':['pptx','pdf','image'].includes(c.kind)?'Reprocess with OCR':'Reprocess')+'</button>':'')+
  '</div><p role="status" class="meta"></p></section>';
}
// Refresh only pending rows. Keep the selected citation, draft forms and the user's scroll position.
async function refreshProjectMarkdown(page){
 const details=$('#context-details[open]');
 if(!details||!page?.contexts)return;
 if(!page.contexts.some(c=>c.markdown==='pending'))return refreshMarkdownPreview(page.contexts);
 const next=await api('project',{id:page.project.id});
 if(!details.isConnected||page!==project||loading)return;
 const rows=new Map([...details.querySelectorAll('.source-row[data-file]')].map(el=>[el.dataset.file,el]));
 const sources=new Map(next.contexts.map(c=>[c.id,c]));
 page.contexts=page.contexts.map(c=>{
  const updated=sources.get(c.id),el=rows.get(c.first_id);
  if(c.markdown!=='pending'||!updated||updated.markdown==='pending'||!el)return c;
  el.outerHTML=contextFile(updated,true);
  return updated;
 });
 await refreshMarkdownPreview(page.contexts);
}
async function refreshMarkdownPreview(files,otherFiles){
 const box=$('#source-dialog[open] .kb-source[data-markdown=pending]');
 if(!box||box.hasAttribute('aria-busy'))return;
 const match=c=>c.id===box.dataset.id;
 const source=files?.find(match)||otherFiles?.find(match);
 if(!source||source.markdown==='pending')return;
 const latest=await api('source',{id:box.dataset.passage});
 if(box.isConnected&&$('#source-dialog').open&&!box.hasAttribute('aria-busy'))box.outerHTML=sourceTools(latest);
}
async function knowledgeTransfer(button,key){
 const box=button.closest('.kb-source'),message=box.querySelector('[role=status]');
 const meeting=key.startsWith('#meeting/'),action=button.dataset.kb;
 const args={project_id:meeting?session.meeting.project_id:project.project.id,source_id:box.dataset.id};
 if(meeting)args.meeting_id=session.meeting.id;
 const controls=box.querySelectorAll('button');
 controls.forEach(b=>b.disabled=true);
 box.setAttribute('aria-busy','true');
 try{
  if(action==='retry-markdown'){
   const result=await api('retry_markdown',args);
   if(route!==key||!result.queued)return;
   box.dataset.markdown='pending';
   box.querySelector('.kb-state').textContent=markdownNote({markdown:'pending'});
   button.remove();
   if(!meeting){
    const item=project.contexts.find(c=>c.id===args.source_id);
    if(item){
     item.markdown='pending';
     const row=[...document.querySelectorAll('#context-details [data-file]')].find(el=>el.dataset.file===item.first_id);
     if(row)row.outerHTML=contextFile(item,true);
    }
   }
   message.textContent='Retry queued.';
   return;
  }else if(action==='refresh'){
   message.textContent='Checking for changes…';
   const result=await api('refresh_source',args);
   if(route!==key)return;
   message.textContent=result.changed?'New version available in Files. Previous citations still work.':'Already up to date.';
   if(meeting)await poll();else await refreshProjectContext();
  }else{
   message.textContent='Preparing file…';
   const result=await api('export_knowledge',{...args,action:'save',original:action==='original'});
   message.textContent=result?.cancelled?'':'Saved';
  }
 }catch(e){message.textContent=e.message;}
 finally{box.removeAttribute('aria-busy');controls.forEach(b=>b.disabled=!b.hasAttribute('data-kb')&&!b.hasAttribute('data-file'));}
}
async function reviewAccess(key){
 const project_id=project.project.id,rows=await api('context_review',{project_id});
 if(route!==key)return;
 sheet('context-review','Review file access',rows.length?
  '<p class="meta">These meetings exclude some files. Select only the meetings where both groups should be available to the assistant, including chats.</p>'+
  '<button class="plain" data-select-all>Select all</button>'+
  rows.map((m,i)=>'<label class="kb-check"><input type="checkbox" value="'+i+'"><span>'+esc(meetingLabel(m))+
   '<small>'+esc(meetingDetails(m,false))+' · '+[!m.meeting_context?'Meeting off':'',!m.project_context?'Project off':''].filter(Boolean).join(' · ')+'</small></span></label>').join('')+
  '<p class="inline-error" role="alert"></p><button class="wide" data-enable disabled>Enable both for selected meetings</button>':
  '<p>Both groups are enabled for every meeting in this project.</p>');
 if(!rows.length)return;
 const root=$('#sheet-content'),controls=[...root.querySelectorAll('input')],save=root.querySelector('[data-enable]');
 const update=()=>{save.disabled=!controls.some(el=>el.checked);};
 controls.forEach(el=>el.addEventListener('change',update));
 root.querySelector('[data-select-all]').onclick=()=>{controls.forEach(el=>el.checked=true);update();};
 save.onclick=async()=>{
  const meetings=controls.filter(el=>el.checked).map(el=>{
   const {id,meeting_context,project_context}=rows[el.value];return {id,meeting_context,project_context};
  });
  save.disabled=true;
  try{
   const result=await api('context_enable',{project_id,meetings});
   if(key===route&&save.isConnected){$('#meeting-sheet').close();toast('File access updated for '+result.updated+' meeting(s).');}
  }catch(e){if(save.isConnected){root.querySelector('[role=alert]').textContent=e.message;update();}}
 };
}
function reviewNotes(rows){
 const kind={commitment:'Commitment',decision:'Decision',question:'Question',constraint:'Constraint',disagreement:'Disagreement'};
 const states={tentative:'Proposed',open:'Open',partial:'Partial',confirmed:'Confirmed',resolved:'Resolved'};
 const group=n=>n.prior_transcript?4:n.state==='resolved'?3:n.kind==='constraint'?2:n.state==='confirmed'&&n.user_reviewed?0:1;
 const groups=['Reviewed decisions & commitments','Proposals, drafts & open issues','Constraints','Resolved','Earlier transcript'];
 let body='';
 for(let i=0;i<groups.length;i++){
  const notes=rows.filter(n=>group(n)===i);
  if(!notes.length)continue;
  body+='<h3>'+groups[i]+'</h3>';
  for(const n of notes){
   const label=n.state==='tentative'&&n.kind==='commitment'?'Proposed next step':kind[n.kind];
   body+='<article class="kb-note"><div class="meta">'+esc(label)+' · '+esc(n.state==='confirmed'&&!n.user_reviewed?'Draft':states[n.state])+
    (n.prior_transcript?' · Earlier transcript · Review again':n.user_reviewed?' · Reviewed':' · Check source')+'</div><div>'+esc(n.text)+'</div><div class="kb-actions">'+
    n.citation_ids.map((id,j)=>'<button class="plain" data-file="'+esc(id)+'">Source '+(j+1)+'</button>').join('')+
    '<button class="plain" data-correct="'+rows.indexOf(n)+'">Review</button></div></article>';
  }
 }
 sheet('review-notes','Decisions & next steps',body?
  '<p class="meta">Check draft notes against the linked passages. A target date alone doesn’t establish a commitment.</p>'+body:
  '<p>No supported notes yet. Notes come from live suggestions and use the enabled files.</p>');
 for(const b of document.querySelectorAll('[data-correct]'))b.onclick=()=>{
  const n=rows[b.dataset.correct];
  sheet('review-note','Review note','<label for="note-text">Summary</label><textarea id="note-text" maxlength="240" rows="4">'+esc(n.text)+'</textarea>'+
   '<label for="note-state">Status</label><select id="note-state">'+Object.entries(states).map(([v,label])=>option(v,label,n.state)).join('')+'</select>'+
   '<p class="meta">Your edit stays on this phone. Library backups exclude these notes.</p><p role="alert" class="inline-error"></p>'+
   '<div class="actions"><button class="secondary" data-cancel-note>Cancel</button><button data-save-note>Save review</button></div>');
  $('[data-cancel-note]').onclick=()=>reviewNotes(rows);
  const save=$('[data-save-note]');
  save.onclick=async()=>{
   save.disabled=true;
   try{
    const updated=await api('edit_takeaway',{meeting_id:session.meeting.id,key:n.key,revision:n.revision,
     text:$('#note-text').value,state:$('#note-state').value});
    if(save.isConnected&&$('#meeting-sheet').open)reviewNotes(updated);
   }catch(e){if(save.isConnected){$('#sheet-content [role=alert]').textContent=e.message;save.disabled=false;}}
  };
 };
}
async function knowledgeClick(button){
 const key=route;
 button.disabled=true;
 try{
  switch(button.dataset.kb){
   case 'review':return await reviewAccess(key);
   case 'access':return showPrompts();
   case 'notes':{
    const rows=await api('meeting_takeaways',{meeting_id:session.meeting.id});
    if(key===route&&button.isConnected&&$('#meeting-sheet').open)reviewNotes(rows);
    return;
   }
   case 'retry':{
    // Supply a draft, never submit a paid question or enable a file group implicitly.
    const q=shownQuestions().at(-1);
    if(!q)return;
    const input=$('#question');
    if(input.value.trim()){toast('Finish your current draft first.');return;}
    $('#meeting-sheet').close();
    input.value=q.question;input.dispatchEvent(new Event('input'));input.focus();return;
   }
   default:await knowledgeTransfer(button,key);
  }
 }catch(e){if(route===key){$('#meeting-sheet').close();notice(e.message,true);}}
 finally{if(button.isConnected)button.disabled=false;}
}
