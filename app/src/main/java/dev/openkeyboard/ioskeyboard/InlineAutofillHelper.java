package dev.openkeyboard.ioskeyboard;

import android.annotation.SuppressLint;
import android.content.Context;
import android.graphics.Rect;
import android.graphics.Typeface;
import android.graphics.drawable.Icon;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.util.Size;
import android.view.SurfaceControl;
import android.view.View;
import android.view.ViewGroup;
import android.view.inputmethod.InlineSuggestion;
import android.view.inputmethod.InlineSuggestionsRequest;
import android.view.inputmethod.InlineSuggestionsResponse;
import android.widget.ImageView;
import android.widget.inline.InlineContentView;
import android.widget.inline.InlinePresentationSpec;

import androidx.annotation.RequiresApi;
import androidx.autofill.inline.UiVersions;
import androidx.autofill.inline.common.ImageViewStyle;
import androidx.autofill.inline.common.TextViewStyle;
import androidx.autofill.inline.common.ViewStyle;
import androidx.autofill.inline.v1.InlineSuggestionUi;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.Executor;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Android 11+ (API 30+) IME Inline Autofill helper.
 *
 * <p>Isolated behind {@link RequiresApi} so API 23–29 devices never resolve API 30+ classes.
 * Implements the standard {@code androidx.autofill.inline.v1} style negotiation protocol
 * required by 1Password, Bitwarden, Google Password Manager, KeePassDX, Proton Pass,
 * Passkeys, and system SMS OTP autofill.
 */
@RequiresApi(Build.VERSION_CODES.R)
final class InlineAutofillHelper {
    static final int MAX_SUGGESTION_COUNT = 6;
    static final int CHIP_HEIGHT_DP = 40;
    private static final int CHIP_MIN_WIDTH_DP = 40;
    private static final int CHIP_MAX_WIDTH_DP = 260;

    interface InflationCallback {
        void onInflated(long generation, List<View> scrollableViews, List<View> pinnedViews);
    }

    private static final Handler MAIN_HANDLER = new Handler(Looper.getMainLooper());
    private static final Executor MAIN_EXECUTOR = MAIN_HANDLER::post;

    private InlineAutofillHelper() {
    }

    @SuppressLint("RestrictedApi")
    static InlineSuggestionsRequest createRequest(
            Context context,
            IosKeyboardTheme.Palette palette
    ) {
        IosKeyboardTheme.Palette activePalette = palette == null
                ? IosKeyboardTheme.Palette.of(context)
                : palette;
        int chipBgRes = activePalette.dark
                ? R.drawable.inline_autofill_chip_dark
                : R.drawable.inline_autofill_chip_light;
        Icon chipBgIcon = Icon.createWithResource(context, chipBgRes);
        Icon singleIconBg = Icon.createWithResource(context, chipBgRes);

        ViewStyle chipStyle = new ViewStyle.Builder()
                .setBackground(chipBgIcon)
                .setPadding(dp(context, 12), 0, dp(context, 12), 0)
                .setLayoutMargin(dp(context, 4), 0, dp(context, 4), 0)
                .build();

        ViewStyle singleIconChipStyle = new ViewStyle.Builder()
                .setBackground(singleIconBg)
                .setPadding(dp(context, 8), 0, dp(context, 8), 0)
                .setLayoutMargin(dp(context, 4), 0, dp(context, 4), 0)
                .build();

        ImageViewStyle startIconStyle = new ImageViewStyle.Builder()
                .setMaxWidth(dp(context, 22))
                .setMaxHeight(dp(context, 22))
                .setScaleType(ImageView.ScaleType.FIT_CENTER)
                .setLayoutMargin(0, 0, dp(context, 6), 0)
                .build();

        ImageViewStyle endIconStyle = new ImageViewStyle.Builder()
                .setMaxWidth(dp(context, 20))
                .setMaxHeight(dp(context, 20))
                .setScaleType(ImageView.ScaleType.FIT_CENTER)
                .setLayoutMargin(dp(context, 6), 0, 0, 0)
                .build();

        ImageViewStyle singleIconStyle = new ImageViewStyle.Builder()
                .setMaxWidth(dp(context, 22))
                .setMaxHeight(dp(context, 22))
                .setScaleType(ImageView.ScaleType.FIT_CENTER)
                .build();

        TextViewStyle titleStyle = new TextViewStyle.Builder()
                .setTextColor(activePalette.textPrimary)
                .setTextSize(14f)
                .setTypeface("sans-serif-medium", Typeface.NORMAL)
                .setLayoutMargin(0, 0, dp(context, 4), 0)
                .build();

        TextViewStyle subtitleStyle = new TextViewStyle.Builder()
                .setTextColor(activePalette.textSecondary)
                .setTextSize(12f)
                .setTypeface("sans-serif", Typeface.NORMAL)
                .build();

        InlineSuggestionUi.Style uiStyle = InlineSuggestionUi.newStyleBuilder()
                .setChipStyle(chipStyle)
                .setSingleIconChipStyle(singleIconChipStyle)
                .setStartIconStyle(startIconStyle)
                .setEndIconStyle(endIconStyle)
                .setSingleIconChipIconStyle(singleIconStyle)
                .setTitleStyle(titleStyle)
                .setSubtitleStyle(subtitleStyle)
                .build();

        Bundle stylesBundle = UiVersions.newStylesBuilder()
                .addStyle(uiStyle)
                .build();

        int heightPx = dp(context, CHIP_HEIGHT_DP);
        Size minSize = new Size(dp(context, CHIP_MIN_WIDTH_DP), heightPx);
        Size maxSize = new Size(dp(context, CHIP_MAX_WIDTH_DP), heightPx);

        InlinePresentationSpec spec = new InlinePresentationSpec.Builder(minSize, maxSize)
                .setStyle(stylesBundle)
                .build();

        InlineSuggestionsRequest.Builder builder =
                new InlineSuggestionsRequest.Builder(Collections.singletonList(spec))
                        .setMaxSuggestionCount(MAX_SUGGESTION_COUNT)
                        .setSupportedLocales(context.getResources().getConfiguration().getLocales());

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            InlinePresentationSpec tooltipSpec = new InlinePresentationSpec.Builder(
                    new Size(dp(context, 40), dp(context, 36)),
                    new Size(dp(context, 280), dp(context, 56)))
                    .setStyle(stylesBundle)
                    .build();
            builder.setInlineTooltipPresentationSpec(tooltipSpec);
        }

