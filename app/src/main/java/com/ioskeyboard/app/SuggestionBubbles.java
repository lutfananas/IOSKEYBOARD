package com.ioskeyboard.app;

import android.annotation.SuppressLint;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.graphics.drawable.ColorDrawable;
import android.os.Build;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.animation.OvershootInterpolator;
import android.widget.PopupWindow;

/**
 * iOS 26 style floating word suggestions: three tilted glass pills that hover just above the
 * text cursor (outside the keyboard), shown in a small popup window owned by the IME.
 * The popup is laid out in screen coordinates, so its position never depends on where the
 * IME window happens to be.
 */
final class SuggestionBubbles {
    //                       left   middle  right
    private static final float[] TILT = {-8f, -3f, 8f};
    private static final OvershootInterpolator POP = new OvershootInterpolator(1.7f);

    private final IosKeyboardService ime;
    private final BubbleView view;
    private final PopupWindow pop;
    private final float dp;
    private KbTheme th;

    private final String[] labels = new String[3];
    private final String[] shown = new String[3];
    private final RectF[] pills = {new RectF(), new RectF(), new RectF()};
    private int pressed = -1;

    private int popW, popH;
    private int lastX = Integer.MIN_VALUE, lastY, lastW, lastH;
    private final int[] scr = new int[2];

