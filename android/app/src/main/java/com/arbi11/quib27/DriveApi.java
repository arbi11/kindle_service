package com.arbi11.quib27;

import java.io.*;
import java.net.*;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Base64;
import java.util.function.BooleanSupplier;
import javax.net.ssl.HttpsURLConnection;
import org.json.*;
import static java.nio.charset.StandardCharsets.UTF_8;

/** One authorised account and root per sync pass. Never log URLs, uploaded text or error bodies. */
final class DriveApi {
    private static final String FOLDER="application/vnd.google-apps.folder";
    private static final String DOC="application/vnd.google-apps.document";
    private static final String JSON_FILE="application/json";
    private static final String JSON=JSON_FILE+"; charset=UTF-8";
    private static final int MAX_MULTIPART_BYTES=5_000_000;
    private static final String FILES="/drive/v3/files";
    private static final String FIELDS="id,name,mimeType,ownedByMe,shared,trashed,parents,appProperties";
    private static final String MARK="quibMirror", LOCATION="quibLocation", CONTENT="quibContent";
    private final Http http;
    private String root="",myDrive="";

    static final class Failure extends IOException {
        final int status;
        Failure(int status,String message){super(message);this.status=status;}
    }

    static final class MeetingExcluded extends IOException {}

    /** Keep batch authorization and cancellation, but check permission again for
     * every request. A meeting can be turned off during a folder lookup. */
    DriveApi forMeeting(BooleanSupplier enabled){
        DriveApi scoped=new DriveApi((method,path,type,body)->{
            if(!enabled.getAsBoolean())throw new MeetingExcluded();
            return http.send(method,path,type,body);
        });
        scoped.root=root;
        scoped.myDrive=myDrive;
        return scoped;
    }

    interface Http {
        JSONObject send(String method,String path,String type,byte[] body)throws IOException;
    }

    DriveApi(String accessToken){
        this(accessToken,()->true);
    }
    DriveApi(String accessToken,BooleanSupplier active){
        this((method,path,type,body)->exchange(accessToken,method,path,type,body),active);
    }
    DriveApi(Http transport){this(transport,()->true);}
    DriveApi(Http transport,BooleanSupplier active){
        this.http=(method,path,type,body)->{
            if(Thread.currentThread().isInterrupted()||!active.getAsBoolean())
                throw new InterruptedIOException("Drive sync stopped.");
            return transport.send(method,path,type,body);
        };
    }

    JSONObject account()throws IOException{
        JSONObject user=get("/drive/v3/about?fields=user(permissionId,emailAddress)").optJSONObject("user");
        if(user==null||user.optString("permissionId").isBlank())
            throw new Failure(401,"Reconnect your Google Drive account.");
        return user;
    }

    void checkRoot(String rootId)throws IOException{
        root="";
        JSONObject selected=meta(rootId);
        try{
            myDrive=id(get(FILES+"/root?fields=id").optString("id"));
        }catch(Failure e){
            // drive.file grants the picker selection, not necessarily metadata for My Drive itself.
            // Require the exact selected ID in a root-only search before trusting its parent.
            if(e.status!=403&&e.status!=404)throw e;
            String q="'root' in parents and name='meeting notes' and trashed=false";
            JSONObject result=get(FILES+"?spaces=drive&corpora=user&q="+URLEncoder.encode(q,"UTF-8")+
                    "&fields=incompleteSearch,files(id)");
            if(result.optBoolean("incompleteSearch")||J.list(result.optJSONArray("files")).stream()
                    .noneMatch(row->rootId.equals(row.optString("id"))))throw e;
            myDrive=parent(selected,FOLDER);
        }
        verifyRoot(selected);
        root=rootId;
    }

    private void verifyRoot(JSONObject folder)throws IOException{
        if(!"meeting notes".equals(folder.optString("name"))||!myDrive.equals(parent(folder,FOLDER)))
            throw new Failure(409,"Select your private meeting notes folder directly in My Drive.");
    }

    String folder(String parentId,String stableKey,String savedId,String name)throws IOException{
        return mirror(parentId,stableKey,savedId,name,FOLDER,null);
    }

    String document(String parentId,String stableKey,String savedId,String name,String text)throws IOException{
        if(text==null||text.length()>1_020_000)
            throw new Failure(413,"This file exceeds the size limit for a single Google Doc.");
        return mirror(parentId,stableKey,savedId,name,DOC,text);
    }

