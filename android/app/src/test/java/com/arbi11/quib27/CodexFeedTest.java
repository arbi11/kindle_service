package com.arbi11.quib27;
import org.junit.Test;
import static java.nio.charset.StandardCharsets.UTF_8;
import static org.junit.Assert.*;
import org.json.JSONArray;
import org.json.JSONObject;
public class CodexFeedTest {
    private static final String P="folder12345678", N="00000000000000000000000000000000";
    private static final String DATA="""
        {"schema":"quib.codex.conversation.v1","session":"1234567812345678","title":"Synthetic",
        "updatedAt":"2026-12-20T01:00:00.000Z","messages":[{"role":"user","content":"Sample"},
        {"role":"assistant","content":"Example"}]}
        """;
    private String feed(String items){
        return "{\"schema\":\"quib.codex.feed.v1\",\"folder\":\""+P+"\",\"project\":\"Sample\",\"nonce\":\""+N+"\",\"sessions\":["+items+"]}";
    }
    private void rejects(String data){
        assertThrows(IllegalArgumentException.class,()->CodexFeed.parse(data.getBytes(UTF_8),"Sample",P,N));
    }
    @Test public void acceptsTemplateAndDesktopOrdering(){
        assertTrue(CodexFeed.parse(CodexFeed.template("Example",P,N).getBytes(UTF_8),"Example",P,N).isEmpty());
        assertEquals(1,CodexFeed.parse(feed(DATA).getBytes(UTF_8),"Sample",P,N).size());
        assertEquals(2,CodexFeed.parse(feed(DATA+","+DATA.replace("1234567812345678","1234567812345679")).getBytes(UTF_8),"Sample",P,N).size());
    }
    @Test public void exactMatchesAndUniqueKeys(){
        String s=feed(DATA);
        for(String other:new String[]{"Example","sample","Sample ","Sample/Subfolder","another_project"})rejects(s.replace("Sample",other));
        rejects(s.replace(P,P+"1"));
        rejects(s.replace(N,"1"+N.substring(1)));
        rejects(feed(DATA+","+DATA));
        rejects(s.replace("\"project\":","\"project\":\"Example\",\"project\":"));
        rejects(s.replace("\"session\":","\"session\":\"0000000000000000\",\"session\":"));
        rejects(s.replace("quib.codex.feed.v1","quib.codex.feed.v2"));
        rejects(s.replace("\"messages\":","\"other\":"));
        rejects(s+"{}");
        rejects(s.substring(0,s.length()-1));
    }
    @Test public void privateIndexUsesExactUniqueNamesAndIds(){
        String empty=CodexFeed.projectTemplate("root1",N);
        String pair="{\"project\":\"Sample\",\"folder\":\"folderABC\"}";
        String good=empty.replace("[]","["+pair+"]");
        assertTrue(CodexFeed.projects(empty.getBytes(UTF_8),"root1",N).isEmpty());
        var map=CodexFeed.projects(good.getBytes(UTF_8),"root1",N);
        assertEquals("folderABC",map.get("Sample"));
        assertFalse(map.containsKey("sample"));
        for(String bad:new String[]{good.replace("root1","root2"),good.replace("folderABC","root1"),
                good.replace(N,N+"1"),good.replace("Sample","Sample/Other"),good.replace("Sample"," Sample"),
                good.replace(pair,pair+","+pair.replace("Sample","Other")),
                good.replace(pair,pair+","+pair.replace("folderABC","folderDEF")),
                good.replace(pair,pair+",null"),good+"{}"}){
            assertThrows(IllegalArgumentException.class,()->CodexFeed.projects(bad.getBytes(UTF_8),"root1",N));
        }
    }
    @Test public void mediaIntegrityChecked()throws Exception{
        byte[] data=feed(DATA).getBytes(UTF_8);
        byte[] sha=java.security.MessageDigest.getInstance("SHA-256").digest(data);
        String hash=java.util.HexFormat.of().formatHex(sha);
        DriveApi api=new DriveApi((m,url,type,b)->{
            assertEquals("GET",m);assertEquals("/drive/v3/files/id1?alt=media",url);
            return J.obj("raw",data);
        });
        assertArrayEquals(data,api.codexBytes(new DriveApi.Feed("id1",N,hash,data.length)));
        assertThrows(DriveApi.Failure.class,()->api.codexBytes(new DriveApi.Feed("id1",N,hash,data.length-1)));
        assertThrows(DriveApi.Failure.class,()->api.codexBytes(new DriveApi.Feed("id1",N,"BAD",data.length)));
    }
}
