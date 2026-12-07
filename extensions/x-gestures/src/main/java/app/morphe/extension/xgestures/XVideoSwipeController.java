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
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.util.DisplayMetrics;
import android.util.Log;
import android.view.HapticFeedbackConstants;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.ViewGroup;
import android.view.ViewParent;
import android.view.Window;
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
 * Runtime touch dispatcher for X fullscreen video players.
 * Drives X's native SeekBar and native timestamp text directly (no custom HUD),
 * temporarily revealing hidden controls during swipe and committing seek on release.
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

    private static final long REVEAL_RESTORE_DELAY_MS = 650L;

    private static final Handler MAIN_HANDLER = new Handler(Looper.getMainLooper());
    private static final Map<Class<?>, Method> SEEK_METHOD_CACHE = new ConcurrentHashMap<>();
    private static final Map<Activity, ActivityState> ACTIVITY_STATES = new WeakHashMap<>();

    private static final class PlayerSession {
        final WeakReference<View> controlViewRef;
        WeakReference<SeekBar> seekBarRef;
        WeakReference<Object> playerRef;
        WeakReference<SeekBar.OnSeekBarChangeListener> listenerRef;
        long positionMs = -1L;
        long durationMs = 0L;
        long lastUpdatedMs = 0L;

        PlayerSession(
                View controlView,
                @Nullable SeekBar seekBar,
                @Nullable Object player,
                @Nullable SeekBar.OnSeekBarChangeListener listener
        ) {
            this.controlViewRef = new WeakReference<>(controlView);
            this.seekBarRef = new WeakReference<>(seekBar);
            this.playerRef = new WeakReference<>(player);
            this.listenerRef = new WeakReference<>(listener);
        }
    }

    private static final class RevealBackup {
        final WeakReference<View> viewRef;
        final int originalVisibility;
        final float originalAlpha;

        RevealBackup(View view) {
            this.viewRef = new WeakReference<>(view);
            this.originalVisibility = view.getVisibility();
            this.originalAlpha = view.getAlpha();
        }
    }

    private static final class ActivityState {
        final List<PlayerSession> sessions = new ArrayList<>();
        final XVideoSwipeGesture gesture = new XVideoSwipeGesture();
        final List<RevealBackup> revealedViews = new ArrayList<>();
        @Nullable
        PlayerSession activeGestureSession;
        @Nullable
        Runnable pendingRestore;
        int gestureOrientation = -1;
    }

    private XVideoSwipeController() {
    }

    /**
     * Injection point from X video progress controllers.
     */
    public static void bindPlayer(
            @Nullable View controlView,
            @Nullable SeekBar seekBar,
            @Nullable Object player,
            @Nullable SeekBar.OnSeekBarChangeListener seekListener
    ) {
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
                session = new PlayerSession(controlView, seekBar, player, seekListener);
                state.sessions.add(session);
            } else {
                session.seekBarRef = new WeakReference<>(seekBar);
                session.listenerRef = new WeakReference<>(seekListener);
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
     * Injection point from X video progress controllers on every playback progress tick.
     *
     * @return {@code true} if the user is actively swipe-scrubbing this control view so X should
     *         skip overwriting the native SeekBar and timestamp text until finger release.
     */
    public static boolean onProgressUpdate(@Nullable View controlView, long positionMs, long durationMs) {
        if (controlView == null) {
            return false;
        }
        try {
            Activity activity = findActivity(controlView.getContext());
            if (activity == null) {
                return false;
            }
            ActivityState state = ACTIVITY_STATES.get(activity);
            if (state == null) {
                return false;
            }
            PlayerSession session = findSessionByControlView(state, controlView);
            if (session == null) {
                return false;
            }
            if (state.gesture.isSeeking() && state.activeGestureSession == session) {
                return true;
            }
            if (durationMs > 0L && positionMs >= 0L) {
                session.positionMs = positionMs;
                session.durationMs = durationMs;
                session.lastUpdatedMs = SystemClock.uptimeMillis();
            } else if (durationMs <= 0L) {
                session.durationMs = 0L;
            }
            return false;
        } catch (Exception ex) {
            Log.e(TAG, "onProgressUpdate failure", ex);
            return false;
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

                    if (!XVideoSwipeSettings.isEnabled(activity)) {
                        return ACTION_PASS;
                    }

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
                            XVideoSwipeSettings.getSecondsPerCm(activity),
                            XVideoSwipeSettings.getTopZonePercent(activity),
                            XVideoSwipeSettings.isInvertDirection(activity),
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
                            PlayerSession session = state.activeGestureSession;
                            if (session != null) {
                                if (XVideoSwipeSettings.isRevealControls(activity)) {
                                    revealNativeControlsForScrub(state, session);
                                }
                                syncNativeScrubberPreview(session, state.gesture);
                            }
                            return ACTION_CONSUME_AND_CANCEL_SUPER;
                        }
                        if (!state.gesture.isPending()) {
                            state.activeGestureSession = null;
                        }
                        return ACTION_PASS;
                    }
                    if (state.gesture.isSeeking()) {
                        state.gesture.move(event.getRawX(), event.getRawY());
                        PlayerSession session = state.activeGestureSession;
                        if (session != null) {
                            syncNativeScrubberPreview(session, state.gesture);
                        }
                        return ACTION_CONSUME;
                    }
                    return ACTION_PASS;
                }

                case MotionEvent.ACTION_UP -> {
                    if (state.gesture.isSeeking()) {
                        long targetMs = state.gesture.getTargetPosition();
                        PlayerSession session = state.activeGestureSession;
                        int seekBarProgress = -1;
                        if (session != null) {
                            SeekBar sb = session.seekBarRef.get();
                            if (sb != null && sb.getMax() > 0) {
                                seekBarProgress = state.gesture.toSeekBarProgress(sb.getMax());
                            }
                        }
                        state.gesture.reset();
                        state.activeGestureSession = null;
                        state.gestureOrientation = -1;

                        if (session != null && commitSeek(session, targetMs, seekBarProgress)) {
                            performSubtleHaptic(activity);
                        }
                        scheduleRestoreRevealedControls(state);
                        return ACTION_CONSUME;
                    }
                    if (state.gesture.isCancelled()) {
                        state.gesture.reset();
                        state.activeGestureSession = null;
                        state.gestureOrientation = -1;
                        restoreRevealedControlsImmediate(state);
                        return ACTION_CONSUME;
                    }
                    state.gesture.reset();
                    state.activeGestureSession = null;
                    state.gestureOrientation = -1;
                    return ACTION_PASS;
                }

                case MotionEvent.ACTION_CANCEL -> {
                    PlayerSession session = state.activeGestureSession;
                    boolean wasSeeking = state.gesture.isSeeking();
                    state.gesture.reset();
                    state.activeGestureSession = null;
                    state.gestureOrientation = -1;
                    if (wasSeeking && session != null) {
                        restoreNativeScrubberToActualPosition(session);
                    }
                    restoreRevealedControlsImmediate(state);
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
        PlayerSession session = state.activeGestureSession;
        state.gesture.cancel();
        state.activeGestureSession = null;
        if (session != null) {
            restoreNativeScrubberToActualPosition(session);
        }
        restoreRevealedControlsImmediate(state);
    }

    /**
     * Drives X's native SeekBar and invokes X's own OnSeekBarChangeListener.onProgressChanged(..., true)
     * so X's native timestamp text updates live without committing seekTo until finger release.
     */
    private static void syncNativeScrubberPreview(PlayerSession session, XVideoSwipeGesture gesture) {
        SeekBar seekBar = session.seekBarRef.get();
        if (seekBar == null) {
            return;
        }
        int max = seekBar.getMax();
        if (max <= 0) {
            return;
        }
        int progress = gesture.toSeekBarProgress(max);
        seekBar.setProgress(progress);
        SeekBar.OnSeekBarChangeListener listener = session.listenerRef.get();
        if (listener != null) {
            try {
                listener.onProgressChanged(seekBar, progress, true);
            } catch (Exception ex) {
                Log.e(TAG, "onProgressChanged preview failure", ex);
            }
        }
    }

    private static void restoreNativeScrubberToActualPosition(PlayerSession session) {
        SeekBar seekBar = session.seekBarRef.get();
        if (seekBar == null || session.durationMs <= 0L || session.positionMs < 0L) {
            return;
        }
        int max = seekBar.getMax();
        if (max <= 0) {
            return;
        }
        int progress = (int) Math.max(0L, Math.min(max, Math.round((session.positionMs * (double) max) / session.durationMs)));
        seekBar.setProgress(progress);
        SeekBar.OnSeekBarChangeListener listener = session.listenerRef.get();
        if (listener != null) {
            try {
                listener.onProgressChanged(seekBar, progress, true);
            } catch (Exception ignored) {
                // Best-effort restore.
            }
        }
    }

    /**
     * Temporarily reveals hidden/faded native scrubber and timestamp views while swiping,
     * saving their original visibility/alpha so they restore cleanly after seek settles.
     */
    private static void revealNativeControlsForScrub(ActivityState state, PlayerSession session) {
        if (state.pendingRestore != null) {
            MAIN_HANDLER.removeCallbacks(state.pendingRestore);
            state.pendingRestore = null;
        }
        // If we are already holding revealed views from a recent chained swipe, keep them visible.
        if (!state.revealedViews.isEmpty()) {
            for (RevealBackup backup : state.revealedViews) {
                View v = backup.viewRef.get();
                if (v != null) {
                    v.animate().setListener(null).cancel();
                    v.setVisibility(View.VISIBLE);
                    v.setAlpha(1f);
                }
            }
            return;
        }

        View controlView = session.controlViewRef.get();
        SeekBar seekBar = session.seekBarRef.get();
        if (controlView == null || seekBar == null) {
            return;
        }

        // Walk from SeekBar up to controlView.
        View current = seekBar;
        int steps = 0;
        while (current != null && steps < 8) {
            revealIfHidden(state, current);
            if (current == controlView) {
                break;
            }
            ViewParent p = current.getParent();
            current = p instanceof View v ? v : null;
            steps++;
        }

        // Also reveal immediate chrome container parent above controlView if it was faded/hidden.
        ViewParent parent = controlView.getParent();
        for (int i = 0; i < 2 && parent instanceof View pv; i++) {
            if (pv.getVisibility() != View.VISIBLE || pv.getAlpha() < 0.99f) {
                revealIfHidden(state, pv);
            }
            parent = pv.getParent();
        }

        // Reveal sibling timestamp TextViews inside the scrubber container if invisible/faded,
        // without un-hiding intentionally GONE views such as X's ad countdown TextView.
        ViewParent sbParent = seekBar.getParent();
        if (sbParent instanceof ViewGroup vg) {
            for (int i = 0; i < vg.getChildCount(); i++) {
                View child = vg.getChildAt(i);
                if (child instanceof TextView && child.getVisibility() != View.GONE) {
                    revealIfHidden(state, child);
                }
            }
        }
    }

    private static void revealIfHidden(ActivityState state, View view) {
        if (view.getVisibility() == View.VISIBLE && view.getAlpha() >= 0.99f) {
            return;
        }
        for (RevealBackup existing : state.revealedViews) {
            if (existing.viewRef.get() == view) {
                return;
            }
        }
        state.revealedViews.add(new RevealBackup(view));
        view.animate().setListener(null).cancel();
        view.setVisibility(View.VISIBLE);
        view.setAlpha(1f);
    }

    private static void scheduleRestoreRevealedControls(ActivityState state) {
        if (state.revealedViews.isEmpty()) {
            return;
        }
        if (state.pendingRestore != null) {
            MAIN_HANDLER.removeCallbacks(state.pendingRestore);
        }
        state.pendingRestore = () -> {
            state.pendingRestore = null;
            List<RevealBackup> copy = new ArrayList<>(state.revealedViews);
            state.revealedViews.clear();
            for (RevealBackup backup : copy) {
                View v = backup.viewRef.get();
                if (v == null) {
                    continue;
                }
                v.animate().setListener(null).cancel();
                if (backup.originalVisibility != View.VISIBLE || backup.originalAlpha < 0.99f) {
                    v.animate()
                            .alpha(backup.originalVisibility == View.VISIBLE ? backup.originalAlpha : 0f)
                            .setDuration(180L)
                            .withEndAction(() -> {
                                v.setVisibility(backup.originalVisibility);
                                v.setAlpha(backup.originalAlpha);
                            })
                            .start();
                }
            }
        };
        MAIN_HANDLER.postDelayed(state.pendingRestore, REVEAL_RESTORE_DELAY_MS);
    }

    private static void restoreRevealedControlsImmediate(ActivityState state) {
        if (state.pendingRestore != null) {
            MAIN_HANDLER.removeCallbacks(state.pendingRestore);
            state.pendingRestore = null;
        }
        if (state.revealedViews.isEmpty()) {
            return;
        }
        for (RevealBackup backup : state.revealedViews) {
            View v = backup.viewRef.get();
            if (v != null) {
                v.animate().setListener(null).cancel();
                v.setVisibility(backup.originalVisibility);
                v.setAlpha(backup.originalAlpha);
            }
        }
        state.revealedViews.clear();
    }

    private static boolean commitSeek(PlayerSession session, long targetMs, int seekBarProgress) {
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
            session.positionMs = targetMs;
            session.lastUpdatedMs = SystemClock.uptimeMillis();
            SeekBar seekBar = session.seekBarRef.get();
            if (seekBar != null && seekBarProgress >= 0) {
                seekBar.setProgress(seekBarProgress);
                SeekBar.OnSeekBarChangeListener listener = session.listenerRef.get();
                if (listener != null) {
                    try {
                        listener.onProgressChanged(seekBar, seekBarProgress, true);
                    } catch (Exception ignored) {
                        // Best-effort label sync.
                    }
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
        View walk = candidate;
        int parentSteps = 0;
        while (walk != null && parentSteps < 8) {
            if (walk != controlView && walk.getVisibility() == View.GONE) {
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
        if (!XVideoSwipeSettings.isHapticFeedback(activity)) {
            return;
        }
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
}