    private final Paint text = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.SUBPIXEL_TEXT_FLAG);
    private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint rim = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint.FontMetrics fm = new Paint.FontMetrics();

    private static final boolean IN_SCREEN = Build.VERSION.SDK_INT >= 29;
    private final int[] inWin = new int[2];

    SuggestionBubbles(IosKeyboardService ime) {
        this.ime = ime;
        dp = ime.getResources().getDisplayMetrics().density;
        text.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        text.setTextAlign(Paint.Align.CENTER);
        rim.setStyle(Paint.Style.STROKE);

        view = new BubbleView();
        pop = new PopupWindow(view);
        pop.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
        pop.setClippingEnabled(false);       // may sit above the IME window
        if (IN_SCREEN) pop.setIsLaidOutInScreen(true); // x / y are screen coordinates
        pop.setTouchable(true);
        pop.setFocusable(false);
        pop.setOutsideTouchable(false);
        pop.setAnimationStyle(0);
        pop.setSplitTouchEnabled(false);
        pop.setInputMethodMode(PopupWindow.INPUT_METHOD_NOT_NEEDED);
    }

    void setTheme(KbTheme t) {
        th = t;
        view.invalidate();
    }

    void hide() {
        pressed = -1;
        if (pop.isShowing()) {
            try {
                pop.dismiss();
            } catch (Throwable ignored) {
            }
        }
    }

    /**
     * @param anchorX screen x of the cursor, or NaN when unknown
     * @param anchorY screen y of the cursor top, or NaN when unknown
     */
    void show(View parent, String[] src, int n, float anchorX, float anchorY) {
        boolean changed = false;
        int count = 0;
        for (int i = 0; i < 3; i++) {
            String l = i < n ? src[i] : null;
            if (l != null) count++;
            if (l == null ? labels[i] != null : !l.equals(labels[i])) {
                labels[i] = l;
                changed = true;
            }
        }
        if (count == 0 || parent == null || parent.getWindowToken() == null || !parent.isAttachedToWindow()) {
            hide();
            return;
        }
        if (changed || popW == 0) measure();

        parent.getLocationOnScreen(scr);
        int kbTop = scr[1];
        int screenW = parent.getResources().getDisplayMetrics().widthPixels;
        int margin = (int) (6 * dp);

        float cx = Float.isNaN(anchorX) ? screenW / 2f : anchorX;
        int x = Math.round(cx - popW / 2f);
        x = Math.max(margin, Math.min(screenW - popW - margin, x));
        int bottom;
        if (Float.isNaN(anchorY) || anchorY > kbTop || anchorY < 0) {
            bottom = kbTop - (int) (2 * dp);
        } else {
            // like iOS: the pills slightly overlap the top of the text line
            bottom = Math.min(kbTop - (int) (2 * dp), Math.round(anchorY + 12 * dp));
        }
        int y = Math.max(0, bottom - popH);
        if (!IN_SCREEN) {
            // Android 8/9: popup coordinates are relative to the IME window
            parent.getLocationInWindow(inWin);
            x -= scr[0] - inWin[0];
            y -= scr[1] - inWin[1];
        }

        if (pop.isShowing()) {
            // moving a window costs an IPC + relayout: follow the cursor in coarse steps only
            boolean sameSize = popW == lastW && popH == lastH;
            boolean smallMove = Math.abs(x - lastX) < 28 * dp && Math.abs(y - lastY) < 6 * dp;
            if (!sameSize || !smallMove) {
                remember(x, y);
                pop.update(x, y, popW, popH);
            }
            if (changed) view.invalidate();
            return;
        }
        pop.setWidth(popW);
        pop.setHeight(popH);
        try {
            pop.showAtLocation(parent, Gravity.NO_GRAVITY, x, y);
        } catch (Throwable t) {
            return;
        }
        remember(x, y);
        view.animate().cancel();
        view.setPivotX(popW / 2f);
        view.setPivotY(popH);
        view.setScaleX(0.6f);
        view.setScaleY(0.6f);
        view.setAlpha(0f);
        view.animate().scaleX(1f).scaleY(1f).alpha(1f).setDuration(240).setInterpolator(POP).start();
    }

    private void remember(int x, int y) {
        lastX = x;
        lastY = y;
        lastW = popW;
        lastH = popH;
    }

    private void measure() {
        text.setTextSize(16.5f * dp);
        rim.setStrokeWidth(0.8f * dp);
        float h = 36 * dp, padX = 17 * dp, minW = 56 * dp, overlap = 8 * dp;
        float margin = 12 * dp; // room for the tilt + shadow
        float lift = 14 * dp;   // the middle pill floats higher
        float x = 0;
        for (int i = 0; i < 3; i++) {
            if (labels[i] == null) {
                pills[i].setEmpty();
                shown[i] = null;
                continue;
            }
            float w = Math.max(minW, text.measureText(labels[i]) + padX * 2);
            w = Math.min(w, 150 * dp);
            float top = margin + (i == 1 ? 0 : lift);
            pills[i].set(x, top, x + w, top + h);
            shown[i] = fit(labels[i], w - 20 * dp);
            x += w - overlap;
        }
        float content = x + overlap;
        // round the width up in 32dp steps so the window rarely needs resizing while typing
        float step = 32 * dp;
        float wq = (float) Math.ceil((content + margin * 2) / step) * step;
        float shift = (wq - content) / 2f;
        for (RectF r : pills) if (!r.isEmpty()) r.offset(shift, 0);
        popW = (int) wq;
        popH = (int) Math.ceil(margin * 2 + lift + h);
    }

    private String fit(String s, float max) {
        if (text.measureText(s) <= max) return s;
        int n = text.breakText(s, true, max - text.measureText("…"), null);
        return s.substring(0, Math.max(1, n)) + "…";
    }

    private final class BubbleView extends View {
        BubbleView() {
            super(ime);
            setLayerType(LAYER_TYPE_HARDWARE, null);
            if (Build.VERSION.SDK_INT >= 29) setForceDarkAllowed(false);
        }

        @Override
        protected void onDraw(Canvas c) {
            if (th == null) return;
            // middle first, the side pills overlap it like the iOS stack
            drawPill(c, 1);
            drawPill(c, 0);
            drawPill(c, 2);
        }

        private void drawPill(Canvas c, int i) {
            if (shown[i] == null) return;
            RectF r = pills[i];
            float rad = r.height() / 2f;
            c.save();
            c.rotate(TILT[i], r.centerX(), r.centerY());
            if (i == pressed) c.scale(0.94f, 0.94f, r.centerX(), r.centerY());
            fill.setColor(i == pressed ? th.pillPressed : th.pill);
            fill.setShadowLayer(8 * dp, 0, 3 * dp, th.dark ? 0x73000000 : 0x38000000);
            c.drawRoundRect(r, rad, rad, fill);
            fill.clearShadowLayer();
            rim.setColor(th.pillRim);
            c.drawRoundRect(r, rad, rad, rim);
            text.setColor(th.pillText);
            text.getFontMetrics(fm);
            c.drawText(shown[i], r.centerX(), r.centerY() - (fm.ascent + fm.descent) / 2f, text);
            c.restore();
        }

        private int hit(float x, float y) {
            final int[] order = {2, 0, 1}; // top-most first
            for (int i : order) {
                if (shown[i] == null) continue;
                RectF r = pills[i];
                if (x >= r.left - 3 * dp && x <= r.right + 3 * dp && y >= r.top - 8 * dp && y <= r.bottom + 8 * dp)
                    return i;
            }
            return -1;
        }

        @SuppressLint("ClickableViewAccessibility")
        @Override
        public boolean onTouchEvent(MotionEvent e) {
            switch (e.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    if (Build.VERSION.SDK_INT >= 30) requestUnbufferedDispatch(e);
                    pressed = hit(e.getX(), e.getY());
                    if (pressed >= 0) ime.feedback(Feedback.KEY);
                    invalidate();
                    return pressed >= 0;
                case MotionEvent.ACTION_MOVE:
                    if (pressed >= 0 && hit(e.getX(), e.getY()) != pressed) {
                        pressed = -1;
                        invalidate();
                    }
                    return true;
                case MotionEvent.ACTION_UP: {
                    int p = pressed;
                    pressed = -1;
                    invalidate();
                    if (p >= 0) ime.onSuggestion(p);
                    return true;
                }
                case MotionEvent.ACTION_CANCEL:
                    pressed = -1;
                    invalidate();
                    return true;
            }
            return true;
        }
    }
}
