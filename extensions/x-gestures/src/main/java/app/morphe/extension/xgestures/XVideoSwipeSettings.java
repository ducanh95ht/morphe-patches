/*
 * Copyright 2026 ducanh95ht.
 * Based on Morphe Patches (https://github.com/MorpheApp/morphe-patches).
 *
 * See the included NOTICE file for GPLv3 Section 7 terms.
 */

package app.morphe.extension.xgestures;

import android.app.Activity;
import android.app.Dialog;
import android.content.Context;
import android.content.ContextWrapper;
import android.content.SharedPreferences;
import android.content.res.ColorStateList;
import android.content.res.Configuration;
import android.graphics.Color;
import android.graphics.PorterDuff;
import android.graphics.PorterDuffColorFilter;
import android.graphics.Typeface;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.util.DisplayMetrics;
import android.util.Log;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowManager;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.Switch;
import android.widget.TextView;

import androidx.annotation.Nullable;

import java.lang.reflect.Method;
import java.util.Locale;

/**
 * Persistent settings and in-app X Settings dialog for horizontal video swipe-to-seek.
 */
@SuppressWarnings("unused")
public final class XVideoSwipeSettings {

    private static final String TAG = "XVideoSwipeSettings";
    private static final String PREFS_NAME = "x_video_swipe_prefs_v1";

    public static final String PREF_ENTRY_KEY = "x_video_swipe_settings";

    private static final String KEY_ENABLED = "enabled";
    private static final String KEY_SECONDS_PER_CM = "seconds_per_cm";
    private static final String KEY_TOP_ZONE_PERCENT = "top_zone_percent";
    private static final String KEY_INVERT_DIRECTION = "invert_direction";
    private static final String KEY_REVEAL_CONTROLS = "reveal_native_controls";
    private static final String KEY_HAPTIC_FEEDBACK = "haptic_feedback";

    public static final int MIN_SECONDS_PER_CM = 2;
    public static final int MAX_SECONDS_PER_CM = 40;
    public static final int DEFAULT_SECONDS_PER_CM = 10;

    public static final int MIN_TOP_ZONE_PERCENT = 10;
    public static final int MAX_TOP_ZONE_PERCENT = 60;
    public static final int DEFAULT_TOP_ZONE_PERCENT = 33;

    private XVideoSwipeSettings() {
    }

    private static SharedPreferences prefs(Context context) {
        return context.getApplicationContext().getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
    }

    public static boolean isEnabled(Context context) {
        return prefs(context).getBoolean(KEY_ENABLED, true);
    }

    public static int getSecondsPerCm(Context context) {
        int value = prefs(context).getInt(KEY_SECONDS_PER_CM, DEFAULT_SECONDS_PER_CM);
        return Math.max(MIN_SECONDS_PER_CM, Math.min(MAX_SECONDS_PER_CM, value));
    }

    public static int getTopZonePercent(Context context) {
        int value = prefs(context).getInt(KEY_TOP_ZONE_PERCENT, DEFAULT_TOP_ZONE_PERCENT);
        return Math.max(MIN_TOP_ZONE_PERCENT, Math.min(MAX_TOP_ZONE_PERCENT, value));
    }

    public static boolean isInvertDirection(Context context) {
        return prefs(context).getBoolean(KEY_INVERT_DIRECTION, false);
    }

    public static boolean isRevealControls(Context context) {
        return prefs(context).getBoolean(KEY_REVEAL_CONTROLS, true);
    }

    public static boolean isHapticFeedback(Context context) {
        return prefs(context).getBoolean(KEY_HAPTIC_FEEDBACK, true);
    }

    private static boolean isVietnamese(Context context) {
        android.os.LocaleList locales = context.getResources().getConfiguration().getLocales();
        Locale locale = (locales != null && !locales.isEmpty()) ? locales.get(0) : Locale.getDefault();
        if (locale == null) {
            locale = Locale.getDefault();
        }
        return "vi".equalsIgnoreCase(locale.getLanguage());
    }

