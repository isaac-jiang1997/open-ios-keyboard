package dev.openkeyboard.ioskeyboard;

import android.content.Context;
import android.graphics.Rect;
import android.os.Build;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewParent;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;

import java.util.List;

/**
 * Container for Android 11+ inline autofill chips (password managers, Passkeys, SMS OTPs).
 *
 * <p>Scrollable chips sit inside a clipping {@link HorizontalScrollView} that continuously
 * synchronizes each child {@code InlineContentView}'s {@code SurfaceControl} clip bounds on
 * layout and scroll, preventing cross-process SurfaceViews from bleeding outside the strip
 * or over pinned vault action icons on the right.
 */
final class InlineAutofillStripView extends LinearLayout {
    private final ClippingHorizontalScrollView scrollView;
    private final LinearLayout scrollableRow;
    private final View pinnedDivider;
    private final LinearLayout pinnedRow;
    private final Rect scratchClipRect = new Rect();
    private boolean hasSuggestions;

    InlineAutofillStripView(Context context) {
        super(context);
        setOrientation(HORIZONTAL);
        setGravity(Gravity.CENTER_VERTICAL);
        setClipChildren(true);
        setClipToPadding(true);

        scrollView = new ClippingHorizontalScrollView(context);
        scrollView.setHorizontalScrollBarEnabled(false);
        scrollView.setOverScrollMode(OVER_SCROLL_NEVER);
        scrollView.setFillViewport(false);
        scrollView.setClipChildren(true);
        scrollView.setClipToPadding(true);

        scrollableRow = new LinearLayout(context);
        scrollableRow.setOrientation(HORIZONTAL);
        scrollableRow.setGravity(Gravity.CENTER_VERTICAL);
        scrollableRow.setPadding(dp(8), 0, dp(8), 0);
        scrollView.addView(scrollableRow, new HorizontalScrollView.LayoutParams(
                HorizontalScrollView.LayoutParams.WRAP_CONTENT,
                HorizontalScrollView.LayoutParams.MATCH_PARENT));

        addView(scrollView, new LinearLayout.LayoutParams(
                0,
                LinearLayout.LayoutParams.MATCH_PARENT,
                1f));

        pinnedDivider = new View(context);
        pinnedDivider.setVisibility(View.GONE);
        LinearLayout.LayoutParams divParams = new LinearLayout.LayoutParams(dp(1), dp(24));
        divParams.setMargins(dp(2), 0, dp(2), 0);
        addView(pinnedDivider, divParams);

        pinnedRow = new LinearLayout(context);
        pinnedRow.setOrientation(HORIZONTAL);
        pinnedRow.setGravity(Gravity.CENTER_VERTICAL);
        pinnedRow.setPadding(dp(4), 0, dp(8), 0);
        pinnedRow.setVisibility(View.GONE);
        addView(pinnedRow, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.MATCH_PARENT));

        applyPalette(IosKeyboardTheme.Palette.of(context));
    }

    void applyPalette(IosKeyboardTheme.Palette palette) {
        IosKeyboardTheme.Palette p = palette == null ? IosKeyboardTheme.Palette.LIGHT : palette;
        setBackgroundColor(p.keyboardBg);
        scrollView.setBackgroundColor(p.keyboardBg);
        pinnedDivider.setBackgroundColor(p.dividerStrong);
        pinnedRow.setBackgroundColor(p.keyboardBg);
    }

    boolean hasSuggestions() {
        return hasSuggestions;
    }

    void setSuggestions(List<View> scrollableViews, List<View> pinnedViews) {
        detachAllChildren(scrollableRow);
        detachAllChildren(pinnedRow);

        boolean hasScrollable = scrollableViews != null && !scrollableViews.isEmpty();
        boolean hasPinned = pinnedViews != null && !pinnedViews.isEmpty();
        hasSuggestions = hasScrollable || hasPinned;

        if (!hasSuggestions) {
            pinnedDivider.setVisibility(View.GONE);
            pinnedRow.setVisibility(View.GONE);
            scrollView.scrollTo(0, 0);
            return;
        }

        if (hasScrollable) {
            for (View child : scrollableViews) {
                if (child == null) {
                    continue;
                }
                detachFromParent(child);
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                    InlineAutofillHelper.configureInlineView(child, this::updateScrollableClips);
                }
                LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.WRAP_CONTENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT);
                lp.gravity = Gravity.CENTER_VERTICAL;
                lp.setMargins(dp(3), 0, dp(3), 0);
                scrollableRow.addView(child, lp);
            }
        }

        if (hasPinned) {
            for (View child : pinnedViews) {
                if (child == null) {
                    continue;
                }
                detachFromParent(child);
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                    InlineAutofillHelper.configureInlineView(child, null);
                }
                LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.WRAP_CONTENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT);
                lp.gravity = Gravity.CENTER_VERTICAL;
                lp.setMargins(dp(3), 0, dp(3), 0);
                pinnedRow.addView(child, lp);
            }
            pinnedDivider.setVisibility(hasScrollable ? View.VISIBLE : View.GONE);
            pinnedRow.setVisibility(View.VISIBLE);
        } else {
            pinnedDivider.setVisibility(View.GONE);
            pinnedRow.setVisibility(View.GONE);
        }

        scrollView.scrollTo(0, 0);
        post(this::updateScrollableClips);
    }

    void clearSuggestions() {
        setSuggestions(null, null);
    }

    @Override
    protected void onDetachedFromWindow() {
        clearSuggestions();
        super.onDetachedFromWindow();
    }

    private void updateScrollableClips() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) {
            return;
        }
        int viewportLeft = scrollView.getScrollX();
        int viewportRight = viewportLeft + scrollView.getWidth();
        int rowLeft = scrollableRow.getLeft();
        int count = scrollableRow.getChildCount();
        for (int i = 0; i < count; i++) {
            View child = scrollableRow.getChildAt(i);
            int childLeft = rowLeft + child.getLeft();
            InlineAutofillClipMath.ClipBox box = InlineAutofillClipMath.computeHorizontalClip(
                    childLeft,
                    child.getWidth(),
                    child.getHeight(),
                    viewportLeft,
                    viewportRight);
            InlineAutofillHelper.applyClip(child, box, scratchClipRect);
        }
    }

    private static void detachAllChildren(ViewGroup container) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            for (int i = 0; i < container.getChildCount(); i++) {
                InlineAutofillHelper.clearInlineViewCallbacks(container.getChildAt(i));
            }
        }
        container.removeAllViews();
    }

    private static void detachFromParent(View view) {
        ViewParent parent = view.getParent();
        if (parent instanceof ViewGroup) {
            ((ViewGroup) parent).removeView(view);
        }
    }

    private int dp(float value) {
        return (int) (value * getResources().getDisplayMetrics().density + 0.5f);
    }

    private final class ClippingHorizontalScrollView extends HorizontalScrollView {
        ClippingHorizontalScrollView(Context context) {
            super(context);
        }

        @Override
        protected void onScrollChanged(int l, int t, int oldl, int oldt) {
            super.onScrollChanged(l, t, oldl, oldt);
            updateScrollableClips();
        }

        @Override
        protected void onLayout(boolean changed, int l, int t, int r, int b) {
            super.onLayout(changed, l, t, r, b);
            updateScrollableClips();
        }
    }
}
