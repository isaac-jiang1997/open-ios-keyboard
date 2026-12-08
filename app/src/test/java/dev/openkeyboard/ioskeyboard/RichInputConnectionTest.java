package dev.openkeyboard.ioskeyboard;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class RichInputConnectionTest {

    @Test
    void trailingGraphemeLengthHandlesSimpleAndCompositeUnicode() {
        assertEquals(0, RichInputConnection.trailingGraphemeLength(""));
        assertEquals(1, RichInputConnection.trailingGraphemeLength("hello"));
        assertEquals(1, RichInputConnection.trailingGraphemeLength("你好"));
        // Single supplementary code point (surrogate pair = 2 UTF-16 chars)
        assertEquals(2, RichInputConnection.trailingGraphemeLength("hi😂"));
        // Heart with variation selector U+2764 U+FE0F
        String redHeart = "\u2764\uFE0F";
        assertEquals(redHeart.length(), RichInputConnection.trailingGraphemeLength("love" + redHeart));
        // Skin-tone modifier thumbs up
        String thumbsMedium = "\uD83D\uDC4D\uD83C\uDFFD";
        assertEquals(thumbsMedium.length(), RichInputConnection.trailingGraphemeLength("ok " + thumbsMedium));
        // ZWJ family sequence (👨‍👩‍👧‍👦)
        String family = "\uD83D\uDC68\u200D\uD83D\uDC69\u200D\uD83D\uDC67\u200D\uD83D\uDC66";
        assertEquals(family.length(), RichInputConnection.trailingGraphemeLength("hi " + family));
        // Regional indicator flag pair (🇨🇳)
        String flagCn = "\uD83C\uDDE8\uD83C\uDDF3";
        String flagUs = "\uD83C\uDDFA\uD83C\uDDF8";
        assertEquals(flagCn.length(), RichInputConnection.trailingGraphemeLength(flagCn));
        // Two consecutive flags delete only the trailing flag
        assertEquals(flagUs.length(), RichInputConnection.trailingGraphemeLength(flagCn + flagUs));
    }

    @Test
    void trailingWordLengthHandlesLatinCjkSpacesAndNewlines() {
        assertEquals(0, RichInputConnection.trailingWordLength(""));
        assertEquals(5, RichInputConnection.trailingWordLength("hello world"));
        assertEquals(8, RichInputConnection.trailingWordLength("hello world   "));
        assertEquals(5, RichInputConnection.trailingWordLength("don't"));
        assertEquals(4, RichInputConnection.trailingWordLength("今天天气真不错"));
        assertEquals(2, RichInputConnection.trailingWordLength("hi 你好"));
        assertEquals(1, RichInputConnection.trailingWordLength("hello\n"));
        assertEquals(5, RichInputConnection.trailingWordLength("hello\nworld"));
    }

    @Test
    void selectionUpdateRespectsGraceWindowsAndDetectsRealCursorMoves() {
        RichInputConnection rich = new RichInputConnection();
        rich.markComposingStarting(1000L);

        // Transient (-1, -1) during 400ms grace does not abort composition.
        assertFalse(rich.shouldResetOnSelectionUpdate(3, 3, -1, -1, 1150L));
        // After grace window expires, (-1, -1) resets composition.
        assertTrue(rich.shouldResetOnSelectionUpdate(3, 3, -1, -1, 1500L));

        // Range selection always resets composition.
        rich.markComposingStarting(2000L);
        assertTrue(rich.shouldResetOnSelectionUpdate(1, 4, 0, 5, 2050L));

        // Cursor slightly past stale candidatesEnd within growth grace is tolerated.
        rich.markComposingStarting(3000L);
        assertFalse(rich.shouldResetOnSelectionUpdate(6, 6, 0, 5, 3100L));
        // Cursor past candidatesEnd after grace expires resets composition.
        assertTrue(rich.shouldResetOnSelectionUpdate(6, 6, 0, 5, 3400L));

        // Cursor moved BEFORE composing span resets immediately (genuine tap earlier in text).
        rich.markComposingStarting(4000L);
        assertTrue(rich.shouldResetOnSelectionUpdate(1, 1, 5, 10, 4050L));

        // Normal cursor inside composing span keeps composition alive.
        assertFalse(rich.shouldResetOnSelectionUpdate(8, 8, 5, 10, 4500L));
    }
}
