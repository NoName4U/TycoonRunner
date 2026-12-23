package app.tycoonrunner;

import android.content.Context;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.net.Uri;
import android.provider.DocumentsContract;
import java.io.*;
import java.net.URLDecoder;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.zip.*;
import org.json.JSONObject;

/** Files on disk: the imported game, its mods and its saves. */
final class Store {
    interface Progress { void at(String text); }
    static final String CODE = "compressed/codeNw.js";
    final Context ctx; final File game, saves;

    Store(Context c) { ctx = c.getApplicationContext(); game = new File(c.getFilesDir(), "game"); saves = new File(c.getFilesDir(), "saves"); saves.mkdirs(); }
    boolean ready() { return new File(game, CODE).isFile(); }

    /** Maps "/game/x/y" to a file. Case-insensitive like Windows; never leaves the game folder. */
    File resolve(String path) {
        String[] parts = path.split("/");
        if (parts.length < 2 || !parts[0].isEmpty() || !parts[1].equals("game")) return null;
        File cur = game;
        for (int i = 2; i < parts.length; i++) {
            String s = parts[i];
            if (s.isEmpty() || s.equals(".")) continue;
            if (s.equals("..") || s.indexOf('\0') >= 0) return null;
            File next = new File(cur, s);
            if (!next.exists()) { String[] names = cur.list(); if (names != null) for (String n : names) if (n.equalsIgnoreCase(s)) { next = new File(cur, n); break; } }
            cur = next;
        }
        return cur;
    }

