package com.arbi11.quib27;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.SystemClock;
import java.io.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;
import java.util.function.BooleanSupplier;
import org.json.JSONObject;

/** Separate download lane. A failed Codex pull must never block a transcript upload. */
final class CodexSync {
    private final QuibApp app;
    private final Store store;
    private final SharedPreferences state;
    private final ScheduledExecutorService lane=Executors.newSingleThreadScheduledExecutor();
    private final AtomicLong generation=new AtomicLong(),revision=new AtomicLong();
    private final Map<String,String> messages=new ConcurrentHashMap<>();
    private volatile long next;
    private final AtomicBoolean scheduled=new AtomicBoolean();
    private volatile boolean busy;
    private volatile String indexIssue="";
    String issue(){return indexIssue;}
    CodexSync(QuibApp app){
        this.app=app;
        store=app.store;
        state=app.getSharedPreferences("quib_codex_state",Context.MODE_PRIVATE);
    }

    void refresh(boolean immediate){
        if(!DriveAuth.connected(app))return;
        CodexJob.schedule(app);
        if(!immediate&&(busy||SystemClock.elapsedRealtime()<next))return;
        if(!scheduled.compareAndSet(false,true))return;
        lane.schedule(()->{
            scheduled.set(false);
            if(DriveAuth.connected(app))pull(()->true);
        },immediate?0:1100,TimeUnit.MILLISECONDS);
    }
    void disconnect(){
        generation.incrementAndGet();
        messages.clear();
        indexIssue="";
        next=0;
        CodexJob.cancel(app);
    }
    void run(AtomicBoolean active,Runnable done){
        lane.execute(()->{try{if(active.get())pull(active::get);}finally{done.run();}});
    }
    long revision(){return revision.get();}
    JSONObject status(String title){
        if(!DriveAuth.connected(app))return J.obj();
        return J.obj("message",messages.getOrDefault(title,""),
            "revision",revision.get(),"busy",busy);
    }
    private boolean active(long ticket,String account,String root,BooleanSupplier running){
        return running.getAsBoolean()&&generation.get()==ticket&&DriveAuth.connected(app)
            &&!root.isEmpty()&&root.equals(DriveAuth.root(app))&&!account.isEmpty()&&account.equals(DriveAuth.account(app));
    }
    private void pull(BooleanSupplier running){
        long ticket=generation.get();
        String account=DriveAuth.account(app),root=DriveAuth.root(app);
        BooleanSupplier ok=()->active(ticket,account,root,running);
        if(!ok.getAsBoolean())return;
        busy=true;
        boolean retry=false;
        try{
            DriveMirror mirror=new DriveMirror(store,account,root);
            DriveApi api=new DriveApi(DriveAuth.token(app),ok);
            api.checkRoot(root);
            Map<String,String> routes=projectList(api,account,root,ok);
            messages.keySet().retainAll(routes.keySet());
            for(String title:routes.keySet()){
                if(!ok.getAsBoolean())return;
                try{
                    List<JSONObject> projects=store.rows("SELECT id FROM projects WHERE title=? COLLATE BINARY",title);
                    if(projects.isEmpty()){messages.remove(title);continue;}
                    if(projects.size()!=1){messages.put(title,"Multiple projects have this exact name. Import paused.");continue;}
                    String pid=projects.get(0).optString("id"),folder=mirror.link("p"+pid).optString("remote");
                    if(folder.isEmpty()){
                        messages.put(title,"Waiting for the project folder in Drive.");
                        retry=true;continue;
                    }
                    if(!folder.equals(routes.get(title))){
                        messages.put(title,"The project folder ID differs from the PC mapping. Import paused.");
                        continue;
                    }
                    if(!ok.getAsBoolean())return;
                    String result=sync(api,ok,account,root,pid,folder,title);
                    if(ok.getAsBoolean())messages.put(title,result);
                }catch(DriveAuth.Required e){
                    messages.put(title,"Reconnect Google Drive in Settings.");
                }catch(DriveApi.Failure e){
                    retry|=DriveSync.temporary(e.status);
                    messages.put(title,DriveSync.temporary(e.status)?"Drive temporarily unavailable. Retrying.":"Check the private Drive folder and Codex file.");
                }catch(IOException e){retry=true;messages.put(title,"Drive temporarily unavailable. Retrying.");}
                catch(IllegalArgumentException e){messages.put(title,"Check the Codex file, project name and context limit.");}
                catch(RuntimeException e){retry=true;messages.put(title,"Import interrupted. Retrying.");}
            }
        }catch(DriveAuth.Required e){
            indexIssue="Reconnect Google Drive to import Codex sessions.";
        }catch(IOException|RuntimeException e){
            if(ok.getAsBoolean()){
                indexIssue="Could not verify the private Codex project list. Retrying.";
                retry=true;
            }
        }finally{
            busy=false;
            next=SystemClock.elapsedRealtime()+(retry?60_000:120_000);
            if(retry&&ok.getAsBoolean())lane.schedule(()->refresh(false),65,TimeUnit.SECONDS);
        }
    }

