package dev.openkeyboard.ioskeyboard;

import java.util.List;

interface ChineseInputEngine {
    final class SelectionResult {
        static final SelectionResult EMPTY = new SelectionResult("", false);

        final String committedText;
        final boolean hasRemainingComposition;

        SelectionResult(String committedText, boolean hasRemainingComposition) {
            this.committedText = committedText == null ? "" : committedText;
            this.hasRemainingComposition = hasRemainingComposition;
        }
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

    String consumePendingCommit();

    boolean backspace();

    SelectionResult selectCandidate(String text);

    SelectionResult selectBestCandidateOrRaw();

    String commitRaw();
}
