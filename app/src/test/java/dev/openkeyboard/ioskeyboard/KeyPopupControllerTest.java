package dev.openkeyboard.ioskeyboard;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.Test;

class KeyPopupControllerTest {

    private static KeyboardKey letterKey(String label) {
        return new KeyboardKey(label, label, KeyAction.CHARACTER, 1f);
    }

    @Test
    void showsUpdatesAndDismissesCleanly() {
        KeyPopupController controller = new KeyPopupController();
        KeyboardKey a = letterKey("a");
        KeyboardKey s = letterKey("s");

        assertEquals(KeyPopupController.Command.Kind.SHOW,
                controller.onPress(a, KeyboardMode.LETTERS).kind);
        // Re-entering the same label while showing is a NOOP.
        assertEquals(KeyPopupController.Command.Kind.NOOP,
                controller.onMoveTo(a, KeyboardMode.LETTERS).kind);
        // Moving to a different letter emits UPDATE.
        assertEquals(KeyPopupController.Command.Kind.UPDATE,
                controller.onMoveTo(s, KeyboardMode.LETTERS).kind);
        // External dismiss resets state so pressing "s" again emits SHOW, not NOOP.
        assertEquals(KeyPopupController.Command.Kind.HIDE,
                controller.onDismiss().kind);
        assertEquals(KeyPopupController.Command.Kind.SHOW,
                controller.onPress(s, KeyboardMode.LETTERS).kind);
    }

    @Test
    void hidesForNonCharacterKeysAndNonLetterModes() {
        KeyPopupController controller = new KeyPopupController();
        KeyboardKey a = letterKey("a");
        KeyboardKey backspace = new KeyboardKey("delete", null, KeyAction.BACKSPACE, 1.4f);

        assertEquals(KeyPopupController.Command.Kind.NOOP,
                controller.onPress(a, KeyboardMode.NUMBERS).kind);
        assertEquals(KeyPopupController.Command.Kind.SHOW,
                controller.onPress(a, KeyboardMode.LETTERS).kind);
        assertEquals(KeyPopupController.Command.Kind.HIDE,
                controller.onMoveTo(backspace, KeyboardMode.LETTERS).kind);
    }
}
