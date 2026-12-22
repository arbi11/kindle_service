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
    private static final Pattern SHARED=Pattern.compile("(?<![\\w./?=@&])https://(?:chatgpt\\.com|claude\\.ai)/share/"+ID+"/?(?=$|[\\s?#<>),.!\\]\"'])");
    private static final int MAX_BYTES=32*1024*1024;
    interface Progress {void message(String value);}
    interface Transport {Response get(String url,boolean json,Progress progress)throws Exception;}
    record Response(int status,String body){}
    record Result(ChatInput.Parsed chat,String url,String format){}

    static String sourceUrl(String value)throws Exception {
        URI uri;
        try{uri=new URI(value.trim());}
        catch(URISyntaxException e){throw new IllegalArgumentException("Paste a valid public ChatGPT or Claude share link.");}
        String host=uri.getRawAuthority();
        if("chatgpt.com".equals(host)&&uri.getRawPath().matches("/(?:c|g/[^/]+/c)/.*"))
            throw new IllegalArgumentException("This chat is private. Use Share in ChatGPT or paste the conversation text.");
        if("claude.ai".equals(host)&&uri.getRawPath().startsWith("/chat/"))
            throw new IllegalArgumentException("This Claude chat is private. Use an export, paste the text or use a public share link.");
        if(!"https".equals(uri.getScheme())||!("chatgpt.com".equals(host)||"claude.ai".equals(host))||
                uri.getRawPath()==null||!uri.getRawPath().matches("/share/"+ID+"/?"))
            throw new IllegalArgumentException("Use a https://claude.ai/share/… or https://chatgpt.com/share/… conversation link.");
        return "https://"+host+uri.getRawPath().replaceFirst("/$","");
    }
    static String sharedUrlInText(String text)throws Exception {
        String value=text.trim();
        if(value.length()>600)return "";
        if(value.matches("(?s).*https://chatgpt\\.com/(?:c/|g/[^/]+/c/).*"))
            throw new IllegalArgumentException("This is a private chat address. Use Share in ChatGPT to send the conversation link.");
        if(value.contains("https://claude.ai/chat/"))
            throw new IllegalArgumentException("This Claude chat is private. Use an export, paste the text or use a public share link.");
        Matcher m=SHARED.matcher(value);
        if(!m.find()){
            if(value.startsWith("https://claude.ai/share/"))throw new IllegalArgumentException("Incomplete Claude share link. Copy the full public link.");
            return "";
        }
        String url=sourceUrl(m.group());
        if(m.find())throw new IllegalArgumentException("Share one conversation at a time.");
        return url;
    }
    static List<String> endpoints(String source)throws Exception {
        String url=sourceUrl(source),id=url.substring(url.lastIndexOf('/')+1);
        if(claude(url))return List.of("https://claude.ai/api/chat_snapshots/"+id,url);
        return List.of("https://chatgpt.com/backend-anon/share/"+id,"https://chatgpt.com/backend-api/share/"+id,url);
    }
    static boolean claude(String url){return url.startsWith("https://claude.ai/");}
    static Result fetch(String source,Progress progress)throws Exception {
        long deadline=System.nanoTime()+180_000_000000L;
        return fetch(source,(url,json,p)->request(url,json,p,deadline),progress);
    }
    static Result fetch(String source,Transport transport,Progress progress)throws Exception {
        String canonical=sourceUrl(source),last="The conversation could not be read.";List<String> urls=endpoints(canonical);
        if(claude(canonical))return fetchClaude(canonical,urls,transport,progress);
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
    private static Result fetchClaude(String source,List<String> urls,Transport transport,Progress progress)throws IOException {
        String problem="Claude did not include a readable snapshot.";
        for(String url:urls){
            boolean json=!url.equals(source);
            progress.message(json?"Reading the Claude snapshot…":"Checking the public Claude page…");
            try{
                Response response=transport.get(url,json,progress);
                int status=response.status();
                if(status!=200){
                    problem="Claude returned HTTP "+status+".";
                    if(status==401||status==403||status==429)break;
                    continue;
                }
                ChatInput.Parsed chat=ClaudeChat.snapshot(response.body(),json);
                return new Result(chat,source,chat.format());
            }catch(org.json.JSONException e){problem="Claude returned incomplete data.";}
            catch(IllegalArgumentException e){problem=J.message(e);}
            catch(IOException e){problem="Couldn’t download the Claude conversation.";}
            catch(Exception e){problem="Couldn’t read this Claude share.";}
        }
        throw new IOException(problem+" Retry a public link, select a Claude export or paste the text.");
    }
    static boolean allowedRedirect(URI original,URI next){
        if(!"https".equals(next.getScheme())||!Objects.equals(original.getRawAuthority(),next.getRawAuthority()))return false;
        String path=original.getRawPath().replaceFirst("/$","");
        String id=path.substring(path.lastIndexOf('/')+1);
        if(!id.matches(ID)||next.getRawPath()==null)return false;
        return switch(original.getRawAuthority()){
            case "claude.ai" -> next.getRawPath().matches("/(?:api/chat_snapshots|share)/"+id+"/?");
            case "chatgpt.com" -> next.getRawPath().matches("/(?:backend-anon/|backend-api/)?share/"+id+"/?");
            default -> false;
        };
    }
    private static Response request(String address,boolean json,Progress progress,long deadline)throws Exception {
        URI original=new URI(address),uri=original;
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
                    String location=c.getHeaderField("Location");if(location==null)throw new IOException("The share returned an invalid redirect.");
                    URI next=uri.resolve(location);
                    if(!allowedRedirect(original,next))throw new IOException("Redirected away from the shared conversation.");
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
        throw new IOException("The share redirected too many times.");
    }
}
