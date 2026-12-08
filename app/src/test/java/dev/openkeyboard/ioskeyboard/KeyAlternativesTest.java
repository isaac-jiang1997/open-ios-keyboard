package dev.openkeyboard.ioskeyboard;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class KeyAlternativesTest {

    @Test
    void nineKeyPunctuationKeyOffersFullPunctuationVariants() {
        KeyboardKey punct = new KeyboardKey("，。?!", "", KeyAction.PUNCTUATION_PICKER, 1f);
        List<String> alts = KeyAlternatives.forKey(
                punct, InputLanguage.CHINESE, KeyboardMode.LETTERS);
        assertTrue(alts.contains("，"));
        assertTrue(alts.contains("。"));
        assertTrue(alts.contains("？"));
        assertTrue(alts.contains("！"));
        assertTrue(alts.contains("“”"));
    }

    @Test
    void englishPeriodOffersDomainAndEllipsisVariants() {
        KeyboardKey dot = new KeyboardKey(".", ".", KeyAction.CHARACTER, 1f);
        List<String> alts = KeyAlternatives.forKey(
                dot, InputLanguage.ENGLISH, KeyboardMode.NUMBERS);
        assertEquals(".", alts.get(0));
        assertTrue(alts.contains("..."));
        assertTrue(alts.contains(".com"));
        assertTrue(alts.contains(".org"));
    }

    @Test
    void englishLettersOfferCaseMatchedAccentsWhileChineseQwertyLettersDoNot() {
        KeyboardKey lowerE = new KeyboardKey("e", "e", KeyAction.CHARACTER, 1f);
        List<String> enLower = KeyAlternatives.forKey(
                lowerE, InputLanguage.ENGLISH, KeyboardMode.LETTERS);
        assertFalse(enLower.isEmpty());
        assertEquals("e", enLower.get(0));
        assertTrue(enLower.contains("é"));

        KeyboardKey upperE = new KeyboardKey("E", "E", KeyAction.CHARACTER, 1f);
        List<String> enUpper = KeyAlternatives.forKey(
                upperE, InputLanguage.ENGLISH, KeyboardMode.LETTERS);
        assertFalse(enUpper.isEmpty());
        assertEquals("E", enUpper.get(0));
        assertTrue(enUpper.contains("É"));

        List<String> zhLower = KeyAlternatives.forKey(
                lowerE, InputLanguage.CHINESE, KeyboardMode.LETTERS);
        assertTrue(zhLower.isEmpty());
    }
}
