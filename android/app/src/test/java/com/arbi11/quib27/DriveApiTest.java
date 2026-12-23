package com.arbi11.quib27;

import org.json.*;
import org.junit.Test;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.net.URLDecoder;
import java.util.*;
import java.util.regex.*;
import static java.nio.charset.StandardCharsets.UTF_8;
import static org.junit.Assert.*;

public final class DriveApiTest {
    private static final String FOLDER="application/vnd.google-apps.folder";
    private static final String DOC="application/vnd.google-apps.document";
    private static final String JSON="application/json";
    private static final String ROOT="rootID",BASE="/drive/v3/files";

    /** A strict in-memory Drive endpoint. No Google account, real token or HTTP connection needed. */
    private static final class Remote implements DriveApi.Http {
        final Map<String,JSONObject> files=new LinkedHashMap<>();
        final Map<String,String> texts=new HashMap<>();
        boolean lostResponse,partial;
        int writes;
        String lastMethod;
        Remote(){
            files.put(ROOT,J.obj("id",ROOT,"name","meeting notes","mimeType",FOLDER,"ownedByMe",true,
                    "shared",false,"trashed",false,"parents",new JSONArray().put("myDrive")));
        }
        @Override public JSONObject send(String method,String path,String type,byte[] bytes)throws IOException{
            if(path.equals("/drive/v3/about?fields=user(permissionId,emailAddress)"))
                return J.obj("user",J.obj("permissionId","current","emailAddress","test@example.invalid"));
            if(path.equals(BASE+"/root?fields=id"))return J.obj("id","myDrive");
            if(path.startsWith(BASE+"?spaces=")){
                assertEquals("GET",method);
                String query=URLDecoder.decode(path.split("&q=")[1].split("&fields=")[0],"UTF-8");
                Matcher matcher=Pattern.compile("appProperties has \\{ key='quibMirror' and value='([a-zA-Z0-9_-]+)' \\}").matcher(query);
                assertTrue(query,matcher.matches());
                JSONArray hits=new JSONArray();
                for(JSONObject row:files.values()){
                    JSONObject props=row.optJSONObject("appProperties");
                    if(props!=null&&matcher.group(1).equals(props.optString("quibMirror")))hits.put(row);
                }
                return J.obj("files",hits,"incompleteSearch",partial);
            }
            boolean upload=path.startsWith("/upload");
            String base=path.split("\\?")[0].substring(upload?7:0);
            assertTrue(base.startsWith(BASE));
            boolean creating=base.equals(BASE);
            String id=creating?"item"+(files.size()+1):base.substring(BASE.length()+1);
            if(!creating&&!files.containsKey(id))throw new DriveApi.Failure(404,"Missing");
            if(method.equals("GET")){
                assertFalse(upload);assertFalse(creating);
                return files.get(id);
            }
            writes++;lastMethod=method;
            assertEquals(creating?"POST":"PATCH",method);
            String input=new String(bytes,UTF_8),media="";
            if(upload){
                assertArrayEquals(bytes,input.getBytes(UTF_8));
                assertTrue(path.endsWith("&uploadType=multipart"));
                assertTrue(type.startsWith("multipart/related; boundary="));
                String boundary=type.substring(type.indexOf('=')+1);
                String[] parts=input.split(Pattern.quote("--"+boundary),-1);
                assertEquals(4,parts.length);assertEquals("--\r\n",parts[3]);
                assertTrue(parts[1].startsWith("\r\nContent-Type: application/json; charset=UTF-8\r\n\r\n"));
                media=parts[2].split("\r\n\r\n",2)[0];
                texts.put(id,parts[2].split("\r\n\r\n",2)[1].replaceFirst("\r\n$",""));
                input=parts[1].split("\r\n\r\n",2)[1];
            }else assertTrue(type.startsWith("application/json"));
            JSONObject changes;
            try{changes=new JSONObject(input);}catch(JSONException malformed){throw new IOException(malformed);}
            if(upload){
                String mime=changes.optString("mimeType");
                assertTrue(DOC.equals(mime)||JSON.equals(mime));
                assertEquals("\r\nContent-Type: "+(DOC.equals(mime)?"text/plain":JSON)+"; charset=UTF-8",media);
            }
            if(!creating)assertFalse(changes.has("parents"));
            JSONObject item=creating?J.obj("id",id,"ownedByMe",true,"trashed",false,"shared",false):files.get(id);
            for(String key:J.keys(changes))J.put(item,key,changes.opt(key));
            files.put(id,item);
            if(lostResponse){lostResponse=false;throw new IOException("Response interrupted");}
            return item;
        }
    }

    private final Remote drive=new Remote();
    private final DriveApi api=new DriveApi(drive);
    private String project,meeting,doc;

