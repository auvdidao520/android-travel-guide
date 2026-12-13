package com.example.travelguide.ui;

import android.animation.Animator;
import android.animation.AnimatorListenerAdapter;
import android.animation.ArgbEvaluator;
import android.animation.ValueAnimator;
import android.app.Activity;
import android.app.ActivityOptions;
import android.content.Context;
import android.content.Intent;
import android.content.res.ColorStateList;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.os.Build;
import android.provider.Settings;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.VelocityTracker;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.ViewGroup;
import android.view.ViewParent;
import android.view.WindowInsets;
import android.view.accessibility.AccessibilityNodeInfo;
import android.animation.TimeInterpolator;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.FrameLayout;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.WeakHashMap;
import java.util.function.Supplier;

import com.example.travelguide.MainActivity;
import com.example.travelguide.R;
import com.example.travelguide.DeviceProfileActivity;
import com.example.travelguide.itinerary.ItineraryActivity;
import com.qmdeve.liquidglass.widget.LiquidGlassView;

public final class TravelUi {
    public static final int BACKGROUND = 0xffeaf2f0;
    public static final int WHITE = 0xffffffff;
    public static final int INK = 0xff0e222b;
    public static final int SECONDARY = 0xff52707c;
    public static final int BLUE = 0xff0a6e7e;
    public static final int PALE_BLUE = 0xffd9ecec;
    public static final int LINE = 0xffd3e2e0;
    public static final int WARNING = 0xff8c4023;
    public static final int WALK_LINE = 0xff007c6f; // walking polyline on the map
    public enum Tab { TRAVEL, CHAT, ME }
    private TravelUi() {}

    public static int dp(Activity host, int n) {
        return Math.round(n * host.getResources().getDisplayMetrics().density);
    }

    // ------------------------------------------------------------------
    // Liquid Glass motion primitives.
    //
    // One parameter set, shared with the HTML preview so the native build
    // moves like the mock. Everything animates transform/alpha only; the
    // glass blur/refraction is never redrawn per frame. When the system
    // animator duration scale is 0 every primitive lands on its end state
    // immediately (see animationsEnabled).
    // ------------------------------------------------------------------

    /** Spring curve: cubic-bezier(0.34, 1.4, 0.4, 1), overshoots past 1
     *  then settles — the elastic Liquid Glass feel. Aligned with the HTML
     *  preview (liquid-glass-preview.html --spring), which is canonical. */
    public static final TimeInterpolator SPRING = new CubicBezierInterpolator(.34f, 1.4f, .4f, 1f);
    /** Press-down curve: cubic-bezier(0.2, 0, 0, 1), fast in, no overshoot. */
    public static final TimeInterpolator EASE_OUT = new CubicBezierInterpolator(.2f, 0f, 0f, 1f);

    public static final long DOCK_SLIDE_MS = 420;      // dock capsule slide
    public static final long PRESS_DOWN_MS = 120;      // pressable down
    public static final long PRESS_RELEASE_MS = 380;   // pressable spring back
    public static final long TRANSITION_MS = 320;      // page enter/exit (res/anim)
    public static final long STAGGER_STEP_MS = 45;     // enterStagger per-child delay
    public static final long ENTER_MS = 360;           // reveal / bubbleIn
    public static final long SHEET_SNAP_MS = 420;      // sheet snap spring (preview .sheet.snap)

    public static final float PRESS_SCALE = .97f;              // pressable down scale
    public static final float PRESS_ALPHA_FACTOR = .92f;       // pressable down alpha (x resting)
    public static final float DOCK_STRETCH_SCALE_X = 1.12f;    // capsule stretch mid-slide
    public static final float TAB_ICON_SELECTED_SCALE = 1.08f; // selected tab icon scale
    public static final int TAB_ICON_LIFT_DP = 2;              // selected tab icon lift
    public static final int ENTER_RISE_DP = 24;                // reveal rise distance
    public static final float BUBBLE_START_SCALE = .92f;       // bubbleIn start scale
    public static final float SHEET_OVERSCROLL_RESISTANCE = .35f; // drag past end snap
    public static final float SHEET_FLING_PX_PER_SEC = 900f;   // fling picks next snap

    private static final ArgbEvaluator ARGB = new ArgbEvaluator();
    private static final Map<View, PressState> PRESS_STATES = new WeakHashMap<>();
    private static final Map<View, ValueAnimator> ENTRANCE_ANIMATORS = new WeakHashMap<>();

