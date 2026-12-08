package dev.openkeyboard.ioskeyboard;

import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import org.junit.jupiter.api.Test;

import java.util.Arrays;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class DynamicHitTargetTest {

    @Test
    void pinyinPhonotacticsBoostLegalContinuations() {
        float[] afterQ = DynamicHitTarget.nextLetterBiases(InputLanguage.CHINESE, "q");
        // In Mandarin pinyin, 'q' can only be followed by 'i' or 'u'.
        assertTrue(afterQ['i' - 'a'] >= 0.9f);
        assertTrue(afterQ['u' - 'a'] >= 0.9f);
        assertEquals(0f, afterQ['a' - 'a']);
        assertEquals(0f, afterQ['s' - 'a']);

        float[] afterNi = DynamicHitTarget.nextLetterBiases(InputLanguage.CHINESE, "ni");
        // 'ni' is complete and can extend to 'n'/'a'/'e'/'u' or start a new syllable ('h').
        assertTrue(afterNi['n' - 'a'] >= 0.6f);
        assertTrue(afterNi['h' - 'a'] >= 0.3f);
        assertEquals(0f, afterNi['v' - 'a']);
    }

    @Test
    void englishBigramsAndTrigramsBoostLikelyLetters() {
        float[] afterQ = DynamicHitTarget.nextLetterBiases(InputLanguage.ENGLISH, "q");
        assertTrue(afterQ['u' - 'a'] >= 0.8f);
        assertEquals(0f, afterQ['z' - 'a']);

        float[] afterTh = DynamicHitTarget.nextLetterBiases(InputLanguage.ENGLISH, "th");
        assertTrue(afterTh['e' - 'a'] >= 0.9f);
        assertTrue(afterTh['a' - 'a'] >= 0.9f);
        assertTrue(afterTh['e' - 'a'] > afterTh['w' - 'a']);
    }

    @Test
    void weightedHitResolverPreservesCenterHitsAndRescuesBorderlineTouches() {
        KeyHitResolver.KeyRef keyW = new KeyHitResolver.KeyRef(0, 0f, 0f, 100f, 100f, false, 'w' - 'a');
        KeyHitResolver.KeyRef keyE = new KeyHitResolver.KeyRef(1, 110f, 0f, 210f, 100f, false, 'e' - 'a');
        List<KeyHitResolver.KeyRef> keys = Arrays.asList(keyW, keyE);
        float[] biases = DynamicHitTarget.nextLetterBiases(InputLanguage.ENGLISH, "th");

        // Dead-center touch on 'w' MUST stay 'w' even though 'e' is strongly boosted.
        assertEquals(0, KeyHitResolver.hitWeighted(keys, 50f, 50f, -1, 0f, 40f, biases, 8f));

        // Touch in the gap slightly closer to 'w' (x = 104, dist to w=4, dist to e=6)
        // resolves to 'e' thanks to dynamic bias after "th".
        assertEquals(1, KeyHitResolver.hitWeighted(keys, 104f, 50f, -1, 0f, 40f, biases, 8f));
    }

    @Property
    void nextLetterBiasesNeverThrowsAndStaysNormalized(
            @ForAll InputLanguage language,
            @ForAll String prefix
    ) {
        float[] biases = DynamicHitTarget.nextLetterBiases(language, prefix);
        assertNotNull(biases);
        assertEquals(26, biases.length);
        for (float b : biases) {
            assertTrue(b >= 0f && b <= 1f);
        }
    }
}