    private void seed()throws IOException{
        api.checkRoot(ROOT);
        project=api.folder(ROOT,"project-id","","Client");
        meeting=api.folder(project,"meeting-id","","Meeting · 9:12");
        doc=api.document(meeting,"doc-id","","Transcript","00:00  First passage");
    }

    @Test public void disconnectBeforeUploadBlocksWriteEvenAfterSuccessfulRead()throws IOException{
        seed();
        int writes=drive.writes;
        boolean[] active={true},disconnectOnRootCheck={false};
        DriveApi session=new DriveApi((method,path,type,body)->{
            JSONObject response=drive.send(method,path,type,body);
            if(path.startsWith(BASE+"/"+ROOT+"?")&&disconnectOnRootCheck[0])active[0]=false;
            return response;
        },()->active[0]);
        session.checkRoot(ROOT);
        disconnectOnRootCheck[0]=true;
        assertThrows(java.io.InterruptedIOException.class,
                ()->session.document(meeting,"doc-id",doc,"Transcript","Updated speech"));
        assertThrows(java.io.InterruptedIOException.class,session::account);
        assertEquals(writes,drive.writes);
    }

    @Test public void optingOutDuringLookupStopsThisMeetingsRequestsOnly()throws IOException{
        seed();
        int writes=drive.writes;
        boolean[] allowed={true};
        DriveApi batch=new DriveApi((method,path,type,body)->{
            JSONObject response=drive.send(method,path,type,body);
            if(path.startsWith(BASE+"/"+doc+"?"))allowed[0]=false;
            return response;
        });
        batch.checkRoot(ROOT);
        DriveApi meetingApi=batch.forMeeting(()->allowed[0]);
        assertThrows(DriveApi.MeetingExcluded.class,
            ()->meetingApi.document(meeting,"doc-id",doc,"Transcript","Private speech"));
        assertThrows(DriveApi.MeetingExcluded.class,
            ()->meetingApi.jsonFile(meeting,"notes","","Assistant.json","{}"));
        assertThrows(DriveApi.MeetingExcluded.class,
            ()->meetingApi.folder(project,"private-id","","Secret name"));
        assertEquals(writes,drive.writes);
        assertFalse(batch.forMeeting(()->true).folder(project,"other-id","","Other meeting").isEmpty());
        assertEquals(writes+1,drive.writes);
        allowed[0]=true;
        assertFalse(meetingApi.jsonFile(meeting,"notes","","Assistant.json","{}").isEmpty());
        assertEquals(writes+2,drive.writes);
    }

    @Test public void matchingNamesNeverMergeProjectsMeetingsOrDocuments()throws IOException{
        seed();
        String otherProject=api.folder(ROOT,"another-project","","Client");
        String otherMeeting=api.folder(project,"separate-id","","Meeting · 9:12");
        String otherDoc=api.document(otherMeeting,"other-doc","","Transcript","Other words");
        assertNotEquals(project,otherProject);assertNotEquals(meeting,otherMeeting);assertNotEquals(doc,otherDoc);
        assertEquals("00:00  First passage",drive.texts.get(doc));
        assertEquals("Other words",drive.texts.get(otherDoc));
        assertEquals("current",api.account().optString("permissionId"));
    }

    @Test public void renameChangesOnlyTheLabelAndCorrectionReplacesSameNativeDoc()throws IOException{
        seed();
        String title="Client’s plan · 研发 & sales";
        assertEquals(project,api.folder(ROOT,"project-id",project,"Renamed client"));
        assertEquals(meeting,api.folder(project,"meeting-id",meeting,title));
        assertEquals("PATCH",drive.lastMethod);
        assertEquals(title,drive.files.get(meeting).optString("name"));
        String corrected="00:00  Renée · 你好\n\n00:15  Next line 🔊";
        assertEquals(doc,api.document(meeting,"doc-id",doc,"Transcript",corrected));
        assertEquals("PATCH",drive.lastMethod);
        assertEquals(DOC,drive.files.get(doc).optString("mimeType"));
        assertEquals(corrected,drive.texts.get(doc));
        assertEquals(doc,api.document(meeting,"doc-id",doc,"Transcript",corrected));
        assertEquals(6,drive.writes);
        assertEquals(4,drive.files.size());
    }