    // ---- saves: one file per localStorage key, replaced atomically ----
    static String enc(String k) { try { return URLEncoder.encode(k, "UTF-8").replace("*", "%2A").replace(".", "%2E"); } catch (IOException e) { throw new RuntimeException(e); } }
    static String dec(String k) { try { return URLDecoder.decode(k, "UTF-8"); } catch (IOException e) { throw new RuntimeException(e); } }
    synchronized Map<String, String> loadSaves() throws IOException {
        Map<String, String> m = new TreeMap<>();
        File[] fs = saves.listFiles(); if (fs != null) for (File f : fs) if (!f.getName().endsWith(".tmp")) m.put(dec(f.getName()), read(f));
        return m;
    }
    synchronized void putSave(String k, String v) throws IOException {
        File t = new File(saves, enc(k) + ".tmp");
        try (FileOutputStream o = new FileOutputStream(t)) { o.write(v.getBytes(StandardCharsets.UTF_8)); o.getFD().sync(); }
        Files.move(t.toPath(), new File(saves, enc(k)).toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
    }
    synchronized void removeSave(String k) { new File(saves, enc(k)).delete(); }

    void exportSaves(Uri to) throws IOException {
        try (ZipOutputStream z = new ZipOutputStream(ctx.getContentResolver().openOutputStream(to, "wt"))) {
            for (Map.Entry<String, String> e : loadSaves().entrySet()) { z.putNextEntry(new ZipEntry("saves/" + enc(e.getKey()))); z.write(e.getValue().getBytes(StandardCharsets.UTF_8)); z.closeEntry(); }
        }
    }

    /** Accepts one of our backups, or the PC game's *.localstorage file (SQLite, UTF-16 values). */
    int importSaves(Uri from) throws IOException {
        File t = copyToCache(from, "saves.in");
        Map<String, String> in = new LinkedHashMap<>();
        try {
            byte[] head = new byte[16]; try (InputStream i = new FileInputStream(t)) { i.read(head); }
            if (new String(head, StandardCharsets.ISO_8859_1).startsWith("SQLite format 3")) {
                try (SQLiteDatabase db = SQLiteDatabase.openDatabase(t.getPath(), null, SQLiteDatabase.OPEN_READWRITE | SQLiteDatabase.NO_LOCALIZED_COLLATORS)) {
                    List<String> keys = new ArrayList<>();
                    try (Cursor c = db.rawQuery("SELECT key FROM ItemTable", null)) { while (c.moveToNext()) keys.add(c.getString(0)); }
                    for (String k : keys) in.put(k, blob(db, k)); // chunked: a big save overflows a CursorWindow
                }
            } else if (head[0] == 'P' && head[1] == 'K') {
                try (ZipFile z = new ZipFile(t)) {
                    for (ZipEntry e : Collections.list(z.entries())) if (!e.isDirectory() && e.getName().startsWith("saves/")) in.put(dec(e.getName().substring(6)), new String(all(z.getInputStream(e)), StandardCharsets.UTF_8));
                }
            } else throw new IOException("That isn't a Tycoon Runner backup or a PC .localstorage file");
        } catch (android.database.SQLException e) { throw new IOException("Couldn't read that save file: " + e.getMessage(), e);
        } finally { t.delete(); new File(t.getPath() + "-journal").delete(); }
        if (!in.containsKey("general") && in.keySet().stream().noneMatch(k -> k.startsWith("slot_"))) throw new IOException("No Game Dev Tycoon saves in that file");
        File old = new File(ctx.getFilesDir(), "saves-before-import"); delete(old); copyDir(saves, old);
        for (Map.Entry<String, String> e : in.entrySet()) putSave(e.getKey(), e.getValue());
        return in.size();
    }
    private static String blob(SQLiteDatabase db, String key) {
        String[] a = {key}; int len; ByteArrayOutputStream o = new ByteArrayOutputStream();
        try (Cursor c = db.rawQuery("SELECT length(CAST(value AS BLOB)) FROM ItemTable WHERE key=?", a)) { c.moveToFirst(); len = c.getInt(0); }
        for (int at = 1; at <= len; at += 500000) try (Cursor c = db.rawQuery("SELECT substr(CAST(value AS BLOB)," + at + ",500000) FROM ItemTable WHERE key=?", a)) { c.moveToFirst(); byte[] b = c.getBlob(0); o.write(b, 0, b.length); }
        return new String(o.toByteArray(), StandardCharsets.UTF_16LE);
    }

    // ---- importing the game and mods ----
    private static boolean wanted(String p) { return !p.toLowerCase(Locale.ROOT).matches(".*\\.(dll|exe|node|pak|db)$"); }

    void importGameZip(Uri uri, Progress p) throws IOException {
        p.at("Copying zip…"); File t = copyToCache(uri, "game.zip");
        try (ZipFile z = new ZipFile(t)) {
            String root = null;
            for (ZipEntry e : Collections.list(z.entries())) { String n = e.getName().replace('\\', '/'); if (n.equals(CODE) || n.endsWith("/" + CODE)) { root = n.substring(0, n.length() - CODE.length()); break; } }
            if (root == null) throw new IOException("That zip doesn't contain the PC version of Game Dev Tycoon");
            File s = staging(); unzip(z, root, s, p); finish(s);
        } finally { t.delete(); }
    }
    void importGameFolder(Uri tree, Progress p) throws IOException {
        File s = staging(); int[] n = {0};
        String root = findRoot(tree, DocumentsContract.getTreeDocumentId(tree), 2);
        if (root == null) throw new IOException("That folder doesn't contain the PC version of Game Dev Tycoon");
        copyTree(tree, root, s, p, n); finish(s);
    }
    private String findRoot(Uri tree, String id, int depth) {
        Map<String, String[]> kids = children(tree, id);
        if (kids.containsKey("compressed") && kids.containsKey("defaultBrowser.html")) return id;
        if (depth > 0) for (String[] k : kids.values()) if (k[1] != null) { String r = findRoot(tree, k[0], depth - 1); if (r != null) return r; }
        return null;
    }
    private Map<String, String[]> children(Uri tree, String id) {
        Map<String, String[]> m = new LinkedHashMap<>();
        try (Cursor c = ctx.getContentResolver().query(DocumentsContract.buildChildDocumentsUriUsingTree(tree, id), new String[]{"document_id", "_display_name", "mime_type"}, null, null, null)) {
            while (c != null && c.moveToNext()) m.put(c.getString(1), new String[]{c.getString(0), DocumentsContract.Document.MIME_TYPE_DIR.equals(c.getString(2)) ? "dir" : null});
        }
        return m;
    }
    private void copyTree(Uri tree, String id, File to, Progress p, int[] n) throws IOException {
        to.mkdirs();
        for (Map.Entry<String, String[]> e : children(tree, id).entrySet()) {
            File f = inside(to, e.getKey());
            if (e.getValue()[1] != null) copyTree(tree, e.getValue()[0], f, p, n);
            else if (wanted(e.getKey())) {
                try (InputStream i = ctx.getContentResolver().openInputStream(DocumentsContract.buildDocumentUriUsingTree(tree, e.getValue()[0]))) { Files.copy(i, f.toPath(), StandardCopyOption.REPLACE_EXISTING); }
                if (++n[0] % 20 == 0) p.at("Copied " + n[0] + " files…");
            }
        }
    }
    /** Downloads or updates the game. Partial downloads are kept, so trying again continues. Returns false if it was already up to date. */
    boolean downloadGame(Steam steam, Progress p) throws IOException {
        List<Steam.Depot> ds = steam.depots(Steam.GAME); String build = Steam.build(ds);
        File mark = new File(ctx.getFilesDir(), "game-steam.build"), s = new File(ctx.getFilesDir(), "game-steam");
        if (ready() && steamBuild().isFile() && read(steamBuild()).equals(build)) return false;
        if (!mark.isFile() || !read(mark).equals(build)) { delete(s); Files.write(mark.toPath(), build.getBytes(StandardCharsets.UTF_8)); }
        s.mkdirs(); long[] shown = {-1};
        steam.download(Steam.GAME, ds, s, ready() ? game : null, Store::wanted, (done, all) -> { long pc = done * 100 / Math.max(1, all); synchronized (shown) { if (pc <= shown[0]) return; shown[0] = pc; } p.at("Downloading… " + pc + "% of " + (all >> 20) + " MB"); });
        finish(s); Files.write(steamBuild().toPath(), build.getBytes(StandardCharsets.UTF_8)); mark.delete(); return true;
    }
    /** Which Steam build is installed. Missing after a zip or folder import. */
    private File steamBuild() { return new File(ctx.getFilesDir(), "steam-build"); }
    private File staging() { File s = new File(ctx.getFilesDir(), "game-new"); delete(s); s.mkdirs(); return s; }
    private void finish(File s) throws IOException {
        if (!new File(s, CODE).isFile()) throw new IOException("The game copy is incomplete");
        for (String d : new String[]{"mods", "mods_ws"}) { // keep mods added on this device
            new File(s, d).mkdirs(); File[] had = new File(game, d).listFiles();
            if (had != null) for (File m : had) { File t = new File(new File(s, d), m.getName()); if (!t.exists()) Files.move(m.toPath(), t.toPath()); }
        }
        File old = new File(ctx.getFilesDir(), "game-old"); delete(old);
        steamBuild().delete();
        if (game.exists()) Files.move(game.toPath(), old.toPath());
        Files.move(s.toPath(), game.toPath()); delete(old);
    }

    String importMod(Uri uri) throws IOException {
        File t = copyToCache(uri, "mod.zip");
        try (ZipFile z = new ZipFile(t)) {
            ZipEntry best = null;
            for (ZipEntry e : Collections.list(z.entries())) { String n = e.getName().replace('\\', '/'); if ((n.equals("package.json") || n.endsWith("/package.json")) && !n.contains("node_modules/") && (best == null || n.length() < best.getName().length())) best = e; }
            if (best == null) throw new IOException("No package.json in that zip, so it isn't a Game Dev Tycoon mod");
            byte[] raw = all(z.getInputStream(best)); boolean wide = raw.length > 1 && raw[1] == 0 || raw.length > 1 && (raw[0] & 255) == 255;
            String id, name;
            try { JSONObject j = new JSONObject(new String(raw, wide ? StandardCharsets.UTF_16LE : StandardCharsets.UTF_8).replace("\uFEFF", "")); id = j.getString("id"); name = j.optString("name", id); j.getString("main"); }
            catch (org.json.JSONException e) { throw new IOException("That mod's package.json is not valid"); }
            String b = best.getName().replace('\\', '/');
            File dir = new File(new File(game, "mods"), id.replaceAll("[^A-Za-z0-9_-]", "_")); File tmp = new File(ctx.getFilesDir(), "mod-new"); delete(tmp); tmp.mkdirs();
            unzip(z, b.substring(0, b.length() - 12), tmp, x -> {});
            delete(dir); dir.getParentFile().mkdirs(); Files.move(tmp.toPath(), dir.toPath());
            return name;
        } finally { t.delete(); }
    }

    private void unzip(ZipFile z, String root, File to, Progress p) throws IOException {
        int n = 0, total = z.size();
        for (ZipEntry e : Collections.list(z.entries())) {
            String name = e.getName().replace('\\', '/');
            if (++n % 50 == 0) p.at("Unpacking " + n * 100 / total + "%");
            if (!name.startsWith(root) || name.length() == root.length()) continue;
            File f = inside(to, name.substring(root.length()));
            if (e.isDirectory() || name.endsWith("/")) f.mkdirs();
            else if (wanted(name)) { f.getParentFile().mkdirs(); try (InputStream i = z.getInputStream(e)) { Files.copy(i, f.toPath(), StandardCopyOption.REPLACE_EXISTING); } }
        }
    }
    static File inside(File dir, String name) throws IOException {
        File f = new File(dir, name); if (!f.getCanonicalPath().startsWith(dir.getCanonicalPath() + "/")) throw new IOException("Unsafe path: " + name); return f;
    }

    // ---- small helpers ----
    /** Local only. The start screen can export it for troubleshooting. */
    synchronized void log(String line) {
        android.util.Log.i("TycoonRunner", line); File f = new File(ctx.getFilesDir(), "log.txt");
        if (f.length() > 500000) f.renameTo(new File(ctx.getFilesDir(), "log-old.txt"));
        try (Writer w = new OutputStreamWriter(new FileOutputStream(f, true), StandardCharsets.UTF_8)) { w.write(java.time.LocalTime.now() + " " + (line.length() > 2000 ? line.substring(0, 2000) : line) + "\n"); } catch (IOException e) { /* logging must never break the game */ }
    }
    void exportLog(Uri to) throws IOException {
        try (OutputStream o = ctx.getContentResolver().openOutputStream(to, "wt")) { for (String n : new String[]{"log-old.txt", "log.txt"}) { File f = new File(ctx.getFilesDir(), n); if (f.exists()) Files.copy(f.toPath(), o); } }
    }
    private File copyToCache(Uri u, String name) throws IOException {
        File t = new File(ctx.getCacheDir(), name);
        try (InputStream i = ctx.getContentResolver().openInputStream(u)) { if (i == null) throw new IOException("Couldn't open that file"); Files.copy(i, t.toPath(), StandardCopyOption.REPLACE_EXISTING); }
        catch (IOException e) { t.delete(); throw e; }
        return t;
    }
    static byte[] all(InputStream i) throws IOException { try (i; ByteArrayOutputStream o = new ByteArrayOutputStream()) { byte[] b = new byte[65536]; for (int n; (n = i.read(b)) > 0; ) o.write(b, 0, n); return o.toByteArray(); } }
    static String read(File f) throws IOException { return new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8); }
    static void delete(File f) { File[] k = Files.isSymbolicLink(f.toPath()) ? null : f.listFiles(); if (k != null) for (File c : k) delete(c); f.delete(); }
    private static void copyDir(File a, File b) throws IOException { b.mkdirs(); File[] k = a.listFiles(); if (k != null) for (File f : k) Files.copy(f.toPath(), new File(b, f.getName()).toPath(), StandardCopyOption.REPLACE_EXISTING); }
}
