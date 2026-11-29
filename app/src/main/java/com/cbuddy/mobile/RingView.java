package com.cbuddy.mobile;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.util.AttributeSet;
import android.view.View;

/** 启动页的旋转圆环，纯 Canvas 绘制，不依赖 AndroidX。 */
public class RingView extends View {

    private final Paint trackPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint arcPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF oval = new RectF();

    private float angle;
    private long lastFrame;
    private boolean spinning = true;

    public RingView(Context context, AttributeSet attrs) {
        super(context, attrs);
        float w = 2.6f * getResources().getDisplayMetrics().density;
        trackPaint.setStyle(Paint.Style.STROKE);
        trackPaint.setStrokeWidth(w);
        trackPaint.setColor(0xFF1E2430);

        arcPaint.setStyle(Paint.Style.STROKE);
        arcPaint.setStrokeWidth(w);
        arcPaint.setStrokeCap(Paint.Cap.ROUND);
        arcPaint.setColor(0xFF3D7BFF);

        lastFrame = System.currentTimeMillis();
    }

    public void setSpinning(boolean spinning) {
        this.spinning = spinning;
        invalidate();
    }

    @Override
    protected void onDraw(Canvas canvas) {
        float pad = arcPaint.getStrokeWidth() / 2f + 1f;
        oval.set(pad, pad, getWidth() - pad, getHeight() - pad);
        canvas.drawOval(oval, trackPaint);

        if (spinning) {
            long now = System.currentTimeMillis();
            long dt = now - lastFrame;
            lastFrame = now;
            angle = (angle + dt * 0.36f) % 360f;
        }
        canvas.drawArc(oval, angle, 92f, false, arcPaint);

        if (spinning) {
            postInvalidateOnAnimation();
        }
    }
}
