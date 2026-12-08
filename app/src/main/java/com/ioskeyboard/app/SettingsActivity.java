package com.ioskeyboard.app;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.os.Build;
import android.os.Bundle;
import android.provider.Settings;
import android.view.inputmethod.InputMethodInfo;
import android.view.inputmethod.InputMethodManager;
import android.widget.Button;
import android.widget.CompoundButton;
import android.widget.RadioGroup;
import android.widget.SeekBar;
import android.widget.Switch;
import android.widget.TextView;

public final class SettingsActivity extends Activity {
    private Prefs prefs;
    private TextView stEnable, stSelect;
    private Button btnSelect;

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        setContentView(R.layout.activity_settings);
        prefs = new Prefs(this);
        SharedPreferences sp = prefs.sp;

        stEnable = findViewById(R.id.stEnable);
        stSelect = findViewById(R.id.stSelect);
        btnSelect = findViewById(R.id.btnSelect);

        findViewById(R.id.btnEnable).setOnClickListener(v ->
                startActivity(new Intent(Settings.ACTION_INPUT_METHOD_SETTINGS)));
        btnSelect.setOnClickListener(v -> {
            InputMethodManager imm = (InputMethodManager) getSystemService(Context.INPUT_METHOD_SERVICE);
            if (imm != null) imm.showInputMethodPicker();
        });

        RadioGroup theme = findViewById(R.id.theme);
        int t = prefs.theme();
        theme.check(t == 1 ? R.id.thLight : t == 2 ? R.id.thDark : R.id.thAuto);
        theme.setOnCheckedChangeListener((g, id) -> sp.edit().putInt(Prefs.THEME,
                id == R.id.thLight ? 1 : id == R.id.thDark ? 2 : 0).apply());

        slider(R.id.height, R.id.heightLabel, Prefs.HEIGHT + "2", 60, 130, prefs.height(),
                "Tinggi keyboard / tombol: %d%%");
        slider(R.id.bottom, R.id.bottomLabel, Prefs.BOTTOM, 0, 48, prefs.bottom(),
                "Jarak spasi ke tepi bawah: %d dp");
        slider(R.id.glass, R.id.glassLabel, Prefs.GLASS, 0, 100, prefs.glass(),
                "Transparansi blur: %d%%");

