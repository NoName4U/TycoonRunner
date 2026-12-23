package app.tycoonrunner;

import java.io.*;
import java.nio.file.*;
import java.security.*;
import java.util.*;
import java.util.zip.*;
import okhttp3.*;

/** Workshop mods on this device, in the same folders the PC game uses. Remembers which ones it installed: anything else is only touched when the same mod is added or removed. No Android code. */
final class Mods {
    private final File dir, state, temp; private final Properties known = new Properties(); // Workshop id -> "sha folder"
    Mods(File dir, File state, File temp) { this.dir = dir; this.state = state; this.temp = temp; if (state.isFile()) try (InputStream i = new FileInputStream(state)) { known.load(i); } catch (IOException | IllegalArgumentException e) { known.clear(); } }

    private String[] entry(long id) { String v = known.getProperty(Long.toString(id)); return v == null ? null : v.split(" ", 2); }
    /** Installed by this app or brought along from the PC. */
    boolean has(Workshop.Item i) { return folder(i) != null; }
    private boolean current(Workshop.Item i) { String[] e = entry(i.id); return e != null && e[0].equals(i.sha) && new File(dir, e[1]).isDirectory(); }
    private File folder(Workshop.Item i) {
        String[] e = entry(i.id); if (e != null && new File(dir, e[1]).isDirectory()) return new File(dir, e[1]);
        // The PC names a mod's folder after its zip, apart from upper and lower case.
        String want = base(i.file); String[] names = dir.list(); if (names != null && !want.isEmpty()) for (String n : names) if (n.equalsIgnoreCase(want)) return new File(dir, n); return null;
    }
    private static String base(String zip) { return zip.toLowerCase(Locale.ROOT).endsWith(".zip") ? zip.substring(0, zip.length() - 4) : zip; }

    /** Installs or updates one mod. Returns false if it was already up to date. */
    boolean install(Workshop.Item i, OkHttpClient http, Store.Progress p) throws IOException {
        if (!i.usable()) throw new IOException(i.title + " can't be downloaded from the Workshop");
        if (current(i)) return false;
        File zip = new File(temp, "workshop.zip"), fresh = new File(state.getParentFile(), "mod-ws-new");
        try {
            if (dir.getParentFile().getUsableSpace() < i.size * 3 + (50 << 20)) throw new IOException("Not enough free space for " + i.title);
            fetch(i, zip, http, p); Disk.delete(fresh); fresh.mkdirs(); String name;
            try (ZipFile z = Disk.zip(zip)) {
                ZipEntry j = Disk.packageJson(z); if (j == null) throw new IOException(i.title + " isn't a working mod: it has no package.json");
                String root = Disk.name(j); root = root.substring(0, root.length() - 12);
                // Same rule as the PC game: the author's number from the zip's name, then the folder inside it.
                String base = base(i.file), inner = root.isEmpty() ? base : root.substring(root.lastIndexOf('/', root.length() - 2) + 1, root.length() - 1); int u = base.indexOf('_');
                name = u < 0 || inner.startsWith(base.substring(0, u + 1)) ? inner : base.substring(0, u + 1) + inner;
                if (name.isEmpty() || name.equals(".") || name.equals("..")) throw new IOException("Unsafe path: " + name);
                Disk.unzip(z, root, fresh, x -> {});
            }
            dir.mkdirs(); File to = Disk.inside(dir, name), old = folder(i); if (old != null) Disk.delete(old); Disk.delete(to);
            Files.move(fresh.toPath(), to.toPath()); known.setProperty(Long.toString(i.id), i.sha + " " + name); save(); return true;
        } finally { zip.delete(); Disk.delete(fresh); }
    }
    int count() { return known.size(); }
    void remove(Workshop.Item i) throws IOException { File f = folder(i); if (f != null) Disk.delete(f); if (known.remove(Long.toString(i.id)) != null) save(); }

    /** Makes the installed mods match the subscriptions. One bad mod doesn't stop the rest. */
    String sync(List<Workshop.Item> subscribed, OkHttpClient http, Store.Progress p) throws IOException {
        int added = 0, removed = 0; List<String> bad = new ArrayList<>(); Set<String> want = new HashSet<>(); for (Workshop.Item i : subscribed) want.add(Long.toString(i.id));
        // An empty list may be a fault at Steam's end, so it never deletes anything.
        if (!want.isEmpty()) for (String id : new ArrayList<>(known.stringPropertyNames())) if (!want.contains(id)) { Disk.delete(new File(dir, entry(Long.parseLong(id))[1])); known.remove(id); save(); removed++; }
        for (Workshop.Item i : subscribed) try { if (install(i, http, p)) added++; } catch (InterruptedIOException e) { if (Thread.currentThread().isInterrupted()) throw e; bad.add(i.title); } catch (IOException | RuntimeException e) { bad.add(i.title); }
        List<String> say = new ArrayList<>(); if (added > 0) say.add(added + (added == 1 ? " mod" : " mods") + " added or updated"); if (removed > 0) say.add(removed + (removed == 1 ? " mod" : " mods") + " removed"); if (!bad.isEmpty()) say.add("couldn't add " + String.join(", ", bad));
        return String.join(", ", say);
    }
    private void fetch(Workshop.Item i, File to, OkHttpClient http, Store.Progress p) throws IOException {
        to.getParentFile().mkdirs();
        try (Response r = http.newCall(new Request.Builder().url(i.url).build()).execute(); InputStream in = r.body().byteStream(); OutputStream o = new FileOutputStream(to)) {
            if (!r.isSuccessful()) throw new IOException("Steam's server answered " + r.code()); MessageDigest h = MessageDigest.getInstance("SHA-1"); byte[] b = new byte[65536]; long got = 0, shown = -1;
            for (int n; (n = in.read(b)) > 0; ) { if (Thread.currentThread().isInterrupted()) throw new InterruptedIOException("Cancelled"); h.update(b, 0, n); o.write(b, 0, n); got += n; long pc = got * 100 / Math.max(1, i.size); if (pc != shown) { shown = pc; p.at("Downloading " + i.title + "… " + Math.min(100, pc) + "%"); } }
            if (!Steam.hex(h.digest()).equals(i.sha)) throw new IOException(i.title + " arrived damaged. Try again.");
        } catch (NoSuchAlgorithmException e) { throw new IOException(e); }
    }
    private void save() throws IOException {
        File t = new File(state.getPath() + ".tmp"); try (OutputStream o = new FileOutputStream(t)) { known.store(o, null); }
        Files.move(t.toPath(), state.toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
    }
}
