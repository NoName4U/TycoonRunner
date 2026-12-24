package app.tycoonrunner;

import android.app.Activity;
import android.content.*;
import android.content.res.Configuration;
import android.graphics.*;
import android.net.Uri;
import android.os.*;
import android.util.Log;
import android.view.*;
import android.webkit.*;
import android.widget.*;
import java.io.*;
import java.nio.charset.*;
import java.nio.file.Files;
import java.util.*;
import org.json.*;

/** Runs the game's own HTML/JS in a WebView, with shim.js standing in for node-webkit. */
public class GameActivity extends Activity implements Choreographer.FrameCallback {
    static GameActivity current; volatile PlayTime time; final PlayTime.Session session = new PlayTime.Session(); boolean onScreen, leaving;
    static final String TAG = "TycoonRunner", HOST = "appassets.androidplatform.net", ORIGIN = "https://" + HOST; // reserved by Google for in-app content
    private Store store; WebView web; private CursorView cursor; private FrameLayout frame; private final ArrayDeque<String> news = new ArrayDeque<>(); private View popup;
    private float lx, ly, rx, ry, hatX, hatY, cx, cy; private boolean held, ticking; private long last, downAt;

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b); current = this; store = new Store(this); Info.forget();
        if (!store.ready()) { finish(); return; }
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON); turn(getResources().getConfiguration());
        getWindow().getAttributes().layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES;
        WebView.setWebContentsDebuggingEnabled((getApplicationInfo().flags & android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE) != 0);
        android.content.pm.PackageInfo wv = WebView.getCurrentWebViewPackage(); store.log("--- start, " + Build.MODEL + ", Android " + Build.VERSION.RELEASE + ", WebView " + (wv == null ? "?" : wv.versionName) + ", display " + getWindowManager().getDefaultDisplay().getDisplayId() + " at " + getWindowManager().getDefaultDisplay().getRefreshRate() + " Hz");
        backUp(false);
        web = new WebView(this); web.setBackgroundColor(Color.BLACK); web.setDefaultFocusHighlightEnabled(false);
        WebSettings s = web.getSettings(); s.setJavaScriptEnabled(true); s.setDomStorageEnabled(true); s.setMediaPlaybackRequiresUserGesture(false);
        s.setUseWideViewPort(true); s.setLoadWithOverviewMode(true); s.setSupportZoom(false); s.setTextZoom(100); s.setAllowFileAccess(false); s.setAllowContentAccess(false);
        s.setBlockNetworkLoads(true); // the game and mods are offline: see also Client and OFFLINE
        ServiceWorkerController.getInstance().getServiceWorkerWebSettings().setBlockNetworkLoads(true);
        web.addJavascriptInterface(new Bridge(), "TRBridge");
        web.setWebViewClient(new Client());
        web.setWebChromeClient(new WebChromeClient() { @Override public boolean onConsoleMessage(ConsoleMessage m) { store.log("js " + m.messageLevel() + " " + m.message() + " @" + m.sourceId() + ":" + m.lineNumber()); return true; } });
        cursor = new CursorView(this); frame = new FrameLayout(this); frame.addView(web); frame.addView(cursor); setContentView(frame);
        web.addOnLayoutChangeListener((v, l, t, r, bt, ol, ot, or, ob) -> { if (r - l != or - ol || bt - t != ob - ot) { boolean first = or == ol; store.log("size " + (r - l) + "x" + (bt - t) + " viewport " + viewportWidth()); cx = (r - l) / 2f; cy = (bt - t) / 2f; if (first) web.loadUrl(ORIGIN + "/game/defaultBrowser.html"); else web.evaluateJavascript("window.__setViewport&&__setViewport(" + viewportWidth() + ")", null); } });
        immersive();
    }
    private void backUp(boolean daily) { Store s = store; new Thread(() -> { try { Backups b = s.backups(); if (daily ? b.daily(System.currentTimeMillis()) : b.make(System.currentTimeMillis())) s.log("saves backed up, " + b.list().size() + " copies, " + b.size() / 1024 + " KB"); } catch (Exception e) { s.log("backup failed " + e); } }).start(); }
    /** The game needs at least 1024x768 CSS pixels, so lay out at that size and let the WebView scale it. */
    private int viewportWidth() { int w = Math.max(1, web.getWidth()), h = Math.max(1, web.getHeight()); return Math.max(1024, Math.round(768f * w / h)); }
    private void immersive() {
        getWindow().getDecorView().setSystemUiVisibility(View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY | View.SYSTEM_UI_FLAG_FULLSCREEN | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION | View.SYSTEM_UI_FLAG_LAYOUT_STABLE | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION);
    }
    @Override public void onWindowFocusChanged(boolean f) { super.onWindowFocusChanged(f); if (f) immersive(); }
    @Override public void onConfigurationChanged(Configuration c) { super.onConfigurationChanged(c); turn(c); immersive(); }
    /** The game stays the way up its screen already is: the tilt sensor can read a handheld's lid as upside down. Only a screen held upright, like a phone, is turned. */
    private void turn(Configuration c) { if (c.orientation == Configuration.ORIENTATION_PORTRAIT) setRequestedOrientation(android.content.pm.ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE); }
    @Override protected void onPause() { super.onPause(); release(); lx = ly = rx = ry = 0; }
    /** Only while the game is on screen. */
    private void countTime() {
        SteamAccount account = new SteamAccount(this); if (time != null || !account.saved()) return;
        time = new PlayTime(() -> { Steam.Account a = account.load(); if (a == null) throw new Steam.SignInExpired("not signed in"); Steam s = Steam.connect(); try { s.logOn(a, MainActivity.device(), true); return s; } catch (IOException | RuntimeException e) { s.close(); throw e; } }, MainActivity.hoursOn(this), MainActivity.visibleOn(this), session, new PlayTime.Report() {
            @Override public void log(String s) { store.log(s); }
            @Override public void achieved(Achievements.Result r) { MainActivity.remember(GameActivity.this, r.now); runOnUiThread(() -> { for (String id : r.have) js("__achieved('" + id + "')"); for (Achievements.Item i : r.fresh) news.add(i.title); announce(); }); }
            @Override public void ended() { if (session.seconds() > 0) getSharedPreferences("settings", MODE_PRIVATE).edit().putLong("last_play", session.seconds()).apply(); }
        });
    }
    /** Shows achievements Steam has confirmed, one at a time, in the corner the game leaves free. */
    private void announce() {
        if (popup != null || web == null || news.isEmpty()) return;
        float d = getResources().getDisplayMetrics().density; LinearLayout l = new LinearLayout(this); l.setGravity(Gravity.CENTER_VERTICAL); int p = (int) (12 * d); l.setPadding(p, p, (int) (20 * d), p);
        android.graphics.drawable.GradientDrawable g = new android.graphics.drawable.GradientDrawable(); g.setColor(Color.BLACK); g.setCornerRadius(12 * d); l.setBackground(g); l.setElevation(6 * d);
        ImageView i = new ImageView(this); i.setImageResource(R.mipmap.ic_launcher); l.addView(i, new LinearLayout.LayoutParams((int) (44 * d), (int) (44 * d)));
        LinearLayout c = new LinearLayout(this); c.setOrientation(LinearLayout.VERTICAL); c.setPadding(p, 0, 0, 0); l.addView(c); TextView t = new TextView(this); t.setText(news.poll()); t.setTextSize(16); t.setTypeface(Typeface.DEFAULT_BOLD); t.setTextColor(Screen.TEXT); c.addView(t);
        TextView u = new TextView(this); u.setText("Unlocked on Steam"); u.setTextSize(14); u.setTextColor(Screen.GREEN); c.addView(u);
        FrameLayout.LayoutParams at = new FrameLayout.LayoutParams(-2, -2, Gravity.BOTTOM | Gravity.END); at.setMargins(p, p, (int) (20 * d), (int) (20 * d)); popup = l; frame.addView(l, 1, at); l.setAlpha(0); l.animate().alpha(1).setDuration(200); l.announceForAccessibility(t.getText() + ", unlocked on Steam");
        l.postDelayed(() -> { frame.removeView(l); popup = null; announce(); }, 5000);
    }
    @Override protected void onStop() { super.onStop(); onScreen = false; placeKeyboard(); if (time != null) { time.stop(); time = null; } if (web != null) { web.onPause(); web.pauseTimers(); backUp(true); } }
    @Override protected void onStart() { super.onStart(); onScreen = true; chooseKeyboard(); placeKeyboard(); if (web != null) { countTime(); web.resumeTimers(); web.onResume(); } }
    @Override protected void onDestroy() { typing = null; placeKeyboard(); if (current == this) current = null; if (web != null) { ((ViewGroup) web.getParent()).removeView(web); web.resumeTimers(); web.destroy(); web = null; } super.onDestroy(); }
    @Override public void onBackPressed() { js(keyboard != null ? "__typed()" : "__back()"); }
    void js(String s) { if (web != null) web.evaluateJavascript(s, null); }

    // ---- content ----
    /** Closes the routes blockNetworkLoads doesn't cover: WebSocket and WebRTC. */
    private static final String OFFLINE = "connect-src 'self' data: blob:; webrtc 'block'";
    private static final Map<String, String> HEADERS = Map.of("Cache-Control", "no-store", "Content-Security-Policy", OFFLINE);
    private class Client extends WebViewClient {
        @Override public WebResourceResponse shouldInterceptRequest(WebView v, WebResourceRequest r) {
            if (!HOST.equals(r.getUrl().getHost())) return new WebResourceResponse("text/plain", "utf-8", 403, "Offline", Collections.emptyMap(), new ByteArrayInputStream(new byte[0]));
            String p = String.valueOf(r.getUrl().getPath());
            try {
                if (p.equals("/shim.js")) return reply("text/javascript", getAssets().open("shim.js"));
                File f = store.resolve(p.replaceFirst("^/+https?:/+[^/]+", "")); // some mods prefix "/" to a full URL
                if (f == null || !f.isFile()) { store.log("404 " + p); return new WebResourceResponse("text/plain", "utf-8", 404, "Not Found", Collections.emptyMap(), new ByteArrayInputStream(new byte[0])); }
                String n = f.getName().toLowerCase(Locale.ROOT), type = type(n);
                if (n.equals("defaultbrowser.html")) return reply(type, text(Disk.read(f).replaceFirst("<meta name=\"viewport\"[^>]*>", "").replaceFirst("(?i)<head[^>]*>", "$0<meta name=\"viewport\" content=\"width=" + viewportWidth() + ",user-scalable=no\"><script src=\"/shim.js\"></script>")));
                if (p.matches("/game/mods(_ws)?/.*") && (n.endsWith(".js") || n.endsWith(".css"))) return reply(type, text(Disk.read(f).replace("file://", "")));
                return reply(type, new FileInputStream(f));
            } catch (IOException e) { store.log("500 " + p + " " + e); return new WebResourceResponse("text/plain", "utf-8", 500, "Error", Collections.emptyMap(), new ByteArrayInputStream(new byte[0])); }
        }
        @Override public boolean shouldOverrideUrlLoading(WebView v, WebResourceRequest r) { if (HOST.equals(r.getUrl().getHost())) return false; if (r.isForMainFrame()) external(r.getUrl().toString()); return true; }
        @Override public boolean onRenderProcessGone(WebView v, RenderProcessGoneDetail d) { store.log("renderer gone, crashed=" + d.didCrash()); Toast.makeText(GameActivity.this, (d.didCrash() ? "Android's WebView crashed" : "Android closed the game to free memory") + ". Your last save is safe.", Toast.LENGTH_LONG).show(); finishAndRemoveTask(); return true; }
    }
    static InputStream text(String s) { return new ByteArrayInputStream(s.getBytes(StandardCharsets.UTF_8)); }
    static WebResourceResponse reply(String type, InputStream in) { return new WebResourceResponse(type, type.startsWith("text/") ? "utf-8" : null, 200, "OK", HEADERS, in); }
    static String type(String n) {
        switch (n.substring(n.lastIndexOf('.') + 1)) {
            case "html": return "text/html"; case "js": return "text/javascript"; case "css": return "text/css"; case "json": return "application/json"; case "png": return "image/png";
            case "jpg": case "jpeg": return "image/jpeg"; case "gif": return "image/gif"; case "svg": return "image/svg+xml"; case "ogg": return "audio/ogg"; case "mp3": return "audio/mpeg"; case "wav": return "audio/wav";
            case "ttf": return "font/ttf"; case "otf": return "font/otf"; case "woff": return "font/woff"; case "woff2": return "font/woff2"; default: return "application/octet-stream"; }
    }
    private void external(String u) { Uri x = Uri.parse(u); if (!"http".equals(x.getScheme()) && !"https".equals(x.getScheme())) return; try { startActivity(new Intent(Intent.ACTION_VIEW, x)); } catch (RuntimeException e) { Log.w(TAG, "no browser", e); } }

    /** What shim.js can call. File access is confined to the game folder by Store.resolve. */
    private class Bridge {
        @JavascriptInterface public String savesLoad() { try { return new JSONObject(store.loadSaves()).toString(); } catch (IOException e) { Log.e(TAG, "load saves", e); return null; } }
        @JavascriptInterface public boolean savePut(String k, String v) { try { store.putSave(k, v); return true; } catch (IOException e) { Log.e(TAG, "save", e); return false; } }
        @JavascriptInterface public void saveRemove(String k) { store.removeSave(k); }
        @JavascriptInterface public String read(String p, String enc) { try { File f = store.resolve(p); return f == null || !f.isFile() ? null : new String(Files.readAllBytes(f.toPath()), enc.startsWith("utf16") || enc.startsWith("ucs") ? StandardCharsets.UTF_16LE : StandardCharsets.UTF_8); } catch (IOException e) { return null; } }
        @JavascriptInterface public String list(String p) { File f = store.resolve(p); String[] n = f == null ? null : f.list(); if (n == null) return null; Arrays.sort(n); return new JSONArray(Arrays.asList(n)).toString(); }
        /** 0 missing, 1 file, 2 folder */
        @JavascriptInterface public int kind(String p) { File f = store.resolve(p); return f == null || !f.exists() ? 0 : f.isDirectory() ? 2 : 1; }
        @JavascriptInterface public boolean write(String p, String d) { File f = store.resolve(p); if (f == null) return false; try { Files.write(f.toPath(), d.getBytes(StandardCharsets.UTF_8)); return true; } catch (IOException e) { return false; } }
        @JavascriptInterface public boolean mkdir(String p) { File f = store.resolve(p); return f != null && f.mkdir(); }
        @JavascriptInterface public boolean remove(String p) { File f = store.resolve(p); return f != null && !f.equals(store.game) && f.delete(); }
        @JavascriptInterface public boolean rename(String a, String b) { File f = store.resolve(a), t = store.resolve(b); return f != null && t != null && f.renameTo(t); }
        @JavascriptInterface public void openUrl(String u) { runOnUiThread(() -> external(u)); }
        /** The page hears back through __achieved once Steam has it. */
        @JavascriptInterface public void achieve(String id) { if (id != null && id.matches("[A-Za-z0-9_]{1,64}")) session.add(id); }
        /** Whether text boxes open the app's own keyboard. */
        @JavascriptInterface public boolean keyboard() { return MainActivity.ownKeyboard(GameActivity.this); }
        /** What is being typed, or "null" when that ends. */
        @JavascriptInterface public void typing(String json) { runOnUiThread(() -> GameActivity.this.typing(json)); }
        @JavascriptInterface public void androidKeyboard() { runOnUiThread(() -> { if (web != null) { web.requestFocus(); getSystemService(android.view.inputmethod.InputMethodManager.class).showSoftInput(web, 0); } }); }
        /** Whether the other screen is showing the sales and lab panels. */
        @JavascriptInterface public boolean infoOn() { return Info.on; }
        @JavascriptInterface public void info(String json) { Info.receive(json); }
        @JavascriptInterface public void beat(String json) { Info.beat(json); }
        /** Whether to show the frame rate. */
        @JavascriptInterface public boolean fps() { return MainActivity.fpsOn(GameActivity.this); }
        @JavascriptInterface public void quit() {
            boolean upload = MainActivity.cloudOn(GameActivity.this) && new SteamAccount(GameActivity.this).saved() && MainActivity.cloud(store).pending();
            runOnUiThread(() -> { leaving = true; int back = MainActivity.cameFrom; MainActivity.cameFrom = -1; if (upload || back >= 0) try { MainActivity.open(GameActivity.this, back); } catch (RuntimeException e) { store.log("start screen can't come back: " + e); } finishAndRemoveTask(); });
        }
    }

    // ---- keyboard ----
    private Keyboard keyboard; private MainActivity keyboardOn; private JSONObject typing; private int stepX, stepY; private final Handler ui = new Handler(Looper.getMainLooper());
    private final Keyboard.Target keys = new Keyboard.Target() {
        @Override public void type(String t) { js("__type(" + JSONObject.quote(t) + ")"); }
        @Override public void delete() { js("__erase()"); }
        @Override public void step(int by) { js("__step(" + by + ")"); }
        @Override public void caret(int at) { js("__caret(" + at + ")"); }
        @Override public void done() { js("__typed()"); }
    };
    /** While the app's own keyboard is in use, this window has nothing to do with Android's, so that can't open here. */
    void showFps() { if (web != null) web.evaluateJavascript("window.__fps&&__fps(" + MainActivity.fpsOn(this) + ")", null); }
    void chooseKeyboard() { int f = WindowManager.LayoutParams.FLAG_ALT_FOCUSABLE_IM; if (MainActivity.ownKeyboard(this)) {
            if (web != null) ((android.view.inputmethod.InputMethodManager) getSystemService(INPUT_METHOD_SERVICE)).hideSoftInputFromWindow(web.getWindowToken(), 0);
            getWindow().addFlags(f);
        } else { getWindow().clearFlags(f); js("window.__typed&&__typed()"); }
    }
    private void typing(String s) { if (web == null) return; try { typing = "null".equals(s) ? null : new JSONObject(s); } catch (JSONException e) { typing = null; } placeKeyboard(); }
    /** On the free screen when that is the lower one, as thumbs rest there. Otherwise over the game. Also called when the free screen comes or goes. */
    void placeKeyboard() {
        MainActivity on = typing == null || !onScreen || leaving ? null : MainActivity.below(this); boolean want = typing != null && onScreen && !leaving;
        if (keyboard != null && (!want || on != keyboardOn)) { if (keyboardOn != null) keyboardOn.keyboard(null); else frame.removeView(keyboard); keyboard = null; keyboardOn = null; steer(0, 0); }
        if (!want) return;
        if (keyboard == null) {
            keyboard = new Keyboard(on == null ? this : on, on != null, cursor.on, keys); keyboardOn = on; release(); cursor.show(false);
            if (on != null) on.keyboard(keyboard); else { int w = frame.getWidth(), h = frame.getHeight(); frame.addView(keyboard, new FrameLayout.LayoutParams(-1, Math.round(h * (w < h * 1.5f ? .5f : .46f)), Gravity.BOTTOM)); }
        }
        keyboard.show(typing);
    }
    /** Holding the stick or D-pad keeps the outline moving. */
    private void steer(int x, int y) { if (x == stepX && y == stepY) return; stepX = x; stepY = y; ui.removeCallbacks(steps); if (x != 0 || y != 0) { keyboard.move(x, y); ui.postDelayed(steps, 350); } }
    private final Runnable steps = new Runnable() { @Override public void run() { if (keyboard == null || stepX == 0 && stepY == 0) return; keyboard.move(stepX, stepY); ui.postDelayed(this, 110); } };

    // ---- gamepad ----
    @Override public boolean dispatchTouchEvent(MotionEvent e) { cursor.show(false); return super.dispatchTouchEvent(e); }
    @Override public boolean dispatchGenericMotionEvent(MotionEvent e) {
        if (web == null || !e.isFromSource(InputDevice.SOURCE_JOYSTICK) || e.getActionMasked() != MotionEvent.ACTION_MOVE) return super.dispatchGenericMotionEvent(e);
        if (keyboard != null) {
            float x = e.getAxisValue(MotionEvent.AXIS_HAT_X), y = e.getAxisValue(MotionEvent.AXIS_HAT_Y); if (x == 0 && y == 0) { x = e.getAxisValue(MotionEvent.AXIS_X); y = e.getAxisValue(MotionEvent.AXIS_Y); }
            boolean across = Math.abs(x) >= Math.abs(y); lx = ly = rx = ry = 0; steer(across && Math.abs(x) > .5f ? (int) Math.signum(x) : 0, !across && Math.abs(y) > .5f ? (int) Math.signum(y) : 0); return true;
        }
        lx = dead(e.getAxisValue(MotionEvent.AXIS_X)); ly = dead(e.getAxisValue(MotionEvent.AXIS_Y)); rx = dead(e.getAxisValue(MotionEvent.AXIS_Z)); ry = dead(e.getAxisValue(MotionEvent.AXIS_RZ));
        float hx = Math.round(e.getAxisValue(MotionEvent.AXIS_HAT_X)), hy = Math.round(e.getAxisValue(MotionEvent.AXIS_HAT_Y));
        if (hx != hatX || hy != hatY) { hatX = hx; hatY = hy; if (hx != 0 || hy != 0) jump((int) hx, hx != 0 ? 0 : (int) hy); }
        if (!ticking && (lx != 0 || ly != 0 || ry != 0)) { ticking = true; last = 0; Choreographer.getInstance().postFrameCallback(this); }
        return true;
    }
    private static float dead(float v) { float a = Math.abs(v); return a < .15f ? 0 : Math.signum(v) * (a - .15f) / .85f; }
    @Override public void doFrame(long now) {
        if (web == null || lx == 0 && ly == 0 && ry == 0) { ticking = false; return; }
        float dt = last == 0 ? .016f : Math.min(.05f, (now - last) / 1e9f); last = now; float speed = web.getHeight() * 1.3f;
        if (lx != 0 || ly != 0) move(cx + lx * Math.abs(lx) * speed * dt, cy + ly * Math.abs(ly) * speed * dt);
        if (ry != 0) mouse(MotionEvent.ACTION_SCROLL, -ry * 14 * dt);
        Choreographer.getInstance().postFrameCallback(this);
    }
    private void move(float x, float y) {
        cx = Math.max(0, Math.min(web.getWidth() - 1, x)); cy = Math.max(0, Math.min(web.getHeight() - 1, y)); cursor.show(true);
        if (held) touch(MotionEvent.ACTION_MOVE); else mouse(MotionEvent.ACTION_HOVER_MOVE, 0);
    }
    private void jump(int dx, int dy) {
        if (held) { move(cx + dx * web.getWidth() * .03f, cy + dy * web.getHeight() * .03f); return; }
        float w = web.getWidth(), h = web.getHeight();
        web.evaluateJavascript("__nav(" + dx + "," + dy + "," + cx / w + "," + cy / h + ")", r -> { try { JSONArray a = new JSONArray(r); if (web != null) move((float) a.getDouble(0) * w, (float) a.getDouble(1) * h); } catch (JSONException e) { /* page not ready */ } });
    }
    private void mouse(int action, float scroll) {
        MotionEvent.PointerProperties p = new MotionEvent.PointerProperties(); p.id = 0; p.toolType = MotionEvent.TOOL_TYPE_MOUSE; long t = SystemClock.uptimeMillis();
        MotionEvent.PointerCoords c = coords(); c.setAxisValue(MotionEvent.AXIS_VSCROLL, scroll);
        MotionEvent e = MotionEvent.obtain(t, t, action, 1, new MotionEvent.PointerProperties[]{p}, new MotionEvent.PointerCoords[]{c}, 0, 0, 1, 1, 0, 0, InputDevice.SOURCE_MOUSE, 0); web.dispatchGenericMotionEvent(e); e.recycle();
    }
    private void touch(int action) {
        MotionEvent.PointerProperties p = new MotionEvent.PointerProperties(); p.id = 0; p.toolType = MotionEvent.TOOL_TYPE_FINGER; long t = SystemClock.uptimeMillis(); if (action == MotionEvent.ACTION_DOWN) downAt = t;
        MotionEvent e = MotionEvent.obtain(downAt, t, action, 1, new MotionEvent.PointerProperties[]{p}, new MotionEvent.PointerCoords[]{coords()}, 0, 0, 1, 1, 0, 0, InputDevice.SOURCE_TOUCHSCREEN, 0); web.dispatchTouchEvent(e); e.recycle();
    }
    private MotionEvent.PointerCoords coords() { MotionEvent.PointerCoords c = new MotionEvent.PointerCoords(); c.x = cx; c.y = cy; c.pressure = 1; c.size = 1; return c; }
    private void release() { if (held && web != null) { held = false; touch(MotionEvent.ACTION_UP); } }

    @Override public boolean dispatchKeyEvent(KeyEvent e) {
        if (web == null) return super.dispatchKeyEvent(e);
        boolean pad = e.isFromSource(InputDevice.SOURCE_GAMEPAD) || e.isFromSource(InputDevice.SOURCE_JOYSTICK), down = e.getAction() == KeyEvent.ACTION_DOWN, first = down && e.getRepeatCount() == 0;
        if (keyboard != null) {
            int k = e.getKeyCode(), dx = k == KeyEvent.KEYCODE_DPAD_LEFT ? -1 : k == KeyEvent.KEYCODE_DPAD_RIGHT ? 1 : 0, dy = k == KeyEvent.KEYCODE_DPAD_UP ? -1 : k == KeyEvent.KEYCODE_DPAD_DOWN ? 1 : 0;
            if (pad && (dx != 0 || dy != 0)) { if (down) keyboard.move(dx, dy); return true; }
            if (keyboard.button(k, down, e.getRepeatCount()) || KeyEvent.isGamepadButton(k)) return true;
        }
        switch (e.getKeyCode()) {
            case KeyEvent.KEYCODE_BUTTON_A: if (first && !held) { held = true; cursor.show(true); touch(MotionEvent.ACTION_DOWN); } else if (!down) release(); return true;
            case KeyEvent.KEYCODE_BUTTON_B: if (first) js("__back()"); return true;
            case KeyEvent.KEYCODE_BUTTON_START: if (first) js("__menu()"); return true;
            case KeyEvent.KEYCODE_BUTTON_L1: if (first) js("__room(37)"); return true;
            case KeyEvent.KEYCODE_BUTTON_R1: if (first) js("__room(39)"); return true;
            case KeyEvent.KEYCODE_DPAD_UP: if (pad) { if (down) jump(0, -1); return true; } break;
            case KeyEvent.KEYCODE_DPAD_DOWN: if (pad) { if (down) jump(0, 1); return true; } break;
            case KeyEvent.KEYCODE_DPAD_LEFT: if (pad) { if (down) jump(-1, 0); return true; } break;
            case KeyEvent.KEYCODE_DPAD_RIGHT: if (pad) { if (down) jump(1, 0); return true; } break;
        }
        return KeyEvent.isGamepadButton(e.getKeyCode()) || super.dispatchKeyEvent(e);
    }
    private class CursorView extends View {
        private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG), line = new Paint(Paint.ANTI_ALIAS_FLAG); private final Path arrow = new Path(); private boolean on;
        CursorView(Context c) { super(c); fill.setColor(Color.WHITE); line.setColor(Color.BLACK); line.setStyle(Paint.Style.STROKE); line.setStrokeWidth(2); arrow.moveTo(0, 0); arrow.lineTo(0, 34); arrow.lineTo(9, 26); arrow.lineTo(24, 24); arrow.close(); }
        void show(boolean s) { if (s || on) { on = s; invalidate(); } }
        @Override protected void onDraw(Canvas c) { if (!on) return; c.translate(cx, cy); c.drawPath(arrow, fill); c.drawPath(arrow, line); }
    }
}
