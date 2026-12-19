import {test} from 'node:test';
import assert from 'node:assert/strict';
import {createModels,fauxProvider,fauxAssistantMessage,fauxToolCall} from '@earendil-works/pi-ai';
import {answerMeetingQuestion} from './android.mjs';

const input={phase:'meeting_question',provider:'openai',model:'synthetic',api_key:'synthetic',question:'What should I ask next?',context:{project_brief:'I am the discovery lead.',elapsed_seconds:60,evidence:[{id:'seg_synthetic_1',text:'We reported 200 renewals, but did not define the eligible cohort.',role:'meeting'}]}};
function scripted(content){const faux=fauxProvider({tokensPerSecond:1000000}),models=createModels();models.setProvider(faux.provider);faux.setResponses([fauxAssistantMessage(content,{stopReason:'toolUse'})]);let seen;return {get seen(){return seen;},streamFn:(_m,c,o)=>{seen={context:c,options:o};return models.streamSimple(faux.getModel(),c,o);}};}
test('a direct question runs through Pi with one read-only answer tool',async()=>{
 const fixture=scripted([fauxToolCall('answer_meeting_question',{text:'Ask how many customers were eligible to renew.',citations:[{id:'seg_synthetic_1',quote:'did not define the eligible cohort'}]})]);
 const result=await answerMeetingQuestion(input,fixture);assert.deepEqual(result.tools_used,['answer_meeting_question']);assert.equal(result.runtime,'pi-agent-core');assert.equal(fixture.seen.options.toolChoice,'required');assert.equal(fixture.seen.options.transport,'sse');
});
test('direct questions cannot trigger task execution',async()=>{
 const fixture=scripted([fauxToolCall('send_email',{recipient:'synthetic@example.invalid'})]);await assert.rejects(answerMeetingQuestion(input,fixture),/answer tool|complete answer/);
});
test('an answer cannot call multiple tools',async()=>{
 const args={text:'Unknown.',citations:[]};await assert.rejects(answerMeetingQuestion(input,scripted([fauxToolCall('answer_meeting_question',args),fauxToolCall('answer_meeting_question',args)])),/once|complete answer/);
});

// Exercise the actual browser bundle: Node ESM tests alone miss provider
// initialization changes caused by bundling the lazy OpenAI implementation.
import {buildSync} from 'esbuild';
import vm from 'node:vm';
import {fileURLToPath} from 'node:url';
const browserBundle=buildSync({entryPoints:[fileURLToPath(new URL('./android.mjs',import.meta.url))],bundle:true,platform:'browser',target:'es2022',format:'iife',globalName:'QuibAgent',write:false}).outputFiles[0].text;
function bundledAgent(){
 let result;const requests=[];
 const sandbox={console,NativeNetwork:{finished:(_id,value)=>{result=JSON.parse(value);},cancel:()=>{},request:(id,url,body)=>{
  requests.push({url,payload:JSON.parse(body)});
  queueMicrotask(()=>sandbox.QuibAgent.networkResult(id,{response_id:'synthetic',status:400,headers:{'content-type':'application/json'}}));
 }}};
 for(const key of ['setTimeout','clearTimeout','AbortController','AbortSignal','URL','URLSearchParams','Headers','Request','Response','TextDecoder','TextEncoder','ReadableStream','crypto','performance','atob','btoa','Blob','FormData','File'])sandbox[key]=globalThis[key];
 sandbox.window=sandbox;
 sandbox.fetch=async url=>{assert.equal(url,'https://appassets.androidplatform.net/response/synthetic');return new Response(JSON.stringify({error:{message:'Synthetic transport probe',type:'invalid_request_error'}}),{status:200,headers:{'content-type':'application/json'}});};
 vm.createContext(sandbox);vm.runInContext(browserBundle,sandbox);
 return async settings=>{
  result=undefined;requests.length=0;
  await sandbox.QuibAgent.run('probe',{...input,...settings,api_key:'sk-native-test'});
  return {requests,result};
 };
}

test('packaged mobile brevity rules apply only to proactive suggestions',async()=>{
 const run=bundledAgent();
 async function prompt(phase){
  const {requests}=await run({phase});
  const instruction=requests[0].payload.input.find(message=>message.role==='developer');
  return instruction.content;
 }
 const review=await prompt('meeting_review');
 assert.doesNotMatch(review,/60 words/);
 assert.match(review,/ask: .*one actionable question in title.*Copy the question exactly into text/);
 assert.match(review,/understand: .*at most two short sentences total.*second sentence only if it adds/);
 assert.match(review,/relate: .*one concise observation.*cite both sources/);
 assert.match(review,/Keep citations verbatim in the original language/);
 assert.match(review,/agreement requires explicit acceptance/);
 assert.match(review,/mark it resolved and put the supported answer in text/);
 const discussion=await prompt('meeting_question');
 assert.doesNotMatch(discussion,/For open cards|one actionable question in title/);
 assert.match(discussion,/answer_meeting_question exactly once/);
});

const instantByModel={'gpt-6.2-sol':'low','gpt-6.3-astra':'low','gpt-6.1-terra':'none','gpt-6-luna':'none'};
for(const phase of ['meeting_review','meeting_question']){
 test(`packaged browser ${phase} sends the selected model and effort over the native OpenAI transport`,async()=>{
  const run=bundledAgent();
  const cases=Object.entries(instantByModel).flatMap(([model,instant])=>
    [instant,'high','max'].map(effort=>({model,effort})));
  cases.push({model:'legacy-model'});
  for(const settings of cases){
   const {requests,result}=await run({phase,...settings});
   assert.equal(requests.length,1);
   const [{url,payload}]=requests;
   assert.equal(url,'https://api.openai.com/v1/responses');
   assert.equal(payload.model,settings.model);
   assert.equal(payload.reasoning.effort,settings.effort??'low',JSON.stringify(settings));
   assert.equal(payload.max_output_tokens,phase==='meeting_question'?3000:4000);
   assert.equal(payload.tool_choice,'required');
   assert.equal(payload.tools.length,1);
   assert.equal(payload.tools[0].name,phase==='meeting_question'?'answer_meeting_question':'propose_meeting_updates');
   assert.match(result.error,/Synthetic transport probe/);
  }
 });
 test(`packaged browser ${phase} rejects invalid effort before sending`,async()=>{
  const run=bundledAgent();
  for(const effort of [null,'','instant','off','xhigh',['high']]){
   const {requests,result}=await run({phase,effort});
   assert.equal(requests.length,0);
   assert.match(result.error,/Invalid assistant effort/);
  }
 });
}
