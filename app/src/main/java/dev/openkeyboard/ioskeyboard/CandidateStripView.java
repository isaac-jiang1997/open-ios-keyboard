package dev.openkeyboard.ioskeyboard;

import android.content.Context;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.text.TextUtils;
import android.view.Gravity;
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

        void onEnglishSuggestion(String text, boolean isRawWord);
    }

    private final KeyboardFeedback feedback;
    private final HorizontalScrollView pinyinScroll;
    private final LinearLayout pinyinRow;
    private final View rowDivider;
    private final LinearLayout bottomRow;
    private final HorizontalScrollView candidateScroll;
    private final LinearLayout candidateRow;
    private final TextView expandButton;
    private final View divider;

    private final LinearLayout englishRow;
    private final TextView[] englishSlots = new TextView[3];
    private final View[] englishDividers = new View[2];
    private final GradientDrawable englishPrimaryHighlight;

    private final LinearLayout undoRow;
    private final TextView undoChip;
    private final GradientDrawable undoChipBg;
    private Runnable undoAction;

    private final InlineAutofillStripView inlineAutofillStrip;

    private final List<TextView> pinyinViewPool = new ArrayList<>();
    private final List<TextView> candidateViewPool = new ArrayList<>();
    private IosKeyboardTheme.Palette palette = IosKeyboardTheme.Palette.LIGHT;
    private Listener listener;
    private boolean reserveSpaceWhenEmpty;
    private boolean expanded;
    private boolean englishPrimaryHighlighted;

    public CandidateStripView(Context context) {
        super(context);
        setOrientation(VERTICAL);
        feedback = new KeyboardFeedback(context);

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
                feedback.onCandidateTap(v);
                listener.onExpandCandidates();
            }
        });
        bottomRow.addView(expandButton, new LinearLayout.LayoutParams(
                dp(38),
                LinearLayout.LayoutParams.MATCH_PARENT));

        addView(bottomRow, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                dp(35)));

        // English 3-slot iOS prediction bar.
        englishPrimaryHighlight = new GradientDrawable();
        englishPrimaryHighlight.setCornerRadius(dp(8));

        englishRow = new LinearLayout(context);
        englishRow.setOrientation(HORIZONTAL);
        englishRow.setGravity(Gravity.CENTER_VERTICAL);
        englishRow.setPadding(dp(6), dp(9), dp(6), dp(9));
        englishRow.setVisibility(View.GONE);
        for (int i = 0; i < 3; i++) {
            final int slotIndex = i;
            TextView slot = new TextView(context);
            slot.setSingleLine(true);
            slot.setEllipsize(TextUtils.TruncateAt.END);
            slot.setGravity(Gravity.CENTER);
            slot.setTextSize(16.5f);
            slot.setIncludeFontPadding(false);
            slot.setPadding(dp(8), 0, dp(8), 0);
            slot.setOnClickListener(v -> {
                Object tag = v.getTag();
                if (listener != null && tag instanceof String) {
                    String value = (String) tag;
                    if (!value.isEmpty()) {
                        feedback.onCandidateTap(v);
                        listener.onEnglishSuggestion(value, slotIndex == 0);
                    }
                }
            });
            englishSlots[i] = slot;
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    0,
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    1f);
            lp.setMargins(dp(4), 0, dp(4), 0);
            englishRow.addView(slot, lp);
            if (i < 2) {
                View sep = new View(context);
                englishDividers[i] = sep;
                englishRow.addView(sep, new LinearLayout.LayoutParams(dp(1), dp(22)));
            }
        }
        addView(englishRow, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.MATCH_PARENT));

        // Lightweight single-chip Undo banner after Backspace swipe-delete.
        undoChipBg = new GradientDrawable();
        undoChipBg.setCornerRadius(dp(9));

        undoRow = new LinearLayout(context);
        undoRow.setOrientation(HORIZONTAL);
        undoRow.setGravity(Gravity.CENTER);
        undoRow.setPadding(dp(12), dp(10), dp(12), dp(10));
        undoRow.setVisibility(View.GONE);

        undoChip = new TextView(context);
        undoChip.setSingleLine(true);
        undoChip.setEllipsize(TextUtils.TruncateAt.END);
        undoChip.setGravity(Gravity.CENTER);
        undoChip.setTextSize(15f);
        undoChip.setTypeface(Typeface.DEFAULT_BOLD);
        undoChip.setIncludeFontPadding(false);
        undoChip.setPadding(dp(16), dp(6), dp(16), dp(6));
        undoChip.setBackground(undoChipBg);
        undoChip.setOnClickListener(v -> {
            Runnable action = undoAction;
            if (action != null) {
                feedback.onCandidateTap(v);
                action.run();
            }
        });
        undoRow.addView(undoChip, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.MATCH_PARENT));
        addView(undoRow, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.MATCH_PARENT));

        inlineAutofillStrip = new InlineAutofillStripView(context);
        inlineAutofillStrip.setVisibility(View.GONE);
        addView(inlineAutofillStrip, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.MATCH_PARENT));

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
        englishRow.setBackgroundColor(this.palette.keyboardBg);
        englishPrimaryHighlight.setColor(this.palette.keyBg);
        undoRow.setBackgroundColor(this.palette.keyboardBg);
        undoChipBg.setColor(this.palette.keyBg);
        undoChip.setTextColor(this.palette.textPrimary);
        inlineAutofillStrip.applyPalette(this.palette);
        for (View sep : englishDividers) {
            sep.setBackgroundColor(this.palette.dividerStrong);
        }
        for (int i = 0; i < englishSlots.length; i++) {
            englishSlots[i].setTextColor(i == 0
                    ? this.palette.textSecondary
                    : this.palette.textPrimary);
        }
        if (englishPrimaryHighlighted) {
            englishSlots[1].setBackground(englishPrimaryHighlight);
        }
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

    void setInlineAutofillSuggestions(List<View> scrollable, List<View> pinned) {
        inlineAutofillStrip.setSuggestions(scrollable, pinned);
    }

    void clearInlineAutofill() {
        inlineAutofillStrip.clearSuggestions();
        inlineAutofillStrip.setVisibility(View.GONE);
    }

    boolean hasInlineAutofillSuggestions() {
        return inlineAutofillStrip.hasSuggestions();
    }

    void showInlineAutofill() {
        if (!inlineAutofillStrip.hasSuggestions()) {
            inlineAutofillStrip.setVisibility(View.GONE);
            setCandidateRows(Collections.emptyList(), Collections.emptyList(), false);
            return;
        }
        undoAction = null;
        undoRow.setVisibility(View.GONE);
        englishRow.setVisibility(View.GONE);
        englishPrimaryHighlighted = false;
        pinyinScroll.setVisibility(View.GONE);
        rowDivider.setVisibility(View.GONE);
        bottomRow.setVisibility(View.GONE);
        setVisibility(View.VISIBLE);
        inlineAutofillStrip.setVisibility(View.VISIBLE);
        setExpanded(false);
    }

    void setUndoDeleteAction(String label, Runnable onUndo) {
        if (label == null || label.isEmpty() || onUndo == null) {
            undoAction = null;
            undoRow.setVisibility(View.GONE);
            return;
        }
        undoAction = onUndo;
        setVisibility(View.VISIBLE);
        pinyinScroll.setVisibility(View.GONE);
        rowDivider.setVisibility(View.GONE);
        bottomRow.setVisibility(View.GONE);
        englishRow.setVisibility(View.GONE);
        inlineAutofillStrip.setVisibility(View.GONE);
        undoChip.setText(label);
        undoRow.setVisibility(View.VISIBLE);
        setExpanded(false);
    }

    void setEnglishPredictions(String rawWord, List<String> suggestions, boolean autoCorrectPrimary) {
        undoAction = null;
        undoRow.setVisibility(View.GONE);
        inlineAutofillStrip.setVisibility(View.GONE);
        boolean hasRaw = rawWord != null && !rawWord.isEmpty();
        boolean hasSuggestions = suggestions != null && !suggestions.isEmpty();
        if (!hasRaw && !hasSuggestions) {
            englishRow.setVisibility(View.GONE);
            englishPrimaryHighlighted = false;
            setCandidateRows(Collections.emptyList(), Collections.emptyList(), false);
            return;
        }

        setVisibility(View.VISIBLE);
        pinyinScroll.setVisibility(View.GONE);
        rowDivider.setVisibility(View.GONE);
        bottomRow.setVisibility(View.GONE);
        englishRow.setVisibility(View.VISIBLE);
        setExpanded(false);

        String leftTag = hasRaw ? rawWord : "";
        String leftLabel = hasRaw ? "\u201C" + rawWord + "\u201D" : "";
        String center = hasSuggestions ? suggestions.get(0) : "";
        String right = hasSuggestions && suggestions.size() > 1 ? suggestions.get(1) : "";

        bindEnglishSlot(0, leftLabel, leftTag, false);
        bindEnglishSlot(1, center, center, autoCorrectPrimary && !center.isEmpty());
        bindEnglishSlot(2, right, right, false);
    }

    private void bindEnglishSlot(int index, String label, String commitValue, boolean highlight) {
        TextView slot = englishSlots[index];
        slot.setTag(commitValue == null ? "" : commitValue);
        String safeLabel = label == null ? "" : label;
        if (!safeLabel.contentEquals(slot.getText())) {
            slot.setText(safeLabel);
        }
        slot.setEnabled(!safeLabel.isEmpty());
        if (index == 1) {
            englishPrimaryHighlighted = highlight;
            slot.setBackground(highlight ? englishPrimaryHighlight : null);
            slot.setTypeface(highlight ? Typeface.DEFAULT_BOLD : Typeface.DEFAULT);
        } else {
            slot.setBackground(null);
            slot.setTypeface(Typeface.DEFAULT);
        }
    }

    void setCandidates(List<String> candidates, String composing) {
        if (composing != null && !composing.isEmpty()) {
            setCandidateRows(Collections.singletonList(composing), candidates, true);
        } else {
            setCandidateRows(Collections.emptyList(), candidates, false);
        }
    }

    void setCandidateRows(List<String> pinyinCandidates, List<String> chineseCandidates, boolean composing) {
        undoAction = null;
        undoRow.setVisibility(View.GONE);
        englishRow.setVisibility(View.GONE);
        inlineAutofillStrip.setVisibility(View.GONE);
        englishPrimaryHighlighted = false;

        boolean hasPinyin = pinyinCandidates != null && !pinyinCandidates.isEmpty();
        boolean hasChinese = chineseCandidates != null && !chineseCandidates.isEmpty();
        if (!hasPinyin && !hasChinese) {
            hidePooledViews(pinyinViewPool, 0);
            hidePooledViews(candidateViewPool, 0);
            setVisibility(reserveSpaceWhenEmpty ? View.VISIBLE : View.GONE);
            pinyinScroll.setVisibility(View.GONE);
            rowDivider.setVisibility(View.GONE);
            bottomRow.setVisibility(View.GONE);
            divider.setVisibility(View.GONE);
            expandButton.setVisibility(View.GONE);
            setExpanded(false);
            pinyinScroll.scrollTo(0, 0);
            candidateScroll.scrollTo(0, 0);
            return;
        }

        setVisibility(View.VISIBLE);
        bottomRow.setVisibility(View.VISIBLE);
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
        undoAction = null;
        undoRow.setVisibility(View.GONE);
        englishRow.setVisibility(View.GONE);
        inlineAutofillStrip.setVisibility(View.GONE);
        englishPrimaryHighlighted = false;

        boolean hasCandidates = punctuationCandidates != null && !punctuationCandidates.isEmpty();
        if (!hasCandidates) {
            setCandidateRows(Collections.emptyList(), Collections.emptyList(), false);
            return;
        }

        setVisibility(View.VISIBLE);
        bottomRow.setVisibility(View.VISIBLE);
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
                    feedback.onCandidateTap(v);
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
                    feedback.onCandidateTap(v);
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
