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

        // Top 33% (y = 200 out of 900 -> < 297): must passthrough to native X swipe.
        gesture.begin(200f, 200f, 0f, 900f, 16f, 400f, 400f, 10f, 33, false, 30_000L, 120_000L);
        assertFalse(gesture.isPending());
        assertFalse(gesture.move(400f, 200f));
        assertFalse(gesture.isSeeking());

        // Inside bottom 67% (y = 300 out of 900): horizontal seek works.
        gesture.begin(200f, 300f, 0f, 900f, 16f, 254f, 254f, 10f, 33, false, 30_000L, 120_000L);
        assertTrue(gesture.isPending());
        // 100 px at 254 DPI = 1.0 cm -> +10 seconds = +10_000 ms -> target = 40_000 ms
        assertTrue(gesture.move(300f, 302f));
        assertTrue(gesture.isSeeking());
        assertEquals(40_000L, gesture.getTargetPosition());
        assertEquals(333, gesture.toSeekBarProgress(1000));
    }

    @Test
    public void customSensitivityAndTopZoneAndInvertWork() {
        XVideoSwipeGesture gesture = new XVideoSwipeGesture();

        // Top zone set to 50% -> y = 400 out of 900 passes through.
        gesture.begin(200f, 400f, 0f, 900f, 10f, 254f, 254f, 20f, 50, true, 50_000L, 120_000L);
        assertFalse(gesture.isPending());

        // y = 500 with 20 s/cm and inverted direction -> +1 cm right rewinds 20s to 30_000 ms.
        gesture.begin(200f, 500f, 0f, 900f, 10f, 254f, 254f, 20f, 50, true, 50_000L, 120_000L);
        assertTrue(gesture.isPending());
        assertTrue(gesture.move(300f, 500f));
        assertTrue(gesture.isSeeking());
        assertEquals(30_000L, gesture.getTargetPosition());
    }

    @Test
    public void verticalSwipeInBottomZonePassesThrough() {
        XVideoSwipeGesture gesture = new XVideoSwipeGesture();
        gesture.begin(200f, 600f, 0f, 900f, 16f, 400f, 400f, 10f, 33, false, 30_000L, 120_000L);
        assertTrue(gesture.isPending());

        assertFalse(gesture.move(210f, 550f));
        assertFalse(gesture.isPending());
        assertFalse(gesture.isSeeking());
    }

    @Test
    public void clampsToZeroAndDuration() {
        XVideoSwipeGesture gesture = new XVideoSwipeGesture();
        gesture.begin(500f, 600f, 0f, 900f, 10f, 254f, 254f, 10f, 33, false, 15_000L, 60_000L);

        assertTrue(gesture.move(100f, 600f));
        assertEquals(0L, gesture.getTargetPosition());
        assertEquals(0, gesture.toSeekBarProgress(1000));

        assertTrue(gesture.move(1500f, 600f));
        assertEquals(60_000L, gesture.getTargetPosition());
        assertEquals(1000, gesture.toSeekBarProgress(1000));
    }

    @Test
    public void cancelSwallowsRemainderUntilReset() {
        XVideoSwipeGesture gesture = new XVideoSwipeGesture();
        gesture.begin(200f, 600f, 0f, 900f, 10f, 254f, 254f, 10f, 33, false, 20_000L, 100_000L);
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
        gesture.begin(200f, 600f, 0f, 900f, 10f, 400f, 400f, 10f, 33, false, 0L, 0L);
        assertFalse(gesture.isPending());
        assertFalse(gesture.move(350f, 600f));
    }
}
