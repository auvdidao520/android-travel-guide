package com.example.travelguide.ui;

import android.animation.ObjectAnimator;
import android.animation.ValueAnimator;
import android.app.Activity;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.provider.Settings;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;

/**
 * Detail layer for the Liquid Glass redesign: cover art, glass map pins,
 * empty states and skeleton loading cards.
 *
 * 图片来源说明：全部封面为本文件代码自绘的矢量风景（渐变 + 形状：西湖山水、
 * 荷花、茶园、古塔、长桥、湿地），按地点名/分类关键词与哈希选景选色；
 * 无外部版权素材，不下载任何图片，因此不会破图。
 */
public final class GlassDetails {
    private GlassDetails() {}

    public enum Scene {
        LAKE("湖山"), LOTUS("荷塘"), TEA("茶园"),
        PAGODA("古塔"), BRIDGE("长桥"), WETLAND("湿地");
        public final String label;
        Scene(String label) { this.label = label; }
    }

    /** Keyword first (茶→茶园、荷→荷塘…), otherwise a stable hash of the seed. */
    public static Scene sceneFor(String seed, String category) {
        String text = (seed == null ? "" : seed) + " " + (category == null ? "" : category);
        if (containsAny(text, "茶", "龙井", "茶园")) return Scene.TEA;
        if (containsAny(text, "荷", "莲", "餐饮", "美食", "菜馆", "餐厅")) return Scene.LOTUS;
        if (containsAny(text, "塔", "寺", "庙", "住宿", "旅舍", "酒店")) return Scene.PAGODA;
        if (containsAny(text, "桥", "堤", "拱宸")) return Scene.BRIDGE;
        if (containsAny(text, "湿地", "西溪", "芦")) return Scene.WETLAND;
        if (containsAny(text, "西湖", "湖", "景点")) return Scene.LAKE;
        Scene[] all = Scene.values();
        return all[Math.floorMod(text.hashCode(), all.length)];
    }

    private static boolean containsAny(String text, String... needles) {
        for (String needle : needles) if (text.contains(needle)) return true;
        return false;
    }

    /** Self-drawn scenery cover; decorative, so hidden from accessibility. */
    public static View cover(Activity host, String seed, String category, int cornerDp, boolean topOnly) {
        CoverView view = new CoverView(host, seed, category, cornerDp, topOnly);
        view.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        return view;
    }

    /**
     * Cover with a small glass scene chip pressed over its lower-left edge;
     * the cover itself is the backdrop the lens samples (TravelUi.glassWrap).
     */
    public static FrameLayout coverWithGlassChip(Activity host, String seed, String category,
            int heightDp, int cornerDp, boolean topOnly) {
        FrameLayout frame = new FrameLayout(host);
        View art = cover(host, seed, category, cornerDp, topOnly);
        frame.addView(art, new FrameLayout.LayoutParams(-1, -1));
        TextView chip = TravelUi.text(host, sceneFor(seed, category).label, 12, TravelUi.BLUE, true);
        chip.setGravity(Gravity.CENTER);
        chip.setPadding(dp(host, 12), dp(host, 5), dp(host, 12), dp(host, 5));
        chip.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        View glass = TravelUi.glassWrap(host, art, chip, 14);
        FrameLayout.LayoutParams chipSpace = new FrameLayout.LayoutParams(-2, -2,
            Gravity.BOTTOM | Gravity.START);
        chipSpace.setMargins(dp(host, 12), 0, 0, dp(host, 10));
        frame.addView(glass, chipSpace);
        frame.setLayoutParams(new LinearLayout.LayoutParams(-1, dp(host, heightDp)));
        return frame;
    }

    /** Glass empty state: scenery cover, the original message, one action. */
    public static LinearLayout emptyCard(Activity host, String seed, String message,
            String actionLabel, View.OnClickListener action) {
        LinearLayout card = TravelUi.card(host);
        card.setPadding(0, 0, 0, dp(host, 18));
        card.setClipToOutline(true);
        card.addView(coverWithGlassChip(host, seed, "", 96, 24, true));
        TextView words = TravelUi.text(host, message, 16, TravelUi.INK, false);
        words.setGravity(Gravity.CENTER);
        words.setPadding(dp(host, 20), dp(host, 16), dp(host, 20), 0);
        card.addView(words);
        if (actionLabel != null && action != null) {
            Button button = TravelUi.button(host, actionLabel, true);
            button.setOnClickListener(action);
            LinearLayout.LayoutParams space = new LinearLayout.LayoutParams(-2, -2);
            space.gravity = Gravity.CENTER_HORIZONTAL;
            space.topMargin = dp(host, 14);
            card.addView(button, space);
        }
        return card;
    }

