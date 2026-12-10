package com.example.travelguide.ui;

import android.animation.ObjectAnimator;
import android.animation.PropertyValuesHolder;
import android.animation.StateListAnimator;
import android.app.Activity;
import android.app.ActivityOptions;
import android.content.Intent;
import android.content.res.ColorStateList;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.os.Build;
import android.view.Gravity;
import android.view.accessibility.AccessibilityNodeInfo;
import android.view.View;
import android.view.WindowInsets;
import android.view.animation.DecelerateInterpolator;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;

import com.example.travelguide.MainActivity;
import com.example.travelguide.DeviceProfileActivity;
import com.example.travelguide.itinerary.ItineraryActivity;

public final class TravelUi {
    public static final int BACKGROUND = 0xfff4f7f9;
    public static final int WHITE = 0xffffffff;
    public static final int INK = 0xff142938;
    public static final int SECONDARY = 0xff496272;
    public static final int BLUE = 0xff075b79;
    public static final int PALE_BLUE = 0xffe1f1f6;
    public static final int LINE = 0xffdde7ec;
    public static final int WARNING = 0xff8c4023;
    public enum Tab { TRAVEL, CHAT, ME }
    private TravelUi() {}

    public static int dp(Activity host, int n) {
        return Math.round(n * host.getResources().getDisplayMetrics().density);
    }

    public static GradientDrawable fill(int c, int radiusPx) {
        GradientDrawable drawable = new GradientDrawable();
        drawable.setColor(c);
        drawable.setCornerRadius(radiusPx);
        return drawable;
    }

    public static LinearLayout column(Activity host) {
        LinearLayout v = new LinearLayout(host);
        v.setOrientation(LinearLayout.VERTICAL);
        return v;
    }

    public static TextView text(Activity host, String title, int sp, int color, boolean bold) {
        TextView view = new TextView(host);
        view.setText(title); view.setTextSize(sp); view.setTextColor(color);
        if (bold) view.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        return view;
    }

    public static void inset(Activity host, View root) {
        inset(host, root, null);
    }

    public static void inset(Activity host, View root, View hideWithKeyboard) {
        root.setBackgroundColor(BACKGROUND);
        if (Build.VERSION.SDK_INT >= 30) {
            root.setOnApplyWindowInsetsListener((view, insets) -> {
                android.graphics.Insets system = insets.getInsets(
                    WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout());
                android.graphics.Insets ime = insets.getInsets(WindowInsets.Type.ime());
                view.setPadding(system.left, system.top, system.right, Math.max(system.bottom, ime.bottom));
                if (hideWithKeyboard != null) {
                    int visibility = insets.isVisible(WindowInsets.Type.ime()) ? View.GONE : View.VISIBLE;
                    if (hideWithKeyboard.getVisibility() != visibility) hideWithKeyboard.setVisibility(visibility);
                }
                return insets;
            });
        } else root.setFitsSystemWindows(true);
        host.getWindow().getDecorView().setSystemUiVisibility(
            View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR | View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR);
    }

    public static void soften(Activity host, Button button, int bg, int fg, int radius) {
        int px = dp(host, radius);
        button.setAllCaps(false);
        button.setTextColor(fg);
        button.setMinHeight(dp(host, 48));
        button.setElevation(0);
        button.setStateListAnimator(null);
        button.setBackgroundTintList(null);
        button.setBackground(new RippleDrawable(
            ColorStateList.valueOf(0x223261a6), fill(bg, px), fill(WHITE, px)));
        button.setPadding(dp(host, 12), dp(host, 4), dp(host, 12), dp(host, 4));
    }

    public static void separator(Activity host, LinearLayout parent) {
        View line = new View(host);
        line.setBackgroundColor(LINE);
        line.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        parent.addView(line, new LinearLayout.LayoutParams(-1, dp(host, 1)));
    }

    public static TextView heading(Activity host, String name, int sp) {
        TextView heading = text(host, name, sp, INK, true);
        if (Build.VERSION.SDK_INT >= 28) heading.setAccessibilityHeading(true);
        return heading;
    }

    public static GradientDrawable outline(Activity host, int bg, int radius) {
        GradientDrawable shape = fill(bg, dp(host, radius));
        shape.setStroke(dp(host, 1), LINE);
        return shape;
    }

    public static GradientDrawable glass(Activity host, int radius) {
        GradientDrawable material = new GradientDrawable(GradientDrawable.Orientation.TL_BR,
            new int[] {0xeaffffff, 0xa5effaff, 0xbbffffff});
        material.setCornerRadius(dp(host, radius));
        material.setStroke(dp(host, 1), 0xd9ffffff);
        return material;
    }

    public static GradientDrawable mapBackdrop() {
        return new GradientDrawable(GradientDrawable.Orientation.TR_BL,
            new int[] {0xffcee9de, 0xffe5f1ed, 0xffc8e2ef});
    }

    public static Drawable chrome(Activity host, int radius) {
        return new GlassChrome(dp(host, radius), host.getResources().getDisplayMetrics().density, false);
    }

    public static void glassControl(Activity host, View view, int radius) {
        view.setBackground(new RippleDrawable(ColorStateList.valueOf(0x19075b79),
            chrome(host, radius), fill(WHITE, dp(host, radius))));
        view.setElevation(dp(host, 5));
        pressMotion(view);
    }

    private static void pressMotion(View view) {
        StateListAnimator states = new StateListAnimator();
        states.addState(new int[] {android.R.attr.state_enabled, android.R.attr.state_pressed},
            scaleTo(view, .95f, 90));
        states.addState(new int[0], scaleTo(view, 1f, 155));
        view.setStateListAnimator(states);
    }

