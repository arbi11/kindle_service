package com.arbi11.quib27;

import android.app.Application;
import java.util.concurrent.*;

public final class QuibApp extends Application {
    Store store;
    DriveSync drive;
    CodexSync codex;
    KeyStore keys;
    SharedImports shares;
    final java.util.concurrent.atomic.AtomicReference<String> enhancing=new java.util.concurrent.atomic.AtomicReference<>("");
    final ExecutorService files=Executors.newSingleThreadExecutor();
    @Override public void onCreate(){
        super.onCreate();
        keys=new KeyStore(this);
        store=new Store(this);
        store.recover();
        codex=new CodexSync(this);
        drive=new DriveSync(this);
        drive.resume();
        shares=new SharedImports(this);
        files.submit(()->Transfers.cleanup(this));
        MarkdownJob.schedule(this);
    }
}
