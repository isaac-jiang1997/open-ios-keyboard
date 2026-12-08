package dev.openkeyboard.ioskeyboard;

import android.content.Context;
import android.view.Gravity;
import android.view.HapticFeedbackConstants;
import android.view.View;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

public final class CandidateStripView extends LinearLayout {
    private static final char CANDIDATE_SEPARATOR = '\u001f';
    private static final int MAX_STRIP_CANDIDATES = 24;

    interface Listener {
        void onCandidate(String text);

        void onPinyinCandidate(String text);

        void onExpandCandidates();
    }

    private final HorizontalScrollView pinyinScroll;
    private final LinearLayout pinyinRow;
    private final View rowDivider;
    private final LinearLayout bottomRow;
    private final HorizontalScrollView candidateScroll;
    private final LinearLayout candidateRow;
    private final TextView expandButton;
    private final View divider;
    private final List<TextView> pinyinViewPool = new ArrayList<>();
    private final List<TextView> candidateViewPool = new ArrayList<>();
    private IosKeyboardTheme.Palette palette = IosKeyboardTheme.Palette.LIGHT;
    private Listener listener;
    private boolean reserveSpaceWhenEmpty;
    private boolean expanded;

    public CandidateStripView(Context context) {
        super(context);
        setOrientation(VERTICAL);

        pinyinScroll = new HorizontalScrollView(context);
        pinyinScroll.setHorizontalScrollBarEnabled(false);
        pinyinScroll.setFillViewport(false);

        pinyinRow = new LinearLayout(context);
        pinyinRow.setOrientation(HORIZONTAL);
        pinyinRow.setGravity(Gravity.CENTER_VERTICAL);
        pinyinScroll.addView(pinyinRow, new HorizontalScrollView.LayoutParams(
                HorizontalScrollView.LayoutParams.WRAP_CONTENT,
                HorizontalScrollView.LayoutParams.MATCH_PARENT));
        addView(pinyinScroll, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                dp(22)));

