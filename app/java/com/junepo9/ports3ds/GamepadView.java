package com.junepo9.ports3ds;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.view.HapticFeedbackConstants;
import android.view.MotionEvent;
import android.view.View;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.Map;

/**
 * Full-screen black viewport with a live, multi-touch 3DS control layout.
 *
 * There is no emulator core behind it yet, so nothing is rendered; every control is real
 * and reports presses, which is the part of the port that can be built and verified
 * independently of the core.
 */
public class GamepadView extends View {

    public interface Listener {
        void onButton(String label, boolean pressed);
    }

    private static final int COLOR_BG = 0xFF000000;
    private static final int COLOR_BTN = 0xFF121618;
    private static final int COLOR_BTN_DOWN = 0xFF4DD0E1;
    private static final int COLOR_EDGE = 0xFF2C3438;
    private static final int COLOR_EDGE_FACE = 0xFF39686F;
    private static final int COLOR_LABEL = 0xFFEDEDED;
    private static final int COLOR_LABEL_DOWN = 0xFF00151A;
    private static final int COLOR_TITLE = 0xFFE8E8E8;
    private static final int COLOR_DIM = 0xFF7A8489;

    private static final class Pad {
        final String label;
        final boolean round;
        final RectF r = new RectF();
        boolean pressed;

        Pad(String label, boolean round) {
            this.label = label;
            this.round = round;
        }
    }

    private final ArrayList<Pad> pads = new ArrayList<Pad>();
    private final Map<Integer, Pad> pointerToPad = new HashMap<Integer, Pad>();

    private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint edge = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint glyph = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint titlePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint metaPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint hintPaint = new Paint(Paint.ANTI_ALIAS_FLAG);

    private String title = "";
    private String meta = "";
    private String hint = "";
    private String lastInput = "";

    private Listener listener;

