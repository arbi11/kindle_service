package com.arbi11.quib27;

import org.json.*;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import java.io.*;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.*;
import java.util.zip.*;
import static org.junit.Assert.*;

public class ClaudeImportTest {
    @Rule public TemporaryFolder folder=new TemporaryFolder();
    private static final String ID="12345678-1234-1234-abcd-123456789abc";
    private static final String LINK="https://claude.ai/share/"+ID;
    private static JSONObject turn(String id,String parent,String sender,String text){
        return J.obj("uuid",id,"parent_message_uuid",parent,"sender",sender,"text",text);
    }
    private static JSONObject chat(String title,String question){
        return J.obj("name",title,"updated_at","2026-12-15T10:12:33Z","chat_messages",new JSONArray()
            .put(turn("a",null,"human",question)).put(turn("b","a","assistant","Friday.")));
    }
    private File file(String text)throws Exception{
        File f=folder.newFile();Files.write(f.toPath(),text.getBytes(StandardCharsets.UTF_8));return f;
    }
    private File zip(String... entries)throws Exception {
        File f=folder.newFile();
        try(ZipOutputStream zip=new ZipOutputStream(new FileOutputStream(f))){
            for(int i=0;i<entries.length;i+=2){
                zip.putNextEntry(new ZipEntry(entries[i]));
                zip.write(entries[i+1].getBytes(StandardCharsets.UTF_8));zip.closeEntry();
            }
        }
        return f;
    }
    @Test public void legacyExportKeepsRolesAndSourcePositions()throws Exception {
        String json=chat("Tape review","When?").toString();
        var c=ChatInput.file(json.getBytes(StandardCharsets.UTF_16),"claude.JSON","text/plain");
        assertEquals("Tape review",c.title());assertEquals(2,c.messages());assertEquals("claude-json",c.format());
        assertEquals("user",c.units().getJSONObject(0).getString("role"));
        assertEquals("assistant",c.units().getJSONObject(1).getString("role"));
        assertEquals("Claude · Message 2 · assistant",c.units().getJSONObject(1).getString("locator"));
    }
    @Test public void blocksWinWithoutDuplicatingTextOrIncludingPrivateData()throws Exception {
        JSONObject c=chat("Demo","When?");JSONArray rows=c.getJSONArray("chat_messages");
        rows.getJSONObject(0).put("attachments",new JSONArray().put(J.obj("extracted_content","secret")));
        rows.getJSONObject(1).put("text","secret").put("content",new JSONArray()
            .put(J.obj("type","thinking","text","secret")).put(J.obj("type","text","text","First"))
            .put(J.obj("type","tool_result","text","secret")).put(J.obj("type","text","hidden",true,"text","secret"))
            .put(J.obj("type","text","text","second.")));
        rows.put(turn("c","b","assistant","secret").put("content",new JSONArray().put(J.obj("type","tool_use","text","secret"))));
        rows.put(turn("d","c","system","secret"));
        var result=ClaudeChat.snapshot(J.obj("snapshot",c).toString(),true);
        assertEquals(2,result.messages());assertFalse(result.units().toString().contains("secret"));
        assertEquals("First\nsecond.",result.units().getJSONObject(1).getString("text"));
        assertEquals(result.units().toString(),ClaudeArchive.read(file("["+c+"]"),0).units().toString());
    }
    @Test public void snapshotRootAndTitlePreserveContinuationsAcrossEmptyRows()throws Exception {
        JSONArray messages=new JSONArray()
            .put(turn("a","00000000-0000-4000-8000-000000000000","human","When?"))
            .put(turn("b","a","assistant","Checking."))
            .put(turn("c","b","assistant","").put("content",new JSONArray()))
            .put(turn("d","c","assistant","Friday."));
        JSONObject snapshot=J.obj("snapshot_name","Shared calendar","chat_messages",messages);
        var result=ClaudeChat.snapshot(snapshot.toString(),true);
        assertEquals("Shared calendar",result.title());
        assertEquals(3,result.messages());
        assertEquals("Friday.",result.units().getJSONObject(2).getString("text"));
        assertEquals(result.title(),ClaudeArchive.read(file("["+snapshot+"]"),0).title());
        messages.getJSONObject(3).put("truncated",true);
        assertThrows(IllegalArgumentException.class,()->ClaudeChat.snapshot(snapshot.toString(),true));
    }
    @Test public void followsSelectedBranchEvenWhenStoredOutOfOrder()throws Exception {
        JSONObject c=J.obj("current_leaf_message_uuid","c","chat_messages",new JSONArray()
            .put(turn("b","a","assistant","obsolete")).put(turn("c","a","assistant","chosen")).put(turn("a",null,"human","Q")));
        var result=ClaudeChat.parse(c,"Demo","claude-json");
        assertEquals(2,result.messages());assertEquals("chosen",result.units().getJSONObject(1).getString("text"));
        c.remove("current_leaf_message_uuid");
        assertThrows(IllegalArgumentException.class,()->ClaudeChat.parse(c,"Demo","claude-json"));
    }
    @Test public void missingParentsCyclesAndHiddenOnlyRepliesFail()throws Exception {
        for(String parent:List.of("missing","b")){
            JSONObject c=chat("X","Q");
            c.getJSONArray("chat_messages").getJSONObject(1).put("parent_message_uuid",parent);
            assertThrows(IllegalArgumentException.class,()->ClaudeChat.parse(c,"T","claude-json"));
        }
        JSONObject c=chat("X","Q");
        c.getJSONArray("chat_messages").getJSONObject(1).put("is_hidden",true);
        assertThrows(IllegalArgumentException.class,()->ClaudeChat.parse(c,"T","claude-json"));
    }
    @Test public void largeConversationsAndUnicodeBoundaries()throws Exception {
        JSONArray turns=new JSONArray();
        for(int i=0;i<534;i++)turns.put(J.obj("sender",i%2==0?"human":"assistant","text","turn "+i));
        var c=ClaudeChat.parse(J.obj("chat_messages",turns),"Long","claude-json");
        assertEquals(534,c.messages());assertEquals("turn 533",c.units().getJSONObject(533).getString("text"));
        String content="x".repeat(1799)+"🚀終";
        JSONArray parts=ChatInput.chunks(content,"user","Q");
        assertEquals("🚀終",parts.getJSONObject(1).getString("text"));
        assertThrows(IllegalArgumentException.class,()->ClaudeChat.parse(chat("X","y".repeat(1000001)),"T","claude-json"));
    }
    @Test public void archiveListsOnlyMetadataAndReadsSelectedConversation()throws Exception {
        String body="["+chat("Repeated","First private question")+","+chat("Repeated","Second question")+"]";
        for(File f:List.of(file(body),zip("users.json","secret","export/conversations.json",body))){
            boolean packed=Files.readAllBytes(f.toPath())[0]=='P';
            JSONArray options=ClaudeArchive.choices(f,packed?"DATA.ZIP":"conversations.json",null);
            assertEquals(2,options.length());assertFalse(options.toString().contains("question"));
            assertEquals("2026-12-15",options.getJSONObject(0).getString("date"));
            var result=ClaudeArchive.read(f,1);
            assertEquals("Second question",result.units().getJSONObject(0).getString("text"));
            assertFalse(result.units().toString().contains("private"));
            assertThrows(IOException.class,()->ClaudeArchive.read(f,2));
        }
    }
    @Test public void onlyOneExpectedArchiveMemberAndNoTrailingData()throws Exception {
        String body="["+chat("X","Q")+"]";
        for(File f:List.of(zip("accounts.json","{}"),zip("../conversations.json",body),
                zip("conversations.json",body,"other/conversations.json",body),zip("conversations.json",body+" trailing"),file("broken zip")))
            assertThrows(IOException.class,()->ClaudeArchive.choices(f,"export.zip",null));
        assertThrows(IOException.class,()->ClaudeArchive.choices(file(body.substring(0,body.length()-3)),"chat.json",null));
        assertNull(ClaudeArchive.choices(file("[{\"mapping\":{}}]"),"chat.json",null));
    }
    @Test public void sharedUrlsAreCanonicalAndIsolated()throws Exception {
        assertEquals(LINK,ChatShares.sharedUrlInText("A Claude chat\n"+LINK+"/?utm=x#preview"));
        assertEquals(LINK,ChatShares.sourceUrl(LINK+"?x=1#y"));
        for(String prefix:List.of("https://claude.ai/chat/","http://claude.ai/share/","https://user@claude.ai/share/",
                "https://claude.ai.invalid/share/","https://claude.ai:443/share/","https://claude.ai/%73hare/"))
            assertThrows(IllegalArgumentException.class,()->ChatShares.sourceUrl(prefix+ID));
        assertThrows(IllegalArgumentException.class,()->ChatShares.sharedUrlInText("https://claude.ai/chat/"+ID));
        assertThrows(IllegalArgumentException.class,()->ChatShares.sharedUrlInText(LINK+" https://chatgpt.com/share/"+ID));
        URI source=URI.create(LINK);
        assertTrue(ChatShares.allowedRedirect(source,URI.create(LINK+"/")));
        for(String other:List.of(LINK.replace("claude.ai","chatgpt.com"),LINK.replace("abcd","1234"),LINK+"/more","https://claude.ai/login"))
            assertFalse(ChatShares.allowedRedirect(source,URI.create(other)));
    }
    @Test public void flatSnapshotIndicesAndFileReaderAgree()throws Exception {
        JSONObject c=J.obj("name","Example","chat_messages",new JSONArray()
            .put(J.obj("sender","assistant","text","Later","index",1))
            .put(J.obj("sender","human","text","Earlier","index",0)));
        String html="<script id='__NEXT_DATA__' type='application/json'>"+J.obj("props",J.obj("pageProps",J.obj("snapshot",c)))+"</script>";
        var expected=ClaudeChat.snapshot(html,false);
        assertEquals("Earlier",expected.units().getJSONObject(0).getString("text"));
        assertEquals(expected.units().toString(),ClaudeArchive.read(file("["+c+"]"),0).units().toString());
    }
    @Test public void wrongFormatDoesNotExtractArbitraryNestedTools()throws Exception {
        JSONObject body=J.obj("error","unavailable","tool_result",chat("Do not read","secret"));
        assertThrows(IllegalArgumentException.class,()->ClaudeChat.snapshot(body.toString(),true));
        assertThrows(IOException.class,()->ClaudeArchive.choices(zip("conversations.json","[]"),"sample.zip",null));
        String input="["+chat("Demo","Q")+"]";
        File f=folder.newFile();Files.write(f.toPath(),input.getBytes(StandardCharsets.UTF_16));
        assertEquals(1,ClaudeArchive.choices(f,"CONVERSATIONS.JSON",null).length());
        assertEquals("Demo",ClaudeArchive.read(f,0).title());
    }
    @Test public void publicSnapshotAndExportHaveIdenticalEvidenceForDeduplication()throws Exception {
        JSONObject c=chat("Title","When?");
        var result=ChatShares.fetch(LINK,(u,json,p)->{
            assertEquals("https://claude.ai/api/chat_snapshots/"+ID,u);assertTrue(json);
            return new ChatShares.Response(200,c.toString());
        },p->{});
        assertEquals(LINK,result.url());assertEquals("claude-json",result.format());
        assertEquals(ChatInput.parse(c.toString(),true,"export").units().toString(),result.chat().units().toString());
    }
    @Test public void publicPageFallbackIgnoresButtonsScriptsAndPreviewPages()throws Exception {
        String page="<title>Tape review - Claude</title><div data-testid=user-message>When?<button>copy</button></div>"+
            "<div class=font-claude-message>Friday.<script>bad()</script></div>";
        var result=ChatShares.fetch(LINK,(url,json,p)->new ChatShares.Response(json?404:200,json?"":page),p->{});
        assertEquals("Tape review",result.chat().title());assertEquals("claude-html",result.format());
        assertFalse(result.chat().units().toString().contains("copy"));assertFalse(result.chat().units().toString().contains("bad"));
        assertThrows(IOException.class,()->ChatShares.fetch(LINK,(u,j,p)->new ChatShares.Response(200,"<title>Sign in to Claude</title>"),p->{}));
    }
    @Test public void noMoreRequestsAfterAuthOrRateLimit() {
        for(int status:List.of(401,403,429)){
            List<String> urls=new ArrayList<>();
            IOException error=assertThrows(IOException.class,()->ChatShares.fetch(LINK,(u,json,p)->{
                urls.add(u);return new ChatShares.Response(status,"");
            },p->{}));
            assertEquals(1,urls.size());assertTrue(error.getMessage().contains(Integer.toString(status)));
        }
    }
}
