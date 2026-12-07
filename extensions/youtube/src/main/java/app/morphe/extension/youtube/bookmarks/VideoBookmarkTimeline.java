/*
 * Copyright 2026 ducanh95ht.
 * Based on Morphe Patches (https://github.com/MorpheApp/morphe-patches).
 *
 * See the included NOTICE file for GPLv3 Section 7 terms.
 */

package app.morphe.extension.youtube.bookmarks;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;

/**
 * Per-video timestamp bookmark list capped at {@link #MAX_BOOKMARKS} entries.
 * Persists entries in insertion order (oldest saved first) so saving a new timestamp
 * when full automatically evicts the oldest saved bookmark.
 */
public final class VideoBookmarkTimeline {
    public static final int MAX_BOOKMARKS = 4;

    public static final class SaveResult {
        public final boolean saved;
        public final boolean duplicate;
        public final long second;
        public final long evictedSecond;
        public final int count;

        private SaveResult(boolean saved, boolean duplicate, long second, long evictedSecond, int count) {
            this.saved = saved;
            this.duplicate = duplicate;
            this.second = second;
            this.evictedSecond = evictedSecond;
            this.count = count;
        }

        public static SaveResult invalid(int count) {
            return new SaveResult(false, false, -1L, -1L, count);
        }

        public static SaveResult duplicate(long second, int count) {
            return new SaveResult(false, true, second, -1L, count);
        }

        public static SaveResult saved(long second, long evictedSecond, int count) {
            return new SaveResult(true, false, second, evictedSecond, count);
        }

        public boolean hasEvicted() {
            return evictedSecond >= 0L;
        }
    }

    private final List<Long> entries = new ArrayList<>(MAX_BOOKMARKS);

    public VideoBookmarkTimeline(String encoded) {
        if (encoded == null || encoded.isEmpty()) {
            return;
        }
        for (String raw : encoded.split(",")) {
            String part = raw.trim();
            if (part.isEmpty()) {
                continue;
            }
            try {
                long value = Long.parseLong(part);
                if (value >= 0L && value <= Long.MAX_VALUE / 1000L && !entries.contains(value)) {
                    entries.add(value);
                }
            } catch (NumberFormatException ignored) {
                // Skip malformed entry while keeping remaining bookmarks readable.
            }
        }
        while (entries.size() > MAX_BOOKMARKS) {
            entries.remove(0);
        }
    }

    public SaveResult addMilliseconds(long milliseconds) {
        if (milliseconds < 0L) {
            return SaveResult.invalid(entries.size());
        }
        long second = milliseconds / 1000L;
        if (entries.contains(second)) {
            return SaveResult.duplicate(second, entries.size());
        }
        long evicted = -1L;
        while (entries.size() >= MAX_BOOKMARKS) {
            evicted = entries.remove(0);
        }
        entries.add(second);
        return SaveResult.saved(second, evicted, entries.size());
    }

    public boolean remove(long second) {
        return entries.remove(second);
    }

    public void clear() {
        entries.clear();
    }

    public int size() {
        return entries.size();
    }

    public boolean isEmpty() {
        return entries.isEmpty();
    }

    public boolean isFull() {
        return entries.size() >= MAX_BOOKMARKS;
    }

    /**
     * Returns the oldest saved timestamp when full (the slot that will be auto-evicted next),
     * or -1 if fewer than {@link #MAX_BOOKMARKS} items are saved.
     */
    public long nextEvictSecond() {
        return isFull() ? entries.get(0) : -1L;
    }

    /**
     * Returns timestamps in oldest-to-newest insertion order.
     */
    public List<Long> insertionOrderValues() {
        return new ArrayList<>(entries);
    }

    /**
     * Returns timestamps sorted ascending along the video timeline for easy seeking.
     */
    public List<Long> sortedValues() {
        List<Long> sorted = new ArrayList<>(entries);
        Collections.sort(sorted);
        return sorted;
    }

    public String encode() {
        StringBuilder builder = new StringBuilder();
        for (int i = 0; i < entries.size(); i++) {
            if (i > 0) {
                builder.append(',');
            }
            builder.append(entries.get(i));
        }
        return builder.toString();
    }

    public static String formatTime(long totalSeconds) {
        if (totalSeconds < 0L) {
            return "0:00";
        }
        long hours = totalSeconds / 3600L;
        long minutes = (totalSeconds / 60L) % 60L;
        long seconds = totalSeconds % 60L;
        if (hours > 0L) {
            return String.format(Locale.ROOT, "%d:%02d:%02d", hours, minutes, seconds);
        }
        return String.format(Locale.ROOT, "%d:%02d", minutes, seconds);
    }

    /**
     * Returns a 0..1000 progress ratio for visual timeline indicators, or -1 if duration is unavailable.
     */
    public static int progressPermille(long second, long videoLengthMs) {
        if (second < 0L || videoLengthMs <= 0L) {
            return -1;
        }
        long clampedMs = Math.max(0L, Math.min(videoLengthMs, second * 1000L));
        return (int) Math.round((clampedMs * 1000.0) / videoLengthMs);
    }
}
