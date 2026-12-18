/* Run bundled capture UI code without credentials, a network or an Android host. */
'use strict';
const {test}=require('node:test');
const assert=require('node:assert/strict');
const vm=require('node:vm');
const fs=require('node:fs');
const path=require('node:path');
const assets=path.join(__dirname,'../android/app/src/main/assets');
const project='a'.repeat(32);
const key='12345678-1234-1234-1234-123456789abc';
const title='A & B';
const row={title,kind:'codex',enabled:0,detail:JSON.stringify({thread_id:key,passages:10,revision:3,updated_at:42})};
function setup(draft,contexts=[]){
  const nodes={},events={},calls=[],notices=[];
  const node=id=>nodes[id]??=( {id,value:'',checked:false,hidden:false,isConnected:true} );
  const context=vm.createContext({
    document:{getElementById:node,addEventListener:(k,fn)=>events[k]=fn},
    home:{projects:[{id:project,title:'Project'}]},project:{project:{id:project}},
    route:'#codex/'+project,location:{},openSharedProject:'',date:()=>'',confirm:()=>true,
    toast:m=>notices.push(m),notice:m=>notices.push(m),load:async()=>{},
    api:async(op,v)=>{
      calls.push({op,v});
      if(op==='codex_state')return {draft,service:true};
      if(op==='project')return {project:{id:project,title:'Project'},contexts};
      if(op==='codex_save')return {added:1,matched:5,active:11,enabled:v.enabled};
      return {};
    }
  });
  const helpers=fs.readFileSync(path.join(assets,'app.js'),'utf8').split('\n')[1];
  vm.runInContext(helpers+'\n'+fs.readFileSync(path.join(assets,'capture.js'),'utf8'),context);
  const render=()=>vm.runInContext('capture.page()',context);
  const click=op=>events.click({target:{closest:()=>({dataset:{cx:op}})}});
  return {render,click,calls,node,context,notices,events};
}
test('a selected excerpt is escaped, local by default and never saved on arrival',async()=>{
  const h=setup({phase:'review',method:'selection',token:'t',text:'</textarea><img src=x>',status:'Selected'});
  const html=await h.render();
  assert.ok(html.includes('&lt;/textarea&gt;&lt;img'));
  assert.doesNotMatch(html,/<img|id="cx-enable" type="checkbox" checked/);
  assert.deepEqual(h.calls.map(c=>c.op),['codex_state','project']);
});
test('scrolling requires a specific destination and sends no pasted text',async()=>{
  const h=setup();
  await h.render();await h.click('arm');
  assert.equal(h.calls.length,2);
  h.node('cx-title').value=title;h.node('cx-id').value=key;
  await h.click('arm');
  assert.equal(h.calls.at(-1).op,'codex_arm');
  assert.equal(h.calls.at(-1).v.thread_id,key);
  assert.equal(h.calls.at(-1).v.text,undefined);
});
test('while scanning, only discard is available',async()=>{
  const h=setup({phase:'running',token:'t',project_id:project,status:'Reading'});
  const html=await h.render();
  assert.match(html,/data-cx="discard"/);
  assert.doesNotMatch(html,/data-cx="save"|cx-text/);
  await h.click('discard');
  assert.equal(h.calls.at(-1).op,'codex_discard');
});
test('manual changes invalidate review, saving binds project and revision and returns to the project',async()=>{
  const h=setup(undefined,[row]);
  await h.render();
  h.events.change({target:{id:'cx-thread',value:key}});
  assert.equal(h.node('cx-id').readOnly,true);
  const text=h.node('cx-text');text.value='Next decision';
  h.node('cx-review').checked=true;
  h.events.input({target:text});
  assert.equal(h.node('cx-review').checked,false);
  await h.click('save');
  assert.equal(h.calls.length,2);
  h.node('cx-review').checked=true;await h.click('save');
  const req=h.calls.at(-1);
  assert.equal(req.op,'codex_save');assert.equal(req.v.revision,3);assert.equal(req.v.enabled,false);
  assert.equal(req.v.text,'Next decision');assert.equal(req.v.project_id,project);
  assert.equal(h.context.location.hash,'#project/'+project);
});
test('an OCR draft stays bound to the chosen thread',async()=>{
  const h=setup({phase:'review',title,thread_id:key,project_id:project,token:'token',method:'ocr',text:'review me'},[row]);
  const html=await h.render();
  assert.match(html,/id="cx-id"[^>]+readonly/);
  assert.match(html,/A &amp; B/);
  assert.doesNotMatch(html,/data-cx="arm"/);
});
test('a saved source opens with its ID and shortcut preselected',async()=>{
  const h=setup(undefined,[{...row,id:'abc'}]);
  await h.events.click({target:{closest:()=>({dataset:{cxTarget:'abc'}})}});
  const html=await h.render();
  assert.match(html,/id="cx-id"[^>]+readonly/);
  assert.match(html,/id="cx-fast" checked/);
  assert.match(html,/data-cx="retitle"/);
  assert.doesNotMatch(html,/id="cx-fast-label" hidden/);
});
