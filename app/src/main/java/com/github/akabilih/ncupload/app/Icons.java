package com.github.akabilih.ncupload.app;

import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.ColorFilter;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.drawable.Drawable;

import com.github.akabilih.ncupload.qr.QrCode;

/** Small icons drawn in code (no emoji, no image files): they scale to any size and colour. */
final class Icons extends Drawable {
    enum Kind {LOGO, UP_ARROW, WIFI, BATTERY, TRASH, MENU, RIGHT, UP_DOWN, ENTER, PAUSE, LEFT_RIGHT, DOWN}

    private final Kind kind;
    private final int color;
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    /** Battery level 0..100, -1 unknown. */
    private int level = -1;
    private boolean active = true;

    Icons(Kind kind, int color) {
        this.kind = kind;
        this.color = color;
    }

    Icons level(int l) {
        level = l;
        invalidateSelf();
        return this;
    }

    Icons active(boolean a) {
        active = a;
        invalidateSelf();
        return this;
    }

    @Override
    public void draw(Canvas c) {
        Rect b = getBounds();
        float w = b.width();
        float h = b.height();
        float x = b.left;
        float y = b.top;
        paint.setColor(color);
        paint.setStyle(Paint.Style.FILL);
        paint.setStrokeCap(Paint.Cap.ROUND);
        paint.setStrokeJoin(Paint.Join.ROUND);
        switch (kind) {
            case LOGO: {
                // The Nextcloud mark: a big ring between two small ones, in a 2:1 box. Sizes as fractions of the mark
                // width: big ring outer radius .23, small .123, a small gap (.024, a third of the big ring's stroke)
                // between them (0.7.1-0.7.7 used .055, which Biel found too far apart).
                float mw = Math.min(w, h * 2f);
                float mx = x + (w - mw) / 2f;
                float cy = y + h / 2f;
                float big = 0.23f, small = 0.123f, gap = 0.024f;
                float off = big + gap + small;
                paint.setStyle(Paint.Style.STROKE);
                paint.setStrokeWidth(mw * 0.08f);
                c.drawCircle(mx + mw * 0.5f, cy, mw * (big - 0.04f), paint);
                paint.setStrokeWidth(mw * 0.062f);
                float rs = mw * (small - 0.031f);
                c.drawCircle(mx + mw * (0.5f - off), cy, rs, paint);
                c.drawCircle(mx + mw * (0.5f + off), cy, rs, paint);
                break;
            }
            case UP_ARROW: {
                c.drawCircle(x + w / 2, y + h / 2, Math.min(w, h) / 2, paint);
                paint.setColor(0xffffffff);
                paint.setStyle(Paint.Style.STROKE);
                paint.setStrokeWidth(w * 0.09f);
                float cx = x + w / 2;
                c.drawLine(cx, y + h * 0.28f, cx, y + h * 0.72f, paint);
                Path p = new Path();
                p.moveTo(cx - w * 0.17f, y + h * 0.45f);
                p.lineTo(cx, y + h * 0.28f);
                p.lineTo(cx + w * 0.17f, y + h * 0.45f);
                c.drawPath(p, paint);
                break;
            }
            case WIFI: {
                paint.setStyle(Paint.Style.STROKE);
                paint.setStrokeWidth(h * 0.11f);
                paint.setAlpha(active ? 255 : 110);
                float cx = x + w / 2;
                float by = y + h * 0.85f;
                for (int i = 1; i <= 3; i++) {
                    float r = h * 0.25f * i;
                    c.drawArc(new RectF(cx - r, by - r, cx + r, by + r), 225, 90, false, paint);
                }
                paint.setStyle(Paint.Style.FILL);
                c.drawCircle(cx, by - h * 0.02f, h * 0.08f, paint);
                if (!active) {
                    paint.setStyle(Paint.Style.STROKE);
                    c.drawLine(x + w * 0.15f, y + h * 0.15f, x + w * 0.85f, y + h * 0.85f, paint);
                }
                break;
            }
            case BATTERY: {
                paint.setStyle(Paint.Style.STROKE);
                float sw = h * 0.1f;
                paint.setStrokeWidth(sw);
                RectF body = new RectF(x + sw / 2, y + sw / 2, x + w * 0.9f, y + h - sw / 2);
                c.drawRoundRect(body, h * 0.15f, h * 0.15f, paint);
                paint.setStyle(Paint.Style.FILL);
                c.drawRect(x + w * 0.9f, y + h * 0.3f, x + w, y + h * 0.7f, paint);
                if (level >= 0) {
                    if (level < 20)
                        paint.setColor(0xfff5a25d);
                    float in = sw * 1.6f;
                    float full = body.width() - 2 * in;
                    c.drawRect(body.left + in, body.top + in, body.left + in + full * Math.min(100, level) / 100f,
                            body.bottom - in, paint);
                }
                break;
            }
            case TRASH: {
                paint.setStyle(Paint.Style.STROKE);
                paint.setStrokeWidth(w * 0.1f);
                c.drawLine(x + w * 0.15f, y + h * 0.25f, x + w * 0.85f, y + h * 0.25f, paint);
                c.drawLine(x + w * 0.4f, y + h * 0.12f, x + w * 0.6f, y + h * 0.12f, paint);
                Path p = new Path();
                p.moveTo(x + w * 0.25f, y + h * 0.3f);
                p.lineTo(x + w * 0.3f, y + h * 0.9f);
                p.lineTo(x + w * 0.7f, y + h * 0.9f);
                p.lineTo(x + w * 0.75f, y + h * 0.3f);
                c.drawPath(p, paint);
                break;
            }
            case MENU: {
                paint.setStyle(Paint.Style.STROKE);
                paint.setStrokeWidth(h * 0.12f);
                for (int i = 0; i < 3; i++) {
                    float yy = y + h * (0.25f + 0.25f * i);
                    c.drawLine(x + w * 0.15f, yy, x + w * 0.85f, yy, paint);
                }
                break;
            }
            case RIGHT: {
                Path p = new Path();
                p.moveTo(x + w * 0.25f, y + h * 0.15f);
                p.lineTo(x + w * 0.85f, y + h * 0.5f);
                p.lineTo(x + w * 0.25f, y + h * 0.85f);
                p.close();
                c.drawPath(p, paint);
                break;
            }
            case DOWN: {
                Path p = new Path();
                p.moveTo(x + w * 0.15f, y + h * 0.25f);
                p.lineTo(x + w * 0.85f, y + h * 0.25f);
                p.lineTo(x + w * 0.5f, y + h * 0.85f);
                p.close();
                c.drawPath(p, paint);
                break;
            }
            case UP_DOWN: {
                Path p = new Path();
                p.moveTo(x + w * 0.5f, y);
                p.lineTo(x + w * 0.85f, y + h * 0.4f);
                p.lineTo(x + w * 0.15f, y + h * 0.4f);
                p.close();
                p.moveTo(x + w * 0.5f, y + h);
                p.lineTo(x + w * 0.85f, y + h * 0.6f);
                p.lineTo(x + w * 0.15f, y + h * 0.6f);
                p.close();
                c.drawPath(p, paint);
                break;
            }
            case LEFT_RIGHT: {
                Path p = new Path();
                p.moveTo(x, y + h * 0.5f);
                p.lineTo(x + w * 0.4f, y + h * 0.15f);
                p.lineTo(x + w * 0.4f, y + h * 0.85f);
                p.close();
                p.moveTo(x + w, y + h * 0.5f);
                p.lineTo(x + w * 0.6f, y + h * 0.15f);
                p.lineTo(x + w * 0.6f, y + h * 0.85f);
                p.close();
                c.drawPath(p, paint);
                break;
            }
            case ENTER: {
                paint.setStyle(Paint.Style.STROKE);
                paint.setStrokeWidth(w * 0.12f);
                c.drawCircle(x + w / 2, y + h / 2, Math.min(w, h) * 0.4f, paint);
                paint.setStyle(Paint.Style.FILL);
                c.drawCircle(x + w / 2, y + h / 2, Math.min(w, h) * 0.15f, paint);
                break;
            }
            default: { // PAUSE
                c.drawRect(x + w * 0.22f, y + h * 0.15f, x + w * 0.42f, y + h * 0.85f, paint);
                c.drawRect(x + w * 0.58f, y + h * 0.15f, x + w * 0.78f, y + h * 0.85f, paint);
            }
        }
    }

    @Override
    public void setAlpha(int alpha) {
    }

    @Override
    public void setColorFilter(ColorFilter cf) {
    }

    @Override
    public int getOpacity() {
        return PixelFormat.TRANSLUCENT;
    }

    /** A QR code as a bitmap: one pixel per module plus a 2-module quiet zone (the view scales it up crisply). */
    static Bitmap qr(String text) {
        QrCode q = QrCode.encode(text);
        int quiet = 2;
        int n = q.size + quiet * 2;
        Bitmap bm = Bitmap.createBitmap(n, n, Bitmap.Config.ARGB_8888);
        for (int y = 0; y < n; y++)
            for (int x = 0; x < n; x++)
                bm.setPixel(x, y, q.get(x - quiet, y - quiet) ? 0xff000000 : 0xffffffff);
        return bm;
    }
}