    @Test public void nativeTranscriptAndRawAssistantJsonKeepSeparateIdsAndExactBytes()throws Exception{
        seed();
        String initial="{\"turns\":[]}";
        String updated="{\n  \"turns\" : [{\"question\":\"À demain? 🗓\",\"answer\":\"明天\\n10 h\"}]\n}\n";
        String assistant=api.jsonFile(meeting,"a1","","Assistant.json",initial);
        assertNotEquals(doc,assistant);
        assertEquals("POST",drive.lastMethod);
        assertEquals(initial,drive.texts.get(assistant));
        assertEquals(meeting,api.folder(project,"meeting-id",meeting,"New title"));
        assertEquals(assistant,api.jsonFile(meeting,"a1",assistant,"Assistant.json",updated));
        assertEquals("PATCH",drive.lastMethod);
        assertArrayEquals(updated.getBytes(UTF_8),drive.texts.get(assistant).getBytes(UTF_8));
        assertEquals("明天\n10 h",new JSONObject(drive.texts.get(assistant)).getJSONArray("turns")
            .getJSONObject(0).getString("answer"));
        assertEquals(assistant,api.jsonFile(meeting,"a1",assistant,"Assistant.json",updated));
        assertEquals(6,drive.writes);
        assertEquals("00:00  First passage",drive.texts.get(doc));
        assertEquals(5,drive.files.size());
        assertEquals(2,drive.texts.size());
        assertEquals("Assistant.json",drive.files.get(assistant).optString("name"));
        assertEquals(JSON,drive.files.get(assistant).optString("mimeType"));
        assertEquals(DOC,drive.files.get(doc).optString("mimeType"));
        assertEquals("Transcript",drive.files.get(doc).optString("name"));
        assertEquals(meeting,drive.files.get(assistant).optJSONArray("parents").optString(0));
        assertThrows(DriveApi.Failure.class,()->api.jsonFile(meeting,"a1",doc,"Assistant.json",initial));
        assertThrows(DriveApi.Failure.class,()->api.document(meeting,"a1",assistant,"Transcript","Wrong type"));
        J.put(drive.files.get(assistant),"shared",true);
        assertThrows(DriveApi.Failure.class,()->api.jsonFile(meeting,"a1",assistant,"Assistant.json",initial));
        assertEquals(doc,api.document(meeting,"doc-id",doc,"Transcript","00:15  Next passage"));
        assertEquals(updated,drive.texts.get(assistant));
    }

    @Test public void lostJsonResponseRecoversByIdentityAndRechecksPrivateAncestry()throws IOException{
        seed();
        String body="{\"answer\":\"R&D\"}";
        drive.lostResponse=true;
        assertThrows(IOException.class,()->api.jsonFile(meeting,"a1","","Assistant.json",body));
        String assistant=api.jsonFile(meeting,"a1","","Assistant.json",body);
        assertEquals(body,drive.texts.get(assistant));
        assertEquals(4,drive.writes);
        assertThrows(DriveApi.Failure.class,()->api.jsonFile(project,"a1","","Assistant.json",body));
        J.put(drive.files.get(project),"shared",true);
        assertThrows(DriveApi.Failure.class,()->api.jsonFile(meeting,"a1",assistant,"Assistant.json","{}"));
        assertEquals(4,drive.writes);
    }

    @Test public void rejectsInvalidDoubleEncodedOrOversizedJsonWithoutWriting()throws IOException{
        seed();
        for(String input:List.of("", "{", "\"{}\"", "{} []", "null")){
            assertEquals(400,assertThrows(DriveApi.Failure.class,
                    ()->api.jsonFile(meeting,"a1","","Assistant.json",input)).status);
        }
        String manyBytes="{\"answer\":\""+"感".repeat(1_700_000)+"\"}";
        assertEquals(413,assertThrows(DriveApi.Failure.class,
                ()->api.jsonFile(meeting,"a1","","Assistant.json",manyBytes)).status);
        assertEquals(3,drive.writes);
    }

    @Test public void missedUpdateResponseCanBeReconciledAfterUndo()throws IOException{
        seed();
        drive.lostResponse=true;
        assertThrows(IOException.class,()->api.document(meeting,"doc-id",doc,"Transcript","New words"));
        assertEquals("New words",drive.texts.get(doc));
        assertEquals(doc,api.document(meeting,"doc-id",doc,"Transcript","00:00  First passage"));
        assertEquals("00:00  First passage",drive.texts.get(doc));
        assertEquals(4,drive.files.size());
    }

    @Test public void replaysRecoverACommittedUploadWithoutDuplicatingContent()throws IOException{
        seed();
        drive.lostResponse=true;
        assertThrows(IOException.class,()->api.folder(project,"second","","Meeting"));
        String recovered=api.folder(project,"second","","Meeting");
        drive.lostResponse=true;
        assertThrows(IOException.class,()->api.document(recovered,"doc-2","","Transcript","Hello"));
        String file=api.document(recovered,"doc-2","","Transcript","Hello");
        assertEquals("Hello",drive.texts.get(file));
        assertEquals(5,drive.writes);
        assertEquals(6,drive.files.size());
    }

