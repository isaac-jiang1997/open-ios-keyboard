package dev.openkeyboard.ioskeyboard;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Locale;

/**
 * iOS-style long-press variant alternatives for punctuation, symbols, and accented letters.
 */
final class KeyAlternatives {
    private KeyAlternatives() {
    }

    static List<String> forKey(KeyboardKey key, InputLanguage language, KeyboardMode mode) {
        if (key == null) {
            return Collections.emptyList();
        }
        if (key.action == KeyAction.PUNCTUATION_PICKER && "，。?!".equals(key.label)) {
            return Arrays.asList("，", "。", "？", "！", "、", "……", "“”");
        }
        if (key.action != KeyAction.CHARACTER || key.output == null || key.output.isEmpty()) {
            return Collections.emptyList();
        }
        String out = key.output;
        if (".".equals(out)) {
            return language == InputLanguage.CHINESE
                    ? Arrays.asList(".", "。", "……", ".com", ".cn")
                    : Arrays.asList(".", "...", ".com", ".net", ".org");
        }
        if ("。".equals(out)) {
            return Arrays.asList("。", "……", "·", ".");
        }
        if (",".equals(out)) {
            return Arrays.asList(",", "，", "、", ";");
        }
        if ("，".equals(out)) {
            return Arrays.asList("，", "、", "；", "：", ",");
        }
        if ("?".equals(out) || "？".equals(out)) {
            return Arrays.asList(out, "?".equals(out) ? "？" : "?", "¿");
        }
        if ("!".equals(out) || "！".equals(out)) {
            return Arrays.asList(out, "!".equals(out) ? "！" : "!", "¡");
        }
        if ("-".equals(out)) {
            return Arrays.asList("-", "—", "–", "•", "_");
        }
        if ("'".equals(out)) {
            return Arrays.asList("'", "’", "‘", "`");
        }
        if ("\"".equals(out) || "“".equals(out) || "”".equals(out)) {
            return Arrays.asList("“”", "\"", "《》", "「」", "【】");
        }
        if ("$".equals(out) || "¥".equals(out)) {
            return Arrays.asList("¥", "$", "€", "£", "₩");
        }
        if ("%".equals(out)) {
            return Arrays.asList("%", "‰", "°", "℃");
        }
        if ("0".equals(out)) {
            return Arrays.asList("0", "°");
        }
        if (mode == KeyboardMode.LETTERS && language == InputLanguage.ENGLISH && out.length() == 1) {
            boolean upper = Character.isUpperCase(out.charAt(0));
            char lower = Character.toLowerCase(out.charAt(0));
            List<String> accents = englishAccents(lower);
            if (!accents.isEmpty()) {
                if (!upper) {
                    return accents;
                }
                String[] upperArr = new String[accents.size()];
                for (int i = 0; i < accents.size(); i++) {
                    upperArr[i] = accents.get(i).toUpperCase(Locale.ROOT);
                }
                return Arrays.asList(upperArr);
            }
        }
        return Collections.emptyList();
    }

    private static List<String> englishAccents(char lower) {
        switch (lower) {
            case 'a':
                return Arrays.asList("a", "à", "á", "â", "ä", "æ", "ã", "å", "ā");
            case 'e':
                return Arrays.asList("e", "è", "é", "ê", "ë", "ē");
            case 'i':
                return Arrays.asList("i", "ì", "í", "î", "ï", "ī");
            case 'o':
                return Arrays.asList("o", "ò", "ó", "ô", "ö", "ō", "ø");
            case 'u':
                return Arrays.asList("u", "ù", "ú", "û", "ü", "ū");
            case 'n':
                return Arrays.asList("n", "ñ", "ń");
            case 'c':
                return Arrays.asList("c", "ç", "ć");
            case 's':
                return Arrays.asList("s", "ß", "ś", "š");
            default:
                return Collections.emptyList();
        }
    }
}