    /** Injection point for SettingsRootCompatFragment row title. */
    public static String getEntryTitle(Context context) {
        return isVietnamese(context) ? "Vuốt tua video" : "Video swipe to seek";
    }

    /** Injection point for SettingsRootCompatFragment row summary. */
    public static String getEntrySummary(Context context) {
        boolean vi = isVietnamese(context);
        if (!isEnabled(context)) {
            return vi ? "Đang tắt" : "Disabled";
        }
        int sec = getSecondsPerCm(context);
        int topPct = getTopZonePercent(context);
        if (vi) {
            return String.format(Locale.ROOT, "%d giây/cm • Vùng gốc %d%% trên", sec, topPct);
        }
        return String.format(Locale.ROOT, "%d s/cm • Top %d%% native swipe", sec, topPct);
    }

    /**
     * Injection point when the user taps the Video swipe to seek row inside X Settings.
     */
    public static void openSettingsDialog(
            @Nullable Context context,
            @Nullable Object preference,
            @Nullable String setSummaryMethodName
    ) {
        if (context == null) {
            return;
        }
        try {
            Activity activity = findActivity(context);
            if (activity == null || activity.isFinishing() || activity.isDestroyed()) {
                return;
            }

            boolean vi = isVietnamese(activity);
            boolean dark = isNightMode(activity);

            int cardBg = dark ? 0xFF16181C : 0xFFFFFFFF;
            int cardBorder = dark ? 0x26FFFFFF : 0x1F000000;
            int sectionBg = dark ? 0xFF1F2229 : 0xFFF3F5F8;
            int textPrimary = dark ? 0xFFF2F4F8 : 0xFF0F1419;
            int textSecondary = dark ? 0xFF8B98A5 : 0xFF536471;
            int accent = 0xFF1D9BF0;
            int ripple = dark ? 0x26FFFFFF : 0x1A000000;

            Dialog dialog = new Dialog(activity);
            dialog.requestWindowFeature(Window.FEATURE_NO_TITLE);
            dialog.setCancelable(true);
            dialog.setCanceledOnTouchOutside(true);

            LinearLayout root = new LinearLayout(activity);
            root.setOrientation(LinearLayout.VERTICAL);
            root.setPadding(dp(activity, 18), dp(activity, 18), dp(activity, 18), dp(activity, 14));
            root.setBackground(createRect(cardBg, dp(activity, 20), dp(activity, 1), cardBorder));

            TextView title = new TextView(activity);
            title.setText(vi ? "Cài đặt vuốt tua video" : "Video swipe to seek");
            title.setTextColor(textPrimary);
            title.setTextSize(TypedValue.COMPLEX_UNIT_SP, 18);
            title.setTypeface(Typeface.DEFAULT_BOLD);
            root.addView(title);

            TextView subtitle = new TextView(activity);
            subtitle.setText(vi
                    ? "Vuốt ngang ở vùng dưới để kéo thanh tiến trình gốc của X; thả tay mới tua."
                    : "Swipe horizontally in the lower area to scrub X's native seekbar; commits on release.");
            subtitle.setTextColor(textSecondary);
            subtitle.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f);
            LinearLayout.LayoutParams subParams = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            subParams.topMargin = dp(activity, 4);
            subParams.bottomMargin = dp(activity, 14);
            root.addView(subtitle, subParams);

            ScrollView scroll = new ScrollView(activity);
            scroll.setVerticalScrollBarEnabled(false);
            LinearLayout content = new LinearLayout(activity);
            content.setOrientation(LinearLayout.VERTICAL);
            scroll.addView(content, new ViewGroup.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
            LinearLayout.LayoutParams scrollParams = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            scrollParams.weight = 1f;
            root.addView(scroll, scrollParams);

            Runnable refreshPrefSummary = () -> updatePreferenceSummary(activity, preference, setSummaryMethodName);

            // 1. Enable master switch
            Switch enableSwitch = addSwitchRow(
                    activity, content, sectionBg, textPrimary, textSecondary, accent,
                    vi ? "Bật vuốt tua video" : "Enable video swipe to seek",
                    null,
                    isEnabled(activity),
                    checked -> {
                        prefs(activity).edit().putBoolean(KEY_ENABLED, checked).apply();
                        refreshPrefSummary.run();
                    }
            );

            // 2. Swipe sensitivity / distance slider (2..40 seconds/cm)
            SliderControl speedSlider = addSliderCard(
                    activity, content, sectionBg, textPrimary, textSecondary, accent, ripple,
                    vi ? "Quãng trình vuốt (độ nhạy)" : "Swipe sensitivity",
                    vi ? "Số nhỏ = tua mịn/ngắn hơn • Số lớn = tua nhanh/dài hơn"
                            : "Lower = finer seek • Higher = faster seek",
                    MIN_SECONDS_PER_CM,
                    MAX_SECONDS_PER_CM,
                    getSecondsPerCm(activity),
                    val -> vi
                            ? String.format(Locale.ROOT, "%d giây / cm", val)
                            : String.format(Locale.ROOT, "%d s / cm", val),
                    val -> {
                        prefs(activity).edit().putInt(KEY_SECONDS_PER_CM, val).apply();
                        refreshPrefSummary.run();
                    }
            );

            // 3. Top native gesture zone slider (10..60%)
            SliderControl topZoneSlider = addSliderCard(
                    activity, content, sectionBg, textPrimary, textSecondary, accent, ripple,
                    vi ? "Vùng vuốt gốc phía trên" : "Top native gesture zone",
                    vi ? "Vùng trên giữ vuốt thoát/chuyển của X • Vùng dưới vuốt tua"
                            : "Top keeps X native swipe • Bottom seeks video",
                    MIN_TOP_ZONE_PERCENT,
                    MAX_TOP_ZONE_PERCENT,
                    getTopZonePercent(activity),
                    val -> vi
                            ? String.format(Locale.ROOT, "%d%% trên • %d%% dưới", val, 100 - val)
                            : String.format(Locale.ROOT, "Top %d%% • Bottom %d%%", val, 100 - val),
                    val -> {
                        prefs(activity).edit().putInt(KEY_TOP_ZONE_PERCENT, val).apply();
                        refreshPrefSummary.run();
                    }
            );

            // 4. Invert direction
            Switch invertSwitch = addSwitchRow(
                    activity, content, sectionBg, textPrimary, textSecondary, accent,
                    vi ? "Đảo chiều vuốt" : "Invert swipe direction",
                    vi ? "Vuốt sang phải để tua lùi, sang trái để tua tới"
                            : "Swipe right to rewind, left to fast-forward",
                    isInvertDirection(activity),
                    checked -> prefs(activity).edit().putBoolean(KEY_INVERT_DIRECTION, checked).apply()
            );

            // 5. Auto-reveal native scrubber while swiping
            Switch revealSwitch = addSwitchRow(
                    activity, content, sectionBg, textPrimary, textSecondary, accent,
                    vi ? "Tự hiện thanh tiến trình gốc" : "Show native scrubber while swiping",
                    vi ? "Tự mở thanh tiến trình & thời gian gốc khi đang ẩn"
                            : "Temporarily reveals hidden native seekbar and timestamp during swipe",
                    isRevealControls(activity),
                    checked -> prefs(activity).edit().putBoolean(KEY_REVEAL_CONTROLS, checked).apply()
            );

            // 6. Haptic feedback
            Switch hapticSwitch = addSwitchRow(
                    activity, content, sectionBg, textPrimary, textSecondary, accent,
                    vi ? "Rung phản hồi nhẹ" : "Haptic feedback",
                    null,
                    isHapticFeedback(activity),
                    checked -> prefs(activity).edit().putBoolean(KEY_HAPTIC_FEEDBACK, checked).apply()
            );

            // Bottom buttons: Reset + Close
            LinearLayout buttons = new LinearLayout(activity);
            buttons.setOrientation(LinearLayout.HORIZONTAL);
            buttons.setGravity(Gravity.END | Gravity.CENTER_VERTICAL);
            LinearLayout.LayoutParams btnRowParams = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            btnRowParams.topMargin = dp(activity, 14);
            root.addView(buttons, btnRowParams);

            TextView resetBtn = new TextView(activity);
            resetBtn.setText(vi ? "Mặc định" : "Reset");
            resetBtn.setTextColor(textSecondary);
            resetBtn.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f);
            resetBtn.setTypeface(Typeface.DEFAULT_BOLD);
            resetBtn.setPadding(dp(activity, 14), dp(activity, 9), dp(activity, 14), dp(activity, 9));
            resetBtn.setBackground(createRipple(Color.TRANSPARENT, dp(activity, 99), ripple));
            resetBtn.setOnClickListener(v -> {
                prefs(activity).edit()
                        .putBoolean(KEY_ENABLED, true)
                        .putInt(KEY_SECONDS_PER_CM, DEFAULT_SECONDS_PER_CM)
                        .putInt(KEY_TOP_ZONE_PERCENT, DEFAULT_TOP_ZONE_PERCENT)
                        .putBoolean(KEY_INVERT_DIRECTION, false)
                        .putBoolean(KEY_REVEAL_CONTROLS, true)
                        .putBoolean(KEY_HAPTIC_FEEDBACK, true)
                        .apply();
                enableSwitch.setChecked(true);
                speedSlider.setValue(DEFAULT_SECONDS_PER_CM);
                topZoneSlider.setValue(DEFAULT_TOP_ZONE_PERCENT);
                invertSwitch.setChecked(false);
                revealSwitch.setChecked(true);
                hapticSwitch.setChecked(true);
                refreshPrefSummary.run();
            });
            LinearLayout.LayoutParams resetParams = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            resetParams.setMarginEnd(dp(activity, 8));
            buttons.addView(resetBtn, resetParams);

            TextView closeBtn = new TextView(activity);
            closeBtn.setText(vi ? "Xong" : "Done");
            closeBtn.setTextColor(Color.WHITE);
            closeBtn.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f);
            closeBtn.setTypeface(Typeface.DEFAULT_BOLD);
            closeBtn.setPadding(dp(activity, 20), dp(activity, 9), dp(activity, 20), dp(activity, 9));
            closeBtn.setBackground(createRipple(accent, dp(activity, 99), 0x33FFFFFF));
            closeBtn.setOnClickListener(v -> dialog.dismiss());
            buttons.addView(closeBtn);

