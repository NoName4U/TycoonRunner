package app.tycoonrunner;

import android.app.Activity;
import android.content.res.ColorStateList;
import android.graphics.*;
import android.graphics.drawable.*;
import android.view.*;
import android.widget.*;

/** The look shared by the app's own screens: black for OLED, with a white outline on whatever the controller has selected. */
abstract class Screen extends Activity {
    static final int TEXT = 0xFFF3EEE6, SOFT = 0xFFBFB2A3, SURFACE = 0xFF211B16, LINE = 0xFF3B3027, ORANGE = 0xFFFFA41C, INK = 0xFF3A2410, GREEN = 0xFF3DDC84;

    int dp(float v) { return Math.round(v * getResources().getDisplayMetrics().density); }
    LinearLayout column() { LinearLayout l = new LinearLayout(this); l.setOrientation(LinearLayout.VERTICAL); return l; }
    LinearLayout line() { LinearLayout l = new LinearLayout(this); l.setGravity(Gravity.CENTER_VERTICAL); return l; }
    TextView text(String t, int sp, int color) { TextView v = new TextView(this); v.setText(t); v.setTextSize(sp); v.setTextColor(color); return v; }
    TextView bold(String t, int sp, int color) { TextView v = text(t, sp, color); v.setTypeface(Typeface.DEFAULT_BOLD); return v; }
    static LinearLayout.LayoutParams wide() { return new LinearLayout.LayoutParams(-1, -2); }
    LinearLayout.LayoutParams gap(int top) { LinearLayout.LayoutParams p = wide(); p.topMargin = dp(top); return p; }

    private GradientDrawable box(int color, int radius, int stroke, int width) { GradientDrawable g = new GradientDrawable(); g.setColor(color); g.setCornerRadius(dp(radius)); if (width > 0) g.setStroke(dp(width), stroke); return g; }
    /** Makes a view tappable and selectable. */
    void press(View v, int color, int radius, Runnable r) {
        StateListDrawable s = new StateListDrawable(); s.addState(new int[]{android.R.attr.state_focused}, box(color, radius, Color.WHITE, 3)); s.addState(new int[0], box(color, radius, 0, 0));
        v.setBackground(new RippleDrawable(ColorStateList.valueOf(0x33FFFFFF), s, box(Color.WHITE, radius, 0, 0))); v.setDefaultFocusHighlightEnabled(false); v.setFocusable(true); v.setClickable(true); v.setOnClickListener(x -> r.run());
    }
    Button button(String t, Runnable r) {
        Button b = new Button(this); b.setText(t); b.setAllCaps(false); b.setTextSize(15); b.setTypeface(Typeface.DEFAULT_BOLD); b.setStateListAnimator(null); b.setMinHeight(dp(44)); b.setMinimumHeight(dp(44));
        b.setTextColor(new ColorStateList(new int[][]{{-android.R.attr.state_enabled}, {}}, new int[]{0xFF8B7D6E, TEXT})); press(b, SURFACE, 10, r); b.setPadding(dp(16), 0, dp(16), 0); return b;
    }
    /** A large button with a note on its right. */
    LinearLayout tile(String t, String note, boolean main, Runnable r) {
        LinearLayout l = line(); press(l, main ? ORANGE : SURFACE, 12, r); l.setPadding(dp(18), dp(8), dp(18), dp(8)); l.setMinimumHeight(dp(main ? 84 : 52));
        l.addView(bold(t, main ? 26 : 16, main ? INK : TEXT), new LinearLayout.LayoutParams(0, -2, 1)); if (!note.isEmpty()) l.addView(text(note, 14, main ? INK : SOFT)); l.setTag(t); return l;
    }
    LinearLayout card() { LinearLayout l = column(); l.setBackground(box(Color.BLACK, 12, LINE, 1)); l.setPadding(dp(18), dp(12), dp(18), dp(6)); return l; }
    View rule() { View v = new View(this); v.setBackgroundColor(LINE); v.setLayoutParams(new LinearLayout.LayoutParams(-1, Math.max(1, dp(1)))); return v; }
    /** A coloured dot: filled when something is working, hollow when it's off. */
    void dot(View v, int color) { GradientDrawable g = new GradientDrawable(); g.setShape(GradientDrawable.OVAL); if (color == 0) g.setStroke(dp(2), 0xFF8B7D6E); else g.setColor(color); v.setBackground(g); }
    /** An on/off or plain row for Settings. {@code on} is null for a plain one. */
    LinearLayout row(String t, String note, Boolean on, String end, Runnable r) {
        LinearLayout l = line(); press(l, Color.BLACK, 8, r); l.setPadding(dp(10), dp(6), dp(10), dp(6)); l.setMinimumHeight(dp(48)); l.setTag(t);
        LinearLayout c = column(); c.addView(text(t, 15, TEXT)); if (!note.isEmpty()) c.addView(text(note, 13, SOFT)); l.addView(c, new LinearLayout.LayoutParams(0, -2, 1)); if (!end.isEmpty()) l.addView(text(end, 14, SOFT));
        if (on != null) { Switch s = new Switch(this); s.setChecked(on); s.setClickable(false); s.setFocusable(false); s.setThumbTintList(ColorStateList.valueOf(on ? GREEN : 0xFFBFB2A3)); s.setTrackTintList(ColorStateList.valueOf(on ? GREEN : 0xFF8B7D6E)); s.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO); l.addView(s); l.setContentDescription(t + ", " + (on ? "on" : "off")); }
        return l;
    }
}
