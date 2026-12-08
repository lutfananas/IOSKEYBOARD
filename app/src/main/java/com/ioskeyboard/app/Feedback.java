package com.ioskeyboard.app;

import android.content.ContentResolver;
import android.content.Context;
import android.media.AudioManager;
import android.os.Build;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.Process;
import android.os.VibrationAttributes;
import android.os.VibrationEffect;
import android.os.Vibrator;
import android.os.VibratorManager;
import android.os.vibrator.VibratorEnvelopeEffectInfo;
import android.provider.Settings;

/**
 * Small software haptic engine. Every key tap is synthesised from three user parameters:
 * <ul>
 *   <li><b>strength</b>  – peak intensity</li>
 *   <li><b>softness</b>  – "cushion": slower attack, longer fading tail, softer primitives</li>
 *   <li><b>sharpness</b> – crisp/high (like a click) vs. deep/low (like a muffled thump)</li>
 * </ul>
 * and rendered with the best method the phone's motor supports:
 * <ol>
 *   <li>Android 16+ envelope effects (true intensity + sharpness curve over time)</li>
 *   <li>haptic primitives (LOW_TICK / TICK / CLICK, plus a THUD body for very soft settings)</li>
 *   <li>an amplitude waveform drawn in ~3 ms steps (attack ramp + exponential decay)</li>
 *   <li>predefined effects</li>
 * </ol>
 * Each key type gets its own character: letters light, delete firmer, space / return with
 * more body, long-press popups a soft "pop".
 */
final class Feedback {
    static final int KEY = 0, DELETE = 1, SPACE = 2, RETURN = 3, POP = 4;
    private static final int TYPES = 5;

    static final int ENGINE_NONE = 0, ENGINE_ENVELOPE = 1, ENGINE_PRIMITIVE = 2, ENGINE_WAVEFORM = 3,
            ENGINE_BASIC = 4;

    //                                   KEY    DEL    SPACE  RET    POP
    private static final float[] GAIN = {1.00f, 1.12f, 1.00f, 1.10f, 1.25f};
    private static final float[] BODY = {1.00f, 0.90f, 1.35f, 1.50f, 1.90f};
    private static final float[] DARK = {0.00f, -0.05f, 0.12f, 0.15f, 0.20f};

    private final Context ctx;
    private final Vibrator vib;
    private final AudioManager am;
    private final VibrationEffect[] fx = new VibrationEffect[TYPES];
    private Object attrs; // VibrationAttributes on API 33+
    volatile boolean haptic = true, sound = false;
    private volatile int engine = ENGINE_NONE;
    private int pStrength = -1, pSoft = -1, pSharp = -1;
    private volatile boolean silent;

    /** Vibrator / audio calls are binder IPC; keep them off the UI thread so typing never stalls. */
    private final HandlerThread thread = new HandlerThread("kb-fx", Process.THREAD_PRIORITY_URGENT_DISPLAY);
    private final Handler fxh;
    private final Runnable[] jobs = new Runnable[TYPES];

    Feedback(Context c) {
        ctx = c.getApplicationContext();
        Vibrator v;
        if (Build.VERSION.SDK_INT >= 31) {
            VibratorManager vm = (VibratorManager) c.getSystemService(Context.VIBRATOR_MANAGER_SERVICE);
            v = vm != null ? vm.getDefaultVibrator() : null;
        } else {
            v = (Vibrator) c.getSystemService(Context.VIBRATOR_SERVICE);
        }
        vib = (v != null && v.hasVibrator()) ? v : null;
        am = (AudioManager) c.getSystemService(Context.AUDIO_SERVICE);

        thread.start();
        fxh = new Handler(thread.getLooper());
        for (int i = 0; i < TYPES; i++) {
            final int t = i;
            jobs[i] = () -> playNow(t);
        }
        setParams(Prefs.DEF_STRENGTH, Prefs.DEF_SOFT, Prefs.DEF_SHARP);
    }

    /** All values 0..100. Rebuilds the effects (off the UI thread) only when something changed. */
    void setParams(int strength, int soft, int sharp) {
        strength = clampI(strength);
        soft = clampI(soft);
        sharp = clampI(sharp);
        if (strength == pStrength && soft == pSoft && sharp == pSharp) return;
        pStrength = strength;
        pSoft = soft;
        pSharp = sharp;
        silent = strength == 0;
        final float s = strength / 100f, f = soft / 100f, h = sharp / 100f;
        fxh.post(() -> build(s, f, h));
    }