    /** False when the user turned system animations off (animator duration
     *  scale 0); every primitive then jumps straight to its end state. */
    public static boolean animationsEnabled(Context context) {
        if (!ValueAnimator.areAnimatorsEnabled()) return false;
        try {
            return Settings.Global.getFloat(context.getContentResolver(),
                Settings.Global.ANIMATOR_DURATION_SCALE, 1f) != 0f;
        } catch (RuntimeException unreadable) {
            return true;
        }
    }

    private static float lerp(float from, float to, float fraction) {
        return from + (to - from) * fraction;
    }

    private static float clamp01(float value) {
        return Math.max(0f, Math.min(1f, value));
    }

    private static void cancelQuietly(ValueAnimator animator) {
        if (animator == null) return;
        animator.removeAllUpdateListeners();
        animator.removeAllListeners();
        animator.cancel();
    }

    /**
     * Elastic press feedback: scale to {@link #PRESS_SCALE} and dip alpha
     * while touched, spring back on release. Observes touches only — it
     * never consumes a click, so Ripple and OnClickListener keep working.
     * Idempotent; call before installing your own OnTouchListener, which
     * would replace this one.
     */
    public static void pressable(View view) {
        if (view == null || PRESS_STATES.containsKey(view)) return;
        PressState state = new PressState();
        PRESS_STATES.put(view, state);
        int slop = ViewConfiguration.get(view.getContext()).getScaledTouchSlop();
        view.setOnTouchListener((v, event) -> {
            switch (event.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    if (!v.isEnabled()) return false;
                    state.pressed = true;
                    state.baseAlpha = v.getAlpha();
                    animatePress(v, state, true);
                    break;
                case MotionEvent.ACTION_MOVE:
                    if (state.pressed && (event.getX() < -slop || event.getY() < -slop
                            || event.getX() > v.getWidth() + slop
                            || event.getY() > v.getHeight() + slop)) {
                        state.pressed = false;
                        animatePress(v, state, false);
                    }
                    break;
                case MotionEvent.ACTION_UP:
                case MotionEvent.ACTION_CANCEL:
                    if (state.pressed) {
                        state.pressed = false;
                        animatePress(v, state, false);
                    }
                    break;
                default:
                    break;
            }
            // Clickable views must see the event in onTouchEvent (click,
            // Ripple, pressed state), so only observe. A non-clickable view
            // (a plain card) would otherwise never receive ACTION_UP and
            // stay shrunk, so consume there; a scrolling parent can still
            // intercept and deliver ACTION_CANCEL.
            return !v.isClickable() && !v.isLongClickable();
        });
    }

    private static void animatePress(View view, PressState state, boolean down) {
        cancelQuietly(state.animator);
        float toScale = down ? PRESS_SCALE : 1f;
        float toAlpha = down ? state.baseAlpha * PRESS_ALPHA_FACTOR : state.baseAlpha;
        if (!animationsEnabled(view.getContext())) {
            view.setScaleX(toScale);
            view.setScaleY(toScale);
            view.setAlpha(toAlpha);
            return;
        }
        float fromScale = view.getScaleX();
        float fromAlpha = view.getAlpha();
        ValueAnimator animator = ValueAnimator.ofFloat(0f, 1f);
        animator.setDuration(down ? PRESS_DOWN_MS : PRESS_RELEASE_MS);
        animator.setInterpolator(down ? EASE_OUT : SPRING);
        animator.addUpdateListener(animation -> {
            float fraction = (Float) animation.getAnimatedValue();
            float scale = lerp(fromScale, toScale, fraction);
            view.setScaleX(scale);
            view.setScaleY(scale);
            view.setAlpha(clamp01(lerp(fromAlpha, toAlpha, fraction)));
        });
        state.animator = animator;
        animator.start();
    }

    /** Entrance for one view: fade in while rising {@link #ENTER_RISE_DP}dp
     *  on the spring curve, after {@code delayMs}. */
    public static void reveal(View view, long delayMs) {
        if (view == null) return;
        cancelQuietly(ENTRANCE_ANIMATORS.remove(view));
        if (!animationsEnabled(view.getContext())) {
            view.setAlpha(1f);
            view.setTranslationY(0f);
            return;
        }
        float risePx = ENTER_RISE_DP * view.getResources().getDisplayMetrics().density;
        view.setAlpha(0f);
        view.setTranslationY(risePx);
        ValueAnimator animator = ValueAnimator.ofFloat(0f, 1f);
        animator.setDuration(ENTER_MS);
        animator.setStartDelay(Math.max(0, delayMs));
        animator.setInterpolator(SPRING);
        animator.addUpdateListener(animation -> {
            float fraction = (Float) animation.getAnimatedValue();
            view.setAlpha(clamp01(fraction));
            view.setTranslationY(lerp(risePx, 0f, fraction));
        });
        animator.addListener(new AnimatorListenerAdapter() {
            @Override public void onAnimationEnd(Animator animation) {
                view.setAlpha(1f);
                view.setTranslationY(0f);
            }
        });
        ENTRANCE_ANIMATORS.put(view, animator);
        animator.start();
    }

