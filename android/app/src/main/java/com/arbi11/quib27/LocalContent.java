package com.arbi11.quib27;

import android.content.Context;
import android.webkit.*;
import android.net.Uri;
import java.io.*;
import java.util.*;

final class LocalContent extends WebViewClient {
    static final String ORIGIN="https://appassets.androidplatform.net";
    private final Context app;private final Store store;private final boolean audio;
    LocalContent(Context app,Store store,boolean audio){this.app=app;this.store=store;this.audio=audio;}
    static void configure(WebView view) {
        WebSettings s=view.getSettings();s.setJavaScriptEnabled(true);s.setDomStorageEnabled(false);
        s.setAllowFileAccess(false);s.setAllowContentAccess(false);s.setJavaScriptCanOpenWindowsAutomatically(false);s.setSupportMultipleWindows(false);s.setGeolocationEnabled(false);
        s.setMixedContentMode(WebSettings.MIXED_CONTENT_NEVER_ALLOW);s.setMediaPlaybackRequiresUserGesture(true);
        view.setRendererPriorityPolicy(WebView.RENDERER_PRIORITY_BOUND,false);
    }
    @Override public boolean shouldOverrideUrlLoading(WebView view,WebResourceRequest request){return !"appassets.androidplatform.net".equals(request.getUrl().getHost());}
    @Override public WebResourceResponse shouldInterceptRequest(WebView view,WebResourceRequest request) {
        Uri uri=request.getUrl();String path=uri.getPath();
        try {
            if(!"https".equals(uri.getScheme())||!"appassets.androidplatform.net".equals(uri.getHost())||!"GET".equals(request.getMethod()))return unavailable();
            InputStream stream;String mime;
            if(path!=null&&path.startsWith("/assets/")&&!path.contains("..")&&path.matches("/assets/[A-Za-z0-9_./-]+")) {
                stream=app.getAssets().open(path.substring(8));mime=path.endsWith(".html")?"text/html":path.endsWith(".js")?"application/javascript":path.endsWith(".css")?"text/css":path.endsWith(".svg")?"image/svg+xml":"text/plain";
            } else if(path!=null&&path.matches("/response/[0-9a-f]{32}")) {
                File file=new File(new File(app.getCacheDir(),"responses"),path.substring(10));
                stream=new FilterInputStream(new FileInputStream(file)){@Override public void close()throws IOException {try{super.close();}finally{file.delete();}}};mime="text/event-stream";
            } else if(audio&&path!=null&&path.matches("/audio/seg_[0-9a-f]{32}_\\d+")) {
                String id=path.substring(7);org.json.JSONObject source=store.one("SELECT file FROM evidence WHERE id=?",id);File file=new File(source.optString("file"));
                if(!file.getCanonicalPath().startsWith(new File(app.getFilesDir(),"recordings").getCanonicalPath()+File.separator))return unavailable();
                stream=new FileInputStream(file);mime="audio/wav";
            } else return unavailable();
            return new WebResourceResponse(mime,mime.startsWith("text/")||mime.contains("javascript")?"UTF-8":null,200,"OK",Map.of("Cache-Control","no-store","X-Content-Type-Options","nosniff"),stream);
        }catch(Exception e){return unavailable();}
    }
    private WebResourceResponse unavailable(){return new WebResourceResponse("text/plain","UTF-8",404,"Not found",Map.of("Cache-Control","no-store"),new ByteArrayInputStream(new byte[0]));}
}
