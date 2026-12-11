package com.example.travelguide.ui;

import android.animation.ObjectAnimator;
import android.animation.PropertyValuesHolder;
import android.animation.StateListAnimator;
import android.app.Activity;
import android.app.ActivityOptions;
import android.content.Intent;
import android.content.res.ColorStateList;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.os.Build;
import android.view.Gravity;
import android.view.accessibility.AccessibilityNodeInfo;
import android.view.View;
import android.view.WindowInsets;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.ImageButton;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import com.example.travelguide.MainActivity;
import com.example.travelguide.R;
import com.example.travelguide.DeviceProfileActivity;
import com.example.travelguide.itinerary.ItineraryActivity;

public final class TravelUi {
    public static final int BACKGROUND = 0xff101319;
    public static final int PANEL = 0xff1c222e;
    public static final int ON_ACTION = 0xff0d203c;
    public static final int WHITE = 0xffffffff;
    public static final int INK = 0xffeff2f9;
    public static final int SECONDARY = 0xffaeb9cb;
    public static final int BLUE = 0xffa4c6ff;
    public static final int PALE_BLUE = 0xff263852;
    public static final int LINE = 0xff333d4e;
    public static final int WARNING = 0xffffba9a;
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
            ColorStateList.valueOf(0x3391b9ff), fill(bg, px), fill(WHITE, px)));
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
            new int[] {0xf527303f, 0xf0171d27, 0xf5222a38});
        material.setCornerRadius(dp(host, radius));
        material.setStroke(dp(host, 1), 0x55aac2e8);
        return material;
    }

    public static View tabs(Activity host, Tab active) {
        LinearLayout row = new LinearLayout(host);
        row.setBackground(glass(host, 27));
        row.setElevation(dp(host, 4));
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(dp(host, 5), dp(host, 3), dp(host, 5), dp(host, 3));
        for (Tab target : Tab.values()) {
            boolean selected = target == active;
            int color = selected ? BLUE : SECONDARY;
            FrameLayout item = new FrameLayout(host);
            item.setSelected(selected);
            item.setFocusable(true);
            int radius = dp(host, 21);
            item.setBackground(new RippleDrawable(ColorStateList.valueOf(0x4091b9ff),
                null, fill(WHITE, radius)));
            if (selected) {
                View indicator = new View(host);
                indicator.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
                indicator.setBackground(fill(PALE_BLUE, dp(host, 18)));
                item.addView(indicator, new FrameLayout.LayoutParams(dp(host, 42), dp(host, 36), Gravity.CENTER));
            }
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
            int size = dp(host, 23);
            item.addView(icon, new FrameLayout.LayoutParams(size, size, Gravity.CENTER));
            item.setOnClickListener(v -> { if (target != active) open(host, target); });
            StateListAnimator press = new StateListAnimator();
            press.addState(new int[]{android.R.attr.state_pressed}, scaleTo(icon, .93f, 90));
            press.addState(new int[]{}, scaleTo(icon, 1f, 145));
            icon.setDuplicateParentStateEnabled(true);
            icon.setStateListAnimator(press);
            row.addView(item, new LinearLayout.LayoutParams(dp(host, 66), dp(host, 48)));
        }
        return row;
    }

    public static void dock(Activity host, LinearLayout root, View tabs) {
        LinearLayout.LayoutParams params = floatingDockParams();
        params.topMargin = dp(host, 3);
        params.bottomMargin = dp(host, 8);
        root.addView(tabs, params);
    }

    public static ImageButton iconButton(Activity host, int icon, String label, int bg, int fg) {
        ImageButton button = new ImageButton(host);
        int radius = dp(host, 24);
        button.setMinimumHeight(dp(host, 48));
        button.setMinimumWidth(dp(host, 48));
        int padding = dp(host, 10);
        button.setPadding(padding, padding, padding, padding);
        button.setScaleType(ImageView.ScaleType.CENTER_INSIDE);
        button.setImageResource(icon);
        button.setImageTintList(new ColorStateList(
            new int[][] {new int[] {-android.R.attr.state_enabled}, new int[0]},
            new int[] {0xff7c8799, fg}));
        button.setStateListAnimator(null);
        button.setBackground(new RippleDrawable(
            ColorStateList.valueOf(0x3391b9ff), fill(bg, radius), fill(WHITE, radius)));
        describeAction(button, label);
        return button;
    }

    public static void describeAction(View action, String name) {
        action.setContentDescription(name);
        action.setTooltipText(name);
    }

    public static ImageView accountAvatar(Activity host, int sizeDp) {
        ImageView image = new ImageView(host);
        image.setBackground(fill(PALE_BLUE, dp(host, sizeDp / 2)));
        image.setClipToOutline(true);
        image.setContentDescription("账户头像");
        setAccountAvatar(image, null);
        return image;
    }

    public static void setAccountAvatar(ImageView image, Bitmap bitmap) {
        image.setScaleType(bitmap == null ? ImageView.ScaleType.CENTER : ImageView.ScaleType.CENTER_CROP);
        if (bitmap == null) image.setImageResource(R.drawable.ico_account);
        else image.setImageBitmap(bitmap);
    }

    private static ObjectAnimator scaleTo(View icon, float scale, int durationMs) {
        return ObjectAnimator.ofPropertyValuesHolder(icon,
            PropertyValuesHolder.ofFloat(View.SCALE_X, scale),
            PropertyValuesHolder.ofFloat(View.SCALE_Y, scale)).setDuration(durationMs);
    }

    public static LinearLayout.LayoutParams floatingDockParams() {
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(-2, -2);
        params.gravity = Gravity.CENTER_HORIZONTAL;
        return params;
    }

    public static Button button(Activity host, String label, boolean filled) {
        Button button = new Button(host);
        button.setText(label);
        soften(host, button, filled ? BLUE : PALE_BLUE, filled ? ON_ACTION : BLUE, 16);
        return button;
    }

    private static void open(Activity host, Tab target) {
        Class<? extends Activity> destination = target == Tab.TRAVEL ? MainActivity.class
            : target == Tab.CHAT ? ItineraryActivity.class : DeviceProfileActivity.class;
        // Reorder an existing tab page to the front instead of finishing the
        // current one, so switching tabs keeps each page's state (chosen
        // places, draft preferences, unsubmitted account form) intact.
        Intent intent = new Intent(host, destination).addFlags(
            Intent.FLAG_ACTIVITY_REORDER_TO_FRONT | Intent.FLAG_ACTIVITY_SINGLE_TOP);
        host.startActivity(intent, ActivityOptions.makeCustomAnimation(
            host, android.R.anim.fade_in, android.R.anim.fade_out).toBundle());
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
