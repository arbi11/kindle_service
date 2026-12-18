package com.arbi11.quib27;

import android.accessibilityservice.AccessibilityService;
import android.app.KeyguardManager;
import android.content.Intent;
import android.graphics.Color;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.graphics.drawable.GradientDrawable;
import android.os.Handler;
import android.os.Looper;
import android.os.PowerManager;
import android.os.SystemClock;
import android.view.Gravity;
import android.view.WindowManager;
import android.view.accessibility.AccessibilityEvent;
import android.view.accessibility.AccessibilityNodeInfo;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * One explicit, bounded read, initiated from the phone. No chat is opened for the
 * user. The only action on another app is scrolling an already-open list backward.
 * Events wake the controller; event text, notifications and key input are unused.
 */
public final class CodexCaptureService extends AccessibilityService {
    private static final String TARGET = "com.openai.chatgpt";
    private static final int MAX_VIEWS = 200;
    // A single long answer can stay visible for several consecutive scrolls.
    private static final int STALLED_VIEWS = 8;
    private static final long TIMEOUT_MS = 180_000;
    private static volatile CodexCaptureService connected;

    static boolean enabled() { return connected != null; }
    static void sync() {
        CodexCaptureService service = connected;
        if (service != null) service.main.post(service::checkToken);
    }

    private final Handler main = new Handler(Looper.getMainLooper());
    private final ExecutorService reader = Executors.newSingleThreadExecutor();
    private LinearLayout overlay;
    private Button action, discard;
    private TextView counter;
    private volatile String token = "";
    private PageStitcher pages;
    private int window, views, repeated;
    private long deadline;
    private boolean pending;

    @Override protected void onServiceConnected() {
        super.onServiceConnected();
        setCacheEnabled(false);
        connected = this;
    }

    @Override public void onAccessibilityEvent(AccessibilityEvent event) {
        if (!TARGET.equals(String.valueOf(event.getPackageName()))) return;
        if (token.isEmpty() && CodexDraft.token().isEmpty()) return;
        checkToken();
        if (token.isEmpty()) return;
        if (pages != null && event.getEventType() == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED
                && (window != event.getWindowId() || dialog(event.getClassName()))) {
            abort("A different window or dialog appeared. Capture discarded.");
        } else if (overlay == null && !pending) {
            // Wait for a ChatGPT window event before inspecting the foreground package.
            schedule(200);
        }
    }

    private void checkToken() {
        String next = CodexDraft.token();
        if (!token.equals(next)) {
            clear();
            token = next;
        }
    }

    private boolean unlocked() {
        return getSystemService(PowerManager.class).isInteractive()
                && !getSystemService(KeyguardManager.class).isKeyguardLocked();
    }

    private void schedule(long delay) {
        pending = true;
        main.postDelayed(this::tick, delay);
    }

    private void tick() {
        checkToken();
        if (token.isEmpty()) return;
        if (!unlocked()) { abort("Phone locked. Capture discarded."); return; }
        // A pointer down on our own overlay can temporarily make it the active window.
        if (overlay != null && (action.isPressed() || discard.isPressed())) {
            schedule(150);
            return;
        }
        if (pages != null && SystemClock.elapsedRealtime() >= deadline) {
            finish("Time limit reached.");
            return;
        }
        String id = token;
        boolean started = pages != null;
        int expected = window;
        long until = deadline;
        boolean canAdvance = views + 1 < MAX_VIEWS;
        // Accessibility tree lookups can block on another process. Never block Stop.
        reader.execute(() -> {
            try {
                AccessibilityNodeInfo root = getRootInActiveWindow(0);
                if (!target(root)) {
                    main.post(() -> {
                        if (!id.equals(token) || (!started && pages != null)) return;
                        if (started) abort("Left the conversation. Capture discarded.");
                        else { hide(); pending = false; }
                    });
                    return;
                }
                int found = root.getWindowId();
                if (!started) {
                    main.post(() -> {
                        if (!id.equals(token) || pages != null) return;
                        window = found;
                        if (overlay == null) show();
                        if (id.equals(token)) schedule(400);
                    });
                    return;
                }
                if (found != expected) throw new Unavailable("Window changed. Capture discarded.");
                String title = CodexDraft.armedTitle();
                Viewport screen = new Viewport(root, title);
                List<String> blocks = screen.read();
                if (!id.equals(token) || !id.equals(CodexDraft.token())) return;
                // Re-check the active window and header after potentially slow reads.
                Viewport fresh = new Viewport(getRootInActiveWindow(0), title);
                if (fresh.window != found || !screen.list.equals(fresh.list) || !unlocked())
                    throw new Unavailable("Conversation changed or phone locked. Capture discarded.");
                boolean moved = !blocks.isEmpty() && canAdvance && SystemClock.elapsedRealtime() < until
                        && id.equals(token) && id.equals(CodexDraft.token())
                        && fresh.scrollBack();
                main.post(() -> {
                    if (id.equals(token)) accept(blocks, moved);
                });
            } catch (RuntimeException error) {
                String message = error instanceof Unavailable ? error.getMessage()
                        : "Cannot read this view. Use selected text instead.";
                main.post(() -> { if (id.equals(token)) abort(message); });
            }
        });
    }

