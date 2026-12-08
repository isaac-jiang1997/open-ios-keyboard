package dev.openkeyboard.ioskeyboard;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import android.text.InputType;
import android.view.inputmethod.EditorInfo;

import org.junit.jupiter.api.Test;

class EditorInputPolicyTest {

    @Test
    void passwordEmailAndUriDisableAutoCapitalizeAndLearning() {
        EditorInputPolicy password = EditorInputPolicy.fromFlags(
                InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD,
                EditorInfo.IME_ACTION_DONE);
        assertTrue(password.forceEnglish);
        assertTrue(password.suppressCandidates);
        assertFalse(password.allowLearning);
        assertFalse(password.allowAutoCapitalize);
        assertFalse(EditorInputPolicy.shouldAutoCapitalize(password, InputLanguage.ENGLISH, "", 0));

        EditorInputPolicy email = EditorInputPolicy.fromFlags(
                InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS,
                EditorInfo.IME_ACTION_NEXT);
        assertTrue(email.forceEnglish);
        assertFalse(email.allowLearning);
        assertFalse(email.allowAutoCapitalize);
        assertFalse(EditorInputPolicy.shouldAutoCapitalize(email, InputLanguage.ENGLISH, "", 0));

        EditorInputPolicy uri = EditorInputPolicy.fromFlags(
                InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI,
                EditorInfo.IME_ACTION_GO);
        assertTrue(uri.forceEnglish);
        assertFalse(uri.allowAutoCapitalize);
        assertFalse(EditorInputPolicy.shouldAutoCapitalize(uri, InputLanguage.ENGLISH, "", 0));
    }

    @Test
    void numberAndPhoneFieldsForceNumberPad() {
        EditorInputPolicy phone = EditorInputPolicy.fromFlags(
                InputType.TYPE_CLASS_PHONE, EditorInfo.IME_ACTION_DONE);
        assertTrue(phone.forceNumberPad);
        assertFalse(phone.allowAutoCapitalize);
        assertFalse(phone.allowLearning);
    }

    @Test
    void englishAutoCapitalizeFollowsIosSentenceRules() {
        EditorInputPolicy normal = EditorInputPolicy.fromFlags(
                InputType.TYPE_CLASS_TEXT, EditorInfo.IME_ACTION_SEND);
        assertTrue(normal.allowAutoCapitalize);
        assertTrue(normal.performEditorAction);
        assertEquals(EditorInfo.IME_ACTION_SEND, normal.editorAction);

        // Start of field and after newline -> capitalize
        assertTrue(EditorInputPolicy.shouldAutoCapitalize(normal, InputLanguage.ENGLISH, "", 0));
        assertTrue(EditorInputPolicy.shouldAutoCapitalize(normal, InputLanguage.ENGLISH, "Hi\n", 0));

        // Bare period without trailing space (e.g. "v0." or "github.") -> do NOT capitalize
        assertFalse(EditorInputPolicy.shouldAutoCapitalize(normal, InputLanguage.ENGLISH, "Hello.", 0));
        assertFalse(EditorInputPolicy.shouldAutoCapitalize(normal, InputLanguage.ENGLISH, "github.", 0));

        // Period/exclamation/question followed by space -> capitalize
        assertTrue(EditorInputPolicy.shouldAutoCapitalize(normal, InputLanguage.ENGLISH, "Hello. ", 0));
        assertTrue(EditorInputPolicy.shouldAutoCapitalize(normal, InputLanguage.ENGLISH, "Wait! ", 0));
        assertTrue(EditorInputPolicy.shouldAutoCapitalize(normal, InputLanguage.ENGLISH, "Really? ", 0));

        // Mid-sentence space or letters -> do NOT capitalize
        assertFalse(EditorInputPolicy.shouldAutoCapitalize(normal, InputLanguage.ENGLISH, "Hello ", 0));
        assertFalse(EditorInputPolicy.shouldAutoCapitalize(normal, InputLanguage.ENGLISH, "Hel", 0));

        // Chinese mode -> never auto-shift
        assertFalse(EditorInputPolicy.shouldAutoCapitalize(normal, InputLanguage.CHINESE, "", 0));
        assertFalse(EditorInputPolicy.shouldAutoCapitalize(normal, InputLanguage.CHINESE, "Hello. ", 0));
    }
}
