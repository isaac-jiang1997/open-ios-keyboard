package dev.openkeyboard.ioskeyboard;

import java.util.List;

interface ChineseInputEngine {
    interface UpdateListener {
        void onEngineSnapshotUpdated();
    }

    final class SelectionResult {
        static final SelectionResult EMPTY = new SelectionResult("", false);

        final String committedText;
        final boolean hasRemainingComposition;

        SelectionResult(String committedText, boolean hasRemainingComposition) {
            this.committedText = committedText == null ? "" : committedText;
            this.hasRemainingComposition = hasRemainingComposition;
        }
    }

    default void setUpdateListener(UpdateListener listener) {
    }

    default boolean isReady() {
        return true;
    }

    void setLayout(ChineseKeyboardLayout layout);

    void setLearningAllowed(boolean allowed);

    void reset();

    boolean hasComposition();

    String preedit();

    List<String> candidates();

    List<String> candidateAnnotations();

    void appendAsciiLetter(String letter);

    void appendNineKeyDigit(String digit);

    void appendSeparator();

    default void replaceNineKeyTokens(String tokens) {
        reset();
        if (tokens == null) {
            return;
        }
        for (int i = 0; i < tokens.length(); i++) {
            char c = tokens.charAt(i);
            if (c >= '2' && c <= '9') {
                appendNineKeyDigit(String.valueOf(c));
            } else if (c == '\'') {
                appendSeparator();
            }
        }
    }

    String consumePendingCommit();

    boolean backspace();

    SelectionResult selectCandidate(String text);

    SelectionResult selectBestCandidateOrRaw();

    String commitRaw();
}
