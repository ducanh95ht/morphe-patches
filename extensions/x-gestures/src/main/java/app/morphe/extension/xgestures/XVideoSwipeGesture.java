/*
 * Copyright 2026 ducanh95ht.
 * Based on Morphe Patches (https://github.com/MorpheApp/morphe-patches).
 *
 * See the included NOTICE file for GPLv3 Section 7 terms.
 */

package app.morphe.extension.xgestures;

/**
 * Pure Java state machine for horizontal swipe-to-seek in X video players.
 * The top fraction passes through to X's native gestures (dismiss/switch);
 * the bottom area intercepts horizontal swipes and commits seek only on finger release.
 */
public final class XVideoSwipeGesture {
    public static final float DEFAULT_SECONDS_PER_CM = 10.0f;
    public static final int DEFAULT_TOP_ZONE_PERCENT = 33;

    private enum State { IDLE, PENDING, SEEKING, PASSTHROUGH, CANCELLED }

    private State state = State.IDLE;
    private float startX;
    private float startY;
    private float touchSlop;
    private double millisecondsPerPixel;
    private long startPosition;
    private long duration;
    private long targetPosition;

    public void begin(
            float x,
            float y,
            float top,
            float bottom,
            float slop,
            float horizontalDpi,
            float fallbackDpi,
            float secondsPerCm,
            int topZonePercent,
            boolean invertDirection,
            long positionMs,
            long durationMs
    ) {
        reset();
        float height = bottom - top;
        int clampedTopPct = Math.max(10, Math.min(60, topZonePercent));
        float splitY = top + height * (clampedTopPct / 100.0f);
        if (height <= 0f || y < splitY || y >= bottom || durationMs <= 0L || positionMs < 0L) {
            state = State.PASSTHROUGH;
            return;
        }
        float dpi = Float.isFinite(horizontalDpi) && horizontalDpi >= 50f && horizontalDpi <= 1200f
                ? horizontalDpi
                : fallbackDpi;
        if (!Float.isFinite(dpi) || dpi <= 0f) {
            dpi = 160f;
        }
        if (!Float.isFinite(secondsPerCm) || secondsPerCm <= 0f) {
            secondsPerCm = DEFAULT_SECONDS_PER_CM;
        }

        startX = x;
        startY = y;
        touchSlop = Math.max(1f, slop);
        double direction = invertDirection ? -1.0 : 1.0;
        millisecondsPerPixel = direction * secondsPerCm * 1000.0 * 2.54 / dpi;
        duration = durationMs;
        startPosition = Math.max(0L, Math.min(positionMs, durationMs));
        targetPosition = startPosition;
        state = State.PENDING;
    }

    /**
     * Processes a move event.
     *
     * @return {@code true} if the gesture is actively seeking or cancelled and should consume touch.
     */
    public boolean move(float x, float y) {
        if (state == State.CANCELLED) {
            return true;
        }
        if (state == State.PENDING) {
            float dx = Math.abs(x - startX);
            float dy = Math.abs(y - startY);
            if (Math.max(dx, dy) < touchSlop) {
                return false;
            }
            if (dx > dy * 1.5f) {
                state = State.SEEKING;
            } else {
                state = State.PASSTHROUGH;
                return false;
            }
        }
        if (state != State.SEEKING) {
            return false;
        }
        double target = startPosition + (x - startX) * millisecondsPerPixel;
        if (target <= 0.0) {
            targetPosition = 0L;
        } else if (target >= duration) {
            targetPosition = duration;
        } else {
            targetPosition = Math.round(target);
        }
        return true;
    }

    public boolean isPending() {
        return state == State.PENDING;
    }

    public boolean isSeeking() {
        return state == State.SEEKING;
    }

    public boolean isCancelled() {
        return state == State.CANCELLED;
    }

    public long getStartPosition() {
        return startPosition;
    }

    public long getTargetPosition() {
        return targetPosition;
    }

    public long getDuration() {
        return duration;
    }

    public int toSeekBarProgress(int maxProgress) {
        if (duration <= 0L || maxProgress <= 0) {
            return 0;
        }
        long clamped = Math.max(0L, Math.min(duration, targetPosition));
        return (int) Math.round((clamped * (double) maxProgress) / duration);
    }

    /** Cancels an active gesture (e.g. rotation or multi-touch zoom) while swallowing the remainder. */
    public void cancel() {
        if (state == State.PENDING || state == State.SEEKING) {
            state = State.CANCELLED;
        }
    }

    public void reset() {
        state = State.IDLE;
    }
}