    String jsonFile(String parentId,String stableKey,String savedId,String name,String text)throws IOException{
        if(text!=null&&(text.length()>MAX_MULTIPART_BYTES||text.getBytes(UTF_8).length>MAX_MULTIPART_BYTES))
            throw tooLarge();
        // Validate without reserializing. In particular, never upload a quoted JSON string.
        try{
            JSONTokener parser=new JSONTokener(text==null?"":text);
            Object value=parser.nextValue();
            if(!(value instanceof JSONObject||value instanceof JSONArray)||parser.nextClean()!=0)
                throw new JSONException("Expected a single JSON object or array.");
        }catch(JSONException invalid){
            throw new Failure(400,"The Assistant file is not valid JSON.");
        }
        return mirror(parentId,stableKey,savedId,name,JSON_FILE,text);
    }

    private static Failure tooLarge(){
        return new Failure(413,"This file exceeds the 5 MB Drive upload limit for this sync.");
    }

    /** The key is scoped to the parent, type and local identity. Never adopt a same-name item. */
    private String mirror(String parentId,String key,String savedId,String name,String mime,String text)throws IOException{
        if(root.isEmpty()||key==null||key.isBlank()||name==null||name.isBlank())throw conflict();
        String mark=digest(mime+"\n"+id(parentId)+"\n"+key);
        JSONObject props=J.obj(MARK,mark,LOCATION,digest(parentId));
        if(text!=null)J.put(props,CONTENT,digest(text));
        JSONObject existing=savedId==null||savedId.isEmpty()?discover(mark):meta(savedId);
        boolean creating=existing==null;
        JSONObject changes=J.obj("name",name);
        String target="";
        if(creating){
            J.put(changes,"parents",new JSONArray().put(parentId));
        }else{
            target=verify(existing,mime,parentId,mark);
            JSONObject old=existing.optJSONObject("appProperties");
            if(text!=null&&props.optString(CONTENT).equals(old.optString(CONTENT)))text=null;
            if(text==null&&name.equals(existing.optString("name")))return target;
        }
        // Even a cached, unchanged project may have been shared or moved since the previous pass.
        checkAncestors(parentId,!FOLDER.equals(mime));
        String path=FILES+(creating?"":"/"+target)+"?fields="+FIELDS;
        String method=creating?"POST":"PATCH";
        JSONObject result;
        if(creating||text!=null){
            J.put(changes,"mimeType",mime);
            J.put(changes,"appProperties",props);
        }
        if(text==null){
            result=http.send(method,path,JSON,changes.toString().getBytes(UTF_8));
        }else{
            // Only the transcript is imported as a native Doc. JSON stays a raw UTF-8 file.
            String boundary="quib_"+J.id();
            String media=JSON_FILE.equals(mime)?JSON:"text/plain; charset=UTF-8";
            String upload="--"+boundary+"\r\nContent-Type: "+JSON+"\r\n\r\n"+changes+
                "\r\n--"+boundary+"\r\nContent-Type: "+media+"\r\n\r\n"+
                text+"\r\n--"+boundary+"--\r\n";
            byte[] body=upload.getBytes(UTF_8);
            if(body.length>MAX_MULTIPART_BYTES)throw tooLarge();
            result=http.send(method,"/upload"+path+"&uploadType=multipart",
                    "multipart/related; boundary="+boundary,body);
        }
        String remote=verify(result,mime,parentId,mark);
        if((!creating&&!remote.equals(target))||!name.equals(result.optString("name")))throw conflict();
        if(text!=null&&!props.optString(CONTENT).equals(result.optJSONObject("appProperties").optString(CONTENT)))
            throw conflict();
        return remote;
    }

    private void checkAncestors(String folder,boolean file)throws IOException{
        // At most two managed ancestors: meeting, then project. Their stored parent fingerprints
        // prevent sending more meeting text into a folder moved to another client's project.
        int depth=0;
        while(!root.equals(folder)){
            if(++depth>2)throw conflict();
            JSONObject row=meta(folder);
            folder=parent(row,FOLDER);
            JSONObject props=row.optJSONObject("appProperties");
            if(props==null||props.optString(MARK).isEmpty()||!digest(folder).equals(props.optString(LOCATION)))
                throw conflict();
        }
        if(file?depth!=2:depth>1)throw conflict();
        verifyRoot(meta(root));
    }

    private static String verify(JSONObject row,String mime,String parentId,String mark)throws Failure{
        JSONObject props=row.optJSONObject("appProperties");
        if(!parentId.equals(parent(row,mime))||props==null||!mark.equals(props.optString(MARK))||
                !digest(parentId).equals(props.optString(LOCATION)))throw conflict();
        return id(row.optString("id"));
    }

    private static String parent(JSONObject row,String mime)throws Failure{
        JSONArray parents=row.optJSONArray("parents");
        if(!mime.equals(row.optString("mimeType"))||!row.optBoolean("ownedByMe")||
                row.optBoolean("shared",true)||row.optBoolean("trashed",true)||parents==null||parents.length()!=1)
            throw conflict();
        return id(parents.optString(0));
    }

