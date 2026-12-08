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
import android.provider.Settings;

/**
 * iOS-like key haptics: a very short, crisp "tick" for letters, slightly firmer ticks for delete,
 * a rounder tap for space / return and a soft "pop" for long-press popups. Uses the linear motor's
 * haptic primitives where available (ColorOS / OxygenOS X-axis motors support them), so taps feel
 * clean instead of buzzy.
 */
final class Feedback {
    static final int KEY = 0, DELETE = 1, SPACE = 2, RETURN = 3, POP = 4;
    private static final int TYPES = 5;

    private final Context ctx;
    private final Vibrator vib;
    private final AudioManager am;
    private final VibrationEffect[] fx = new VibrationEffect[TYPES];
    private Object attrs; // VibrationAttributes on API 33+
    volatile boolean haptic = true, sound = false;
    private int strength = -1;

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
        setStrength(60);
    }

    /** 0..100; rebuilds the effects only when it changes. */
    void setStrength(int s) {
        s = Math.max(0, Math.min(100, s));
        if (s == strength) return;
        strength = s;
        final int st = s;
        fxh.post(() -> build(st));
    }

    private void build(int s) {
        if (vib == null) return;
        // 60 = default iOS-like feel; 0 = barely there; 100 = firm
        float k = 0.25f + 1.25f * (s / 100f);
        if (Build.VERSION.SDK_INT >= 30 && vib.areAllPrimitivesSupported(
                VibrationEffect.Composition.PRIMITIVE_TICK, VibrationEffect.Composition.PRIMITIVE_CLICK)) {
            fx[KEY] = prim(VibrationEffect.Composition.PRIMITIVE_TICK, 0.55f * k);
            fx[DELETE] = prim(VibrationEffect.Composition.PRIMITIVE_TICK, 0.68f * k);
            fx[SPACE] = prim(VibrationEffect.Composition.PRIMITIVE_CLICK, 0.30f * k);
            fx[RETURN] = prim(VibrationEffect.Composition.PRIMITIVE_CLICK, 0.42f * k);
            fx[POP] = prim(VibrationEffect.Composition.PRIMITIVE_CLICK, 0.62f * k);
        } else if (vib.hasAmplitudeControl()) {
            // very short pulses read as a "tick" on linear motors; longer ones feel buzzy
            fx[KEY] = shot(7, 0.38f * k);
            fx[DELETE] = shot(8, 0.46f * k);
            fx[SPACE] = shot(9, 0.40f * k);
            fx[RETURN] = shot(10, 0.48f * k);
            fx[POP] = shot(12, 0.60f * k);
        } else if (Build.VERSION.SDK_INT >= 29) {
            VibrationEffect tick = VibrationEffect.createPredefined(VibrationEffect.EFFECT_TICK);
            VibrationEffect click = VibrationEffect.createPredefined(VibrationEffect.EFFECT_CLICK);
            fx[KEY] = fx[DELETE] = fx[SPACE] = tick;
            fx[RETURN] = fx[POP] = click;
        } else {
            VibrationEffect e = VibrationEffect.createOneShot(10, VibrationEffect.DEFAULT_AMPLITUDE);
            for (int i = 0; i < TYPES; i++) fx[i] = e;
        }
        if (Build.VERSION.SDK_INT >= 33) {
            // USAGE_TOUCH follows the system "touch feedback" intensity, like the iOS keyboard does,
            // but only if the user hasn't switched system touch haptics off (otherwise it'd be silent)
            ContentResolver cr = ctx.getContentResolver();
            boolean sysTouch = Settings.System.getInt(cr, Settings.System.HAPTIC_FEEDBACK_ENABLED, 1) != 0;
            attrs = sysTouch ? VibrationAttributes.createForUsage(VibrationAttributes.USAGE_TOUCH) : null;
        }
    }

    private static VibrationEffect prim(int id, float scale) {
        return VibrationEffect.startComposition()
                .addPrimitive(id, Math.max(0.05f, Math.min(1f, scale))).compose();
    }

    private static VibrationEffect shot(long ms, float amp) {
        int a = Math.max(1, Math.min(255, Math.round(255 * amp)));
        return VibrationEffect.createOneShot(ms, a);
    }

    void play(int type) {
        if (!haptic && !sound) return;
        fxh.post(jobs[type < 0 || type >= TYPES ? 0 : type]);
    }

    void quit() {
        thread.quitSafely();
    }

    private void playNow(int type) {
        if (haptic && vib != null && strength > 0) {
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
}
