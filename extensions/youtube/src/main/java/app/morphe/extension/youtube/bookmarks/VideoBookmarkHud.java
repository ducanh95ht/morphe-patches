/*
 * Copyright 2026 ducanh95ht.
 * Based on Morphe Patches (https://github.com/MorpheApp/morphe-patches).
 *
 * See the included NOTICE file for GPLv3 Section 7 terms.
 */

package app.morphe.extension.youtube.bookmarks;

import static app.morphe.extension.shared.StringRef.str;

import android.app.Activity;
import android.app.Dialog;
import android.content.Context;
import android.content.ContextWrapper;
import android.content.SharedPreferences;
import android.content.res.ColorStateList;
import android.content.res.Configuration;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.ColorFilter;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.graphics.Typeface;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.text.TextUtils;
import android.util.DisplayMetrics;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.HapticFeedbackConstants;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowManager;
import android.view.animation.DecelerateInterpolator;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.PopupWindow;
import android.widget.ScrollView;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import java.lang.ref.WeakReference;
import java.util.List;
import java.util.Locale;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.youtube.patches.VideoInformation;

/**
 * Storage and floating dark-glass HUD for per-video timestamp bookmarks (max 4 per video).
 */
public final class VideoBookmarkHud {

    private static final String PREFS_NAME = "morphe_video_bookmarks_v1";

    private static final int COLOR_HUD_BG_TOP = 0xEE181A22;
    private static final int COLOR_HUD_BG_BOTTOM = 0xF5101218;
    private static final int COLOR_HUD_BORDER = 0x30FFFFFF;
    private static final int COLOR_CARD_BG = 0x18FFFFFF;
    private static final int COLOR_CARD_BORDER = 0x22FFFFFF;
    private static final int COLOR_CARD_RIPPLE = 0x36FFFFFF;
    private static final int COLOR_ACCENT_START = 0xFFFF2E55;
    private static final int COLOR_ACCENT_END = 0xFFFF5E3A;
    private static final int COLOR_ACCENT_SOFT = 0x2BFF3B5C;
    private static final int COLOR_WARN_BG = 0x2EFF9F1C;
    private static final int COLOR_WARN_TEXT = 0xFFFFCA7A;
    private static final int COLOR_PILL_BG = 0x22FFFFFF;
    private static final int COLOR_TEXT_PRIMARY = 0xFFFFFFFF;
    private static final int COLOR_TEXT_SECONDARY = 0xB8FFFFFF;
    private static final int COLOR_TEXT_MUTED = 0x80FFFFFF;
    private static final int COLOR_DANGER_TEXT = 0xFFFF7A7A;
    private static final int COLOR_DANGER_RIPPLE = 0x38FF4D4D;
    private static final int COLOR_TRACK_BG = 0x24FFFFFF;

    private static final long PILL_DURATION_MS = 2200L;

    private static final Handler MAIN_HANDLER = new Handler(Looper.getMainLooper());
    private static WeakReference<Dialog> activeDialogRef = new WeakReference<>(null);
    private static WeakReference<PopupWindow> activePillRef = new WeakReference<>(null);
    @Nullable
    private static Runnable pendingPillDismiss;

    private VideoBookmarkHud() {
    }

    private static SharedPreferences prefs(Context context) {
        return context.getApplicationContext().getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
    }

    private static VideoBookmarkTimeline loadTimeline(Context context, String videoId) {
        return new VideoBookmarkTimeline(prefs(context).getString(videoId, ""));
    }

    private static boolean persistTimeline(Context context, String videoId, VideoBookmarkTimeline timeline) {
        SharedPreferences.Editor editor = prefs(context).edit();
        if (timeline.isEmpty()) {
            editor.remove(videoId);
        } else {
            editor.putString(videoId, timeline.encode());
        }
        return editor.commit();
    }

    /**
     * Quick-saves the current playback timestamp (auto-evicts oldest when 4 are saved)
     * and shows a floating mini-HUD pill.
     */
    public static void saveCurrentTimestamp(View anchorView) {
        try {
            Context context = anchorView.getContext();
            String videoId = VideoInformation.getVideoId();
            long positionMs = VideoInformation.getVideoTime();
            if (videoId == null || videoId.isEmpty() || positionMs < 0L) {
                showMiniPill(context, str("morphe_video_bookmarks_no_video"), PillTone.MUTED);
                return;
            }

            VideoBookmarkTimeline timeline = loadTimeline(context, videoId);
            VideoBookmarkTimeline.SaveResult result = timeline.addMilliseconds(positionMs);
            if (result.duplicate) {
                showMiniPill(
                        context,
                        str(
                                "morphe_video_bookmarks_already_saved",
                                VideoBookmarkTimeline.formatTime(result.second),
                                result.count,
                                VideoBookmarkTimeline.MAX_BOOKMARKS
                        ),
                        PillTone.MUTED
                );
                return;
            }

            if (!result.saved || !persistTimeline(context, videoId, timeline)) {
                showMiniPill(context, str("morphe_video_bookmarks_no_video"), PillTone.MUTED);
                return;
            }

            String formatted = VideoBookmarkTimeline.formatTime(result.second);
            if (result.hasEvicted()) {
                showMiniPill(
                        context,
                        str(
                                "morphe_video_bookmarks_saved_replaced",
                                formatted,
                                VideoBookmarkTimeline.formatTime(result.evictedSecond)
                        ),
                        PillTone.AMBER
                );
            } else {
                showMiniPill(
                        context,
                        str(
                                "morphe_video_bookmarks_saved",
                                formatted,
                                result.count,
                                VideoBookmarkTimeline.MAX_BOOKMARKS
                        ),
                        PillTone.ACCENT
                );
            }
        } catch (Exception ex) {
            Logger.printException(() -> "saveCurrentTimestamp failure", ex);
        }
    }

