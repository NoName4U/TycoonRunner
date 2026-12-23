package app.tycoonrunner;

import android.content.Context;
import android.graphics.*;
import android.os.SystemClock;
import android.text.TextPaint;
import android.view.*;
import java.util.*;
import org.json.JSONObject;

/** The app's own keyboard, for touch and controllers. Fills the free screen, or sits over the bottom of the game. shim.js says what is being typed and makes the changes. */
@android.annotation.SuppressLint("ViewConstructor")
class Keyboard extends View {
    /** What the keys do to the text in the game. */
    interface Target { void type(String text); void delete(); void step(int by); void caret(int at); void done(); }
    private static final int NORMAL = 0, SPECIAL = 1, DONE = 2;
    private static final String SHIFT = "shift", DELETE = "delete", LAYER = "layer", LEFT = "left", RIGHT = "right", OK = "Done", SPACE = " ";
    private static class Key { final String id; final int row, kind; final RectF at; Key(String id, int row, int kind, RectF at) { this.id = id; this.row = row; this.kind = kind; this.at = at; } }

    private final Target target; private final boolean full; private final List<Key> keys = new ArrayList<>(); private final Map<Integer, Key> touches = new HashMap<>();
    private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG), line = new Paint(Paint.ANTI_ALIAS_FLAG); private final TextPaint ink = new TextPaint(Paint.ANTI_ALIAS_FLAG); private final RectF field = new RectF(), box = new RectF();
    private String label = "", value = "", look = ""; private int caret, max; private float u = 1, textAt; private boolean words, symbols, shift, shiftSet, locked, pad, hints; private long shiftAt, typedAt; private Key selected, pressed;
    // the colours of TAG Mod's dark or light look, or the original game's
    private int[] key, special, done; private int border, text, specialText, doneText, soft, fieldText, bar, outline; private float round;

    Keyboard(Context c, boolean full, boolean pad, Target target) {
        super(c); this.full = full; this.pad = pad; this.target = target; setBackgroundColor(Color.BLACK); setContentDescription("Keyboard"); line.setStyle(Paint.Style.STROKE); line.setStrokeJoin(Paint.Join.ROUND); line.setStrokeCap(Paint.Cap.ROUND);
        for (int id : InputDevice.getDeviceIds()) { InputDevice d = InputDevice.getDevice(id); if (d != null && d.supportsSource(InputDevice.SOURCE_GAMEPAD) && !d.isVirtual()) hints = true; }
        colours("dark");
    }
    /** The text as the game has it now. */
    void show(JSONObject o) {
        String l = o.optString("look", "dark"), v = o.optString("value"); int at = Math.max(0, Math.min(v.length(), o.optInt("caret"))); boolean moved = !v.equals(value) || at != caret || !o.optString("label").equals(label);
        words = o.optBoolean("words", true); label = o.optString("label"); max = o.optInt("max"); value = v; caret = at; if (!l.equals(look)) colours(l);
        if (moved || !shiftSet) { shiftSet = true; if (!locked && SystemClock.uptimeMillis() - typedAt > 500) shift = words && (at == 0 || v.charAt(at - 1) == ' ' || v.charAt(at - 1) == '\n'); }
        invalidate();
    }
    private void colours(String l) {
        look = l; boolean light = l.equals("light"), van = l.equals("van");
        key = van ? new int[]{0xFFFFFFFF, 0xFFFFFFFF} : light ? new int[]{0xFFFBFCFD, 0xFFE5EEF3} : new int[]{0xFF000000, 0xFF000000}; border = van ? 0xFFA4A4A4 : light ? 0 : 0xFF474B53; text = van ? 0xFF000000 : light ? 0xFF38424A : 0xFFDBE4EF;
        special = van ? new int[]{0xFFCDF4FF, 0xFF9FE6FF} : light ? new int[]{0xFFB9C4CB, 0xFFA3B0B8} : new int[]{0xFF474B53, 0xFF363940}; specialText = van ? 0xFF000000 : light ? 0xFF20282E : 0xFFDBE4EF;
        done = van ? new int[]{0xFFFFA62B, 0xFFF58220} : new int[]{0xFF57D68D, 0xFF27AE60}; doneText = van ? 0xFF000000 : 0xFF04210F; soft = van || light ? 0xFF56616A : 0xFF8A9398; fieldText = van ? 0xFF000000 : light ? 0xFF28323A : 0xFFFFFFFF;
        bar = van ? 0xFF000000 : light ? 0xFF0084B8 : 0xFF6DCFF6; outline = van ? 0xFFF58220 : light ? 0xFF6DCFF6 : 0xFFFFFFFF; round = van ? 2 : 7;
    }

    // ---- layout ----
    @Override protected void onSizeChanged(int w, int h, int ow, int oh) { layoutKeys(); }
    /** Sizes are in units of 1/600 of the height when full, and 1/352 over the game. */
    private void layoutKeys() {
        float w = getWidth(), h = getHeight(); String was = selected == null ? "g" : selected.id; int wasRow = selected == null ? -1 : selected.row; keys.clear(); selected = null; touches.clear(); if (w < 1 || h < 1) return;
        u = Math.min(h / (full ? 600 : 352), w / (full ? 640 : 700)); float side = Math.max(14 * u, (w - (full ? 1000 : 1065) * u) / 2), left = side, right = w - side;
        float top = (full ? 44 : 14) * u; field.set(left, top, right, top + (full ? 66 : 50) * u); float y = field.bottom + (full ? 14 : 10) * u, end = h - (hints ? full ? 46 : 42 : 14) * u, gap = (full ? 8 : 6) * u; boolean numbers = full;
        String[] rows = symbols ? full ? new String[]{"!?&:;.,-+=", "@#$%*()/\"", "éüöäñçß"} : new String[]{"1234567890", "!?&:-+.,#", "'\"@%$()"} : new String[]{"qwertyuiop", "asdfghjkl", "zxcvbnm"};
        float unit = (end - y - gap * (numbers ? 4 : 3)) / (numbers ? 4.72f : 4), g = 7 * u; int r = 0;
        if (numbers) { row(r++, "1234567890", left, right, y, unit * .72f, g); y += unit * .72f + gap; }
        row(r++, rows[0], left, right, y, unit, g); y += unit + gap; float half = (right - left - 9 * g) / 20; row(r++, rows[1], left + half + g / 2, right - half - g / 2, y, unit, g); y += unit + gap;
        float each = (right - left - 8 * g) / 10; add(SHIFT, r, SPECIAL, left, y, each * 1.5f, unit); row(r, rows[2], left + each * 1.5f + g, right - each * 1.5f - g, y, unit, g); add(DELETE, r++, SPECIAL, right - each * 1.5f, y, each * 1.5f, unit); y += unit + gap;
        String[] last = {LAYER, LEFT, SPACE, RIGHT, "'", OK}; float[] wide = {1.5f, 1, 4, 1, 1, 2.1f}; each = (right - left - 5 * g) / 10.6f; float x = left;
        for (int i = 0; i < last.length; i++) { add(last[i], r, i == 5 ? DONE : i == 2 || i == 4 ? NORMAL : SPECIAL, x, y, each * wide[i], unit); x += each * wide[i] + g; }
        for (Key k : keys) if (k.id.equals(was) && (wasRow < 0 || k.row == wasRow)) selected = k; if (selected == null) selected = keys.get(4);
    }
    private void row(int r, String s, float left, float right, float y, float h, float g) { float w = (right - left - g * (s.length() - 1)) / s.length(); for (int i = 0; i < s.length(); i++) add(s.substring(i, i + 1), r, NORMAL, left + i * (w + g), y, w, h); }
    private void add(String id, int row, int kind, float x, float y, float w, float h) { keys.add(new Key(id, row, kind, new RectF(x, y, x + w, y + h))); }

    // ---- drawing ----
    @Override protected void onDraw(Canvas c) {
        if (full) { style(17, 0xFFC1CEDF, Paint.Align.LEFT); c.drawText(label, field.left + 2 * u, 29 * u, ink); }
        shape(c, field, look.equals("dark") ? new int[]{0xFF000000, 0xFF000000} : key, look.equals("van") ? 0xFFFFCF7A : border);
        float in = field.left + 16 * u, end = field.right - 16 * u;
        if (max > 0) { style(full ? 17 : 15, soft, Paint.Align.RIGHT); String n = value.length() + " of " + max; c.drawText(n, end, middle(field), ink); end -= ink.measureText(n) + 16 * u; }
        if (!full) { style(16, soft, Paint.Align.LEFT); c.drawText(label, in, middle(field), ink); in += ink.measureText(label) + 16 * u; }
        style(full ? 30 : 25, fieldText, Paint.Align.LEFT); String v = value.replace('\n', ' '); float before = ink.measureText(v, 0, caret); textAt = in - Math.max(0, before - (end - in) + 4 * u); c.save(); c.clipRect(in, field.top, end, field.bottom); c.drawText(v, textAt, middle(field), ink);
        fill.setShader(null); fill.setColor(bar); float x = textAt + before + 1.5f * u, tall = (full ? 18 : 15) * u; c.drawRect(x, field.centerY() - tall, x + 3 * u, field.centerY() + tall, fill); c.restore();
        for (Key k : keys) {
            boolean down = k == pressed || touches.containsValue(k); shape(c, k.at, k.kind == DONE ? done : k.kind == SPECIAL ? special : key, k.kind == NORMAL ? border : 0);
            if (down || k.id.equals(SHIFT) && (shift || locked)) { fill.setShader(null); fill.setColor(look.equals("dark") ? 0x55FFFFFF : 0x33000000); c.drawRoundRect(k.at, round * u, round * u, fill); }
            face(c, k);
            if (pad && k == selected) { line.setColor(outline); line.setStrokeWidth(4 * u); box.set(k.at); box.inset(-3 * u, -3 * u); c.drawRoundRect(box, (round + 3) * u, (round + 3) * u, line); }
        }
        if (hints) hint(c);
    }
    private void style(float size, int color, Paint.Align a) { ink.setTextSize(size * u); ink.setColor(color); ink.setTextAlign(a); }
    private float middle(RectF r) { return r.centerY() - (ink.ascent() + ink.descent()) / 2; }
    private void shape(Canvas c, RectF r, int[] color, int edge) {
        fill.setColor(0xFF000000); fill.setShader(new LinearGradient(0, r.top, 0, r.bottom, color[0], color[1], Shader.TileMode.CLAMP)); c.drawRoundRect(r, round * u, round * u, fill);
        if (edge != 0) { float w = (look.equals("van") ? 2 : 1) * u; line.setColor(edge); line.setStrokeWidth(w); box.set(r); box.inset(w / 2, w / 2); c.drawRoundRect(box, round * u, round * u, line); }
    }
    private String letter(Key k) { return shift && k.kind == NORMAL && k.id.length() == 1 && !k.id.equals("ß") ? k.id.toUpperCase(Locale.ROOT) : k.id; }
    private void face(Canvas c, Key k) {
        float x = k.at.centerX(), y = k.at.centerY(); int color = k.kind == DONE ? doneText : k.kind == SPECIAL ? specialText : text; line.setColor(color); line.setStrokeWidth(2.3f * u); Path p = new Path();
        switch (k.id) {
            case SHIFT: p.moveTo(x, y - 11 * u); p.lineTo(x + 11 * u, y); p.lineTo(x + 5 * u, y); p.lineTo(x + 5 * u, y + 9 * u); p.lineTo(x - 5 * u, y + 9 * u); p.lineTo(x - 5 * u, y); p.lineTo(x - 11 * u, y); p.close(); if (locked) { p.moveTo(x - 6 * u, y + 14 * u); p.lineTo(x + 6 * u, y + 14 * u); } c.drawPath(p, line); return;
            case DELETE: p.moveTo(x - 7 * u, y - 10 * u); p.lineTo(x + 15 * u, y - 10 * u); p.lineTo(x + 15 * u, y + 10 * u); p.lineTo(x - 7 * u, y + 10 * u); p.lineTo(x - 16 * u, y); p.close(); p.moveTo(x, y - 4 * u); p.lineTo(x + 8 * u, y + 4 * u); p.moveTo(x + 8 * u, y - 4 * u); p.lineTo(x, y + 4 * u); c.drawPath(p, line); return;
            case LEFT: case RIGHT: float d = k.id.equals(LEFT) ? -4 * u : 4 * u; p.moveTo(x - d, y - 8 * u); p.lineTo(x + d, y); p.lineTo(x - d, y + 8 * u); c.drawPath(p, line); return;
        }
        String s = k.id.equals(LAYER) ? symbols ? "abc" : full ? "!?&" : "123" : k.id.equals(SPACE) ? "space" : letter(k);
        style(s.length() > 1 ? 20 : k.at.height() < 66 * u && full ? 22 : full ? 29 : 25, color, Paint.Align.CENTER); c.drawText(s, x, middle(k.at), ink);
    }
    private void hint(Canvas c) {
        String[] b = {"A", "B", "X", "Y", "Start"}, t = {"Type", "Delete", "Space", "Capitals", "Done"}; style(15, 0xFFC1CEDF, Paint.Align.LEFT); float all = 24 * u * (b.length - 1), y = getHeight() - 22 * u; float[] w = new float[b.length];
        for (int i = 0; i < b.length; i++) { w[i] = Math.max(24 * u, ink.measureText(b[i]) + 16 * u); all += w[i] + 7 * u + ink.measureText(t[i]); }
        float x = (getWidth() - all) / 2; line.setColor(0xFFC1CEDF); line.setStrokeWidth(1.5f * u);
        for (int i = 0; i < b.length; i++) { box.set(x, y - 12 * u, x + w[i], y + 12 * u); c.drawRoundRect(box, 12 * u, 12 * u, line); ink.setTextAlign(Paint.Align.CENTER); c.drawText(b[i], box.centerX(), middle(box), ink); ink.setTextAlign(Paint.Align.LEFT); x += w[i] + 7 * u; c.drawText(t[i], x, middle(box), ink); x += ink.measureText(t[i]) + 24 * u; }
    }

    // ---- touch ----
    private Key near(float x, float y) { Key best = null; float d = 30 * u; for (Key k : keys) { float e = (float) Math.hypot(Math.max(0, Math.max(k.at.left - x, x - k.at.right)), Math.max(0, Math.max(k.at.top - y, y - k.at.bottom))); if (e < d) { d = e; best = k; } } return best; }
    @android.annotation.SuppressLint("ClickableViewAccessibility") @Override public boolean onTouchEvent(MotionEvent e) {
        int i = e.getActionIndex(), id = e.getPointerId(i); float x = e.getX(i), y = e.getY(i);
        switch (e.getActionMasked()) {
            case MotionEvent.ACTION_DOWN: case MotionEvent.ACTION_POINTER_DOWN:
                pad = false; if (field.contains(x, y)) { ink.setTextSize((full ? 30 : 25) * u); int at = 0; float d = Float.MAX_VALUE; String v = value.replace('\n', ' '); for (int n = 0; n <= v.length(); n++) { float m = Math.abs(textAt + ink.measureText(v, 0, n) - x); if (m < d) { d = m; at = n; } } target.caret(at); break; }
                Key k = near(x, y); if (k == null) break; touches.put(id, k); performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP); if (k.kind != DONE) { press(k); hold(k); } break; // letters count as soon as they are touched, so fast typing keeps up
            case MotionEvent.ACTION_UP: case MotionEvent.ACTION_POINTER_UP: Key up = touches.remove(id); removeCallbacks(repeat); if (up != null && up.kind == DONE && near(x, y) == up) press(up); break;
            case MotionEvent.ACTION_CANCEL: touches.clear(); removeCallbacks(repeat); break;
        }
        invalidate(); return true;
    }
    private Runnable again; private final Runnable repeat = new Runnable() { @Override public void run() { if (again == null) return; again.run(); postDelayed(this, 60); } };
    private void hold(Key k) { removeCallbacks(repeat); if (!k.id.equals(DELETE) && !k.id.equals(LEFT) && !k.id.equals(RIGHT)) return; again = () -> press(k); postDelayed(repeat, 400); }
    @Override protected void onDetachedFromWindow() { super.onDetachedFromWindow(); again = null; removeCallbacks(repeat); }
    private void press(Key k) {
        switch (k.id) {
            case SHIFT: shift(); break; case DELETE: typedAt = 0; target.delete(); break; case LEFT: target.step(-1); break; case RIGHT: target.step(1); break; case OK: target.done(); break;
            case LAYER: symbols = !symbols; layoutKeys(); break;
            default: type(letter(k));
        }
        invalidate();
    }
    /** Capitals change here straight away: the game's answer comes too late for fast typing. */
    private void type(String s) { target.type(s); typedAt = SystemClock.uptimeMillis(); if (!locked) shift = words && s.equals(SPACE); }
    /** Once for one letter, twice quickly to keep capitals on. */
    private void shift() { long t = SystemClock.uptimeMillis(); if (locked) { locked = shift = false; } else if (t - shiftAt < 400) locked = shift = true; else shift = !shift; shiftAt = t; }

    // ---- controller ----
    /** Whether the keyboard used the button. */
    boolean button(int code, boolean down, int repeats) {
        boolean first = down && repeats == 0; if (down) { pad = true; invalidate(); }
        switch (code) {
            case KeyEvent.KEYCODE_BUTTON_A: if (first && selected != null) { pressed = selected; press(selected); } else if (!down) pressed = null; else if (selected != null && (selected.id.equals(DELETE) || selected.id.equals(LEFT) || selected.id.equals(RIGHT))) press(selected); invalidate(); return true;
            case KeyEvent.KEYCODE_BUTTON_B: if (first && value.isEmpty()) target.done(); else if (down) { typedAt = 0; target.delete(); } return true;
            case KeyEvent.KEYCODE_BUTTON_X: if (down) type(" "); return true;
            case KeyEvent.KEYCODE_BUTTON_Y: if (first) shift(); return true;
            case KeyEvent.KEYCODE_BUTTON_START: if (first) target.done(); return true;
            case KeyEvent.KEYCODE_BUTTON_L1: if (down) target.step(-1); return true;
            case KeyEvent.KEYCODE_BUTTON_R1: if (down) target.step(1); return true;
        }
        return false;
    }
    /** Moves the outline to the next key that way, wrapping around the edges. */
    void move(int dx, int dy) {
        pad = true; Key s = selected; if (s == null) return; Key best = null; float score = Float.MAX_VALUE; int rows = keys.get(keys.size() - 1).row + 1, row = Math.floorMod(s.row + dy, rows);
        if (dx != 0) { List<Key> r = new ArrayList<>(); for (Key k : keys) if (k.row == s.row) r.add(k); r.sort((a, b) -> Float.compare(a.at.left, b.at.left)); best = r.get(Math.floorMod(r.indexOf(s) + dx, r.size())); }
        else for (Key k : keys) if (k.row == row) { float d = Math.max(0, Math.max(k.at.left - s.at.centerX(), s.at.centerX() - k.at.right)) * 10 + Math.abs(k.at.centerX() - s.at.centerX()) * .1f; if (d < score) { score = d; best = k; } }
        if (best != null) selected = best; invalidate();
    }
}
