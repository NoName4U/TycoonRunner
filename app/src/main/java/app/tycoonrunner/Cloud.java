package app.tycoonrunner;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.security.*;
import java.util.*;

/**
 * Keeps the saves on this device and in Steam Cloud the same. Runs outside the game, whose own Steam code can overwrite cloud saves
 * when a second device joins. Remembers the hashes of the last sync, so it knows which side changed, and asks when both did. No Android code.
 */
final class Cloud {
    enum Choice { CLOUD, DEVICE, LATER }
    interface Remote { /** name -> SHA-1 */ Map<String, String> list() throws IOException; byte[] get(String name) throws IOException; void put(Map<String, byte[]> files, java.util.function.Consumer<String> stored) throws IOException; }
    /** Gets both sides' "general" file, which lists the saves. Either may be null. */
    interface Ask { Choice choose(byte[] cloud, byte[] device) throws IOException; }
    private static final String MAIN = "general", NAMES = "general|slot_[A-Za-z0-9]+";
    private final File saves, dir, base;
    /** True if the player put off choosing between two sets of saves. */
    boolean later;
    Cloud(File saves, File dir) { this.saves = saves; this.dir = dir; base = new File(dir, "synced"); }

    /** Whether this device has saves Steam hasn't got yet. */
    boolean pending() { try { return base.isFile() && !changed(device(), load()).isEmpty(); } catch (IOException e) { return false; } }

    /** With {@code playing}, only uploads: files under a running game must not change. Returns what happened, or "" if nothing did. */
    String sync(Remote r, boolean playing, Ask ask) throws IOException {
        Properties was = load(); boolean first = !base.isFile(); Map<String, String> cloud = new TreeMap<>(r.list()); Map<String, byte[]> here = device();
        cloud.keySet().removeIf(n -> !n.matches(NAMES));
        Set<String> up = changed(here, was), down = new TreeSet<>();
        for (Map.Entry<String, String> e : cloud.entrySet()) { byte[] h = here.get(e.getKey()); boolean same = h != null && sha(h).equals(e.getValue()); if (same) { up.remove(e.getKey()); was.setProperty(e.getKey(), e.getValue()); } else if (!e.getValue().equals(was.getProperty(e.getKey()))) down.add(e.getKey()); }
        // "general" also holds settings and changes all the time, so the save slots decide which side is newer.
        boolean mine = slots(up), theirs = slots(down), useCloud = theirs || !down.isEmpty() && !mine;
        if (mine && theirs) {
            if (playing) return "Steam Cloud has newer saves too. You'll be asked which to keep next time you play.";
            switch (ask.choose(cloud.containsKey(MAIN) ? fetch(r, MAIN, cloud) : null, here.get(MAIN))) { case LATER: later = true; return "Saves not synced yet."; case DEVICE: useCloud = false; break; default: break; }
        }
        if (useCloud) {
            if (playing) return "Steam Cloud has newer saves. They'll download next time you play.";
            // Fetch and check everything before changing anything.
            Map<String, byte[]> got = new LinkedHashMap<>(); for (String n : cloud.keySet()) if (down.contains(n) || up.contains(n)) got.put(n, fetch(r, n, cloud));
            if (first) keep("original", got); keep("replaced", here);
            for (Map.Entry<String, byte[]> e : got.entrySet()) { write(new File(saves, e.getKey()), e.getValue()); was.setProperty(e.getKey(), cloud.get(e.getKey())); }
            for (String n : up) if (!got.containsKey(n) && n.startsWith("slot_")) new File(saves, n).delete(); // a slot the chosen saves don't have; a copy is in "replaced"
            // The game keeps a second copy of each slot's details under its own key. Left behind, it would show slots the cloud doesn't have.
            File[] fs = saves.listFiles(); if (got.containsKey(MAIN) && fs != null) for (File f : fs) if (f.getName().matches("(auto|\\d)(L\\d)?")) f.delete();
            store(was); return "Saves downloaded from Steam Cloud.";
        }
        if (first && !cloud.isEmpty()) { Map<String, byte[]> all = new LinkedHashMap<>(); for (String n : cloud.keySet()) all.put(n, fetch(r, n, cloud)); keep("original", all); }
        if (up.isEmpty()) { store(was); return ""; }
        if (mine && theirs) for (String n : here.keySet()) if (!sha(here.get(n)).equals(cloud.get(n))) up.add(n);
        Map<String, byte[]> send = new LinkedHashMap<>(); for (String n : up) if (!n.equals(MAIN)) send.put(n, here.get(n)); if (up.contains(MAIN)) send.put(MAIN, here.get(MAIN)); // the list of saves goes last
        if (!down.isEmpty() && !first) { Map<String, byte[]> lost = new LinkedHashMap<>(); for (String n : down) if (send.containsKey(n)) lost.put(n, fetch(r, n, cloud)); keep("cloud-replaced", lost); }
        r.put(send, n -> was.setProperty(n, sha(send.get(n)))); store(was); return "Saves uploaded to Steam Cloud.";
    }
    private byte[] fetch(Remote r, String n, Map<String, String> cloud) throws IOException { byte[] b = r.get(n); if (!sha(b).equals(cloud.get(n))) throw new IOException("A cloud save arrived damaged. Nothing was changed."); return b; }
    private static boolean slots(Set<String> s) { for (String n : s) if (n.startsWith("slot_")) return true; return false; }
    /** The game empties a slot instead of deleting it, and never uploads that. Neither do we. */
    private Map<String, byte[]> device() throws IOException { Map<String, byte[]> m = new TreeMap<>(); File[] fs = saves.listFiles(); if (fs != null) for (File f : fs) if (f.getName().matches(NAMES) && f.length() > 0) m.put(f.getName(), Files.readAllBytes(f.toPath())); return m; }
    private static Set<String> changed(Map<String, byte[]> here, Properties was) { Set<String> s = new TreeSet<>(); for (Map.Entry<String, byte[]> e : here.entrySet()) if (!sha(e.getValue()).equals(was.getProperty(e.getKey()))) s.add(e.getKey()); return s; }
    static String sha(byte[] b) { try { return Steam.hex(MessageDigest.getInstance("SHA-1").digest(b)); } catch (NoSuchAlgorithmException e) { throw new IllegalStateException(e); } }
    private void keep(String name, Map<String, byte[]> files) throws IOException { if (files.isEmpty()) return; File d = new File(dir, name); Disk.delete(d); d.mkdirs(); for (Map.Entry<String, byte[]> e : files.entrySet()) Files.write(new File(d, e.getKey()).toPath(), e.getValue()); }
    private Properties load() throws IOException { Properties p = new Properties(); if (base.isFile()) try (InputStream i = new FileInputStream(base)) { p.load(i); } return p; }
    private void store(Properties p) throws IOException { dir.mkdirs(); ByteArrayOutputStream o = new ByteArrayOutputStream(); p.store(o, null); write(base, o.toByteArray()); }
    private static void write(File f, byte[] b) throws IOException {
        File t = new File(f.getPath() + ".tmp"); try (FileOutputStream o = new FileOutputStream(t)) { o.write(b); o.getFD().sync(); }
        Files.move(t.toPath(), f.toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
    }
}
