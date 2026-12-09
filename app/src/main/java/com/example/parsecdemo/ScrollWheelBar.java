package com.example.parsecdemo;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.os.Handler;
import android.os.Looper;
import android.util.TypedValue;
import android.view.MotionEvent;
import android.view.View;

/**
 * 停靠在屏幕右侧的竖向鼠标滚轮条。
 *
 * <p>支持上下拖动按刻度滚动、按住上下边缘自动连续滚动、轻点上下半区单格微调，
 * 且禁止抢占焦点以避免打断软键盘输入。</p>
 */
public final class ScrollWheelBar extends View {

    public interface ScrollListener {
        /** 正数表示向上滚动，负数表示向下滚动（与主机页面实际滚动方向一致）。 */
        void onScrollDelta(int ticksY);
    }

    private static final int BG_ALPHA_IDLE = 0xD9000000;
    private static final int BG_ALPHA_ACTIVE = 0xEB000000;
    private static final int STROKE_ALPHA = 0x80000000;
    private static final long AUTO_SCROLL_INITIAL_DELAY_MS = 180L;
    private static final long AUTO_SCROLL_INTERVAL_MS = 70L;
    private static final float TAP_SLOP_DP = 6f;

    private final ScrollListener listener;
    private final ScrollWheelLogic.TrackState trackState;
    private final Handler repeatHandler = new Handler(Looper.getMainLooper());
    private final Paint bgPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint strokePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint arrowPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint trackPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint thumbPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint gripPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF cardRect = new RectF();
    private final RectF thumbRect = new RectF();
    private final Path arrowPath = new Path();

    private final int idleCardColor;
    private final int activeCardColor;
    private final int idleThumbColor;
    private final int activeThumbColor;
    private final int idleGripColor;
    private final int activeGripColor;

    private boolean autoScrollScheduled = false;

    private final Runnable autoScrollTask = new Runnable() {
        @Override public void run() {
            int dir = trackState.edgeHoldDirection();
            if (!trackState.isActive() || dir == 0) {
                autoScrollScheduled = false;
                return;
            }
            if (listener != null) listener.onScrollDelta(dir);
            repeatHandler.postDelayed(this, AUTO_SCROLL_INTERVAL_MS);
        }
    };

    public ScrollWheelBar(Context ctx, ScrollListener listener) {
        super(ctx);
        this.listener = listener;
        this.trackState = new ScrollWheelLogic.TrackState(dpF(TAP_SLOP_DP));
        setContentDescription("鼠标滚轮滚动条");
        setClickable(true);
        setFocusable(false);
        setFocusableInTouchMode(false);

        int surfaceHigh = MaterialUi.color(ctx,
                com.google.android.material.R.attr.colorSurfaceContainerHigh);
        idleCardColor = (surfaceHigh & 0x00FFFFFF) | BG_ALPHA_IDLE;
        activeCardColor = (surfaceHigh & 0x00FFFFFF) | BG_ALPHA_ACTIVE;

        int onVariant = MaterialUi.color(ctx,
                com.google.android.material.R.attr.colorOnSurfaceVariant);
        idleThumbColor = (onVariant & 0x00FFFFFF) | 0x44000000;
        activeThumbColor = MaterialUi.color(ctx,
                com.google.android.material.R.attr.colorPrimaryContainer);
        idleGripColor = onVariant;
        activeGripColor = MaterialUi.color(ctx,
                com.google.android.material.R.attr.colorOnPrimaryContainer);

        strokePaint.setStyle(Paint.Style.STROKE);
        strokePaint.setStrokeWidth(dpF(1f));
        int outline = MaterialUi.color(ctx,
                com.google.android.material.R.attr.colorOutlineVariant);
        strokePaint.setColor((outline & 0x00FFFFFF) | STROKE_ALPHA);

        arrowPaint.setColor(onVariant);
        arrowPaint.setStyle(Paint.Style.FILL);

        trackPaint.setColor((onVariant & 0x00FFFFFF) | 0x2E000000);
        trackPaint.setStrokeCap(Paint.Cap.ROUND);
        trackPaint.setStrokeWidth(dpF(2f));

        gripPaint.setStrokeCap(Paint.Cap.ROUND);
        gripPaint.setStrokeWidth(dpF(1.5f));
    }

    /** 释放手势与定时连滚任务（切换后台/销毁时调用）。 */
    public void reset() {
        stopAutoScroll();
        trackState.reset();
        invalidate();
    }