    public static void reveal(View view) {
        reveal(view, 0);
    }

    /** Staggered entrance: each visible child of {@code root} reveals
     *  {@link #STAGGER_STEP_MS} after the previous one. Call once the page
     *  content is assembled; GONE children are left untouched. */
    public static void enterStagger(ViewGroup root) {
        if (root == null) return;
        int index = 0;
        for (int i = 0; i < root.getChildCount(); i++) {
            View child = root.getChildAt(i);
            if (child.getVisibility() == View.GONE) continue;
            // Cap the delay: a long list must not leave its tail invisible
            // for seconds (10 steps = 450ms max), below-fold cards included.
            reveal(child, Math.min(index, 10) * STAGGER_STEP_MS);
            index++;
        }
    }

    /** Chat bubble entrance: scale {@link #BUBBLE_START_SCALE} to 1 with a
     *  fade, anchored at the bubble's bottom-center. */
    public static void bubbleIn(View view) {
        if (view == null) return;
        cancelQuietly(ENTRANCE_ANIMATORS.remove(view));
        if (!animationsEnabled(view.getContext())) {
            view.setAlpha(1f);
            view.setScaleX(1f);
            view.setScaleY(1f);
            return;
        }
        if (view.getWidth() > 0 && view.getHeight() > 0) {
            view.setPivotX(view.getWidth() / 2f);
            view.setPivotY(view.getHeight());
        } else {
            view.addOnLayoutChangeListener(new View.OnLayoutChangeListener() {
                @Override public void onLayoutChange(View v, int l, int t, int r, int b,
                        int ol, int ot, int or, int ob) {
                    v.removeOnLayoutChangeListener(this);
                    v.setPivotX(v.getWidth() / 2f);
                    v.setPivotY(v.getHeight());
                }
            });
        }
        view.setAlpha(0f);
        view.setScaleX(BUBBLE_START_SCALE);
        view.setScaleY(BUBBLE_START_SCALE);
        ValueAnimator animator = ValueAnimator.ofFloat(0f, 1f);
        animator.setDuration(ENTER_MS);
        animator.setInterpolator(SPRING);
        animator.addUpdateListener(animation -> {
            float fraction = (Float) animation.getAnimatedValue();
            float scale = lerp(BUBBLE_START_SCALE, 1f, fraction);
            view.setAlpha(clamp01(fraction));
            view.setScaleX(scale);
            view.setScaleY(scale);
        });
        animator.addListener(new AnimatorListenerAdapter() {
            @Override public void onAnimationEnd(Animator animation) {
                view.setAlpha(1f);
                view.setScaleX(1f);
                view.setScaleY(1f);
            }
        });
        ENTRANCE_ANIMATORS.put(view, animator);
        animator.start();
    }

    /** Notified after a draggable sheet settles on a snap offset. */
    public interface SheetSnapListener {
        void onSnapped(int index, int offsetPx);
    }

    public static void makeSheetDraggable(View sheet, View handle, int... snapOffsetsPx) {
        makeSheetDraggable(sheet, handle, null, snapOffsetsPx);
    }

    /**
     * Finger-following sheet: dragging {@code handle} moves {@code sheet}'s
     * translationY 1:1 (with resistance past the end snaps); releasing
     * springs to the nearest snap offset, or the next one in the fling
     * direction. Snap offsets are translationY values in px, any order.
     * The handle's touches are consumed, so give the sheet a button or
     * other non-gesture path to the same states for accessibility.
     */
    public static void makeSheetDraggable(View sheet, View handle,
            SheetSnapListener listener, int... snapOffsetsPx) {
        if (snapOffsetsPx == null) return;
        int[] fixed = snapOffsetsPx.clone();
        makeSheetDraggable(sheet, handle, listener, () -> fixed);
    }

