package com.febin.header;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Path;
import android.view.MotionEvent;
import android.view.View;

import java.io.File;
import java.io.FileOutputStream;

/** 接货人手写签名板：手指 / 触控笔绘制，导出 PNG 存档。 */
public class SignatureView extends View {

    private final Path path = new Path();
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private float lastX, lastY;
    private boolean empty = true;

    public SignatureView(Context c) {
        super(c);
        paint.setColor(Color.BLACK);
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(6f);
        paint.setStrokeJoin(Paint.Join.ROUND);
        paint.setStrokeCap(Paint.Cap.ROUND);
        setBackgroundColor(Color.WHITE);
    }

    @Override protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        canvas.drawPath(path, paint);
    }

    @Override public boolean onTouchEvent(MotionEvent e) {
        float x = e.getX(), y = e.getY();
        switch (e.getAction() & MotionEvent.ACTION_MASK) {
            case MotionEvent.ACTION_DOWN:
                // 阻止外层 ScrollView 抢走竖向笔画，否则签名时页面会滚动
                if (getParent() != null) getParent().requestDisallowInterceptTouchEvent(true);
                path.moveTo(x, y);
                lastX = x; lastY = y;
                empty = false;
                break;
            case MotionEvent.ACTION_MOVE:
                path.quadTo(lastX, lastY, (x + lastX) / 2, (y + lastY) / 2);
                lastX = x; lastY = y;
                break;
            case MotionEvent.ACTION_UP:
                path.lineTo(x, y);
                if (getParent() != null) getParent().requestDisallowInterceptTouchEvent(false);
                break;
            case MotionEvent.ACTION_CANCEL:
                if (getParent() != null) getParent().requestDisallowInterceptTouchEvent(false);
                break;
            default:
                return false;
        }
        invalidate();
        return true;
    }

    public void clear() {
        path.reset();
        empty = true;
        invalidate();
    }

    public boolean hasSignature() { return !empty; }

    /** 保存为白底 PNG；返回绝对路径，失败返回 null。 */
    public String saveTo(File dir) {
        if (empty) return null;
        int w = getWidth() > 0 ? getWidth() : 900;
        int h = getHeight() > 0 ? getHeight() : 320;
        Bitmap bm = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(bm);
        c.drawColor(Color.WHITE);
        c.drawPath(path, paint);
        if (!dir.exists() && !dir.mkdirs()) return null;
        File f = new File(dir, "signature_" + System.currentTimeMillis() + ".png");
        try (FileOutputStream out = new FileOutputStream(f)) {
            if (!bm.compress(Bitmap.CompressFormat.PNG, 100, out)) return null;
        } catch (Exception e) {
            return null;
        } finally {
            bm.recycle();
        }
        return f.getAbsolutePath();
    }
}
