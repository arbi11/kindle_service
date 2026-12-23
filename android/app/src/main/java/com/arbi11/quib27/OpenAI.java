package com.arbi11.quib27;

import org.json.*;
import javax.net.ssl.HttpsURLConnection;
import java.net.*;
import java.io.*;
import java.nio.charset.StandardCharsets;

final class OpenAI {
    final KeyStore keys;final Store store;
    // Only assistant requests register here. Transcription has its own lifetime,
    // including when a user is asking about a different saved meeting.
    private record Run(String meetingId,long epoch){}
    private final java.util.concurrent.ConcurrentMap<HttpsURLConnection,Run> assistantRequests=
        new java.util.concurrent.ConcurrentHashMap<>();
    String beginAssistant(HttpsURLConnection connection,String id,long epoch,String kind,String model)throws IOException{
        synchronized(store){
            if(!store.assistantActive(id,epoch))throw new InterruptedIOException(MeetingAssistant.OFF);
            assistantRequests.put(connection,new Run(id,epoch));
            return store.startUsage(id,kind,model);
        }
    }
    void releaseAssistant(HttpsURLConnection connection){
        assistantRequests.remove(connection);
        connection.disconnect();
    }
    void cancelStaleAssistant(String id){
        assistantRequests.forEach((connection,run)->{
            if(id.equals(run.meetingId())&&!store.assistantActive(id,run.epoch())&&assistantRequests.remove(connection,run))
                connection.disconnect();
        });
    }
    OpenAI(KeyStore keys,Store store){this.keys=keys;this.store=store;}
    String key() throws Exception {String value=keys.get();if(value.isBlank())throw new IllegalArgumentException("Save your OpenAI API key in Settings to enable the assistant.");return value;}
    HttpsURLConnection connection(String path,String type)throws Exception {
        HttpsURLConnection c=(HttpsURLConnection)new URL("https://api.openai.com/v1/"+path).openConnection();c.setConnectTimeout(20000);c.setReadTimeout(90000);c.setRequestMethod("POST");c.setDoOutput(true);c.setInstanceFollowRedirects(false);
        c.setRequestProperty("Authorization","Bearer "+key());c.setRequestProperty("Content-Type",type);c.setRequestProperty("User-Agent","quib27-android/"+BuildConfig.VERSION_NAME);return c;
    }
    String transcribe(String meetingId,File file,String prompt,double seconds)throws Exception {
        String boundary="quib"+J.id();HttpsURLConnection c=connection("audio/transcriptions","multipart/form-data; boundary="+boundary);
        String request="";
        try {
            if(prompt==null)c.setReadTimeout(300_000);
            request=store.startUsage(meetingId,prompt==null?"retranscription":"transcription","gpt-transcribe");
            JSONObject response=upload(c,boundary,file,prompt);
            store.finishUsage(request,Usage.transcription(response,seconds));
            if(!(response.opt("text") instanceof String result)||result.length()>12000)
                throw new IOException("The transcription was incomplete. Saved audio can be retried.");
            return result.trim();
        }finally{store.unreportedUsage(request);c.disconnect();}
    }

    // A manual second pass sends just the audio and the model. Never carry
    // project context or the potentially incorrect prior transcript into it.
    JSONObject upload(HttpsURLConnection c,String boundary,File file,String prompt)throws IOException {
        if(!"https://api.openai.com/v1/audio/transcriptions".equals(c.getURL().toExternalForm()))
            throw new IOException("The transcription address is invalid.");
        String hints=prompt==null?"":"\r\nContent-Disposition: form-data; name=\"prompt\"\r\n\r\n"+
            prompt.substring(0,Math.min(1500,prompt.length()))+"\r\n--"+boundary;
        byte[] before=("--"+boundary+"\r\nContent-Disposition: form-data; name=\"model\"\r\n\r\ngpt-transcribe\r\n--"+boundary+
            hints+"\r\nContent-Disposition: form-data; name=\"file\"; filename=\"segment.wav\"\r\nContent-Type: audio/wav\r\n\r\n").getBytes(StandardCharsets.UTF_8);
        byte[] after=("\r\n--"+boundary+"--\r\n").getBytes(StandardCharsets.UTF_8);
        long length=before.length+file.length()+after.length;
        if(prompt==null&&(file.length()<=44||length>25_000_000L))
            throw new IOException("Choose a nonempty audio interval under 25 MB.");
        c.setFixedLengthStreamingMode(length);
        try(InputStream in=new FileInputStream(file);OutputStream out=c.getOutputStream()){
            out.write(before);in.transferTo(out);out.write(after);
        }
        int status=c.getResponseCode();
        if(status<200||status>=300){
            if(prompt!=null)throw new IOException(safeError(read(c.getErrorStream(),1024*1024),status));
            String hint=switch(status){
                case 401,403 -> "Check the saved OpenAI key and transcription permissions.";
                case 429 -> "Check the OpenAI usage limit before trying again.";
                default -> "Could not transcribe this audio. Check usage before trying again.";
            };
            throw new IOException("OpenAI HTTP "+status+": "+hint);
        }
        try{return new JSONObject(read(c.getInputStream(),1024*1024));}
        catch(JSONException malformed){throw new IOException("OpenAI returned an incomplete transcription. Check usage before retrying.");}
    }
    String safeError(String body,int status){String value=body;try{value=new JSONObject(body).getJSONObject("error").optString("message",body);}catch(Exception ignored){}
        try{String key=keys.get();if(!key.isEmpty())value=value.replace(key,"[credential hidden]");}catch(Exception ignored){}
        return "OpenAI HTTP "+status+": "+value.substring(0,Math.min(650,value.length()));}
    static String read(InputStream stream,int maximum)throws IOException {if(stream==null)return "";try(InputStream in=stream;ByteArrayOutputStream out=new ByteArrayOutputStream()){
        byte[] buffer=new byte[65536];int n;while((n=in.read(buffer))!=-1){if(out.size()+n>maximum)throw new IOException("The response exceeded its size limit.");out.write(buffer,0,n);}return out.toString(StandardCharsets.UTF_8);}}
    void test(AssistantSettings settings)throws Exception {
        test("Live suggestions",settings.suggestions());
        if(!settings.discussion().equals(settings.suggestions()))test("Discussion",settings.discussion());
    }
    private void test(String role,AssistantSettings.Choice choice)throws Exception {
        HttpsURLConnection c=connection("responses","application/json");
        String request=store.startUsage(null,"connection_test",choice.model());
        try{
            byte[] data=choice.testRequest().toString().getBytes(StandardCharsets.UTF_8);
            c.setFixedLengthStreamingMode(data.length);
            try(OutputStream out=c.getOutputStream()){out.write(data);}
            int status=c.getResponseCode();
            String body=read(status<300?c.getInputStream():c.getErrorStream(),100000);
            if(status>=300)throw new IOException(safeError(body,status));
            JSONObject response=new JSONObject(body);
            store.finishUsage(request,Usage.text(response,choice.model()));
            if(!"completed".equals(response.optString("status")))throw new IOException("The test response was incomplete.");
        }catch(IOException e){throw new IOException(role+" ("+choice.model()+", "+choice.preset()+") — "+e.getMessage(),e);}
        finally{store.unreportedUsage(request);c.disconnect();}
    }
}
