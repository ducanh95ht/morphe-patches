/*
 * Copyright 2026 ducanh95ht.
 * Based on Morphe Patches (https://github.com/MorpheApp/morphe-patches).
 *
 * See the included NOTICE file for GPLv3 Section 7 terms.
 */

package app.morphe.extension.xgestures;

import android.app.Activity;
import android.content.Context;
import android.content.ContextWrapper;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.GradientDrawable;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.util.DisplayMetrics;
import android.util.Log;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.HapticFeedbackConstants;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.ViewGroup;
import android.view.ViewParent;
import android.view.Window;
import android.view.animation.DecelerateInterpolator;
import android.widget.LinearLayout;
import android.widget.PopupWindow;
import android.widget.SeekBar;
import android.widget.TextView;

import androidx.annotation.Nullable;

import java.lang.ref.WeakReference;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.WeakHashMap;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Runtime touch dispatcher and floating dark-glass seek HUD for X fullscreen video players.
 *
 * Return codes for {@link #onDispatchTouchEvent(Activity, MotionEvent)}:
 * <ul>
 *   <li>{@link #ACTION_PASS} (0): forward event to {@code super.dispatchTouchEvent}</li>
 *   <li>{@link #ACTION_CONSUME} (1): consume event without forwarding</li>
 *   <li>{@link #ACTION_CONSUME_AND_CANCEL_SUPER} (2): send synthetic ACTION_CANCEL to super and consume</li>
 * </ul>
 */
@SuppressWarnings("unused")
public final class XVideoSwipeController {

    private static final String TAG = "XVideoSwipe";

    public static final int ACTION_PASS = 0;
    public static final int ACTION_CONSUME = 1;
    public static final int ACTION_CONSUME_AND_CANCEL_SUPER = 2;

    private static final int COLOR_HUD_TOP = 0xEB151822;
    private static final int COLOR_HUD_BOTTOM = 0xF20D0F16;
    private static final int COLOR_HUD_BORDER = 0x33FFFFFF;
    private static final int COLOR_ACCENT_FWD = 0xFF1D9BF0;
    private static final int COLOR_ACCENT_BWD = 0xFFFF5A5F;
    private static final int COLOR_ACCENT_ZERO = 0xCCFFFFFF;
    private static final int COLOR_TEXT_PRIMARY = 0xFFFFFFFF;
    private static final int COLOR_TEXT_MUTED = 0x99FFFFFF;
    private static final int COLOR_TRACK_BG = 0x26FFFFFF;

    private static final Handler MAIN_HANDLER = new Handler(Looper.getMainLooper());
    private static final Map<Class<?>, Method> SEEK_METHOD_CACHE = new ConcurrentHashMap<>();
    private static final Map<Activity, ActivityState> ACTIVITY_STATES = new WeakHashMap<>();

    private static final class PlayerSession {
        final WeakReference<View> controlViewRef;
        WeakReference<SeekBar> seekBarRef;
        WeakReference<Object> playerRef;
        long positionMs = -1L;
        long durationMs = 0L;
        long lastUpdatedMs = 0L;

        PlayerSession(View controlView, @Nullable SeekBar seekBar, @Nullable Object player) {
            this.controlViewRef = new WeakReference<>(controlView);
            this.seekBarRef = new WeakReference<>(seekBar);
            this.playerRef = new WeakReference<>(player);
        }
    }

    private static final class ActivityState {
        final List<PlayerSession> sessions = new ArrayList<>();
        final XVideoSwipeGesture gesture = new XVideoSwipeGesture();
        @Nullable
        PlayerSession activeGestureSession;
        int gestureOrientation = -1;
        @Nullable
        HudOverlay hud;
    }

    private XVideoSwipeController() {
    }

    /**
     * Injection point from X video progress controllers.
     */
    public static void bindPlayer(@Nullable View controlView, @Nullable SeekBar seekBar, @Nullable Object player) {
        if (controlView == null) {
            return;
        }
        try {
            Activity activity = findActivity(controlView.getContext());
            if (activity == null) {
                return;
            }
            ActivityState state = getOrCreateState(activity);
            pruneSessions(state);

            if (player == null) {
                removeSession(state, controlView);
                return;
            }

            PlayerSession session = findSessionByControlView(state, controlView);
            if (session == null) {
                session = new PlayerSession(controlView, seekBar, player);
                state.sessions.add(session);
            } else {
                session.seekBarRef = new WeakReference<>(seekBar);
                Object previousPlayer = session.playerRef.get();
                if (previousPlayer != player) {
                    session.playerRef = new WeakReference<>(player);
                    session.positionMs = -1L;
                    session.durationMs = 0L;
                    if (state.activeGestureSession == session) {
                        cancelActiveGesture(state);
                    }
                }
            }
            session.lastUpdatedMs = SystemClock.uptimeMillis();
        } catch (Exception ex) {
            Log.e(TAG, "bindPlayer failure", ex);
        }
    }

    /**
     * Injection point from X video progress controllers on every progress update.
     */
    public static void updateProgress(@Nullable View controlView, long positionMs, long durationMs) {
        if (controlView == null) {
            return;
        }
        try {
            Activity activity = findActivity(controlView.getContext());
            if (activity == null) {
                return;
            }
            ActivityState state = ACTIVITY_STATES.get(activity);
            if (state == null) {
                return;
            }
            PlayerSession session = findSessionByControlView(state, controlView);
            if (session == null) {
                return;
            }
            if (durationMs > 0L && positionMs >= 0L) {
                session.positionMs = positionMs;
                session.durationMs = durationMs;
                session.lastUpdatedMs = SystemClock.uptimeMillis();
            } else if (durationMs <= 0L) {
                session.durationMs = 0L;
            }
        } catch (Exception ex) {
            Log.e(TAG, "updateProgress failure", ex);
        }
    }

    /**
     * Creates a synthetic ACTION_CANCEL event derived from the current touch event
     * so X cancels its own horizontal ViewPager/dismiss tracking cleanly.
     */
    public static MotionEvent createCancelEvent(MotionEvent source) {
        MotionEvent cancel = MotionEvent.obtain(source);
        cancel.setAction(MotionEvent.ACTION_CANCEL);
        return cancel;
    }

    /**
     * Injection point in Activity.dispatchTouchEvent(MotionEvent) for X video activities.
     */
    public static int onDispatchTouchEvent(Activity activity, MotionEvent event) {
        if (activity == null || event == null) {
            return ACTION_PASS;
        }
        try {
            ActivityState state = ACTIVITY_STATES.get(activity);
            if (state == null) {
                return ACTION_PASS;
            }

            int action = event.getActionMasked();
            int orientation = activity.getResources().getConfiguration().orientation;

            // Cancel cleanly if device rotated mid-gesture.
            if (state.gestureOrientation != -1
                    && state.gestureOrientation != orientation
                    && (state.gesture.isPending() || state.gesture.isSeeking())) {
                cancelActiveGesture(state);
                return ACTION_CONSUME;
            }

            switch (action) {
                case MotionEvent.ACTION_DOWN -> {
                    state.gesture.reset();
                    state.activeGestureSession = null;
                    state.gestureOrientation = orientation;
                    hideHudImmediate(state);

                    PlayerSession session = findActiveOnScreenSession(activity, state);
                    if (session == null) {
                        return ACTION_PASS;
                    }

                    // Keep direct touches on the native SeekBar completely native.
                    SeekBar seekBar = session.seekBarRef.get();
                    if (isTouchInsideVisibleSeekBar(activity, seekBar, event.getRawX(), event.getRawY())) {
                        return ACTION_PASS;
                    }

                    View decor = activity.getWindow() != null ? activity.getWindow().getDecorView() : null;
                    DisplayMetrics dm = activity.getResources().getDisplayMetrics();
                    float top = 0f;
                    float bottom = (decor != null && decor.getHeight() > 0) ? decor.getHeight() : dm.heightPixels;
                    float touchSlop = ViewConfiguration.get(activity).getScaledTouchSlop();

                    state.gesture.begin(
                            event.getRawX(),
                            event.getRawY(),
                            top,
                            bottom,
                            touchSlop,
                            dm.xdpi,
                            dm.densityDpi,
                            XVideoSwipeGesture.DEFAULT_SECONDS_PER_CM,
                            session.positionMs,
                            session.durationMs
                    );
                    if (state.gesture.isPending()) {
                        state.activeGestureSession = session;
                    }
                    // Always pass ACTION_DOWN so taps and vertical swipes work without delay.
                    return ACTION_PASS;
                }

                case MotionEvent.ACTION_POINTER_DOWN -> {
                    if (state.gesture.isPending()) {
                        // Second finger before horizontal seek started: allow pinch-to-zoom natively.
                        state.gesture.reset();
                        state.activeGestureSession = null;
                        return ACTION_PASS;
                    }
                    if (state.gesture.isSeeking()) {
                        cancelActiveGesture(state);
                        return ACTION_CONSUME;
                    }
                    return state.gesture.isCancelled() ? ACTION_CONSUME : ACTION_PASS;
                }

                case MotionEvent.ACTION_MOVE -> {
                    if (state.gesture.isCancelled()) {
                        return ACTION_CONSUME;
                    }
                    if (state.gesture.isPending()) {
                        boolean lockedSeek = state.gesture.move(event.getRawX(), event.getRawY());
                        if (lockedSeek && state.gesture.isSeeking()) {
                            performSubtleHaptic(activity);
                            updateHud(activity, state);
                            return ACTION_CONSUME_AND_CANCEL_SUPER;
                        }
                        if (!state.gesture.isPending()) {
                            state.activeGestureSession = null;
                        }
                        return ACTION_PASS;
                    }
                    if (state.gesture.isSeeking()) {
                        state.gesture.move(event.getRawX(), event.getRawY());
                        updateHud(activity, state);
                        return ACTION_CONSUME;
                    }
                    return ACTION_PASS;
                }

                case MotionEvent.ACTION_UP -> {
                    if (state.gesture.isSeeking()) {
                        long targetMs = state.gesture.getTargetPosition();
                        PlayerSession session = state.activeGestureSession;
                        state.gesture.reset();
                        state.activeGestureSession = null;
                        state.gestureOrientation = -1;

                        if (session != null && commitSeek(session, targetMs)) {
                            performSubtleHaptic(activity);
                        }
                        fadeOutHud(state);
                        return ACTION_CONSUME;
                    }
                    if (state.gesture.isCancelled()) {
                        state.gesture.reset();
                        state.activeGestureSession = null;
                        state.gestureOrientation = -1;
                        hideHudImmediate(state);
                        return ACTION_CONSUME;
                    }
                    state.gesture.reset();
                    state.activeGestureSession = null;
                    state.gestureOrientation = -1;
                    return ACTION_PASS;
                }

                case MotionEvent.ACTION_CANCEL -> {
                    state.gesture.reset();
                    state.activeGestureSession = null;
                    state.gestureOrientation = -1;
                    hideHudImmediate(state);
                    return ACTION_PASS;
                }

                default -> {
                    return state.gesture.isSeeking() || state.gesture.isCancelled()
                            ? ACTION_CONSUME
                            : ACTION_PASS;
                }
            }
        } catch (Exception ex) {
            Log.e(TAG, "onDispatchTouchEvent failure", ex);
            return ACTION_PASS;
        }
    }

    private static void cancelActiveGesture(ActivityState state) {
        state.gesture.cancel();
        state.activeGestureSession = null;
        hideHudImmediate(state);
    }

    private static boolean commitSeek(PlayerSession session, long targetMs) {
        Object player = session.playerRef.get();
        if (player == null) {
            return false;
        }
        try {
            Method seekMethod = resolveSeekMethod(player.getClass());
            if (seekMethod == null) {
                return false;
            }
            seekMethod.invoke(player, targetMs);
            // Update cached position & seekbar immediately so chained swipes while paused stay accurate.
            session.positionMs = targetMs;
            session.lastUpdatedMs = SystemClock.uptimeMillis();
            SeekBar seekBar = session.seekBarRef.get();
            if (seekBar != null && session.durationMs > 0L) {
                int max = seekBar.getMax();
                if (max > 0) {
                    int progress = (int) Math.max(0L, Math.min(max, (targetMs * max) / session.durationMs));
                    seekBar.setProgress(progress);
                }
            }
            return true;
        } catch (Exception ex) {
            Log.e(TAG, "seekTo invocation failed", ex);
            return false;
        }
    }

    @Nullable
    private static Method resolveSeekMethod(Class<?> playerClass) {
        Method cached = SEEK_METHOD_CACHE.get(playerClass);
        if (cached != null) {
            return cached;
        }
        try {
            Method method = playerClass.getMethod("seekTo", long.class);
            method.setAccessible(true);
            SEEK_METHOD_CACHE.put(playerClass, method);
            return method;
        } catch (NoSuchMethodException ex) {
            Log.e(TAG, "No seekTo(long) method on " + playerClass.getName(), ex);
            return null;
        }
    }

    @Nullable
    private static PlayerSession findActiveOnScreenSession(Activity activity, ActivityState state) {
        pruneSessions(state);
        if (state.sessions.isEmpty()) {
            return null;
        }

        DisplayMetrics dm = activity.getResources().getDisplayMetrics();
        int screenW = dm.widthPixels;
        int screenH = dm.heightPixels;
        PlayerSession best = null;

        for (PlayerSession session : state.sessions) {
            View controlView = session.controlViewRef.get();
            Object player = session.playerRef.get();
            if (controlView == null || player == null) {
                continue;
            }
            if (!controlView.isAttachedToWindow() || session.durationMs <= 0L || session.positionMs < 0L) {
                continue;
            }
            if (!isControlViewOnActivePage(controlView, screenW, screenH)) {
                continue;
            }
            if (best == null || session.lastUpdatedMs >= best.lastUpdatedMs) {
                best = session;
            }
        }
        return best;
    }

    /**
     * Checks that the control view's enclosing laid-out page container is currently on-screen,
     * even when the control overlay itself has auto-hidden (GONE/INVISIBLE).
     * Prevents offscreen cached ViewPager/RecyclerView pages from triggering on images or adjacent videos.
     */
    private static boolean isControlViewOnActivePage(View controlView, int screenW, int screenH) {
        View candidate = controlView;
        int steps = 0;
        while (candidate != null && (candidate.getWidth() <= 0 || candidate.getHeight() <= 0) && steps < 6) {
            ViewParent parent = candidate.getParent();
            candidate = parent instanceof View v ? v : null;
            steps++;
        }
        if (candidate == null || candidate.getWidth() <= 0 || candidate.getHeight() <= 0) {
            return false;
        }
        // Check that no ancestor page container above the control view is GONE/INVISIBLE.
        View walk = candidate;
        int parentSteps = 0;
        while (walk != null && parentSteps < 8) {
            if (walk != controlView && walk.getVisibility() != View.VISIBLE) {
                return false;
            }
            ViewParent p = walk.getParent();
            walk = p instanceof View v ? v : null;
            parentSteps++;
        }
        int[] loc = new int[2];
        candidate.getLocationOnScreen(loc);
        float centerX = loc[0] + candidate.getWidth() * 0.5f;
        float centerY = loc[1] + candidate.getHeight() * 0.5f;
        return centerX >= 0f && centerX <= screenW && centerY >= 0f && centerY <= screenH;
    }

    private static boolean isTouchInsideVisibleSeekBar(
            Activity activity,
            @Nullable SeekBar seekBar,
            float rawX,
            float rawY
    ) {
        if (seekBar == null || !seekBar.isAttachedToWindow() || !seekBar.isShown()) {
            return false;
        }
        if (seekBar.getWidth() <= 0 || seekBar.getHeight() <= 0) {
            return false;
        }
        int[] loc = new int[2];
        seekBar.getLocationOnScreen(loc);
        int pad = dp(activity, 16);
        return rawX >= loc[0] - pad
                && rawX <= loc[0] + seekBar.getWidth() + pad
                && rawY >= loc[1] - pad
                && rawY <= loc[1] + seekBar.getHeight() + pad;
    }

    private static ActivityState getOrCreateState(Activity activity) {
        ActivityState state = ACTIVITY_STATES.get(activity);
        if (state == null) {
            state = new ActivityState();
            ACTIVITY_STATES.put(activity, state);
        }
        return state;
    }

    private static void pruneSessions(ActivityState state) {
        Iterator<PlayerSession> it = state.sessions.iterator();
        while (it.hasNext()) {
            PlayerSession session = it.next();
            View v = session.controlViewRef.get();
            if (v == null || session.playerRef.get() == null) {
                it.remove();
            }
        }
    }

    @Nullable
    private static PlayerSession findSessionByControlView(ActivityState state, View controlView) {
        for (PlayerSession session : state.sessions) {
            if (session.controlViewRef.get() == controlView) {
                return session;
            }
        }
        return null;
    }

    private static void removeSession(ActivityState state, View controlView) {
        Iterator<PlayerSession> it = state.sessions.iterator();
        while (it.hasNext()) {
            PlayerSession session = it.next();
            if (session.controlViewRef.get() == controlView) {
                if (state.activeGestureSession == session) {
                    cancelActiveGesture(state);
                }
                it.remove();
            }
        }
    }

    private static void performSubtleHaptic(Activity activity) {
        Window window = activity.getWindow();
        View decor = window != null ? window.getDecorView() : null;
        if (decor != null) {
            decor.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK);
        }
    }

    @Nullable
    private static Activity findActivity(@Nullable Context context) {
        while (context instanceof ContextWrapper wrapper) {
            if (context instanceof Activity activity) {
                return activity;
            }
            Context next = wrapper.getBaseContext();
            if (next == context) {
                break;
            }
            context = next;
        }
        return null;
    }

    private static int dp(Context context, int value) {
        return Math.round(value * context.getResources().getDisplayMetrics().density);
    }

    // -------------------------------------------------------------------------
    // Floating Dark-Glass Seek HUD Overlay
    // -------------------------------------------------------------------------

    private static void updateHud(Activity activity, ActivityState state) {
        if (activity.isFinishing() || activity.isDestroyed()) {
            return;
        }
        if (state.hud == null) {
            state.hud = new HudOverlay(activity);
        }
        state.hud.showOrUpdate(
                activity,
                state.gesture.getTargetPosition(),
                state.gesture.getDuration(),
                state.gesture.getDeltaMs(),
                state.gesture.getProgressPermille()
        );
    }

    private static void fadeOutHud(ActivityState state) {
        if (state.hud != null) {
            state.hud.fadeOut();
        }
    }

    private static void hideHudImmediate(ActivityState state) {
        if (state.hud != null) {
            state.hud.dismissImmediate();
        }
    }

    private static final class HudOverlay {
        final PopupWindow popup;
        final LinearLayout root;
        final TextView deltaBadge;
        final TextView targetTimeView;
        final TextView totalTimeView;
        final View progressFill;
        final View progressRest;
        final GradientDrawable fillBg;
        final GradientDrawable deltaBg;
        @Nullable
        Runnable pendingDismiss;

        HudOverlay(Activity activity) {
            root = new LinearLayout(activity);
            root.setOrientation(LinearLayout.VERTICAL);
            root.setGravity(Gravity.CENTER_HORIZONTAL);
            root.setPadding(dp(activity, 20), dp(activity, 13), dp(activity, 20), dp(activity, 14));
            root.setBackground(createGradientRect(
                    COLOR_HUD_TOP,
                    COLOR_HUD_BOTTOM,
                    dp(activity, 20),
                    dp(activity, 1),
                    COLOR_HUD_BORDER
            ));
            root.setElevation(dp(activity, 16));

            deltaBg = createSolidRect(0x281D9BF0, dp(activity, 99));
            deltaBadge = new TextView(activity);
            deltaBadge.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f);
            deltaBadge.setTypeface(Typeface.DEFAULT_BOLD);
            deltaBadge.setFontFeatureSettings("tnum");
            deltaBadge.setPadding(dp(activity, 10), dp(activity, 3), dp(activity, 10), dp(activity, 3));
            deltaBadge.setBackground(deltaBg);
            LinearLayout.LayoutParams deltaParams = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            deltaParams.bottomMargin = dp(activity, 6);
            root.addView(deltaBadge, deltaParams);

            LinearLayout timeRow = new LinearLayout(activity);
            timeRow.setOrientation(LinearLayout.HORIZONTAL);
            timeRow.setGravity(Gravity.CENTER_VERTICAL | Gravity.BOTTOM);
            root.addView(timeRow, new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));

            targetTimeView = new TextView(activity);
            targetTimeView.setTextColor(COLOR_TEXT_PRIMARY);
            targetTimeView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 26);
            targetTimeView.setTypeface(Typeface.DEFAULT_BOLD);
            targetTimeView.setFontFeatureSettings("tnum");
            timeRow.addView(targetTimeView);

            totalTimeView = new TextView(activity);
            totalTimeView.setTextColor(COLOR_TEXT_MUTED);
            totalTimeView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
            totalTimeView.setFontFeatureSettings("tnum");
            LinearLayout.LayoutParams totalParams = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            totalParams.setMarginStart(dp(activity, 6));
            totalParams.bottomMargin = dp(activity, 3);
            timeRow.addView(totalTimeView, totalParams);

            LinearLayout track = new LinearLayout(activity);
            track.setOrientation(LinearLayout.HORIZONTAL);
            track.setBackground(createSolidRect(COLOR_TRACK_BG, dp(activity, 99)));
            LinearLayout.LayoutParams trackParams = new LinearLayout.LayoutParams(
                    dp(activity, 156), dp(activity, 4));
            trackParams.topMargin = dp(activity, 10);
            root.addView(track, trackParams);

            fillBg = createSolidRect(COLOR_ACCENT_FWD, dp(activity, 99));
            progressFill = new View(activity);
            progressFill.setBackground(fillBg);
            track.addView(progressFill, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 0f));

            progressRest = new View(activity);
            track.addView(progressRest, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1000f));

            popup = new PopupWindow(
                    root,
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    false
            );
            popup.setTouchable(false);
            popup.setFocusable(false);
            popup.setClippingEnabled(true);
            popup.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
        }

        void showOrUpdate(Activity activity, long targetMs, long durationMs, long deltaMs, int permille) {
            if (pendingDismiss != null) {
                MAIN_HANDLER.removeCallbacks(pendingDismiss);
                pendingDismiss = null;
            }
            root.animate().cancel();

            String deltaText = XVideoSwipeGesture.formatDelta(deltaMs);
            int accent;
            int badgeBgColor;
            String prefix;
            if (deltaMs > 500L) {
                accent = COLOR_ACCENT_FWD;
                badgeBgColor = 0x2B1D9BF0;
                prefix = "» ";
            } else if (deltaMs < -500L) {
                accent = COLOR_ACCENT_BWD;
                badgeBgColor = 0x2BFF5A5F;
                prefix = "« ";
            } else {
                accent = COLOR_ACCENT_ZERO;
                badgeBgColor = 0x20FFFFFF;
                prefix = "";
            }
            deltaBadge.setText(prefix + deltaText);
            deltaBadge.setTextColor(accent);
            deltaBg.setColor(badgeBgColor);
            fillBg.setColor(accent);

            targetTimeView.setText(XVideoSwipeGesture.formatPosition(targetMs));
            totalTimeView.setText("/ " + XVideoSwipeGesture.formatPosition(durationMs));

            int fillWeight = Math.max(0, Math.min(1000, permille));
            ((LinearLayout.LayoutParams) progressFill.getLayoutParams()).weight = fillWeight;
            ((LinearLayout.LayoutParams) progressRest.getLayoutParams()).weight = 1000 - fillWeight;
            progressFill.requestLayout();

            if (!popup.isShowing()) {
                Window window = activity.getWindow();
                View decor = window != null ? window.getDecorView() : null;
                if (decor == null || decor.getWindowToken() == null) {
                    return;
                }
                root.setAlpha(0f);
                root.setScaleX(0.92f);
                root.setScaleY(0.92f);
                popup.showAtLocation(decor, Gravity.CENTER, 0, 0);
                root.animate()
                        .alpha(1f)
                        .scaleX(1f)
                        .scaleY(1f)
                        .setDuration(110L)
                        .setInterpolator(new DecelerateInterpolator())
                        .start();
            } else {
                root.setAlpha(1f);
                root.setScaleX(1f);
                root.setScaleY(1f);
            }
        }

        void fadeOut() {
            if (!popup.isShowing()) {
                return;
            }
            if (pendingDismiss != null) {
                MAIN_HANDLER.removeCallbacks(pendingDismiss);
            }
            pendingDismiss = () -> root.animate()
                    .alpha(0f)
                    .scaleX(0.94f)
                    .scaleY(0.94f)
                    .setDuration(150L)
                    .withEndAction(this::dismissImmediate)
                    .start();
            MAIN_HANDLER.postDelayed(pendingDismiss, 120L);
        }

        void dismissImmediate() {
            if (pendingDismiss != null) {
                MAIN_HANDLER.removeCallbacks(pendingDismiss);
                pendingDismiss = null;
            }
            root.animate().cancel();
            try {
                if (popup.isShowing()) {
                    popup.dismiss();
                }
            } catch (Exception ignored) {
                // Ignore detached window cleanup errors.
            }
        }

        private static GradientDrawable createSolidRect(int fillColor, int radiusPx) {
            GradientDrawable drawable = new GradientDrawable();
            drawable.setShape(GradientDrawable.RECTANGLE);
            drawable.setCornerRadius(radiusPx);
            drawable.setColor(fillColor);
            return drawable;
        }

        private static GradientDrawable createGradientRect(
                int startColor, int endColor, int radiusPx, int strokeWidthPx, int strokeColor
        ) {
            GradientDrawable drawable = new GradientDrawable(
                    GradientDrawable.Orientation.TL_BR,
                    new int[]{startColor, endColor}
            );
            drawable.setShape(GradientDrawable.RECTANGLE);
            drawable.setCornerRadius(radiusPx);
            if (strokeWidthPx > 0) {
                drawable.setStroke(strokeWidthPx, strokeColor);
            }
            return drawable;
        }
    }
}