    /**
     * Same sheet, but the snap offsets are re-read on every touch:
     * a collapsed offset capped by the stage's current height
     * (#833) must follow the window, not the size at creation.
     */
    public static void makeSheetDraggable(View sheet, View handle,
            SheetSnapListener listener, Supplier<int[]> snapOffsetsPx) {
        if (sheet == null || handle == null || snapOffsetsPx == null) return;
        float[] downRawY = new float[1];
        int slop = ViewConfiguration.get(handle.getContext()).getScaledTouchSlop();
        float[] startTranslationY = new float[1];
        boolean[] dragging = new boolean[1];
        ValueAnimator[] snapAnimator = new ValueAnimator[1];
        VelocityTracker[] tracker = new VelocityTracker[1];
        handle.setOnTouchListener((v, event) -> {
            int[] snaps = snapOffsetsPx.get();
            if (snaps == null || snaps.length == 0) return true;
            snaps = snaps.clone();
            Arrays.sort(snaps);
            switch (event.getActionMasked()) {
                case MotionEvent.ACTION_DOWN: {
                    cancelQuietly(snapAnimator[0]);
                    sheet.animate().cancel(); // a click-toggle animation may be running
                    snapAnimator[0] = null;
                    dragging[0] = true;
                    downRawY[0] = event.getRawY();
                    startTranslationY[0] = sheet.getTranslationY();
                    if (tracker[0] != null) tracker[0].recycle();
                    tracker[0] = VelocityTracker.obtain();
                    tracker[0].addMovement(event);
                    ViewParent parent = v.getParent();
                    if (parent != null) parent.requestDisallowInterceptTouchEvent(true);
                    return true;
                }
                case MotionEvent.ACTION_MOVE: {
                    if (!dragging[0]) return true;
                    if (tracker[0] != null) tracker[0].addMovement(event);
                    float target = startTranslationY[0] + event.getRawY() - downRawY[0];
                    float min = snaps[0];
                    float max = snaps[snaps.length - 1];
                    if (target < min) target = min + (target - min) * SHEET_OVERSCROLL_RESISTANCE;
                    else if (target > max) target = max + (target - max) * SHEET_OVERSCROLL_RESISTANCE;
                    sheet.setTranslationY(target);
                    return true;
                }
                case MotionEvent.ACTION_UP:
                case MotionEvent.ACTION_CANCEL: {
                    if (!dragging[0]) return true;
                    dragging[0] = false;
                    float velocityY = 0f;
                    if (tracker[0] != null) {
                        tracker[0].addMovement(event);
                        tracker[0].computeCurrentVelocity(1000);
                        velocityY = tracker[0].getYVelocity();
                        tracker[0].recycle();
                        tracker[0] = null;
                    }
                    ViewParent parent = v.getParent();
                    if (parent != null) parent.requestDisallowInterceptTouchEvent(false);
                    float current = sheet.getTranslationY();
                    // A tap (not a drag) is the handle's click: settle on the
                    // nearest snap without animating, then let the click
                    // handler (e.g. expand/collapse toggle) drive the sheet,
                    // so keyboard/accessibility users get the same states.
                    if (event.getActionMasked() == MotionEvent.ACTION_UP
                            && Math.abs(event.getRawY() - downRawY[0]) < slop
                            && handle.hasOnClickListeners()) {
                        cancelQuietly(snapAnimator[0]);
                        snapAnimator[0] = null;
                        sheet.setTranslationY(snaps[nearestSnap(snaps, current)]);
                        handle.performClick();
                        return true;
                    }
                    int index = nearestSnap(snaps, current);
                    if (event.getActionMasked() == MotionEvent.ACTION_UP) {
                        if (velocityY > SHEET_FLING_PX_PER_SEC) {
                            while (index < snaps.length - 1 && snaps[index] <= current) index++;
                        } else if (velocityY < -SHEET_FLING_PX_PER_SEC) {
                            while (index > 0 && snaps[index] >= current) index--;
                        }
                    }
                    int snapIndex = index;
                    int snapOffset = snaps[index];
                    if (!animationsEnabled(sheet.getContext())) {
                        sheet.setTranslationY(snapOffset);
                        if (listener != null) listener.onSnapped(snapIndex, snapOffset);
                        return true;
                    }
                    ValueAnimator animator = ValueAnimator.ofFloat(0f, 1f);
                    animator.setDuration(SHEET_SNAP_MS);
                    animator.setInterpolator(SPRING);
                    animator.addUpdateListener(animation -> sheet.setTranslationY(
                        lerp(current, snapOffset, (Float) animation.getAnimatedValue())));
                    animator.addListener(new AnimatorListenerAdapter() {
                        @Override public void onAnimationEnd(Animator animation) {
                            sheet.setTranslationY(snapOffset);
                            snapAnimator[0] = null;
                            if (listener != null) listener.onSnapped(snapIndex, snapOffset);
                        }
                    });
                    snapAnimator[0] = animator;
                    animator.start();
                    return true;
                }
                default:
                    return true;
            }
        });
    }

    private static int nearestSnap(int[] snaps, float translationY) {
        int best = 0;
        for (int i = 1; i < snaps.length; i++) {
            if (Math.abs(snaps[i] - translationY) < Math.abs(snaps[best] - translationY)) best = i;
        }
        return best;
    }