        return builder.build();
    }

    static void inflateResponse(
            Context context,
            InlineSuggestionsResponse response,
            long generation,
            InflationCallback callback
    ) {
        if (callback == null) {
            return;
        }
        List<InlineSuggestion> suggestions = response == null
                ? Collections.emptyList()
                : response.getInlineSuggestions();
        if (suggestions == null || suggestions.isEmpty()) {
            MAIN_HANDLER.post(() -> callback.onInflated(
                    generation, Collections.emptyList(), Collections.emptyList()));
            return;
        }

        int count = Math.min(MAX_SUGGESTION_COUNT, suggestions.size());
        final View[] inflated = new View[count];
        final boolean[] pinnedFlags = new boolean[count];
        final AtomicInteger remaining = new AtomicInteger(count);
        final Size inflateSize = new Size(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                dp(context, CHIP_HEIGHT_DP));

        for (int i = 0; i < count; i++) {
            final int index = i;
            InlineSuggestion suggestion = suggestions.get(i);
            pinnedFlags[index] = suggestion.getInfo() != null && suggestion.getInfo().isPinned();
            try {
                suggestion.inflate(context, inflateSize, MAIN_EXECUTOR, inlineView -> {
                    inflated[index] = inlineView;
                    if (remaining.decrementAndGet() == 0) {
                        deliverInflated(generation, inflated, pinnedFlags, callback);
                    }
                });
            } catch (RuntimeException ignored) {
                if (remaining.decrementAndGet() == 0) {
                    deliverInflated(generation, inflated, pinnedFlags, callback);
                }
            }
        }
    }

    private static void deliverInflated(
            long generation,
            View[] inflated,
            boolean[] pinnedFlags,
            InflationCallback callback
    ) {
        List<View> scrollable = new ArrayList<>();
        List<View> pinned = new ArrayList<>();
        for (int i = 0; i < inflated.length; i++) {
            View view = inflated[i];
            if (view == null) {
                continue;
            }
            if (pinnedFlags[i]) {
                pinned.add(view);
            } else {
                scrollable.add(view);
            }
        }
        callback.onInflated(generation, scrollable, pinned);
    }

    static void configureInlineView(View view, Runnable onSurfaceReady) {
        if (!(view instanceof InlineContentView)) {
            return;
        }
        InlineContentView contentView = (InlineContentView) view;
        contentView.setZOrderedOnTop(true);
        contentView.setSurfaceControlCallback(new InlineContentView.SurfaceControlCallback() {
            @Override
            public void onCreated(SurfaceControl surfaceControl) {
                if (onSurfaceReady != null) {
                    MAIN_HANDLER.post(onSurfaceReady);
                }
            }

            @Override
            public void onDestroyed(SurfaceControl surfaceControl) {
            }
        });
    }

    static void applyClip(View view, InlineAutofillClipMath.ClipBox clip, Rect scratchRect) {
        if (!(view instanceof InlineContentView) || clip == null) {
            return;
        }
        InlineContentView contentView = (InlineContentView) view;
        if (clip.fullVisible) {
            contentView.setClipBounds(null);
        } else {
            scratchRect.set(clip.left, clip.top, clip.right, clip.bottom);
            contentView.setClipBounds(scratchRect);
        }
    }

    static void clearInlineViewCallbacks(View view) {
        if (view instanceof InlineContentView) {
            InlineContentView contentView = (InlineContentView) view;
            contentView.setSurfaceControlCallback(null);
            contentView.setClipBounds(null);
        }
    }

    private static int dp(Context context, float value) {
        return Math.max(1, (int) (value * context.getResources().getDisplayMetrics().density + 0.5f));
    }
}
