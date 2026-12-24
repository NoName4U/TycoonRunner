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

/** Start screen, settings and achievements. While the game is on one screen, this shows its Steam status on the other. */
public class MainActivity extends Screen implements DisplayManager.DisplayListener {
    static final int ZIP = 1, FOLDER = 2, MOD = 3, SAVES_IN = 4, SAVES_OUT = 5, LOG = 6;
    private static final int HOME = 0, SETTINGS = 1, ACHIEVEMENTS = 2, CONTROLS = 3, ABOUT = 4, BACKUPS = 5;
    interface Job { String run() throws Exception; }
    private Store store; private LinearLayout list; private ScrollView scroll; private TextView status; private boolean busy; private Updater.Release update; private SteamAccount account; private Thread worker; private SharedPreferences settings;
    private int page = HOME, drawn = -1; private Achievements.State achieved; private final Handler ui = new Handler(Looper.getMainLooper());
    private final View[] dots = new View[5]; private final TextView[] says = new TextView[5]; private boolean gameWasOn, pending; // the Steam panel
    private FrameLayout root; private Info info; private boolean started, infoBroke; static int cameFrom = -1; // the display this screen left to make room for the game

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b); store = new Store(this); account = new SteamAccount(this); settings = getSharedPreferences("settings", MODE_PRIVATE);
        scroll = new ScrollView(this); scroll.setFitsSystemWindows(true); scroll.setClipToPadding(false);
        list = column(); list.setPadding(dp(28), dp(20), dp(28), dp(20)); scroll.addView(list); root = new FrameLayout(this); root.addView(scroll); setContentView(root); draw();
        new Thread(() -> { try { Updater.Release r = Updater.check(this); if (r != null) runOnUiThread(() -> { update = r; if (!isDestroyed()) draw(); }); } catch (Exception e) { store.log("update check: " + e); } }).start(); // offline is fine, just skip it
        getSystemService(DisplayManager.class).registerDisplayListener(this, null);
    }
    @Override protected void onDestroy() { getSystemService(DisplayManager.class).unregisterDisplayListener(this); hideInfo(); super.onDestroy(); }
    @Override protected void onStart() { super.onStart(); started = true; shown = this; showInfo(); tick.run(); moved(); }
    @Override protected void onStop() { super.onStop(); started = false; if (shown == this) shown = null; moved(); hideInfo(); ui.removeCallbacks(tick); }
    @Override protected void onResume() { super.onResume(); upload(); }
    @Override public void onConfigurationChanged(android.content.res.Configuration c) { super.onConfigurationChanged(c); draw(); }
    @Override public void onBackPressed() { if (keyboard != null) { GameActivity.current.onBackPressed(); return; } if (info != null) return; if (busy || page == HOME) super.onBackPressed(); else go(page == CONTROLS || page == ABOUT || page == BACKUPS ? SETTINGS : HOME); }
    @Override public void onDisplayAdded(int i) { draw(); }
    @Override public void onDisplayRemoved(int i) { draw(); }
    @Override public void onDisplayChanged(int i) { }

    /** Leaving the game brings this screen up when there are saves to upload. Waits while the game is still being played on the other screen. */
    private void upload() {
        if (busy || !store.ready() || !account.saved() || !cloudOn(this) || !online() || playing() && !GameActivity.current.leaving) return;
        new Thread(() -> { if (cloud(store).pending()) runOnUiThread(() -> { if (busy || isDestroyed()) return; run(false, () -> sync(GameActivity.current != null, false)); showProgress("Skip"); }); }).start();
    }
    private static boolean playing() { GameActivity g = GameActivity.current; return g != null && g.onScreen; }
    /** Keeps the Steam panel current, and notices when the game on the other screen starts or ends. */
    private final Runnable tick = new Runnable() { @Override public void run() {
        ui.removeCallbacks(this); ui.postDelayed(this, 2000); if (busy) return;
        if (!playing()) infoBroke = false; if (playing() != gameWasOn) { draw(); if (!gameWasOn) upload(); } else if (page == HOME) { showInfo(); refresh(); }
        if (page == HOME && account.saved()) new Thread(() -> { boolean p = cloud(store).pending(); runOnUiThread(() -> pending = p); }).start();
    } };

    // ---- game info on the free screen ----
    static boolean infoWanted(Context c) { return c.getSharedPreferences("settings", MODE_PRIVATE).getBoolean("other", false); }
    private boolean twoScreens() { return displays().size() > 1; }
    /** Covers the start screen with the game's panels while the game is on another screen. */
    private void showInfo() {
        if (!started || busy || infoBroke || page != HOME || !playing() || !infoWanted(this) || GameActivity.current.getWindowManager().getDefaultDisplay().getDisplayId() == getWindowManager().getDefaultDisplay().getDisplayId()) { hideInfo(); return; }
        if (info == null) { info = new Info(this, store); root.addView(info, 1, new FrameLayout.LayoutParams(-1, -1)); scroll.setVisibility(View.GONE); fullScreen(true); }
        Info.on = true; refresh();
    }
    private void hideInfo() { if (info == null) return; root.removeView(info); info.close(); info = null; scroll.setVisibility(View.VISIBLE); fullScreen(keyboard != null); }
    void infoGone() { store.log("info screen stopped"); infoBroke = true; hideInfo(); }
    private void fullScreen(boolean on) { getWindow().getDecorView().setSystemUiVisibility(on ? View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY | View.SYSTEM_UI_FLAG_FULLSCREEN | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION | View.SYSTEM_UI_FLAG_LAYOUT_STABLE | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION : 0); }
    @Override public void onWindowFocusChanged(boolean f) { super.onWindowFocusChanged(f); if (f && (info != null || keyboard != null)) fullScreen(true); }
    void openFromInfo(String to) { if (busy) return; if (to.equals("settings")) go(SETTINGS); else if (to.equals("achievements")) achievements(false); }
    // ---- keyboard for the game ----
    private static MainActivity shown; private Keyboard keyboard;
    static boolean ownKeyboard(Context c) { return c.getSharedPreferences("settings", MODE_PRIVATE).getBoolean("keyboard", true); }
    /** This screen, if it is showing on the lower of two displays while the game is on the other. */
    static MainActivity below(GameActivity g) {
        MainActivity m = shown; if (m == null || m.isDestroyed()) return null; Display mine = m.getWindowManager().getDefaultDisplay(); if (mine.getDisplayId() == g.getWindowManager().getDefaultDisplay().getDisplayId()) return null;
        return (duo(m.displays()) ? size(mine) == 960 : mine.getDisplayId() != Display.DEFAULT_DISPLAY) ? m : null;
    }
    /** Shows the keyboard over everything here, or takes it away. */
    void keyboard(Keyboard k) { if (keyboard != null) root.removeView(keyboard); keyboard = k; if (k != null) root.addView(k, new FrameLayout.LayoutParams(-1, -1)); fullScreen(k != null || info != null); }
    private static void moved() { GameActivity g = GameActivity.current; if (g != null) g.placeKeyboard(); }
    /** Touching this screen makes Android send it the controller, so pass that on: the controller always plays the game. */
    @Override public boolean dispatchKeyEvent(KeyEvent e) {
        boolean pad = KeyEvent.isGamepadButton(e.getKeyCode()) || (e.isFromSource(InputDevice.SOURCE_GAMEPAD) || e.isFromSource(InputDevice.SOURCE_JOYSTICK)) && e.getKeyCode() >= KeyEvent.KEYCODE_DPAD_UP && e.getKeyCode() <= KeyEvent.KEYCODE_DPAD_RIGHT;
        return (info != null || keyboard != null) && playing() && pad ? GameActivity.current.dispatchKeyEvent(e) : super.dispatchKeyEvent(e);
    }
    @Override public boolean dispatchGenericMotionEvent(MotionEvent e) { return (info != null || keyboard != null) && playing() && e.isFromSource(InputDevice.SOURCE_JOYSTICK) ? GameActivity.current.dispatchGenericMotionEvent(e) : super.dispatchGenericMotionEvent(e); }

    /** Nothing else can start while a job is running. */
    @Override LinearLayout tile(String t, String note, boolean main, Runnable r) { return super.tile(t, note, main, () -> { if (!busy) r.run(); }); }
    private void go(int to) { page = to; draw(); tell(""); scroll.scrollTo(0, 0); }
    private void tell(String t) { status.setText(t); status.setVisibility(t.isEmpty() ? View.GONE : View.VISIBLE); }
    private boolean roomy() { return getResources().getConfiguration().screenWidthDp >= 660; }
    /** Two columns when there's room, otherwise one after the other. */
    private LinearLayout[] columns(float left, float right) {
        LinearLayout a = column(), b = column(); if (!roomy()) { list.addView(a, wide()); list.addView(b, gap(16)); return new LinearLayout[]{a, b}; }
        LinearLayout l = new LinearLayout(this); LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(0, -2, right); p.leftMargin = dp(28); l.addView(a, new LinearLayout.LayoutParams(0, -2, left)); l.addView(b, p); list.addView(l, wide()); return new LinearLayout[]{a, b};
    }
    private void draw() {
        if (busy) return;
        View f = list.findFocus(); Object at = f == null ? null : f.getTag(); int y = drawn == page ? scroll.getScrollY() : 0; CharSequence said = status != null && drawn == page ? status.getText() : "";
        list.removeAllViews(); java.util.Arrays.fill(says, null); gameWasOn = playing(); if (page == ACHIEVEMENTS && achieved == null) page = HOME;
        switch (page) { case SETTINGS: header("Settings"); settings(); break; case ACHIEVEMENTS: header(achieved.unlocked() + " of " + achieved.items.size() + " achievements"); achievements(); break; case BACKUPS: header("Automatic backups"); backups(); break; case CONTROLS: header("Controls"); controls(); break; case ABOUT: header("About and credits"); about(); break; default: home(); }
        drawn = page; showInfo(); tell(said.toString()); scroll.post(() -> scroll.scrollTo(0, y)); View v = at == null ? null : list.findViewWithTag(at); if (v == null) v = list.findViewWithTag("first"); if (v != null) v.requestFocus();
    }
    private void header(String t) {
        LinearLayout l = line(); Button b = button("Back", () -> { if (!busy) onBackPressed(); }); b.setTag("first"); l.addView(b); TextView v = bold(t, 22, TEXT); v.setPadding(dp(16), 0, 0, 0); l.addView(v); list.addView(l, wide()); message();
    }
    private void message() { status = text("", 15, TEXT); status.setPadding(0, dp(12), 0, 0); status.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE); list.addView(status, wide()); }

    // ---- start screen ----
    private void home() {
        ImageView logo = new ImageView(this); logo.setImageResource(R.drawable.lockup); logo.setAdjustViewBounds(true); logo.setScaleType(ImageView.ScaleType.FIT_START); logo.setContentDescription("Tycoon Runner"); list.addView(logo, new LinearLayout.LayoutParams(dp(252), dp(58)));
        message(); View s = new View(this); list.addView(s, new LinearLayout.LayoutParams(1, dp(16)));
        boolean ready = store.ready(), on = playing();
        if (on) { panel(list, "Playing" + screenName(GameActivity.current.getWindowManager().getDefaultDisplay(), " on the ")); LinearLayout l = roomy() ? new LinearLayout(this) : column(); list.addView(l, gap(14));
            for (LinearLayout t : new LinearLayout[]{tile("Achievements", total(), false, () -> achievements(false)), tile("Settings", "", false, () -> go(SETTINGS))}) { LinearLayout.LayoutParams p = roomy() ? new LinearLayout.LayoutParams(0, -2, 1) : wide(); if (l.getChildCount() > 0) { if (roomy()) p.leftMargin = dp(12); else p.topMargin = dp(10); } l.addView(t, p); } return; }
        LinearLayout[] c = columns(1.3f, 1); LinearLayout a = c[0];
        if (update != null) add(a, tile("Update to " + update.version, "", false, this::update));
        if (ready) {
            java.util.List<Display> ds = displays(); String verb = GameActivity.current != null ? "Back to the game" : "Play";
            for (Display d : ds) { boolean first = a.findViewWithTag("first") == null; LinearLayout t = tile(first ? verb : verb + screenName(d, " on the "), first && ds.size() > 1 ? capital(screenName(d, "")) : "", first, () -> play(d.getDisplayId())); if (first) t.setTag("first"); add(a, t); }
            int n = store.mods().count(); add(a, tile("Workshop mods", n == 0 ? "" : n + " installed", false, this::workshop)); add(a, tile("Achievements", total(), false, () -> achievements(false)));
        } else { add(a, text("Download Game Dev Tycoon with the Steam account that owns it, or import a copy of your PC game folder.", 15, TEXT)); LinearLayout t = tile("Download from Steam", "", true, this::steam); t.setTag("first"); add(a, t); add(a, tile("Import a zip", "", false, () -> open(ZIP))); add(a, tile("Import a folder", "", false, this::folder)); }
        add(a, tile("Settings", "", false, () -> go(SETTINGS))); panel(c[1], "Steam");
    }
    private void add(LinearLayout to, View v) { to.addView(v, gap(to.getChildCount() == 0 ? 0 : 10)); }
    private String total() { int all = settings.getInt("ach_all", 0); return all == 0 ? "" : settings.getInt("ach_have", 0) + " of " + all; }
    private static String capital(String s) { return s.isEmpty() ? s : Character.toUpperCase(s.charAt(0)) + s.substring(1); }
    private java.util.List<Display> displays() {
        java.util.List<Display> l = new java.util.ArrayList<>(java.util.Arrays.asList(getSystemService(DisplayManager.class).getDisplays())); if (duo(l) && size(l.get(0)) == 960) java.util.Collections.reverse(l); return l;
    }
    private static int size(Display d) { return Math.min(d.getMode().getPhysicalWidth(), d.getMode().getPhysicalHeight()); }
    /** The Retroid Pocket Duo: 1920x1080 above 1280x960. */
    private static boolean duo(java.util.List<Display> l) { return l.size() == 2 && Math.min(size(l.get(0)), size(l.get(1))) == 960 && Math.max(size(l.get(0)), size(l.get(1))) == 1080; }
    /** Such as " on the top screen". Empty if there is only one. */
    private String screenName(Display d, String before) { java.util.List<Display> l = displays(); return l.size() < 2 ? "" : before + (duo(l) ? size(d) == 1080 ? "top" : "bottom" : d.getDisplayId() == Display.DEFAULT_DISPLAY ? "main" : l.size() == 2 ? "second" : size(d) + "p") + " screen"; }

    // ---- Steam panel ----
    private void panel(LinearLayout to, String title) {
        LinearLayout c = card(); TextView h = bold(title, 16, TEXT); h.setPadding(0, 0, 0, dp(10)); c.addView(h); to.addView(c, wide()); String[] names = {"Account", "Play time", "In-game", "Saves", "Achievements"};
        for (int i = 0; i < names.length; i++) { if (i > 0 && !account.saved()) break; if (i == 0 && playing() && account.saved()) continue; c.addView(rule()); LinearLayout l = line(); l.setPadding(0, dp(9), 0, dp(9)); dots[i] = new View(this); l.addView(dots[i], new LinearLayout.LayoutParams(dp(9), dp(9)));
            TextView n = bold(names[i], 14, TEXT); n.setPadding(dp(11), 0, dp(8), 0); l.addView(n, new LinearLayout.LayoutParams(dp(124), -2)); says[i] = text("", 14, 0xFFD8CDBF); l.addView(says[i], new LinearLayout.LayoutParams(0, -2, 1)); c.addView(l, wide()); }
        refresh();
    }
    private void line(int i, int color, String t) { if (says[i] == null || t.contentEquals(says[i].getText())) return; dot(dots[i], color); says[i].setText(t); }
    private void refresh() {
        boolean on = playing(), hours = hoursOn(this); GameActivity g = GameActivity.current; PlayTime t = on ? g.time : null; int state = t == null ? PlayTime.CONNECTING : t.state;
        line(0, account.saved() ? GREEN : 0, account.saved() ? "Signed in" : "Not signed in"); long last = settings.getLong("last_play", 0), at = settings.getLong("synced_at", 0);
        if (!hours) line(1, 0, "Off"); else if (!on) line(1, GREEN, last > 0 ? capital(time(last)) + " sent last time" : "Counts when you play");
        else if (state == PlayTime.COUNTING) line(1, GREEN, "Counting now, " + time(t.seconds()) + " so far"); else if (state == PlayTime.ELSEWHERE) line(1, ORANGE, "Paused, playing on another device"); else line(1, ORANGE, state == PlayTime.STOPPED ? "Couldn't sign in to Steam" : "Connecting to Steam…");
        if (!hours || !visibleOn(this)) line(2, 0, "Off"); else if (!on) line(2, GREEN, "Shown when you play"); else if (state == PlayTime.COUNTING && t.shown.endsWith("game " + Steam.GAME) && !t.shown.startsWith("Offline")) line(2, GREEN, "Friends can see you're playing"); else line(2, ORANGE, "Not confirmed by Steam yet");
        if (!cloudOn(this)) line(3, 0, "Sync is off"); else if (on) line(3, ORANGE, "Will sync when you exit"); else if (pending) line(3, ORANGE, "Changes not uploaded yet"); else line(3, at == 0 ? 0 : GREEN, at == 0 ? "Not synced yet" : "Synced " + ago(System.currentTimeMillis() - at));
        int wait = g == null ? 0 : g.session.waiting(), got = g == null ? 0 : g.session.unlocked(); if (info != null) { if (!account.saved()) info.steam(ORANGE, ""); else if (wait > 0) info.steam(ORANGE, wait + (wait == 1 ? " achievement" : " achievements") + " waiting to send"); else if (!hours) info.steam(0x8A9398, "Play time is off"); else if (state == PlayTime.COUNTING) info.steam(0x57D68D, "Steam is counting, " + time(t.seconds()) + " so far"); else info.steam(ORANGE, state == PlayTime.ELSEWHERE ? "Steam paused, playing on another device" : state == PlayTime.STOPPED ? "Couldn't sign in to Steam" : "Connecting to Steam…"); }
        line(4, wait > 0 ? ORANGE : GREEN, wait > 0 ? wait + " waiting to send" : on && got > 0 ? got + " unlocked this session" : "Sent as you earn them");
    }
    static String time(long s) { long m = s / 60; return m < 1 ? "under a minute" : m < 60 ? m + " min" : m / 60 + " h " + m % 60 + " min"; }
    static String ago(long ms) { long m = ms / 60000; return m < 1 ? "just now" : m < 60 ? m + " min ago" : m < 1440 ? m / 60 + " h ago" : m < 2880 ? "yesterday" : m / 1440 + " days ago"; }

    // ---- settings ----
    private void settings() {
        LinearLayout[] c = columns(1, 1); LinearLayout a = c[0], b = c[1]; boolean ready = store.ready();
        group(a, "Steam");
        if (account.saved()) {
            item(a, "Sync saves with Steam Cloud", "", cloudOn(this), () -> flip("cloud", cloudOn(this), "Saves will sync when you press Play and when you exit the game.", "Saves will stay on this device."));
            item(a, "Count play time", "", hoursOn(this), () -> flip("hours", hoursOn(this), "Steam will count your time while you play here.", "Steam won't be told when you play here."));
            if (hoursOn(this)) item(a, "Show me as in-game", "Friends will see you come online", visibleOn(this), () -> flip("visible", visibleOn(this), "Friends will see you online and in the game while you play here. Messages they send won't appear in this app. If you use Invisible on your PC, leave this off.", "This app won't show you as online. Your hours still count."));
            if (ready) item(a, "Test achievement unlocking", "Doesn't earn or change anything", null, () -> achievements(true));
            item(a, "Sign out", "", null, () -> { account.forget(); settings.edit().remove("ach_have").remove("ach_all").remove("synced_at").remove("last_play").apply(); achieved = null; draw(); tell("Signed out. To also remove this device from your account, open Steam Guard in the Steam app and check Authorized Devices."); });
        } else item(a, "Sign in", "For saves, mods, play time and achievements", null, () -> run(false, () -> { say("Connecting to Steam…"); try (Steam s = Steam.connect()) { signIn(s, "Cancel"); } return "Signed in to Steam."; }));
        if (ready) { group(a, "Saves"); item(a, "Back up saves", "", null, () -> pick(new Intent(Intent.ACTION_CREATE_DOCUMENT).setType("application/zip").addCategory(Intent.CATEGORY_OPENABLE).putExtra(Intent.EXTRA_TITLE, "tycoon-saves.zip"), SAVES_OUT)); item(a, "Import saves", "A backup, or your PC's .localstorage file", null, () -> open(SAVES_IN)); item(a, "Automatic backups", held(store.backups()), null, () -> go(BACKUPS)); }
        group(b, "Game"); if (ready && twoScreens()) item(b, "Game info on the other screen", "Sales and labs move off the game screen", infoWanted(this), () -> flip("other", infoWanted(this), "While you play, sales and labs show on the screen the game isn't using.", "Sales and labs stay on the game screen.")); if (ready) item(b, "Tycoon Runner keyboard", "Works with touch and the controller", ownKeyboard(this), () -> flip("keyboard", ownKeyboard(this), "Text boxes in the game open Tycoon Runner's keyboard.", "Text boxes in the game open Android's keyboard.")); if (ready) item(b, "Show frame rate", "", fpsOn(this), () -> flip("fps", fpsOn(this), "The frame rate shows in the corner of the game.", "The frame rate is hidden.")); item(b, ready ? "Update game from Steam" : "Download from Steam", "", null, this::steam); item(b, "Import game from a zip", "", null, () -> open(ZIP)); item(b, "Import game from a folder", "", null, this::folder); if (ready) item(b, "Add a mod from a zip", "", null, () -> open(MOD));
        group(b, "App"); if (update != null) item(b, "Update to " + update.version, "", null, this::update); else { LinearLayout l = row("Check for updates", "", null, "You have " + Updater.current(this), () -> { if (!busy) run(false, () -> { update = Updater.check(this); return update == null ? "You have the latest version." : "Version " + update.version + " is available."; }); }); b.addView(l, wide()); b.addView(rule()); }
        item(b, "Controls", "", null, () -> go(CONTROLS)); item(b, "Save diagnostic log", "", null, () -> pick(new Intent(Intent.ACTION_CREATE_DOCUMENT).setType("text/plain").addCategory(Intent.CATEGORY_OPENABLE).putExtra(Intent.EXTRA_TITLE, "tycoon-log.txt"), LOG)); item(b, "About and credits", "", null, () -> go(ABOUT));
    }
    private void group(LinearLayout to, String t) { TextView v = bold(t, 14, ORANGE); v.setPadding(dp(10), dp(16), 0, dp(4)); to.addView(v); }
    private void item(LinearLayout to, String t, String note, Boolean on, Runnable r) { to.addView(row(t, note, on, "", () -> { if (!busy) r.run(); }), wide()); to.addView(rule()); }
    private void flip(String key, boolean was, String on, String off) { settings.edit().putBoolean(key, !was).apply(); if (key.equals("keyboard") && GameActivity.current != null) GameActivity.current.chooseKeyboard(); if (key.equals("fps") && GameActivity.current != null) GameActivity.current.showFps(); draw(); tell((was ? off : on) + (playing() && !key.equals("cloud") && !key.equals("other") && !key.equals("keyboard") && !key.equals("fps") ? " This starts the next time you open the game." : "")); }

    private void achievements() {
        ProgressBar p = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal); p.setMax(achieved.items.size()); p.setProgress(achieved.unlocked()); p.setProgressTintList(android.content.res.ColorStateList.valueOf(GREEN)); p.setProgressBackgroundTintList(android.content.res.ColorStateList.valueOf(0xFFBFB2A3)); p.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO); list.addView(p, gap(8));
        LinearLayout[] c = columns(1, 1);
        for (int k = 0; k < 2; k++) { boolean done = k == 1; group(c[k], done ? "Unlocked" : "Still to get"); int n = 0;
            for (Achievements.Item i : achieved.items.values()) if (i.unlocked == done) { n++; entry(c[k], i.hidden && !done ? "Hidden achievement" : i.title, i.hidden && !done ? "Steam keeps this one secret" : i.about); } if (n == 0) entry(c[k], done ? "None yet" : "Nothing left. You have them all!", ""); }
    }
    /** Can be selected, so the controller can scroll through a long list. */
    private void entry(LinearLayout to, String t, String about) { LinearLayout l = row(t, about, null, "", () -> { }); l.setClickable(false); to.addView(l, wide()); to.addView(rule()); }
    private String size(long n) { return android.text.format.Formatter.formatShortFileSize(this, n); }
    private String held(Backups b) { int n = b.list().size(); return n == 0 ? "None yet" : n + (n == 1 ? " backup, " : " backups, ") + size(b.size()); }
    private void backups() {
        Backups b = store.backups(); TextView t = text("Your saves are copied when you open the game, if they've changed. The last " + Backups.KEEP + " copies are kept, up to " + (Backups.ROOM >> 20) + " MB in all. Uninstalling the app deletes them; use Back up saves to keep a copy elsewhere.", 15, TEXT); t.setPadding(dp(10), dp(8), dp(10), dp(8)); list.addView(t, wide());
        group(list, held(b)); for (java.io.File f : b.list()) { String when = java.time.format.DateTimeFormatter.ofLocalizedDateTime(java.time.format.FormatStyle.MEDIUM, java.time.format.FormatStyle.SHORT).format(java.time.Instant.ofEpochMilli(Backups.time(f)).atZone(java.time.ZoneId.systemDefault())), in = describe(Backups.general(f));
            item(list, when + ", " + size(f.length()), in, null, () -> new AlertDialog.Builder(this).setTitle("Go back to this backup?").setMessage(when + "\n" + in + "\n\nIt replaces all your current saves, which are backed up first." + (playing() ? " The game will close, and anything since its last save is lost." : "") + (cloudOn(this) && account.saved() ? " Steam Cloud gets these saves the next time it syncs." : ""))
                .setPositiveButton("Restore", (x, w) -> run(true, () -> { store.backups().restore(f, System.currentTimeMillis()); return "Saves restored. The ones you had are in the newest backup."; })).setNegativeButton("Cancel", null).show()); }
    }
    private void controls() { group(list, "In the game"); String[] c = {"Left stick", "Moves the pointer", "D-pad", "Jumps between buttons", "A", "Clicks. Hold it to drag", "B", "Goes back", "Start", "Opens the menu", "Right stick", "Scrolls", "L1 and R1", "Change room"}; for (int i = 0; i < c.length; i += 2) entry(list, c[i], c[i + 1]);
        group(list, "On the keyboard"); String[] k = {"Left stick or D-pad", "Chooses a key", "A", "Types it", "B", "Deletes", "X", "Space", "Y", "Capitals. Press twice to keep them on", "L1 and R1", "Move through the text", "Start", "Done"}; for (int i = 0; i < k.length; i += 2) entry(list, k[i], k[i + 1]); }
    private void about() {
        entry(list, "Tycoon Runner " + Updater.current(this), "Runs your own copy of Game Dev Tycoon from Steam. Free software under the GPL-3.0."); entry(list, "Unofficial", "Not affiliated with or endorsed by Greenheart Games or Valve. Game Dev Tycoon is a trademark of Greenheart Games.");
        entry(list, "Icon", "The Android robot is reproduced or modified from work created and shared by Google and used according to terms described in the Creative Commons 3.0 Attribution License.");
        entry(list, "Made with", "JavaSteam and Bouncy Castle (MIT), OkHttp, Kotlin, ZXing and Apache Commons Lang (Apache 2.0), Protocol Buffers and zstd-jni (BSD), XZ for Java (0BSD).");
    }
    private void folder() { pick(new Intent(Intent.ACTION_OPEN_DOCUMENT_TREE), FOLDER); }
    private void open(int code) { pick(new Intent(Intent.ACTION_OPEN_DOCUMENT).setType("*/*").addCategory(Intent.CATEGORY_OPENABLE), code); }
    private void pick(Intent i, int code) { try { startActivityForResult(i, code); } catch (ActivityNotFoundException e) { tell("This device has no file picker."); } }

    /** Syncs with Steam first when it can. Playing never depends on it. */
    private void play(int display) {
        if (GameActivity.current != null || !account.saved() || !online()) { launch(display); return; }
        run(false, () -> { try { return sync(false, true); } catch (Exception e) { store.log("sync " + android.util.Log.getStackTraceString(e)); return Thread.currentThread().isInterrupted() ? "Playing without syncing." : "Couldn't sync with Steam: " + e.getMessage(); } }, () -> launch(display));
        showProgress("Play without syncing");
    }
    /** The game would cover this screen if both were on the same display, so move to the free one. GameActivity.quit brings it back. */
    private void makeRoom(int display) {
        if (GameActivity.current == null) cameFrom = -1; // left over from a game that was swiped away
        if (getWindowManager().getDefaultDisplay().getDisplayId() != display) return;
        for (Display d : displays()) if (d.getDisplayId() != display && d.getState() != Display.STATE_OFF) {
            try { open(this, d.getDisplayId()); cameFrom = display; store.log("start screen moved to display " + d.getDisplayId()); return; }
            catch (RuntimeException e) { store.log("start screen can't move to display " + d.getDisplayId() + ": " + e); }
        }
    }
    /** Shows this screen, on the given display unless that is -1. */
    static void open(Context c, int display) {
        ActivityOptions o = ActivityOptions.makeBasic(); if (display >= 0) o.setLaunchDisplayId(display);
        c.startActivity(new Intent(c, MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK), o.toBundle());
    }
    private void launch(int display) {
        makeRoom(display);
        Intent i = new Intent(this, GameActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        try { startActivity(i, ActivityOptions.makeBasic().setLaunchDisplayId(display).toBundle()); }
        catch (RuntimeException e) { tell("Android refused to open the game on that screen (" + e.getMessage() + "). Try the other one."); }
    }

    @Override protected void onActivityResult(int code, int result, Intent data) {
        Uri u = result == RESULT_OK && data != null ? data.getData() : null; if (u == null) return;
        Store.Progress p = t -> runOnUiThread(() -> tell(t));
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
    static boolean fpsOn(Context c) { return c.getSharedPreferences("settings", MODE_PRIVATE).getBoolean("fps", false); }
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
        run(false, () -> { say("Connecting to Steam…"); try (Steam s = Steam.connect()) { signIn(s, "Cancel"); say("Reading your achievements…"); Achievements a = new Achievements(s); got[0] = test ? a.rehearse() : a.read(); remember(this, got[0]); }
            return test ? "The test passed: Steam accepted your achievements and nothing changed. New ones should unlock while you play." : ""; }, () -> { if (got[0] == null) return; String said = status.getText().toString(); achieved = got[0]; go(ACHIEVEMENTS); tell(said); });
    }
    /** So the start screen can show the total without asking Steam. */
    static void remember(Context c, Achievements.State a) { c.getSharedPreferences("settings", MODE_PRIVATE).edit().putInt("ach_have", a.unlocked()).putInt("ach_all", a.items.size()).apply(); }
    private void workshop() {
        if (GameActivity.current != null) { tell("Save and exit the game first, then change your mods."); return; }
        Runnable open = () -> startActivity(new Intent(this, WorkshopActivity.class)); if (account.saved()) { open.run(); return; }
        boolean[] ok = {false}; run(false, () -> { say("Connecting to Steam…"); try (Steam s = Steam.connect()) { signIn(s, "Cancel"); } ok[0] = true; return "Signed in to Steam."; }, () -> { if (ok[0]) open.run(); });
    }
    /** Saves both ways, then the account's Workshop mods. A problem with one doesn't stop the other. */
    private String sync(boolean playing, boolean mods) throws IOException {
        say("Connecting to Steam…"); java.util.List<String> out = new java.util.ArrayList<>();
        try (Steam s = Steam.connect()) {
            signIn(s, mods ? "Play without syncing" : "Skip");
            if (cloudOn(this)) try { say("Syncing saves…"); Cloud c = cloud(store); String m = c.sync(new SteamCloud(s, Steam.GAME, device()), playing, this::ask); if (!c.later) settings.edit().putLong("synced_at", System.currentTimeMillis()).apply(); if (!m.isEmpty()) out.add(m); } catch (IOException e) { part(e, "Saves didn't sync: ", out); }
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
    private void say(String t) { runOnUiThread(() -> tell(t)); }
    private void showQr(String url) {
        if (!busy) return;
        clear("Sign in to Steam"); LinearLayout[] c = columns(1, 1.2f); ImageView v = new ImageView(this); v.setImageBitmap(qr(url)); v.setContentDescription("Steam sign-in code"); int d = dp(Math.min(260, getResources().getConfiguration().screenHeightDp - 130)); c[0].addView(v, new LinearLayout.LayoutParams(d, d));
        c[1].addView(text("On your phone, open the Steam app, tap Steam Guard, then scan this code. Tycoon Runner never sees your password.", 15, TEXT));
        c[1].addView(button("Approve in the Steam app on this device", () -> { try { startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(url)).setPackage("com.valvesoftware.android.steam.community")); } catch (ActivityNotFoundException e) { tell("The Steam app isn't installed on this device."); } }), gap(16)); c[1].addView(cancel("Cancel"), gap(10)); tell("Waiting for approval…");
    }
    private void showProgress(String cancel) { if (!busy) return; clear("Steam"); tell("Connecting to Steam…"); LinearLayout l = line(); l.addView(cancel(cancel)); list.addView(l, gap(16)); }
    /** An empty page for a running job. */
    private void clear(String title) { list.removeAllViews(); java.util.Arrays.fill(says, null); drawn = -1; list.addView(bold(title, 22, TEXT)); message(); View s = new View(this); list.addView(s, new LinearLayout.LayoutParams(1, dp(12))); }
    private Button cancel(String t) { return button(t, () -> { if (worker != null) worker.interrupt(); tell("Stopping…"); }); }
    private static Bitmap qr(String url) {
        try {
            com.google.zxing.common.BitMatrix m = new com.google.zxing.qrcode.QRCodeWriter().encode(url, com.google.zxing.BarcodeFormat.QR_CODE, 480, 480); Bitmap b = Bitmap.createBitmap(480, 480, Bitmap.Config.RGB_565);
            for (int y = 0; y < 480; y++) for (int x = 0; x < 480; x++) b.setPixel(x, y, m.get(x, y) ? Color.BLACK : Color.WHITE); return b;
        } catch (com.google.zxing.WriterException e) { throw new IllegalStateException(e); }
    }
    private void update() {
        if (GameActivity.current != null) { tell("Save and exit the game first, then update."); return; }
        Updater.Release r = update;
        run(false, () -> { Updater.install(this, Updater.download(this, r, t -> runOnUiThread(() -> tell(t)))); return "Android will ask you to confirm the update."; });
    }
    private void run(boolean stopGame, Job j) { run(stopGame, j, null); }
    private void run(boolean stopGame, Job j, Runnable after) {
        if (stopGame && GameActivity.current != null) GameActivity.current.finishAndRemoveTask(); // it would write old data back
        hideInfo(); busy = true; tell("Working…"); getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        worker = new Thread(() -> {
            String m; try { m = j.run(); } catch (Exception e) { if (Thread.currentThread().isInterrupted()) m = "Stopped."; else { store.log("job failed " + android.util.Log.getStackTraceString(e)); m = "Didn't work: " + e.getMessage(); } }
            String msg = m; runOnUiThread(() -> { busy = false; if (isDestroyed()) return; getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON); draw(); tell(msg); if (info != null && !msg.isEmpty()) Toast.makeText(this, msg, Toast.LENGTH_LONG).show(); if (after != null) after.run(); });
        }); worker.start();
    }
}
