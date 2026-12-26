package com.arbi11.quib27;

import android.Manifest;
import android.app.*;
import android.content.*;
import android.content.pm.PackageManager;
import android.content.res.Configuration;
import android.graphics.Color;
import android.net.Uri;
import android.os.*;
import android.view.*;
import android.webkit.*;
import android.widget.FrameLayout;
import org.json.*;
import java.util.*;
import java.util.concurrent.*;

public final class MainActivity extends Activity {
    private WebView web;private QuibApp app;private Store store;
    private final ExecutorService queries=Executors.newFixedThreadPool(2);
    private String pickerRequest="",pickerKind="",pickerProject="",pickerMeeting="",startRequest="";private volatile String route="";private JSONObject startValues;
    private volatile boolean visible;
    private Transfers transfers;
    boolean inForeground(){return visible&&!isDestroyed()&&!isFinishing();}
    private boolean importing,bridgeReady;
    private final List<String> restoredReplies=new ArrayList<>();
    private volatile String incomingError="";
    @Override public void onCreate(Bundle saved){super.onCreate(saved);app=(QuibApp)getApplication();store=app.store;transfers=new Transfers(this,app,saved);
        boolean dark=(getResources().getConfiguration().uiMode&Configuration.UI_MODE_NIGHT_MASK)==Configuration.UI_MODE_NIGHT_YES;
        FrameLayout root=new FrameLayout(this);root.setBackgroundColor(dark?Color.rgb(16,25,22):Color.rgb(248,251,249));
        getWindow().setDecorFitsSystemWindows(false);
        root.setOnApplyWindowInsetsListener((v,insets)->{android.graphics.Insets b=insets.getInsets(WindowInsets.Type.systemBars()|WindowInsets.Type.ime());v.setPadding(b.left,b.top,b.right,b.bottom);
            WindowInsetsController controller=v.getWindowInsetsController();if(controller!=null)controller.setSystemBarsAppearance(dark?0:WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS|WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS,WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS|WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS);return insets;});
        web=new WebView(this);web.setBackgroundColor(dark?Color.rgb(16,25,22):Color.rgb(248,251,249));LocalContent.configure(web);web.setWebViewClient(new LocalContent(this,store,true));
        web.setImportantForAutofill(View.IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS);web.setWebChromeClient(new WebChromeClient());
        WebView.setWebContentsDebuggingEnabled(BuildConfig.DEBUG);web.addJavascriptInterface(new Bridge(),"NativeHost");root.addView(web,new FrameLayout.LayoutParams(-1,-1));setContentView(root);
        if(saved==null)receiveIntent(getIntent(),true);
        else {
            route=saved.getString("route","");
            pickerKind=saved.getString("picker_kind","");
            pickerProject=saved.getString("picker_project","");
            pickerMeeting=saved.getString("picker_meeting","");
            // A recreated WebView starts its request numbers from 1 again. A stale
            // picker or permission result must not complete an unrelated request.
            if(!saved.getString("picker_request","").isEmpty())
                pickerRequest="restored-picker-"+destination(pickerProject,pickerMeeting);
            String values=saved.getString("start_values","");
            if(!values.isEmpty())try{
                startValues=new JSONObject(values);
                startRequest="restored-start-"+destination(startValues.optString("project_id"),startValues.optString("meeting_id"));
            }catch(JSONException ignored){}
        }
        web.loadUrl(LocalContent.ORIGIN+"/assets/index.html"+route);
        getOnBackInvokedDispatcher().registerOnBackInvokedCallback(android.window.OnBackInvokedDispatcher.PRIORITY_DEFAULT,()->{if(route.isEmpty())finish();else if(web!=null)web.evaluateJavascript("window.goBack?.()",null);});
    }
    @Override protected void onNewIntent(Intent intent){super.onNewIntent(intent);setIntent(intent);receiveIntent(intent,false);}
    private void receiveIntent(Intent intent,boolean initial){
        try {
            if(SharedImports.accepts(intent)){
                String id=app.shares.receive(intent);intent.setAction(Intent.ACTION_MAIN);route="#share/"+id;
            }else {String id=intent.getStringExtra("meeting_id");if(id==null||!id.matches("[0-9a-f]{32}"))return;route="#meeting/"+id;}
            if(!initial&&web!=null)web.evaluateJavascript("location.hash="+JSONObject.quote(route),null);
        }catch(Exception e){incomingError=app.keys.redact(e);if(!initial&&web!=null)web.evaluateJavascript("window.checkIncoming?.()",null);}
    }
    @Override protected void onResume(){super.onResume();visible=true;app.drive.checkLabels();app.codex.refresh(false);}
    @Override protected void onPause(){visible=false;if(web!=null)web.evaluateJavascript("window.pauseEvidence?.()",null);super.onPause();}
    @Override protected void onSaveInstanceState(Bundle out){super.onSaveInstanceState(out);transfers.save(out);out.putString("picker_request",pickerRequest);out.putString("picker_kind",pickerKind);out.putString("picker_project",pickerProject);out.putString("picker_meeting",pickerMeeting);out.putString("route",route);out.putString("start_request",startRequest);if(startValues!=null)out.putString("start_values",startValues.toString());}
    @Override protected void onDestroy(){queries.shutdown();if(web!=null){web.removeJavascriptInterface("NativeHost");web.destroy();web=null;}super.onDestroy();}
    private static String destination(String project,String meeting){
        return meeting.isEmpty()?"#project/"+project:"#meeting/"+meeting;
    }
    void reply(String id,Object result,Throwable error){
        JSONObject packet=error==null?J.obj("ok",true,"value",result):J.obj("ok",false,"error",app.keys.redact(error));
        String js="window.nativeReply("+JSONObject.quote(id)+","+packet.toString()+")";
        runOnUiThread(()->{
            if(web==null||isDestroyed())return;
            if(!bridgeReady&&id.startsWith("restored-"))restoredReplies.add(js);
            else web.evaluateJavascript(js,null);
        });
    }
    private void progress(String id,String message){
        runOnUiThread(()->{
            if(web!=null&&!isDestroyed()&&bridgeReady)
                web.evaluateJavascript("window.nativeProgress("+JSONObject.quote(id)+","+JSONObject.quote(message)+")",null);
        });
    }
    private void start(String request,JSONObject values){
        try {
            if(ListeningService.busy())throw new IllegalStateException("Finish or pause the current meeting first.");
            if(checkSelfPermission(Manifest.permission.RECORD_AUDIO)!=PackageManager.PERMISSION_GRANTED){startRequest=request;startValues=values;requestPermissions(new String[]{Manifest.permission.RECORD_AUDIO,Manifest.permission.POST_NOTIFICATIONS},27);return;}
            String project=values.getString("project_id"),prepared=values.optString("meeting_id","");
            String id=prepared.isEmpty()?store.newSession(project,J.text(values,"title",200,false),"microphone",Store.MeetingOptions.read(values))
                :store.activatePrepared(project,prepared);
            try{ListeningService.command(this,ListeningService.START,id);}
            catch(Exception e){
                store.restoreDraft(id);
                throw e;
            }
            reply(request,J.obj("meeting_id",id),null);
            if(checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)!=PackageManager.PERMISSION_GRANTED)requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS},28);
        }catch(Exception e){reply(request,null,e);}
    }
    @Override public void onRequestPermissionsResult(int request,String[] permissions,int[] results){super.onRequestPermissionsResult(request,permissions,results);
        if(request==27){String id=startRequest;JSONObject values=startValues;startRequest="";startValues=null;
            if(checkSelfPermission(Manifest.permission.RECORD_AUDIO)==PackageManager.PERMISSION_GRANTED&&values!=null)start(id,values);
            else reply(id,null,new IllegalArgumentException("Microphone access is needed to listen. You can still import a recording."));}}
    private void choose(String request,JSONObject values){
        if(importing||!pickerRequest.isEmpty()||transfers.busy()){reply(request,null,new IllegalStateException("Finish adding the current files first."));return;}
        try{
            String kind=values.getString("kind"),project=values.getString("project_id");
            String meeting=values.has("meeting_id")?values.getString("meeting_id"):"";
            if(!List.of("attachment","pdf","conversation","recording").contains(kind))
                throw new IllegalArgumentException("Choose a document, conversation or recording.");
            store.project(project);
            if(!meeting.isEmpty()&&(!"attachment".equals(kind)||!project.equals(store.session(meeting).getString("project_id"))))
                throw new IllegalArgumentException("Choose a meeting in this project.");
            Intent intent=new Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE)
                .setType("pdf".equals(kind)?"application/pdf":"*/*");
            if("recording".equals(kind))intent.putExtra(Intent.EXTRA_MIME_TYPES,new String[]{"audio/*","video/*"});
            if("attachment".equals(kind))intent.putExtra(Intent.EXTRA_MIME_TYPES,MeetingFile.mimeTypes());
            if("conversation".equals(kind))intent.putExtra(Intent.EXTRA_MIME_TYPES,new String[]{"application/json","application/zip","application/x-zip-compressed","text/html","application/xhtml+xml","text/plain","text/markdown"});
            if(!"recording".equals(kind))intent.putExtra(Intent.EXTRA_ALLOW_MULTIPLE,true);
            pickerRequest=request;pickerKind=kind;pickerProject=project;pickerMeeting=meeting;
            startActivityForResult(intent,29);
        }catch(Exception e){clearPicker();reply(request,null,e);}
    }
    private void clearPicker(){pickerRequest="";pickerKind="";pickerProject="";pickerMeeting="";}
    @Override protected void onActivityResult(int request,int result,Intent data){super.onActivityResult(request,result,data);if(transfers.result(request,result,data)||request!=29)return;
        // The recording may have stopped, or a notification may have changed the current route.
        // The original picker destination remains fixed for every file in the batch.
        String id=pickerRequest,kind=pickerKind,project=pickerProject,meeting=pickerMeeting;
        clearPicker();
        if(id.isEmpty())return;if(result!=RESULT_OK||data==null){reply(id,J.obj("cancelled",true),null);return;}
        LinkedHashSet<Uri> selected=new LinkedHashSet<>();ClipData clips=data.getClipData();
        if(clips!=null)for(int i=0;i<clips.getItemCount();i++){Uri uri=clips.getItemAt(i).getUri();if(uri!=null)selected.add(uri);}
        if(data.getData()!=null)selected.add(data.getData());
        if(selected.isEmpty()){reply(id,J.obj("cancelled",true),null);return;}
        if(selected.size()>20||"recording".equals(kind)&&selected.size()>1){reply(id,null,new IllegalArgumentException("recording".equals(kind)?"Choose one recording at a time.":"Choose up to 20 files at a time."));return;}
        if("recording".equals(kind)){
            // Decide before the session is inserted, so even its filename stays
            // off Drive when the user opts out. No choice is needed for attachments.
            boolean[] options={true,true};
            new AlertDialog.Builder(this).setTitle("Import recording")
                .setMultiChoiceItems(new String[]{"Sync to Google Drive","Assistant"},options,(dialog,index,checked)->options[index]=checked)
                .setPositiveButton("Import",(dialog,which)->importSelected(id,kind,project,meeting,selected,new Store.MeetingOptions(options[0],options[1])))
                .setNegativeButton(android.R.string.cancel,(dialog,which)->reply(id,J.obj("cancelled",true),null))
                .setOnCancelListener(dialog->reply(id,J.obj("cancelled",true),null)).show();
            return;
        }
        importSelected(id,kind,project,meeting,selected,new Store.MeetingOptions(true,true));
    }
    private void importSelected(String id,String kind,String project,String meeting,Set<Uri> selected,Store.MeetingOptions options){
        importing=true;app.files.submit(()->{
            JSONArray added=new JSONArray(),errors=new JSONArray(),archives=new JSONArray();int index=0;
            try {
                for(Uri uri:selected){
                    Documents.LocalFile file=null;boolean retained=false;String filename="Selected file";
                    final String prefix="Adding file "+(++index)+" of "+selected.size();
                    try {
                        progress(id,prefix+"…");file=Documents.copy(this,uri,kind);filename=file.title();String record;
                        if("attachment".equals(kind)||"pdf".equals(kind)){
                            Documents.Progress report=value->progress(id,prefix+" · "+value);
                            record="pdf".equals(kind)?Documents.pdf(store,project,file,report):
                                Documents.attach(store,project,meeting,file,report);
                            retained=true;
                            added.put(J.obj("name",filename,"source_id",record));
                        }else if("conversation".equals(kind)){
                            JSONArray choices=ClaudeArchive.choices(file.file(),file.title(),file.mimeType());
                            if(choices!=null&&choices.length()>1){
                                archives.put(app.shares.queueArchive(project,file,choices));
                                retained=true;continue;
                            }
                            record=Documents.saveChat(store,project,file,choices==null?-1:0,"conversation_file");retained=true;
                            added.put(J.obj("name",filename,"source_id",record));
                        }else {
                            record=store.newSession(project,file.title(),"import",options);store.update("sessions",J.obj("original_file",file.file().getAbsolutePath()),"id=?",record);retained=true;
                            added.put(J.obj("name",filename,"meeting_id",record));
                        }
                    }catch(Exception e){errors.put(J.obj("name",filename,"message",app.keys.redact(e)));}
                    finally{if(file!=null&&!retained)file.file().delete();}
                }
                JSONObject response=J.obj("added",added,"errors",errors,"selected",selected.size(),"archives",archives);
                if(added.length()==1&&selected.size()==1){JSONObject item=added.optJSONObject(0);for(String key:List.of("source_id","meeting_id"))if(item.has(key))J.put(response,key,item.opt(key));}
                reply(id,response,null);
            }catch(Exception e){reply(id,null,e);}finally{runOnUiThread(()->importing=false);}
        });
    }
    private void driveSettings(String id,String op){
        if(!inForeground()||!route.equals("#settings")){
            reply(id,null,new IllegalStateException("Open Settings to manage Drive sync."));return;
        }
        if(op.equals("drive_retry")){
            app.drive.refresh(true);
            reply(id,J.obj(),null);
            return;
        }
        boolean disconnect=op.equals("drive_disconnect");
        new AlertDialog.Builder(this)
            .setTitle(disconnect?"Disconnect Google Drive?":"Sync meetings to Drive?")
            .setMessage(disconnect?
                "This stops future uploads and Codex imports. Existing Drive files and imported context stay in place.":
                "Choose the private meeting notes folder in My Drive. The Quib syncs project names. Existing and new meetings sync by default. To exclude a meeting, turn off Sync to Google Drive in its ⋯ menu before connecting.\n\n"+
                "For each included meeting, Drive gets the meeting name and two files. "+
                "Transcript is a Google Doc of meeting speech. Assistant.json contains private suggestions, your questions and replies. These may quote sensitive information.\n\n"+
                "Connected projects also import matching Codex conversations from the PC. These become project context and can be used by the assistant. Audio and attachments stay out of this sync.")
            .setPositiveButton(disconnect?"Disconnect":"Choose folder",(dialog,which)->{
                if(!inForeground()||!route.equals("#settings")){reply(id,J.obj("cancelled",true),null);return;}
                try{
                    if(disconnect)app.drive.disconnect();
                    else DriveAuth.connect(this);
                    reply(id,J.obj(),null);
                }catch(RuntimeException error){reply(id,null,new IllegalStateException("Couldn’t update Google Drive. Check Google Play services."));}
            })
            .setNegativeButton(android.R.string.cancel,(dialog,which)->reply(id,J.obj("cancelled",true),null))
            .setOnCancelListener(dialog->reply(id,J.obj("cancelled",true),null)).show();
    }
    public final class Bridge {
        @JavascriptInterface public void route(String value){
            if(value.length()<200)route=value;
            runOnUiThread(()->{
                if(bridgeReady||web==null||isDestroyed())return;
                bridgeReady=true;
                for(String js:restoredReplies)web.evaluateJavascript(js,null);
                restoredReplies.clear();
            });
        }
        @JavascriptInterface public void request(String id,String raw){
            if(id.length()>100||raw.length()>1200000){reply(id,null,new IllegalArgumentException("The request is too large."));return;}
            try {
                JSONObject values=new JSONObject(raw);String op=values.optString("op");
                if(Set.of("drive_connect","drive_disconnect","drive_retry").contains(op)){
                    runOnUiThread(()->driveSettings(id,op));return;
                }
                if("start".equals(op)){runOnUiThread(()->start(id,values));return;}
                if("choose".equals(op)){runOnUiThread(()->choose(id,values));return;}
                if(Set.of("export_files","export_knowledge","backup_library","restore_library","retranscribe").contains(op)){
                    runOnUiThread(()->{
                        if(!inForeground()||importing||!pickerRequest.isEmpty()||transfers.busy()){
                            reply(id,null,new IllegalStateException("Return to The Quib and finish the current file operation first."));return;
                        }
                        if(op.equals("export_knowledge")&&!route.equals(destination(values.optString("project_id"),values.optString("meeting_id")))){
                            reply(id,null,new IllegalStateException("Reopen this source to save it."));return;
                        }
                        if(!op.equals("retranscribe")){transfers.begin(id,op,values);return;}
                        String mid=values.optString("id","");
                        if(!mid.matches("[0-9a-f]{32}")||!route.equals("#meeting/"+mid)){
                            reply(id,null,new IllegalArgumentException("Reopen this meeting before enhancing it."));return;
                        }
                        if(!app.enhancing.compareAndSet("",mid)){
                            reply(id,null,new IllegalStateException("An enhancement is already running."));return;
                        }
                        app.files.execute(()->{
                            JSONObject response=null;
                            Exception error=null;
                            try{
                                if(!visible||!route.equals("#meeting/"+mid))throw new IllegalStateException("Reopen the meeting to transcribe it.");
                                response=TranscriptRecovery.run(app,values,status->progress(id,status));
                            }
                            catch(Exception e){error=e;}
                            finally{app.enhancing.set("");}
                            reply(id,response,error);
                        });
                    });
                    return;
                }
                if("open_dashboard".equals(op)){
                    String url=switch(values.optString("target")){
                        case "usage" -> "https://platform.openai.com/usage";
                        case "credits" -> "https://platform.openai.com/settings/organization/billing/credit-grants";
                        case "pricing" -> "https://developers.openai.com/api/docs/pricing";
                        default -> throw new IllegalArgumentException("Unknown OpenAI page.");
                    };
                    runOnUiThread(()->{try{startActivity(new Intent(Intent.ACTION_VIEW,Uri.parse(url)));reply(id,J.obj(),null);}catch(ActivityNotFoundException e){reply(id,null,new IllegalStateException("No browser is available to open OpenAI."));}});return;
                }
                // Downloads can take minutes. Keep Stop and meeting updates off their queue.
                ExecutorService executor=Set.of("chat_link","refresh_source").contains(op)?app.files:queries;
                String requestRoute=route;
                executor.submit(()->{
                    try {
                        Object result;
                        switch(op){
                            case "home" -> {JSONObject h=store.home();J.put(h,"drive",app.drive.status());J.put(h,"shared",app.shares.pending());if(!incomingError.isEmpty()){J.put(h,"share_error",incomingError);incomingError="";}result=h;}
                            case "shared_item" -> result=app.shares.view(values.optString("id"));
                            case "shared_import" -> result=app.shares.start(values.optString("id"),values.optString("project_id"),values.optJSONObject("choices"),Store.MeetingOptions.read(values));
                            case "shared_discard" -> {app.shares.discard(values.optString("id"));result=J.obj();}
                            case "usage" -> result=store.usage();
                            case "meeting_usage" -> result=store.meetingUsage(J.text(values,"meeting_id",32,true));
                            case "export_catalog" -> result=ExportPlan.catalog(store,values.getString("scope"),values.optString("id",""));
                            case "transcripts" -> result=TranscriptStore.catalog(store,values.getString("id"));
                            case "transcript_version" -> result=TranscriptStore.read(store,values.getString("id"),values.getString("version"));
                            case "transcript_change" -> {
                                String mid=values.getString("id");
                                if(!visible||!route.equals("#meeting/"+mid))throw new IllegalStateException("Reopen this meeting to change the transcript.");
                                if(mid.equals(app.enhancing.get()))throw new IllegalStateException("Wait for transcription to finish.");
                                result=TranscriptStore.change(store,values);app.drive.changed();
                            }
                            case "eleven_save" -> {
                                if(!app.enhancing.get().isEmpty())throw new IllegalStateException("Wait for enhancement to finish.");
                                app.keys.setEleven(values.optBoolean("clear_key")?"":J.text(values,"key",6000,true));
                                result=J.obj("present",app.keys.elevenPresent());
                            }
                            case "project" -> {
                                long revision=app.codex.revision();
                                JSONObject page=store.projectView(values.optString("id"));
                                String title=page.optJSONObject("project").optString("title");
                                if(DriveAuth.connected(app)){
                                    app.codex.refresh(false);
                                    J.put(page,"codex",app.codex.status(title));
                                    J.put(page,"codex_revision",revision);
                                }
                                result=page;
                            }
                            case "codex_status" -> {
                                app.codex.refresh(false);
                                result=app.codex.status(values.optString("title"));
                            }
                            case "meeting_history" -> result=store.meetingHistory(values.optString("project_id"),values.optString("before_id"),values.optLong("before_start"));
                            case "meeting_rename" -> {
                                if(!route.equals("#meeting/"+values.optString("meeting_id")))throw new IllegalStateException("Reopen this meeting to rename it.");
                                result=store.renameMeeting(values);
                            }
                            case "project_save" -> result=J.obj("id",store.saveProject(values));
                            case "prepare_meeting" -> result=J.obj("meeting_id",
                                store.prepareMeeting(values.getString("project_id"),J.text(values,"title",200,false),Store.MeetingOptions.read(values)));
                            case "meeting" -> {
                                String mid=values.optString("id");
                                JSONObject view=store.sessionView(mid);
                                J.put(view,"drive",app.drive.status(mid));result=view;
                            }
                            case "drive_status" -> result=app.drive.status();
                            case "drive_meeting","meeting_assistant" -> {
                                String mid=J.text(values,"meeting_id",32,true);
                                if(!mid.matches("[0-9a-f]{32}")||!requestRoute.equals("#meeting/"+mid)||!requestRoute.equals(route))
                                    throw new IllegalStateException("Reopen this meeting to change its settings.");
                                if(!(values.opt("enabled") instanceof Boolean enabled))
                                    throw new IllegalArgumentException("Check the meeting settings.");
                                if(op.equals("drive_meeting"))result=app.drive.setMeeting(mid,enabled);
                                else{
                                    store.setMeetingAssistant(mid,enabled);
                                    ListeningService.assistantChanged(mid);
                                    result=J.obj("enabled",enabled);
                                }
                            }
                            case "drive_open","drive_open_assistant","drive_copy","drive_prompt","drive_copy_prompt" -> {
                                String mid=J.text(values,"meeting_id",32,true);
                                if(!mid.matches("[0-9a-f]{32}")||!route.equals("#meeting/"+mid))
                                    throw new IllegalStateException("Reopen this meeting to access the transcript.");
                                DriveText.Links links=app.drive.links(mid);
                                String text=switch(op){
                                    case "drive_open" -> links.url(false);
                                    case "drive_open_assistant" -> links.url(true);
                                    case "drive_prompt" -> links.prompt();
                                    case "drive_copy_prompt" -> links.checkedPrompt(values.optString("prompt"));
                                    default -> links.copyLinks(values.optBoolean("has_assistant"));
                                };
                                runOnUiThread(()->{
                                    try{
                                        if(!inForeground()||!route.equals("#meeting/"+mid)||!DriveAuth.connected(app))
                                            throw new IllegalStateException();
                                        if("drive_prompt".equals(op)){
                                            reply(id,J.obj("prompt",text,"has_assistant",links.hasAssistant()),null);
                                            return;
                                        }
                                        if("drive_open".equals(op)||"drive_open_assistant".equals(op)){
                                            startActivity(new Intent(Intent.ACTION_VIEW,Uri.parse(text)));
                                        }else{
                                            String label="drive_copy_prompt".equals(op)?"ChatGPT prompt":"Meeting links";
                                            ClipData clip=ClipData.newPlainText(label,text);
                                            PersistableBundle extras=new PersistableBundle();
                                            extras.putBoolean(ClipDescription.EXTRA_IS_SENSITIVE,true);
                                            clip.getDescription().setExtras(extras);
                                            getSystemService(ClipboardManager.class).setPrimaryClip(clip);
                                        }
                                        reply(id,J.obj(),null);
                                    }catch(RuntimeException error){reply(id,null,new IllegalStateException("Couldn’t open or copy the meeting links."));}
                                });return;
                            }
                            case "context_review","context_enable" -> {
                                String project=J.text(values,"project_id",32,true);
                                if(!requestRoute.equals(destination(project,"")))throw new IllegalStateException("Reopen the project.");
                                result=op.equals("context_review")?J.array(KnowledgeFiles.exceptions(store,project)):KnowledgeFiles.enable(store,values);
                            }
                            case "refresh_source","retry_markdown" -> {
                                String project=J.text(values,"project_id",32,true),meeting=values.optString("meeting_id");
                                if(!requestRoute.equals(destination(project,meeting)))throw new IllegalStateException("Reopen this source.");
                                if(!meeting.isEmpty()&&!project.equals(store.session(meeting).optString("project_id")))
                                    throw new IllegalArgumentException("This source belongs to another project.");
                                result=op.equals("retry_markdown")?MarkdownMigration.retry(store,values):
                                        KnowledgeFiles.refresh(store,values,message->progress(id,message));
                            }
                            case "edit_takeaway" -> result=store.editTakeaway(values);
                            case "meeting_takeaways" -> result=store.takeaways(J.text(values,"meeting_id",32,true));
                            case "source" -> result=store.source(values.optString("id"));
                            case "older_transcript" -> result=J.array(store.transcriptPage(values.optString("meeting_id"),values.optInt("before")));
                            case "older_questions" -> result=J.array(store.questionRows(values.optString("meeting_id"),values.optString("before"),values.optString("discussion_id")));
                            case "suggestion_changes" -> result=J.array(store.suggestionChanges(values.optString("meeting_id"),values.optString("id")));
                            case "older_cards" -> result=J.array(store.visibleCards(values.optString("meeting_id"),values.optInt("offset")));
                            case "settings_save" -> {
                                if(values.optBoolean("clear_key"))app.keys.set("");
                                else {
                                    AssistantSettings settings=store.assistant().change(values);
                                    String key=values.optString("api_key","").trim();
                                    if(!key.isEmpty())app.keys.set(key);
                                    store.saveAssistant(settings);
                                }
                                result=store.home();
                            }
                            case "test_connection" -> {
                                new OpenAI(app.keys,store).test(store.assistant());
                                result=J.obj("message","Connected. Both assistant settings are ready.");
                            }
                            case "resume" -> {String mid=values.optString("id");
                                if(mid.equals(app.enhancing.get()))throw new IllegalStateException("Wait for transcription to finish.");
                                if(ListeningService.busy()&&store.session(mid).optInt("capture_active")!=1)throw new IllegalArgumentException("Finish or pause the current meeting first.");
                                runOnUiThread(()->{try{if(!visible)throw new IllegalStateException("Open the app to resume processing.");ListeningService.command(MainActivity.this,ListeningService.RESUME,mid);reply(id,J.obj(),null);}catch(Exception e){reply(id,null,e);}});return;}
                            case "stop" -> {
                                String mid=values.getString("id");
                                if(!mid.matches("[0-9a-f]{32}"))throw new IllegalArgumentException("Choose a meeting first.");
                                startService(ListeningService.stopIntent(MainActivity.this,mid,values.getBoolean("capture")));
                                result=J.obj();
                            }
                            case "meeting_intent" -> {
                                store.meetingIntent(values);
                                result=J.obj("ok",true);
                            }
                            case "set_context" -> {
                                if(!(values.opt("meeting_context") instanceof Boolean meeting)||
                                   !(values.opt("project_context") instanceof Boolean project))
                                    throw new IllegalArgumentException("Choose which files to include.");
                                store.setContext(values.getString("meeting_id"),meeting,project);
                                result=J.obj();
                            }
                            case "set_topic" -> {
                                store.setTopic(values.getString("meeting_id"),values.getString("discussion_id"));
                                result=J.obj();
                            }
                            case "skip_web" -> {
                                String qid=values.getString("id");
                                String mid=store.one("SELECT meeting_id FROM questions WHERE id=?",qid).getString("meeting_id");
                                if(!route.equals("#meeting/"+mid))throw new IllegalStateException("Reopen this meeting.");
                                store.decideSearch(qid,mid,null);
                                result=J.obj();
                            }
                            case "ask","confirm_web","retry_question" -> {
                                String qid,mid;boolean research;
                                if("confirm_web".equals(op)){
                                    qid=values.getString("id");
                                    mid=store.one("SELECT meeting_id FROM questions WHERE id=?",qid).getString("meeting_id");
                                    if(!visible||!route.equals("#meeting/"+mid))throw new IllegalStateException("Reopen this meeting to approve the search.");
                                    store.decideSearch(qid,mid,values.getString("query"));
                                    research=true;
                                }else if("retry_question".equals(op)){
                                    qid=values.optString("id");
                                    JSONObject q=store.one("SELECT * FROM questions WHERE id=?",qid);
                                    mid=q.optString("meeting_id");
                                    research=store.retryQuestion(q);
                                }else{
                                    mid=values.optString("meeting_id");
                                    research=false;
                                    qid=store.ask(mid,J.text(values,"question",2000,true),values.optString("discussion_id",""),Boolean.TRUE.equals(values.opt("web_allowed")));
                                }
                                runOnUiThread(()->{
                                    try{
                                        if(!visible)throw new IllegalStateException("Open the app to ask your assistant.");
                                        ListeningService.command(MainActivity.this,research?ListeningService.SEARCH:ListeningService.WAKE,mid);
                                        reply(id,J.obj("question_id",qid),null);
                                    }catch(Exception e){
                                        store.questionError(qid,app.keys.redact(e));
                                        reply(id,null,e);
                                    }
                                });
                                return;
                            }
                            case "open_web_source" -> {
                                String mid=values.optString("meeting_id");
                                String url=store.webLink(mid,values.optString("question_id"),values.optInt("index",-1));
                                runOnUiThread(()->{
                                    try{
                                        if(!visible||!route.equals("#meeting/"+mid))throw new IllegalStateException("Reopen this meeting to view the source.");
                                        startActivity(new Intent(Intent.ACTION_VIEW,Uri.parse(url)).addCategory(Intent.CATEGORY_BROWSABLE));
                                        reply(id,J.obj(),null);
                                    }catch(ActivityNotFoundException e){reply(id,null,new IllegalStateException("No browser is available."));}
                                    catch(Exception e){reply(id,null,e);}
                                });
                                return;
                            }
                            case "card_action" -> {store.cardAction(values.optString("id"),values.optString("action"));result=J.obj();}
                            case "chat_link","chat_paste" -> {
                                String project=J.text(values,"project_id",32,true);
                                String meeting=values.has("meeting_id")?J.text(values,"meeting_id",32,true):"";
                                if(!requestRoute.equals(destination(project,meeting)))
                                    throw new IllegalArgumentException("Reopen the intended meeting or project to add the conversation.");
                                // Validate before fetching. addAttachment checks the same destination again at commit.
                                if(meeting.isEmpty())store.project(project);
                                else store.one("SELECT id FROM sessions WHERE id=? AND project_id=?",meeting,project);
                                String source;
                                if("chat_link".equals(op)){
                                    source=Documents.importLink(store,project,meeting,J.text(values,"url",2000,true),message->progress(id,message));
                                }else{
                                    ChatInput.Parsed parsed=ChatInput.pasted("Pasted text",J.text(values,"text",1000000,true));
                                    source=store.addAttachment(project,meeting,"chat",parsed.title(),"",parsed.units(),
                                        J.obj("format","text","passages",parsed.units().length(),"import_method","paste"));
                                }
                                JSONObject s=store.one("SELECT title,detail FROM sources WHERE id=?",source);
                                result=J.obj("id",source,"title",s.optString("title"),"messages",new JSONObject(s.optString("detail")).optInt("messages"));
                            }
                            default -> throw new IllegalArgumentException("Unsupported app action.");
                        }
                        reply(id,result,null);
                    }catch(Exception e){reply(id,null,e);}
                });
            }catch(Exception e){reply(id,null,e);}
        }
    }
}