    private JSONObject meta(String fileId)throws IOException{
        JSONObject result=get(FILES+"/"+id(fileId)+"?fields="+FIELDS);
        if(!fileId.equals(result.optString("id")))throw conflict();
        return result;
    }

    // Discover a successful create whose response was lost. Include trashed and moved matches
    // so verify() can reject them rather than silently making another copy.
    private JSONObject discover(String mark)throws IOException{
        String q="appProperties has { key='"+MARK+"' and value='"+mark+"' }";
        JSONObject result=get(FILES+"?spaces=drive&corpora=user&pageSize=2&q="+URLEncoder.encode(q,"UTF-8")+
                "&fields=nextPageToken,incompleteSearch,files("+FIELDS+")");
        JSONArray files=result.optJSONArray("files");
        if(files==null||result.optBoolean("incompleteSearch")||files.length()>1||
                !result.optString("nextPageToken").isEmpty()||files.length()==1&&files.optJSONObject(0)==null)
            throw new Failure(409,"Drive could not identify a unique meeting item. Check for duplicate copies.");
        return files.optJSONObject(0);
    }

    // A per-file grant cannot be used to enumerate an arbitrary desktop-created tree.
    // Provision just one Quib-owned file under the exact, already mirrored project.
    record Feed(String file,String nonce,String hash,long size){}
    private static final String FEED_FIELDS=FIELDS+",size,sha256Checksum";
    private void checkCodexProject(String pid,String folder,String title)throws IOException{
        if(root.isEmpty()||title==null||title.isBlank()||pid.isEmpty())throw conflict();
        JSONObject p=meta(folder);
        String mark=digest(FOLDER+"\n"+id(root)+"\np"+pid);
        if(!folder.equals(verify(p,FOLDER,root,mark))||!title.equals(p.optString("name")))throw conflict();
    }
    Feed codexFeed(String pid,String folder,String title,String previous)throws IOException{
        checkCodexProject(pid,folder,title);
        return codexFile(folder,previous,CodexFeed.NAME,digest("quib.codex.feed.v1\n"+id(folder)+"\n"+pid),
                nonce->CodexFeed.template(title,folder,nonce));
    }
    Feed codexProjects(String previous)throws IOException{
        if(root.isEmpty())throw conflict();
        verifyRoot(meta(root));
        return codexFile(root,previous,CodexFeed.INDEX,digest(CodexFeed.INDEX_SCHEMA+"\n"+id(root)),
                nonce->CodexFeed.projectTemplate(root,nonce));
    }
    private Feed codexFile(String folder,String previous,String name,String mark,java.util.function.Function<String,String> template)throws IOException{
        JSONObject row=previous.isEmpty()?discover(mark):null;
        if(previous.isEmpty()&&row==null){
            // Never adopt or overwrite a visible same-name file without the private marker.
            String q="'"+id(folder)+"' in parents and trashed=false and name='"+name+"'";
            JSONObject page=get(FILES+"?spaces=drive&corpora=user&pageSize=2&q="+URLEncoder.encode(q,"UTF-8")+
                "&fields=nextPageToken,incompleteSearch,files(id)");
            if(page.optBoolean("incompleteSearch")||page.optJSONArray("files")==null||
                page.optJSONArray("files").length()!=0||!page.optString("nextPageToken").isEmpty())throw conflict();
            String nonce=J.id(),boundary="quib_"+J.id();
            JSONObject properties=J.obj(MARK,mark,LOCATION,digest(folder),"quibCodexNonce",nonce);
            JSONObject changes=J.obj("name",name,"mimeType",JSON_FILE,"parents",new JSONArray().put(folder),"appProperties",properties);
            String upload="--"+boundary+"\r\nContent-Type: "+JSON+"\r\n\r\n"+changes+
                    "\r\n--"+boundary+"\r\nContent-Type: "+JSON+"\r\n\r\n"+
                    template.apply(nonce)+"\r\n--"+boundary+"--\r\n";
            row=http.send("POST","/upload"+FILES+"?uploadType=multipart&fields="+FEED_FIELDS,
                    "multipart/related; boundary="+boundary,upload.getBytes(UTF_8));
            if(!nonce.equals(row.optJSONObject("appProperties")==null?"":row.optJSONObject("appProperties").optString("quibCodexNonce")))throw conflict();
        }else{
            String file=previous.isEmpty()?id(row.optString("id")):id(previous);
            row=get(FILES+"/"+file+"?fields="+FEED_FIELDS);
            if(!file.equals(row.optString("id")))throw conflict();
        }
        String file=verify(row,JSON_FILE,folder,mark);
        String nonce=row.optJSONObject("appProperties").optString("quibCodexNonce");
        String hash=row.optString("sha256Checksum");
        long size=row.optLong("size",-1);
        if(!name.equals(row.optString("name"))||!nonce.matches("[a-f0-9]{32}")||
                !hash.matches("[0-9a-f]{64}")||size<1||size>CodexFeed.MAX_BYTES)throw conflict();
        return new Feed(file,nonce,hash,size);
    }
    byte[] codexBytes(Feed feed)throws IOException{
        if(feed.size()<1||feed.size()>CodexFeed.MAX_BYTES)throw conflict();
        Object raw=get(FILES+"/"+id(feed.file())+"?alt=media").opt("raw");
        if(!(raw instanceof byte[] bytes)||bytes.length!=feed.size())throw conflict();
        try{
            byte[] sha=MessageDigest.getInstance("SHA-256").digest(bytes);
            StringBuilder hex=new StringBuilder(64);
            for(byte b:sha)hex.append(Integer.toHexString(256+(b&255)),1,3);
            if(!feed.hash().contentEquals(hex))throw conflict();
        }catch(NoSuchAlgorithmException impossible){throw new AssertionError(impossible);}
        return bytes;
    }

