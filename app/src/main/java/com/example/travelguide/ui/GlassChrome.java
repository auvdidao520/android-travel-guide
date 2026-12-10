package com.example.travelguide.ui;

import android.graphics.Canvas;
import android.graphics.ColorFilter;
import android.graphics.LinearGradient;
import android.graphics.Outline;
import android.graphics.Paint;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.drawable.Drawable;

/** Translucent material for floating chrome; never reads, copies or blurs the map frame. */
final class GlassChrome extends Drawable {
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF edge = new RectF();
    private final float corner;
    private final float rim;
    private final boolean accent;
    private Shader tint;
    private Shader reflection;
    private int opacity = 255;

    GlassChrome(float corner, float rim, boolean accent) {
        this.corner = corner;
        this.rim = rim;
        this.accent = accent;
    }

    @Override protected void onBoundsChange(Rect bounds) {
        super.onBoundsChange(bounds);
        edge.set(bounds);
        edge.inset(rim * .5f, rim * .5f);
        if (edge.isEmpty()) return;
        int[] body = accent ? new int[] {0xd5e3faff, 0xc191d2e2, 0xd5c2eaf3}
                            : new int[] {0xeaffffff, 0xb0eefaff, 0xccd3edf2};
        tint = new LinearGradient(edge.left, edge.top, edge.right, edge.bottom, body,
            new float[] {0f, .46f, 1f}, Shader.TileMode.CLAMP);
        reflection = new LinearGradient(edge.left, edge.top, edge.left, edge.bottom,
            new int[] {0xfaffffff, 0xa0ffffff, 0x4a59808d, 0xe9ffffff},
            new float[] {0f, .22f, .72f, 1f}, Shader.TileMode.CLAMP);
    }

    @Override public void draw(Canvas canvas) {
        if (edge.isEmpty()) return;
        float radius = Math.min(corner, edge.height() * .5f);
        paint.setAlpha(opacity);
        paint.setStyle(Paint.Style.FILL);
        paint.setShader(tint);
        canvas.drawRoundRect(edge, radius, radius, paint);
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(rim);
        paint.setShader(reflection);
        canvas.drawRoundRect(edge, radius, radius, paint);
    }

    @Override public void getOutline(Outline outline) {
        Rect bounds = getBounds();
        float radius = Math.min(corner, bounds.height() * .5f);
        outline.setRoundRect(bounds, radius);
        outline.setAlpha(.85f * opacity / 255f);
    }

    @Override public void setAlpha(int alpha) {
        opacity = alpha;
        invalidateSelf();
    }

    @Override public int getAlpha() { return opacity; }

    @Override public void setColorFilter(ColorFilter filter) {
        paint.setColorFilter(filter);
        invalidateSelf();
    }

    @Override public int getOpacity() { return PixelFormat.TRANSLUCENT; }
}
