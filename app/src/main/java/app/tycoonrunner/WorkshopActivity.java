package app.tycoonrunner;

import android.app.Activity;
import android.graphics.*;
import android.os.*;
import android.text.InputType;
import android.view.*;
import android.view.inputmethod.*;
import android.widget.*;
import java.io.*;
import java.util.*;
import java.util.concurrent.*;
import okhttp3.*;

/** Browse the game's Steam Workshop. Adding a mod subscribes the Steam account to it, so it reaches the PC too. */
public class WorkshopActivity extends Activity {
    interface Task { void run() throws Exception; }
    private final ExecutorService work = Executors.newSingleThreadExecutor(), images = Executors.newFixedThreadPool(3); private final Handler ui = new Handler(Looper.getMainLooper());
    private final OkHttpClient web = new OkHttpClient(); private final Set<Long> mine = ConcurrentHashMap.newKeySet(); private final Map<Long, Button> buttons = new HashMap<>();
    private Store store; private Mods mods; private Steam steam; private Workshop shop; // steam, shop and mods are only used on the work thread
    private LinearLayout list; private EditText search; private TextView status; private Button more; private int sort = Workshop.POPULAR, page, shown; private String query = "";

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b); store = new Store(this); mods = store.mods(); getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON); getWindow().setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_HIDDEN);
        LinearLayout all = column(); all.setFitsSystemWindows(true); LinearLayout top = column(); top.setPadding(dp(16), dp(8), dp(16), 0); all.addView(top);
        search = new EditText(this); search.setHint("Search Workshop mods"); search.setSingleLine(true); search.setInputType(InputType.TYPE_CLASS_TEXT); search.setImeOptions(EditorInfo.IME_ACTION_SEARCH | EditorInfo.IME_FLAG_NO_EXTRACT_UI);
        search.setOnEditorActionListener((v, a, e) -> { if (e != null && e.getAction() != KeyEvent.ACTION_DOWN) return true; ((InputMethodManager) getSystemService(INPUT_METHOD_SERVICE)).hideSoftInputFromWindow(v.getWindowToken(), 0); show(sort, search.getText().toString().trim()); return true; }); top.addView(search);
        LinearLayout tabs = new LinearLayout(this); top.addView(tabs); tab(tabs, "Popular", Workshop.POPULAR); tab(tabs, "Trending", Workshop.TRENDING); tab(tabs, "New", Workshop.NEWEST); tab(tabs, "My mods", 0);
        status = text("Connecting to Steam…", 14); top.addView(status);
        ScrollView s = new ScrollView(this); list = column(); list.setPadding(dp(16), 0, dp(16), dp(16)); s.addView(list); all.addView(s, new LinearLayout.LayoutParams(-1, 0, 1)); setContentView(all);
        show(sort, "");
    }
    @Override protected void onDestroy() { super.onDestroy(); images.shutdownNow(); work.shutdownNow(); new Thread(() -> { try { work.awaitTermination(40, TimeUnit.SECONDS); } catch (InterruptedException e) { /* closing anyway */ } if (steam != null) steam.close(); }).start(); }

    private int dp(int v) { return (int) (v * getResources().getDisplayMetrics().density); }
    private LinearLayout column() { LinearLayout l = new LinearLayout(this); l.setOrientation(LinearLayout.VERTICAL); return l; }
    private TextView text(String t, int sp) { TextView v = new TextView(this); v.setText(t); v.setTextSize(sp); v.setTextColor(0xFFE8EDF2); return v; }
    private Button button(String t, Runnable r) { Button b = new Button(this); b.setText(t); b.setAllCaps(false); b.setOnClickListener(v -> r.run()); return b; }
    private void tab(LinearLayout to, String t, int which) { to.addView(button(t, () -> { search.setText(""); show(which, ""); }), new LinearLayout.LayoutParams(0, -2, 1)); }
    private void say(String t) { ui.post(() -> status.setText(t)); }

    private void work(Task t) {
        work.execute(() -> { try { t.run(); } catch (Exception e) { if (isDestroyed()) return; store.log("workshop " + android.util.Log.getStackTraceString(e)); if (e instanceof Steam.SignInExpired) new SteamAccount(this).forget(); say(e instanceof Steam.SignInExpired ? "Your Steam sign-in has expired. Go back and open the Workshop again." : "Didn't work: " + e.getMessage()); } });
    }
    /** Connects the first time, and again if Steam dropped the connection. */
    private Workshop shop() throws IOException {
        if (steam != null && steam.alive()) return shop; if (steam != null) steam.close();
        Steam.Account a = new SteamAccount(this).load(); if (a == null) throw new Steam.SignInExpired("Not signed in");
        steam = Steam.connect(); steam.logOn(a, MainActivity.device()); shop = new Workshop(steam);
        mine.clear(); for (Workshop.Item i : shop.subscribed()) mine.add(i.id); return shop;
    }
    /** {@code which} is a Workshop sort order, or 0 for the account's own subscriptions. */
    private void show(int which, String text) { if (which == 0 && !text.isEmpty()) which = Workshop.POPULAR; sort = which; query = text; page = 0; shown++; list.removeAllViews(); buttons.clear(); more = null; more(); }
    private void more() {
        int which = sort, next = ++page, now = shown; String q = query; if (more != null) { list.removeView(more); more = null; } status.setText("Loading…");
        work(() -> {
            if (now != shown) return; Workshop w = shop(); List<Workshop.Item> got = which == 0 ? w.subscribed() : w.find(q, which, next); if (which == 0) { mine.clear(); for (Workshop.Item i : got) mine.add(i.id); }
            ui.post(() -> { if (now != shown || isDestroyed()) return; for (Workshop.Item i : got) row(i); status.setText(got.isEmpty() && next == 1 ? which == 0 ? "You haven't subscribed to any mods yet." : "No mods found." : which == 0 ? "Mods your Steam account is subscribed to. They're installed when you press Play." : "Mods you add are also added on your PC. Turn them on in the game under Mods."); if (which != 0 && got.size() == 20) list.addView(more = button("Show more", this::more)); });
        });
    }
    private void row(Workshop.Item i) {
        LinearLayout r = new LinearLayout(this); r.setGravity(Gravity.CENTER_VERTICAL); r.setPadding(0, dp(8), 0, dp(8)); ImageView v = new ImageView(this); v.setScaleType(ImageView.ScaleType.CENTER_CROP); v.setBackgroundColor(0xFF2A3440); r.addView(v, new LinearLayout.LayoutParams(dp(72), dp(72)));
        LinearLayout c = column(); c.setPadding(dp(12), 0, dp(12), 0); TextView t = text(i.title, 16); t.setTypeface(Typeface.DEFAULT_BOLD); c.addView(t); TextView a = text(i.about, 13); a.setMaxLines(2); a.setEllipsize(android.text.TextUtils.TruncateAt.END); a.setTextColor(0xFFB4C0CC); c.addView(a);
        c.addView(text((i.size < 1 << 20 ? Math.max(1, i.size >> 10) + " KB" : (i.size >> 20) + " MB") + (i.subscribers > 0 ? ", " + String.format(Locale.getDefault(), "%,d", i.subscribers) + " subscribers" : "") + (i.needs.isEmpty() ? "" : ", needs other mods (added for you)"), 12)); r.addView(c, new LinearLayout.LayoutParams(0, -2, 1));
        Button b = button("", () -> toggle(i)); buttons.put(i.id, b); r.addView(b); list.addView(r); label(i); if (i.preview != null) picture(i.preview, v);
    }
    private void label(Workshop.Item i) { Button b = buttons.get(i.id); if (b == null) return; b.setEnabled(i.usable() || mine.contains(i.id)); b.setText(mine.contains(i.id) ? "Remove" : i.usable() ? "Add" : "Unavailable"); b.setContentDescription(b.getText() + " " + i.title); }
    private void toggle(Workshop.Item i) {
        Button b = buttons.get(i.id); if (b != null) { b.setEnabled(false); b.setText("Working…"); } boolean remove = mine.contains(i.id);
        work(() -> {
            try {
                Workshop w = shop();
                if (remove) { w.subscribe(i.id, false); mine.remove(i.id); mods.remove(i); say("Removed " + i.title + "."); return; }
                List<String> also = new ArrayList<>();
                for (Workshop.Item x : w.withNeeds(i)) { if (!mine.contains(x.id)) { w.subscribe(x.id, true); mine.add(x.id); if (x.id != i.id) also.add(x.title); } mods.install(x, steam.http, this::say); }
                say("Added " + i.title + (also.isEmpty() ? "" : ", plus " + String.join(", ", also) + ", which it needs") + ". Turn it on in the game under Mods.");
            } finally { ui.post(() -> { if (!isDestroyed()) refresh(i); }); }
        });
    }
    private void refresh(Workshop.Item i) { label(i); for (Map.Entry<Long, Button> e : buttons.entrySet()) if (mine.contains(e.getKey()) && "Add".contentEquals(e.getValue().getText())) e.getValue().setText("Remove"); }
    private void picture(String url, ImageView v) {
        images.execute(() -> {
            try (Response r = web.newCall(new Request.Builder().url(url + "?imw=160&imh=160&ima=fit&impolicy=Letterbox").build()).execute()) {
                if (!r.isSuccessful()) return; byte[] b = r.body().bytes(); BitmapFactory.Options o = new BitmapFactory.Options(); o.inJustDecodeBounds = true; BitmapFactory.decodeByteArray(b, 0, b.length, o);
                o.inSampleSize = Math.max(1, Math.min(o.outWidth, o.outHeight) / 160); o.inJustDecodeBounds = false; Bitmap m = BitmapFactory.decodeByteArray(b, 0, b.length, o); if (m != null) ui.post(() -> v.setImageBitmap(m));
            } catch (IOException e) { /* a missing picture doesn't matter */ }
        });
    }
}