    private Map<String,String> projectList(DriveApi api,String account,String root,BooleanSupplier ok)throws IOException{
        String k=DriveApi.digest("index\n"+account+"\n"+root);
        String previous=state.getString(k+".id","");
        DriveApi.Feed file=api.codexProjects(previous);
        if(!ok.getAsBoolean()||file.size()>CodexFeed.INDEX_LIMIT)throw new IOException();
        if(!previous.isEmpty()&&!file.nonce().equals(state.getString(k+".nonce","")))throw new IOException();
        if(previous.isEmpty()&&!state.edit().putString(k+".id",file.file()).putString(k+".nonce",file.nonce()).commit())
            throw new IOException();
        Map<String,String> result=CodexFeed.projects(api.codexBytes(file),root,file.nonce());
        if(!ok.getAsBoolean()||!file.equals(api.codexProjects(file.file())))throw new IOException();
        indexIssue=result.isEmpty()?"Waiting for the PC to supply exact Codex project matches.":"";
        return result;
    }

    private String sync(DriveApi api,BooleanSupplier ok,String account,String root,String pid,String folder,String title)throws IOException{
        String key=DriveApi.digest(account+"\n"+root+"\n"+pid+"\n"+folder);
        String prior=state.getString(key+".id","");
        DriveApi.Feed feed=api.codexFeed(pid,folder,title,prior);
        if(!ok.getAsBoolean())throw new InterruptedIOException();
        if(!prior.isEmpty()&&!feed.nonce().equals(state.getString(key+".nonce","")))
            throw new DriveApi.Failure(409,"Codex file identity changed.");
        if(prior.isEmpty()&&!state.edit().putString(key+".id",feed.file()).putString(key+".nonce",feed.nonce()).commit())
            throw new IOException();
        if(!feed.hash().equals(state.getString(key+".hash",""))){
            byte[] bytes=api.codexBytes(feed);
            List<CodexSession> sessions=CodexFeed.parse(bytes,title,folder,feed.nonce());
            if(!ok.getAsBoolean()||!feed.equals(api.codexFeed(pid,folder,title,feed.file())))throw new InterruptedIOException();
            boolean conflict=false;
            for(CodexSession data:sessions){
                if(!ok.getAsBoolean())throw new InterruptedIOException();
                try{
                    CodexContext.Result result=CodexContext.upsert(store,pid,title,data);
                    if(result==CodexContext.Result.CREATED||result==CodexContext.Result.UPDATED)revision.incrementAndGet();
                    if(result==CodexContext.Result.STALE)conflict=true;
                }catch(IllegalArgumentException blocked){conflict=true;}
            }
            if(conflict)return "Some sessions were held. Check versions, project names and the context limit.";
            if(!ok.getAsBoolean()||!state.edit().putString(key+".hash",feed.hash()).putInt(key+".count",sessions.size()).commit())
                throw new InterruptedIOException();
        }
        int count=store.one("SELECT count(*) AS n FROM sources WHERE project_id=? AND kind='chat' AND instr(detail,'codex_drive')>0",pid).optInt("n");
        if(state.getInt(key+".count",0)==0)return "Waiting for sessions from the PC.";
        if(count==0)return "No new sessions.";
        return count+(count==1?" session":" sessions")+" in Project context";
    }
}