    private static final class PressState {
        boolean pressed;
        float baseAlpha = 1f;
        ValueAnimator animator;
    }

    /** Cubic-bezier easing evaluated directly, so control-point y may
     *  overshoot past 1 (spring) — solved by bisection on x(t). */
    private static final class CubicBezierInterpolator implements TimeInterpolator {
        private final float x1, y1, x2, y2;

        CubicBezierInterpolator(float x1, float y1, float x2, float y2) {
            this.x1 = x1; this.y1 = y1; this.x2 = x2; this.y2 = y2;
        }

        @Override public float getInterpolation(float input) {
            if (input <= 0f) return 0f;
            if (input >= 1f) return 1f;
            float low = 0f, high = 1f, t = input;
            for (int i = 0; i < 24; i++) {
                t = (low + high) / 2f;
                if (bezier(t, x1, x2) < input) low = t; else high = t;
            }
            return bezier(t, y1, y2);
        }

        private static float bezier(float t, float p1, float p2) {
            float u = 1f - t;
            return 3f * u * u * t * p1 + 3f * u * t * t * p2 + t * t * t;
        }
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

    /**
     * Fit system bars and the IME as bottom padding. The whole column —
     * composer and glass dock alike — rides above the keyboard (#137):
     * primary navigation stays visible and clickable while typing instead
     * of being hidden until the keyboard is dismissed by hand.
     */
    public static void inset(Activity host, View root) {
        root.setBackground(pageBackground());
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

    /**
     * Shared top-left back arrow for secondary pages (#137), which carry no
     * main dock: a 44dp glass disc, white on a dark hero, blue on light
     * glass. Callers pass their existing back behaviour (finish, or
     * onBackPressed where unsaved edits must confirm first).
     */
    public static Button backButton(Activity host, boolean onDark, Runnable action) {
        Button button = new Button(host);
        button.setText("←");
        button.setContentDescription("返回");
        button.setTextSize(20);
        button.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        button.setTextColor(onDark ? WHITE : BLUE);
        button.setAllCaps(false);
        button.setGravity(Gravity.CENTER);
        button.setPadding(0, 0, 0, 0);
        button.setMinWidth(0);
        button.setMinHeight(0);
        button.setMinimumWidth(0);
        button.setMinimumHeight(0);
        button.setElevation(0);
        button.setStateListAnimator(null);
        button.setBackgroundTintList(null);
        GradientDrawable disc;
        if (onDark) {
            disc = fill(0x33ffffff, dp(host, 22));
            disc.setStroke(dp(host, 1), 0x66ffffff);
        } else disc = glass(host, 22);
        button.setBackground(new RippleDrawable(
            ColorStateList.valueOf(0x223261a6), disc, fill(WHITE, dp(host, 22))));
        LinearLayout.LayoutParams size = new LinearLayout.LayoutParams(dp(host, 44), dp(host, 44));
        size.setMarginEnd(dp(host, 10));
        button.setLayoutParams(size);
        button.setOnClickListener(v -> action.run());
        pressable(button);
        return button;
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
        // Every softened button/chip gets the elastic press; pressable is
        // idempotent, so re-softening on a state change is safe.
        pressable(button);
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
            new int[] {0xf2ffffff, 0x9ed8ecec, 0xc4ffffff, 0x8fcfe4e2});
        material.setCornerRadius(dp(host, radius));
        material.setStroke(dp(host, 1), 0xe6ffffff);
        return material;
    }

    public static GradientDrawable mapBackdrop() {
        return new GradientDrawable(GradientDrawable.Orientation.TR_BL,
            new int[] {0xffcee9de, 0xffe5f1ed, 0xffc8e2ef});
    }


    /** Ambient lake wash with enough color travel for glass to read as glass. */
    public static GradientDrawable pageBackground() {
        return new GradientDrawable(GradientDrawable.Orientation.TL_BR,
            new int[] {0xffcfe8e2, 0xffe9f3ec, 0xffd7e9f0, 0xfff3ecd9});
    }

    /** Deep lake gradient for cover headers (profile hero, page banners). */
    public static GradientDrawable hero() {
        return new GradientDrawable(GradientDrawable.Orientation.TL_BR,
            new int[] {0xff0a4a5e, 0xff0a6e7e, 0xff2a9d8f, 0xffe9c46a});
    }

