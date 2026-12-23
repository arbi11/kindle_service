package com.arbi11.quib27;

import android.content.Context;
import android.os.*;
import android.webkit.*;
import org.json.*;
import javax.net.ssl.HttpsURLConnection;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.concurrent.*;

/** One trusted, packaged Pi runtime, independent of the visible app screen. */
final class AgentRuntime {
    private final Context app;private final Store store;private final OpenAI api;private final Handler main=new Handler(Looper.getMainLooper());
    private final ExecutorService network=Executors.newSingleThreadExecutor();
    private final Map<String,HttpsURLConnection> requests=new ConcurrentHashMap<>();
    private final CountDownLatch ready=new CountDownLatch(1);
    private volatile CompletableFuture<JSONObject> active;private volatile String activeId="",tool="",startupError="";
    private volatile AssistantSettings.Choice selection;
    private volatile Store.Prompt prompt;
    private WebView web;
    AgentRuntime(Context context,Store store,OpenAI api) {
        this.app=context;this.store=store;this.api=api;
        main.post(()->{
            try {
                web=new WebView(context);LocalContent.configure(web);web.setWebViewClient(new LocalContent(context,store,false));
                web.setWebChromeClient(new WebChromeClient(){@Override public boolean onConsoleMessage(ConsoleMessage m){if(ready.getCount()>0&&m.messageLevel()==ConsoleMessage.MessageLevel.ERROR)startupError=m.message().substring(0,Math.min(300,m.message().length()));return true;}});
                web.addJavascriptInterface(new Bridge(),"NativeNetwork");web.loadUrl(LocalContent.ORIGIN+"/assets/engine.html");
            }catch(Exception e){startupError=J.message(e);ready.countDown();}
        });
    }
    synchronized JSONObject invoke(String phase,Store.Prompt request,String question,AssistantSettings.Choice choice)throws Exception {
        if(!ready.await(20,TimeUnit.SECONDS)||web==null||!startupError.isEmpty())throw new IOException("The assistant engine could not start: "+startupError);
        String id=J.id();selection=choice;prompt=request;tool="meeting_question".equals(phase)?"answer_meeting_question":"propose_meeting_updates";
        JSONObject input=J.obj("phase",phase,"provider","openai","model",choice.model(),"effort",choice.effort(),"api_key","sk-native-host-managed","context",request.payload());
        if(!question.isEmpty())J.put(input,"question",question);
        activeId=id;CompletableFuture<JSONObject> future=new CompletableFuture<>();active=future;
        main.post(()->web.evaluateJavascript("QuibAgent.run("+JSONObject.quote(id)+","+input.toString()+")",null));
        try {
            JSONObject result=future.get(110,TimeUnit.SECONDS);
            if(result.has("error"))throw new IOException(result.optString("error"));return result;
        }catch(TimeoutException e){throw new IOException("The assistant timed out. Saved audio and transcript are available to retry.");}
        finally{active=null;activeId="";prompt=null;for(HttpsURLConnection c:requests.values())c.disconnect();requests.clear();}
    }
    void close(){for(HttpsURLConnection c:requests.values())c.disconnect();network.shutdownNow();main.post(()->{if(web!=null){web.removeJavascriptInterface("NativeNetwork");web.destroy();web=null;}});}
    private void result(String id,JSONObject value){main.post(()->{if(web!=null)web.evaluateJavascript("QuibAgent.networkResult("+JSONObject.quote(id)+","+value.toString()+")",null);});}
    public final class Bridge {
        @JavascriptInterface public void ready(){ready.countDown();}
        @JavascriptInterface public void failed(String error){startupError=error;ready.countDown();}
        @JavascriptInterface public void finished(String id,String value){
            CompletableFuture<JSONObject> future=active;if(future==null||!activeId.equals(id))return;
            try{if(value.length()>50000)throw new IllegalArgumentException("The assistant returned too much output.");future.complete(new JSONObject(value));}catch(Exception e){future.completeExceptionally(e);}
        }
        @JavascriptInterface public void cancel(String id){HttpsURLConnection c=requests.remove(id);if(c!=null)c.disconnect();}
        @JavascriptInterface public void request(String id,String url,String body){
            if(active==null){result(id,J.obj("error","The review is no longer active."));return;}
            final AssistantSettings.Choice expected=selection;
            final Store.Prompt current=prompt;
            final String run=activeId,expectedTool=tool,expectedModel=expected.model();
            network.submit(()->{
                HttpsURLConnection connection=null;File response=null;String usageId="";
                try {
                    if(current==null||!run.equals(activeId))throw new IOException("The review was cancelled.");
                    if(!url.equals("https://api.openai.com/v1/responses")||body.length()>200000)throw new IllegalArgumentException("The model request is outside the allowed transport.");
                    JSONObject payload=new JSONObject(body);JSONArray tools=payload.optJSONArray("tools");
                    JSONObject reasoning=payload.optJSONObject("reasoning");
                    if(reasoning==null||!expected.effort().equals(reasoning.optString("effort")))
                        throw new IllegalArgumentException("The assistant did not use your selected reasoning effort.");
                    if(!expectedModel.equals(payload.optString("model"))||tools==null||tools.length()!=1||!expectedTool.equals(tools.getJSONObject(0).optString("name"))||
                        !"required".equals(payload.optString("tool_choice"))||payload.optInt("max_output_tokens",4001)>4000)throw new IllegalArgumentException("The model requested unsupported capabilities.");
                    payload.put("store",false);payload.remove("previous_response_id");
                    if(!store.stillAllowed(current))throw new IOException("Meeting context changed. Ask again with the new settings.");
                    connection=api.connection("responses","application/json");requests.put(id,connection);
                    usageId=api.beginAssistant(connection,current.meetingId(),current.assistantEpoch(),
                        "answer_meeting_question".equals(expectedTool)?"discussion":"suggestions",expectedModel);
                    byte[] data=payload.toString().getBytes(StandardCharsets.UTF_8);connection.setFixedLengthStreamingMode(data.length);
                    try(OutputStream out=connection.getOutputStream()){
                        if(!store.assistantActive(current.meetingId(),current.assistantEpoch()))throw new IOException(MeetingAssistant.OFF);
                        out.write(data);
                    }
                    int status=connection.getResponseCode();File folder=new File(app.getCacheDir(),"responses");if(!folder.isDirectory()&&!folder.mkdirs())throw new IOException("Response storage is unavailable.");
                    String responseId=J.id();response=new File(folder,responseId);
                    if(status>=300){String error=api.safeError(OpenAI.read(connection.getErrorStream(),100000),status);result(id,J.obj("error",error));return;}
                    long total=0;try(InputStream in=connection.getInputStream();OutputStream out=new FileOutputStream(response)){byte[] buffer=new byte[32768];int n;while((n=in.read(buffer))!=-1){total+=n;if(total>8*1024*1024)throw new IOException("The assistant response is too large.");out.write(buffer,0,n);}}
                    store.finishUsage(usageId,Usage.stream(response,expectedModel));
                    if(!run.equals(activeId))throw new IOException("The review was cancelled.");
                    result(id,J.obj("response_id",responseId,"status",status,"headers",J.obj("content-type",connection.getContentType())));response=null;
                } catch(Exception e){result(id,J.obj("error",api.keys.redact(e)));}
                finally{if(connection!=null)api.releaseAssistant(connection);store.unreportedUsage(usageId);if(response!=null)response.delete();requests.remove(id);}
            });
        }
    }
}
