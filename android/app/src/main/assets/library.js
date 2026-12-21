'use strict';
// Export and restore stay independent of the question context switches.
function exportChoice(scope,label){
 return '<button class="prompt-choice" data-export="'+scope+'">'+icon('download')+label+'</button>';
}
function librarySettings(){
 return `<section class="library-settings">
 <details id="scribe-settings"><summary>ElevenLabs Scribe v3 <span class="meta">${home.eleven_present?'Key saved':'Optional'}</span></summary>
  <p class="meta">Retry individual clips or a full meeting. Scribe sends the selected audio to ElevenLabs when you confirm.</p>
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
 return recovery.menu()+(busy?'':exportChoice('meeting','Export meeting'));
}
async function saveEleven(input){
 const key=input?.value.trim();
 if(input&&!key)throw new Error('Enter your ElevenLabs API key.');
 const result=await api('eleven_save',input?{key}:{clear_key:true});
 if(input)input.value='';
 home.eleven_present=result.present;
}
function versionTools(){
 const el=$('#version-tools');
 if(!el)return;
 if(recovery.available()&&view==='transcript'){recovery.toolbar(el);return;}
 el.hidden=true;el.replaceChildren();
}
function enhancedRows(copy){
 const {turns,text,diarize}=copy;
 const missing=diarize&&!turns.some(t=>t.speaker)?'<p class="meta">Speaker labels were unavailable for this recording.</p>':'';
 if(!turns.length)return missing+'<p class="enhanced-text">'+esc(text)+'</p>';
 return missing+turns.map((turn,i)=>{
  const time=typeof turn.start==='number'?clock(turn.start).padStart(5,'0')+(copy.model==='gpt-transcribe'&&typeof turn.end==='number'?'–'+clock(turn.end).padStart(5,'0'):''):'';
  const label=turn.speaker&&turns[i-1]?.speaker!==turn.speaker?'<strong>'+esc(turn.speaker)+'</strong>':'';
  return `<div class="transcript enhanced-turn" data-feed-id="enhanced-${i}"><time>${time}</time><div>${label}${esc(turn.text)}</div></div>`;
 }).join('');
}
function editNames(copy){
 const names=[...new Set(copy.turns.map(t=>t.speaker).filter(Boolean))];
 sheet('names','Speaker names',names.map((name,i)=>
  `<label class="speaker-name">${esc(name)}<input maxlength="60" autocomplete="off" data-speaker="${i}" value="${esc(name)}"></label>`).join('')+
  '<p id="library-status" role="status" class="meta"></p><button class="wide" data-save-names>Save names</button>');
}
document.getElementById('meeting-sheet').addEventListener('close',()=>{
 const field=document.getElementById('enhance-key');
 if(field)field.value='';
});
document.addEventListener('click',async event=>{
 const b=event.target.closest('#project-menu,[data-export],[data-eleven],[data-library],[data-transfer],[data-close-library],[data-save-names]');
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
  }else if(b.hasAttribute('data-save-names'))await recovery.rename();
 }catch(e){
  const status=$('#library-status');
  if(status&&b.isConnected&&d.open){status.textContent=e.message;status.classList.add('library-error');}
  else notice(e.message,true);
 }finally{if(b.isConnected)b.disabled=false;}
});
