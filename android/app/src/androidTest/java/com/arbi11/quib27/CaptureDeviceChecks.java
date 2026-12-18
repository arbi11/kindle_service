package com.arbi11.quib27;

import android.app.*;
import android.content.*;
import android.graphics.*;
import android.net.Uri;
import android.os.*;
import android.provider.MediaStore;
import android.view.*;
import android.webkit.WebView;
import android.view.accessibility.AccessibilityNodeInfo;
import android.widget.*;
import org.json.JSONObject;
import java.io.OutputStream;
import java.util.*;
import java.util.concurrent.*;

/** Synthetic data only. Run on an empty, disposable emulator with the isolated preview. */
public final class CaptureDeviceChecks extends Instrumentation {
    private WebView web;

    @Override public void onCreate(Bundle args) {
        super.onCreate(args);
        start();
    }

    @Override public void onStart() {
        Bundle result = new Bundle();
        try {
            waitForIdleSync();
            Context context = getTargetContext();
            QuibApp app = (QuibApp)context.getApplicationContext();
            check("com.arbi11.quib27.capture".equals(context.getPackageName()), "Unexpected package");
            check(app.store.rows("SELECT id FROM projects").isEmpty(), "Use a fresh preview installation");
            check(!app.keys.present(), "Use an empty emulator");
            String project = app.store.saveProject(J.obj("title","Sample workshop","brief",""));
            String id = UUID.randomUUID().toString();
            String title = "Workshop notes";
            MainActivity main = (MainActivity)startActivitySync(new Intent(context,MainActivity.class)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
            runOnMainSync(() -> web = webView(main.findViewById(android.R.id.content)));
            check(web!=null,"Missing main WebView");
            waitFor("document.querySelector('.project-list') != null","Project home");
            Intent selection = new Intent(Intent.ACTION_PROCESS_TEXT).setType("text/plain")
                    .setPackage(context.getPackageName())
                    .putExtra(Intent.EXTRA_PROCESS_TEXT,"First synthetic passage")
                    .putExtra(Intent.EXTRA_PROCESS_TEXT_READONLY,true);
            runOnMainSync(() -> main.startActivity(selection));
            waitFor("document.querySelector('#cx .meeting-row') != null","Selection handoff");
            javascript("document.querySelector('#cx .meeting-row').click()");
            waitFor("document.getElementById('cx-text')?.value === 'First synthetic passage'","Review selection");
            check(app.store.projectView(project).optJSONArray("contexts").length()==0,"Saved before review");
            javascript("document.getElementById('cx-id').value='"+id+"';"+
                    "document.getElementById('cx-title').value='"+title+"';"+
                    "document.getElementById('cx-review').click();"+
                    "document.querySelector('[data-cx=save]').click()");
            waitFor("document.querySelector('.cx-row')!=null","Save to context");
            javascript("document.querySelector('.cx-row').click()");
            waitFor("document.getElementById('cx-id')?.value === '"+id+"'","Reopen saved thread");
            String meeting=app.store.newSession(project,"Workshop","import");
            check(!app.store.context(meeting,null,"synthetic").toString().contains("First synthetic passage"),"Local-only leaked");
            CodexMemory ledger=new CodexMemory(app.store);
            JSONObject values=J.obj("project_id",project,"title",title,"thread_id",id,"revision",1,"enabled",true);
            List<String> passages=new ArrayList<>();
            passages.add("First synthetic passage");
            for(int i=2;i<=100;i++)passages.add("Synthetic workshop line "+i);
            List<String> extracted=scanConversation(main, title, passages);
            values.put("text",String.join("\n\n",extracted));
            check(ledger.save(values,"scroll").getInt("added")==99,"Append 99");
            values.put("revision",2);
            check(ledger.save(values,"scroll").getInt("added")==0,"Duplicate import");
            String payload=app.store.context(meeting,null,"workshop line 100").toString();
            check(payload.contains("Synthetic workshop line 100")&&!payload.contains(id),"Retrieval or ID privacy");
            check(ledger.view(project,id).getJSONArray("passages").length()==100,"Expected 100 distinct passages");
            ledger.access(project,id,false);
            check(!app.store.context(meeting,null,"workshop").toString().contains("Synthetic workshop line"),"Pause failed");
            report("Selection, review, SQLite and meeting context passed");
            checkOcr(context);
            result.putString("stream","CAPTURE_DEVICE_OK\n");
            finish(Activity.RESULT_OK,result);
        } catch (Throwable error) {
            result.putString("stream","Device check failed. "+android.util.Log.getStackTraceString(error)+"\n");
            finish(Activity.RESULT_CANCELED,result);
        }
    }

    // The fixture lives only in the test APK. UiAutomation reads a real Android
    // hierarchy on the fresh emulator without enabling the accessibility service.
    private List<String> scanConversation(Activity host, String title, List<String> expected) throws Exception {
        UiAutomation ui = getUiAutomation();
        ScrollView[] holder = new ScrollView[1];
        runOnMainSync(() -> {
            ScrollView scroll = holder[0] = new ScrollView(host);
            float density = host.getResources().getDisplayMetrics().density;
            LinearLayout page = new LinearLayout(host);
            page.setOrientation(LinearLayout.VERTICAL);
            page.setPadding(0, Math.round(32*density), 0, Math.round(48*density));
            TextView header = new TextView(host);
            header.setText(title);
            page.addView(header, -1, Math.round(56*density));
            page.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1));
            LinearLayout messages = new LinearLayout(host);
            messages.setOrientation(LinearLayout.VERTICAL);
            scroll.addView(messages);
            for (int i = 0; i < expected.size(); ++i) {
                TextView text = new TextView(host);
                text.setText(expected.get(i));
                text.setGravity(Gravity.CENTER_VERTICAL);
                messages.addView(text, -1, Math.round((48 + i%4*7)*density));
                if (i == 41 || i == 97) {
                    Button control = new Button(host);
                    control.setText("Exclude this button");
                    messages.addView(control);
                    EditText editor = new EditText(host);
                    editor.setFocusable(false);
                    editor.setText("Exclude this unsent draft");
                    messages.addView(editor);
                }
            }
            host.setContentView(page);
        });
        waitForIdleSync();
        ScrollView scroll = holder[0];
        runOnMainSync(() -> scroll.scrollTo(0, scroll.getChildAt(0).getHeight()));
        waitForIdleSync();
        ui.waitForIdle(350, 6000);
        String pkg = host.getPackageName();
        AccessibilityNodeInfo root = ui.getRootInActiveWindow();
        check(root != null && pkg.contentEquals(root.getPackageName()), "Fixture not foreground");
        try {
            new CodexCaptureService.Viewport(root,title);
            throw new AssertionError("Service accepted a non-ChatGPT package");
        } catch (CodexCaptureService.Unavailable expectedRejection) { /* Correct package boundary. */ }
        try {
            new CodexCaptureService.Viewport(root,"A different title",pkg);
            throw new AssertionError("Accepted the wrong title");
        } catch (CodexCaptureService.Unavailable expectedRejection) { /* Correct title boundary. */ }
        PageStitcher pages = new PageStitcher();
        int views = 0;
        while (true) {
            CodexCaptureService.Viewport view = new CodexCaptureService.Viewport(
                    ui.getRootInActiveWindow(), title, pkg);
            List<String> visible = view.read();
            check(!visible.isEmpty() && visible.size() < expected.size(), "Expected a partial page");
            if (views == 0) check(visible.contains(expected.get(expected.size()-1)), "Did not start at bottom");
            pages.prepend(visible);
            check(++views < 40, "Scroll failed to converge");
            if (!view.scrollBack()) break;
            SystemClock.sleep(650);
            ui.waitForIdle(250, 6000);
        }
        List<String> collected = pages.blocks();
        check(views > 1 && expected.equals(collected), "Scroll mismatch. Views " + views
                + ", collected " + collected.size() + ", text " + collected);
        report("Scroll passed: 100/100 in order across " + views
                + " Android views. Controls and draft excluded. Wrong package and title rejected.");
        return collected;
    }

    private void checkOcr(Context context) throws Exception {
        ContentResolver resolver=context.getContentResolver();
        ContentValues meta=new ContentValues();
        meta.put(MediaStore.Images.Media.DISPLAY_NAME,"synthetic-long-capture.png");
        meta.put(MediaStore.Images.Media.MIME_TYPE,"image/png");
        meta.put(MediaStore.Images.Media.IS_PENDING,1);
        Uri uri=resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI,meta);
        check(uri!=null,"No temporary image");
        try {
            Bitmap image=Bitmap.createBitmap(1000,5400,Bitmap.Config.ARGB_8888);
            Canvas canvas=new Canvas(image);
            canvas.drawColor(Color.WHITE);
            Paint paint=new Paint(Paint.ANTI_ALIAS_FLAG);
            paint.setColor(Color.BLACK);
            paint.setTextSize(46);
            canvas.drawText("Opening workshop agenda",48,120,paint);
            for(int i=1;i<=48;i++)canvas.drawText("Session number "+i+"  Project review",48,150+100*i,paint);
            canvas.drawText("Closing workshop summary",48,5290,paint);
            try(OutputStream out=resolver.openOutputStream(uri)){
                check(image.compress(Bitmap.CompressFormat.PNG,100,out),"Could not draw fixture");
            } finally { image.recycle(); }
            String text=CodexScreens.read(context,uri,message->{}).text().toLowerCase(Locale.ROOT);
            int start=text.indexOf("agenda"), end=text.indexOf("summary");
            check(start>=0&&end>start&&text.contains("project review"),"Missing or reordered OCR markers");
            report("On-device OCR found the beginning, middle and end of the synthetic image");
        } finally { resolver.delete(uri,null,null); }
    }
    private void report(String line) {
        Bundle b=new Bundle(); b.putString("stream",line+"\n"); sendStatus(0,b);
    }
    private static WebView webView(View view) {
        if(view instanceof WebView w)return w;
        if(view instanceof ViewGroup g)for(int i=0;i<g.getChildCount();i++){
            WebView w=webView(g.getChildAt(i)); if(w!=null)return w;
        }
        return null;
    }
    private String javascript(String script) throws Exception {
        CompletableFuture<String> completed=new CompletableFuture<>();
        runOnMainSync(()->web.evaluateJavascript(script,completed::complete));
        return completed.get(10, TimeUnit.SECONDS);
    }
    private void waitFor(String expression,String step) throws Exception {
        long end=SystemClock.elapsedRealtime()+20_000;
        do {
            if ("true".equals(javascript(expression))) return;
            SystemClock.sleep(200);
        } while(SystemClock.elapsedRealtime()<end);
        throw new AssertionError(step+" timed out. "+javascript("document.body.innerText.slice(0,350)"));
    }
    private static void check(boolean ok, String what) {
        if(!ok)throw new AssertionError(what);
    }
}
