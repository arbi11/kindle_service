package com.arbi11.quib27;

import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.regex.*;
import javax.net.ssl.HttpsURLConnection;

/** Read-only retrieval of one explicitly shared conversation. No account credentials. */
final class ChatShares {
    private static final String ID="[0-9a-fA-F]{8}(?:-[0-9a-fA-F]{4}){3}-[0-9a-fA-F]{12}";
    private static final Pattern SHARED=Pattern.compile("https://chatgpt\\.com/share/"+ID+"(?:/)?(?:\\?[^\\s<>]*)?");
    private static final int MAX_BYTES=32*1024*1024;
    interface Progress {void message(String value);}
    interface Transport {Response get(String url,boolean json,Progress progress)throws Exception;}
    record Response(int status,String body){}
    record Result(ChatInput.Parsed chat,String url,String format){}

    static String sourceUrl(String value)throws Exception {
        URI uri=new URI(value.trim());
        if(!"https".equals(uri.getScheme())||!"chatgpt.com".equals(uri.getRawAuthority())||uri.getPath()==null||!uri.getPath().matches("/share/"+ID+"/?"))
            throw new IllegalArgumentException("Use the conversation’s https://chatgpt.com/share/… link.");
        return "https://chatgpt.com"+uri.getPath().replaceFirst("/$","");
    }
    static String sharedUrlInText(String text)throws Exception {
        String value=text.trim();
        if(value.length()>600)return "";
        if(value.matches("(?s).*https://chatgpt\\.com/(?:c/|g/[^/]+/c/).*"))
            throw new IllegalArgumentException("This is a private chat address. Use Share in ChatGPT to send the conversation link.");
        Matcher m=SHARED.matcher(value);if(!m.find())return "";String url=sourceUrl(m.group());
        if(m.find())throw new IllegalArgumentException("Share one ChatGPT conversation at a time.");
        return url;
    }
    static List<String> endpoints(String source)throws Exception {
        String url=sourceUrl(source),id=url.substring(url.lastIndexOf('/')+1);
        return List.of("https://chatgpt.com/backend-anon/share/"+id,"https://chatgpt.com/backend-api/share/"+id,url);
    }
    static Result fetch(String source,Progress progress)throws Exception {
        long deadline=System.nanoTime()+180_000_000000L;
        return fetch(source,(url,json,p)->request(url,json,p,deadline),progress);
    }
    static Result fetch(String source,Transport transport,Progress progress)throws Exception {
        String canonical=sourceUrl(source),last="The conversation could not be read.";List<String> urls=endpoints(canonical);
        for(int i=0;i<urls.size();i++){
            boolean json=i<2;progress.message(i==0?"Downloading the conversation…":"Trying another conversation reader…");
            try {
                Response response=transport.get(urls.get(i),json,progress);
                if(response.status()!=200){last="ChatGPT returned HTTP "+response.status()+".";if(response.status()==429)break;continue;}
                progress.message("Reading all conversation messages…");
                ChatInput.Parsed parsed=ChatInput.parse(response.body(),json,"ChatGPT conversation");
                return new Result(parsed,canonical,json?"json":"html");
            }catch(IOException e){last=J.message(e);}
            catch(IllegalArgumentException e){String message=J.message(e);last=message.contains("complete conversation")||message.contains("did not include")?"ChatGPT did not provide the full conversation. Share it from the conversation’s Share menu.":message;}
            catch(org.json.JSONException e){last="ChatGPT returned incomplete conversation data.";}
        }
        throw new IOException(last+" Retry the import to try again.");
    }
    private static Response request(String address,boolean json,Progress progress,long deadline)throws Exception {
        URI uri=new URI(address);String originalId=uri.getPath().substring(uri.getPath().lastIndexOf('/')+1);
        for(int redirects=0;redirects<4;redirects++){
            long remaining=(deadline-System.nanoTime())/1_000_000;
            if(remaining<=0)throw new IOException("The conversation download timed out.");
            HttpsURLConnection c=(HttpsURLConnection)uri.toURL().openConnection();
            c.setConnectTimeout((int)Math.min(20000,remaining));c.setReadTimeout((int)Math.min(30000,remaining));c.setInstanceFollowRedirects(false);
            c.setRequestProperty("User-Agent","Mozilla/5.0 (Linux; Android 16) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/143.0.0.0 Mobile Safari/537.36");
            c.setRequestProperty("Accept",json?"application/json":"text/html,application/xhtml+xml");c.setRequestProperty("Accept-Language","en-US,en;q=0.9");
            try {
                int status=c.getResponseCode();
                if(status>=300&&status<400){
                    String location=c.getHeaderField("Location");if(location==null)throw new IOException("ChatGPT returned an invalid redirect.");
                    URI next=uri.resolve(location);
                    if(!"https".equals(next.getScheme())||!"chatgpt.com".equals(next.getRawAuthority())||!next.getPath().matches("/(?:backend-anon/|backend-api/)?share/"+originalId+"/?"))
                        throw new IOException("ChatGPT redirected away from the shared conversation.");
                    uri=next;continue;
                }
                if(status!=200)return new Response(status,"");
                if(c.getContentLengthLong()>MAX_BYTES)throw new IOException("This conversation exceeds the 32 MB download limit.");
                try(InputStream in=c.getInputStream();ByteArrayOutputStream out=new ByteArrayOutputStream()){
                    byte[] buffer=new byte[32768];int count,lastMb=0;
                    while((count=in.read(buffer))!=-1){
                        if(System.nanoTime()>deadline)throw new IOException("The conversation download timed out.");
                        if(out.size()+count>MAX_BYTES)throw new IOException("This conversation exceeds the 32 MB download limit.");
                        out.write(buffer,0,count);int mb=out.size()/(1024*1024);
                        if(mb>lastMb){lastMb=mb;progress.message("Downloading conversation · "+mb+" MB");}
                    }
                    return new Response(status,out.toString(StandardCharsets.UTF_8));
                }
            }catch(SocketTimeoutException e){throw new IOException("The conversation download timed out.",e);}
            finally{c.disconnect();}
        }
        throw new IOException("ChatGPT redirected too many times.");
    }
}
