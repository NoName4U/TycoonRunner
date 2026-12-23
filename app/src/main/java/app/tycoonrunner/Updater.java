package app.tycoonrunner;

import android.app.PendingIntent;
import android.content.*;
import android.content.pm.*;
import android.widget.Toast;
import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import org.json.*;

/** Finds newer releases on GitHub and hands them to Android's installer, which only accepts this package signed with the same key. */
class Updater {
    static final String REPO = "NoName4U/TycoonRunner";
    static class Release { String version, url; }

    static String current(Context c) { try { return c.getPackageManager().getPackageInfo(c.getPackageName(), 0).versionName; } catch (PackageManager.NameNotFoundException e) { throw new IllegalStateException(e); } }

    /** The latest release if it is newer than this app, otherwise null. */
    static Release check(Context c) throws IOException, JSONException {
        HttpURLConnection h = open("https://api.github.com/repos/" + REPO + "/releases/latest");
        try {
            if (h.getResponseCode() == 404) return null; // nothing released yet
            if (h.getResponseCode() != 200) throw new IOException("GitHub answered " + h.getResponseCode());
            ByteArrayOutputStream o = new ByteArrayOutputStream(); byte[] b = new byte[8192];
            try (InputStream in = h.getInputStream()) { for (int n; (n = in.read(b)) > 0; ) o.write(b, 0, n); }
            return parse(new String(o.toByteArray(), StandardCharsets.UTF_8), current(c));
        } finally { h.disconnect(); }
    }
    static Release parse(String json, String current) throws JSONException {
        JSONObject j = new JSONObject(json); Release r = new Release(); r.version = j.getString("tag_name").replaceFirst("^v", "");
        if (!newer(r.version, current)) return null;
        JSONArray a = j.getJSONArray("assets");
        for (int i = 0; i < a.length(); i++) { String u = a.getJSONObject(i).getString("browser_download_url"); if (u.startsWith("https://github.com/") && u.endsWith(".apk")) { r.url = u; return r; } }
        return null; // the release has no app attached yet
    }
    static boolean newer(String a, String b) {
        String[] x = a.split("\\."), y = b.split("\\.");
        for (int i = 0; i < Math.max(x.length, y.length); i++) { int d = part(x, i) - part(y, i); if (d != 0) return d > 0; }
        return false;
    }
    private static int part(String[] v, int i) { try { return i < v.length ? Integer.parseInt(v[i].replaceFirst("\\D.*", "")) : 0; } catch (NumberFormatException e) { return 0; } }
    private static HttpURLConnection open(String u) throws IOException {
        HttpURLConnection h = (HttpURLConnection) new URL(u).openConnection(); h.setConnectTimeout(15000); h.setReadTimeout(30000); h.setRequestProperty("User-Agent", "TycoonRunner"); return h;
    }

    static File download(Context c, Release r, Store.Progress p) throws IOException {
        File f = new File(c.getCacheDir(), "update.apk"); HttpURLConnection h = open(r.url);
        try {
            if (h.getResponseCode() != 200) throw new IOException("GitHub answered " + h.getResponseCode());
            long total = h.getContentLengthLong(), done = 0; int shown = -1; byte[] b = new byte[65536];
            try (InputStream in = h.getInputStream(); OutputStream o = new FileOutputStream(f)) {
                for (int n; (n = in.read(b)) > 0; ) { o.write(b, 0, n); done += n; int pc = total > 0 ? (int) (done * 100 / total) : 0; if (pc != shown) p.at("Downloading " + r.version + "… " + (shown = pc) + "%"); }
            }
            if (total > 0 && done != total) throw new IOException("the download was cut short");
            return f;
        } finally { h.disconnect(); }
    }

    static void install(Context c, File apk) throws IOException {
        PackageInstaller pi = c.getPackageManager().getPackageInstaller();
        PackageInstaller.SessionParams sp = new PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL); sp.setAppPackageName(c.getPackageName());
        int id = pi.createSession(sp);
        try (PackageInstaller.Session s = pi.openSession(id)) {
            try (OutputStream o = s.openWrite("app", 0, apk.length())) { Files.copy(apk.toPath(), o); s.fsync(o); }
            int flags = PendingIntent.FLAG_UPDATE_CURRENT | (android.os.Build.VERSION.SDK_INT >= 31 ? PendingIntent.FLAG_MUTABLE : 0); // the installer fills in the result
            s.commit(PendingIntent.getBroadcast(c, id, new Intent(c, Result.class), flags).getIntentSender());
        } catch (IOException | RuntimeException e) { try { pi.abandonSession(id); } catch (RuntimeException x) { /* already gone */ } throw e; }
        finally { apk.delete(); }
    }

    public static class Result extends BroadcastReceiver {
        @Override public void onReceive(Context c, Intent i) {
            int s = i.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE);
            if (s == PackageInstaller.STATUS_PENDING_USER_ACTION) { Intent ask = i.getParcelableExtra(Intent.EXTRA_INTENT); if (ask != null) c.startActivity(ask.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)); return; }
            if (s == PackageInstaller.STATUS_SUCCESS) return;
            String m = i.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE); new Store(c).log("update failed " + s + " " + m);
            Toast.makeText(c, s == PackageInstaller.STATUS_FAILURE_ABORTED ? "Update cancelled." : "The update didn't install: " + m, Toast.LENGTH_LONG).show();
        }
    }
}
