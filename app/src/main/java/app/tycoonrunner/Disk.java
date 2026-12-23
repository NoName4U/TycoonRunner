package app.tycoonrunner;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.zip.*;

/** File helpers. No Android code, so they also run on a desktop JVM. */
final class Disk {
    static boolean wanted(String p) { return !p.toLowerCase(Locale.ROOT).matches(".*\\.(dll|exe|node|pak|db)$"); }
    static void unzip(ZipFile z, String root, File to, Store.Progress p) throws IOException {
        int n = 0, total = z.size();
        for (ZipEntry e : Collections.list(z.entries())) {
            String name = name(e);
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
    /** Workshop zips mix backslashes and doubled slashes. */
    static String name(ZipEntry e) { return e.getName().replace('\\', '/').replaceAll("/+", "/").replaceFirst("^(\\./|/)+", ""); }
    /** Opens a zip even if its file names aren't UTF-8, as in some old mods. */
    static ZipFile zip(File f) throws IOException { try { return new ZipFile(f); } catch (ZipException | IllegalArgumentException e) { return new ZipFile(f, StandardCharsets.ISO_8859_1); } }
    /** The shallowest package.json, which marks a mod's folder, or null. */
    static ZipEntry packageJson(ZipFile z) {
        ZipEntry best = null;
        for (ZipEntry e : Collections.list(z.entries())) { String n = name(e); if ((n.equals("package.json") || n.endsWith("/package.json")) && !n.contains("node_modules/") && (best == null || n.length() < name(best).length())) best = e; }
        return best;
    }
    static byte[] all(InputStream i) throws IOException { try (i; ByteArrayOutputStream o = new ByteArrayOutputStream()) { byte[] b = new byte[65536]; for (int n; (n = i.read(b)) > 0; ) o.write(b, 0, n); return o.toByteArray(); } }
    static String read(File f) throws IOException { return new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8); }
    static void delete(File f) { File[] k = Files.isSymbolicLink(f.toPath()) ? null : f.listFiles(); if (k != null) for (File c : k) delete(c); f.delete(); }
}
