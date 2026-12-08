package dev.openkeyboard.ioskeyboard;

import android.content.Context;

import java.util.Collections;
import java.util.List;
import java.util.Locale;

final class LegacyPinyinInputEngine implements ChineseInputEngine {
    private final PinyinEngine pinyinEngine;
    private final StringBuilder composing = new StringBuilder();
    private ChineseKeyboardLayout layout = ChineseKeyboardLayout.NINE_KEY;
    private boolean learningAllowed = true;

    LegacyPinyinInputEngine(Context context) {
        pinyinEngine = PinyinEngine.getInstance(context);
    }

    @Override
    public void setLayout(ChineseKeyboardLayout layout) {
        this.layout = layout == null ? ChineseKeyboardLayout.NINE_KEY : layout;
    }

    @Override
    public void setLearningAllowed(boolean allowed) {
        learningAllowed = allowed;
    }

    @Override
    public void reset() {
        composing.setLength(0);
    }

    @Override
    public boolean hasComposition() {
        return composing.length() > 0;
    }

    @Override
    public String preedit() {
        return composing.toString();
    }

    @Override
    public List<String> candidates() {
        if (composing.length() == 0) {
            return Collections.emptyList();
        }
        if (layout == ChineseKeyboardLayout.NINE_KEY) {
            return pinyinEngine.candidatesForNineKey(composing.toString(), learningAllowed);
        }
        return pinyinEngine.candidates(composing.toString(), learningAllowed);
    }

    @Override
    public List<String> candidateAnnotations() {
        return Collections.emptyList();
    }

    @Override
    public void appendAsciiLetter(String letter) {
        if (letter == null || letter.length() != 1) {
            return;
        }
        composing.append(letter.toLowerCase(Locale.US));
    }

    @Override
    public void appendNineKeyDigit(String digit) {
        if (digit == null || digit.length() != 1) {
            return;
        }
        char c = digit.charAt(0);
        if (c >= '2' && c <= '9') {
            composing.append(c);
        }
    }

    @Override
    public void appendSeparator() {
        if (composing.length() > 0 && composing.charAt(composing.length() - 1) != '\'') {
            composing.append('\'');
        }
    }

    @Override
    public String consumePendingCommit() {
        return "";
    }

    @Override
    public boolean backspace() {
        if (composing.length() == 0) {
            return false;
        }
        composing.deleteCharAt(composing.length() - 1);
        return true;
    }

    @Override
    public SelectionResult selectCandidate(String text) {
        if (text == null || text.isEmpty()) {
            return new SelectionResult(commitRaw(), false);
        }
        if (learningAllowed) {
            pinyinEngine.recordSelection(composing.toString(), text);
        }
        reset();
        return new SelectionResult(text, false);
    }

    @Override
    public SelectionResult selectBestCandidateOrRaw() {
        if (composing.length() == 0) {
            return SelectionResult.EMPTY;
        }
        List<String> currentCandidates = candidates();
        if (currentCandidates.isEmpty()) {
            return new SelectionResult(commitRaw(), false);
        }
        return selectCandidate(currentCandidates.get(0));
    }

    @Override
    public String commitRaw() {
        String raw = composing.toString();
        reset();
        return raw;
    }
}