    int engine() {
        if (vib == null) return ENGINE_NONE;
        if (engine != ENGINE_NONE) return engine;
        if (Build.VERSION.SDK_INT >= 36 && vib.areEnvelopeEffectsSupported()) return ENGINE_ENVELOPE;
        if (Build.VERSION.SDK_INT >= 30 && vib.areAllPrimitivesSupported(
                VibrationEffect.Composition.PRIMITIVE_TICK, VibrationEffect.Composition.PRIMITIVE_CLICK))
            return ENGINE_PRIMITIVE;
        if (vib.hasAmplitudeControl()) return ENGINE_WAVEFORM;
        return ENGINE_BASIC;
    }

    private void build(float s, float f, float h) {
        if (vib == null) return;
        int eng = ENGINE_BASIC;
        for (int t = 0; t < TYPES; t++) {
            float peak = clamp((0.12f + 0.88f * s) * GAIN[t]);
            float sharp = clamp(h - DARK[t] - 0.2f * f);
            float body = BODY[t];
            VibrationEffect e = null;
            int used = ENGINE_BASIC;
            if (Build.VERSION.SDK_INT >= 36) {
                e = envelope(peak, sharp, f, body);
                if (e != null) used = ENGINE_ENVELOPE;
            }
            if (e == null && Build.VERSION.SDK_INT >= 30) {
                e = primitive(t, peak, sharp, f, body);
                if (e != null) used = ENGINE_PRIMITIVE;
            }
            if (e == null && vib.hasAmplitudeControl()) {
                e = waveform(peak, sharp, f, body);
                used = ENGINE_WAVEFORM;
            }
            if (e == null) {
                if (Build.VERSION.SDK_INT >= 29) {
                    e = VibrationEffect.createPredefined(t >= RETURN || f > 0.6f
                            ? VibrationEffect.EFFECT_CLICK : VibrationEffect.EFFECT_TICK);
                } else {
                    e = VibrationEffect.createOneShot(10, VibrationEffect.DEFAULT_AMPLITUDE);
                }
                used = ENGINE_BASIC;
            }
            fx[t] = e;
            if (t == KEY) eng = used;
        }
        engine = eng;
        if (Build.VERSION.SDK_INT >= 33) {
            // USAGE_TOUCH follows the system touch-feedback intensity (like iOS), unless the user
            // switched system touch haptics off – then it would be muted, so play it as a plain effect
            ContentResolver cr = ctx.getContentResolver();
            boolean sysTouch = Settings.System.getInt(cr, Settings.System.HAPTIC_FEEDBACK_ENABLED, 1) != 0;
            attrs = sysTouch ? VibrationAttributes.createForUsage(VibrationAttributes.USAGE_TOUCH) : null;
        }
    }

    // ---------------------------------------------------------------- 1) envelope (Android 16+)

    private VibrationEffect envelope(float peak, float sharp, float f, float body) {
        try {
            if (!vib.areEnvelopeEffectsSupported()) return null;
            VibratorEnvelopeEffectInfo info = vib.getEnvelopeEffectInfo();
            long minCp = Math.max(1, info.getMinControlPointDurationMillis());
            long maxCp = Math.max(minCp, info.getMaxControlPointDurationMillis());
            // soft = slow rise + long fade, like pressing into a cushion
            long attack = clampL(Math.round(lerp(2f, 10f, f)), minCp, maxCp);
            float decay = lerp(9f, 46f, f) * body;
            long d1 = clampL(Math.round(decay * 0.35f), minCp, maxCp);
            long d2 = clampL(Math.round(decay * 0.65f), minCp, maxCp);
            long max = info.getMaxDurationMillis();
            if (max > 0 && attack + d1 + d2 > max) {
                float k = max / (float) (attack + d1 + d2);
                attack = Math.max(minCp, (long) (attack * k));
                d1 = Math.max(minCp, (long) (d1 * k));
                d2 = Math.max(minCp, (long) (d2 * k));
            }
            return new VibrationEffect.BasicEnvelopeBuilder()
                    .setInitialSharpness(sharp)
                    .addControlPoint(peak, sharp, attack)
                    .addControlPoint(peak * lerp(0.35f, 0.55f, f), sharp * 0.85f, d1)
                    .addControlPoint(0f, sharp * 0.7f, d2)
                    .build();
        } catch (Throwable t) {
            return null;
        }
    }

    // ---------------------------------------------------------------- 2) primitives

