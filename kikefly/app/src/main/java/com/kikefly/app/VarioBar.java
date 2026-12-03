package com.kikefly.app;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.view.View;

/** Vertical climb/sink bar: green up, red down, full scale ±5 m/s, with 1 m/s ticks. */
final class VarioBar extends View {
    private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
    private double v;

    VarioBar(Context c) {
        super(c);
    }

    void set(double value) {
        if (Math.abs(value - v) > 0.02) {
            v = value;
            invalidate();
        }
    }

    @Override
    protected void onDraw(Canvas c) {
        float w = getWidth(), h = getHeight(), mid = h / 2f;
        float bw = Math.min(w, h * 0.5f);
        float x = w - bw;
        p.setColor(Ui.CARD2);
        c.drawRect(x, 0, w, h, p);
        double clamped = Math.max(-5, Math.min(5, v));
        float y = (float) (mid - clamped / 5.0 * mid);
        p.setColor(v >= 0 ? Ui.GREEN : Ui.RED);
        c.drawRect(x, Math.min(mid, y), w, Math.max(mid, y), p);
        p.setColor(0x66FFFFFF);
        for (int i = -4; i <= 4; i++) {
            float ty = mid - i / 5f * mid;
            c.drawRect(x, ty - 0.5f, x + bw * (i == 0 ? 1f : 0.3f), ty + 0.5f, p);
        }
    }
}
