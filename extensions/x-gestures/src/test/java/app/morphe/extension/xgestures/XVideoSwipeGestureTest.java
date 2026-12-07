/*
 * Copyright 2026 ducanh95ht.
 * Based on Morphe Patches (https://github.com/MorpheApp/morphe-patches).
 *
 * See the included NOTICE file for GPLv3 Section 7 terms.
 */

package app.morphe.extension.xgestures;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class XVideoSwipeGestureTest {

    @Test
    public void topThirdPassesThroughAndBottomTwoThirdsSeeks() {
        XVideoSwipeGesture gesture = new XVideoSwipeGesture();

        // Top 1/3 (y = 200 out of 900 -> < 300): must passthrough to native X swipe.
        gesture.begin(200f, 200f, 0f, 900f, 16f, 400f, 400f, 10f, 30_000L, 120_000L);
        assertFalse(gesture.isPending());
        assertFalse(gesture.move(400f, 200f));
        assertFalse(gesture.isSeeking());

        // Exactly at 1/3 boundary (y = 300 out of 900): enters pending -> horizontal seek works.
        gesture.begin(200f, 300f, 0f, 900f, 16f, 254f, 254f, 10f, 30_000L, 120_000L);
        assertTrue(gesture.isPending());
        // 100 px at 254 DPI = 1.0 cm -> +10 seconds = +10_000 ms -> target = 40_000 ms
        assertTrue(gesture.move(300f, 302f));
        assertTrue(gesture.isSeeking());
        assertEquals(40_000L, gesture.getTargetPosition());
        assertEquals(10_000L, gesture.getDeltaMs());
    }

    @Test
    public void verticalSwipeInBottomTwoThirdsPassesThrough() {
        XVideoSwipeGesture gesture = new XVideoSwipeGesture();
        gesture.begin(200f, 600f, 0f, 900f, 16f, 400f, 400f, 10f, 30_000L, 120_000L);
        assertTrue(gesture.isPending());

        // Vertical drag (dy = 50, dx = 10): must passthrough so vertical video feed scroll still works.
        assertFalse(gesture.move(210f, 550f));
        assertFalse(gesture.isPending());
        assertFalse(gesture.isSeeking());
    }

    @Test
    public void clampsToZeroAndDuration() {
        XVideoSwipeGesture gesture = new XVideoSwipeGesture();
        gesture.begin(500f, 600f, 0f, 900f, 10f, 254f, 254f, 10f, 15_000L, 60_000L);

        assertTrue(gesture.move(100f, 600f)); // -4 cm -> -40s -> clamped to 0
        assertEquals(0L, gesture.getTargetPosition());
        assertEquals(0, gesture.getProgressPermille());

        assertTrue(gesture.move(1500f, 600f)); // +10 cm -> +100s -> clamped to 60_000
        assertEquals(60_000L, gesture.getTargetPosition());
        assertEquals(1000, gesture.getProgressPermille());
    }

    @Test
    public void cancelSwallowsRemainderUntilReset() {
        XVideoSwipeGesture gesture = new XVideoSwipeGesture();
        gesture.begin(200f, 600f, 0f, 900f, 10f, 254f, 254f, 10f, 20_000L, 100_000L);
        assertTrue(gesture.move(250f, 600f));
        assertTrue(gesture.isSeeking());

        gesture.cancel();
        assertTrue(gesture.isCancelled());
        assertFalse(gesture.isSeeking());
        assertTrue(gesture.move(300f, 600f));

        gesture.reset();
        assertFalse(gesture.isCancelled());
    }

    @Test
    public void ignoresNonVideoOrInvalidDuration() {
        XVideoSwipeGesture gesture = new XVideoSwipeGesture();
        gesture.begin(200f, 600f, 0f, 900f, 10f, 400f, 400f, 10f, 0L, 0L);
        assertFalse(gesture.isPending());
        assertFalse(gesture.move(350f, 600f));
    }

    @Test
    public void formatsPositionAndDeltaCleanly() {
        assertEquals("00:00", XVideoSwipeGesture.formatPosition(0L));
        assertEquals("01:05", XVideoSwipeGesture.formatPosition(65_000L));
        assertEquals("1:02:09", XVideoSwipeGesture.formatPosition(3_729_000L));
        assertEquals("0s", XVideoSwipeGesture.formatDelta(200L));
        assertEquals("+12s", XVideoSwipeGesture.formatDelta(12_000L));
        assertEquals("-8s", XVideoSwipeGesture.formatDelta(-8_000L));
        assertEquals("+1:05", XVideoSwipeGesture.formatDelta(65_000L));
        assertEquals("-1:30", XVideoSwipeGesture.formatDelta(-90_000L));
    }
}

