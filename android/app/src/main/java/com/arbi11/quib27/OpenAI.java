package com.arbi11.quib27;

import org.json.*;
import javax.net.ssl.HttpsURLConnection;
import java.net.*;
import java.io.*;
import java.nio.charset.StandardCharsets;

final class OpenAI {
    final KeyStore keys;final Store store;
    OpenAI(KeyStore keys,Store store){this.keys=keys;this.store=store;}
    String key() throws Exception {String value=keys.get();if(value.isBlank())throw new IllegalArgumentException("Save your OpenAI API key in Settings to enable the assistant.");return value;}
    HttpsURLConnection connection(String path,String type)throws Exception {
        HttpsURLConnection c=(HttpsURLConnection)new URL("https://api.openai.com/v1/"+path).openConnection();c.setConnectTimeout(20000);c.setReadTimeout(90000);c.setRequestMethod("POST");c.setDoOutput(true);c.setInstanceFollowRedirects(false);
        c.setRequestProperty("Authorization","Bearer "+key());c.setRequestProperty("Content-Type",type);c.setRequestProperty("User-Agent","quib27-android/"+BuildConfig.VERSION_NAME);return c;
    }
    String transcribe(File file,String prompt,double seconds)throws Exception {
        String boundary="quib"+J.id();HttpsURLConnection c=connection("audio/transcriptions","multipart/form-data; boundary="+boundary);
        String request=store.startUsage("transcription","gpt-transcribe");
        byte[] before=("--"+boundary+"\r\nContent-Disposition: form-data; name=\"model\"\r\n\r\ngpt-transcribe\r\n--"+boundary+
            "\r\nContent-Disposition: form-data; name=\"prompt\"\r\n\r\n"+prompt.substring(0,Math.min(1500,prompt.length()))+"\r\n--"+boundary+
            "\r\nContent-Disposition: form-data; name=\"file\"; filename=\"segment.wav\"\r\nContent-Type: audio/wav\r\n\r\n").getBytes(StandardCharsets.UTF_8);
        byte[] after=("\r\n--"+boundary+"--\r\n").getBytes(StandardCharsets.UTF_8);
        c.setFixedLengthStreamingMode((long)before.length+file.length()+after.length);
        try {
            try(OutputStream out=c.getOutputStream();InputStream in=new FileInputStream(file)){out.write(before);in.transferTo(out);out.write(after);}
            String text=read(c.getResponseCode()<300?c.getInputStream():c.getErrorStream(),1024*1024);
            if(c.getResponseCode()>=300)throw new IOException(safeError(text,c.getResponseCode()));
            JSONObject response=new JSONObject(text);store.finishUsage(request,Usage.transcription(response,seconds));
            String result=response.optString("text",null);if(result==null||result.length()>12000)throw new IOException("The transcription was incomplete. Saved audio can be retried.");return result.trim();
        }finally{store.unreportedUsage(request);c.disconnect();}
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
        String request=store.startUsage("connection_test",choice.model());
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
