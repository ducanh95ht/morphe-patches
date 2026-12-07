/*
 * Copyright 2026 ducanh95ht.
 * Based on Morphe Patches (https://github.com/MorpheApp/morphe-patches).
 *
 * See the included NOTICE file for GPLv3 Section 7 terms.
 */

package app.morphe.extension.youtube.bookmarks;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.util.Arrays;
import java.util.Collections;

public class VideoBookmarkTimelineTest {

    @Test
    public void keepsUpToFourAndAutoEvictsOldestSaved() {
        VideoBookmarkTimeline timeline = new VideoBookmarkTimeline("");

        VideoBookmarkTimeline.SaveResult r1 = timeline.addMilliseconds(600_000L); // 10:00 (oldest saved)
        VideoBookmarkTimeline.SaveResult r2 = timeline.addMilliseconds(120_000L); // 2:00
        VideoBookmarkTimeline.SaveResult r3 = timeline.addMilliseconds(900_000L); // 15:00
        VideoBookmarkTimeline.SaveResult r4 = timeline.addMilliseconds(300_000L); // 5:00

        assertTrue(r1.saved && !r1.hasEvicted() && r1.count == 1);
        assertTrue(r2.saved && !r2.hasEvicted() && r2.count == 2);
        assertTrue(r3.saved && !r3.hasEvicted() && r3.count == 3);
        assertTrue(r4.saved && !r4.hasEvicted() && r4.count == 4);
        assertTrue(timeline.isFull());
        assertEquals(600L, timeline.nextEvictSecond());

        // Saving a 5th distinct timestamp must evict 600 (oldest saved), NOT 120 (smallest timestamp).
        VideoBookmarkTimeline.SaveResult r5 = timeline.addMilliseconds(45_000L);
        assertTrue(r5.saved);
        assertTrue(r5.hasEvicted());
        assertEquals(600L, r5.evictedSecond);
        assertEquals(4, r5.count);
        assertEquals(Arrays.asList(120L, 900L, 300L, 45L), timeline.insertionOrderValues());
        assertEquals(Arrays.asList(45L, 120L, 300L, 900L), timeline.sortedValues());
        assertEquals(120L, timeline.nextEvictSecond());
    }

    @Test
    public void duplicateDoesNotEvictExistingBookmark() {
        VideoBookmarkTimeline timeline = new VideoBookmarkTimeline("10,20,30,40");

        VideoBookmarkTimeline.SaveResult dup = timeline.addMilliseconds(20_900L);
        assertFalse(dup.saved);
        assertTrue(dup.duplicate);
        assertFalse(dup.hasEvicted());
        assertEquals(4, dup.count);
        assertEquals(Arrays.asList(10L, 20L, 30L, 40L), timeline.insertionOrderValues());
    }

    @Test
    public void encodeAndDecodePreservesInsertionOrderAndTrimsOverflow() {
        VideoBookmarkTimeline timeline = new VideoBookmarkTimeline("bad, 500, -1, 100, 100, 300, 200, 400");
        // Kept last 4 valid unique entries: 100, 300, 200, 400
        assertEquals("100,300,200,400", timeline.encode());
        assertEquals(Arrays.asList(100L, 200L, 300L, 400L), timeline.sortedValues());

        VideoBookmarkTimeline reloaded = new VideoBookmarkTimeline(timeline.encode());
        assertEquals(timeline.insertionOrderValues(), reloaded.insertionOrderValues());
    }

    @Test
    public void removeFreesSlotSoNextSaveDoesNotEvict() {
        VideoBookmarkTimeline timeline = new VideoBookmarkTimeline("10,20,30,40");
        assertTrue(timeline.remove(20L));
        assertFalse(timeline.isFull());
        assertEquals(-1L, timeline.nextEvictSecond());

        VideoBookmarkTimeline.SaveResult added = timeline.addMilliseconds(50_000L);
        assertTrue(added.saved);
        assertFalse(added.hasEvicted());
        assertEquals(Arrays.asList(10L, 30L, 40L, 50L), timeline.insertionOrderValues());
    }

    @Test
    public void clearEmptiesTimeline() {
        VideoBookmarkTimeline timeline = new VideoBookmarkTimeline("10,20");
        timeline.clear();
        assertTrue(timeline.isEmpty());
        assertEquals("", timeline.encode());
        assertEquals(Collections.emptyList(), timeline.sortedValues());
    }

    @Test
    public void rejectsNegativeTimestampAndFormatsCorrectly() {
        VideoBookmarkTimeline timeline = new VideoBookmarkTimeline("");
        VideoBookmarkTimeline.SaveResult invalid = timeline.addMilliseconds(-500L);
        assertFalse(invalid.saved);
        assertFalse(invalid.duplicate);
        assertEquals(0, timeline.size());

        assertEquals("0:00", VideoBookmarkTimeline.formatTime(0L));
        assertEquals("0:09", VideoBookmarkTimeline.formatTime(9L));
        assertEquals("5:42", VideoBookmarkTimeline.formatTime(342L));
        assertEquals("1:05:09", VideoBookmarkTimeline.formatTime(3909L));
    }

    @Test
    public void computesProgressPermilleSafely() {
        assertEquals(-1, VideoBookmarkTimeline.progressPermille(10L, 0L));
        assertEquals(500, VideoBookmarkTimeline.progressPermille(50L, 100_000L));
        assertEquals(1000, VideoBookmarkTimeline.progressPermille(200L, 100_000L));
    }
}
