package app.tycoonrunner;

import android.app.*;
import android.content.*;
import android.hardware.display.DisplayManager;
import android.net.Uri;
import android.os.*;
import android.view.*;
import android.widget.*;

/** Start screen: import the game, mods and saves, then choose which screen to play on. */
public class MainActivity extends Activity implements DisplayManager.DisplayListener {
    static final int ZIP = 1, FOLDER = 2, MOD = 3, SAVES_IN = 4, SAVES_OUT = 5, LOG = 6;
    interface Job { String run() throws Exception; }
    private Store store; private LinearLayout list; private TextView status; private boolean busy; private Updater.Release update;

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b); store = new Store(this);
        ScrollView s = new ScrollView(this); s.setFitsSystemWindows(true);
        list = new LinearLayout(this); list.setOrientation(LinearLayout.VERTICAL); int d = dp(20); list.setPadding(d, d, d, d); s.addView(list); setContentView(s); draw();
        new Thread(() -> { try { Updater.Release r = Updater.check(this); if (r != null) runOnUiThread(() -> { update = r; if (!isDestroyed()) draw(); }); } catch (Exception e) { store.log("update check: " + e); } }).start(); // offline is fine, just skip it
        getSystemService(DisplayManager.class).registerDisplayListener(this, null);
    }
    @Override protected void onDestroy() { getSystemService(DisplayManager.class).unregisterDisplayListener(this); super.onDestroy(); }
    @Override public void onDisplayAdded(int i) { draw(); }
    @Override public void onDisplayRemoved(int i) { draw(); }
    @Override public void onDisplayChanged(int i) { }
    private int dp(int v) { return (int) (v * getResources().getDisplayMetrics().density); }

    private void draw() {
        if (busy) return;
        list.removeAllViews(); boolean ready = store.ready();
        text("Tycoon Runner", 26);
        status = text(ready ? "Game installed." : "Copy your PC Game Dev Tycoon folder (or a zip of it) to this device, then pick it here.", 15);
        if (update != null) button("Update to " + update.version, this::update);
        if (ready) {
            Display[] ds = getSystemService(DisplayManager.class).getDisplays();
            if (ds.length < 2) button("Play", () -> play(Display.DEFAULT_DISPLAY));
            else for (Display x : ds) { Display.Mode m = x.getMode(); int w = Math.max(m.getPhysicalWidth(), m.getPhysicalHeight()), h = Math.min(m.getPhysicalWidth(), m.getPhysicalHeight());
                button("Play on " + (x.getDisplayId() == Display.DEFAULT_DISPLAY ? "main screen" : "second screen") + " (" + w + "×" + h + ")", () -> play(x.getDisplayId())); }
            button("Add a mod (zip)", () -> open(MOD));
            button("Import saves (PC .localstorage file or backup)", () -> open(SAVES_IN));
            button("Back up saves", () -> { Intent i = new Intent(Intent.ACTION_CREATE_DOCUMENT).setType("application/zip").addCategory(Intent.CATEGORY_OPENABLE).putExtra(Intent.EXTRA_TITLE, "tycoon-saves.zip"); pick(i, SAVES_OUT); });
        }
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

    private void play(int display) {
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
    private void update() {
        if (GameActivity.current != null) { status.setText("Save and exit the game first, then update."); return; }
        Updater.Release r = update;
        run(false, () -> { Updater.install(this, Updater.download(this, r, t -> runOnUiThread(() -> status.setText(t)))); return "Android will ask you to confirm the update."; });
    }
    private void run(boolean stopGame, Job j) {
        if (stopGame && GameActivity.current != null) GameActivity.current.finishAndRemoveTask(); // it would write old data back
        busy = true; status.setText("Working…"); getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        new Thread(() -> {
            String m; try { m = j.run(); } catch (Exception e) { store.log("job failed " + android.util.Log.getStackTraceString(e)); m = "Didn't work: " + e.getMessage(); }
            String msg = m; runOnUiThread(() -> { busy = false; if (isDestroyed()) return; getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON); draw(); status.setText(msg); });
        }).start();
    }
}