    /** Glass content card: translucent white, specular edge, capsule radius.
     *  Sits on the ambient page wash (or a cover) so the material reads. */
    public static LinearLayout card(Activity host) {
        LinearLayout card = column(host);
        card.setBackground(glass(host, 24));
        card.setElevation(dp(host, 3));
        card.setPadding(dp(host, 18), dp(host, 16), dp(host, 18), dp(host, 16));
        // Observe touches for the elastic press without making the card
        // clickable; if the caller adds a click listener later, pressable
        // stops consuming and the click works as before.
        pressable(card);
        return card;
    }

    /**
     * Liquid Glass wrap: on Android 13+ the lens samples {@code backdrop}
     * (map surface or cover) with refraction + blur; below that, or without a
     * backdrop, it falls back to the high-contrast glass gradient so text
     * stays readable. Content keeps its own layout params via MATCH_PARENT.
     */
    /** Software-rendered emulators cannot sustain multiple lens backdrop
     *  captures (the process gets killed); they use the glass gradient. */
    private static boolean isEmulator() {
        String fingerprint = Build.FINGERPRINT == null ? "" : Build.FINGERPRINT;
        String model = Build.MODEL == null ? "" : Build.MODEL;
        String hardware = Build.HARDWARE == null ? "" : Build.HARDWARE;
        return fingerprint.startsWith("generic") || fingerprint.contains("emulator")
            || model.contains("sdk_gphone") || model.contains("Emulator")
            || hardware.contains("ranchu") || hardware.contains("goldfish");
    }

    public static View glassWrap(Activity host, View backdrop, View content, int radius) {
        if (!(backdrop instanceof ViewGroup) || Build.VERSION.SDK_INT < 33
                || isEmulator()) {
            content.setBackground(glass(host, radius));
            content.setElevation(dp(host, 5));
            return content;
        }
        LiquidGlassView lens = new LiquidGlassView(host);
        lens.setBackground(glass(host, radius));
        lens.setCornerRadius(dp(host, radius));
        lens.setRefractionHeight(dp(host, 18));
        lens.setRefractionOffset(dp(host, 28));
        lens.setBlurRadius(dp(host, 4));
        lens.setDispersion(.08f);
        lens.setTintAlpha(.45f);
        lens.bind((ViewGroup) backdrop);
        lens.setElevation(dp(host, 5));
        // The lens does not reliably measure a MATCH_PARENT child under
        // wrap_content; seed its minimum size from the content so
        // wrap-content callers (state pill, chips) get real bounds.
        int unspecified = View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED);
        content.measure(unspecified, unspecified);
        lens.setMinimumWidth(content.getMeasuredWidth());
        lens.setMinimumHeight(content.getMeasuredHeight());
        lens.addView(content, new FrameLayout.LayoutParams(-1, -1));
        return lens;
    }

    /** Section label above a card group. */
    public static TextView section(Activity host, String name) {
        TextView label = text(host, name, 13, SECONDARY, true);
        label.setLetterSpacing(.08f);
        label.setPadding(dp(host, 6), dp(host, 18), 0, dp(host, 8));
        return label;
    }