    private void begin() {
        checkToken();
        if (token.isEmpty() || !CodexDraft.started(token)) { clear(); return; }
        main.removeCallbacksAndMessages(null);
        pages = new PageStitcher();
        deadline = SystemClock.elapsedRealtime() + TIMEOUT_MS;
        views = repeated = 0;
        action.setText(R.string.capture_stop);
        counter.setText(getString(R.string.capture_pages, views));
        main.postDelayed(() -> finish("Time limit reached."), TIMEOUT_MS);
        schedule(250);
    }

    private void accept(List<String> blocks, boolean moved) {
        if (!token.equals(CodexDraft.token())) { clear(); return; }
        if (blocks.isEmpty()) { finish("No readable conversation text in this view."); return; }
        repeated = pages.prepend(blocks) ? 0 : repeated + 1;
        counter.setText(getString(R.string.capture_pages, ++views));
        if (pages.reached(CodexDraft.checkpoint(token))) finish("Matched three saved passages. Earlier screens skipped.");
        else if (pages.limited()) finish("Text limit reached.");
        else if (views >= MAX_VIEWS) finish("View limit reached.");
        else if (!moved) finish("Android offered no further backward scroll.");
        else if (repeated >= STALLED_VIEWS) finish("The visible text stopped changing.");
        else schedule(650);
    }

    private void finish(String reason) {
        if (pages == null || pages.blocks().isEmpty()) {
            abort(reason + " No text collected. Try selecting a message.");
            return;
        }
        String id = token;
        String text = String.join("\n\n", pages.blocks());
        String status = reason + " Views scanned: " + views + ". Uncertain joins: " + pages.gaps()
                + ". Coverage unverified. Check for missing text, code and sensitive details.";
        clear();
        CodexDraft.finish(id, text, status);
        Toast.makeText(this, R.string.capture_review, Toast.LENGTH_SHORT).show();
    }

    private void abort(String reason) {
        String id = token;
        clear();
        if (!id.isEmpty()) {
            CodexDraft.cancel(id, reason);
            Toast.makeText(this, R.string.capture_failed, Toast.LENGTH_SHORT).show();
        }
    }

    private void clear() {
        token = "";
        pages = null;
        pending = false;
        main.removeCallbacksAndMessages(null);
        hide();
    }

    private int dp(int n) { return Math.round(n * getResources().getDisplayMetrics().density); }
    private Button button(int label) {
        Button button = new Button(this, null, android.R.attr.borderlessButtonStyle);
        button.setText(label);
        button.setAllCaps(false);
        button.setTextColor(Color.WHITE);
        button.setMinHeight(dp(48));
        button.setMinWidth(dp(56));
        button.setTextSize(14);
        button.setFilterTouchesWhenObscured(true);
        return button;
    }

    private void show() {
        overlay = new LinearLayout(this);
        overlay.setGravity(Gravity.CENTER);
        GradientDrawable background = new GradientDrawable();
        background.setCornerRadius(dp(20));
        background.setColor(Color.rgb(36, 62, 53));
        overlay.setPadding(dp(8), 0, dp(8), 0);
        overlay.setBackground(background);
        counter = new TextView(this);
        counter.setTextColor(Color.WHITE);
        counter.setTextSize(13);
        action = button(R.string.capture_ready);
        action.setOnClickListener(v -> { if (pages == null) begin(); else finish("Stopped by you."); });
        discard = button(R.string.capture_discard);
        discard.setOnClickListener(v -> abort("Capture discarded."));
        overlay.addView(counter);
        overlay.addView(action);
        overlay.addView(discard);
        WindowManager.LayoutParams params = new WindowManager.LayoutParams(
                WindowManager.LayoutParams.WRAP_CONTENT, WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE | WindowManager.LayoutParams.FLAG_SECURE,
                PixelFormat.TRANSLUCENT);
        params.gravity = Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL;
        params.y = dp(84);
        try { getSystemService(WindowManager.class).addView(overlay, params); }
        catch (RuntimeException failure) { abort("Could not show capture controls. Use selected text instead."); }
    }

    private void hide() {
        if (overlay == null) return;
        try { getSystemService(WindowManager.class).removeViewImmediate(overlay); }
        catch (IllegalArgumentException ignored) { /* Already detached. */ }
        overlay = null;
        counter = null;
        action = discard = null;
    }

    @Override public void onInterrupt() { abort("Capture interrupted. Text discarded."); }
    @Override public boolean onUnbind(Intent intent) {
        if (connected == this) connected = null;
        abort("Service disconnected. Text discarded.");
        return super.onUnbind(intent);
    }
    @Override public void onDestroy() {
        if (connected == this) connected = null;
        abort("Service stopped. Text discarded.");
        reader.shutdownNow();
        super.onDestroy();
    }

