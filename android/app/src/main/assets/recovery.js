'use strict';
// The recorder's clips are the only targets for selection. A whole-meeting
// pass has its own timestamps and never changes those clip boundaries.
const recovery=(()=>{
 let generation=0,book=null,fetching=null,preview='',copy=null,openGaps=new Set();
 let selection=new Set(),player=null,dismissed=false,review=null,sending=false;
 const modal=()=>document.getElementById('meeting-sheet');
 function available(){
  const m=session?.meeting;
  return Number.isSafeInteger(m?.transcript_revision)&&m.duration>=.09999999&&!m.capture_active&&
   ['done','paused','error','interrupted'].includes(m.status)&&!(m.mode==='import'&&!m.prepared);
 }
 function reason(c){
  const labels={signal:'No signal',quiet:'Likely silence',possible_speech:'Possible speech · no words',empty:'No words returned',
   short:'Clip too short',exhausted:'Retries exhausted',failed:c.transcribed?'Retries exhausted':'Transcription stopped',pending:'Awaiting transcription',
   retrying:(c.paused||session?.meeting?.retry_paused)?'Retry paused':'Retrying transcription',
   low_input:'Very low input',echo:'Possible echo',no_speech:'Marked as no speech',unreliable:'Marked as unreliable'};
  return labels[c.mark||c.reason]||(c.transcribed?'No transcript':'Awaiting transcription…');
 }
 const timestamp=n=>clock(n).padStart(5,'0');
 const span=c=>timestamp(c.start)+'–'+timestamp(c.end);
 function retryBanner(){
  const m=session?.meeting;
  if(!m||!(m.capture_active||['processing','importing'].includes(m.status)))return '';
  const n=Number(m.retry_count),failed=Number(m.failed_count);
  if(n>0&&m.next_retry_at>0&&!m.retry_paused){
   const when=m.next_retry_at>Date.now()?' at '+new Date(m.next_retry_at).toLocaleTimeString(undefined,
    {hour:'2-digit',minute:'2-digit',second:'2-digit'}):' now';
   return '<p class="tx-retry" role="status">Audio saved · Retrying '+n+(n===1?' clip':' clips')+esc(when)+'</p>';
  }
  return failed>0?'<p class="tx-retry">Retries exhausted · Review '+failed+(failed===1?' clip':' clips')+' after recording</p>':'';
 }
 function coverage(q){
  let a=q?.audio_coverage;
  if(typeof a==='string')try{a=JSON.parse(a);}catch{return '';}
  if(!Array.isArray(a?.gaps)||!a.gaps.some(c=>!['quiet','signal','no_speech'].includes(c.reason)))return '';
  return '<details class="tx-coverage"><summary>Incomplete transcript at reply</summary>'+
   (a.gap_count>a.gaps.length?'Latest '+a.gaps.length+' of '+a.gap_count+' gaps<br>':'')+
   a.gaps.map(c=>span(c)+' · '+esc(reason(c))).join('<br>')+'</details>';
 }
 const modelName=model=>model==='scribe_v3'?'Scribe v3':'GPT-Transcribe';
 // Same rounding tolerance as TranscriptStore for 100 ms clips.
 const eligible=c=>c.end-c.start>=.09999999;
 const gaps=()=>book.clips.filter(c=>eligible(c)&&(c.mark==='unreliable'||!c.mark&&!(c.fix||c.text||'').trim()));
 const duration=clips=>clips.reduce((sum,c)=>sum+c.end-c.start,0);
 const clipById=id=>book.clips.find(c=>c.id===id);
 const busy=()=>sending||session.meeting.enhancing;
 const isBase=version=>version==='corrected'||version==='original';
 function stop(){
  if(!player)return;
  const {button,audio}=player;
  player=null;
  audio.pause();audio.removeAttribute('src');audio.load();
  if(button.isConnected){button.innerHTML=icon('play');button.setAttribute('aria-pressed','false');}
 }
 function reset(){
  generation++;stop();
  book=fetching=copy=review=null;preview='';
  selection.clear();openGaps.clear();dismissed=sending=false;
 }
 function invalidate(){
  const dialog=modal();
  if(!sending&&dialog.open&&(dialog.dataset.page?.startsWith('tx-')||dialog.dataset.page==='names')){
   dialog.close();notice('Transcript changed. Reopen the menu to review it.');
  }
  reset();
 }
 function menu(){
  if(!available())return '';
  return '<button class="prompt-choice" data-tx="enhance" '+(busy()?'disabled':'')+'>'+icon('spark')+
   (busy()?'Enhancing transcript…':'Enhance transcript')+'</button>';
 }
 function summary(){
  const m=session.meeting,el=$('#gap-summary');
  el.hidden=view!=='all'||!available()||dismissed||!m.gap_count||!isBase(m.primary);
  if(el.hidden)return;
  el.className='tx-gap-summary';
  el.innerHTML='<button data-tx="gaps">'+icon('wave',16)+'<span>'+m.gap_count+
   (m.gap_count===1?' gap':' gaps')+' · '+timestamp(m.gap_seconds)+'</span><strong>Review gaps</strong></button>'+
   '<button data-tx="enhance" '+(busy()?'disabled':'')+'>Enhance</button>'+
   '<button data-tx="dismiss" aria-label="Dismiss gaps">'+icon('close',16)+'</button>';
 }
 function status(message){
  const target=$('#meeting-sheet[open] #tx-status');
  if(target){target.classList.add('library-error');target.textContent=message;}
  else notice(message,true);
 }
 async function loadBook(){
  if(!available())return;
  if(book)return book;
  if(fetching)return fetching;
  const tag=generation,id=session.meeting.id;
  fetching=(async()=>{
   try{
    const data=await api('transcripts',{id});
    if(tag!==generation)return;
    if(data.revision!==session.meeting.transcript_revision){await poll();return;}
    const version=preview||data.primary;
    const next=isBase(version)?null:await api('transcript_version',{id,version});
    if(tag!==generation)return;
    preview=version;book=data;copy=next;
    if(view==='transcript')renderFeed({follow:!copy,top:0});
    return book;
   }finally{if(tag===generation)fetching=null;}
  })();
  return fetching;
 }
 // A new primary affects All and the assistant. Merely looking at a
 // different version in Transcript keeps both unchanged.
 async function display(version,scroll={top:0}){
  const tag=generation;
  const next=isBase(version)?null:await api('transcript_version',{id:session.meeting.id,version});
  if(tag!==generation)return;
  modal().close();stop();copy=next;preview=version;
  selection.clear();openGaps.clear();
  if(view!=='transcript')setLayout('transcript');
  renderFeed(scroll);
 }
 function label(version){
  if(version==='original')return 'Original';
  if(version==='corrected')return 'Corrected';
  const saved=book.versions.find(v=>v.id===version);
  const same=book.versions.filter(v=>v.model===saved.model).sort((a,b)=>a.created_at-b.created_at);
  return modelName(saved.model)+(same.length>1?' #'+(same.indexOf(saved)+1):'');
 }
 function versions(){
  const words=book.clips.filter(c=>!c.mark&&c.text?.trim()).length;
  const choices=[{id:'original',hint:words+' of '+book.clips.length+' clips with words'}];
  if(book.clips.some(c=>c.fix))choices.push({id:'corrected',hint:'Original with applied corrections'});
  for(const v of book.versions){
   const hint=new Date(v.created_at).toLocaleString(undefined,{month:'short',day:'numeric',hour:'numeric',minute:'2-digit'});
   choices.push({id:v.id,hint});
  }
  sheet('tx-versions','Transcript versions',choices.map(v=>
   '<button class="prompt-choice" data-tx="version" data-id="'+esc(v.id)+'" aria-pressed="'+(v.id===preview)+'">'+
   '<div>'+esc(label(v.id))+'<small>'+esc(v.hint)+'</small></div>'+
   (v.id===book.primary?'<span>Primary</span>':'')+(v.id===preview?icon('done'):'')+'</button>').join('')+
   '<p class="meta">The primary version appears in All, exports and future answers. Previous answers stay unchanged. Select clips from Original or Corrected.</p>');
 }
 function toolbar(el){
  el.hidden=false;
  if(!book){el.innerHTML='<button data-tx="load">Load transcript</button>';return;}
  const n=selection.size;
  if(n){
   el.innerHTML='<button data-tx="clear" aria-label="Clear selection">'+icon('close')+'</button>'+
    '<span class="meta">'+n+' selected</span><button data-tx="selected" '+(busy()?'disabled':'')+'>Retranscribe '+icon('next',16)+'</button>';
   return;
  }
  el.innerHTML='<button data-tx="versions" aria-label="Transcript versions, '+esc(label(preview))+'"><span>'+esc(label(preview))+'</span>'+icon('down',16)+'</button>'+
   (copy?.turns.some(t=>t.speaker)?'<button data-tx="names" aria-label="Speaker names">'+icon('edit',15)+' Speakers</button>':'')+
   '<button data-tx="enhance" '+(busy()?'disabled':'')+'>'+icon('spark',15)+(busy()?'Running…':'Enhance')+'</button>';
 }
 function playButton(c){
  return '<button class="tool" data-tx="play" data-id="'+esc(c.id)+'" aria-label="Play '+span(c)+'" aria-pressed="false">'+icon('play')+'</button>';
 }
 function check(c){
  return '<input type="checkbox" data-clip="'+esc(c.id)+'" aria-label="Select '+span(c)+'" '+
   (selection.has(c.id)?'checked ':'')+(!eligible(c)?'disabled':'')+'>';
 }
 function gapRow(list){
  const first=list[0],range=span({start:first.start,end:list.at(-1).end});
  const open=openGaps.has(first.id),why=reason(first);
  const flagged=list.some(c=>c.raw_text&&!c.mark);
  const caption=flagged?'Review flagged text':list.some(c=>c.reason==='possible_speech'&&!c.mark)?'Possible speech · review':list.every(c=>reason(c)===why)?why:'No transcript';
  const all=list.filter(eligible);
  return '<section class="tx-gap" data-feed-id="'+esc(first.id)+'"><button data-tx="gap" data-id="'+esc(first.id)+
   '" aria-expanded="'+open+'"><time>'+range+'</time><span>'+esc(caption)+'</span>'+icon(open?'up':'down',17)+'</button>'+
   (open?'<div class="tx-list">'+list.map(c=>'<div><label>'+check(c)+'<time>'+span(c)+'</time>'+
    (caption!==reason(c)?'<small>'+esc(reason(c))+'</small>':'')+'</label>'+
    '<button class="plain" data-tx="clip" data-id="'+esc(c.id)+'" aria-label="Review '+span(c)+'">'+
    (c.raw_text||c.mark?'Review':icon('next',16))+'</button>'+playButton(c)+'</div>').join('')+
    (all.length?'<div class="tx-actions"><button class="plain" data-tx="group">'+
     (all.every(c=>selection.has(c.id))?'Deselect all':'Select all')+'</button>'+
     '<button class="plain" data-tx="retry-group" '+(busy()?'disabled':'')+'>'+
     (selection.size?'Retranscribe selected':'Retranscribe group')+'</button></div>':'')+'</div>':'')+'</section>';
 }
 function transcript(){
  if(!book){
   loadBook().catch(e=>status(e.message));
   return '<p class="meta" role="status">Opening transcript…</p>';
  }
  let html='';
  if(review)html+='<button class="plain wide" data-tx="review">Review pending results '+icon('next')+'</button>';
  if(preview!==book.primary)html+='<div class="tx-preview"><span>Preview</span><button class="plain" data-tx="primary">'+
   icon('done',15)+'Use as primary</button></div>';
  if(copy)return html+enhancedRows(copy);
  let group=[];
  for(const c of book.clips){
   const changed=preview==='corrected'&&c.fix;
   const text=c.mark?'':changed?c.fix:c.text;
   if(group.length&&((group[0].mark==='no_speech')!==(c.mark==='no_speech'))){html+=gapRow(group);group=[];}
   if(!text?.trim()){group.push(c);continue;}
   if(group.length){html+=gapRow(group);group=[];}
   html+='<div class="transcript tx-row" data-feed-id="'+esc(c.id)+'">'+
    (selection.size?check(c):'')+'<button data-tx="clip" data-id="'+esc(c.id)+'" aria-label="Clip '+span(c)+'">'+
    '<time>'+timestamp(c.start)+'</time></button><span>'+esc(text)+(changed?' <small>Corrected</small>':'')+'</span></div>';
  }
  if(group.length)html+=gapRow(group);
  return html||'<p class="empty">No recorded clips available.</p>';
 }
 function redraw(){
  stop();
  renderFeed({...position($('#assistant-feed')),follow:false});
 }
 function play(button){
  const same=player?.button===button;
  stop();
  if(same)return;
  const id=button.dataset.id;
  if(!clipById(id)||!id.startsWith('seg_'+session.meeting.id+'_'))throw Error('Clip unavailable.');
  const audio=new Audio('https://appassets.androidplatform.net/audio/'+encodeURIComponent(id));
  player={button,audio};
  button.innerHTML='<svg aria-hidden="true" width="18" height="18" viewBox="0 0 24 24" fill="currentColor"><path d="M6 4h4v16H6zm8 0h4v16h-4z"/></svg>';
  button.setAttribute('aria-pressed','true');
  audio.onended=()=>{if(player?.audio===audio)stop();};
  audio.onerror=()=>{if(player?.audio===audio){stop();status('This clip could not be played. Check your saved audio.');}};
  audio.play().catch(audio.onerror);
 }
 const textBlock=(title,text)=>'<div class="tx-text"><small>'+esc(title)+'</small>'+esc(text)+'</div>';
 function clipSheet(c){
  const clipAction=(action,label,mark='')=>'<button class="plain" data-tx="'+action+'" data-id="'+esc(c.id)+
   '" data-mark="'+mark+'" '+(busy()?'disabled':'')+'>'+label+'</button>';
  const original=c.raw_text?textBlock(reason({...c,mark:''})+' · held for review',c.raw_text):
   textBlock('Original',c.text||reason({...c,mark:''}));
  const accept=c.raw_text&&!c.fix&&!c.mark?'<p class="meta">Listen first. Accepting adds this text to Corrected and makes it primary.</p>'+
   clipAction('accept','Accept text'):'';
  const marks=!c.transcribed?'':c.mark?'<p class="meta">'+esc(reason(c))+' · hidden from Original and Corrected.</p>'+
   clipAction('mark','Undo mark'):'<p class="meta">Hide this clip from Original and Corrected. You can undo this.</p>'+
   '<div class="row">'+clipAction('mark','No speech','no_speech')+clipAction('mark','Unreliable','unreliable')+'</div>';
  sheet('tx-clip',span(c),'<div class="tx-list"><div><strong>Saved audio</strong>'+playButton(c)+'</div></div>'+
   (c.attempts?'<p class="meta">'+Number(c.attempts)+(c.attempts===1?' processing attempt':' processing attempts')+'</p>':'')+
   original+accept+(c.fix?textBlock('Corrected · '+modelName(c.fix_model),c.fix)+
    clipAction('undo',icon('history',16)+'Undo correction'):'')+marks+
   '<p id="tx-status" class="meta" role="status"></p><div class="actions">'+
   '<button class="secondary" data-tx="multi" data-id="'+esc(c.id)+'" '+(!eligible(c)?'disabled':'')+'>Select multiple</button>'+
   '<button data-tx="one" data-id="'+esc(c.id)+'" '+(busy()||!eligible(c)?'disabled':'')+'>Retranscribe</button></div>');
 }
 function rangesText(clips){
  const ranges=[];
  for(const c of clips){
   const last=ranges.at(-1);
   if(last&&last.end===c.start)last.end=c.end;
   else ranges.push({start:c.start,end:c.end});
  }
  return ranges.slice(0,2).map(span).join(' · ')+(ranges.length>2?' · +'+(ranges.length-2)+' more':'');
 }
 function choose(scope,clips=[]){
  if(!book||busy())return;
  if(review){showReview();return;}
  const missing=gaps(),m=session.meeting;
  // Freeze the selection shown on this confirmation, including every
  // individual gap clip, even if the user has a selection behind the sheet.
  const ranges={clips,gaps:missing,full:[]};
  const prior=new Map();
  for(let i=1;i<book.clips.length;i++){
   const c=book.clips[i],prev=book.clips[i-1];
   if(prev.ordinal+1===c.ordinal&&Math.abs(prev.end-c.start)<=.001&&prev.transcribed&&
      prev.text?.trim()&&!prev.mark&&!prev.fix&&eligible(prev)&&c.end-c.start>=.19999999)
    prior.set(c.id,{id:prev.id,seconds:Math.min(1,prev.end-prev.start,(c.end-c.start)/2)});
  }
  const leads=mode=>ranges[mode].map(c=>prior.get(c.id)).filter(Boolean);
  const radio=(id,title,amount)=>
   '<label class="tx-scope"><input type="radio" name="scope" value="'+id+'" '+
   (scope===id?'checked ':'')+(id!=='full'&&!ranges[id].length?'disabled':'')+'>'+
   title+'<time>'+timestamp(amount)+'</time></label>';
  sheet('tx-confirm','Enhance transcript',
   '<fieldset id="tx-options"><legend class="sr">Audio selection</legend>'+
   radio('full','Entire meeting',m.duration)+radio('gaps','Missing sections',duration(missing))+
   (clips.length?radio('clips','Selected clips',duration(clips)):'')+
   '<div class="meta" id="tx-ranges"></div>'+
   '<label for="tx-model">Transcription model</label><div class="picker"><select id="tx-model">'+
   '<option value="scribe_v3">ElevenLabs Scribe v3</option>'+
   '<option value="gpt-transcribe" '+(!home.eleven_present&&home.key_present?'selected':'')+'>OpenAI GPT-Transcribe</option>'+
   '</select>'+icon('down',18)+'</div>'+
   '<label class="scribe-check"><input id="speaker-labels" type="checkbox" checked>Identify speakers</label>'+
   '<label class="scribe-check" hidden><input id="tx-neighbor" type="checkbox">Include up to 1 s of preceding audio per eligible clip</label>'+
   '<div class="scribe-summary">Estimated cost <strong id="tx-cost"></strong></div>'+
   '<p class="meta" id="tx-details"></p>'+
   (!home.eleven_present?'<label class="tx-key">ElevenLabs API key<input type="password" id="enhance-key" autocomplete="off" maxlength="6000" spellcheck="false" placeholder="Save securely on this phone"></label>':'')+
   '</fieldset><p id="tx-status" class="meta" role="status"></p><button class="wide" data-tx="send"></button>');
  const form=$('#tx-options'),button=$('[data-tx="send"]'),model=$('#tx-model'),key=$('#enhance-key');
  function request(){
   const mode=form.querySelector(':checked[name=scope]').value;
   const previous=model.value==='gpt-transcribe'&&$('#tx-neighbor').checked?leads(mode):[];
   return {id:m.id,revision:book.revision,model:model.value,scope:mode,clips:ranges[mode].map(c=>c.id),
    ...(previous.length?{lead_ids:previous.map(c=>c.id)}:{}),
    diarize:model.value==='scribe_v3'&&mode==='full'&&$('#speaker-labels').checked};
  }
  function update(){
   const {scope,model}=request(),parts=ranges[scope],full=scope==='full',scribe=model==='scribe_v3';
   const previous=scribe?[]:leads(scope);
   $('#tx-neighbor').parentElement.hidden=!previous.length;
   const extra=$('#tx-neighbor').checked?previous.reduce((n,c)=>n+c.seconds,0):0;
   const seconds=full?m.duration:duration(parts)+extra;
   const rounded=full?Math.ceil(seconds):parts.reduce((s,c)=>s+Math.ceil(c.end-c.start),0);
   const price=scribe?rounded*.20/3600:seconds*.0045/60;
   $('#tx-ranges').textContent=rangesText(parts);
   $('#speaker-labels').parentElement.hidden=!(scribe&&full);
   $('#tx-cost').textContent=(price<.0001?'< $0.0001':money(price))+' USD';
   const detail=full?'Full recording':parts.length+' selected clip'+(parts.length===1?'':'s')+', one request each';
   $('#tx-details').textContent=detail+(scribe?' to ElevenLabs. It retains audio by default.':' to OpenAI.')+
    (extra?' Includes '+extra.toFixed(1)+' s from '+previous.length+' preceding clip'+(previous.length===1?'':'s')+'.':'')+
    (full?' Saved as a separate version.':' Review changes before applying.');
   if(key)key.parentElement.hidden=!scribe;
   const noKey=!scribe&&!home.key_present;
   button.textContent=noKey?'Add OpenAI key in Settings':scribe&&key?'Save key & retranscribe':'Retranscribe';
   button.disabled=noKey;
  }
  form.onchange=update;update();
  // Only the explicit final tap reaches the native upload operation.
  button.onclick=async()=>{
   if(sending||button.disabled)return;
   const tag=generation,args=request();
   if(book.revision!==m.transcript_revision)return status('Transcript changed. Reopen the menu.');
   const feedback=$('#tx-status');
   button.disabled=form.disabled=sending=true;
   try{
    if(key&&args.model==='scribe_v3')await saveEleven(key);
    if(generation!==tag||!button.isConnected||!modal().open)return;
    feedback.classList.remove('library-error');
    feedback.textContent='Transcribing audio. Keep The Quib open.';
    button.textContent='Transcribing…';
    const response=await api('retranscribe',{...args,confirmed:true});
    if(tag!==generation)return;
    if(response.version){
     await changed(response.version);
     toast('Transcript saved. Review before making it primary.');
    }else{
     if(response.revision!==book.revision)throw Error('Transcript changed. Reopen the menu.');
     selection.clear();
     review={model:args.model,results:response.results};
     sending=false;
     if(view==='transcript')redraw();
     showReview();
    }
   }catch(error){
    if(tag===generation){
     if(button.isConnected&&modal().open){
      feedback.classList.add('library-error');feedback.textContent=error.message;
      button.textContent='Close';button.disabled=false;
      button.onclick=()=>modal().close();
     }else status(error.message);
    }
   }finally{
    if(tag===generation){sending=false;versionTools();poll();}
   }
  };
 }
 function showReview(){
  const {results,model}=review;
  const valid=r=>!r.error&&!!r.text?.trim();
  const count=results.filter(valid).length;
  const items=results.map(r=>{
   const c=clipById(r.id);
   const choice=valid(r)?'<input type="checkbox" checked data-result="'+esc(r.id)+'">':'';
   return '<article><div class="tx-review-line"><label>'+choice+'<time>'+span(c)+'</time></label>'+playButton(c)+'</div>'+
    textBlock('Original',c.text||reason(c))+(c.fix?textBlock('Current correction',c.fix):'')+
    (valid(r)?textBlock(modelName(model),r.text):'<p class="inline-error">'+esc(r.error||'No words returned. Nothing to apply.')+'</p>')+'</article>';
  });
  sheet('tx-review','Review transcription','<div id="tx-review">'+items.join('')+'</div>'+
   '<div class="tx-footer"><p class="meta" id="tx-status" role="status">'+(count?
    'Apply checked results to Corrected and use it for All, exports and future answers.'+
     (results.some(r=>clipById(r.id).mark)?' Applying a result removes its clip mark.':' Original and past answers stay unchanged.'):
    'No changes made.')+'</p><div class="actions"><button class="secondary" data-tx="discard">'+
    (count?'Keep current':'Close')+'</button>'+(count?'<button data-tx="apply">Apply</button>':'')+'</div></div>');
 }
 // Synchronize the meeting and version catalog before drawing a new preview.
 // Polling is paused while the confirmation is being committed.
 async function changed(version){
  const tag=generation,id=session.meeting.id;
  const next=await api('meeting',{id});
  if(tag!==generation)return;
  modal().close();reset();contextRevision++;
  adoptMeeting(next);preview=version||next.meeting.primary;
  meetingStatus();feedSignature='';
  if(view!=='transcript')setLayout('transcript');
  else renderFeed({top:0});
  await loadBook();
 }
 async function change(args){
  if(busy())return;
  const tag=generation;
  const scroll=args.clip?position($('#assistant-feed')):null;
  const version=preview;
  sending=true;
  try{
   const result=await api('transcript_change',{id:session.meeting.id,revision:book.revision,...args});
   if(tag!==generation)return;
   await changed(['rename','mark'].includes(args.action)?version:result.primary);
   if(scroll&&book)renderFeed({...scroll,follow:false});
  }finally{if(tag===generation)sending=false;}
 }
 async function rename(){
  const labels=[...new Set(copy.turns.map(t=>t.speaker).filter(Boolean))];
  const names=Object.fromEntries(labels.map((label,i)=>[label,$('[data-speaker="'+i+'"]').value.trim()]));
  await change({action:'rename',version:preview,names});
 }
 async function interact(button){
  const {tx,id}=button.dataset;
  if(tx==='dismiss'){dismissed=true;summary();return;}
  if(!book&&!await loadBook())return;
  if(tx==='gaps'){
   await display(book.clips.some(c=>c.fix)?'corrected':'original');
   const first=gaps()[0];
   if(first){
    openGaps.add(first.id);redraw();
    $('.tx-gap [data-tx=gap][aria-expanded=true]')?.scrollIntoView({block:'start'});
   }
   return;
  }
  const c=id&&clipById(id);
  switch(tx){
   case 'load':return redraw();
   case 'versions':return versions();
   case 'version':return display(id);
   case 'primary':return change({action:'primary',version:preview});
   case 'names':return editNames(copy);
   case 'enhance':return choose('full',book.clips.filter(c=>selection.has(c.id)));
   case 'clip':return clipSheet(c);
   case 'mark':return change({action:'mark',clip:id,mark:button.dataset.mark});
   case 'accept':return change({action:'accept',clip:id});
   case 'play':return play(button);
   case 'undo':return change({action:'undo',clips:[id]});
   case 'multi':
    modal().close();selection.add(id);redraw();return;
   case 'clear':
    selection.clear();redraw();return;
   case 'gap':
    if(openGaps.has(id))openGaps.delete(id);else openGaps.add(id);
    redraw();return;
   case 'retry-group':
   case 'group':{
    if(tx==='retry-group'&&selection.size)return choose('clips',book.clips.filter(c=>selection.has(c.id)));
    const boxes=[...button.closest('.tx-list').querySelectorAll('[data-clip]:enabled')];
    if(tx==='retry-group')return choose('clips',boxes.map(b=>clipById(b.dataset.clip)));
    const clear=boxes.every(b=>b.checked);
    for(const b of boxes)if(clear)selection.delete(b.dataset.clip);else selection.add(b.dataset.clip);
    redraw();return;
   }
   case 'one':return choose('clips',[c]);
   case 'selected':return choose('clips',book.clips.filter(c=>selection.has(c.id)));
   case 'review':return showReview();
   case 'discard':
    review=null;modal().close();if(view==='transcript')redraw();return;
   case 'apply':{
    const keep=new Set([...document.querySelectorAll('#tx-review [data-result]:checked')].map(b=>b.dataset.result));
    const changes=review.results.filter(r=>keep.has(r.id)).map(({id,text})=>({id,text}));
    if(changes.length)await change({action:'apply',model:review.model,changes});
    return;
   }
  }
 }
 document.addEventListener('click',async event=>{
  // Let people tap the words as well as the timestamp, while keeping
  // native text selection available for copying a passage.
  const row=event.target.closest('.tx-row>span');
  if(row&&!window.getSelection()?.isCollapsed)return;
  const button=row?row.parentElement.querySelector('[data-tx=clip]'):event.target.closest('button[data-tx]');
  if(!button||button.disabled||!available()||button.dataset.tx==='send')return;
  event.preventDefault();
  const tag=generation;
  button.disabled=true;
  try{await interact(button);}
  catch(error){if(tag===generation)status(error.message);}
  finally{if(button.isConnected)button.disabled=false;}
 });
 document.addEventListener('change',event=>{
  const el=event.target;
  if(el.matches('[data-clip]')){
   if(el.checked)selection.add(el.dataset.clip);else selection.delete(el.dataset.clip);
   redraw();
  }
  if(el.matches('[data-result]'))$('[data-tx=apply]').disabled=!$('#tx-review [data-result]:checked');
 });
 modal().addEventListener('close',()=>{stop();if(review&&view==='transcript')versionTools();});
 return {retryBanner,coverage,available,reset,invalidate,stop,reason,menu,summary,toolbar,transcript,rename,writing:()=>sending};
})();
