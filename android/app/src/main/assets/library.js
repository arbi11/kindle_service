'use strict';
// Export and restore stay independent of the question context switches.
let enhancedCopy=null;
function exportChoice(scope,label){
 return '<button class="prompt-choice" data-export="'+scope+'">'+icon('download')+label+'</button>';
}
function librarySettings(){
 return `<section class="library-settings">
 <details id="scribe-settings"><summary>ElevenLabs Scribe v3 <span class="meta">${home.eleven_present?'Key saved':'Optional'}</span></summary>
  <p class="meta">Enhance a saved transcript from the meeting menu. Each run sends audio to ElevenLabs.</p>
  <div class="scribe-input"><label class="sr" for="eleven-key">ElevenLabs API key</label>
   <input type="password" autocomplete="off" id="eleven-key" maxlength="6000" placeholder="${home.eleven_present?'New ElevenLabs key':'ElevenLabs API key'}" spellcheck="false">
   <button data-eleven="save">Save key</button></div>
  ${home.eleven_present?'<button class="plain" data-eleven="clear">Remove ElevenLabs key</button>':''}
 </details>
 <h2>Data</h2>
 ${exportChoice('all','Export data')}
 <button class="prompt-choice" data-library="backup">${icon('folder')}Back up library</button>
 <button class="prompt-choice" data-library="restore">${icon('history')}Restore from backup</button>
 </section>`;
}
function libraryMenu(action){
 const restore=action==='restore',blocked=restore&&home.projects.length;
 const description=restore
  ? (blocked?'Restore needs an empty library. Your existing projects will stay unchanged.':
  'Choose a backup created by The Quib on a trusted device. This restores projects, meetings, files and discussions. You’ll need to enter your API keys separately.')
  :'Save all projects, recordings, transcripts, files and discussions in one unencrypted ZIP. Keep it private. API keys, settings, usage and pending imports stay on this phone.';
 sheet('library',restore?'Restore library':'Back up library',`
  <p class="library-description">${description}</p>
  <p class="meta" role="status" id="library-status">${restore&&!blocked?'Allow space for the ZIP and its contents.':''}</p>
  <button class="wide" ${blocked?'data-close-library':'data-transfer="'+action+'"'}>${blocked?'Got it':restore?'Choose backup to restore':'Save backup'}</button>`);
}
async function transferLibrary(action,button){
 const d=$('#meeting-sheet'),status=$('#library-status');
 const restore=action==='restore';
 status.classList.remove('library-error');
 status.textContent=restore?'Choose a backup. Keep The Quib open during restore.':'Preparing your backup…';
 const result=await api(restore?'restore_library':'backup_library',{confirmed:true});
 if(button.isConnected)d.close();
 if(result.cancelled)return;
 if(restore)await load();
 toast(result.message);
}
function meetingTools(){
 const m=session.meeting;
 const busy=m.capture_active||['starting','importing','processing'].includes(m.status);
 const enhance=m.duration>0&&!busy?
  `<button class="prompt-choice" data-enhance-menu ${m.enhancing?'disabled':''}>${icon('spark')}${m.enhancing?'Enhancing transcript…':'Enhance transcript'}</button>`:'';
 return enhance+(busy?'':exportChoice('meeting','Export meeting'));
}
function showEnhancer(){
 const m=session.meeting,price=(Math.ceil(m.duration)*.20/3600);
 const cost=price<.01?'Less than $0.01':'$'+price.toFixed(2);
 sheet('enhance','Enhance transcript',`
  <div class="scribe-summary"><strong>ElevenLabs Scribe v3</strong><span>${clock(m.duration)}</span></div>
  <label class="scribe-check"><input type="checkbox" id="speaker-labels" checked>Identify speakers</label>
  <div class="scribe-summary">Estimated cost <strong>${cost} USD</strong></div>
  <p class="library-description">Only this recording goes to ElevenLabs. It retains audio by default. Your original transcript and discussion stay unchanged.</p>
  ${m.enhanced_at?'<p class="meta">A successful run replaces your enhanced copy and its speaker names.</p>':''}
  ${home.eleven_present?'':'<label for="enhance-key">ElevenLabs API key</label><input type="password" id="enhance-key" autocomplete="off" maxlength="6000" spellcheck="false" placeholder="Save securely on this phone">'}
  <p class="meta" role="status" id="library-status"></p>
  <button class="wide" data-enhance-now data-mid="${esc(m.id)}" data-revision="${m.enhanced_at||0}">${home.eleven_present?'Enhance transcript':'Save key &amp; enhance'}</button>`);
}
async function saveEleven(input){
 const key=input?.value.trim();
 if(input&&!key)throw new Error('Enter your ElevenLabs API key.');
 const result=await api('eleven_save',input?{key}:{clear_key:true});
 if(input)input.value='';
 home.eleven_present=result.present;
}
async function enhanceNow(button){
 const mid=button.dataset.mid,key=route,diarize=$('#speaker-labels').checked;
 if(key!=='#meeting/'+mid)return;
 const input=$('#enhance-key'),status=$('#library-status');
 status.classList.remove('library-error');
 if(input)await saveEleven(input);
 if(route!==key||!button.isConnected||!button.closest('dialog').open)return;
 $('#speaker-labels').disabled=true;
 if(input)input.disabled=true;
 status.textContent='Enhancing this recording. Keep The Quib open.';
 button.textContent='Enhancing…';
 try{
  const result=await api('enhance',{id:mid,diarize,revision:Number(button.dataset.revision),confirmed:true});
  if(route!==key)return;
  session.meeting.enhanced_at=result.revision;
  if(button.isConnected&&$('#meeting-sheet').open){
   $('#meeting-sheet').close();
   await openEnhanced();
  }
  toast('Enhanced transcript saved.');
 }finally{
  if(button.isConnected){
   $('#speaker-labels').disabled=false;
   if(input)input.remove();
   $('#meeting-sheet label[for=enhance-key]')?.remove();
   button.textContent='Enhance transcript';
  }
  if(route===key)poll();
 }
}
function versionTools(){
 const el=$('#version-tools');
 if(!el)return;
 el.hidden=view!=='transcript'||!session.meeting.enhanced_at;
 el.innerHTML=el.hidden?'':`<button data-copy="original" aria-pressed="${!enhancedCopy}">Original</button>
 <button data-copy="enhanced" aria-pressed="${!!enhancedCopy}">Enhanced</button>
 ${enhancedCopy?.turns.some(t=>t.speaker)?'<button data-names>'+icon('edit',14)+' Speakers</button>':''}`;
}
async function openEnhanced(){
 const current=route,mid=session.meeting.id;
 const data=await api('enhanced',{id:mid});
 if(current!==route||loading)return;
 enhancedCopy=data;
 session.meeting.enhanced_at=data.revision;
 if(view!=='transcript')setLayout('transcript');
 renderFeed({top:0});
}
function enhancedRows(){
 const {turns,text,diarize}=enhancedCopy;
 const missing=diarize&&!turns.some(t=>t.speaker)?'<p class="meta">Speaker labels were unavailable for this recording.</p>':'';
 if(!turns.length)return missing+'<p class="enhanced-text">'+esc(text)+'</p>';
 return missing+turns.map((turn,i)=>{
  const time=typeof turn.start==='number'?clock(turn.start).padStart(5,'0'):'';
  const label=turn.speaker&&turns[i-1]?.speaker!==turn.speaker?'<strong>'+esc(turn.speaker)+'</strong>':'';
  return `<div class="transcript enhanced-turn" data-feed-id="enhanced-${i}"><time>${time}</time><div>${label}${esc(turn.text)}</div></div>`;
 }).join('');
}
function editNames(){
 const names=[...new Set(enhancedCopy.turns.map(t=>t.speaker).filter(Boolean))];
 sheet('names','Speaker names',names.map((name,i)=>
  `<label class="speaker-name">${esc(name)}<input maxlength="60" autocomplete="off" data-speaker="${i}" value="${esc(name)}"></label>`).join('')+
  '<p id="library-status" role="status" class="meta"></p><button class="wide" data-save-names>Save names</button>');
}
async function saveNames(button){
 const names=[...new Set(enhancedCopy.turns.map(t=>t.speaker).filter(Boolean))];
 const entries=names.map((name,i)=>[name,$('[data-speaker="'+i+'"]').value.trim()]);
 const key=route,scroll=position($('#assistant-feed'));
 const result=await api('speaker_names',{id:session.meeting.id,revision:enhancedCopy.revision,names:Object.fromEntries(entries)});
 if(key!==route||!button.isConnected)return;
 session.meeting.enhanced_at=result.revision;
 $('#meeting-sheet').close();
 await openEnhanced();
 if(key===route)renderFeed(scroll);
}
document.getElementById('meeting-sheet').addEventListener('close',()=>{
 const field=document.getElementById('enhance-key');
 if(field)field.value='';
});
document.addEventListener('click',async event=>{
 const b=event.target.closest('#project-menu,[data-export],[data-eleven],[data-library],[data-transfer],[data-close-library],[data-enhance-menu],[data-enhance-now],[data-copy],[data-names],[data-save-names]');
 if(!b||b.disabled)return;
 event.preventDefault();
 const d=$('#meeting-sheet');
 b.disabled=true;
 try{
  if(b.id==='project-menu')sheet('project',project.project.title,exportChoice('project','Export project'));
  else if(b.dataset.export){
   const scope=b.dataset.export;
   await showExport(scope,scope==='all'?'':scope==='project'?project.project.id:session.meeting.id);
  }else if(b.dataset.library)libraryMenu(b.dataset.library);
  else if(b.hasAttribute('data-close-library'))d.close();
  else if(b.dataset.transfer)await transferLibrary(b.dataset.transfer,b);
  else if(b.dataset.eleven){
   const remove=b.dataset.eleven==='clear';
   if(remove&&!confirm('Remove your ElevenLabs key from this phone?'))return;
   await saveEleven(remove?null:$('#eleven-key'));
   if(b.isConnected){
    const old=$('.library-settings');
    old.outerHTML=librarySettings();$('#scribe-settings').open=true;
    toast(remove?'ElevenLabs key removed.':'ElevenLabs key saved.');
   }
  }else if(b.hasAttribute('data-enhance-menu'))showEnhancer();
  else if(b.hasAttribute('data-enhance-now'))await enhanceNow(b);
  else if(b.dataset.copy==='original'){enhancedCopy=null;renderFeed({follow:true});}
  else if(b.dataset.copy==='enhanced')await openEnhanced();
  else if(b.hasAttribute('data-names'))editNames();
  else if(b.hasAttribute('data-save-names'))await saveNames(b);
 }catch(e){
  const status=$('#library-status');
  if(status&&b.isConnected&&d.open){status.textContent=e.message;status.classList.add('library-error');}
  else notice(e.message,true);
 }finally{if(b.isConnected)b.disabled=false;}
});