    /**
     * Tab dock with a sliding glass capsule: a capsule layer sits under the
     * tab row and springs to the tapped tab (stretching mid-slide) before
     * the page switch fires, so the morph completes on this page and the
     * REORDER_TO_FRONT state retention in {@link #open} is untouched.
     */
    public static TabDock tabs(Activity host, Tab active) {
        TabDock dock = new TabDock(host);
        dock.setBackground(glass(host, 29));
        dock.setElevation(dp(host, 5));
        dock.setPadding(dp(host, 7), dp(host, 3), dp(host, 7), dp(host, 3));

        View capsule = new View(host);
        GradientDrawable capsuleShape = fill(0x590a6e7e, dp(host, 15));
        capsuleShape.setStroke(dp(host, 1), 0x66ffffff);
        capsule.setBackground(capsuleShape);
        capsule.setAlpha(0f); // shown once first layout positions it
        capsule.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        dock.addView(capsule, new FrameLayout.LayoutParams(0, 0, Gravity.LEFT | Gravity.TOP));

        LinearLayout row = new LinearLayout(host);
        row.setGravity(Gravity.CENTER_VERTICAL);
        dock.addView(row, new FrameLayout.LayoutParams(-1, -2));

        dock.selected = active.ordinal();
        List<LinearLayout> items = new ArrayList<>();
        List<Icon> icons = new ArrayList<>();
        for (Tab target : Tab.values()) {
            int index = target.ordinal();
            boolean selected = target == active;
            LinearLayout item = column(host);
            item.setGravity(Gravity.CENTER);
            item.setSelected(selected);
            item.setFocusable(true);
            int radius = dp(host, 15);
            // Transparent content so the capsule shows through; Ripple stays.
            item.setBackground(new RippleDrawable(ColorStateList.valueOf(0x190a6e7e),
                fill(0x00000000, radius), fill(WHITE, radius)));
            item.setMinimumHeight(dp(host, 54));
            item.setPadding(0, dp(host, 4), 0, dp(host, 4));
            String name = target == Tab.TRAVEL ? "地图" : target == Tab.CHAT ? "对话" : "我的";
            item.setContentDescription(name);
            item.setAccessibilityDelegate(new View.AccessibilityDelegate() {
                @Override public void onInitializeAccessibilityNodeInfo(View v, AccessibilityNodeInfo info) {
                    super.onInitializeAccessibilityNodeInfo(v, info);
                    info.setClassName(Button.class.getName());
                    info.setSelected(v.isSelected());
                }
            });
            Icon icon = new Icon(host, target, selected ? BLUE : SECONDARY);
            icon.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
            icon.setPadding(dp(host, 3), dp(host, 3), dp(host, 3), dp(host, 3));
            if (selected) {
                icon.setScaleX(TAB_ICON_SELECTED_SCALE);
                icon.setScaleY(TAB_ICON_SELECTED_SCALE);
                icon.setTranslationY(-dp(host, TAB_ICON_LIFT_DP));
            }
            item.addView(icon, new LinearLayout.LayoutParams(dp(host, 30), dp(host, 30)));
            item.setOnClickListener(v -> selectTab(host, target, index, active.ordinal(),
                dock, capsule, items, icons));
            LinearLayout.LayoutParams each = new LinearLayout.LayoutParams(0, -2, 1);
            each.setMargins(dp(host, 4), 0, dp(host, 4), 0);
            row.addView(item, each);
            items.add(item);
            icons.add(icon);
        }
        // Keep the capsule glued to the selected tab across first layout,
        // rotation and resize (but never fight a running slide).
        row.addOnLayoutChangeListener((v, l, t, r, b, ol, ot, or, ob) -> {
            if (dock.slide == null || !dock.slide.isRunning()) {
                positionCapsule(capsule, items, dock.selected);
            }
        });
        return dock;
    }

    private static void positionCapsule(View capsule, List<LinearLayout> items, int selected) {
        LinearLayout item = items.get(selected);
        if (item.getWidth() == 0 || item.getHeight() == 0) return;
        FrameLayout.LayoutParams params = (FrameLayout.LayoutParams) capsule.getLayoutParams();
        if (params.width != item.getWidth() || params.height != item.getHeight()) {
            params.width = item.getWidth();
            params.height = item.getHeight();
            capsule.setLayoutParams(params);
        }
        capsule.setTranslationX(item.getLeft());
        capsule.setTranslationY(item.getTop());
        capsule.setScaleX(1f);
        capsule.setAlpha(1f);
    }

    private static void selectTab(Activity host, Tab target, int index, int homeIndex,
            TabDock state, View capsule, List<LinearLayout> items, List<Icon> icons) {
        if (index == state.selected) return;
        state.selected = index;
        int generation = ++state.generation;
        for (int i = 0; i < items.size(); i++) items.get(i).setSelected(i == index);
        cancelQuietly(state.slide);
        state.slide = null;

        if (!animationsEnabled(host) || capsule.getWidth() == 0) {
            settleDock(host, index, state, capsule, items, icons);
            open(host, target);
            scheduleDockReset(host, homeIndex, generation, state, capsule, items, icons);
            return;
        }

        float liftPx = dp(host, TAB_ICON_LIFT_DP);
        float startX = capsule.getTranslationX();
        float targetX = items.get(index).getLeft();
        float startStretch = capsule.getScaleX();
        int count = icons.size();
        float[] fromScale = new float[count];
        float[] fromLift = new float[count];
        int[] fromColor = new int[count];
        for (int i = 0; i < count; i++) {
            fromScale[i] = icons.get(i).getScaleX();
            fromLift[i] = icons.get(i).getTranslationY();
            fromColor[i] = icons.get(i).getColor();
        }
        ValueAnimator slide = ValueAnimator.ofFloat(0f, 1f);
        slide.setDuration(DOCK_SLIDE_MS);
        slide.setInterpolator(SPRING);
        slide.addUpdateListener(animation -> {
            float fraction = (Float) animation.getAnimatedValue();
            float clamped = clamp01(fraction);
            capsule.setTranslationX(lerp(startX, targetX, fraction));
            // Stretch widest mid-slide, settle back to 1 at both ends.
            float stretch = (float) Math.sin(Math.PI * clamped);
            capsule.setScaleX(lerp(startStretch, 1f, clamped)
                + (DOCK_STRETCH_SCALE_X - 1f) * stretch);
            for (int i = 0; i < count; i++) {
                boolean selected = i == index;
                Icon icon = icons.get(i);
                float scale = lerp(fromScale[i], selected ? TAB_ICON_SELECTED_SCALE : 1f, fraction);
                icon.setScaleX(scale);
                icon.setScaleY(scale);
                icon.setTranslationY(lerp(fromLift[i], selected ? -liftPx : 0f, fraction));
                icon.setColor((Integer) ARGB.evaluate(clamped, fromColor[i],
                    selected ? BLUE : SECONDARY));
            }
        });
        slide.addListener(new AnimatorListenerAdapter() {
            @Override public void onAnimationCancel(Animator animation) {
                if (generation != state.generation) return;
                ++state.generation; // cancel() also sends onAnimationEnd.
                state.slide = null;
                settleDock(host, homeIndex, state, capsule, items, icons);
            }

            @Override public void onAnimationEnd(Animator animation) {
                if (generation != state.generation) return; // superseded tap
                state.slide = null;
                positionCapsule(capsule, items, index);
                if (!host.isFinishing() && !host.isDestroyed()) {
                    open(host, target);
                    scheduleDockReset(host, homeIndex, generation, state, capsule, items, icons);
                }
            }
        });
        state.slide = slide;
        slide.start();
    }