            dialog.setOnDismissListener(d -> refreshPrefSummary.run());
            dialog.setContentView(root);

            Window window = dialog.getWindow();
            if (window != null) {
                window.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
                DisplayMetrics dm = activity.getResources().getDisplayMetrics();
                WindowManager.LayoutParams lp = window.getAttributes();
                lp.width = Math.min((int) (dm.widthPixels * 0.92f), dp(activity, 410));
                lp.height = WindowManager.LayoutParams.WRAP_CONTENT;
                lp.gravity = Gravity.CENTER;
                window.setAttributes(lp);
            }

            dialog.show();
        } catch (Exception ex) {
            Log.e(TAG, "openSettingsDialog failure", ex);
        }
    }

    private interface BooleanConsumer {
        void accept(boolean value);
    }

    private interface IntConsumer {
        void accept(int value);
    }

    private interface IntFormatter {
        String format(int value);
    }

    private static final class SliderControl {
        final SeekBar seekBar;
        final TextView valueLabel;
        final int min;
        final IntFormatter formatter;

        SliderControl(SeekBar seekBar, TextView valueLabel, int min, IntFormatter formatter) {
            this.seekBar = seekBar;
            this.valueLabel = valueLabel;
            this.min = min;
            this.formatter = formatter;
        }

        void setValue(int value) {
            seekBar.setProgress(value - min);
            valueLabel.setText(formatter.format(value));
        }
    }

    private static Switch addSwitchRow(
            Context context,
            LinearLayout parent,
            int cardBg,
            int textPrimary,
            int textSecondary,
            int accent,
            String titleText,
            @Nullable String subtitleText,
            boolean initialValue,
            BooleanConsumer onChange
    ) {
        LinearLayout box = new LinearLayout(context);
        box.setOrientation(LinearLayout.HORIZONTAL);
        box.setGravity(Gravity.CENTER_VERTICAL);
        box.setPadding(dp(context, 14), dp(context, 11), dp(context, 12), dp(context, 11));
        box.setBackground(createRect(cardBg, dp(context, 14), 0, 0));

        LinearLayout textCol = new LinearLayout(context);
        textCol.setOrientation(LinearLayout.VERTICAL);
        box.addView(textCol, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        TextView titleView = new TextView(context);
        titleView.setText(titleText);
        titleView.setTextColor(textPrimary);
        titleView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14.5f);
        titleView.setTypeface(Typeface.DEFAULT_BOLD);
        textCol.addView(titleView);

        if (subtitleText != null) {
            TextView subView = new TextView(context);
            subView.setText(subtitleText);
            subView.setTextColor(textSecondary);
            subView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f);
            LinearLayout.LayoutParams sp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            sp.topMargin = dp(context, 2);
            textCol.addView(subView, sp);
        }

        Switch sw = new Switch(context);
        sw.setChecked(initialValue);
        sw.setOnCheckedChangeListener((buttonView, isChecked) -> onChange.accept(isChecked));
        LinearLayout.LayoutParams swParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        swParams.setMarginStart(dp(context, 8));
        box.addView(sw, swParams);

        box.setOnClickListener(v -> sw.toggle());

        LinearLayout.LayoutParams boxParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        if (parent.getChildCount() > 0) {
            boxParams.topMargin = dp(context, 8);
        }
        parent.addView(box, boxParams);
        return sw;
    }

    private static SliderControl addSliderCard(
            Context context,
            LinearLayout parent,
            int cardBg,
            int textPrimary,
            int textSecondary,
            int accent,
            int ripple,
            String titleText,
            String captionText,
            int min,
            int max,
            int initialValue,
            IntFormatter formatter,
            IntConsumer onChange
    ) {
        LinearLayout box = new LinearLayout(context);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(context, 14), dp(context, 12), dp(context, 14), dp(context, 10));
        box.setBackground(createRect(cardBg, dp(context, 14), 0, 0));

        LinearLayout header = new LinearLayout(context);
        header.setOrientation(LinearLayout.HORIZONTAL);
        header.setGravity(Gravity.CENTER_VERTICAL);
        box.addView(header, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        TextView titleView = new TextView(context);
        titleView.setText(titleText);
        titleView.setTextColor(textPrimary);
        titleView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14.5f);
        titleView.setTypeface(Typeface.DEFAULT_BOLD);
        header.addView(titleView, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        TextView valueView = new TextView(context);
        valueView.setText(formatter.format(initialValue));
        valueView.setTextColor(accent);
        valueView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f);
        valueView.setTypeface(Typeface.DEFAULT_BOLD);
        valueView.setFontFeatureSettings("tnum");
        header.addView(valueView);

        TextView captionView = new TextView(context);
        captionView.setText(captionText);
        captionView.setTextColor(textSecondary);
        captionView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f);
        LinearLayout.LayoutParams capParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        capParams.topMargin = dp(context, 2);
        capParams.bottomMargin = dp(context, 6);
        box.addView(captionView, capParams);

        LinearLayout row = new LinearLayout(context);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        box.addView(row, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        TextView minusBtn = createStepButton(context, "−", textPrimary, ripple);
        TextView plusBtn = createStepButton(context, "+", textPrimary, ripple);

        SeekBar seekBar = new SeekBar(context);
        seekBar.setMax(max - min);
        seekBar.setProgress(Math.max(0, Math.min(max - min, initialValue - min)));
        PorterDuffColorFilter tint = new PorterDuffColorFilter(accent, PorterDuff.Mode.SRC_IN);
        if (seekBar.getProgressDrawable() != null) {
            seekBar.getProgressDrawable().setColorFilter(tint);
        }
        if (seekBar.getThumb() != null) {
            seekBar.getThumb().setColorFilter(tint);
        }

        row.addView(minusBtn, new LinearLayout.LayoutParams(dp(context, 34), dp(context, 34)));
        row.addView(seekBar, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        row.addView(plusBtn, new LinearLayout.LayoutParams(dp(context, 34), dp(context, 34)));

        seekBar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override
            public void onProgressChanged(SeekBar bar, int progress, boolean fromUser) {
                int val = min + progress;
                valueView.setText(formatter.format(val));
                if (fromUser) {
                    onChange.accept(val);
                }
            }

            @Override
            public void onStartTrackingTouch(SeekBar bar) {}

            @Override
            public void onStopTrackingTouch(SeekBar bar) {}
        });

        minusBtn.setOnClickListener(v -> {
            int next = Math.max(min, min + seekBar.getProgress() - 1);
            seekBar.setProgress(next - min);
            valueView.setText(formatter.format(next));
            onChange.accept(next);
        });
        plusBtn.setOnClickListener(v -> {
            int next = Math.min(max, min + seekBar.getProgress() + 1);
            seekBar.setProgress(next - min);
            valueView.setText(formatter.format(next));
            onChange.accept(next);
        });

        LinearLayout.LayoutParams boxParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        if (parent.getChildCount() > 0) {
            boxParams.topMargin = dp(context, 8);
        }
        parent.addView(box, boxParams);
        return new SliderControl(seekBar, valueView, min, formatter);
    }

    private static TextView createStepButton(Context context, String text, int textColor, int ripple) {
        TextView btn = new TextView(context);
        btn.setText(text);
        btn.setTextColor(textColor);
        btn.setTextSize(TypedValue.COMPLEX_UNIT_SP, 18);
        btn.setTypeface(Typeface.DEFAULT_BOLD);
        btn.setGravity(Gravity.CENTER);
        btn.setBackground(createRipple(0x14808080, dp(context, 99), ripple));
        return btn;
    }

    private static void updatePreferenceSummary(
            Context context,
            @Nullable Object preference,
            @Nullable String setSummaryMethodName
    ) {
        if (preference == null || setSummaryMethodName == null || setSummaryMethodName.isEmpty()) {
            return;
        }
        try {
            Method setSummary = preference.getClass().getMethod(setSummaryMethodName, CharSequence.class);
            setSummary.setAccessible(true);
            setSummary.invoke(preference, getEntrySummary(context));
        } catch (Exception ex) {
            Log.e(TAG, "Failed to refresh preference summary", ex);
        }
    }

    private static boolean isNightMode(Context context) {
        TypedValue tv = new TypedValue();
        if (context.getTheme() != null
                && context.getTheme().resolveAttribute(android.R.attr.colorBackground, tv, true)
                && tv.type >= TypedValue.TYPE_FIRST_COLOR_INT
                && tv.type <= TypedValue.TYPE_LAST_COLOR_INT) {
            int color = tv.data;
            double luminance = 0.299 * Color.red(color) + 0.587 * Color.green(color) + 0.114 * Color.blue(color);
            return luminance < 128.0;
        }
        int uiMode = context.getResources().getConfiguration().uiMode & Configuration.UI_MODE_NIGHT_MASK;
        return uiMode == Configuration.UI_MODE_NIGHT_YES;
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

    private static GradientDrawable createRect(int color, int radiusPx, int strokeWidthPx, int strokeColor) {
        GradientDrawable drawable = new GradientDrawable();
        drawable.setShape(GradientDrawable.RECTANGLE);
        drawable.setCornerRadius(radiusPx);
        drawable.setColor(color);
        if (strokeWidthPx > 0) {
            drawable.setStroke(strokeWidthPx, strokeColor);
        }
        return drawable;
    }

    private static RippleDrawable createRipple(int fillColor, int radiusPx, int rippleColor) {
        GradientDrawable content = createRect(fillColor, radiusPx, 0, 0);
        GradientDrawable mask = createRect(Color.WHITE, radiusPx, 0, 0);
        return new RippleDrawable(ColorStateList.valueOf(rippleColor), content, mask);
    }
}
