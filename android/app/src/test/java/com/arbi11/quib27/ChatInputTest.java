package com.arbi11.quib27;

import org.json.*;
import org.junit.Test;
import java.nio.charset.StandardCharsets;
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
    @Test public void transcriptFileKeepsEveryPassageWithoutInventingChatRoles()throws Exception{
        String text="Q2 replication — review\n\n"+"[00:15] Compare the asset and liability runs before agreeing a change.\n".repeat(340);
        ChatInput.Parsed p=ChatInput.file(text.getBytes(StandardCharsets.UTF_8),"Q2 transcript.TXT","application/octet-stream");
        assertEquals("text",p.format());assertEquals("Q2 transcript.TXT",p.title());assertEquals(0,p.messages());assertTrue(p.units().length()>1);
        StringBuilder rebuilt=new StringBuilder();for(JSONObject u:J.list(p.units())){if(rebuilt.length()>0)rebuilt.append(' ');rebuilt.append(u.getString("text"));assertEquals("document",u.getString("role"));}
        assertEquals(J.normal(text),J.normal(rebuilt.toString()));
        assertTrue(p.units().getJSONObject(0).getString("text").contains("review\n\n[00:15]"));
    }
    @Test public void snapshotRetainsTableStructureAndTurnTime()throws Exception{
        String body="## Totals\n\n| Group | Count |\n|---|---|\n| A | 2 |";
        String json=J.obj("messages",new JSONArray().put(J.obj("role","user","text","Table?"))
            .put(J.obj("role","assistant","text",body,"create_time",1735689600))).toString();
        ChatInput.Parsed parsed=ChatInput.parse(json,true,"Review");
        assertEquals(body,parsed.units().getJSONObject(1).getString("text"));
        JSONObject detail=ChatInput.details(parsed,"share_link");
        assertEquals("Message 2 · assistant · 2025-01-01T00:00:00Z",detail.getString("last_locator"));
        assertEquals(2,detail.getInt("messages"));
        assertEquals("Message 1 · user",parsed.units().getJSONObject(0).getString("locator"));
    }
    @Test public void supportsMoreThanOneThousandChatPassagesWithoutMergingRoles()throws Exception{
        JSONArray items=new JSONArray();
        for(int i=0;i<1200;i++)
            items.put(J.obj("role",i%2==0?"user":"assistant","text","Turn "+i));
        ChatInput.Parsed parsed=ChatInput.parse(J.obj("messages",items).toString(),true,"Long discussion");
        assertEquals(1200,parsed.messages());
        assertEquals("Turn 1199",parsed.units().getJSONObject(1199).getString("text"));
    }
    @Test public void utfBomFilesPreserveNonAsciiText()throws Exception{
        String text="[01:20] Résumé — ₹1,500; compare Alpha / Beta.\n";
        for(var encoding:java.util.List.of(StandardCharsets.UTF_8,StandardCharsets.UTF_16LE,StandardCharsets.UTF_16BE)){
            byte[] bom=encoding.equals(StandardCharsets.UTF_8)?new byte[]{(byte)239,(byte)187,(byte)191}:encoding.equals(StandardCharsets.UTF_16LE)?new byte[]{(byte)255,(byte)254}:new byte[]{(byte)254,(byte)255};
            byte[] body=text.getBytes(encoding),bytes=java.util.Arrays.copyOf(bom,bom.length+body.length);System.arraycopy(body,0,bytes,bom.length,body.length);
            ChatInput.Parsed p=ChatInput.file(bytes,"notes.txt","text/plain");assertEquals(J.normal(text),p.units().getJSONObject(0).getString("text"));
        }
    }
    @Test public void plainTextDoesNotNeedEightyCharacters()throws Exception{
        assertEquals("Compare the BEL outputs.",ChatInput.pasted("notes","Compare the BEL outputs.").units().getJSONObject(0).getString("text"));
        assertEquals("text",ChatInput.file("# Follow-up\nAsk for the split.".getBytes(StandardCharsets.UTF_8),"notes.md","text/markdown").format());
    }
    @Test public void filenameWinsOverGenericProviderMime()throws Exception{
        String json=J.obj("messages",new JSONArray().put(J.obj("role","user","text","Question.")).put(J.obj("role","assistant","text","Answer."))).toString();
        ChatInput.Parsed p=ChatInput.file(json.getBytes(StandardCharsets.UTF_8),"chat.JSON","text/plain");assertEquals("json",p.format());assertEquals(2,p.messages());
        assertEquals("text",ChatInput.file("A short project note.".getBytes(StandardCharsets.UTF_8),"Attachment","text/plain; charset=utf-8").format());
    }
    @Test public void htmlExportStillParsesMessages()throws Exception{
        String html="<title>Project discussion</title><div data-message-author-role='user'>What needs checking?</div><div data-message-author-role='assistant'>Confirm the denominator.</div>";
        ChatInput.Parsed p=ChatInput.file(html.getBytes(StandardCharsets.UTF_8),"chat.html","text/html");assertEquals("html",p.format());assertEquals(2,p.messages());assertEquals("Project discussion",p.title());
    }
    @Test public void invalidTextGetsAFileErrorRatherThanASignInError(){
        for(byte[] bytes:new byte[][]{new byte[0],new byte[]{(byte)255,0,0},new byte[]{65,0,66}}){
            Exception e=assertThrows(IllegalArgumentException.class,()->ChatInput.file(bytes,"notes.txt","text/plain"));assertFalse(e.getMessage().contains("sign-in"));
        }
        assertThrows(IllegalArgumentException.class,()->ChatInput.file("x".repeat(1000001).getBytes(StandardCharsets.UTF_8),"long.txt","text/plain"));
        assertThrows(IllegalArgumentException.class,()->ChatInput.file("not a word file".getBytes(StandardCharsets.UTF_8),"notes.docx","application/octet-stream"));
    }
    @Test public void malformedExportDoesNotBecomePlainNotes(){
        Exception e=assertThrows(IllegalArgumentException.class,()->ChatInput.file("{\"messages\":".getBytes(StandardCharsets.UTF_8),"chat.json","application/json"));assertTrue(e.getMessage().contains("JSON"));
        e=assertThrows(IllegalArgumentException.class,()->ChatInput.file("<title>Details could not be loaded.</title>".getBytes(StandardCharsets.UTF_8),"chat.html","text/html"));assertTrue(e.getMessage().contains("did not include"));
    }
    @Test public void sharedLinkErrorIdentifiesUnavailableContent(){
        assertTrue(ChatInput.linkError(503).contains("couldn’t load"));assertTrue(ChatInput.linkError(503).contains("HTTP 503"));
        assertTrue(ChatInput.linkError(403).contains("isn’t allowing access"));assertTrue(ChatInput.linkError(429).contains("limiting requests"));
    }
    private int flatten(Object value,JSONArray values)throws Exception{int at=values.length();values.put(JSONObject.NULL);Object out=value;
        if(value instanceof JSONObject o){JSONObject object=new JSONObject();for(String key:J.keys(o))object.put("_"+flatten(key,values),flatten(o.opt(key),values));out=object;}
        else if(value instanceof JSONArray a){JSONArray array=new JSONArray();for(int i=0;i<a.length();i++)array.put(flatten(a.opt(i),values));out=array;}
        values.put(at,out);return at;
    }
}
