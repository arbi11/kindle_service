package com.arbi11.quib27;

import android.app.Activity;
import android.content.Intent;
import android.os.Bundle;
import android.widget.Toast;

/** Receive only a user selection. Do not return replacements to the sending editor. */
public final class CaptureSelectionActivity extends Activity {
    @Override public void onCreate(Bundle saved) {
        super.onCreate(saved);
        setResult(RESULT_CANCELED);
        try {
            Intent input = getIntent();
            if (saved != null || !Intent.ACTION_PROCESS_TEXT.equals(input.getAction())) return;
            CharSequence selected = input.getCharSequenceExtra(Intent.EXTRA_PROCESS_TEXT);
            if (selected == null || selected.length() > CodexDraft.LIMIT) {
                Toast.makeText(this,"Select up to 240,000 characters.",Toast.LENGTH_LONG).show();
                return;
            }
            CodexDraft.selected(selected.toString());
            startActivity(new Intent(this, MainActivity.class).setAction("com.arbi11.quib27.REVIEW_SELECTION"));
        } catch (RuntimeException failure) {
            Toast.makeText(this,"Open Quib27 to check pending captures or paste your text.",Toast.LENGTH_LONG).show();
        } finally { finish(); }
    }
}
