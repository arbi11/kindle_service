package com.arbi11.quib27;

import org.json.*;
import org.junit.Test;
import static org.junit.Assert.*;

public class ChatInputTest {
    JSONObject message(String role,String text){return J.obj("author",J.obj("role",role),"content",J.obj("content_type","text","parts",new JSONArray().put(text)));}
    @Test public void exportedSnapshotPreservesRoles()throws Exception{String json=J.obj("title","Synthetic project","messages",new JSONArray().put(J.obj("role","user","text","What is the eligible renewal cohort? ")).put(J.obj("role","assistant","text","That denominator still needs to be established."))).toString();ChatInput.Parsed p=ChatInput.parse(json,true,"file");assertEquals(2,p.messages());assertEquals("user",p.units().getJSONObject(0).getString("role"));}
    @Test public void lightweightSharedPageAcceptsNullChannel()throws Exception{String data=J.obj("conversation",J.obj("messages",new JSONArray().put(J.obj("role","user","content","What was agreed?","channel",JSONObject.NULL)).put(J.obj("role","assistant","content","No pilot was agreed.","recipient",JSONObject.NULL)))).toString();ChatInput.Parsed p=ChatInput.parse("<script id='__WEB_MOBILE_DATA__' type='application/json'>"+data+"</script>",false,"chat");assertEquals(2,p.messages());}
    @Test public void internalAndToolMessagesAreExcluded()throws Exception{JSONArray m=new JSONArray().put(message("user","Explain the current project.")).put(message("assistant","Visible answer.")).put(message("assistant","Hidden answer.").put("channel","analysis")).put(message("assistant","Private tool payload.").put("recipient","browser"));ChatInput.Parsed p=ChatInput.parse(J.obj("messages",m).toString(),true,"export");assertEquals(2,p.messages());assertFalse(p.units().toString().contains("Private tool"));}
    @Test public void selectedBranchExcludesAbandonedReply()throws Exception{JSONObject mapping=J.obj("u",J.obj("parent",JSONObject.NULL,"message",message("user","Question for this branch.")),"a",J.obj("parent","u","message",message("assistant","Selected answer.")),"other",J.obj("parent","u","message",message("assistant","Abandoned answer.")));ChatInput.Parsed p=ChatInput.parse(J.obj("mapping",mapping,"current_node","a").toString(),true,"export");assertEquals(2,p.messages());assertFalse(p.units().toString().contains("Abandoned"));}
    @Test public void previewIsNotReportedAsSuccessfulImport(){assertThrows(IllegalArgumentException.class,()->ChatInput.parse("<html><title>ChatGPT</title><body>Sign in to continue</body></html>",false,"chat"));}
    @Test public void wholeAccountArchiveIsRejected(){assertThrows(IllegalArgumentException.class,()->ChatInput.parse("[{\"title\":\"one\"},{\"title\":\"two\"}]",true,"archive"));}
    @Test public void pastedTextDoesNotGuessSpeakers()throws Exception{ChatInput.Parsed p=ChatInput.pasted("notes","We discussed a possible pilot. ".repeat(5));assertEquals("pasted",p.units().getJSONObject(0).getString("role"));}
    @Test public void flattenedSharedPageDataIsDecoded()throws Exception{JSONArray values=new JSONArray();flatten(J.obj("messages",new JSONArray().put(message("user","The synthetic question.")).put(message("assistant","The synthetic answer."))),values);String literal=JSONObject.quote(values.toString());ChatInput.Parsed p=ChatInput.parse("<script>window.router.enqueue("+literal+")</script>",false,"chat");assertEquals(2,p.messages());assertTrue(p.units().toString().contains("synthetic answer"));}
    private int flatten(Object value,JSONArray values)throws Exception{int at=values.length();values.put(JSONObject.NULL);Object out=value;
        if(value instanceof JSONObject o){JSONObject object=new JSONObject();for(String key:J.keys(o))object.put("_"+flatten(key,values),flatten(o.opt(key),values));out=object;}
        else if(value instanceof JSONArray a){JSONArray array=new JSONArray();for(int i=0;i<a.length();i++)array.put(flatten(a.opt(i),values));out=array;}
        values.put(at,out);return at;
    }
}
