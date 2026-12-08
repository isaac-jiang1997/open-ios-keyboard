package dev.openkeyboard.ioskeyboard;

import android.text.InputType;
import android.view.inputmethod.EditorInfo;

/**
 * Maps an {@link EditorInfo} to keyboard layout, learning, and enter-key policy.
 */
final class EditorInputPolicy {
    final boolean forceNumberPad;
    final boolean forceEnglish;
    final boolean suppressCandidates;
    final boolean allowLearning;
    final boolean allowAutoCapitalize;
    final boolean performEditorAction;
    final int editorAction;
    final boolean sendNewline;

    private EditorInputPolicy(
            boolean forceNumberPad,
            boolean forceEnglish,
            boolean suppressCandidates,
            boolean allowLearning,
            boolean allowAutoCapitalize,
            boolean performEditorAction,
            int editorAction,
            boolean sendNewline
    ) {
        this.forceNumberPad = forceNumberPad;
        this.forceEnglish = forceEnglish;
        this.suppressCandidates = suppressCandidates;
        this.allowLearning = allowLearning;
        this.allowAutoCapitalize = allowAutoCapitalize;
        this.performEditorAction = performEditorAction;
        this.editorAction = editorAction;
        this.sendNewline = sendNewline;
    }

    static EditorInputPolicy from(EditorInfo info) {
        if (info == null) {
            return new EditorInputPolicy(
                    false, false, false, false, false, false, EditorInfo.IME_ACTION_NONE, true);
        }
        return fromFlags(info.inputType, info.imeOptions);
    }

    static EditorInputPolicy fromFlags(int inputType, int imeOptions) {
        int clazz = inputType & InputType.TYPE_MASK_CLASS;
        int variation = inputType & InputType.TYPE_MASK_VARIATION;
        int action = imeOptions & EditorInfo.IME_MASK_ACTION;
        boolean noEnterAction = (imeOptions & EditorInfo.IME_FLAG_NO_ENTER_ACTION) != 0;
        boolean noPersonalizedLearning =
                (imeOptions & EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING) != 0;

        boolean password = isPassword(clazz, variation);
        boolean email = isEmail(clazz, variation);
        boolean uri = isUri(clazz, variation);
        boolean numberPad = clazz == InputType.TYPE_CLASS_NUMBER
                || clazz == InputType.TYPE_CLASS_PHONE
                || clazz == InputType.TYPE_CLASS_DATETIME;
        boolean sensitiveText = password || email || uri
                || (clazz == InputType.TYPE_CLASS_TEXT && (
                variation == InputType.TYPE_TEXT_VARIATION_PERSON_NAME
                        || variation == InputType.TYPE_TEXT_VARIATION_POSTAL_ADDRESS));

        boolean allowLearning = !noPersonalizedLearning && !sensitiveText && !numberPad;
        boolean forceEnglish = password || email || uri;
        boolean suppressCandidates = password;
        // Never auto-capitalize passwords, email addresses, URIs, or number fields.
        boolean allowAutoCapitalize = !forceEnglish && !numberPad && !suppressCandidates;

        boolean isAction = action == EditorInfo.IME_ACTION_GO
                || action == EditorInfo.IME_ACTION_SEARCH
                || action == EditorInfo.IME_ACTION_SEND
                || action == EditorInfo.IME_ACTION_NEXT
                || action == EditorInfo.IME_ACTION_DONE;
        boolean performEditorAction = isAction && !noEnterAction;
        boolean sendNewline = !performEditorAction;

        return new EditorInputPolicy(
                numberPad,
                forceEnglish,
                suppressCandidates,
                allowLearning,
                allowAutoCapitalize,
                performEditorAction,
                action,
                sendNewline);
    }

    /**
     * Pure iOS-style sentence-start auto-capitalization rule:
     * - Disabled in non-English modes or password/email/URI/number fields.
     * - Enabled at start of field, after newline, after sentence-ending punctuation
     *   followed by whitespace (e.g. ". ", "! ", "? "), or when the editor explicitly
     *   requests capitalization via {@code cursorCapsMode}.
     * - Disabled immediately after a bare period with no space (e.g. "v0." or "github.").
     */
    static boolean shouldAutoCapitalize(
            EditorInputPolicy policy,
            InputLanguage language,
            CharSequence textBeforeCursor,
            int cursorCapsMode
    ) {
        if (policy == null || !policy.allowAutoCapitalize || language != InputLanguage.ENGLISH) {
            return false;
        }
        if (cursorCapsMode != 0) {
            return true;
        }
        if (textBeforeCursor == null || textBeforeCursor.length() == 0) {
            return true;
        }
        int len = textBeforeCursor.length();
        char last = textBeforeCursor.charAt(len - 1);
        if (last == '\n') {
            return true;
        }
        if (last == ' ') {
            // Look past trailing spaces to check if preceded by sentence-ending punctuation.
            int i = len - 1;
            while (i > 0 && textBeforeCursor.charAt(i - 1) == ' ') {
                i--;
            }
            if (i == 0) {
                return true;
            }
            char prev = textBeforeCursor.charAt(i - 1);
            return prev == '.' || prev == '!' || prev == '?';
        }
        return false;
    }

    private static boolean isPassword(int clazz, int variation) {
        if (clazz == InputType.TYPE_CLASS_TEXT) {
            return variation == InputType.TYPE_TEXT_VARIATION_PASSWORD
                    || variation == InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD
                    || variation == InputType.TYPE_TEXT_VARIATION_WEB_PASSWORD;
        }
        return clazz == InputType.TYPE_CLASS_NUMBER
                && variation == InputType.TYPE_NUMBER_VARIATION_PASSWORD;
    }

    private static boolean isEmail(int clazz, int variation) {
        return clazz == InputType.TYPE_CLASS_TEXT
                && (variation == InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS
                || variation == InputType.TYPE_TEXT_VARIATION_WEB_EMAIL_ADDRESS);
    }

    private static boolean isUri(int clazz, int variation) {
        return clazz == InputType.TYPE_CLASS_TEXT
                && variation == InputType.TYPE_TEXT_VARIATION_URI;
    }
}