    /**
     * Glass skeleton card: grey-green gradient blocks with a light sweep.
     * Motion is transform/alpha only; static when the system animator
     * duration scale is 0 (animations off).
     */
    public static View skeletonCard(Activity host, String description) {
        FrameLayout frame = new FrameLayout(host);
        LinearLayout card = TravelUi.card(host);
        card.setPadding(dp(host, 18), dp(host, 16), dp(host, 18), dp(host, 16));
        card.addView(block(host, 96, 18));
        card.addView(block(host, -1, 14), spaced(host, 12));
        card.addView(block(host, 180, 14), spaced(host, 8));
        frame.addView(card, new FrameLayout.LayoutParams(-1, -2));
        frame.setContentDescription(description);
        if (!animationsOff(host)) {
            View sweep = new View(host);
            GradientDrawable light = new GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT,
                new int[] {0x00ffffff, 0x66ffffff, 0x00ffffff});
            light.setCornerRadius(dp(host, 24));
            sweep.setBackground(light);
            sweep.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
            frame.addView(sweep, new FrameLayout.LayoutParams(dp(host, 140), -1));
            frame.post(() -> {
                if (!frame.isAttachedToWindow()) return;
                float from = -dp(host, 160);
                float to = frame.getWidth() + dp(host, 20);
                ObjectAnimator animator = ObjectAnimator.ofFloat(sweep, View.TRANSLATION_X, from, to);
                animator.setDuration(1400);
                animator.setRepeatCount(ValueAnimator.INFINITE);
                animator.setRepeatMode(ValueAnimator.RESTART);
                frame.addOnAttachStateChangeListener(new View.OnAttachStateChangeListener() {
                    @Override public void onViewAttachedToWindow(View v) { }
                    @Override public void onViewDetachedFromWindow(View v) { animator.cancel(); }
                });
                animator.start();
            });
        }
        return frame;
    }

    private static View block(Activity host, int widthDp, int heightDp) {
        View view = new View(host);
        GradientDrawable fill = new GradientDrawable(GradientDrawable.Orientation.TL_BR,
            new int[] {0xffcfe0dc, 0xffe3ede8, 0xffc4dcd6});
        fill.setCornerRadius(dp(host, 8));
        view.setBackground(fill);
        view.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        view.setLayoutParams(new LinearLayout.LayoutParams(
            widthDp < 0 ? -1 : dp(host, widthDp), dp(host, heightDp)));
        return view;
    }

    private static LinearLayout.LayoutParams spaced(Activity host, int topDp) {
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(-1, -2);
        params.topMargin = dp(host, topDp);
        return params;
    }

    public static boolean animationsOff(Activity host) {
        try {
            return Settings.Global.getFloat(host.getContentResolver(),
                Settings.Global.ANIMATOR_DURATION_SCALE, 1f) == 0f;
        } catch (RuntimeException ignored) {
            return false;
        }
    }

    /**
     * Glass map pin drawn in code: translucent lake-teal body, white specular
     * edge and highlight, white core carrying the stop number (or a dot when
     * {@code label} is null). Tip at the bottom centre; anchor (0.5, 1).
     */
    public static Bitmap glassPin(Activity host, String label, boolean selected) {
        int width = dp(host, 42), height = dp(host, 54);
        Bitmap bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888);
        Canvas canvas = new Canvas(bitmap);
        Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        float cx = width / 2f, cy = width / 2f, radius = width / 2f - dp(host, 2);
        // Soft contact shadow under the tip.
        paint.setColor(0x330a3d47);
        canvas.drawOval(new RectF(cx - dp(host, 9), height - dp(host, 6),
            cx + dp(host, 9), height - dp(host, 1)), paint);
        Path pin = new Path();
        pin.addCircle(cx, cy, radius, Path.Direction.CW);
        pin.moveTo(cx - radius * 0.62f, cy + radius * 0.72f);
        pin.quadTo(cx - radius * 0.18f, cy + radius * 1.45f, cx, height - dp(host, 3));
        pin.quadTo(cx + radius * 0.18f, cy + radius * 1.45f, cx + radius * 0.62f, cy + radius * 0.72f);
        pin.close();
        paint.setShader(new LinearGradient(0, 0, width, height,
            selected ? 0xf20a5a6b : 0xd90a6e7e, selected ? 0xe62a9d8f : 0xb32a9d8f,
            Shader.TileMode.CLAMP));
        canvas.drawPath(pin, paint);
        paint.setShader(null);
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(dp(host, 2));
        paint.setColor(0xf2ffffff);
        canvas.drawPath(pin, paint);
        if (selected) {
            paint.setStrokeWidth(dp(host, 2));
            paint.setColor(0xffe9c46a);
            canvas.drawCircle(cx, cy, radius - dp(host, 4), paint);
        }
        paint.setStyle(Paint.Style.FILL);
        // Specular highlight, upper left.
        paint.setColor(0x59ffffff);
        canvas.save();
        canvas.rotate(-24f, cx - radius * 0.38f, cy - radius * 0.52f);
        canvas.drawOval(new RectF(cx - radius * 0.72f, cy - radius * 0.72f,
            cx - radius * 0.04f, cy - radius * 0.34f), paint);
        canvas.restore();
        // White core: number for route stops, plain dot for saved pins.
        paint.setColor(0xf5ffffff);
        canvas.drawCircle(cx, cy, radius * 0.52f, paint);
        if (label != null && !label.isEmpty()) {
            paint.setColor(TravelUi.BLUE);
            paint.setTypeface(Typeface.DEFAULT_BOLD);
            paint.setTextAlign(Paint.Align.CENTER);
            // Day-within-day labels ("1-2", #356) shrink to stay in the core.
            paint.setTextSize(dp(host, label.length() > 2 ? 10
                : label.length() > 1 ? 13 : 16));
            canvas.drawText(label, cx, cy - (paint.ascent() + paint.descent()) / 2f, paint);
        } else {
            paint.setColor(TravelUi.BLUE);
            canvas.drawCircle(cx, cy, radius * 0.2f, paint);
        }
        return bitmap;
    }

    private static int dp(Activity host, int n) { return TravelUi.dp(host, n); }

    /** Procedural West-Lake scenery; deterministic per seed, no image assets. */
    private static final class CoverView extends View {
        private final Scene scene;
        private final int variant;
        private final int cornerPx;
        private final boolean topOnly;
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Path path = new Path();

        // Lake-family palettes: sky top, sky bottom, far hill, near hill, water.
        private static final int[][] PALETTES = {
            {0xffbfe3e0, 0xfff3ecd9, 0x8c2a9d8f, 0xd90a6e7e, 0xff9fd0cb},
            {0xffa8dadc, 0xffeaf4ec, 0x8c457b9d, 0xd914586b, 0xff8fc8c0},
            {0xffd9ecec, 0xfff6e7c8, 0x8c7fc8bc, 0xd91d7874, 0xffa8dadc},
            {0xffcfe8e2, 0xffe9f3ec, 0x8c2a9d8f, 0xd90a4a5e, 0xff7fc8bc},
        };

        CoverView(Activity host, String seed, String category, int cornerDp, boolean topOnly) {
            super(host);
            scene = sceneFor(seed, category);
            variant = Math.floorMod((seed == null ? "" : seed).hashCode(), PALETTES.length);
            cornerPx = TravelUi.dp(host, cornerDp);
            this.topOnly = topOnly;
        }

        @Override protected void onDraw(Canvas canvas) {
            super.onDraw(canvas);
            float w = getWidth(), h = getHeight();
            if (w <= 0 || h <= 0) return;
            int[] palette = PALETTES[variant];
            canvas.save();
            path.reset();
            float r = cornerPx;
            if (topOnly) path.addRoundRect(new RectF(0, 0, w, h),
                new float[] {r, r, r, r, 0, 0, 0, 0}, Path.Direction.CW);
            else path.addRoundRect(new RectF(0, 0, w, h), r, r, Path.Direction.CW);
            canvas.clipPath(path);
            paint.setStyle(Paint.Style.FILL);
            paint.setShader(new LinearGradient(0, 0, w * 0.35f, h,
                palette[0], palette[1], Shader.TileMode.CLAMP));
            canvas.drawRect(0, 0, w, h, paint);
            paint.setShader(null);
            // Pale sun, position nudged by palette variant.
            paint.setColor(0x99f6e7c8);
            canvas.drawCircle(w * (0.72f + variant * 0.05f), h * 0.26f, h * 0.17f, paint);
            paint.setColor(0xe6e9c46a);
            canvas.drawCircle(w * (0.72f + variant * 0.05f), h * 0.26f, h * 0.1f, paint);
            hills(canvas, w, h, palette);
            switch (scene) {
                case LOTUS: lotus(canvas, w, h); break;
                case TEA: tea(canvas, w, h, palette); break;
                case PAGODA: pagoda(canvas, w * 0.68f, h * 0.86f, h * 0.62f, 0xe60a4a5e); break;
                case BRIDGE: bridge(canvas, w, h); break;
                case WETLAND: wetland(canvas, w, h); break;
                case LAKE: default:
                    pagoda(canvas, w * 0.8f, h * 0.68f, h * 0.34f, 0xb30a4a5e);
                    boat(canvas, w, h);
                    break;
            }
            water(canvas, w, h, palette);
            canvas.restore();
        }

        private void hills(Canvas canvas, float w, float h, int[] palette) {
            paint.setColor(palette[2]);
            path.reset();
            path.moveTo(0, h * 0.66f);
            path.cubicTo(w * 0.22f, h * 0.34f, w * 0.4f, h * 0.52f, w * 0.58f, h * 0.6f);
            path.cubicTo(w * 0.76f, h * 0.68f, w * 0.88f, h * 0.44f, w, h * 0.56f);
            path.lineTo(w, h); path.lineTo(0, h); path.close();
            canvas.drawPath(path, paint);
            paint.setColor(palette[3]);
            path.reset();
            path.moveTo(0, h * 0.86f);
            path.cubicTo(w * 0.3f, h * 0.56f, w * 0.52f, h * 0.78f, w * 0.74f, h * 0.84f);
            path.cubicTo(w * 0.88f, h * 0.88f, w * 0.95f, h * 0.74f, w, h * 0.8f);
            path.lineTo(w, h); path.lineTo(0, h); path.close();
            canvas.drawPath(path, paint);
        }

        private void water(Canvas canvas, float w, float h, int[] palette) {
            paint.setColor(palette[4]);
            paint.setAlpha(150);
            canvas.drawRect(0, h * 0.88f, w, h, paint);
            paint.setAlpha(255);
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(Math.max(1.5f, h * 0.012f));
            paint.setStrokeCap(Paint.Cap.ROUND);
            paint.setColor(0xccffffff);
            for (int i = 0; i < 5; i++) {
                float y = h * (0.905f + i * 0.02f);
                float x = w * (0.08f + (i * 37 % 60) / 100f);
                canvas.drawLine(x, y, x + w * 0.09f, y, paint);
            }
            paint.setStyle(Paint.Style.FILL);
        }

        private void pagoda(Canvas canvas, float cx, float baseY, float height, int color) {
            paint.setColor(color);
            int tiers = 5;
            float tierH = height / tiers;
            for (int i = 0; i < tiers; i++) {
                float y = baseY - i * tierH;
                float half = height * (0.3f - i * 0.038f);
                // Body
                canvas.drawRect(cx - half * 0.55f, y - tierH * 0.72f, cx + half * 0.55f, y, paint);
                // Upturned eave
                path.reset();
                path.moveTo(cx - half, y - tierH * 0.62f);
                path.quadTo(cx, y - tierH * 1.12f, cx + half, y - tierH * 0.62f);
                path.quadTo(cx, y - tierH * 0.82f, cx - half, y - tierH * 0.62f);
                path.close();
                canvas.drawPath(path, paint);
            }
            canvas.drawRect(cx - height * 0.012f, baseY - height - height * 0.09f,
                cx + height * 0.012f, baseY - height, paint);
            canvas.drawCircle(cx, baseY - height - height * 0.11f, height * 0.025f, paint);
        }

        private void lotus(Canvas canvas, float w, float h) {
            float cx = w * 0.5f, cy = h * 0.78f, size = h * 0.34f;
            paint.setColor(0xcc2a9d8f);
            canvas.drawOval(new RectF(cx - size * 1.5f, cy + size * 0.18f,
                cx - size * 0.25f, cy + size * 0.52f), paint);
            canvas.drawOval(new RectF(cx + size * 0.35f, cy + size * 0.24f,
                cx + size * 1.6f, cy + size * 0.56f), paint);
            int[] petalColors = {0xe6f2b8c6, 0xf2e88ca0, 0xe6f2b8c6};
            for (int i = -1; i <= 1; i++) {
                paint.setColor(petalColors[i + 1]);
                path.reset();
                float px = cx + i * size * 0.52f;
                path.moveTo(px, cy + size * 0.3f);
                path.cubicTo(px - size * 0.42f, cy - size * 0.1f,
                    px - size * 0.18f, cy - size * (i == 0 ? 0.95f : 0.66f),
                    px, cy - size * (i == 0 ? 1.05f : 0.72f));
                path.cubicTo(px + size * 0.18f, cy - size * (i == 0 ? 0.95f : 0.66f),
                    px + size * 0.42f, cy - size * 0.1f, px, cy + size * 0.3f);
                path.close();
                canvas.drawPath(path, paint);
            }
            paint.setColor(0xffe9c46a);
            canvas.drawCircle(cx, cy + size * 0.08f, size * 0.11f, paint);
        }

        private void tea(Canvas canvas, float w, float h, int[] palette) {
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeCap(Paint.Cap.ROUND);
            for (int i = 0; i < 4; i++) {
                float y = h * (0.62f + i * 0.09f);
                paint.setColor(i % 2 == 0 ? 0xd92a9d8f : 0xd914586b);
                paint.setStrokeWidth(h * 0.045f);
                path.reset();
                path.moveTo(-w * 0.05f, y);
                path.cubicTo(w * 0.3f, y - h * 0.12f, w * 0.62f, y + h * 0.05f, w * 1.05f, y - h * 0.08f);
                canvas.drawPath(path, paint);
            }
            paint.setStyle(Paint.Style.FILL);
            paint.setColor(0xe6ffffff);
            for (int i = 0; i < 14; i++) {
                float x = w * ((i * 71 % 92) / 100f + 0.04f);
                float y = h * (0.6f + (i * 29 % 30) / 100f);
                canvas.drawCircle(x, y, Math.max(1.5f, h * 0.012f), paint);
            }
        }

        private void bridge(Canvas canvas, float w, float h) {
            float deckY = h * 0.8f;
            paint.setColor(0xe60a4a5e);
            path.reset();
            path.moveTo(w * 0.08f, deckY);
            path.quadTo(w * 0.5f, deckY - h * 0.3f, w * 0.92f, deckY);
            path.lineTo(w * 0.92f, deckY + h * 0.05f);
            path.quadTo(w * 0.5f, deckY - h * 0.2f, w * 0.08f, deckY + h * 0.05f);
            path.close();
            canvas.drawPath(path, paint);
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(Math.max(2f, h * 0.018f));
            paint.setColor(0xe6ffffff);
            for (int i = 0; i <= 6; i++) {
                float x = w * (0.14f + i * 0.12f);
                float lift = (float) Math.sin(Math.PI * i / 6.0) * h * 0.13f;
                canvas.drawLine(x, deckY - lift, x, deckY - lift - h * 0.09f, paint);
            }
            paint.setColor(0xb32a9d8f);
            for (int i = 0; i < 5; i++) {
                float x = w * (0.06f + i * 0.05f);
                path.reset();
                path.moveTo(x, h * 0.42f);
                path.quadTo(x + w * 0.03f, h * 0.66f, x, h * 0.86f);
                canvas.drawPath(path, paint);
            }
            paint.setStyle(Paint.Style.FILL);
        }

        private void wetland(Canvas canvas, float w, float h) {
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeCap(Paint.Cap.ROUND);
            paint.setStrokeWidth(Math.max(2f, h * 0.016f));
            for (int i = 0; i < 16; i++) {
                float x = w * (0.05f + (i * 59 % 90) / 100f);
                float top = h * (0.48f + (i * 23 % 22) / 100f);
                paint.setColor(i % 3 == 0 ? 0xd9e9c46a : 0xd92a9d8f);
                path.reset();
                path.moveTo(x, h * 0.92f);
                path.quadTo(x + w * 0.015f, (top + h * 0.92f) / 2f, x + w * 0.03f, top);
                canvas.drawPath(path, paint);
            }
            paint.setColor(0xb30a4a5e);
            for (int i = 0; i < 3; i++) {
                float x = w * (0.24f + i * 0.14f), y = h * (0.24f + i * 0.05f), s = h * 0.05f;
                path.reset();
                path.moveTo(x - s, y);
                path.quadTo(x - s * 0.4f, y - s * 0.7f, x, y);
                path.quadTo(x + s * 0.4f, y - s * 0.7f, x + s, y);
                canvas.drawPath(path, paint);
            }
            paint.setStyle(Paint.Style.FILL);
        }

        private void boat(Canvas canvas, float w, float h) {
            float cx = w * 0.34f, y = h * 0.86f, size = h * 0.2f;
            paint.setColor(0xe6ffffff);
            path.reset();
            path.moveTo(cx, y - size);
            path.lineTo(cx, y);
            path.lineTo(cx + size * 0.72f, y);
            path.close();
            canvas.drawPath(path, paint);
            paint.setColor(0xe60a4a5e);
            path.reset();
            path.moveTo(cx - size * 0.72f, y + size * 0.08f);
            path.lineTo(cx + size * 0.92f, y + size * 0.08f);
            path.lineTo(cx + size * 0.6f, y + size * 0.34f);
            path.lineTo(cx - size * 0.42f, y + size * 0.34f);
            path.close();
            canvas.drawPath(path, paint);
        }
    }
}