    @Test public void rejectsSharedMovedAndTrashedAncestorsEvenWhenFolderIdsAreCached()throws IOException{
        seed();
        for(String item:List.of(ROOT,project,meeting,doc)){
            JSONObject row=drive.files.get(item);
            for(String field:List.of("shared","trashed","ownedByMe","parents","mimeType")){
                Object before=row.opt(field);
                J.put(row,field,switch(field){
                    case "parents" -> new JSONArray().put("elsewhere");
                    case "mimeType" -> "application/pdf";
                    default -> !row.optBoolean(field);
                });
                DriveApi.Failure ex=assertThrows(DriveApi.Failure.class,
                        ()->api.document(meeting,"doc-id",doc,"Transcript","private draft"));
                assertEquals(409,ex.status);assertFalse(ex.getMessage().contains("private draft"));
                J.put(row,field,before);
            }
        }
        J.put(drive.files.get(meeting),"shared",true);
        assertThrows(DriveApi.Failure.class,()->api.document(meeting,"new","","Transcript","New upload"));
        assertEquals(3,drive.writes);
    }

    @Test public void refusesUnrelatedStaleMissingOrMalformedSavedIds()throws IOException{
        seed();
        assertThrows(DriveApi.Failure.class,()->api.folder(project,"unrelated",meeting,"No"));
        assertThrows(DriveApi.Failure.class,()->api.folder(project,"meeting-id","../untrusted?x=1","No"));
        assertEquals(404,assertThrows(DriveApi.Failure.class,
                ()->api.folder(project,"meeting-id","missing","No")).status);
        drive.files.get(doc).remove("appProperties");
        assertThrows(DriveApi.Failure.class,()->api.document(meeting,"doc-id",doc,"Transcript","New"));
        assertEquals(3,drive.writes);
    }

    @Test public void failClosedWhenPrivateRootNotVerifiedOrSelectionChanges()throws IOException{
        assertThrows(DriveApi.Failure.class,()->api.folder(ROOT,"key","","Test"));
        api.checkRoot(ROOT);
        J.put(drive.files.get(ROOT),"name","Another folder");
        assertThrows(DriveApi.Failure.class,()->api.checkRoot(ROOT));
        J.put(drive.files.get(ROOT),"name","meeting notes");
        assertThrows(DriveApi.Failure.class,()->api.folder(ROOT,"key","","Test"));
        J.put(drive.files.get(ROOT),"parents",new JSONArray().put("elsewhere"));
        assertThrows(DriveApi.Failure.class,()->api.checkRoot(ROOT));
        assertEquals(0,drive.writes);
    }

    @Test public void ambiguousPartialOrMovedSearchResultsNeverTriggerAnotherCreate()throws IOException{
        seed();
        drive.partial=true;
        assertThrows(DriveApi.Failure.class,()->api.folder(project,"missing","","No"));
        drive.partial=false;
        drive.files.put("copy",drive.files.get(meeting));
        assertThrows(DriveApi.Failure.class,()->api.folder(project,"meeting-id","","No"));
        drive.files.remove("copy");
        J.put(drive.files.get(meeting),"parents",new JSONArray().put("moved"));
        assertThrows(DriveApi.Failure.class,()->api.folder(project,"meeting-id","","No"));
        assertEquals(3,drive.writes);
    }

    @Test public void neverTruncateAnOversizeTranscript()throws IOException{
        seed();
        assertEquals(413,assertThrows(DriveApi.Failure.class,
                ()->api.document(meeting,"doc-id",doc,"Transcript","x".repeat(1_020_001))).status);
        assertEquals(3,drive.writes);
    }

    @Test public void limitedGrantStillRequiresThePickerSelectionToBeDirectlyInMyDrive()throws IOException{
        for(String visible:List.of("differentId",ROOT)){
            DriveApi limited=new DriveApi((method,path,type,body)->{
                if(path.equals(BASE+"/root?fields=id"))throw new DriveApi.Failure(404,"No access to root metadata");
                if(path.startsWith(BASE+"?spaces=drive&corpora=user&q=")){
                    assertTrue(URLDecoder.decode(path,"UTF-8").contains("'root' in parents and name='meeting notes'"));
                    return J.obj("files",new JSONArray().put(J.obj("id",visible)));
                }
                return drive.send(method,path,type,body);
            });
            if(!visible.equals(ROOT))assertThrows(DriveApi.Failure.class,()->limited.checkRoot(ROOT));
            else limited.checkRoot(ROOT);
        }
        assertEquals(0,drive.writes);
    }

    @Test public void rateLimitedAndPermissionDeniedAreDifferentFailures(){
        for(String code:List.of("userRateLimitExceeded","rateLimitExceeded","insufficientFilePermissions")){
            JSONObject error=J.obj("error",J.obj("errors",new JSONArray().put(J.obj("reason",code))));
            assertEquals(code.endsWith("LimitExceeded"),
                    DriveApi.throttled(new ByteArrayInputStream(error.toString().getBytes(UTF_8))));
        }
        assertFalse(DriveApi.throttled(null));
        assertFalse(DriveApi.throttled(new ByteArrayInputStream(new byte[300_000])));
    }
}