    @Override
    public boolean onTouchEvent(MotionEvent ev) {
        int h = getHeight();
        switch (ev.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                trackState.onDown(ev.getY(), ev.getRawY(), ev.getEventTime(), h);
                syncAutoScroll();
                invalidate();
                return true;
            case MotionEvent.ACTION_MOVE: {
                int ticks = trackState.onMove(ev.getY(), ev.getRawY(), h);
                if (ticks != 0 && listener != null) {
                    listener.onScrollDelta(ticks);
                }
                syncAutoScroll();
                invalidate();
                return true;
            }
            case MotionEvent.ACTION_UP: {
                stopAutoScroll();
                int tapDir = trackState.onUp(ev.getY(), ev.getEventTime(), h);
                if (tapDir != 0 && listener != null) {
                    listener.onScrollDelta(tapDir);
                }
                invalidate();
                return true;
            }
            case MotionEvent.ACTION_CANCEL:
                reset();
                return true;
        }
        return super.onTouchEvent(ev);
    }

    private void syncAutoScroll() {
        boolean shouldRun = trackState.isActive() && trackState.edgeHoldDirection() != 0;
        if (shouldRun && !autoScrollScheduled) {
            autoScrollScheduled = true;
            repeatHandler.postDelayed(autoScrollTask, AUTO_SCROLL_INITIAL_DELAY_MS);
        } else if (!shouldRun && autoScrollScheduled) {
            stopAutoScroll();
        }
    }

    private void stopAutoScroll() {
        autoScrollScheduled = false;
        repeatHandler.removeCallbacks(autoScrollTask);
    }

    @Override
    protected void onDraw(Canvas canvas) {
        int w = getWidth();
        int h = getHeight();
        if (w <= 0 || h <= 0) return;

        float halfStroke = strokePaint.getStrokeWidth() * 0.5f;
        float radius = w * 0.5f;
        cardRect.set(halfStroke, halfStroke, w - halfStroke, h - halfStroke);
        bgPaint.setColor(trackState.isActive() ? activeCardColor : idleCardColor);
        canvas.drawRoundRect(cardRect, radius, radius, bgPaint);
        canvas.drawRoundRect(cardRect, radius, radius, strokePaint);

        float cx = w * 0.5f;
        float arrowPadTop = dpF(10f);
        float arrowH = dpF(5f);
        float arrowHalfW = dpF(4.5f);
        drawTriangle(canvas, cx, arrowPadTop, arrowHalfW, -arrowH);
        drawTriangle(canvas, cx, h - arrowPadTop, arrowHalfW, arrowH);

        float trackTop = arrowPadTop + arrowH + dpF(6f);
        float trackBottom = h - arrowPadTop - arrowH - dpF(6f);
        if (trackBottom <= trackTop) return;
        canvas.drawLine(cx, trackTop, cx, trackBottom, trackPaint);

        drawThumb(canvas, w, cx, trackTop, trackBottom);
    }

    private void drawTriangle(Canvas canvas, float cx, float baseY, float halfW, float signedH) {
        arrowPath.reset();
        arrowPath.moveTo(cx, baseY + signedH);
        arrowPath.lineTo(cx - halfW, baseY);
        arrowPath.lineTo(cx + halfW, baseY);
        arrowPath.close();
        canvas.drawPath(arrowPath, arrowPaint);
    }

    private void drawThumb(Canvas canvas, int viewW, float cx, float trackTop, float trackBottom) {
        float avail = trackBottom - trackTop;
        float thumbH = Math.min(dpF(28f), Math.max(dpF(16f), avail * 0.45f));
        float thumbW = Math.min(viewW - dpF(12f), dpF(26f));
        float travel = Math.max(0f, avail - thumbH) * 0.5f;
        float thumbCy = (trackTop + trackBottom) * 0.5f + trackState.thumbOffsetNorm() * travel;

        thumbRect.set(cx - thumbW * 0.5f, thumbCy - thumbH * 0.5f,
                cx + thumbW * 0.5f, thumbCy + thumbH * 0.5f);
        thumbPaint.setColor(trackState.isActive() ? activeThumbColor : idleThumbColor);
        float thumbRadius = dpF(8f);
        canvas.drawRoundRect(thumbRect, thumbRadius, thumbRadius, thumbPaint);

        gripPaint.setColor(trackState.isActive() ? activeGripColor : idleGripColor);
        float gripHalfW = thumbW * 0.28f;
        float lineGap = dpF(4f);
        for (int i = -1; i <= 1; i++) {
            float y = thumbCy + i * lineGap;
            canvas.drawLine(cx - gripHalfW, y, cx + gripHalfW, y, gripPaint);
        }
    }

    private float dpF(float dp) {
        return TypedValue.applyDimension(
                TypedValue.COMPLEX_UNIT_DIP, dp, getResources().getDisplayMetrics());
    }
}