    /**
     * Opens the floating dark-glass bookmark HUD for the currently playing video.
     */
    public static void showHud(View anchorView) {
        try {
            Context context = anchorView.getContext();
            Activity activity = findActivity(context);
            if (activity == null || activity.isFinishing() || activity.isDestroyed()) {
                showMiniPill(context, str("morphe_video_bookmarks_no_video"), PillTone.MUTED);
                return;
            }

            String videoId = VideoInformation.getVideoId();
            if (videoId == null || videoId.isEmpty()) {
                showMiniPill(activity, str("morphe_video_bookmarks_no_video"), PillTone.MUTED);
                return;
            }

            dismissActiveDialog();

            Dialog dialog = new Dialog(activity);
            dialog.requestWindowFeature(Window.FEATURE_NO_TITLE);
            dialog.setCancelable(true);
            dialog.setCanceledOnTouchOutside(true);

            HudContentHolder holder = buildHudCard(activity, videoId, dialog);
            dialog.setContentView(holder.root);

            Window window = dialog.getWindow();
            if (window != null) {
                window.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
                window.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_HIDDEN);
                window.addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND);

                DisplayMetrics metrics = activity.getResources().getDisplayMetrics();
                boolean landscape = activity.getResources().getConfiguration().orientation
                        == Configuration.ORIENTATION_LANDSCAPE;
                int targetWidth = landscape
                        ? Math.min((int) (metrics.widthPixels * 0.62f), dp(activity, 420))
                        : Math.min((int) (metrics.widthPixels * 0.90f), dp(activity, 380));

                WindowManager.LayoutParams lp = window.getAttributes();
                lp.width = targetWidth;
                lp.height = WindowManager.LayoutParams.WRAP_CONTENT;
                lp.gravity = Gravity.CENTER;
                lp.dimAmount = 0.46f;

                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                    try {
                        window.addFlags(WindowManager.LayoutParams.FLAG_BLUR_BEHIND);
                        lp.setBlurBehindRadius(32);
                        window.setBackgroundBlurRadius(32);
                    } catch (Throwable ignored) {
                        // Blur may be disabled by device power/developer settings.
                    }
                }
                window.setAttributes(lp);
            }

            holder.root.setAlpha(0f);
            holder.root.setScaleX(0.94f);
            holder.root.setScaleY(0.94f);
            dialog.setOnShowListener(d -> holder.root.animate()
                    .alpha(1f)
                    .scaleX(1f)
                    .scaleY(1f)
                    .setDuration(180L)
                    .setInterpolator(new DecelerateInterpolator())
                    .start());

            activeDialogRef = new WeakReference<>(dialog);
            dialog.show();
        } catch (Exception ex) {
            Logger.printException(() -> "showHud failure", ex);
        }
    }

    private static final class HudContentHolder {
        final View root;

        HudContentHolder(View root) {
            this.root = root;
        }
    }

    private static HudContentHolder buildHudCard(Activity activity, String videoId, Dialog dialog) {
        boolean landscape = activity.getResources().getConfiguration().orientation
                == Configuration.ORIENTATION_LANDSCAPE;
        int padH = dp(activity, landscape ? 14 : 16);
        int padV = dp(activity, landscape ? 12 : 16);

        LinearLayout card = new LinearLayout(activity);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setPadding(padH, padV, padH, padV);
        card.setBackground(createGradientRect(
                COLOR_HUD_BG_TOP,
                COLOR_HUD_BG_BOTTOM,
                dp(activity, 22),
                dp(activity, 1),
                COLOR_HUD_BORDER
        ));
        card.setElevation(dp(activity, 18));

        // Header row: emblem + title + counter badge + quick Save pill + close X
        LinearLayout header = new LinearLayout(activity);
        header.setOrientation(LinearLayout.HORIZONTAL);
        header.setGravity(Gravity.CENTER_VERTICAL);
        card.addView(header, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
        ));

        FrameLayout emblemBox = new FrameLayout(activity);
        emblemBox.setBackground(createSolidRect(COLOR_ACCENT_SOFT, dp(activity, 12), 0, 0));
        ImageView emblemIcon = new ImageView(activity);
        emblemIcon.setImageDrawable(new BookmarkGlyphDrawable(COLOR_ACCENT_START, true));
        FrameLayout.LayoutParams emblemIconParams = new FrameLayout.LayoutParams(
                dp(activity, 18), dp(activity, 18), Gravity.CENTER);
        emblemBox.addView(emblemIcon, emblemIconParams);
        LinearLayout.LayoutParams emblemParams = new LinearLayout.LayoutParams(
                dp(activity, 34), dp(activity, 34));
        emblemParams.setMarginEnd(dp(activity, 10));
        header.addView(emblemBox, emblemParams);

        LinearLayout titleCol = new LinearLayout(activity);
        titleCol.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams titleColParams = new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        header.addView(titleCol, titleColParams);

        LinearLayout titleLine = new LinearLayout(activity);
        titleLine.setOrientation(LinearLayout.HORIZONTAL);
        titleLine.setGravity(Gravity.CENTER_VERTICAL);
        titleCol.addView(titleLine);

        TextView titleView = new TextView(activity);
        titleView.setText(str("morphe_video_bookmarks_hud_title"));
        titleView.setTextColor(COLOR_TEXT_PRIMARY);
        titleView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16);
        titleView.setTypeface(Typeface.DEFAULT_BOLD);
        titleView.setSingleLine(true);
        titleLine.addView(titleView);

        TextView countBadge = new TextView(activity);
        countBadge.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11);
        countBadge.setTypeface(Typeface.DEFAULT_BOLD);
        countBadge.setFontFeatureSettings("tnum");
        countBadge.setPadding(dp(activity, 8), dp(activity, 2), dp(activity, 8), dp(activity, 2));
        LinearLayout.LayoutParams badgeParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        badgeParams.setMarginStart(dp(activity, 8));
        titleLine.addView(countBadge, badgeParams);

        TextView saveNowBtn = new TextView(activity);
        saveNowBtn.setText(str("morphe_video_bookmarks_hud_save_now"));
        saveNowBtn.setTextColor(COLOR_TEXT_PRIMARY);
        saveNowBtn.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        saveNowBtn.setTypeface(Typeface.DEFAULT_BOLD);
        saveNowBtn.setGravity(Gravity.CENTER);
        saveNowBtn.setPadding(dp(activity, 12), dp(activity, 6), dp(activity, 12), dp(activity, 6));
        saveNowBtn.setBackground(createRipple(
                createGradientRect(COLOR_ACCENT_START, COLOR_ACCENT_END, dp(activity, 99), 0, 0),
                dp(activity, 99),
                COLOR_CARD_RIPPLE
        ));
        LinearLayout.LayoutParams saveBtnParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        saveBtnParams.setMarginEnd(dp(activity, 8));
        header.addView(saveNowBtn, saveBtnParams);

        ImageView closeBtn = new ImageView(activity);
        closeBtn.setScaleType(ImageView.ScaleType.CENTER_INSIDE);
        closeBtn.setPadding(dp(activity, 8), dp(activity, 8), dp(activity, 8), dp(activity, 8));
        closeBtn.setImageDrawable(new CloseGlyphDrawable(COLOR_TEXT_SECONDARY));
        closeBtn.setBackground(createRipple(
                createSolidRect(COLOR_PILL_BG, dp(activity, 99), 0, 0),
                dp(activity, 99),
                COLOR_CARD_RIPPLE
        ));
        closeBtn.setOnClickListener(v -> dialog.dismiss());
        header.addView(closeBtn, new LinearLayout.LayoutParams(dp(activity, 32), dp(activity, 32)));

        // Subtle divider below header
        View divider = new View(activity);
        divider.setBackgroundColor(0x1CFFFFFF);
        LinearLayout.LayoutParams divParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(activity, 1));
        divParams.setMargins(0, dp(activity, landscape ? 10 : 12), 0, dp(activity, landscape ? 8 : 10));
        card.addView(divider, divParams);

        // Scrollable list container (keeps HUD clean even with large accessibility fonts)
        ScrollView scrollView = new ScrollView(activity);
        scrollView.setVerticalScrollBarEnabled(false);
        scrollView.setOverScrollMode(View.OVER_SCROLL_NEVER);
        LinearLayout listContainer = new LinearLayout(activity);
        listContainer.setOrientation(LinearLayout.VERTICAL);
        scrollView.addView(listContainer, new ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        LinearLayout.LayoutParams scrollParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        scrollParams.weight = 1f;
        card.addView(scrollView, scrollParams);

        // Footer row: hint + Clear all
        LinearLayout footer = new LinearLayout(activity);
        footer.setOrientation(LinearLayout.HORIZONTAL);
        footer.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams footerParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        footerParams.setMargins(dp(activity, 2), dp(activity, landscape ? 8 : 10), dp(activity, 2), 0);
        card.addView(footer, footerParams);

        TextView footerHint = new TextView(activity);
        footerHint.setText(str("morphe_video_bookmarks_hud_footer"));
        footerHint.setTextColor(COLOR_TEXT_MUTED);
        footerHint.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11);
        footerHint.setSingleLine(true);
        footerHint.setEllipsize(TextUtils.TruncateAt.END);
        footer.addView(footerHint, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        TextView clearAllBtn = new TextView(activity);
        clearAllBtn.setText(str("morphe_video_bookmarks_hud_clear_all"));
        clearAllBtn.setTextColor(COLOR_DANGER_TEXT);
        clearAllBtn.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f);
        clearAllBtn.setTypeface(Typeface.DEFAULT_BOLD);
        clearAllBtn.setPadding(dp(activity, 10), dp(activity, 4), dp(activity, 10), dp(activity, 4));
        clearAllBtn.setBackground(createRipple(
                createSolidRect(Color.TRANSPARENT, dp(activity, 99), 0, 0),
                dp(activity, 99),
                COLOR_DANGER_RIPPLE
        ));
        footer.addView(clearAllBtn);

        Runnable[] renderRef = new Runnable[1];
        renderRef[0] = () -> {
            VideoBookmarkTimeline timeline = loadTimeline(activity, videoId);
            long videoLengthMs = VideoInformation.getVideoLength();

            countBadge.setText(str(
                    "morphe_video_bookmarks_hud_count",
                    timeline.size(),
                    VideoBookmarkTimeline.MAX_BOOKMARKS
            ));
            if (timeline.isFull()) {
                countBadge.setTextColor(COLOR_WARN_TEXT);
                countBadge.setBackground(createSolidRect(COLOR_WARN_BG, dp(activity, 99), 0, 0));
            } else {
                countBadge.setTextColor(COLOR_TEXT_SECONDARY);
                countBadge.setBackground(createSolidRect(COLOR_PILL_BG, dp(activity, 99), 0, 0));
            }

            listContainer.removeAllViews();
            List<Long> sorted = timeline.sortedValues();
            long nextEvict = timeline.nextEvictSecond();

            if (sorted.isEmpty()) {
                footer.setVisibility(View.GONE);
                listContainer.addView(buildEmptyState(activity));
            } else {
                footer.setVisibility(View.VISIBLE);
                for (int i = 0; i < sorted.size(); i++) {
                    long sec = sorted.get(i);
                    boolean isOldestFull = (nextEvict >= 0L && sec == nextEvict);
                    View itemCard = buildBookmarkRow(
                            activity,
                            videoId,
                            sec,
                            videoLengthMs,
                            isOldestFull,
                            dialog,
                            renderRef[0]
                    );
                    LinearLayout.LayoutParams itemParams = new LinearLayout.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                    if (i > 0) {
                        itemParams.topMargin = dp(activity, landscape ? 6 : 8);
                    }
                    listContainer.addView(itemCard, itemParams);
                }
            }
        };

        saveNowBtn.setOnClickListener(v -> {
            v.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK);
            String currentId = VideoInformation.getVideoId();
            long currentMs = VideoInformation.getVideoTime();
            if (!videoId.equals(currentId)) {
                showMiniPill(activity, str("morphe_video_bookmarks_video_changed"), PillTone.MUTED);
                dialog.dismiss();
                return;
            }
            if (currentMs < 0L) {
                showMiniPill(activity, str("morphe_video_bookmarks_no_video"), PillTone.MUTED);
                return;
            }
            VideoBookmarkTimeline timeline = loadTimeline(activity, videoId);
            VideoBookmarkTimeline.SaveResult result = timeline.addMilliseconds(currentMs);
            if (result.duplicate) {
                showMiniPill(
                        activity,
                        str(
                                "morphe_video_bookmarks_already_saved",
                                VideoBookmarkTimeline.formatTime(result.second),
                                result.count,
                                VideoBookmarkTimeline.MAX_BOOKMARKS
                        ),
                        PillTone.MUTED
                );
                return;
            }
            if (result.saved && persistTimeline(activity, videoId, timeline)) {
                renderRef[0].run();
                String formatted = VideoBookmarkTimeline.formatTime(result.second);
                if (result.hasEvicted()) {
                    showMiniPill(
                            activity,
                            str(
                                    "morphe_video_bookmarks_saved_replaced",
                                    formatted,
                                    VideoBookmarkTimeline.formatTime(result.evictedSecond)
                            ),
                            PillTone.AMBER
                    );
                } else {
                    showMiniPill(
                            activity,
                            str(
                                    "morphe_video_bookmarks_saved",
                                    formatted,
                                    result.count,
                                    VideoBookmarkTimeline.MAX_BOOKMARKS
                            ),
                            PillTone.ACCENT
                    );
                }
            }
        });

        clearAllBtn.setOnClickListener(v -> {
            v.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK);
            VideoBookmarkTimeline timeline = loadTimeline(activity, videoId);
            timeline.clear();
            if (persistTimeline(activity, videoId, timeline)) {
                renderRef[0].run();
                showMiniPill(activity, str("morphe_video_bookmarks_cleared"), PillTone.MUTED);
            }
        });

        renderRef[0].run();
        return new HudContentHolder(card);
    }

    private static View buildBookmarkRow(
            Activity activity,
            String videoId,
            long second,
            long videoLengthMs,
            boolean isOldestFull,
            Dialog dialog,
            Runnable onMutated
    ) {
        boolean landscape = activity.getResources().getConfiguration().orientation
                == Configuration.ORIENTATION_LANDSCAPE;
        String formatted = VideoBookmarkTimeline.formatTime(second);
        int permille = VideoBookmarkTimeline.progressPermille(second, videoLengthMs);

        LinearLayout row = new LinearLayout(activity);
        row.setOrientation(LinearLayout.VERTICAL);
        row.setPadding(
                dp(activity, 12),
                dp(activity, landscape ? 8 : 10),
                dp(activity, 8),
                dp(activity, landscape ? 8 : 10)
        );
        row.setBackground(createRipple(
                createSolidRect(
                        COLOR_CARD_BG,
                        dp(activity, 14),
                        dp(activity, 1),
                        isOldestFull ? 0x45FF9F1C : COLOR_CARD_BORDER
                ),
                dp(activity, 14),
                COLOR_CARD_RIPPLE
        ));

        LinearLayout topRow = new LinearLayout(activity);
        topRow.setOrientation(LinearLayout.HORIZONTAL);
        topRow.setGravity(Gravity.CENTER_VERTICAL);
        row.addView(topRow, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        // Glowing accent dot
        View dot = new View(activity);
        dot.setBackground(createSolidRect(
                isOldestFull ? COLOR_WARN_TEXT : COLOR_ACCENT_START,
                dp(activity, 99),
                0,
                0
        ));
        LinearLayout.LayoutParams dotParams = new LinearLayout.LayoutParams(dp(activity, 8), dp(activity, 8));
        dotParams.setMarginEnd(dp(activity, 10));
        topRow.addView(dot, dotParams);

        // Timestamp text
        TextView timeView = new TextView(activity);
        timeView.setText(formatted);
        timeView.setTextColor(COLOR_TEXT_PRIMARY);
        timeView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 17);
        timeView.setTypeface(Typeface.DEFAULT_BOLD);
        timeView.setFontFeatureSettings("tnum");
        topRow.addView(timeView);

        // Percentage chip if video duration is known
        if (permille >= 0) {
            int pct = Math.round(permille / 10f);
            TextView pctView = new TextView(activity);
            pctView.setText(String.format(Locale.ROOT, "%d%%", pct));
            pctView.setTextColor(COLOR_TEXT_MUTED);
            pctView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11);
            pctView.setFontFeatureSettings("tnum");
            LinearLayout.LayoutParams pctParams = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            pctParams.setMarginStart(dp(activity, 8));
            topRow.addView(pctView, pctParams);
        }

        // Flexible spacer
        topRow.addView(new View(activity), new LinearLayout.LayoutParams(0, 1, 1f));

        // Status tag ("Oldest • auto-replace" when full 4/4, or subtle "Tap to jump")
        TextView tagView = new TextView(activity);
        if (isOldestFull) {
            tagView.setText(str("morphe_video_bookmarks_hud_full_tag"));
            tagView.setTextColor(COLOR_WARN_TEXT);
            tagView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 10);
            tagView.setTypeface(Typeface.DEFAULT_BOLD);
            tagView.setPadding(dp(activity, 7), dp(activity, 3), dp(activity, 7), dp(activity, 3));
            tagView.setBackground(createSolidRect(COLOR_WARN_BG, dp(activity, 99), 0, 0));
        } else {
            tagView.setText(str("morphe_video_bookmarks_hud_tap_to_seek"));
            tagView.setTextColor(COLOR_TEXT_MUTED);
            tagView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11);
        }
        LinearLayout.LayoutParams tagParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        tagParams.setMarginEnd(dp(activity, 6));
        topRow.addView(tagView, tagParams);

        // Delete button
        ImageView deleteBtn = new ImageView(activity);
        deleteBtn.setScaleType(ImageView.ScaleType.CENTER_INSIDE);
        deleteBtn.setPadding(dp(activity, 8), dp(activity, 8), dp(activity, 8), dp(activity, 8));
        deleteBtn.setImageDrawable(new TrashGlyphDrawable(COLOR_TEXT_SECONDARY));
        deleteBtn.setBackground(createRipple(
                createSolidRect(0x14FFFFFF, dp(activity, 10), 0, 0),
                dp(activity, 10),
                COLOR_DANGER_RIPPLE
        ));
        deleteBtn.setOnClickListener(v -> {
            v.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK);
            VideoBookmarkTimeline timeline = loadTimeline(activity, videoId);
            if (timeline.remove(second) && persistTimeline(activity, videoId, timeline)) {
                onMutated.run();
                showMiniPill(activity, str("morphe_video_bookmarks_deleted", formatted), PillTone.MUTED);
            }
        });
        topRow.addView(deleteBtn, new LinearLayout.LayoutParams(dp(activity, 34), dp(activity, 34)));

        // Slim visual timeline progress track
        if (permille >= 0) {
            LinearLayout track = new LinearLayout(activity);
            track.setOrientation(LinearLayout.HORIZONTAL);
            track.setBackground(createSolidRect(COLOR_TRACK_BG, dp(activity, 99), 0, 0));
            LinearLayout.LayoutParams trackParams = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, dp(activity, 3));
            trackParams.setMargins(0, dp(activity, 7), dp(activity, 4), 0);

            int fillWeight = Math.max(20, permille);
            int restWeight = Math.max(0, 1000 - fillWeight);
            View fill = new View(activity);
            fill.setBackground(createGradientRect(
                    isOldestFull ? COLOR_WARN_TEXT : COLOR_ACCENT_START,
                    COLOR_ACCENT_END,
                    dp(activity, 99),
                    0,
                    0
            ));
            track.addView(fill, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, fillWeight));
            if (restWeight > 0) {
                track.addView(new View(activity), new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, restWeight));
            }
            row.addView(track, trackParams);
        }

        row.setOnClickListener(v -> {
            v.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK);
            if (!videoId.equals(VideoInformation.getVideoId())) {
                showMiniPill(activity, str("morphe_video_bookmarks_video_changed"), PillTone.MUTED);
                dialog.dismiss();
                return;
            }
            if (VideoInformation.seekTo(second * 1000L)) {
                dialog.dismiss();
                showMiniPill(activity, str("morphe_video_bookmarks_seeked", formatted), PillTone.ACCENT);
            } else {
                showMiniPill(activity, str("morphe_video_bookmarks_seek_failed"), PillTone.MUTED);
            }
        });

        return row;
    }

    private static View buildEmptyState(Activity activity) {
        LinearLayout empty = new LinearLayout(activity);
        empty.setOrientation(LinearLayout.VERTICAL);
        empty.setGravity(Gravity.CENTER_HORIZONTAL);
        empty.setPadding(dp(activity, 16), dp(activity, 20), dp(activity, 16), dp(activity, 20));
        empty.setBackground(createSolidRect(0x10FFFFFF, dp(activity, 14), dp(activity, 1), 0x1AFFFFFF));

        ImageView icon = new ImageView(activity);
        icon.setImageDrawable(new BookmarkGlyphDrawable(COLOR_TEXT_MUTED, false));
        LinearLayout.LayoutParams iconParams = new LinearLayout.LayoutParams(dp(activity, 28), dp(activity, 28));
        iconParams.bottomMargin = dp(activity, 8);
        empty.addView(icon, iconParams);

        TextView title = new TextView(activity);
        title.setText(str("morphe_video_bookmarks_hud_empty_title"));
        title.setTextColor(COLOR_TEXT_PRIMARY);
        title.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        empty.addView(title);

        TextView hint = new TextView(activity);
        hint.setText(str("morphe_video_bookmarks_hud_empty_hint"));
        hint.setTextColor(COLOR_TEXT_MUTED);
        hint.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        hint.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams hintParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        hintParams.topMargin = dp(activity, 4);
        empty.addView(hint, hintParams);

        return empty;
    }

    private enum PillTone {
        ACCENT,
        AMBER,
        MUTED
    }

    /**
     * Shows a non-intrusive floating frosted pill HUD near the top of the player.
     * Falls back to Morphe's snackbar if no attached Activity window is available.
     */
    private static void showMiniPill(Context context, String message, PillTone tone) {
        MAIN_HANDLER.post(() -> {
            try {
                Activity activity = findActivity(context);
                if (activity == null || activity.isFinishing() || activity.isDestroyed()) {
                    Utils.showSnackbarShort(message);
                    return;
                }
                Window window = activity.getWindow();
                View decor = window != null ? window.getDecorView() : null;
                if (decor == null || decor.getWindowToken() == null) {
                    Utils.showSnackbarShort(message);
                    return;
                }

                dismissActivePill();

                LinearLayout pill = new LinearLayout(activity);
                pill.setOrientation(LinearLayout.HORIZONTAL);
                pill.setGravity(Gravity.CENTER_VERTICAL);
                pill.setPadding(dp(activity, 14), dp(activity, 9), dp(activity, 16), dp(activity, 9));

                int accentColor = switch (tone) {
                    case ACCENT -> COLOR_ACCENT_START;
                    case AMBER -> COLOR_WARN_TEXT;
                    case MUTED -> COLOR_TEXT_SECONDARY;
                };
                int borderColor = switch (tone) {
                    case ACCENT -> 0x55FF3B5C;
                    case AMBER -> 0x66FF9F1C;
                    case MUTED -> 0x33FFFFFF;
                };

                pill.setBackground(createGradientRect(
                        0xF0181A24,
                        0xF5101219,
                        dp(activity, 99),
                        dp(activity, 1),
                        borderColor
                ));
                pill.setElevation(dp(activity, 12));

                ImageView icon = new ImageView(activity);
                icon.setImageDrawable(new BookmarkGlyphDrawable(accentColor, true));
                LinearLayout.LayoutParams iconParams = new LinearLayout.LayoutParams(dp(activity, 15), dp(activity, 15));
                iconParams.setMarginEnd(dp(activity, 8));
                pill.addView(icon, iconParams);

                TextView text = new TextView(activity);
                text.setText(message);
                text.setTextColor(COLOR_TEXT_PRIMARY);
                text.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
                text.setTypeface(Typeface.DEFAULT_BOLD);
                text.setFontFeatureSettings("tnum");
                text.setSingleLine(true);
                text.setEllipsize(TextUtils.TruncateAt.END);
                pill.addView(text);

                PopupWindow popup = new PopupWindow(
                        pill,
                        ViewGroup.LayoutParams.WRAP_CONTENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT,
                        false
                );
                popup.setTouchable(false);
                popup.setFocusable(false);
                popup.setClippingEnabled(true);
                popup.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));

                boolean landscape = activity.getResources().getConfiguration().orientation
                        == Configuration.ORIENTATION_LANDSCAPE;
                int topOffset = dp(activity, landscape ? 20 : 54);

                pill.setAlpha(0f);
                pill.setTranslationY(-dp(activity, 10));
                popup.showAtLocation(decor, Gravity.TOP | Gravity.CENTER_HORIZONTAL, 0, topOffset);
                pill.animate()
                        .alpha(1f)
                        .translationY(0f)
                        .setDuration(180L)
                        .setInterpolator(new DecelerateInterpolator())
                        .start();

                activePillRef = new WeakReference<>(popup);
                pendingPillDismiss = () -> {
                    try {
                        if (popup.isShowing()) {
                            pill.animate()
                                    .alpha(0f)
                                    .translationY(-dp(activity, 8))
                                    .setDuration(160L)
                                    .withEndAction(() -> safeDismiss(popup))
                                    .start();
                        }
                    } catch (Exception ignored) {
                        safeDismiss(popup);
                    }
                };
                MAIN_HANDLER.postDelayed(pendingPillDismiss, PILL_DURATION_MS);
            } catch (Exception ex) {
                Logger.printException(() -> "showMiniPill failure", ex);
                Utils.showSnackbarShort(message);
            }
        });
    }

    private static void dismissActiveDialog() {
        Dialog existing = activeDialogRef.get();
        if (existing != null) {
            try {
                if (existing.isShowing()) {
                    existing.dismiss();
                }
            } catch (Exception ignored) {
                // Ignore detached window cleanup errors.
            }
            activeDialogRef.clear();
        }
    }

    private static void dismissActivePill() {
        if (pendingPillDismiss != null) {
            MAIN_HANDLER.removeCallbacks(pendingPillDismiss);
            pendingPillDismiss = null;
        }
        PopupWindow existing = activePillRef.get();
        if (existing != null) {
            safeDismiss(existing);
            activePillRef.clear();
        }
    }

    private static void safeDismiss(PopupWindow popup) {
        try {
            if (popup.isShowing()) {
                popup.dismiss();
            }
        } catch (Exception ignored) {
            // Ignore detached window cleanup errors.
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

    private static GradientDrawable createSolidRect(int fillColor, int radiusPx, int strokeWidthPx, int strokeColor) {
        GradientDrawable drawable = new GradientDrawable();
        drawable.setShape(GradientDrawable.RECTANGLE);
        drawable.setCornerRadius(radiusPx);
        drawable.setColor(fillColor);
        if (strokeWidthPx > 0) {
            drawable.setStroke(strokeWidthPx, strokeColor);
        }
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

    private static Drawable createRipple(Drawable content, int radiusPx, int rippleColor) {
        GradientDrawable mask = createSolidRect(Color.WHITE, radiusPx, 0, 0);
        return new RippleDrawable(ColorStateList.valueOf(rippleColor), content, mask);
    }

    /** Crisp custom-drawn bookmark ribbon glyph. */
    private static final class BookmarkGlyphDrawable extends Drawable {
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final boolean filled;

        BookmarkGlyphDrawable(int color, boolean filled) {
            this.filled = filled;
            paint.setColor(color);
            paint.setStyle(filled ? Paint.Style.FILL : Paint.Style.STROKE);
            paint.setStrokeCap(Paint.Cap.ROUND);
            paint.setStrokeJoin(Paint.Join.ROUND);
        }

        @Override
        public void draw(@NonNull Canvas canvas) {
            Rect b = getBounds();
            float w = b.width();
            float h = b.height();
            if (w <= 0f || h <= 0f) return;

            if (!filled) {
                paint.setStrokeWidth(Math.max(1.5f, w * 0.1f));
            }
            float left = b.left + w * 0.22f;
            float right = b.left + w * 0.78f;
            float top = b.top + h * 0.12f;
            float bottom = b.top + h * 0.88f;
            float notchY = b.top + h * 0.70f;
            float midX = (left + right) * 0.5f;

            Path path = new Path();
            path.moveTo(left, top);
            path.lineTo(right, top);
            path.lineTo(right, bottom);
            path.lineTo(midX, notchY);
            path.lineTo(left, bottom);
            path.close();
            canvas.drawPath(path, paint);
        }

        @Override
        public void setAlpha(int alpha) {
            paint.setAlpha(alpha);
        }

        @Override
        public void setColorFilter(@Nullable ColorFilter colorFilter) {
            paint.setColorFilter(colorFilter);
        }

        @Override
        @SuppressWarnings("deprecation")
        public int getOpacity() {
            return PixelFormat.TRANSLUCENT;
        }
    }

    /** Crisp custom-drawn trash can icon for individual bookmark removal. */
    private static final class TrashGlyphDrawable extends Drawable {
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);

        TrashGlyphDrawable(int color) {
            paint.setColor(color);
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeCap(Paint.Cap.ROUND);
            paint.setStrokeJoin(Paint.Join.ROUND);
        }

        @Override
        public void draw(@NonNull Canvas canvas) {
            Rect b = getBounds();
            float w = b.width();
            float h = b.height();
            if (w <= 0f || h <= 0f) return;

            paint.setStrokeWidth(Math.max(1.4f, w * 0.095f));
            float l = b.left;
            float t = b.top;

            // Top lid bar + handle
            canvas.drawLine(l + w * 0.16f, t + h * 0.26f, l + w * 0.84f, t + h * 0.26f, paint);
            Path handle = new Path();
            handle.moveTo(l + w * 0.36f, t + h * 0.26f);
            handle.lineTo(l + w * 0.40f, t + h * 0.14f);
            handle.lineTo(l + w * 0.60f, t + h * 0.14f);
            handle.lineTo(l + w * 0.64f, t + h * 0.26f);
            canvas.drawPath(handle, paint);

            // Bin body
            Path body = new Path();
            body.moveTo(l + w * 0.24f, t + h * 0.28f);
            body.lineTo(l + w * 0.29f, t + h * 0.86f);
            body.lineTo(l + w * 0.71f, t + h * 0.86f);
            body.lineTo(l + w * 0.76f, t + h * 0.28f);
            canvas.drawPath(body, paint);

            // Inner vertical lines
            canvas.drawLine(l + w * 0.42f, t + h * 0.42f, l + w * 0.43f, t + h * 0.72f, paint);
            canvas.drawLine(l + w * 0.58f, t + h * 0.42f, l + w * 0.57f, t + h * 0.72f, paint);
        }

        @Override
        public void setAlpha(int alpha) {
            paint.setAlpha(alpha);
        }

        @Override
        public void setColorFilter(@Nullable ColorFilter colorFilter) {
            paint.setColorFilter(colorFilter);
        }

        @Override
        @SuppressWarnings("deprecation")
        public int getOpacity() {
            return PixelFormat.TRANSLUCENT;
        }
    }

    /** Crisp custom-drawn close X icon. */
    private static final class CloseGlyphDrawable extends Drawable {
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);

        CloseGlyphDrawable(int color) {
            paint.setColor(color);
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeCap(Paint.Cap.ROUND);
        }

        @Override
        public void draw(@NonNull Canvas canvas) {
            Rect b = getBounds();
            float w = b.width();
            float h = b.height();
            if (w <= 0f || h <= 0f) return;

            paint.setStrokeWidth(Math.max(1.5f, w * 0.11f));
            float insetX = w * 0.22f;
            float insetY = h * 0.22f;
            canvas.drawLine(b.left + insetX, b.top + insetY, b.right - insetX, b.bottom - insetY, paint);
            canvas.drawLine(b.right - insetX, b.top + insetY, b.left + insetX, b.bottom - insetY, paint);
        }

        @Override
        public void setAlpha(int alpha) {
            paint.setAlpha(alpha);
        }

        @Override
        public void setColorFilter(@Nullable ColorFilter colorFilter) {
            paint.setColorFilter(colorFilter);
        }

        @Override
        @SuppressWarnings("deprecation")
        public int getOpacity() {
            return PixelFormat.TRANSLUCENT;
        }
    }
}
