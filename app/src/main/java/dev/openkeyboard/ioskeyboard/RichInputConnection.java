package dev.openkeyboard.ioskeyboard;

import android.os.Build;
import android.os.SystemClock;
import android.view.KeyCharacterMap;
import android.view.KeyEvent;
import android.view.inputmethod.InputConnection;

import java.text.BreakIterator;
import java.util.Locale;

/**
 * Industrial-grade {@link InputConnection} bridge modeled after AOSP LatinIME's
 * {@code RichInputConnection} and Fcitx5-Android's editor state tracker.
 *
 * <p>Provides:
 * <ul>
 *   <li>Grapheme-cluster aware deletion so composite Emoji (ZWJ sequences, flags, skin tones)
 *       delete atomically in one tap instead of leaving broken half-characters.</li>
 *   <li>Word/phrase swipe-delete with single-step undo snapshot.</li>
 *   <li>Resilient selection-update classification that filters transient editor echoes
 *       from rapid {@code setComposingText} updates without missing genuine cursor jumps.</li>
 *   <li>Safe batch editing and centralized key-event synthesis.</li>
 * </ul>
 */
final class RichInputConnection {
    static final long COMPOSING_NULL_GRACE_MS = 400L;
    static final long COMPOSING_GROWTH_GRACE_MS = 300L;

    private static final int LOOKBACK_CHARS = 64;

    private String lastComposingText = "";
    private long lastComposingMutationMs = 0L;
    private boolean compositionAcknowledged = false;
    private String lastDeletedText = "";
    private long lastDeletedAtMs = 0L;

    void markComposingStarting(long nowMs) {
        compositionAcknowledged = false;
        lastComposingMutationMs = nowMs;
    }

    void markComposingStarting() {
        markComposingStarting(SystemClock.uptimeMillis());
    }

    void touchComposingMutation() {
        lastComposingMutationMs = SystemClock.uptimeMillis();
    }

    void resetComposingTracking() {
        lastComposingText = "";
        compositionAcknowledged = false;
    }

    void setComposingText(InputConnection ic, String text) {
        if (ic == null) {
            return;
        }
        String safe = text == null ? "" : text;
        lastComposingText = safe;
        lastComposingMutationMs = SystemClock.uptimeMillis();
        ic.setComposingText(safe, 1);
        if (safe.isEmpty()) {
            compositionAcknowledged = false;
        }
    }

    void clearComposingText(InputConnection ic) {
        lastComposingText = "";
        compositionAcknowledged = false;
        if (ic == null) {
            return;
        }
        ic.beginBatchEdit();
        ic.setComposingText("", 1);
        ic.finishComposingText();
        ic.endBatchEdit();
    }

    void commitText(InputConnection ic, String text) {
        if (ic == null || text == null) {
            return;
        }
        lastComposingText = "";
        compositionAcknowledged = false;
        clearUndoSnapshot();
        ic.commitText(text, 1);
    }

    void commitTextPreservingComposing(InputConnection ic, String text) {
        if (ic == null || text == null || text.isEmpty()) {
            return;
        }
        clearUndoSnapshot();
        ic.commitText(text, 1);
    }

    void finishComposingText(InputConnection ic) {
        lastComposingText = "";
        compositionAcknowledged = false;
        if (ic != null) {
            ic.finishComposingText();
        }
    }

    void replaceCharsBeforeCursor(InputConnection ic, int deleteChars, String replacement) {
        if (ic == null) {
            return;
        }
        ic.beginBatchEdit();
        if (deleteChars > 0) {
            ic.deleteSurroundingText(deleteChars, 0);
        }
        if (replacement != null && !replacement.isEmpty()) {
            ic.commitText(replacement, 1);
        }
        ic.endBatchEdit();
        clearUndoSnapshot();
    }