    /** This page keeps its dock when another tab page comes to the front,
     *  so once the exit transition has covered it, put the capsule back on
     *  this page's own tab; otherwise returning here would show the wrong
     *  tab selected. Skipped if the user already tapped again. */
    private static void scheduleDockReset(Activity host, int homeIndex, int generation,
            TabDock state, View capsule, List<LinearLayout> items, List<Icon> icons) {
        capsule.postDelayed(() -> {
            if (state.generation != generation || state.slide != null) return;
            settleDock(host, homeIndex, state, capsule, items, icons);
        }, TRANSITION_MS + 80);
    }

    private static void settleDock(Activity host, int index, TabDock state,
            View capsule, List<LinearLayout> items, List<Icon> icons) {
        state.selected = index;
        float liftPx = dp(host, TAB_ICON_LIFT_DP);
        for (int i = 0; i < items.size(); i++) {
            boolean selected = i == index;
            items.get(i).setSelected(selected);
            Icon icon = icons.get(i);
            icon.setScaleX(selected ? TAB_ICON_SELECTED_SCALE : 1f);
            icon.setScaleY(selected ? TAB_ICON_SELECTED_SCALE : 1f);
            icon.setTranslationY(selected ? -liftPx : 0f);
            icon.setColor(selected ? BLUE : SECONDARY);
        }
        positionCapsule(capsule, items, index);
    }

    /** The owning page can revoke a tab switch that has not fired yet. */
    public static final class TabDock extends FrameLayout {
        private int selected;
        private int generation;
        private ValueAnimator slide;

        private TabDock(Activity host) { super(host); }

        public void cancelPendingNavigation() {
            if (slide != null) slide.cancel();
        }
    }

    public static void dock(Activity host, LinearLayout root, View tabs) {
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(-1, -2);
        params.setMargins(dp(host, 17), dp(host, 3), dp(host, 17), dp(host, 8));
        root.addView(tabs, params);
    }

    public static Button button(Activity host, String label, boolean filled) {
        Button button = new Button(host);
        button.setText(label);
        soften(host, button, filled ? BLUE : PALE_BLUE, filled ? WHITE : BLUE, 16);
        pressable(button);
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
        // Fade + slight rise (TRANSITION_MS in res/anim/travel_enter.xml);
        // no animation at all when the system animator scale is 0.
        if (animationsEnabled(host)) {
            host.startActivity(intent, ActivityOptions.makeCustomAnimation(
                host, R.anim.travel_enter, R.anim.travel_exit).toBundle());
        } else {
            host.startActivity(intent, ActivityOptions.makeCustomAnimation(
                host, 0, 0).toBundle());
        }
    }

    private static final class Icon extends View {
        private final Tab tab;
        private final Paint pen = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Path path = new Path();
        private int color;
        Icon(Activity host, Tab tab, int color) {
            super(host); this.tab = tab; this.color = color;
            pen.setColor(color); pen.setStrokeWidth(1.75f); pen.setStyle(Paint.Style.STROKE);
            pen.setStrokeJoin(Paint.Join.ROUND); pen.setStrokeCap(Paint.Cap.ROUND);
        }
        int getColor() { return color; }
        void setColor(int color) {
            if (this.color == color) return;
            this.color = color;
            pen.setColor(color);
            invalidate();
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
