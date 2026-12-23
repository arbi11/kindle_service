'use strict';

// IDs and membership come from one native catalog. A document linked to two
// meetings keeps one selection, one estimated size and one output file.
(()=>{
 const kinds={audio:'Audio recording',transcript:'Transcript · Primary',original:'Original transcript',
  corrected:'Corrected transcript',enhanced:'Other full transcripts',
  discussion:'Assistant discussion',insights:'Suggestions & insights',references:'References & citations',
  metadata:'Meeting information',diagnostics:'Transcript diagnostics',attachment:'Meeting files',context:'Project context'};
 function size(bytes){
  if(bytes<1024)return bytes+' B';
  let i=0;
  while(bytes>=1024&&i<3){bytes/=1024;i++;}
  return Number(bytes.toFixed(bytes<10?1:0))+' '+['B','KB','MB','GB'][i];
 }
 function picker(name,title,options){
  return '<label>'+title+'<span class="picker"><select name="'+name+'">'+
   options.map(([value,label])=>'<option value="'+value+'">'+label+'</option>').join('')+
   '</select>'+icon('down',16)+'</span></label>';
 }
 function option(key,title,detail=''){
  return '<label class="export-row"><input type="checkbox" '+key+'>'+
   '<span>'+esc(title)+(detail?'<small>'+esc(detail)+'</small>':'')+'</span><span class="export-size"></span></label>';
 }
 function warnings({skipped,missing}){
  const warnings=[];
  if(skipped)warnings.push(skipped===1?'1 busy meeting skipped.':skipped+' busy meetings skipped.');
  if(missing)warnings.push(missing===1?'1 file unavailable.':missing+' files unavailable.');
  return warnings.length?'<p class="export-warning">'+esc(warnings.join(' '))+'</p>':'';
 }
 // Multiple calls can use the same automatic title on the same day.
 function names(records){
  const counts=new Map();
  for(const r of records)counts.set(r.title,(counts.get(r.title)||0)+1);
  return r=>counts.get(r.title)>1&&r.created_at?
   r.title+' · '+new Date(r.created_at).toLocaleString(undefined,{dateStyle:'short',timeStyle:'medium'}):r.title;
 }
 function contents(root,catalog,scope){
  const {items,meetings,projects}=catalog;
  const groups=[],all=items.map((_,i)=>i);
  const perMeeting=new Map(),perProject=new Map(),sessions=new Map();
  const projectName=names(projects);
  function add(map,key,i){
   if(!map.has(key))map.set(key,[]);
   map.get(key).push(i);
  }
  for(const m of meetings)add(sessions,m.project_id,m);
  for(const i of all){
   add(perProject,items[i].project_id,i);
   for(const id of items[i].meeting_ids)add(perMeeting,id,i);
  }
  function groupKey(list){return 'data-group="'+(groups.push(list)-1)+'"';}
  function detailGroup(list,title,html){
   if(!list.length)return '';
   const key=groupKey(list);
   return '<div class="export-group"><label class="export-check">'+
    '<input type="checkbox" '+key+' aria-label="Select all in '+esc(title)+'"></label>'+
    '<details><summary><span>'+esc(title)+'</span><small></small>'+icon('next',16)+'</summary>'+
    '<div class="export-nested">'+html+'</div></details></div>';
  }
  function itemRow(i){
   const item=items[i],detail=[];
   if(item.partial)detail.push('Partial transcript');
   if(item.kind==='diagnostics')detail.push('Clip status, retry history and gaps at reply · no text or audio');
   if(item.meeting_ids.length>1)detail.push('Shared by '+item.meeting_ids.length+' meetings · exported once');
   return option('data-item="'+i+'"',item.title||kinds[item.kind],detail.join(' · '));
  }
  function meetingRows(list){
   const files=list.filter(i=>items[i].kind==='attachment');
   return list.filter(i=>items[i].kind!=='attachment').map(itemRow).join('')+
    detailGroup(files,'Meeting files',files.map(itemRow).join(''));
  }
  function projectRows(project){
   const list=perProject.get(project.id)||[];
   const context=list.filter(i=>items[i].kind==='context');
   const calls=sessions.get(project.id)||[],meetingName=names(calls);
   const rows=calls.map(m=>{
    const entries=perMeeting.get(m.id)||[];
    return detailGroup(entries,meetingName(m),meetingRows(entries));
   }).join('')+detailGroup(context,'Project context',context.map(itemRow).join(''));
   return scope==='project'?rows:detailGroup(list,projectName(project),rows);
  }
  const selectAll=option(groupKey(all),'Select all');
  const byType=scope==='meeting'?'':'<details class="export-types"><summary>By type '+icon('down',16)+'</summary>'+
   Object.entries(kinds).map(([kind,title])=>{
    const entries=all.filter(i=>items[i].kind===kind);
    return entries.length?option(groupKey(entries),title):'';
   }).join('')+'</details>';
  const formats=(items.some(i=>i.applies_text_format)?picker('text','Text format',[['txt','Plain text'],['md','Markdown']]):'')+
   (items.some(i=>i.kind==='audio')?picker('audio','Audio format',[['m4a','M4A'],['wav','WAV']]):'');
  root.innerHTML='<div class="export-scroll"><fieldset>'+warnings(catalog)+
   '<div class="export-master">'+selectAll+byType+'</div>'+
   (scope==='meeting'?meetingRows(all):projects.map(projectRows).join(''))+
   (formats?'<div class="export-formats">'+formats+'</div>':'')+'</fieldset></div>'+
   '<div class="export-foot"><div id="export-status" role="status"></div>'+
   '<div class="export-buttons"><button type="button" data-deliver="save">Save to device</button>'+
   '<button type="button" class="secondary" data-deliver="share">Share</button></div></div>';
  return groups;
 }
 let delivering=false;
 function bind(root,catalog,scope,id,groups){
  const {items}=catalog,selected=new Set();
  const choices=Array.from(root.querySelectorAll('input[type=checkbox]'));
  const actions=root.querySelectorAll('[data-deliver]');
  const status=root.querySelector('#export-status');
  const controls=root.querySelector('fieldset');
  const audio=root.querySelector('select[name=audio]'),text=root.querySelector('select[name=text]');
  const bytes=i=>Number((items[i].kind==='audio'&&audio?.value==='wav'?items[i].wav_bytes:items[i].bytes)||0);
  function update(){
   for(const el of choices){
    if(el.hasAttribute('data-item')){
     const i=Number(el.dataset.item);
     el.checked=selected.has(i);
     const counter=el.parentElement.querySelector('.export-size');
     if(!counter.textContent||items[i].kind==='audio')counter.textContent=size(bytes(i));
    }else{
     const list=groups[el.dataset.group];
     const count=list.reduce((total,i)=>total+Number(selected.has(i)),0);
     el.checked=count===list.length;
     el.indeterminate=count>0&&!el.checked;
     const counter=el.closest('.export-group')?.querySelector('summary small')||el.parentElement.querySelector('.export-size');
     const label=count+' / '+list.length;
     if(counter.textContent!==label)counter.textContent=label;
    }
   }
   for(const action of actions)action.disabled=selected.size===0;
   const total=Array.from(selected).reduce((n,i)=>n+bytes(i),0);
   const delivery=selected.size>2?' before ZIP':selected.size===2?' · Separate files':'';
   status.classList.remove('inline-error');
   status.textContent=selected.size?selected.size+(selected.size===1?' file':' files')+' · ≈ '+size(total)+delivery:'Choose what to export';
  }
  controls.addEventListener('change',e=>{
   const el=e.target;
   if(el.type==='checkbox'){
    const indices=el.hasAttribute('data-item')?[Number(el.dataset.item)]:groups[el.dataset.group];
    for(const i of indices)el.checked?selected.add(i):selected.delete(i);
   }
   update();
  });
  update();
  for(const button of actions)button.addEventListener('click',async()=>{
   if(delivering||!selected.size)return;
   delivering=true;
   controls.disabled=true;
   for(const action of actions)action.disabled=true;
   status.classList.remove('inline-error');
   status.textContent='Preparing export…';
   const open=()=>root.isConnected&&$('#meeting-sheet').open;
   try{
    const result=await api('export_files',{scope,id,items:items.filter((_,i)=>selected.has(i)).map(item=>item.id),
     audio:audio?.value||'m4a',text:text?.value||'txt',action:button.dataset.deliver});
    if(result.cancelled){if(open())update();return;}
    if(open())$('#meeting-sheet').close();
    toast(result.message||'Export ready');
   }catch(error){
    if(open()){
     status.classList.add('inline-error');
     status.textContent=error.message;
    }else notice(error.message,true);
   }finally{
    delivering=false;
    controls.disabled=false;
    for(const action of actions)action.disabled=false;
   }
  });
 }
 window.showExport=async(scope,id='')=>{
  const title={meeting:'Export meeting',project:'Export project',all:'Export library'}[scope];
  sheet('export',title,'<div id="export-panel"><p class="muted" role="status">Loading files…</p></div>');
  const root=$('#export-panel');
  if(delivering){root.textContent='An export is already in progress.';return;}
  try{
   const catalog=await api('export_catalog',{scope,id});
   if(!root.isConnected||!$('#meeting-sheet').open)return;
   if(!catalog.items.length){
    root.innerHTML=warnings(catalog)+'<p class="muted">No files available to export.</p>';
    return;
   }
   const groups=contents(root,catalog,scope);
   bind(root,catalog,scope,id,groups);
  }catch(error){
   if(root.isConnected&&$('#meeting-sheet').open)
    root.innerHTML='<p class="inline-error" role="alert">'+esc(error.message)+'</p>';
  }
 };
})();