    private static ObjectAnimator scaleTo(View view, float scale, long duration) {
        ObjectAnimator animator = ObjectAnimator.ofPropertyValuesHolder(view,
            PropertyValuesHolder.ofFloat(View.SCALE_X, scale), PropertyValuesHolder.ofFloat(View.SCALE_Y, scale));
        animator.setDuration(duration);
        animator.setInterpolator(new DecelerateInterpolator());
        return animator;
    }

    public static View tabs(Activity host, Tab active) {
        LinearLayout row = new LinearLayout(host);
        row.setBackground(chrome(host, 32));
        row.setElevation(dp(host, 5));
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(dp(host, 7), dp(host, 5), dp(host, 7), dp(host, 5));
        for (Tab target : Tab.values()) {
            boolean selected = target == active;
            int color = selected ? BLUE : INK;
            LinearLayout item = column(host);
            item.setGravity(Gravity.CENTER);
            item.setSelected(selected);
            item.setFocusable(true);
            int radius = dp(host, 25);
            Drawable lens = selected ? new GlassChrome(radius, host.getResources().getDisplayMetrics().density, true) : null;
            item.setBackground(new RippleDrawable(ColorStateList.valueOf(0x19075b79), lens, fill(WHITE, radius)));
            item.setMinimumHeight(dp(host, 50));
            pressMotion(item);
            item.setPadding(0, dp(host, 4), 0, dp(host, 4));
            String name = target == Tab.TRAVEL ? "地图" : target == Tab.CHAT ? "对话" : "我的";
            item.setContentDescription(name);
            item.setAccessibilityDelegate(new View.AccessibilityDelegate() {
                @Override public void onInitializeAccessibilityNodeInfo(View v, AccessibilityNodeInfo info) {
                    super.onInitializeAccessibilityNodeInfo(v, info);
                    info.setClassName(Button.class.getName());
                    info.setSelected(selected);
                }
            });
            Icon icon = new Icon(host, target, color);
            icon.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
            icon.setPadding(dp(host, 3), dp(host, 3), dp(host, 3), dp(host, 3));
            item.addView(icon, new LinearLayout.LayoutParams(dp(host, 30), dp(host, 30)));
            item.setOnClickListener(v -> { if (target != active) open(host, active, target); });
            LinearLayout.LayoutParams each = new LinearLayout.LayoutParams(0, -2, 1);
            each.setMargins(dp(host, 4), 0, dp(host, 4), 0);
            row.addView(item, each);
        }
        return row;
    }

    public static void dock(Activity host, LinearLayout root, View tabs) {
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(-1, -2);
        params.setMargins(dp(host, 17), dp(host, 3), dp(host, 17), dp(host, 8));
        root.addView(tabs, params);
    }

    private static void open(Activity host, Tab active, Tab target) {
        Class<? extends Activity> destination = target == Tab.TRAVEL ? MainActivity.class
            : target == Tab.CHAT ? ItineraryActivity.class : DeviceProfileActivity.class;
        Intent intent = new Intent(host, destination).addFlags(
            Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP);
        host.startActivity(intent, ActivityOptions.makeCustomAnimation(
            host, android.R.anim.fade_in, android.R.anim.fade_out).toBundle());
        if (active != Tab.TRAVEL && target != Tab.TRAVEL) host.finish();
    }

    private static final class Icon extends View {
        private final Tab tab;
        private final Paint pen = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Path path = new Path();
        Icon(Activity host, Tab tab, int color) {
            super(host); this.tab = tab;
            pen.setColor(color); pen.setStrokeWidth(1.75f); pen.setStyle(Paint.Style.STROKE);
            pen.setStrokeJoin(Paint.Join.ROUND); pen.setStrokeCap(Paint.Cap.ROUND);
        }
        @Override protected void onDraw(Canvas c) {
            super.onDraw(c);
            c.save();
            c.translate(getPaddingLeft(), getPaddingTop());
            c.scale((getWidth() - getPaddingLeft() - getPaddingRight()) / 24f,
                (getHeight() - getPaddingTop() - getPaddingBottom()) / 24f);
            path.reset();
            if (tab == Tab.TRAVEL) {
                path.moveTo(12, 21);
                path.cubicTo(10.3f, 19, 5, 13.6f, 5, 9.8f);
                path.cubicTo(5, 5.9f, 8.1f, 3, 12, 3);
                path.cubicTo(15.9f, 3, 19, 5.9f, 19, 9.8f);
                path.cubicTo(19, 13.6f, 13.7f, 19, 12, 21);
                path.close();
                c.drawPath(path, pen);
                c.drawCircle(12, 10, 2.6f, pen);
            } else if (tab == Tab.CHAT) {
                path.moveTo(4, 7); path.quadTo(4, 4, 8, 4); path.lineTo(16, 4);
                path.quadTo(20, 4, 20, 8); path.lineTo(20, 13); path.quadTo(20, 17, 16, 17);
                path.lineTo(10, 17); path.lineTo(5, 21); path.lineTo(5, 16);
                path.quadTo(4, 15, 4, 13); path.close(); c.drawPath(path, pen);
                c.drawLine(8, 10.5f, 16, 10.5f, pen);
            } else {
                c.drawCircle(12, 7.5f, 3.2f, pen);
                path.moveTo(4.5f, 20); path.quadTo(4.5f, 13.5f, 12, 13.5f);
                path.quadTo(19.5f, 13.5f, 19.5f, 20); path.close(); c.drawPath(path, pen);
            }
            c.restore();
        }
    }
}
