package app.tycoonrunner;

import android.graphics.Color;
import android.os.*;
import android.webkit.*;
import java.io.*;
import java.util.*;
import org.json.JSONObject;

/** The game's sales and lab panels, shown on the screen the game isn't using. shim.js sends what to draw, info.html draws it. */
@android.annotation.SuppressLint("ViewConstructor")
class Info extends WebView {
    private static final Handler UI = new Handler(Looper.getMainLooper());
    /** Whether a second screen is showing this now. The game takes its own panels back when it isn't. */
    static volatile boolean on; private static volatile String latest = "null"; private static Info current;
    private final MainActivity app; private final Store store; private boolean ready; private String steam = "";

    @android.annotation.SuppressLint("SetJavaScriptEnabled") Info(MainActivity app, Store store) {
        super(app); this.app = app; this.store = store; current = this; setBackgroundColor(Color.BLACK); setDefaultFocusHighlightEnabled(false); setOverScrollMode(OVER_SCROLL_NEVER);
        WebSettings s = getSettings(); s.setJavaScriptEnabled(true); s.setUseWideViewPort(true); s.setLoadWithOverviewMode(true); s.setSupportZoom(false); s.setTextZoom(100); s.setAllowFileAccess(false); s.setAllowContentAccess(false); s.setBlockNetworkLoads(true);
        addJavascriptInterface(new Bridge(), "InfoBridge"); setWebViewClient(new Client());
        addOnLayoutChangeListener((v, l, t, r, b, ol, ot, or, ob) -> { if (r > l && b > t && (r - l != or - ol || b - t != ob - ot)) { ready = false; loadUrl(GameActivity.ORIGIN + "/info.html"); } });
    }
    /** A new game starts with nothing to show. Otherwise the last data is kept: the game only sends changes, and this view can be replaced while it plays. */
    static void forget() { latest = "null"; }
    /** Called from the game's own thread. */
    static void receive(String json) { latest = json; UI.post(() -> { if (current != null) current.draw(); }); }
    /** Where the moving bars are. Not kept: a new view asks the game for everything. */
    static void beat(String json) { UI.post(() -> { if (current != null && current.ready) current.evaluateJavascript("beat(" + JSONObject.quote(json) + ")", null); }); }
    private void draw() { if (ready) evaluateJavascript("show(" + JSONObject.quote(latest) + ")", null); }
    void steam(int color, String t) { String s = "steam('" + String.format("#%06x", color & 0xFFFFFF) + "'," + JSONObject.quote(t) + ")"; if (s.equals(steam)) return; steam = s; if (ready) evaluateJavascript(s, null); }
    void close() { on = false; if (current == this) current = null; ready = false; destroy(); }

    private static void game(String js) { UI.post(() -> { if (GameActivity.current != null) GameActivity.current.js(js); }); }
    private class Bridge {
        @JavascriptInterface public void ready() { post(() -> { if (current != Info.this) return; ready = true; draw(); game("window.__again&&__again()"); if (!steam.isEmpty()) evaluateJavascript(steam, null); }); }
        @JavascriptInterface public void budget(String lab, int v) { game("__budget('" + ("hw".equals(lab) ? "hw" : "rnd") + "'," + v + ")"); }
        @JavascriptInterface public void report(String id) { game("__report(" + JSONObject.quote(id) + ")"); }
        @JavascriptInterface public void card(String id) { game("__card(" + JSONObject.quote(id) + ")"); }
        /** A tap on the copy of a mod's panel. */
        @JavascriptInterface public void panel(String id, int n, String text) { game("__panel(" + JSONObject.quote(id) + "," + n + "," + JSONObject.quote(text) + ")"); }
        @JavascriptInterface public void open(String page) { post(() -> { if (current == Info.this) app.openFromInfo(page); }); }
    }
    private class Client extends WebViewClient {
        private WebResourceResponse none() { return new WebResourceResponse("text/plain", "utf-8", 404, "Not Found", Collections.emptyMap(), new ByteArrayInputStream(new byte[0])); }
        @Override public WebResourceResponse shouldInterceptRequest(WebView v, WebResourceRequest r) {
            String p = String.valueOf(r.getUrl().getPath()); if (!GameActivity.HOST.equals(r.getUrl().getHost())) return none();
            try {
                if (p.equals("/info.html")) { int w = Math.max(1, getWidth()), h = Math.max(1, getHeight()); return GameActivity.reply("text/html", GameActivity.text(new String(Disk.all(app.getAssets().open("info.html")), java.nio.charset.StandardCharsets.UTF_8).replace("width=800", "width=" + Math.max(800, Math.round(600f * w / h))))); }
                File f = store.resolve(p); String type = f == null ? "" : GameActivity.type(f.getName().toLowerCase(Locale.ROOT)); return f != null && f.isFile() && type.startsWith("image/") ? GameActivity.reply(type, new FileInputStream(f)) : none();
            } catch (IOException e) { return none(); }
        }
        @Override public boolean shouldOverrideUrlLoading(WebView v, WebResourceRequest r) { return true; }
        @Override public boolean onRenderProcessGone(WebView v, RenderProcessGoneDetail d) { app.infoGone(); return true; }
    }
}