    /**
     * Deletes the selected text if any; otherwise deletes one complete Unicode grapheme
     * cluster (handling surrogate pairs, flags, skin-tone modifiers, and ZWJ sequences).
     */
    boolean deleteLastGrapheme(InputConnection ic) {
        if (ic == null) {
            return false;
        }
        CharSequence selected = ic.getSelectedText(0);
        if (selected != null && selected.length() > 0) {
            recordUndoSnapshot(selected.toString());
            ic.commitText("", 1);
            return true;
        }
        CharSequence before = ic.getTextBeforeCursor(LOOKBACK_CHARS, 0);
        if (before == null || before.length() == 0) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                ic.deleteSurroundingTextInCodePoints(1, 0);
            } else {
                ic.deleteSurroundingText(1, 0);
            }
            return false;
        }
        int deleteLen = trailingGraphemeLength(before);
        if (deleteLen <= 0) {
            return false;
        }
        ic.deleteSurroundingText(deleteLen, 0);
        return true;
    }

    /**
     * Deletes the word/clause immediately preceding the cursor (triggered by Backspace
     * left-swipe) and stores an undo snapshot so the user can recover it in one tap.
     */
    String deleteWordBeforeCursor(InputConnection ic) {
        if (ic == null) {
            return "";
        }
        CharSequence selected = ic.getSelectedText(0);
        if (selected != null && selected.length() > 0) {
            String deleted = selected.toString();
            ic.commitText("", 1);
            recordUndoSnapshot(deleted);
            return deleted;
        }
        CharSequence before = ic.getTextBeforeCursor(LOOKBACK_CHARS, 0);
        if (before == null || before.length() == 0) {
            return "";
        }
        int deleteLen = trailingWordLength(before);
        if (deleteLen <= 0) {
            return "";
        }
        String deleted = before.subSequence(before.length() - deleteLen, before.length()).toString();
        ic.deleteSurroundingText(deleteLen, 0);
        recordUndoSnapshot(deleted);
        return deleted;
    }

    boolean hasUndoSnapshot() {
        return !lastDeletedText.isEmpty()
                && (SystemClock.uptimeMillis() - lastDeletedAtMs) < 12000L;
    }

    String peekUndoSnapshot() {
        return hasUndoSnapshot() ? lastDeletedText : "";
    }

    boolean undoLastDelete(InputConnection ic) {
        if (ic == null || !hasUndoSnapshot()) {
            clearUndoSnapshot();
            return false;
        }
        String text = lastDeletedText;
        clearUndoSnapshot();
        ic.commitText(text, 1);
        return true;
    }

    void clearUndoSnapshot() {
        lastDeletedText = "";
        lastDeletedAtMs = 0L;
    }

    private void recordUndoSnapshot(String deleted) {
        if (deleted == null || deleted.isEmpty()) {
            return;
        }
        lastDeletedText = deleted;
        lastDeletedAtMs = SystemClock.uptimeMillis();
    }

    /**
     * Classifies an {@code onUpdateSelection} callback while composition is active.
     *
     * @return {@code true} if active composition should be reset (user genuinely moved
     *     the cursor or selected text), {@code false} if the callback is a benign/transient
     *     echo from our own recent {@code setComposingText}.
     */
    boolean shouldResetOnSelectionUpdate(
            int newSelStart,
            int newSelEnd,
            int candidatesStart,
            int candidatesEnd,
            long nowMs
    ) {
        long elapsed = nowMs - lastComposingMutationMs;
        if (candidatesStart < 0) {
            if (newSelStart == newSelEnd && elapsed < COMPOSING_NULL_GRACE_MS) {
                return false;
            }
            return true;
        }
        compositionAcknowledged = true;
        if (newSelStart != newSelEnd) {
            return true;
        }
        boolean beforeComposing = newSelStart < candidatesStart;
        boolean afterComposing = newSelStart > candidatesEnd;
        if (afterComposing && elapsed < COMPOSING_GROWTH_GRACE_MS) {
            return false;
        }
        return beforeComposing || afterComposing;
    }

    boolean isCompositionAcknowledged() {
        return compositionAcknowledged;
    }

    String lastComposingText() {
        return lastComposingText;
    }

    void sendSoftKey(InputConnection ic, int keyCode) {
        if (ic == null) {
            return;
        }
        long now = SystemClock.uptimeMillis();
        int flags = KeyEvent.FLAG_SOFT_KEYBOARD | KeyEvent.FLAG_KEEP_TOUCH_MODE;
        ic.sendKeyEvent(new KeyEvent(
                now, now, KeyEvent.ACTION_DOWN, keyCode, 0, 0,
                KeyCharacterMap.VIRTUAL_KEYBOARD, 0, flags));
        ic.sendKeyEvent(new KeyEvent(
                now, now, KeyEvent.ACTION_UP, keyCode, 0, 0,
                KeyCharacterMap.VIRTUAL_KEYBOARD, 0, flags));
    }

    /**
     * Returns the UTF-16 char length of the final Unicode grapheme cluster in {@code text}.
     * Handles surrogate pairs, ZWJ emoji sequences (e.g. 👨‍👩‍👧‍👦), variation selectors,
     * skin-tone modifiers, and regional indicator flag pairs (e.g. 🇨🇳).
     */
    static int trailingGraphemeLength(CharSequence text) {
        if (text == null || text.length() == 0) {
            return 0;
        }
        String value = text.toString();
        BreakIterator boundary = BreakIterator.getCharacterInstance(Locale.ROOT);
        boundary.setText(value);
        int end = boundary.last();
        int start = boundary.previous();
        if (start == BreakIterator.DONE || start < 0 || start >= end) {
            return Character.charCount(Character.codePointBefore(value, value.length()));
        }
        // Extra safety for older ICU tables that split ZWJ / regional indicator flag pairs:
        while (start > 0) {
            int cpBefore = Character.codePointBefore(value, start);
            int cpAt = Character.codePointAt(value, start);
            boolean joinPrev = cpBefore == 0x200D /* ZWJ */
                    || cpAt == 0x200D
                    || isVariationSelector(cpAt)
                    || isEmojiModifier(cpAt);
            if (joinPrev) {
                int prevBoundary = boundary.previous();
                if (prevBoundary == BreakIterator.DONE) {
                    start = Math.max(0, start - Character.charCount(cpBefore));
                    break;
                }
                start = prevBoundary;
                continue;
            }
            if (isRegionalIndicator(cpAt) && isRegionalIndicator(cpBefore)) {
                int riCount = 0;
                int scan = end;
                while (scan > 0) {
                    int cp = Character.codePointBefore(value, scan);
                    if (!isRegionalIndicator(cp)) {
                        break;
                    }
                    riCount++;
                    scan -= Character.charCount(cp);
                }
                int currentRiChars = end - start;
                if (currentRiChars == 2 && (riCount % 2 == 0)) {
                    start -= 2;
                }
            }
            break;
        }
        return Math.max(1, end - start);
    }

    /**
     * Returns the UTF-16 char length of the trailing word/clause to remove on Backspace
     * left-swipe. Deletes trailing horizontal whitespace plus one Latin word, or up to
     * 4 contiguous CJK characters / punctuation cluster, without crossing newlines.
     */
    static int trailingWordLength(CharSequence text) {
        if (text == null || text.length() == 0) {
            return 0;
        }
        int len = text.length();
        if (text.charAt(len - 1) == '\n') {
            return 1;
        }
        int pos = len;
        // Skip trailing spaces/tabs first.
        while (pos > 0 && (text.charAt(pos - 1) == ' ' || text.charAt(pos - 1) == '\t')) {
            pos--;
        }
        if (pos == 0 || text.charAt(pos - 1) == '\n') {
            return len - pos;
        }
        int lastCp = Character.codePointBefore(text, pos);
        if (isLatinWordChar(lastCp)) {
            while (pos > 0) {
                int cp = Character.codePointBefore(text, pos);
                if (!isLatinWordChar(cp)) {
                    break;
                }
                pos -= Character.charCount(cp);
            }
            return len - pos;
        }
        if (isCjkIdeograph(lastCp)) {
            int deletedCjk = 0;
            while (pos > 0 && deletedCjk < 4) {
                int cp = Character.codePointBefore(text, pos);
                if (!isCjkIdeograph(cp)) {
                    break;
                }
                pos -= Character.charCount(cp);
                deletedCjk++;
            }
            return len - pos;
        }
        // Punctuation or emoji: delete one full grapheme cluster (plus any skipped spaces).
        int grapheme = trailingGraphemeLength(text.subSequence(0, pos));
        return (len - pos) + grapheme;
    }

    private static boolean isVariationSelector(int cp) {
        return cp == 0xFE0E || cp == 0xFE0F;
    }

    private static boolean isEmojiModifier(int cp) {
        return cp >= 0x1F3FB && cp <= 0x1F3FF;
    }

    private static boolean isRegionalIndicator(int cp) {
        return cp >= 0x1F1E6 && cp <= 0x1F1FF;
    }

    private static boolean isLatinWordChar(int cp) {
        return (cp >= 'a' && cp <= 'z')
                || (cp >= 'A' && cp <= 'Z')
                || (cp >= '0' && cp <= '9')
                || cp == '\''
                || cp == '_';
    }

    private static boolean isCjkIdeograph(int cp) {
        return (cp >= 0x4E00 && cp <= 0x9FFF)
                || (cp >= 0x3400 && cp <= 0x4DBF)
                || (cp >= 0x20000 && cp <= 0x2A6DF);
    }
}
