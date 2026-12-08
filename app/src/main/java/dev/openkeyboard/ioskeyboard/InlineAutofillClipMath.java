package dev.openkeyboard.ioskeyboard;

/**
 * Pure geometry and display-priority logic for Android 11+ inline autofill suggestions.
 * Separated from Android framework classes for deterministic JVM unit testing.
 */
final class InlineAutofillClipMath {
    static final class ClipBox {
        final boolean fullVisible;
        final int left;
        final int top;
        final int right;
        final int bottom;

        private ClipBox(boolean fullVisible, int left, int top, int right, int bottom) {
            this.fullVisible = fullVisible;
            this.left = left;
            this.top = top;
            this.right = right;
            this.bottom = bottom;
        }

        static ClipBox unclipped() {
            return new ClipBox(true, 0, 0, 0, 0);
        }

        static ClipBox empty() {
            return new ClipBox(false, 0, 0, 0, 0);
        }

        static ClipBox of(int left, int top, int right, int bottom) {
            return new ClipBox(false, left, top, right, bottom);
        }

        boolean isEmpty() {
            return !fullVisible && (right <= left || bottom <= top);
        }
    }

    private InlineAutofillClipMath() {
    }

    /**
     * Computes the local clip rect (in child coordinates) for a child {@code InlineContentView}
     * inside a horizontal scroll viewport {@code [viewportLeft, viewportRight]}.
     */
    static ClipBox computeHorizontalClip(
            int childLeft,
            int childWidth,
            int childHeight,
            int viewportLeft,
            int viewportRight
    ) {
        if (childWidth <= 0 || childHeight <= 0 || viewportRight <= viewportLeft) {
            return ClipBox.empty();
        }
        int childRight = childLeft + childWidth;
        if (childRight <= viewportLeft || childLeft >= viewportRight) {
            return ClipBox.empty();
        }
        int visLeft = Math.max(0, viewportLeft - childLeft);
        int visRight = Math.min(childWidth, viewportRight - childLeft);
        if (visRight <= visLeft) {
            return ClipBox.empty();
        }
        if (visLeft == 0 && visRight == childWidth) {
            return ClipBox.unclipped();
        }
        return ClipBox.of(visLeft, 0, visRight, childHeight);
    }

    /**
     * Determines whether inline autofill suggestions should occupy the candidate strip.
     * Notably allows display even in password fields ({@code suppressCandidates == true})
     * while yielding to active Chinese composition, undo delete chip, punctuation picker,
     * and the Emoji panel.
     */
    static boolean shouldShowInlineAutofill(
            boolean hasInlineSuggestions,
            boolean undoChipVisible,
            boolean punctuationPickerVisible,
            boolean isChineseComposing,
            boolean isEmojiMode
    ) {
        return hasInlineSuggestions
                && !undoChipVisible
                && !punctuationPickerVisible
                && !isChineseComposing
                && !isEmojiMode;
    }
}
