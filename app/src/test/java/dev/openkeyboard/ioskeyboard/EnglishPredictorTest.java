package dev.openkeyboard.ioskeyboard;

import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import org.junit.jupiter.api.Test;

import java.util.Arrays;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class EnglishPredictorTest {
    private static EnglishPredictor samplePredictor() {
        List<EnglishPredictor.WordEntry> entries = Arrays.asList(
                new EnglishPredictor.WordEntry("the", 50000),
                new EnglishPredictor.WordEntry("there", 45000),
                new EnglishPredictor.WordEntry("they", 44000),
                new EnglishPredictor.WordEntry("I", 48000),
                new EnglishPredictor.WordEntry("I'm", 46000),
                new EnglishPredictor.WordEntry("don't", 45500),
                new EnglishPredictor.WordEntry("hello", 42000),
                new EnglishPredictor.WordEntry("help", 40000),
                new EnglishPredictor.WordEntry("world", 39000),
                new EnglishPredictor.WordEntry("receive", 35000),
                new EnglishPredictor.WordEntry("important", 34000),
                new EnglishPredictor.WordEntry("cello", 20000),
                new EnglishPredictor.WordEntry("iPhone", 30000)
        );
        return new EnglishPredictor(entries);
    }

    @Test
    void directContractionsAndTyposAutoCorrectWithCasePreservation() {
        EnglishPredictor predictor = samplePredictor();

        EnglishPredictor.Prediction im = predictor.predict("im");
        assertTrue(im.autoCorrectPrimary);
        assertEquals("I'm", im.primarySuggestion());

        EnglishPredictor.Prediction dont = predictor.predict("DONT");
        assertTrue(dont.autoCorrectPrimary);
        assertEquals("DON'T", dont.primarySuggestion());

        EnglishPredictor.Prediction teh = predictor.predict("Teh");
        assertTrue(teh.autoCorrectPrimary);
        assertEquals("The", teh.primarySuggestion());

        EnglishPredictor.Prediction recieve = predictor.predict("recieve");
        assertTrue(recieve.autoCorrectPrimary);
        assertEquals("receive", recieve.primarySuggestion());
    }

    @Test
    void prefixCompletionsDoNotForceAutoCorrect() {
        EnglishPredictor predictor = samplePredictor();

        EnglishPredictor.Prediction hel = predictor.predict("hel");
        assertFalse(hel.autoCorrectPrimary);
        assertEquals(2, hel.suggestions.size());
        assertEquals("hello", hel.suggestions.get(0));
        assertEquals("help", hel.suggestions.get(1));
    }

    @Test
    void fuzzyDistanceOnePrefersQwertyAdjacentMistype() {
        EnglishPredictor predictor = samplePredictor();

        // 'g' is adjacent to 'h' on QWERTY, so "gello" recovers "hello" over "cello".
        EnglishPredictor.Prediction gello = predictor.predict("gello");
        assertTrue(gello.autoCorrectPrimary);
        assertEquals("hello", gello.primarySuggestion());

        // Transposition "wrold" -> "world"
        EnglishPredictor.Prediction wrold = predictor.predict("wrold");
        assertTrue(wrold.autoCorrectPrimary);
        assertEquals("world", wrold.primarySuggestion());
    }

    @Test
    void preservesCanonicalProperNounCasing() {
        EnglishPredictor predictor = samplePredictor();
        EnglishPredictor.Prediction iphone = predictor.predict("iphone");
        assertEquals("iPhone", iphone.primarySuggestion());
        assertFalse(iphone.autoCorrectPrimary);
    }

    @Test
    void extractsTrailingEnglishWordAndSkipsUrlsEmailsAndIdentifiers() {
        assertEquals("hello", EnglishPredictor.extractTrailingEnglishWord("Say hello"));
        assertEquals("don't", EnglishPredictor.extractTrailingEnglishWord("I don't"));
        assertEquals("", EnglishPredictor.extractTrailingEnglishWord("https://example.com"));
        assertEquals("", EnglishPredictor.extractTrailingEnglishWord("user@gmail"));
        assertEquals("", EnglishPredictor.extractTrailingEnglishWord("my_var"));
        assertEquals("", EnglishPredictor.extractTrailingEnglishWord("v2alpha"));
        assertEquals("", EnglishPredictor.extractTrailingEnglishWord("hello "));
    }

    @Test
    void damerauLevenshteinAtMostOneCoversAllEditTypes() {
        assertEquals(0, EnglishPredictor.damerauLevenshteinAtMostOne("hello", "hello"));
        assertEquals(1, EnglishPredictor.damerauLevenshteinAtMostOne("hello", "helo"));
        assertEquals(1, EnglishPredictor.damerauLevenshteinAtMostOne("hello", "helllo"));
        assertEquals(1, EnglishPredictor.damerauLevenshteinAtMostOne("hello", "gello"));
        assertEquals(1, EnglishPredictor.damerauLevenshteinAtMostOne("the", "teh"));
        assertEquals(2, EnglishPredictor.damerauLevenshteinAtMostOne("hello", "world"));
    }

    @Property
    void predictAndExtractNeverThrowOnArbitraryStrings(@ForAll String input) {
        EnglishPredictor predictor = samplePredictor();
        String token = EnglishPredictor.extractTrailingEnglishWord(input);
        assertNotNull(token);
        EnglishPredictor.Prediction prediction = predictor.predict(input);
        assertNotNull(prediction);
        assertNotNull(prediction.suggestions);
    }
}
