package app.tycoonrunner;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.zip.*;

/** Copies of the saves, made by themselves. Only ever deletes its own copies: past {@link #KEEP} of them or {@link #ROOM} bytes, the oldest go first. No Android code. */
final class Backups {
    static final int KEEP = 5; static final long ROOM = 20L << 20, DAY = 24 * 3600_000L;
    private static final String NAME = "\\d{13}-[0-9a-f]{40}\\.zip";
    private final File saves, dir; private final Object lock; private final long room;
    /** {@code lock} is what the saves are written under, so a copy never holds half of a save. */
    Backups(File saves, File dir, Object lock) { this(saves, dir, lock, ROOM); }
    Backups(File saves, File dir, Object lock, long room) { this.saves = saves; this.dir = dir; this.lock = lock; this.room = room; }

    /** Newest first. */
    List<File> list() { List<File> l = new ArrayList<>(); File[] fs = dir.listFiles(); if (fs != null) for (File f : fs) if (f.getName().matches(NAME)) l.add(f); l.sort((a, b) -> b.getName().compareTo(a.getName())); return l; }
    static long time(File f) { return Long.parseLong(f.getName().substring(0, 13)); }
    long size() { long n = 0; for (File f : list()) n += f.length(); return n; }

    /** Makes a copy unless there already is one of these saves. Returns whether it did. */
    synchronized boolean make(long now) throws IOException { boolean made = copy(now, false); prune(); return made; }
    /** For a game left open for days. */
    synchronized boolean daily(long now) throws IOException { List<File> l = list(); return (l.isEmpty() || now - time(l.get(0)) > DAY) && make(now); }
    /** Puts a copy back, after copying the current saves. The game must not be running. */
    synchronized void restore(File f, long now) throws IOException {
        Map<String, byte[]> in = read(f); if (in.keySet().stream().noneMatch(Backups::slot)) throw new IOException("There are no saves in that backup");
        copy(now, true);
        synchronized (lock) {
            for (Map.Entry<String, byte[]> e : in.entrySet()) { File to = Disk.inside(saves, e.getKey()), t = new File(to.getPath() + ".tmp"); write(t, o -> o.write(e.getValue())); Files.move(t.toPath(), to.toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE); }
            for (String n : here().keySet()) if (!in.containsKey(n)) new File(saves, n).delete(); // made since then; it's in the copy above
        }
        prune();
    }
    /** The game's list of saves in a copy, or null. */
    static byte[] general(File f) { try (ZipFile z = new ZipFile(f)) { ZipEntry e = z.getEntry("saves/general"); return e == null ? null : Disk.all(z.getInputStream(e)); } catch (IOException e) { return null; } }

    private static boolean slot(String name) { return name.startsWith("slot_"); }
    private Map<String, byte[]> here() throws IOException { Map<String, byte[]> m = new TreeMap<>(); File[] fs = saves.listFiles(); if (fs != null) for (File f : fs) if (f.isFile() && !f.getName().endsWith(".tmp")) m.put(f.getName(), Files.readAllBytes(f.toPath())); return m; }
    private boolean copy(long now, boolean always) throws IOException {
        Map<String, byte[]> m; synchronized (lock) { m = here(); }
        // Settings change all the time, so only the games themselves count. The game empties a save instead of deleting it.
        StringBuilder all = new StringBuilder(); for (Map.Entry<String, byte[]> e : m.entrySet()) if (slot(e.getKey()) && e.getValue().length > 0) all.append(e.getKey()).append(' ').append(Cloud.sha(e.getValue())).append('\n');
        if (all.length() == 0) return false; String id = Cloud.sha(all.toString().getBytes(StandardCharsets.UTF_8));
        List<File> l = list(), same = new ArrayList<>(); for (File f : l) if (f.getName().contains(id)) same.add(f); if (!same.isEmpty() && !always) return false;
        dir.mkdirs(); File[] old = dir.listFiles((d, n) -> n.endsWith(".tmp")); if (old != null) for (File f : old) f.delete();
        long at = l.isEmpty() ? now : Math.max(now, time(l.get(0)) + 1); // the newest stays the newest if the clock is wrong
        File to = new File(dir, String.format(Locale.ROOT, "%013d-%s.zip", at, id)), t = new File(to.getPath() + ".tmp");
        try {
            write(t, o -> { ZipOutputStream z = new ZipOutputStream(o); for (Map.Entry<String, byte[]> e : m.entrySet()) { z.putNextEntry(new ZipEntry("saves/" + e.getKey())); z.write(e.getValue()); z.closeEntry(); } z.finish(); });
            Map<String, byte[]> back = read(t); if (!back.keySet().equals(m.keySet())) throw new IOException("The backup didn't come out right"); for (String n : m.keySet()) if (!Arrays.equals(m.get(n), back.get(n))) throw new IOException("The backup didn't come out right");
            Files.move(t.toPath(), to.toPath(), StandardCopyOption.ATOMIC_MOVE);
        } finally { t.delete(); }
        for (File f : same) f.delete(); return true;
    }
    private void prune() { long n = 0; int k = 0; boolean over = false; for (File f : list()) { n += f.length(); over |= k++ > 0 && (k > KEEP || n > room); if (over) f.delete(); } }
    private static Map<String, byte[]> read(File f) throws IOException { Map<String, byte[]> m = new TreeMap<>(); try (ZipFile z = new ZipFile(f)) { for (ZipEntry e : Collections.list(z.entries())) if (e.getName().startsWith("saves/")) m.put(e.getName().substring(6), Disk.all(z.getInputStream(e))); } return m; }
    private interface Out { void to(OutputStream o) throws IOException; }
    private static void write(File f, Out w) throws IOException { try (FileOutputStream o = new FileOutputStream(f)) { w.to(o); o.getFD().sync(); } }
}
