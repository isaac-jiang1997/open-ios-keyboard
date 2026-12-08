package dev.openkeyboard.ioskeyboard;

import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.constraints.IntRange;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class InlineAutofillClipMathTest {

    @Test
    void fullyVisibleChildReturnsUnclipped() {
        InlineAutofillClipMath.ClipBox box = InlineAutofillClipMath.computeHorizontalClip(
                20, 120, 40, 0, 300);
        assertTrue(box.fullVisible);
        assertFalse(box.isEmpty());
    }

    @Test
    void partiallyClippedLeftAndRightReturnsExactLocalBounds() {
        // Child [10, 130) inside viewport [50, 300) -> local [40, 120)
        InlineAutofillClipMath.ClipBox leftClip = InlineAutofillClipMath.computeHorizontalClip(
                10, 120, 40, 50, 300);
        assertFalse(leftClip.fullVisible);
        assertEquals(40, leftClip.left);
        assertEquals(0, leftClip.top);
        assertEquals(120, leftClip.right);
        assertEquals(40, leftClip.bottom);

        // Child [220, 340) inside viewport [0, 300) -> local [0, 80)
        InlineAutofillClipMath.ClipBox rightClip = InlineAutofillClipMath.computeHorizontalClip(
                220, 120, 40, 0, 300);
        assertFalse(rightClip.fullVisible);
        assertEquals(0, rightClip.left);
        assertEquals(80, rightClip.right);
        assertEquals(40, rightClip.bottom);
    }

    @Test
    void offscreenChildrenReturnEmptyClipBox() {
        assertTrue(InlineAutofillClipMath.computeHorizontalClip(0, 80, 40, 100, 400).isEmpty());
        assertTrue(InlineAutofillClipMath.computeHorizontalClip(400, 80, 40, 100, 400).isEmpty());
        assertTrue(InlineAutofillClipMath.computeHorizontalClip(50, 0, 40, 0, 400).isEmpty());
    }

    @Test
    void displayPriorityShowsAutofillInIdleAndPasswordModesButYieldsToComposing() {
        // Normal or password field with autofill ready -> show!
        assertTrue(InlineAutofillClipMath.shouldShowInlineAutofill(true, false, false, false, false));
        // No autofill suggestions -> hide
        assertFalse(InlineAutofillClipMath.shouldShowInlineAutofill(false, false, false, false, false));
        // Active Chinese composition -> yield to Chinese candidates
        assertFalse(InlineAutofillClipMath.shouldShowInlineAutofill(true, false, false, true, false));
        // Active undo chip, punctuation picker, or Emoji panel -> yield
        assertFalse(InlineAutofillClipMath.shouldShowInlineAutofill(true, true, false, false, false));
        assertFalse(InlineAutofillClipMath.shouldShowInlineAutofill(true, false, true, false, false));
        assertFalse(InlineAutofillClipMath.shouldShowInlineAutofill(true, false, false, false, true));
    }

    @Property
    void clipBoundsStayWithinChildDimensions(
            @ForAll @IntRange(min = -500, max = 1500) int childLeft,
            @ForAll @IntRange(min = 1, max = 600) int childWidth,
            @ForAll @IntRange(min = 1, max = 100) int childHeight,
            @ForAll @IntRange(min = 0, max = 1000) int viewportLeft,
            @ForAll @IntRange(min = 1, max = 800) int viewportWidth
    ) {
        InlineAutofillClipMath.ClipBox box = InlineAutofillClipMath.computeHorizontalClip(
                childLeft, childWidth, childHeight, viewportLeft, viewportLeft + viewportWidth);
        if (!box.fullVisible && !box.isEmpty()) {
            assertTrue(box.left >= 0 && box.left < box.right && box.right <= childWidth);
            assertEquals(0, box.top);
            assertEquals(childHeight, box.bottom);
        }
    }
}
