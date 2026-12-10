package com.example.travelguide.ui;

import android.app.Activity;
import android.app.ActivityOptions;
import android.content.Intent;
import android.content.res.ColorStateList;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.os.Build;
import android.view.Gravity;
import android.view.View;
import android.view.WindowInsets;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;

import com.example.travelguide.MainActivity;
import com.example.travelguide.DeviceProfileActivity;
import com.example.travelguide.itinerary.ItineraryActivity;

public final class TravelUi {
    public static final int BACKGROUND = 0xfff5f6f8;
    public static final int WHITE = 0xffffffff;
    public static final int INK = 0xff151b29;
    public static final int SECONDARY = 0xff596375;
    public static final int BLUE = 0xff1956b6;
    public static final int PALE_BLUE = 0xffeaf1ff;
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
        root.setBackgroundColor(BACKGROUND);
        if (Build.VERSION.SDK_INT >= 30) {
            root.setOnApplyWindowInsetsListener((view, insets) -> {
                android.graphics.Insets system = insets.getInsets(
                    WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout());
                android.graphics.Insets ime = insets.getInsets(WindowInsets.Type.ime());
                view.setPadding(system.left, system.top, system.right, Math.max(system.bottom, ime.bottom));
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

    public static View tabs(Activity host, Tab active) {
        LinearLayout outer = column(host);
        outer.setBackgroundColor(WHITE);
        View line = new View(host); line.setBackgroundColor(0xffe5e8ee);
        outer.addView(line, new LinearLayout.LayoutParams(-1, dp(host, 1)));
        LinearLayout row = new LinearLayout(host);
        row.setPadding(dp(host, 10), dp(host, 4), dp(host, 10), dp(host, 4));
        for (Tab target : Tab.values()) {
            boolean selected = target == active;
            int color = selected ? BLUE : SECONDARY;
            LinearLayout item = column(host);
            item.setGravity(Gravity.CENTER);
            item.setSelected(selected);
            item.setFocusable(true);
            int radius = dp(host, 16);
            item.setBackground(new RippleDrawable(ColorStateList.valueOf(0x224375be),
                fill(selected ? PALE_BLUE : WHITE, radius), fill(WHITE, radius)));
            String name = target == Tab.TRAVEL ? "出行" : target == Tab.CHAT ? "对话" : "我的";
            Icon icon = new Icon(host, target, color);
            icon.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
            item.addView(icon, new LinearLayout.LayoutParams(dp(host, 23), dp(host, 23)));
            TextView label = text(host, name, 12, color, selected);
            label.setGravity(Gravity.CENTER);
            item.addView(label);
            item.setOnClickListener(v -> { if (target != active) open(host, target); });
            LinearLayout.LayoutParams each = new LinearLayout.LayoutParams(0, dp(host, 53), 1);
            each.setMargins(dp(host, 4), 0, dp(host, 4), 0);
            row.addView(item, each);
        }
        outer.addView(row);
        return outer;
    }

    public static Button button(Activity host, String label, boolean filled) {
        Button button = new Button(host);
        button.setText(label);
        soften(host, button, filled ? BLUE : PALE_BLUE, filled ? WHITE : BLUE, 16);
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
            c.save(); c.scale(getWidth()/24f, getHeight()/24f);
            path.reset();
            if (tab == Tab.TRAVEL) {
                c.drawCircle(12, 12, 9, pen);
                path.moveTo(16, 8); path.lineTo(13.6f, 13.6f);
                path.lineTo(8, 16); path.lineTo(10.4f, 10.4f); path.close();
                c.drawPath(path, pen);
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