    private JSONObject get(String path)throws IOException{return http.send("GET",path,null,null);}
    private static String id(String value)throws Failure{
        if(value==null||!value.matches("[a-zA-Z0-9_-]{1,256}"))throw conflict();
        return value;
    }

    static String digest(String s){
        try{
            return Base64.getUrlEncoder().withoutPadding().encodeToString(
                    MessageDigest.getInstance("SHA-256").digest(s.getBytes(UTF_8)));
        }catch(NoSuchAlgorithmException impossible){throw new AssertionError(impossible);}
    }
    private static Failure conflict(){
        return new Failure(409,"A Drive item has moved, was shared, or no longer matches The Quib. Check the original folders.");
    }

    private static JSONObject exchange(String token,String method,String path,String type,byte[] body)throws IOException{
        HttpsURLConnection connection=null;
        try{
            connection=(HttpsURLConnection)new URL("https://www.googleapis.com"+path).openConnection();
            connection.setInstanceFollowRedirects(false);
            connection.setUseCaches(false);
            connection.setConnectTimeout(12_000);
            connection.setReadTimeout(25_000);
            connection.setRequestMethod(method);
            connection.setRequestProperty("Authorization","Bearer "+token);
            if(body!=null){
                connection.setDoOutput(true);
                connection.setRequestProperty("Content-Type",type);
                connection.setFixedLengthStreamingMode(body.length);
                try(OutputStream out=connection.getOutputStream()){out.write(body);}
            }
            int code=connection.getResponseCode();
            // Drive may also return HTTP 403 for caller or project rate limits. Preserve
            // real permission failures and let the queue back off on throttling.
            if(code==403&&throttled(connection.getErrorStream()))code=429;
            if(code<200||code>=300)throw new Failure(code,switch(code){
                case 401 -> "Reconnect Google Drive.";
                case 403 -> "Drive access was refused. Check folder permissions and Drive access for The Quib.";
                case 404 -> "The linked Drive item is unavailable. Check the original folder and file.";
                case 409,412 -> "Drive changed during sync. Check the original folder and retry.";
                case 413 -> "This file is too large for Drive sync.";
                case 429 -> "Drive is limiting requests. Try again shortly.";
                default -> "Google Drive could not finish syncing. Try again later.";
            });
            if(path.endsWith("?alt=media")){
                try(InputStream in=connection.getInputStream()){
                    byte[] bytes=in.readNBytes(CodexFeed.MAX_BYTES+1);
                    if(bytes.length>CodexFeed.MAX_BYTES)throw conflict();
                    return J.obj("raw",bytes);
                }
            }
            return read(connection.getInputStream());
        }catch(Failure known){throw known;}
        catch(IOException|JSONException unavailable){
            throw new Failure(0,"Could not reach Google Drive or read its response.");
        }finally{if(connection!=null)connection.disconnect();}
    }

    static boolean throttled(InputStream error){
        if(error==null)return false;
        try{
            JSONObject body=read(error).optJSONObject("error");
            if(body!=null)for(JSONObject detail:J.list(body.optJSONArray("errors"))){
                String reason=detail.optString("reason");
                if(reason.equals("rateLimitExceeded")||reason.equals("userRateLimitExceeded"))return true;
            }
        }catch(IOException|JSONException ignored){ /* Do not expose Google response bodies. */ }
        return false;
    }

    private static JSONObject read(InputStream stream)throws IOException,JSONException{
        try(InputStream in=stream;ByteArrayOutputStream out=new ByteArrayOutputStream()){
            byte[] buf=new byte[4096];
            for(int n;(n=in.read(buf))!=-1;){
                if(out.size()+n>256*1024)throw new IOException();
                out.write(buf,0,n);
            }
            return new JSONObject(out.toString("UTF-8"));
        }
    }
}
