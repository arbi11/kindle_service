package com.arbi11.quib27;

import android.app.Activity;
import android.content.Intent;
import android.net.Uri;
import android.provider.Settings;
import org.json.*;

/** Operations invoked by the bundled review page. No model calls or remote session requests. */
final class CodexBridge {
    static final int PHOTO = 78;
    private final QuibApp app;
    private final CodexMemory memory;

    CodexBridge(QuibApp app) { this.app = app; memory = new CodexMemory(app.store); }

    static JSONObject state(boolean includeText) {
        CodexDraft.Draft d = CodexDraft.get();
        JSONObject result = J.obj("service",CodexCaptureService.enabled());
        if (d == null) return result;
        J.put(result,"draft",J.obj("token",d.token(),"project_id",d.project(),"title",d.title(),
                "thread_id",d.threadId(),"method",d.method(),"phase",d.phase(),"status",d.status(),
                "text",includeText ? d.text() : ""));
        return result;
    }

    void start(Activity activity, String op, JSONObject values) {
        if (op.equals("codex_settings")) {
            activity.startActivity(new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS));
            return;
        }
        String project = J.text(values,"project_id",32,true);
        app.store.project(project);
        String title = J.text(values,"title",160,true);
        String key = CodexPassages.key(J.text(values,"thread_id",50,true));
        if (op.equals("codex_arm")) {
            if (!CodexCaptureService.enabled()) throw new IllegalStateException("Enable Quib27 capture in Accessibility first.");
            var tail = values.optBoolean("incremental") ? memory.checkpoint(project,key) : java.util.List.<String>of();
            CodexDraft.Draft armed = CodexDraft.arm(project,title,key);
            CodexDraft.checkpoint(armed.token(),tail);
            CodexCaptureService.sync();
        } else if (op.equals("codex_photo")) {
            CodexDraft.Draft draft = CodexDraft.image(project,title,key);
            try {
                Intent picker = new Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE)
                        .setType("image/*").putExtra(Intent.EXTRA_MIME_TYPES,new String[]{"image/png","image/jpeg","image/webp"});
                activity.startActivityForResult(picker,PHOTO);
            } catch (RuntimeException problem) { CodexDraft.clear(draft.token()); throw problem; }
        }
    }
    void receivePhoto(int result, Intent data) {
        CodexDraft.Draft draft = CodexDraft.get();
        if (draft == null || !draft.phase().equals("reading")) return;
        String token = draft.token();
        Uri uri = data == null ? null : data.getData();
        if (result != Activity.RESULT_OK || uri == null) {
            CodexDraft.cancel(token,"No screenshot selected.");
            return;
        }
        app.files.execute(() -> {
            try {
                CodexScreens.Result read = CodexScreens.read(app,uri,progress -> CodexDraft.progress(token,progress));
                CodexDraft.finish(token,read.text(),read.status());
            } catch (Exception e) {
                CodexDraft.cancel(token,"Couldn’t read the image. Try a shorter PNG, JPEG or WebP up to 16 MB, or paste text.");
            }
        });
    }
    Object request(String op,JSONObject v) throws JSONException {
        return switch (op) {
            case "codex_state" -> state(v.optBoolean("text"));
            case "codex_view" -> memory.view(v.optString("project_id"),v.optString("thread_id"));
            case "codex_retitle" -> memory.retitle(v);
            case "codex_access" -> memory.access(v.optString("project_id"),v.optString("thread_id"),Boolean.TRUE.equals(v.opt("enabled")));
            case "codex_discard" -> {
                CodexDraft.clear(J.text(v,"token",64,true));
                CodexCaptureService.sync();
                yield J.obj();
            }
            case "codex_save" -> {
                String token = v.optString("token","");
                CodexDraft.Draft d = CodexDraft.get();
                if (!token.isEmpty() && (d == null || !token.equals(d.token()) || !d.phase().equals("review")))
                    throw new IllegalStateException("The draft has changed or expired. Reopen capture.");
                if (d != null && !token.isEmpty() && !d.project().isEmpty() &&
                        (!d.project().equals(v.optString("project_id")) || !d.threadId().equals(v.optString("thread_id"))))
                    throw new IllegalArgumentException("Check the project and thread for this capture.");
                JSONObject saved = memory.save(v,token.isEmpty() ? "paste" : d.method());
                CodexDraft.clear(token);
                yield saved;
            }
            default -> throw new IllegalArgumentException("Unknown capture action.");
        };
    }
}
