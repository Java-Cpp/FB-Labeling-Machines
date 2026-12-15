package com.febin.header;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.RectF;
import android.view.GestureDetector;
import android.view.MotionEvent;
import android.view.ScaleGestureDetector;
import android.view.View;

/**
 * 可缩放的大图预览（V15.7）。
 *
 * <p>原来是普通 ImageView，只能等比铺满、看丝印全靠眯眼 —— PDA 上尤其难受。
 * 这里换成自己算矩阵的 View：双指缩放、放大后单指拖动、双击在 1x / 2.5x 之间切换，
 * 松手或无边可拖时自动回弹，永远不会拖出黑边。
 *
 * <p>缩放范围按「适配屏幕」算 1x～5x：1x 是完整看见整张图，5x 足够看清标签编号。
 * 单指点一下仍然关闭（走 GestureDetector 的 confirmed tap，不会和双击打架）。
 */
class ZoomView extends View {

    private static final float MAX_SCALE = 5f;
    private static final float DOUBLE_TAP_SCALE = 2.5f;

    private final Matrix fit = new Matrix();     // 适配屏幕：整张图居中显示
    private final Matrix user = new Matrix();    // 用户缩放 / 平移，叠加在 fit 之上
    private final Matrix draw = new Matrix();    // fit × user
    private final RectF mapped = new RectF();
    private final float[] vals = new float[9];
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);

    private final ScaleGestureDetector pinch;
    private final GestureDetector taps;

    private Bitmap bitmap;
    private Runnable onTap;
    private float downX, downY;
    private boolean dragging;

    ZoomView(Context c) {
        super(c);
        setBackgroundColor(0xFF000000);
        pinch = new ScaleGestureDetector(c, new ScaleGestureDetector.SimpleOnScaleGestureListener() {
            @Override public boolean onScale(ScaleGestureDetector d) {
                float cur = scaleOf(user);
                float next = clamp(cur * d.getScaleFactor(), 1f, MAX_SCALE);
                if (next == cur) return true;
                user.postScale(next / cur, next / cur, d.getFocusX(), d.getFocusY());
                settle();
                invalidate();
                return true;
            }
        });
        taps = new GestureDetector(c, new GestureDetector.SimpleOnGestureListener() {
            @Override public boolean onDown(MotionEvent e) {
                return true;   // 不返回 true 的话后面收不到 onSingleTapUp / onDoubleTap
            }

            @Override public boolean onSingleTapConfirmed(MotionEvent e) {
                if (onTap != null) onTap.run();
                return true;
            }

            @Override public boolean onDoubleTap(MotionEvent e) {
                if (scaleOf(user) > 1.15f) {
                    user.reset();                       // 已放大 → 回到整图
                } else {
                    float k = Math.min(DOUBLE_TAP_SCALE, MAX_SCALE);
                    user.postScale(k, k, e.getX(), e.getY());
                }
                settle();
                invalidate();
                return true;
            }
        });
    }

    /** 单指点一下干什么（默认由调用方传「关闭」）。 */
    void setOnTap(Runnable r) {
        onTap = r;
    }

    void setBitmap(Bitmap bm) {
        bitmap = bm;
        user.reset();
        if (getWidth() > 0 && getHeight() > 0) {
            recalcFit();
            settle();
        }
        invalidate();
    }

    @Override protected void onSizeChanged(int w, int h, int ow, int oh) {
        super.onSizeChanged(w, h, ow, oh);
        recalcFit();
        settle();
    }

    /** 整张图等比居中（允许留黑边，1x 时就是「看得全」）。 */
    private void recalcFit() {
        if (bitmap == null || getWidth() == 0 || getHeight() == 0) return;
        float s = Math.min((float) getWidth() / bitmap.getWidth(),
                (float) getHeight() / bitmap.getHeight());
        fit.reset();
        fit.postScale(s, s);
        fit.postTranslate((getWidth() - bitmap.getWidth() * s) / 2f,
                (getHeight() - bitmap.getHeight() * s) / 2f);
    }

    private static float scaleOf(Matrix m) {
        float[] v = new float[9];
        m.getValues(v);
        return (float) Math.sqrt(Math.abs(v[Matrix.MSCALE_X] * v[Matrix.MSCALE_Y]
                - v[Matrix.MSKEW_X] * v[Matrix.MSKEW_Y]));
    }

    private static float clamp(float x, float lo, float hi) {
        return x < lo ? lo : (x > hi ? hi : x);
    }

    /** 把图片摆回「不留黑边」的位置：比屏幕小就居中，比屏幕大就不许拖出边。 */
    private void settle() {
        if (bitmap == null) return;
        if (scaleOf(user) <= 1.001f) {
            user.reset();                    // 回到 1x 交给 fit 居中，位置一定正确
        }
        draw.set(fit);
        draw.postConcat(user);
        mapped.set(0, 0, bitmap.getWidth(), bitmap.getHeight());
        draw.mapRect(mapped);

        float dx = 0, dy = 0;
        int w = getWidth(), h = getHeight();
        if (mapped.width() <= w) {
            dx = (w - mapped.width()) / 2f - mapped.left;
        } else if (mapped.left > 0) {
            dx = -mapped.left;
        } else if (mapped.right < w) {
            dx = w - mapped.right;
        }
        if (mapped.height() <= h) {
            dy = (h - mapped.height()) / 2f - mapped.top;
        } else if (mapped.top > 0) {
            dy = -mapped.top;
        } else if (mapped.bottom < h) {
            dy = h - mapped.bottom;
        }
        if (dx != 0 || dy != 0) user.postTranslate(dx, dy);
    }

    @Override protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        if (bitmap == null || bitmap.isRecycled()) return;
        draw.set(fit);
        draw.postConcat(user);
        canvas.drawBitmap(bitmap, draw, paint);
    }

    @Override public boolean onTouchEvent(MotionEvent e) {
        pinch.onTouchEvent(e);
        taps.onTouchEvent(e);
        switch (e.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                downX = e.getX();
                downY = e.getY();
                dragging = false;
                if (getParent() != null) getParent().requestDisallowInterceptTouchEvent(true);
                break;
            case MotionEvent.ACTION_POINTER_DOWN:
                dragging = false;             // 变成双指：立刻停掉拖动，交给缩放
                break;
            case MotionEvent.ACTION_MOVE:
                if (pinch.isInProgress()) break;
                if (e.getPointerCount() > 1) break;
                float dx = e.getX() - downX;
                float dy = e.getY() - downY;
                if (!dragging && Math.hypot(dx, dy) > Ui.dp(getContext(), 6)) dragging = true;
                if (dragging && scaleOf(user) > 1.001f) {
                    user.postTranslate(dx, dy);
                    settle();
                    invalidate();
                    downX = e.getX();
                    downY = e.getY();
                }
                break;
            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_CANCEL:
                dragging = false;
                if (getParent() != null) getParent().requestDisallowInterceptTouchEvent(false);
                break;
            default:
                break;
        }
        return true;
    }
}
