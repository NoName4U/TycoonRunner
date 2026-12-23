package app.tycoonrunner;

import static org.junit.Assert.*;
import static org.junit.Assume.assumeTrue;
import android.content.Context;
import android.database.sqlite.SQLiteDatabase;
import android.net.Uri;
import android.view.*;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.*;
import java.util.zip.*;
import org.junit.*;
import org.junit.runner.RunWith;
import org.robolectric.*;
import org.robolectric.annotation.*;

@RunWith(RobolectricTestRunner.class) @Config(sdk = 34) @SQLiteMode(SQLiteMode.Mode.NATIVE)
public class StoreTest {
    Context c; Store s;
    @Before public void up() { c = RuntimeEnvironment.getApplication(); s = new Store(c); }
    File tmp(String n) { return new File(c.getCacheDir(), n); }
    File zip(String n, String... kv) throws Exception { File f = tmp(n); try (ZipOutputStream z = new ZipOutputStream(new FileOutputStream(f))) { for (int i = 0; i < kv.length; i += 2) { z.putNextEntry(new ZipEntry(kv[i])); z.write(kv[i + 1].getBytes(StandardCharsets.UTF_8)); z.closeEntry(); } } return f; }

    @Test public void pathsStayInsideGame() {
        assertNull(s.resolve("/etc/passwd")); assertNull(s.resolve("/game/../saves/general")); assertNull(s.resolve("game/x"));
        assertEquals(new File(s.game, "a/b"), s.resolve("/game//a/./b"));
    }
    @Test public void savesRoundTripAndBackup() throws Exception {
        s.putSave("slot_1", "é😀"); s.putSave("../x.tmp", "odd"); s.putSave("general", "{}");
        assertEquals("é😀", s.loadSaves().get("slot_1")); assertEquals("odd", s.loadSaves().get("../x.tmp"));
        File out = tmp("b.zip"); s.exportSaves(Uri.fromFile(out)); s.putSave("slot_1", "changed"); s.importSaves(Uri.fromFile(out));
        assertEquals("é😀", s.loadSaves().get("slot_1"));
        s.removeSave("slot_1"); assertFalse(s.loadSaves().containsKey("slot_1"));
    }
    @Test public void importsPcSaves() throws Exception {
        File f = tmp("file__0.localstorage"); char[] big = new char[1700000]; Arrays.fill(big, 'é');
        try (SQLiteDatabase db = SQLiteDatabase.openOrCreateDatabase(f, null)) {
            db.execSQL("CREATE TABLE ItemTable (key TEXT UNIQUE ON CONFLICT REPLACE, value BLOB NOT NULL ON CONFLICT FAIL)");
            db.execSQL("INSERT INTO ItemTable VALUES(?,?)", new Object[]{"general", "{\"version\":3}".getBytes(StandardCharsets.UTF_16LE)});
            db.execSQL("INSERT INTO ItemTable VALUES(?,?)", new Object[]{"slot_5", new String(big).getBytes(StandardCharsets.UTF_16LE)});
        }
        assertEquals(2, s.importSaves(Uri.fromFile(f))); assertEquals("{\"version\":3}", s.loadSaves().get("general")); assertEquals(new String(big), s.loadSaves().get("slot_5"));
    }
    @Test public void rejectsBadZips() throws Exception {
        s.putSave("slot_1", "keep");
        try { s.importGameZip(Uri.fromFile(zip("n.zip", "a.txt", "x")), x -> {}); fail(); } catch (IOException e) { assertTrue(e.getMessage().contains("doesn't contain")); }
        try { s.importGameZip(Uri.fromFile(zip("e.zip", "G/compressed/codeNw.js", "1", "G/../../../evil", "x")), x -> {}); fail(); } catch (IOException e) { assertTrue(e.getMessage(), e.getMessage().contains("Unsafe")); }
        assertFalse(s.ready()); assertEquals("keep", s.loadSaves().get("slot_1"));
    }
    @Test public void modsAddedHereSurviveReimport() throws Exception {
        File g = zip("g.zip", "G/compressed/codeNw.js", "1", "G/Images/A.png", "p", "G/nw.exe", "no", "G/mods_ws/1_X/package.json", "{}");
        s.importGameZip(Uri.fromFile(g), x -> {}); assertTrue(s.ready()); assertFalse(new File(s.game, "nw.exe").exists());
        assertTrue(s.resolve("/game/images/a.PNG").isFile());
        assertEquals("My Mod", s.importMod(Uri.fromFile(zip("m.zip", "x/package.json", "\uFEFF{\"id\":\"my.mod\",\"name\":\"My Mod\",\"main\":\"./m.js\"}", "x/m.js", "1"))));
        s.importGameZip(Uri.fromFile(g), x -> {}); assertTrue(s.resolve("/game/mods/my_mod/m.js").isFile()); assertTrue(s.resolve("/game/mods_ws/1_X/package.json").isFile());
    }
    @Test public void realGameImports() throws Exception {
        String z = System.getProperty("game.zip", ""); assumeTrue(!z.isEmpty());
        s.importGameZip(Uri.fromFile(new File(z)), x -> {}); assertTrue(s.ready());
        assertEquals(11, new File(s.game, "mods_ws").list().length); assertTrue(new File(s.game, "mods/gdt-modAPI/modAPI.js").isFile());
        assertFalse(new File(s.game, "steamIntegration/greenworks-win.node").exists());
    }
    @Test public void screensOpen() throws Exception {
        s.importGameZip(Uri.fromFile(zip("g.zip", "compressed/codeNw.js", "1", "defaultBrowser.html", "<html><head></head></html>")), x -> {});
        Robolectric.buildActivity(MainActivity.class).setup().get();
        GameActivity a = Robolectric.buildActivity(GameActivity.class).setup().get(); assertFalse(a.isFinishing());
        a.dispatchKeyEvent(new KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_BUTTON_A)); a.dispatchKeyEvent(new KeyEvent(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_BUTTON_A));
        a.dispatchKeyEvent(new KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_BUTTON_B)); a.finish();
    }
}
