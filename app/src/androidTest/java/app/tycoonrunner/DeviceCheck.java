package app.tycoonrunner;

import android.app.*;
import android.content.*;
import android.net.Uri;
import android.os.*;
import android.util.Log;
import android.view.*;
import java.io.File;
import java.util.concurrent.*;

/** On-device check with a real game copy. Put game.zip and pc.localstorage in the app's files folder, then: am instrument -w */
public class DeviceCheck extends Instrumentation {
    GameActivity a; Bundle out = new Bundle(), args;
    @Override public void onCreate(Bundle b) { super.onCreate(b); args = b; start(); }
    void say(String s) { Log.i("DeviceCheck", s); Bundle b = new Bundle(); b.putString("stream", s + "\n"); sendStatus(0, b); }
    String js(String s) throws Exception { SynchronousQueue<String> q = new SynchronousQueue<>(); if (a.web == null) throw new IllegalStateException("game window closed"); runOnMainSync(() -> a.web.evaluateJavascript(s, r -> new Thread(() -> { try { q.offer(r, 60, TimeUnit.SECONDS); } catch (InterruptedException e) { } }).start())); return q.poll(180, TimeUnit.SECONDS); }
    boolean until(String cond, int secs) throws Exception { long t = SystemClock.uptimeMillis() + secs * 1000L; while (SystemClock.uptimeMillis() < t) { if ("true".equals(js("(function(){try{return !!(" + cond + ")}catch(e){return false}})()"))) return true; Thread.sleep(3000); } return false; }
    void key(int k) { runOnMainSync(() -> { a.dispatchKeyEvent(new KeyEvent(KeyEvent.ACTION_DOWN, k)); }); SystemClock.sleep(200); runOnMainSync(() -> a.dispatchKeyEvent(new KeyEvent(KeyEvent.ACTION_UP, k))); }
    void hat(float x, float y) { runOnMainSync(() -> { MotionEvent.PointerProperties p = new MotionEvent.PointerProperties(); MotionEvent.PointerCoords c = new MotionEvent.PointerCoords(); c.setAxisValue(MotionEvent.AXIS_HAT_X, x); c.setAxisValue(MotionEvent.AXIS_HAT_Y, y); long t = SystemClock.uptimeMillis(); a.dispatchGenericMotionEvent(MotionEvent.obtain(t, t, MotionEvent.ACTION_MOVE, 1, new MotionEvent.PointerProperties[]{p}, new MotionEvent.PointerCoords[]{c}, 0, 0, 1, 1, 0, 0, InputDevice.SOURCE_JOYSTICK, 0)); }); }
    public static class NullBridge { @android.webkit.JavascriptInterface public String none() { return null; } }
    /** What page code sees when a bridge method returns a Java null. Needs no game files: am instrument -w -e mode null */
    void nullCheck() throws Exception {
        SynchronousQueue<String> q = new SynchronousQueue<>();
        runOnMainSync(() -> { android.webkit.WebView w = new android.webkit.WebView(getTargetContext()); w.getSettings().setJavaScriptEnabled(true); w.addJavascriptInterface(new NullBridge(), "NB");
            w.setWebViewClient(new android.webkit.WebViewClient() { @Override public void onPageFinished(android.webkit.WebView v, String u) { v.evaluateJavascript("typeof NB.none()+' ===null:'+(NB.none()===null)+' ==null:'+(NB.none()==null)", r -> new Thread(() -> { try { q.put(r); } catch (InterruptedException e) { } }).start()); } });
            w.loadDataWithBaseURL("https://appassets.androidplatform.net/x/", "<p>x</p>", "text/html", "utf-8", null); });
        say("java null in page: " + q.poll(100, TimeUnit.SECONDS));
    }
    /** Real Steam, no account: am instrument -w -e mode steam. Checks the encrypted sign-in and downloads a free package. */
    void steamCheck() throws Exception {
        Context c = getTargetContext(); SteamAccount a = new SteamAccount(c); boolean had = a.saved();
        if (!had) { a.save(new Steam.Account("someone", "secret-token")); Steam.Account b = new SteamAccount(c).load(); say("account round trip " + (b != null && b.name.equals("someone") && b.token.equals("secret-token")) + ", encrypted " + !Store.read(new File(c.getFilesDir(), "steam-account")).contains("secret")); a.forget(); say("forgotten " + (new SteamAccount(c).load() == null)); }
        File to = new File(c.getCacheDir(), "steam-test"); Store.delete(to); long t = SystemClock.uptimeMillis();
        try (Steam s = Steam.connect()) { s.logOnAnonymous(); say("logged on in " + (SystemClock.uptimeMillis() - t) + " ms, game depots " + Steam.build(s.depots(Steam.GAME)).trim()); long[] n = {0, 0}; s.download(1007, s.depots(1007), to, null, x -> true, (d, all) -> { synchronized (n) { n[0] = Math.max(n[0], d); n[1] = all; } }); say("downloaded " + n[0] + " of " + n[1] + ", files " + to.list().length + ", " + (SystemClock.uptimeMillis() - t) / 1000 + "s"); }
        finally { Store.delete(to); }
    }
    @Override public void onStart() {
        try {
            if ("steam".equals(args.getString("mode"))) { steamCheck(); finish(Activity.RESULT_OK, out); return; }
            if ("null".equals(args.getString("mode"))) { nullCheck(); finish(Activity.RESULT_OK, out); return; }
            Context c = getTargetContext(); Store s = new Store(c); long t = SystemClock.uptimeMillis();
            if (!s.ready()) { s.importGameZip(Uri.fromFile(new File(c.getFilesDir(), "game.zip")), x -> {}); say("import ok in " + (SystemClock.uptimeMillis() - t) / 1000 + "s, workshop mods " + new File(s.game, "mods_ws").list().length); }
            int n = s.importSaves(Uri.fromFile(new File(c.getFilesDir(), "pc.localstorage"))); String big = s.loadSaves().get("slot_5"); say("pc saves: " + n + ", slot_5 chars " + big.length() + " good " + (big.chars().allMatch(ch -> ch == 0xE9) ? "true" : "false: " + Integer.toHexString(big.chars().filter(ch -> ch != 0xE9).findFirst().getAsInt()))); s.removeSave("slot_5");
            s.putSave("general", "{\"version\":1,\"enabledMods\":\"[\\\"gdt-modAPI\\\",\\\"UltimateLib\\\",\\\"StaffXP\\\",\\\"HintMod\\\",\\\"LearnByDoing\\\"]\"}");
            a = (GameActivity) startActivitySync(new Intent(c, GameActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)); say("activity up");
            if ("plain".equals(args.getString("mode"))) { runOnMainSync(() -> a.web.loadDataWithBaseURL("https://appassets.androidplatform.net/x/", "<canvas id=c></canvas><script>var n=0,g=c.getContext('2d');function f(i){return i<2?i:f(i-1)+f(i-2)}setInterval(function(){n+=f(18);g.fillText(n,9,9)},20)</script>", "text/html", "utf-8", null)); for (int i = 0; i < 8; i++) { Thread.sleep(10000); say("plain n=" + js("window.n")); } finish(Activity.RESULT_OK, out); return; }
            say("booted " + until("window.ModSupport&&ModSupport.availableMods.length&&window.jQuery&&$('#splashScreen').is(':visible')&&Greenworks.finished", 420));
            say(js("JSON.stringify({v:PlatformShim.getFullVersionString(),w:innerWidth,h:innerHeight,mods:ModSupport.currentMods.length,avail:ModSupport.availableMods.length,ls:Object.keys(localStorage).length,ua:navigator.userAgent.match(/Chrome\\S+/)[0]})"));
            for (int i = 0; i < 6 && !until("GameManager.company", 25); i++) key(KeyEvent.KEYCODE_BUTTON_A);
            say("new game via A button " + until("GameManager.company", 10));
            js("window.__r='';GameManager.company.cash=777;GameManager.save('1',function(){GameManager.save('1',function(){__r='saved'})})"); say("save " + until("__r=='saved'", 60));
            js("GameManager.load('1',function(){__r='cash'+GameManager.company.cash},function(e){__r='fail'+e})"); until("__r!='saved'", 90); say("load " + js("__r"));
            key(KeyEvent.KEYCODE_BUTTON_START); say("start opens menu " + until("$('#mainMenu').is(':visible')", 40)); Thread.sleep(4000);
            String before = js("window.__p=null;document.addEventListener('mousemove',function(e){__p=[e.clientX,e.clientY]},true);1"); hat(0, 1); say("dpad moves pointer " + until("__p", 40) + " " + js("JSON.stringify(__p)")); hat(0, 0);
            say("SCREENSHOT"); Thread.sleep(15000);
            key(KeyEvent.KEYCODE_BUTTON_B); say("B closes menu " + until("!$('#mainMenu').is(':visible')", 40));
            say("slot file on disk " + s.loadSaves().containsKey("slot_1") + ", mods left " + new File(s.game, "mods_ws").list().length); say("DONE");
        } catch (Throwable e) { say("FAILED " + Log.getStackTraceString(e)); }
        finish(Activity.RESULT_OK, out);
    }
}
