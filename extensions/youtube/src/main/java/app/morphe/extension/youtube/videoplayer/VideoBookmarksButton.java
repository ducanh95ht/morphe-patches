/*
 * Copyright 2026 ducanh95ht.
 * Based on Morphe Patches (https://github.com/MorpheApp/morphe-patches).
 *
 * See the included NOTICE file for GPLv3 Section 7 terms.
 */

package app.morphe.extension.youtube.videoplayer;

import static app.morphe.extension.shared.StringRef.str;

import android.view.HapticFeedbackConstants;
import android.view.View;
import android.widget.ImageView;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.youtube.bookmarks.VideoBookmarkHud;
import app.morphe.extension.youtube.patches.LegacyPlayerControlsPatch;
import app.morphe.extension.youtube.settings.Settings;

/**
 * Player overlay button for video timestamp bookmarks:
 * short tap saves the current timestamp (auto-evicts oldest at 4),
 * long press opens the floating bookmark HUD.
 */
@SuppressWarnings("unused")
public class VideoBookmarksButton {

    /**
     * Injection point for modern YouTube player bottom controls.
     */
    public static void initializeButton(View controlsView) {
        try {
            if (LegacyPlayerControlsPatch.RESTORE_OLD_PLAYER_BUTTONS
                    || !Settings.VIDEO_BOOKMARKS_BUTTON.get()) {
                return;
            }

            ImageView button = PlayerOverlayButton.addButton(
                    controlsView,
                    PlayerIcons.name("morphe_yt_bookmark"),
                    VideoBookmarksButton::onShortTap,
                    VideoBookmarksButton::onLongPress
            );
            if (button != null) {
                button.setContentDescription(str("morphe_video_bookmarks_button_title"));
            }
        } catch (Exception ex) {
            Logger.printException(() -> "initializeButton failure", ex);
        }
    }

    /**
     * Injection point for legacy YouTube player bottom controls.
     */
    public static void initializeLegacyButton(View controlsView) {
        try {
            if (!LegacyPlayerControlsPatch.RESTORE_OLD_PLAYER_BUTTONS) {
                return;
            }

            new LegacyPlayerControlButton(
                    controlsView,
                    "morphe_video_bookmarks_button",
                    null,
                    "morphe_yt_bookmark",
                    Settings.VIDEO_BOOKMARKS_BUTTON,
                    VideoBookmarksButton::onShortTap,
                    VideoBookmarksButton::onLongPress
            );
        } catch (Exception ex) {
            Logger.printException(() -> "initializeLegacyButton failure", ex);
        }
    }

    private static void onShortTap(View view) {
        view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK);
        VideoBookmarkHud.saveCurrentTimestamp(view);
    }

    private static boolean onLongPress(View view) {
        view.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS);
        VideoBookmarkHud.showHud(view);
        return true;
    }
}
