package com.arbi11.quib27;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.List;
import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Test;
import static org.junit.Assert.*;

public class CodexSessionTest {
    private static final String KEY="0123456789abcdef";
    private static final String FILE="Session-"+KEY+".json";
    private static final String WHEN="2026-12-25T22:10:00.000Z";
    private static final String SAMPLE="""
        {
          "schema": "quib.codex.conversation.v1",
          "session": "0123456789abcdef",
          "title": "Synthetic session",
          "updatedAt": "2026-12-25T22:10:00.000Z",
          "messages": [
            {"role": "user", "content": "Question?"},
            {"role": "assistant", "content": "Answer."}
          ]
        }
        """;

    private static byte[] bytes(String text){return text.getBytes(StandardCharsets.UTF_8);}
    private static CodexSession parse(String text){return CodexSession.parse(FILE,bytes(text));}
    private static void reject(String text){assertThrows(IllegalArgumentException.class,()->parse(text));}

    @Test public void preservesDesktopIdentityAndExposesSyncDetails()throws Exception{
        CodexSession c=parse(SAMPLE);
        assertEquals(KEY,c.key());
        assertEquals(Instant.parse(WHEN).toEpochMilli(),c.updatedAt());
        assertEquals("Synthetic session",c.chat().title());
        assertEquals(2,c.chat().messages());
        JSONObject d=c.details();
        assertEquals("codex-json",d.getString("format"));
        assertEquals("codex_drive",d.getString("import_method"));
        assertEquals(KEY,d.getString("codex_session"));
        assertEquals(c.updatedAt(),d.getLong("codex_updated_at"));
        assertEquals("Message 2 · assistant",d.getString("last_locator"));
        assertFalse(d.getString("warning").contains("separate import"));
    }

    @Test public void producesTheSamePassagesAsExistingManualChatImport()throws Exception{
        String content="## Résumé 🔍\r\n\r\n| A | B |\r\n|---|---|\r\n| 1 | 2 |\r\n    indented\n"+"A long paragraph. ".repeat(300);
        JSONObject doc=new JSONObject(SAMPLE);
        doc.getJSONArray("messages").getJSONObject(1).put("content",content);
        byte[] body=bytes(doc.toString());
        ChatInput.Parsed manual=ChatInput.file(body,FILE,"application/json");
        ChatInput.Parsed synced=CodexSession.parse(FILE,body).chat();
        assertTrue(synced.units().length()>2);
        assertEquals(manual.units().toString(),synced.units().toString());
        assertEquals("Message 2 · assistant · passage 2",synced.units().getJSONObject(2).getString("locator"));
    }

    @Test public void titleEditsDoNotRekeyAConversation(){
        CodexSession first=parse(SAMPLE);
        CodexSession next=parse(SAMPLE.replace("Synthetic session","Renamed").replace("Answer.","Revised.")
                .replace(WHEN,"2026-12-25T22:10:00.123Z"));
        assertEquals(first.key(),next.key());
        assertEquals(first.updatedAt()+123,next.updatedAt());
        assertNotEquals(first.chat().title(),next.chat().title());
        assertNotEquals(first.chat().units().toString(),next.chat().units().toString());
    }

    @Test public void requiresCanonicalFilenameAndMatchingEmbeddedKey(){
        assertEquals(KEY,CodexSession.fileKey(FILE));
        assertEquals("",CodexSession.fileKey(null));
        for(String name:List.of("./"+FILE,FILE+" ",FILE+"\n","session-"+KEY+".json",FILE.replace(".json"," (1).json"),
                "Session-0123456789ABCDEF.json","Session-0123456789abcde.json","Session-"+KEY+".JSON","Assistant.json")){
            assertEquals("",CodexSession.fileKey(name));
            assertThrows(IllegalArgumentException.class,()->CodexSession.parse(name,bytes(SAMPLE)));
        }
        reject(SAMPLE.replace(KEY,"aaaaaaaaaaaaaaaa"));
        reject(SAMPLE.replace(KEY,"0123456789ABCDEF"));
    }

    @Test public void rejectsUnknownDuplicateMissingAndNonStringFields(){
        reject(SAMPLE.replace(".v1",".v2"));
        reject(SAMPLE.replace("\"title\":","\"title\":\"dupe\",\"title\":"));
        reject(SAMPLE.replace("\"role\": \"user\"","\"role\":\"assistant\",\"role\":\"user\""));
        reject(SAMPLE.replace("\"messages\":","\"project\":\"Sample\",\"messages\":"));
        reject(SAMPLE.replace("\"content\": \"Answer.\"","\"tool\":\"hidden\",\"content\":\"Answer.\""));
        reject(SAMPLE.replace("\"content\": \"Answer.\"","\"content\":42"));
        reject(SAMPLE.replace("\"Synthetic session\"","null"));
        reject(SAMPLE.replace("\"session\": \"0123456789abcdef\",",""));
        reject(SAMPLE.replace("Answer.","   "));
        reject(SAMPLE.replace("assistant","system"));
        reject(SAMPLE.replace("assistant","user"));
        reject(SAMPLE.replace("user","assistant"));
        reject(SAMPLE+"{}");
        reject("/*comment*/"+SAMPLE);
        reject(SAMPLE.replace("Synthetic session","Spoof\\nline"));
        reject(SAMPLE.replace("Question?","Bad\\u0000content"));
        reject(SAMPLE.replace("Question?","Bad\\ud800text"));
    }

    @Test public void rejectsInvalidUtf8AndKeepsErrorMessagesPrivate(){
        byte[] corrupt=bytes(SAMPLE);
        corrupt[SAMPLE.indexOf("Question")]=(byte)0xff;
        assertThrows(IllegalArgumentException.class,()->CodexSession.parse(FILE,corrupt));
        Exception error=assertThrows(IllegalArgumentException.class,
            ()->parse(SAMPLE.replace(WHEN,"Unexpected synthetic text")));
        assertFalse(error.getMessage().contains("synthetic text"));
        assertNull(error.getCause());
    }

    @Test public void requiresRealUtcDates(){
        for(String stamp:List.of("2026-02-29T00:00:00.000Z","2026-12-25T24:00:00.000Z",
            "2026-12-25T10:00:00+01:00","2026-12-25T10:00:00.0017Z","invalid","2026-12-25"))
            reject(SAMPLE.replace(WHEN,stamp));
        assertEquals(parse(SAMPLE).updatedAt(),parse(SAMPLE.replace(".000Z","Z")).updatedAt());
    }

    @Test public void acceptsOverSixHundredThousandCharactersAndOverOneThousandMessages()throws Exception{
        JSONArray messages=new JSONArray();
        for(int n=0;n<1_200;n++)
            messages.put(J.obj("role",n%2==0?"user":"assistant","content",n+" "+"sample ".repeat(80)));
        String exported=new JSONObject(SAMPLE).put("messages",messages).toString();
        CodexSession c=parse(exported);
        assertEquals(1_200,c.chat().messages());
        assertEquals(1_200,c.chat().units().length());
        assertTrue(c.chat().units().getJSONObject(1_199).getString("text").startsWith("1199 "));
    }

    @Test public void refusesOversizedInputWithoutSilentTruncation(){
        reject(SAMPLE.replace("Answer.","x".repeat(1_000_000)));
        assertThrows(IllegalArgumentException.class,
            ()->CodexSession.parse(FILE,new byte[CodexSession.MAX_BYTES+1]));
    }
}