        rowDivider = new View(context);
        addView(rowDivider, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                dp(1)));

        bottomRow = new LinearLayout(context);
        bottomRow.setOrientation(HORIZONTAL);
        bottomRow.setGravity(Gravity.CENTER_VERTICAL);

        candidateScroll = new HorizontalScrollView(context);
        candidateScroll.setHorizontalScrollBarEnabled(false);
        candidateScroll.setFillViewport(false);

        candidateRow = new LinearLayout(context);
        candidateRow.setOrientation(HORIZONTAL);
        candidateRow.setGravity(Gravity.CENTER_VERTICAL);
        candidateRow.setPadding(dp(11), 0, dp(5), 0);
        candidateScroll.addView(candidateRow, new HorizontalScrollView.LayoutParams(
                HorizontalScrollView.LayoutParams.WRAP_CONTENT,
                HorizontalScrollView.LayoutParams.MATCH_PARENT));

        bottomRow.addView(candidateScroll, new LinearLayout.LayoutParams(
                0,
                LinearLayout.LayoutParams.MATCH_PARENT,
                1f));

        divider = new View(context);
        bottomRow.addView(divider, new LinearLayout.LayoutParams(dp(1), dp(26)));

        expandButton = new TextView(context);
        expandButton.setText("⌄");
        expandButton.setGravity(Gravity.CENTER);
        expandButton.setTextSize(24);
        expandButton.setIncludeFontPadding(false);
        expandButton.setOnClickListener(v -> {
            if (listener != null) {
                v.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP);
                listener.onExpandCandidates();
            }
        });
        bottomRow.addView(expandButton, new LinearLayout.LayoutParams(
                dp(38),
                LinearLayout.LayoutParams.MATCH_PARENT));

        addView(bottomRow, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                dp(35)));

        applyPalette(IosKeyboardTheme.Palette.of(context));
        setCandidateRows(Collections.emptyList(), Collections.emptyList(), false);
    }

    void applyPalette(IosKeyboardTheme.Palette palette) {
        this.palette = palette == null ? IosKeyboardTheme.Palette.LIGHT : palette;
        setBackgroundColor(this.palette.keyboardBg);
        pinyinScroll.setBackgroundColor(this.palette.keyboardBg);
        rowDivider.setBackgroundColor(this.palette.divider);
        bottomRow.setBackgroundColor(this.palette.keyboardBg);
        candidateScroll.setBackgroundColor(this.palette.keyboardBg);
        divider.setBackgroundColor(this.palette.dividerStrong);
        expandButton.setTextColor(this.palette.textSecondary);
        for (TextView view : pinyinViewPool) {
            view.setTextColor(this.palette.textPrimary);
        }
        for (TextView view : candidateViewPool) {
            view.setTextColor(this.palette.textPrimary);
        }
    }

    void setListener(Listener listener) {
        this.listener = listener;
    }

    void setReserveSpaceWhenEmpty(boolean reserveSpaceWhenEmpty) {
        this.reserveSpaceWhenEmpty = reserveSpaceWhenEmpty;
    }

    void setExpanded(boolean expanded) {
        this.expanded = expanded;
        expandButton.setText(expanded ? "⌃" : "⌄");
    }

    void setCandidates(List<String> candidates, String composing) {
        if (composing != null && !composing.isEmpty()) {
            setCandidateRows(Collections.singletonList(composing), candidates, true);
        } else {
            setCandidateRows(Collections.emptyList(), candidates, false);
        }
    }

    void setCandidateRows(List<String> pinyinCandidates, List<String> chineseCandidates, boolean composing) {
        boolean hasPinyin = pinyinCandidates != null && !pinyinCandidates.isEmpty();
        boolean hasChinese = chineseCandidates != null && !chineseCandidates.isEmpty();
        if (!hasPinyin && !hasChinese) {
            hidePooledViews(pinyinViewPool, 0);
            hidePooledViews(candidateViewPool, 0);
            setVisibility(reserveSpaceWhenEmpty ? View.VISIBLE : View.GONE);
            pinyinScroll.setVisibility(View.GONE);
            rowDivider.setVisibility(View.GONE);
            divider.setVisibility(View.GONE);
            expandButton.setVisibility(View.GONE);
            setExpanded(false);
            pinyinScroll.scrollTo(0, 0);
            candidateScroll.scrollTo(0, 0);
            return;
        }

        setVisibility(View.VISIBLE);
        pinyinScroll.setVisibility(composing && hasPinyin ? View.VISIBLE : View.GONE);
        rowDivider.setVisibility(composing && hasPinyin && hasChinese ? View.VISIBLE : View.GONE);
        divider.setVisibility(composing && hasChinese ? View.VISIBLE : View.GONE);
        expandButton.setVisibility(composing && hasChinese ? View.VISIBLE : View.GONE);

        int pinyinCount = hasPinyin ? pinyinCandidates.size() : 0;
        for (int i = 0; i < pinyinCount; i++) {
            bindPinyinView(i, pinyinCandidates.get(i));
        }
        hidePooledViews(pinyinViewPool, pinyinCount);

        int candidateCount = hasChinese ? Math.min(MAX_STRIP_CANDIDATES, chineseCandidates.size()) : 0;
        for (int i = 0; i < candidateCount; i++) {
            bindCandidateView(i, chineseCandidates.get(i));
        }
        hidePooledViews(candidateViewPool, candidateCount);

        pinyinScroll.scrollTo(0, 0);
        candidateScroll.scrollTo(0, 0);
    }

    void setPunctuationCandidates(List<String> punctuationCandidates) {
        boolean hasCandidates = punctuationCandidates != null && !punctuationCandidates.isEmpty();
        if (!hasCandidates) {
            setCandidateRows(Collections.emptyList(), Collections.emptyList(), false);
            return;
        }

        setVisibility(View.VISIBLE);
        pinyinScroll.setVisibility(View.VISIBLE);
        rowDivider.setVisibility(View.VISIBLE);
        divider.setVisibility(View.VISIBLE);
        expandButton.setVisibility(View.VISIBLE);
        setExpanded(false);

        hidePooledViews(pinyinViewPool, 0);
        int count = Math.min(MAX_STRIP_CANDIDATES, punctuationCandidates.size());
        for (int i = 0; i < count; i++) {
            bindCandidateView(i, punctuationCandidates.get(i));
        }
        hidePooledViews(candidateViewPool, count);

        pinyinScroll.scrollTo(0, 0);
        candidateScroll.scrollTo(0, 0);
    }

    private void bindPinyinView(int index, String text) {
        TextView view;
        if (index < pinyinViewPool.size()) {
            view = pinyinViewPool.get(index);
        } else {
            view = new TextView(getContext());
            view.setSingleLine(true);
            view.setGravity(Gravity.CENTER);
            view.setTextSize(16);
            view.setTextColor(palette.textPrimary);
            view.setIncludeFontPadding(false);
            view.setPadding(dp(12), 0, dp(12), 0);
            view.setMinWidth(dp(34));
            view.setOnClickListener(v -> {
                Object tag = v.getTag();
                if (listener != null && tag instanceof String) {
                    v.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP);
                    listener.onPinyinCandidate((String) tag);
                }
            });
            pinyinViewPool.add(view);
            pinyinRow.addView(view, new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.MATCH_PARENT));
        }
        view.setTag(text);
        if (!text.contentEquals(view.getText())) {
            view.setText(text);
        }
        if (view.getVisibility() != View.VISIBLE) {
            view.setVisibility(View.VISIBLE);
        }
    }

    private void bindCandidateView(int index, String text) {
        String displayText = displayText(text);
        TextView view;
        if (index < candidateViewPool.size()) {
            view = candidateViewPool.get(index);
        } else {
            view = new TextView(getContext());
            view.setSingleLine(true);
            view.setGravity(Gravity.CENTER);
            view.setTextSize(19.5f);
            view.setTextColor(palette.textPrimary);
            view.setIncludeFontPadding(false);
            view.setPadding(dp(11), 0, dp(11), 0);
            view.setMinWidth(dp(42));
            view.setOnClickListener(v -> {
                Object tag = v.getTag();
                if (listener != null && tag instanceof String) {
                    v.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP);
                    listener.onCandidate((String) tag);
                }
            });
            candidateViewPool.add(view);
            candidateRow.addView(view, new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.MATCH_PARENT));
        }
        view.setTag(displayText);
        if (!displayText.contentEquals(view.getText())) {
            view.setText(displayText);
        }
        if (view.getVisibility() != View.VISIBLE) {
            view.setVisibility(View.VISIBLE);
        }
    }

    private static void hidePooledViews(List<TextView> pool, int fromIndex) {
        for (int i = fromIndex; i < pool.size(); i++) {
            TextView view = pool.get(i);
            if (view.getVisibility() != View.GONE) {
                view.setVisibility(View.GONE);
            }
        }
    }

    private String displayText(String text) {
        if (text == null) {
            return "";
        }
        int separator = text.indexOf(CANDIDATE_SEPARATOR);
        return separator >= 0 ? text.substring(0, separator) : text;
    }

    private int dp(float value) {
        return (int) (value * getResources().getDisplayMetrics().density + 0.5f);
    }
}
