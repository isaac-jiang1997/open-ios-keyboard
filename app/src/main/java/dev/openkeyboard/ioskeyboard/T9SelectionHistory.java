package dev.openkeyboard.ioskeyboard;

/**
 * Helpers for T9 selected-syllable history. After a character or phrase segment is chosen,
 * backspace should restore that segment's exact digits instead of dropping both the text
 * and the pinyin or desynchronizing multi-character selections.
 */
final class T9SelectionHistory {
    static final class Segment {
        final String text;
        final String pinyin;
        final String rawTokens;

        Segment(String text, String pinyin, String rawTokens) {
            this.text = text == null ? "" : text;
            this.pinyin = pinyin == null ? "" : pinyin;
            this.rawTokens = rawTokens == null ? "" : rawTokens;
        }
    }

    private T9SelectionHistory() {
    }

    static String lastSyllable(String history) {
        if (history == null || history.isEmpty()) {
            return "";
        }
        int lastSpace = history.lastIndexOf(' ');
        return lastSpace < 0 ? history : history.substring(lastSpace + 1);
    }

    static String dropLastSyllable(String history) {
        if (history == null || history.isEmpty()) {
            return "";
        }
        int lastSpace = history.lastIndexOf(' ');
        return lastSpace < 0 ? "" : history.substring(0, lastSpace);
    }

    static String prependDigits(String tokens, String pinyin) {
        String digits = T9PinyinDecoder.digitsForPinyin(pinyin);
        if (digits.isEmpty()) {
            return tokens == null ? "" : tokens;
        }
        if (tokens == null || tokens.isEmpty()) {
            return digits;
        }
        return digits + tokens;
    }

    static String prependRawTokens(String remainingTokens, String restoredTokens) {
        if (restoredTokens == null || restoredTokens.isEmpty()) {
            return remainingTokens == null ? "" : remainingTokens;
        }
        if (remainingTokens == null || remainingTokens.isEmpty()) {
            return restoredTokens;
        }
        return restoredTokens + remainingTokens;
    }

    static int countDigits(String value) {
        if (value == null || value.isEmpty()) {
            return 0;
        }
        int count = 0;
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            if (c >= '2' && c <= '9') {
                count++;
            }
        }
        return count;
    }
}
