package com.ioskeyboard.app;

import android.content.Context;
import android.content.SharedPreferences;

final class Prefs {
    static final String THEME = "theme", HAPTIC = "haptic", SOUND = "sound", AUTOCAP = "autocap",
            DOUBLE_SPACE = "dblspace", SUGGEST = "suggest", HEIGHT = "height", RECENT = "emoji_recent",
            BUBBLE = "bubble", BOTTOM = "bottom_pad", GLASS = "glass_transp", HAPTIC_STRENGTH = "haptic_strength2", HAPTIC_SOFT = "haptic_soft", HAPTIC_SHARP = "haptic_sharp", STABLE = "stable_color";
    static final int DEF_STRENGTH = 60, DEF_SOFT = 75, DEF_SHARP = 35;

    final SharedPreferences sp;

    Prefs(Context c) {
        sp = c.getSharedPreferences("settings", Context.MODE_PRIVATE);
    }

    int theme() { return sp.getInt(THEME, 0); }
    boolean haptic() { return sp.getBoolean(HAPTIC, true); }
    boolean sound() { return sp.getBoolean(SOUND, false); }
    boolean autoCap() { return sp.getBoolean(AUTOCAP, true); }
    boolean doubleSpace() { return sp.getBoolean(DOUBLE_SPACE, true); }
    boolean suggest() { return sp.getBoolean(SUGGEST, true); }
    boolean bubble() { return sp.getBoolean(BUBBLE, true); }
    /** keyboard height in percent, 60..130 */
    int height() { return sp.getInt(HEIGHT + "2", 88); }
    /** gap under the space row in dp, 0..48 */
    int bottom() { return sp.getInt(BOTTOM, 14); }
    /** background transparency in percent, 0..100 */
    /** haptic strength 0..100 */
    int hapticStrength() { return sp.getInt(HAPTIC_STRENGTH, DEF_STRENGTH); }
    /** haptic softness ("empuk") 0..100 */
    int hapticSoft() { return sp.getInt(HAPTIC_SOFT, DEF_SOFT); }
    /** haptic sharpness 0 = deep, 100 = crisp */
    int hapticSharp() { return sp.getInt(HAPTIC_SHARP, DEF_SHARP); }

    static boolean isHapticKey(String k) {
        return HAPTIC_STRENGTH.equals(k) || HAPTIC_SOFT.equals(k) || HAPTIC_SHARP.equals(k);
    }
    /** keep the keyboard colour stable regardless of the app behind it */
    boolean stableColor() { return sp.getBoolean(STABLE, true); }
    int glass() { return sp.getInt(GLASS, 70); }

    String recent() { return sp.getString(RECENT, ""); }
    void setRecent(String s) { sp.edit().putString(RECENT, s).apply(); }
}
