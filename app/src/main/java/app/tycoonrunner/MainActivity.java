package app.tycoonrunner;

import android.app.*;
import android.content.*;
import android.graphics.*;
import android.hardware.display.DisplayManager;
import android.net.Uri;
import android.os.*;
import android.view.*;
import android.widget.*;
import java.io.*;
import java.util.concurrent.*;

/** Start screen: import the game, mods and saves, then choose which screen to play on. */
public class MainActivity extends Activity implements DisplayManager.DisplayListener {
    static final int ZIP = 1, FOLDER = 2, MOD = 3, SAVES_IN = 4, SAVES_OUT = 5, LOG = 6;
    interface Job { String run() throws Exception; }
    private Store store; private LinearLayout list; private TextView status; private boolean busy; private Updater.Release update; private SteamAccount account; private Thread worker; private SharedPreferences settings;

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b); store = new Store(this); account = new SteamAccount(this); settings = getSharedPreferences("settings", MODE_PRIVATE);
        ScrollView s = new ScrollView(this); s.setFitsSystemWindows(true);
        list = new LinearLayout(this); list.setOrientation(LinearLayout.VERTICAL); int d = dp(20); list.setPadding(d, d, d, d); s.addView(list); setContentView(s); draw();
        new Thread(() -> { try { Updater.Release r = Updater.check(this); if (r != null) runOnUiThread(() -> { update = r; if (!isDestroyed()) draw(); }); } catch (Exception e) { store.log("update check: " + e); } }).start(); // offline is fine, just skip it
        getSystemService(DisplayManager.class).registerDisplayListener(this, null);
    }
    @Override protected void onDestroy() { getSystemService(DisplayManager.class).unregisterDisplayListener(this); super.onDestroy(); }
    /** Leaving the game brings this screen up when there are saves to upload. */
    @Override protected void onResume() {
        super.onResume(); if (busy || !store.ready() || !account.saved() || !cloudOn(this) || !online()) return;
        new Thread(() -> { if (cloud(store).pending()) runOnUiThread(() -> { if (busy || isDestroyed()) return; run(false, () -> sync(GameActivity.current != null, false)); showProgress("Skip"); }); }).start();
    }
    @Override public void onDisplayAdded(int i) { draw(); }
    @Override public void onDisplayRemoved(int i) { draw(); }
    @Override public void onDisplayChanged(int i) { }
    private int dp(int v) { return (int) (v * getResources().getDisplayMetrics().density); }

    private void draw() {
        if (busy) return;
        list.removeAllViews(); boolean ready = store.ready();
        text("Tycoon Runner", 26);
        status = text(ready ? "Game installed." : "Download Game Dev Tycoon with the Steam account that owns it, or import a copy of your PC game folder.", 15);
        if (update != null) button("Update to " + update.version, this::update);
        if (ready) {
            Display[] ds = getSystemService(DisplayManager.class).getDisplays();
            if (ds.length < 2) button("Play", () -> play(Display.DEFAULT_DISPLAY));
            else for (Display x : ds) { Display.Mode m = x.getMode(); int w = Math.max(m.getPhysicalWidth(), m.getPhysicalHeight()), h = Math.min(m.getPhysicalWidth(), m.getPhysicalHeight());
                button("Play on " + (x.getDisplayId() == Display.DEFAULT_DISPLAY ? "main screen" : "second screen") + " (" + w + "×" + h + ")", () -> play(x.getDisplayId())); }
            button("Steam Workshop mods", this::workshop);
            button("Add a mod (zip)", () -> open(MOD));
            button("Import saves (PC .localstorage file or backup)", () -> open(SAVES_IN));
            button("Back up saves", () -> { Intent i = new Intent(Intent.ACTION_CREATE_DOCUMENT).setType("application/zip").addCategory(Intent.CATEGORY_OPENABLE).putExtra(Intent.EXTRA_TITLE, "tycoon-saves.zip"); pick(i, SAVES_OUT); });
        }
        button(ready ? "Update game from Steam" : "Download from Steam", this::steam);
        if (account.saved()) button("Steam Cloud saves: " + (cloudOn(this) ? "on" : "off"), () -> { settings.edit().putBoolean("cloud", !cloudOn(this)).apply(); draw(); status.setText(cloudOn(this) ? "Saves will sync when you press Play and when you exit the game." : "Saves will stay on this device."); });
        if (ready) button("Steam achievements", () -> achievements(false));
        if (account.saved()) button("Count play time on Steam: " + (hoursOn(this) ? "on" : "off"), () -> { settings.edit().putBoolean("hours", !hoursOn(this)).apply(); draw(); status.setText(hoursOn(this) ? "Steam will count your time while you play here." : "Steam won't be told when you play here."); });
        if (account.saved() && hoursOn(this)) button("Show me as in-game to friends: " + (visibleOn(this) ? "on" : "off"), () -> { settings.edit().putBoolean("visible", !visibleOn(this)).apply(); draw(); status.setText(visibleOn(this) ? "Friends will see you online and in the game while you play here. Messages they send won't appear in this app. If you use Invisible on your PC, leave this off." : "This app won't show you as online. Your hours still count."); });
        if (account.saved()) button("Sign out of Steam", () -> { account.forget(); draw(); status.setText("Signed out. To also remove this device from your account, open Steam Guard in the Steam app and check Authorized Devices."); });
        button(ready ? "Re-import game (zip)" : "Import game (zip)", () -> open(ZIP));
        button(ready ? "Re-import game (folder)" : "Import game (folder)", () -> pick(new Intent(Intent.ACTION_OPEN_DOCUMENT_TREE), FOLDER));
        button("Save diagnostic log", () -> pick(new Intent(Intent.ACTION_CREATE_DOCUMENT).setType("text/plain").addCategory(Intent.CATEGORY_OPENABLE).putExtra(Intent.EXTRA_TITLE, "tycoon-log.txt"), LOG));
        if (update == null) button("Check for updates (you have " + Updater.current(this) + ")", () -> run(false, () -> { update = Updater.check(this); return update == null ? "You have the latest version." : "Version " + update.version + " is available."; }));
        text("Controls: left stick moves the pointer, D-pad jumps between buttons, A clicks (hold to drag), B goes back, Start opens the menu, right stick scrolls, L1/R1 change room.", 13);
    }
    private TextView text(String t, int sp) { TextView v = new TextView(this); v.setText(t); v.setTextSize(sp); v.setTextColor(0xFFE8EDF2); v.setPadding(0, dp(4), 0, dp(8)); list.addView(v); return v; }
    private void button(String t, Runnable r) { Button b = new Button(this); b.setText(t); b.setAllCaps(false); b.setOnClickListener(v -> { if (!busy) r.run(); }); list.addView(b); }
    private void open(int code) { pick(new Intent(Intent.ACTION_OPEN_DOCUMENT).setType("*/*").addCategory(Intent.CATEGORY_OPENABLE), code); }
    private void pick(Intent i, int code) { try { startActivityForResult(i, code); } catch (ActivityNotFoundException e) { status.setText("This device has no file picker."); } }

    /** Syncs with Steam first when it can. Playing never depends on it. */
    private void play(int display) {
        if (GameActivity.current != null || !account.saved() || !online()) { launch(display); return; }
        run(false, () -> { try { return sync(false, true); } catch (Exception e) { store.log("sync " + android.util.Log.getStackTraceString(e)); return Thread.currentThread().isInterrupted() ? "Playing without syncing." : "Couldn't sync with Steam: " + e.getMessage(); } }, () -> launch(display));
        showProgress("Play without syncing");
    }
    private void launch(int display) {
        Intent i = new Intent(this, GameActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        try { startActivity(i, ActivityOptions.makeBasic().setLaunchDisplayId(display).toBundle()); }
        catch (RuntimeException e) { status.setText("Android refused to open the game on that screen (" + e.getMessage() + "). Try the other one."); }
    }

    @Override protected void onActivityResult(int code, int result, Intent data) {
        Uri u = result == RESULT_OK && data != null ? data.getData() : null; if (u == null) return;
        Store.Progress p = t -> runOnUiThread(() -> status.setText(t));
        switch (code) {
            case ZIP: run(true, () -> { store.importGameZip(u, p); return "Game installed."; }); break;
            case FOLDER: run(true, () -> { store.importGameFolder(u, p); return "Game installed."; }); break;
            case MOD: run(true, () -> "Added " + store.importMod(u) + ". Turn it on in the game under Mods."); break;
            case SAVES_IN: run(true, () -> { store.importSaves(u); return "Saves imported. Your previous saves were kept as a safety copy."; }); break;
            case SAVES_OUT: run(false, () -> { store.exportSaves(u); return "Saves backed up."; }); break;
            case LOG: run(false, () -> { store.exportLog(u); return "Log saved."; }); break;
        }
    }
    static String device() { return "Tycoon Runner (" + Build.MODEL + ")"; }
    static boolean cloudOn(Context c) { return c.getSharedPreferences("settings", MODE_PRIVATE).getBoolean("cloud", true); }
    static boolean visibleOn(Context c) { return c.getSharedPreferences("settings", MODE_PRIVATE).getBoolean("visible", false); }
    static boolean hoursOn(Context c) { return c.getSharedPreferences("settings", MODE_PRIVATE).getBoolean("hours", true); }
    static Cloud cloud(Store s) { return new Cloud(s.saves, s.cloudDir()); }
    private boolean online() { return getSystemService(android.net.ConnectivityManager.class).getActiveNetwork() != null; }
    /** Signs in, showing the QR code if this device has no saved sign-in. */
    private void signIn(Steam s, String cancel) throws IOException {
        Steam.Account a = account.load();
        if (a == null) { a = s.signIn(device(), u -> runOnUiThread(() -> showQr(u))); account.save(a); new File(store.cloudDir(), "synced").delete(); } // may be a different account, so compare its saves afresh
        String name = a.name; runOnUiThread(() -> showProgress(cancel)); say("Signing in as " + name + "…");
        try { s.logOn(a, device()); } catch (Steam.SignInExpired e) { account.forget(); throw e; }
    }
    private void steam() {
        run(true, () -> {
            say("Connecting to Steam…");
            try (Steam s = Steam.connect()) { signIn(s, "Cancel"); say("Checking the game…"); return store.downloadGame(s, this::say) ? "Game installed from Steam." : "The game is up to date."; }
        });
    }
    /** {@code test} also sends Steam the same achievements back, which proves unlocking works and changes nothing. */
    private void achievements(boolean test) {
        Achievements.State[] got = {null};
        run(false, () -> { say("Connecting to Steam…"); try (Steam s = Steam.connect()) { signIn(s, "Cancel"); say("Reading your achievements…"); Achievements a = new Achievements(s); got[0] = test ? a.rehearse() : a.read(); }
            return test ? "The test passed: Steam accepted your achievements and nothing changed. New ones should unlock while you play." : ""; }, () -> { if (got[0] != null) showAchievements(got[0]); });
    }
    private void showAchievements(Achievements.State a) {
        CharSequence said = status.getText(); list.removeAllViews(); text(a.unlocked() + " of " + a.items.size() + " achievements unlocked", 26); status = text(said.length() > 0 ? said.toString() : "This is what Steam has for your account.", 15);
        button("Back", this::draw); button("Test unlocking (changes nothing)", () -> achievements(true));
        for (boolean done : new boolean[]{false, true}) { text(done ? "Unlocked" : "Still to get", 18); int n = 0; for (Achievements.Item i : a.items.values()) if (i.unlocked == done) { n++; text((done ? "✓ " : "") + i.title + "\n" + (i.hidden && !done ? "Hidden achievement" : i.about), 14); } if (n == 0) text("None", 14); }
    }
    private void workshop() {
        if (GameActivity.current != null) { status.setText("Save and exit the game first, then change your mods."); return; }
        Runnable open = () -> startActivity(new Intent(this, WorkshopActivity.class)); if (account.saved()) { open.run(); return; }
        boolean[] ok = {false}; run(false, () -> { say("Connecting to Steam…"); try (Steam s = Steam.connect()) { signIn(s, "Cancel"); } ok[0] = true; return "Signed in to Steam."; }, () -> { if (ok[0]) open.run(); });
    }
    /** Saves both ways, then the account's Workshop mods. A problem with one doesn't stop the other. */
    private String sync(boolean playing, boolean mods) throws IOException {
        say("Connecting to Steam…"); java.util.List<String> out = new java.util.ArrayList<>();
        try (Steam s = Steam.connect()) {
            signIn(s, mods ? "Play without syncing" : "Skip");
            if (cloudOn(this)) try { say("Syncing saves…"); String m = cloud(store).sync(new SteamCloud(s, Steam.GAME, device()), playing, this::ask); if (!m.isEmpty()) out.add(m); } catch (IOException e) { part(e, "Saves didn't sync: ", out); }
            if (mods) try { say("Checking your Workshop mods…"); String m = store.mods().sync(new Workshop(s).subscribed(), s.http, this::say); if (!m.isEmpty()) out.add("Workshop: " + m + "."); } catch (IOException e) { part(e, "Mods didn't sync: ", out); }
        }
        return out.isEmpty() ? "Everything is in sync with Steam." : String.join(" ", out);
    }
    private void part(IOException e, String what, java.util.List<String> out) throws IOException { if (Thread.currentThread().isInterrupted()) throw e; store.log("sync " + android.util.Log.getStackTraceString(e)); out.add(what + e.getMessage()); }
    private Cloud.Choice ask(byte[] cloud, byte[] here) throws IOException {
        CompletableFuture<Cloud.Choice> f = new CompletableFuture<>(); AlertDialog[] d = {null};
        runOnUiThread(() -> { if (isFinishing() || isDestroyed()) { f.complete(Cloud.Choice.LATER); return; }
            d[0] = new AlertDialog.Builder(this).setTitle("Which saves do you want to keep?").setMessage("Steam Cloud and this device have different saves.\n\nSteam Cloud:\n" + describe(cloud) + "\n\nThis device:\n" + describe(here) + "\n\nThe one you pick replaces the other. A copy of the replaced saves goes into Back up saves.")
                .setPositiveButton("Steam Cloud", (x, w) -> f.complete(Cloud.Choice.CLOUD)).setNegativeButton("This device", (x, w) -> f.complete(Cloud.Choice.DEVICE)).setNeutralButton("Later", (x, w) -> f.complete(Cloud.Choice.LATER)).setCancelable(false).show(); });
        try { return f.get(); } catch (InterruptedException e) { Thread.currentThread().interrupt(); runOnUiThread(() -> { if (d[0] != null && !isDestroyed()) d[0].dismiss(); }); throw new InterruptedIOException("Cancelled"); } catch (ExecutionException e) { throw new IOException(e); }
    }
    /** Lists the saves in a "general" file: company, then when it was saved. */
    static String describe(byte[] general) {
        StringBuilder b = new StringBuilder();
        if (general != null) try {
            org.json.JSONObject g = new org.json.JSONObject(new String(general, java.nio.charset.StandardCharsets.UTF_8));
            for (String k : new String[]{"auto", "1", "2", "3", "4", "5"}) { String v = g.optString(k); if (!v.startsWith("{")) continue; org.json.JSONObject o = new org.json.JSONObject(v); String n = o.optString("companyName", o.optString("name")), t = o.optString("saveTime", o.optString("date"));
                try { t = java.time.format.DateTimeFormatter.ofLocalizedDateTime(java.time.format.FormatStyle.MEDIUM, java.time.format.FormatStyle.SHORT).format(java.time.Instant.parse(t).atZone(java.time.ZoneId.systemDefault())); } catch (java.time.DateTimeException e) { /* show it as it is */ }
                b.append(b.length() == 0 ? "" : "\n").append("• ").append(k.equals("auto") ? "Autosave" : "Slot " + k).append(": ").append(n.isEmpty() ? "unnamed" : n).append(t.isEmpty() ? "" : ", " + t); }
        } catch (org.json.JSONException e) { return "(couldn't read the list of saves)"; }
        return b.length() == 0 ? "(no saves listed)" : b.toString();
    }
    private void say(String t) { runOnUiThread(() -> status.setText(t)); }
    private void showQr(String url) {
        if (!busy) return;
        list.removeAllViews(); text("Sign in to Steam", 26);
        text("On your phone, open the Steam app, tap Steam Guard, then scan this code. Tycoon Runner never sees your password.", 15);
        ImageView v = new ImageView(this); v.setImageBitmap(qr(url)); v.setContentDescription("Steam sign-in code"); list.addView(v, new LinearLayout.LayoutParams(dp(240), dp(240)));
        live("Approve in the Steam app on this device", () -> { try { startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(url)).setPackage("com.valvesoftware.android.steam.community")); } catch (ActivityNotFoundException e) { status.setText("The Steam app isn't installed on this device."); } });
        cancelButton("Cancel"); status = text("Waiting for approval…", 15);
    }
    private void showProgress(String cancel) { if (!busy) return; list.removeAllViews(); text("Steam", 26); status = text("Connecting to Steam…", 15); cancelButton(cancel); }
    private void cancelButton(String t) { live(t, () -> { if (worker != null) worker.interrupt(); status.setText("Stopping…"); }); }
    /** A button that works while a job is running. */
    private void live(String t, Runnable r) { Button b = new Button(this); b.setText(t); b.setAllCaps(false); b.setOnClickListener(v -> r.run()); list.addView(b); }
    private static Bitmap qr(String url) {
        try {
            com.google.zxing.common.BitMatrix m = new com.google.zxing.qrcode.QRCodeWriter().encode(url, com.google.zxing.BarcodeFormat.QR_CODE, 480, 480); Bitmap b = Bitmap.createBitmap(480, 480, Bitmap.Config.RGB_565);
            for (int y = 0; y < 480; y++) for (int x = 0; x < 480; x++) b.setPixel(x, y, m.get(x, y) ? Color.BLACK : Color.WHITE); return b;
        } catch (com.google.zxing.WriterException e) { throw new IllegalStateException(e); }
    }
    private void update() {
        if (GameActivity.current != null) { status.setText("Save and exit the game first, then update."); return; }
        Updater.Release r = update;
        run(false, () -> { Updater.install(this, Updater.download(this, r, t -> runOnUiThread(() -> status.setText(t)))); return "Android will ask you to confirm the update."; });
    }
    private void run(boolean stopGame, Job j) { run(stopGame, j, null); }
    private void run(boolean stopGame, Job j, Runnable after) {
        if (stopGame && GameActivity.current != null) GameActivity.current.finishAndRemoveTask(); // it would write old data back
        busy = true; status.setText("Working…"); getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        worker = new Thread(() -> {
            String m; try { m = j.run(); } catch (Exception e) { if (Thread.currentThread().isInterrupted()) m = "Stopped."; else { store.log("job failed " + android.util.Log.getStackTraceString(e)); m = "Didn't work: " + e.getMessage(); } }
            String msg = m; runOnUiThread(() -> { busy = false; if (isDestroyed()) return; getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON); draw(); status.setText(msg); if (after != null) after.run(); });
        }); worker.start();
    }
}