    public GamepadView(Context context) {
        super(context);
        setFocusable(true);
        setFocusableInTouchMode(true);
        setBackgroundColor(COLOR_BG);

        edge.setStyle(Paint.Style.STROKE);
        edge.setStrokeWidth(dp(1.6f));

        titlePaint.setColor(COLOR_TITLE);
        titlePaint.setTextAlign(Paint.Align.CENTER);
        titlePaint.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));

        metaPaint.setColor(COLOR_DIM);
        metaPaint.setTextAlign(Paint.Align.CENTER);
        metaPaint.setTypeface(Typeface.create("sans-serif", Typeface.NORMAL));

        hintPaint.setColor(COLOR_DIM);
        hintPaint.setTextAlign(Paint.Align.CENTER);
        hintPaint.setTypeface(Typeface.create("sans-serif", Typeface.NORMAL));
    }

    public void setListener(Listener l) {
        this.listener = l;
    }

    public void setGame(String title, String meta, String hint) {
        this.title = title == null ? "" : title;
        this.meta = meta == null ? "" : meta;
        this.hint = hint == null ? "" : hint;
        invalidate();
    }

    private float dp(float value) {
        return value * getResources().getDisplayMetrics().density;
    }

    @Override
    protected void onSizeChanged(int w, int h, int oldw, int oldh) {
        super.onSizeChanged(w, h, oldw, oldh);
        layoutPads(w, h);
    }

    private void layoutPads(int w, int h) {
        pads.clear();
        pointerToPad.clear();

        float m = dp(20f);
        float unit = Math.min(dp(52f), w * 0.05f);

        // Shoulder buttons, top corners.
        float shoulderW = w * 0.155f;
        float shoulderH = dp(28f);
        Pad left = new Pad("L", false);
        left.r.set(m, m, m + shoulderW, m + shoulderH);
        pads.add(left);
        Pad right = new Pad("R", false);
        right.r.set(w - m - shoulderW, m, w - m, m + shoulderH);
        pads.add(right);

        // D-pad, bottom left, as a four-arm cross.
        float dcx = m + unit * 2.0f;
        float dcy = h - m - unit * 2.0f;
        float arm = unit * 0.62f;
        addSquare("UP", dcx, dcy - unit * 0.98f, arm);
        addSquare("DOWN", dcx, dcy + unit * 0.98f, arm);
        addSquare("LEFT", dcx - unit * 0.98f, dcy, arm);
        addSquare("RIGHT", dcx + unit * 0.98f, dcy, arm);

        // Face buttons, bottom right, Nintendo diamond: Y top, X left, B right, A bottom.
        float radius = Math.min(dp(50f), w * 0.058f);
        float acx = w - m - radius * 2.2f;
        float acy = h - m - radius * 2.2f;
        float face = radius * 0.92f;
        addCircle("Y", acx, acy - radius, face);
        addCircle("X", acx - radius, acy, face);
        addCircle("B", acx + radius, acy, face);
        addCircle("A", acx, acy + radius, face);

        // Start / select, bottom centre.
        float sw = dp(56f);
        float sh = dp(22f);
        float scy = h - m - sh * 0.5f - dp(4f);
        Pad select = new Pad("SELECT", false);
        select.r.set(w * 0.5f - sw * 1.75f, scy - sh * 0.5f,
                w * 0.5f - sw * 0.65f, scy + sh * 0.5f);
        pads.add(select);
        Pad start = new Pad("START", false);
        start.r.set(w * 0.5f + sw * 0.65f, scy - sh * 0.5f,
                w * 0.5f + sw * 1.75f, scy + sh * 0.5f);
        pads.add(start);
    }

    private void addSquare(String label, float cx, float cy, float half) {
        Pad p = new Pad(label, false);
        p.r.set(cx - half, cy - half, cx + half, cy + half);
        pads.add(p);
    }

    private void addCircle(String label, float cx, float cy, float radius) {
        Pad p = new Pad(label, true);
        p.r.set(cx - radius, cy - radius, cx + radius, cy + radius);
        pads.add(p);
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        int w = getWidth();
        int h = getHeight();

        titlePaint.setTextSize(dp(15f));
        metaPaint.setTextSize(dp(12f));
        hintPaint.setTextSize(dp(11f));

        float textMax = w * 0.52f;
        canvas.drawText(fit(title, titlePaint, textMax), w * 0.5f, dp(30f), titlePaint);
        canvas.drawText(fit(meta, metaPaint, textMax), w * 0.5f, dp(48f), metaPaint);
        canvas.drawText(fit(hint, hintPaint, textMax), w * 0.5f, dp(64f), hintPaint);

        for (int i = 0; i < pads.size(); i++) {
            Pad p = pads.get(i);

            fill.setStyle(Paint.Style.FILL);
            fill.setColor(p.pressed ? COLOR_BTN_DOWN : COLOR_BTN);
            if (p.round) {
                canvas.drawOval(p.r, fill);
            } else {
                canvas.drawRoundRect(p.r, dp(10f), dp(10f), fill);
            }

            edge.setColor(p.pressed ? COLOR_BTN_DOWN : (p.round ? COLOR_EDGE_FACE : COLOR_EDGE));
            if (p.round) {
                canvas.drawOval(p.r, edge);
            } else {
                canvas.drawRoundRect(p.r, dp(10f), dp(10f), edge);
            }

            glyph.setColor(p.pressed ? COLOR_LABEL_DOWN : COLOR_LABEL);
            glyph.setTextAlign(Paint.Align.CENTER);
            glyph.setTypeface(Typeface.create(
                    p.round ? "sans-serif-medium" : "sans-serif-condensed", Typeface.BOLD));
            float smaller = Math.min(p.r.width(), p.r.height());
            glyph.setTextSize(smaller * (p.label.length() > 1 ? 0.30f : 0.44f));
            float baseline = p.r.centerY() - (glyph.descent() + glyph.ascent()) * 0.5f;
            canvas.drawText(p.label, p.r.centerX(), baseline, glyph);
        }

        if (lastInput.length() > 0) {
            canvas.drawText("input: " + lastInput, w * 0.5f, h - dp(56f), hintPaint);
        }
    }

    @Override
    public boolean onTouchEvent(MotionEvent event) {
        switch (event.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
            case MotionEvent.ACTION_POINTER_DOWN: {
                int index = event.getActionIndex();
                Pad pad = hit(event.getX(index), event.getY(index));
                if (pad != null) {
                    pointerToPad.put(event.getPointerId(index), pad);
                    setPressed(pad, true);
                }
                performClick();
                return true;
            }
            case MotionEvent.ACTION_MOVE: {
                for (int i = 0; i < event.getPointerCount(); i++) {
                    int id = event.getPointerId(i);
                    Pad current = pointerToPad.get(id);
                    Pad now = hit(event.getX(i), event.getY(i));
                    if (current == now) {
                        continue;
                    }
                    if (current != null) {
                        setPressed(current, false);
                    }
                    if (now != null) {
                        pointerToPad.put(id, now);
                        setPressed(now, true);
                    } else {
                        pointerToPad.remove(id);
                    }
                }
                return true;
            }
            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_POINTER_UP: {
                Pad pad = pointerToPad.remove(event.getPointerId(event.getActionIndex()));
                if (pad != null) {
                    setPressed(pad, false);
                }
                return true;
            }
            case MotionEvent.ACTION_CANCEL: {
                for (int i = 0; i < pads.size(); i++) {
                    setPressed(pads.get(i), false);
                }
                pointerToPad.clear();
                return true;
            }
            default:
                return super.onTouchEvent(event);
        }
    }

    @Override
    public boolean performClick() {
        return super.performClick();
    }

    private Pad hit(float x, float y) {
        for (int i = pads.size() - 1; i >= 0; i--) {
            Pad p = pads.get(i);
            if (p.round) {
                float cx = p.r.centerX();
                float cy = p.r.centerY();
                float radius = p.r.width() * 0.5f;
                float dx = x - cx;
                float dy = y - cy;
                if (dx * dx + dy * dy <= radius * radius) {
                    return p;
                }
            } else if (p.r.contains(x, y)) {
                return p;
            }
        }
        return null;
    }

    private void setPressed(Pad pad, boolean down) {
        if (pad.pressed == down) {
            return;
        }
        pad.pressed = down;
        if (down) {
            performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP);
            lastInput = pad.label;
        }
        if (listener != null) {
            listener.onButton(pad.label, down);
        }
        invalidate();
    }

    private static String fit(String text, Paint paint, float maxWidth) {
        if (text == null) {
            return "";
        }
        if (paint.measureText(text) <= maxWidth) {
            return text;
        }
        String ellipsis = "\u2026";
        int n = text.length();
        while (n > 1 && paint.measureText(text.substring(0, n) + ellipsis) > maxWidth) {
            n--;
        }
        return text.substring(0, n) + ellipsis;
    }
}