        setupHaptics();
        bind(R.id.swBubble, Prefs.BUBBLE, prefs.bubble());
        bind(R.id.swStable, Prefs.STABLE, prefs.stableColor());
        bind(R.id.swHaptic, Prefs.HAPTIC, prefs.haptic());
        bind(R.id.swSound, Prefs.SOUND, prefs.sound());
        bind(R.id.swCaps, Prefs.AUTOCAP, prefs.autoCap());
        bind(R.id.swDot, Prefs.DOUBLE_SPACE, prefs.doubleSpace());
        bind(R.id.swSuggest, Prefs.SUGGEST, prefs.suggest());
    }

    private Feedback fb;
    private SeekBar sStrength, sSoft, sSharp;
    private long lastPreview;

    /** Haptic engine card: its own Feedback instance, so changes can be felt right here. */
    private void setupHaptics() {
        fb = new Feedback(this);
        fb.sound = false;
        sStrength = slider(R.id.hapticStrength, R.id.hapticLabel, Prefs.HAPTIC_STRENGTH, 0, 100,
                prefs.hapticStrength(), "Kekuatan: %d%%");
        sSoft = slider(R.id.hapticSoft, R.id.softLabel, Prefs.HAPTIC_SOFT, 0, 100,
                prefs.hapticSoft(), "Keempukan: %d%%");
        sSharp = slider(R.id.hapticSharp, R.id.sharpLabel, Prefs.HAPTIC_SHARP, 0, 100,
                prefs.hapticSharp(), "Ketajaman (dalam ↔ renyah): %d%%");
        applyHaptics(false);
        TextView eng = findViewById(R.id.engineLabel);
        eng.postDelayed(() -> eng.setText("Mesin haptic: " + Feedback.engineName(fb.engine())), 150);

        // strength, softness, sharpness
        preset(R.id.pEmpuk, 60, 80, 30);
        preset(R.id.pIos, 55, 30, 70);
        preset(R.id.pMewah, 72, 65, 15);
        preset(R.id.pTajam, 50, 5, 95);

        test(R.id.tKey, Feedback.KEY);
        test(R.id.tDel, Feedback.DELETE);
        test(R.id.tSpace, Feedback.SPACE);
        test(R.id.tPop, Feedback.POP);
    }

    private void preset(int id, int strength, int soft, int sharp) {
        findViewById(id).setOnClickListener(v -> {
            prefs.sp.edit().putInt(Prefs.HAPTIC_STRENGTH, strength).putInt(Prefs.HAPTIC_SOFT, soft)
                    .putInt(Prefs.HAPTIC_SHARP, sharp).apply();
            sStrength.setProgress(strength);
            sSoft.setProgress(soft);
            sSharp.setProgress(sharp);
            applyHaptics(true);
        });
    }

    @android.annotation.SuppressLint("ClickableViewAccessibility")
    private void test(int id, int type) {
        findViewById(id).setOnTouchListener((v, e) -> {
            // fire on touch-down, exactly like the keyboard does
            if (e.getActionMasked() == android.view.MotionEvent.ACTION_DOWN) fb.play(type);
            return false;
        });
    }

    private void applyHaptics(boolean preview) {
        if (fb == null) return;
        fb.haptic = true;
        fb.setParams(prefs.hapticStrength(), prefs.hapticSoft(), prefs.hapticSharp());
        long now = android.os.SystemClock.uptimeMillis();
        if (preview && now - lastPreview > 70) {
            lastPreview = now;
            fb.play(Feedback.KEY);
        }
    }

    @Override
    protected void onDestroy() {
        if (fb != null) fb.quit();
        super.onDestroy();
    }

    private SeekBar slider(int seekId, int labelId, String key, int min, int max, int value, String fmt) {
        SeekBar bar = findViewById(seekId);
        TextView label = findViewById(labelId);
        bar.setMax(max - min);
        bar.setProgress(value - min);
        label.setText(String.format(java.util.Locale.ROOT, fmt, value));
        bar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override
            public void onProgressChanged(SeekBar s, int p, boolean fromUser) {
                label.setText(String.format(java.util.Locale.ROOT, fmt, p + min));
                if (fromUser) {
                    prefs.sp.edit().putInt(key, p + min).apply();
                    if (Prefs.isHapticKey(key)) applyHaptics(true);
                }
            }
            @Override public void onStartTrackingTouch(SeekBar s) { }
            @Override public void onStopTrackingTouch(SeekBar s) { }
        });
        return bar;
    }

    private void bind(int id, String key, boolean value) {
        Switch s = findViewById(id);
        s.setChecked(value);
        s.setOnCheckedChangeListener((CompoundButton b, boolean c) -> prefs.sp.edit().putBoolean(key, c).apply());
    }

    @Override
    protected void onResume() {
        super.onResume();
        updateStatus();
    }

    @Override
    public void onWindowFocusChanged(boolean hasFocus) {
        super.onWindowFocusChanged(hasFocus);
        if (hasFocus) updateStatus();
    }

    private void updateStatus() {
        InputMethodManager imm = (InputMethodManager) getSystemService(Context.INPUT_METHOD_SERVICE);
        boolean enabled = false, selected = false;
        if (imm != null) {
            for (InputMethodInfo i : imm.getEnabledInputMethodList()) {
                if (i.getPackageName().equals(getPackageName())) {
                    enabled = true;
                    break;
                }
            }
            if (Build.VERSION.SDK_INT >= 34) {
                InputMethodInfo cur = imm.getCurrentInputMethodInfo();
                selected = cur != null && cur.getPackageName().equals(getPackageName());
            } else {
                String cur = Settings.Secure.getString(getContentResolver(), Settings.Secure.DEFAULT_INPUT_METHOD);
                selected = cur != null && cur.startsWith(getPackageName() + "/");
            }
        }
        stEnable.setText(enabled ? "✅ Sudah aktif" : "Belum aktif — nyalakan \"iOS Keyboard\" di daftar.");
        stSelect.setText(selected ? "✅ Sudah jadi keyboard default" : "Belum dipilih sebagai default.");
        btnSelect.setEnabled(enabled);
        btnSelect.setAlpha(enabled ? 1f : 0.4f);
    }
}
