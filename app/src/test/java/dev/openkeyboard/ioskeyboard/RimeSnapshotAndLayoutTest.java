package dev.openkeyboard.ioskeyboard;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;

import org.junit.jupiter.api.Test;

class RimeSnapshotAndLayoutTest {

    @Test
    void snapshotPreservesOriginalRimeRawIndicesAcrossDeduplicationGaps() {
        String sep = "\u001f";
        String[] wire = new String[]{
                "",
                "ni hao",
                "你好" + sep + "ni hao" + sep + "0",
                "拟好" + sep + "ni hao" + sep + "3",
                "尼豪" + sep + "" + sep + "7"
        };
        RimeNativeBridge.Snapshot snapshot = RimeNativeBridge.parseSnapshot(wire);
        assertEquals("", snapshot.commit);
        assertEquals("ni hao", snapshot.preedit);
        assertEquals(3, snapshot.candidates.size());
        assertEquals(0, snapshot.rawIndexFor("你好"));
        assertEquals(3, snapshot.rawIndexFor("拟好"));
        assertEquals(7, snapshot.rawIndexFor("尼豪"));
        assertEquals(-1, snapshot.rawIndexFor("不存在"));
        assertEquals(3, snapshot.rawIndexAt(1));
    }

    @Test
    void emojiLayoutContainsOnlyValidEmojiCharactersInGridRows() {
        List<List<KeyboardKey>> rows = IosKeyboardLayout.rows(
                KeyboardMode.EMOJI, false, false,
                InputLanguage.CHINESE, ChineseKeyboardLayout.NINE_KEY, false);
        assertTrue(rows.size() >= 20);
        for (int r = 0; r < rows.size() - 1; r++) {
            for (KeyboardKey key : rows.get(r)) {
                assertFalse("得".equals(key.label));
                assertFalse("+".equals(key.label));
                assertFalse("✖".equals(key.label));
            }
        }
    }
}