    private VibrationEffect primitive(int type, float peak, float sharp, float f, float body) {
        try {
            final int TICK = VibrationEffect.Composition.PRIMITIVE_TICK;
            final int CLICK = VibrationEffect.Composition.PRIMITIVE_CLICK;
            if (!vib.areAllPrimitivesSupported(TICK, CLICK)) return null;
            boolean low = Build.VERSION.SDK_INT >= 31
                    && vib.areAllPrimitivesSupported(VibrationEffect.Composition.PRIMITIVE_LOW_TICK);
            boolean thud = Build.VERSION.SDK_INT >= 31
                    && vib.areAllPrimitivesSupported(VibrationEffect.Composition.PRIMITIVE_THUD);

            VibrationEffect.Composition c = VibrationEffect.startComposition();
            // pick the "head" of the tap: soft → LOW_TICK, crisp → TICK, in between → gentle CLICK
            if (low && (f > 0.55f || sharp < 0.3f)) {
                c.addPrimitive(VibrationEffect.Composition.PRIMITIVE_LOW_TICK, clamp(peak * 1.05f));
            } else if (sharp > 0.6f || f < 0.25f) {
                c.addPrimitive(TICK, clamp(peak * 0.8f));
            } else {
                c.addPrimitive(CLICK, clamp(peak * 0.55f));
            }
            // cushion: a faint, deep THUD tail adds the "empuk" body on soft settings
            float tail = (f - 0.45f) / 0.55f * body * peak * 0.32f;
            if (thud && tail > 0.03f && (type != KEY || f > 0.7f)) {
                c.addPrimitive(VibrationEffect.Composition.PRIMITIVE_THUD, clamp(tail), 0);
            }
            return c.compose();
        } catch (Throwable t) {
            return null;
        }
    }

    // ---------------------------------------------------------------- 3) amplitude waveform

    private static VibrationEffect waveform(float peak, float sharp, float f, float body) {
        final int step = 3; // ms
        int attackSteps = Math.max(1, Math.round(lerp(1f, 3.4f, f)));
        int decaySteps = Math.max(2, Math.round(lerp(2.5f, 13f, f) * body));
        int n = attackSteps + decaySteps;
        long[] tm = new long[n];
        int[] amp = new int[n];
        float top = 255f * peak;
        // sharper = faster drop-off (feels like a click), softer = slow fade (feels padded)
        float fall = lerp(1.2f, 3.4f, sharp);
        for (int i = 0; i < n; i++) {
            tm[i] = step;
            float a;
            if (i < attackSteps) {
                float x = (i + 1f) / attackSteps;
                a = x * x * (3f - 2f * x); // smoothstep rise
            } else {
                float x = (i - attackSteps + 1f) / decaySteps;
                a = (float) Math.exp(-fall * x * 2.2f) * (1f - x * 0.15f);
            }
            amp[i] = Math.max(0, Math.min(255, Math.round(top * a)));
        }
        amp[n - 1] = 0;
        return VibrationEffect.createWaveform(tm, amp, -1);
    }

    // ---------------------------------------------------------------- playback

    void play(int type) {
        if (!haptic && !sound) return;
        fxh.post(jobs[type < 0 || type >= TYPES ? 0 : type]);
    }

    void quit() {
        thread.quitSafely();
    }

    private void playNow(int type) {
        if (haptic && vib != null && !silent) {
            VibrationEffect e = fx[type];
            if (e != null) {
                try {
                    if (Build.VERSION.SDK_INT >= 33 && attrs != null) vib.vibrate(e, (VibrationAttributes) attrs);
                    else vib.vibrate(e);
                } catch (Throwable ignored) {
                }
            }
        }
        if (sound && am != null) {
            int s;
            switch (type) {
                case DELETE: s = AudioManager.FX_KEYPRESS_DELETE; break;
                case SPACE: s = AudioManager.FX_KEYPRESS_SPACEBAR; break;
                case RETURN: s = AudioManager.FX_KEYPRESS_RETURN; break;
                default: s = AudioManager.FX_KEYPRESS_STANDARD;
            }
            am.playSoundEffect(s, 0.5f);
        }
    }

    static String engineName(int e) {
        switch (e) {
            case ENGINE_ENVELOPE: return "Envelope (Android 16) — paling halus";
            case ENGINE_PRIMITIVE: return "Primitif motor linear — halus";
            case ENGINE_WAVEFORM: return "Waveform sintetis — cukup halus";
            case ENGINE_BASIC: return "Dasar — motor tidak mendukung efek halus";
            default: return "Tidak ada motor getar";
        }
    }

    private static float lerp(float a, float b, float t) {
        return a + (b - a) * t;
    }

    private static float clamp(float v) {
        return v < 0f ? 0f : v > 1f ? 1f : v;
    }

    private static int clampI(int v) {
        return v < 0 ? 0 : v > 100 ? 100 : v;
    }

    private static long clampL(long v, long lo, long hi) {
        return v < lo ? lo : v > hi ? hi : v;
    }
}
