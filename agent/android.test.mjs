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
for(const phase of ['meeting_review','meeting_question'])test(`packaged browser ${phase} reaches only the native OpenAI transport`,async()=>{
 let result;const requests=[];
 const sandbox={console,NativeNetwork:{finished:(_id,value)=>{result=JSON.parse(value);},cancel:()=>{},request:(id,url,body)=>{
  requests.push({url,payload:JSON.parse(body)});
  queueMicrotask(()=>sandbox.QuibAgent.networkResult(id,{response_id:'synthetic',status:400,headers:{'content-type':'application/json'}}));
 }}};
 for(const key of ['setTimeout','clearTimeout','AbortController','AbortSignal','URL','URLSearchParams','Headers','Request','Response','TextDecoder','TextEncoder','ReadableStream','crypto','performance','atob','btoa','Blob','FormData','File'])sandbox[key]=globalThis[key];
 sandbox.window=sandbox;
 sandbox.fetch=async url=>{assert.equal(url,'https://appassets.androidplatform.net/response/synthetic');return new Response(JSON.stringify({error:{message:'Synthetic transport probe',type:'invalid_request_error'}}),{status:200,headers:{'content-type':'application/json'}});};
 vm.createContext(sandbox);vm.runInContext(browserBundle,sandbox);
 await sandbox.QuibAgent.run('probe',{...input,phase,api_key:'sk-native-test'});
 assert.equal(requests.length,1);assert.equal(requests[0].url,'https://api.openai.com/v1/responses');assert.equal(requests[0].payload.tool_choice,'required');
 assert.equal(requests[0].payload.tools.length,1);assert.equal(requests[0].payload.tools[0].name,phase==='meeting_question'?'answer_meeting_question':'propose_meeting_updates');
 assert.match(result.error,/Synthetic transport probe/);
});