    private static boolean target(AccessibilityNodeInfo n) {
        return n != null && TARGET.equals(String.valueOf(n.getPackageName()));
    }

    private static boolean dialog(CharSequence name) {
        String cls = String.valueOf(name).toLowerCase(Locale.ROOT);
        return cls.contains("dialog") || cls.contains("popupwindow") || cls.contains("menuitem");
    }

    static final class Unavailable extends RuntimeException {
        Unavailable(String reason) { super(reason); }
    }

    /** Locate a header outside the scroll area, then read only that list's text. */
    static final class Viewport {
        private record Piece(int top, int left, String text) {}
        private final List<Piece> pieces = new ArrayList<>();
        private final Rect screen;
        private final int window;
        private final String expected, owner;
        private int visits;
        private boolean matched;
        private AccessibilityNodeInfo list;

        Viewport(AccessibilityNodeInfo root, String title) {
            this(root, title, TARGET);
        }

        // The instrumentation test renders a conversation in the preview itself.
        // The service always uses the two-argument constructor with its fixed target.
        Viewport(AccessibilityNodeInfo root, String title, String owner) {
            this.owner = owner;
            if (!belongs(root) || title.isBlank()) throw new Unavailable("Lost the active thread. Capture discarded.");
            window = root.getWindowId();
            screen = bounds(root);
            expected = J.normal(title);
            find(root, 0);
            if (!matched) throw new Unavailable("Cannot verify the visible thread title. Check the exact title or select text.");
            if (list == null) throw new Unavailable("No readable conversation list. Try selecting a message.");
        }

        private boolean belongs(AccessibilityNodeInfo node) {
            return node != null && owner.equals(String.valueOf(node.getPackageName()));
        }

        boolean scrollBack() {
            return list.performAction(AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD);
        }

        private static Rect bounds(AccessibilityNodeInfo node) {
            Rect r = new Rect();
            node.getBoundsInScreen(r);
            return r;
        }

        private boolean eligible(AccessibilityNodeInfo node, int depth) {
            if (++visits > 400 || depth > 32)
                throw new Unavailable("Screen too complex to read safely. Use selected text instead.");
            if (!belongs(node) || node.getWindowId() != window || !node.isVisibleToUser()
                    || node.isPassword() || node.isEditable() || node.isAccessibilityDataSensitive()
                    || node.isTextEntryKey() || node.isShowingHintText()) return false;
            if (dialog(node.getClassName())) throw new Unavailable("Close menus or dialogs before capture.");
            return true;
        }

        private boolean matches(CharSequence label) {
            if (label == null || label.length() > 512) return false;
            return expected.equals(J.normal(label.toString().split("\\R", 2)[0]));
        }

        private void find(AccessibilityNodeInfo node, int depth) {
            if (!eligible(node, depth)) return;
            Rect r = bounds(node);
            if (node.isScrollable()) {
                if (r.width() >= screen.width() * .60 && r.height() >= screen.height() * .35) {
                    if (list != null) throw new Unavailable("Multiple scroll areas. Close any side panels first.");
                    list = node;
                }
                return;
            }
            if (r.centerY() < screen.top + screen.height() * .22
                    && (matches(node.getText()) || matches(node.getContentDescription()))) matched = true;
            for (int i = 0; i < node.getChildCount(); i++) find(node.getChild(i, 0), depth + 1);
        }

        List<String> read() {
            Rect visible = bounds(list);
            for (int i = 0; i < list.getChildCount(); i++) collect(list.getChild(i, 0), visible, 1);
            pieces.sort(Comparator.comparingInt(Piece::top).thenComparingInt(Piece::left));
            List<String> result = new ArrayList<>();
            for (Piece p : pieces) result.add(p.text());
            return result;
        }

        private void collect(AccessibilityNodeInfo node, Rect visible, int depth) {
            if (!eligible(node, depth) || node.isScrollable()) return;
            String cls = String.valueOf(node.getClassName());
            if (cls.endsWith("Button") || cls.endsWith("ImageView") || cls.endsWith("EditText")
                    || cls.endsWith("Toolbar") || cls.endsWith("Switch") || node.isCheckable()) return;
            // Never fall back to a parent label that may combine hidden or editable descendants.
            if (node.getChildCount() > 0) {
                for (int i = 0; i < node.getChildCount(); i++) collect(node.getChild(i, 0), visible, depth + 1);
                return;
            }
            if (node.isClickable() && !node.isTextSelectable()) return;
            Rect r = bounds(node);
            if (!Rect.intersects(visible, r)) return;
            CharSequence value = node.getText();
            if (value == null || value.length() == 0) return;
            String text = value.toString().strip();
            if (!text.isEmpty()) pieces.add(new Piece(r.top, r.left, text));
        }
    }
}
