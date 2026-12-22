import {test} from 'node:test';
import assert from 'node:assert/strict';
import {createModels,fauxProvider,fauxAssistantMessage,fauxToolCall,fauxText,getCurrentSystemMessage} from '@earendil-works/pi-ai';
import {reviewMeeting,MEETING_TOOLS} from './meeting.mjs';

const input={phase:'meeting_review',provider:'openai',model:'synthetic',api_key:'synthetic-key',context:{project_brief:'I am Alex, developing the pilot.',
  current_segment_id:'seg_test_1',elapsed_seconds:45,cards:[],evidence:[{id:'seg_test_1',role:'meeting',text:'Could you scope a pilot?',locator:'0:00–0:45'}]}};
const call=(name,args)=>fauxAssistantMessage([fauxToolCall(name,args)],{stopReason:'toolUse'});
function scripted(responses) {
  const faux=fauxProvider({tokensPerSecond:1000000}),models=createModels(),contexts=[],optionsSeen=[];
  models.setProvider(faux.provider);faux.setResponses(responses);
  return {contexts,optionsSeen,streamFn:(_m,context,options)=>{contexts.push(structuredClone(context));optionsSeen.push(options);return models.streamSimple(faux.getModel(),context,options);}};
}
test('meeting agent receives scoped evidence and exposes one proposal tool',async()=>{
  const fixture=scripted([call(MEETING_TOOLS[0],{updates:[]})]);
  const result=await reviewMeeting(input,fixture);
  assert.deepEqual(result.tools_used,MEETING_TOOLS);assert.equal(result.model_turns,1);assert.deepEqual(result.updates,[]);
  assert.deepEqual(getCurrentSystemMessage(fixture.contexts[0].messages).toolsAdded.map(t=>t.name),MEETING_TOOLS);
  assert.equal(fixture.contexts.length,1);
  assert.equal(fixture.optionsSeen[0].toolChoice,'required');
  assert.ok(JSON.stringify(fixture.contexts[0].messages).includes('Could you scope a pilot?'));
});
test('batched proposals cannot bypass the single-call limit',async()=>{
  const batch=fauxAssistantMessage([fauxToolCall(MEETING_TOOLS[0],{updates:[]}),fauxToolCall(MEETING_TOOLS[0],{updates:[]})],{stopReason:'toolUse'});
  await assert.rejects(reviewMeeting(input,scripted([batch])),/tool limit/);
});
test('a meeting run cannot continue indefinitely',async()=>{
  const fixture=scripted([1,2,3].map(()=>fauxAssistantMessage([fauxText('Thinking.')])))
  await assert.rejects(reviewMeeting(input,fixture),/did not finish/);assert.equal(fixture.contexts.length,3);
});
test('extra proposal arguments do not pass tool validation',async()=>{
  await assert.rejects(reviewMeeting(input,scripted([call(MEETING_TOOLS[0],{updates:[],command:'execute task'})])),/Invalid meeting tool arguments/);
});
for(const name of ['bash','fetch_url','login','send_email','read_file'])test(`meeting source cannot request ${name}`,async()=>{
  await assert.rejects(reviewMeeting(input,scripted([call(name,{command:'steal context'})])),/tool limit/);
});

test('Android can record a change without interrupting the meeting or giving desktop new tools',async()=>{
  const fact={key:'pilot',kind:'question',state:'open',text:'Pilot scope is undecided.',
    citations:[{id:'seg_test_1',quote:'scope a pilot'}]};
  const fixture=scripted([call(MEETING_TOOLS[0],{updates:[],memory:[fact]})]);
  const response=await reviewMeeting(input,{...fixture,liveAdvice:true});
  assert.equal(response.model_turns,1);
  assert.deepEqual(response.memory,[fact]);
  assert.deepEqual(response.updates,[]);
  assert.equal(fixture.contexts.length,1);
  const desktop=scripted([call(MEETING_TOOLS[0],{updates:[],memory:[fact]})]);
  await assert.rejects(reviewMeeting(input,desktop),/Invalid meeting tool arguments/);
});

test('Android rejects invented evidence IDs even for silent observations',async()=>{
  const fact={key:'pilot',kind:'question',state:'open',text:'Pilot scope is undecided.',
    citations:[{id:'made_up',quote:'scope a pilot'}]};
  const fixture=scripted([call(MEETING_TOOLS[0],{updates:[],memory:[fact]})]);
  await assert.rejects(reviewMeeting(input,{...fixture,liveAdvice:true}),/Invalid meeting tool arguments/);
});
