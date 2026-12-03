package com.kikefly.app;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.view.View;

/** An arrow pointing at {@link #setAngle} degrees (0 = straight ahead / up), with an optional ring. */
final class ArrowView extends View {
    private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG), ring = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path path = new Path();
    private float angle;
    private boolean visible = true;

    ArrowView(Context c, int color) {
        super(c);
        fill.setColor(color);
        ring.setStyle(Paint.Style.STROKE);
        ring.setColor(0x33FFFFFF);
    }

    void setAngle(double deg, boolean show) {
        float a = (float) deg;
        if (a != angle || show != visible) {
            angle = a;
            visible = show;
            invalidate();
        }
    }

    @Override
    protected void onDraw(Canvas c) {
        float w = getWidth(), h = getHeight(), r = Math.min(w, h) / 2f;
        ring.setStrokeWidth(r * 0.06f);
        c.drawCircle(w / 2, h / 2, r * 0.92f, ring);
        if (!visible) return;
        c.save();
        c.rotate(angle, w / 2, h / 2);
        path.reset();
        path.moveTo(w / 2, h / 2 - r * 0.85f);
        path.lineTo(w / 2 + r * 0.45f, h / 2 + r * 0.6f);
        path.lineTo(w / 2, h / 2 + r * 0.32f);
        path.lineTo(w / 2 - r * 0.45f, h / 2 + r * 0.6f);
        path.close();
        c.drawPath(path, fill);
        c.restore();
    }
}
