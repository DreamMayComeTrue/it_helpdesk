package com.rootcause.fixdesk.common;

/**
 * White space as Unicode knows it. {@code String.trim()} and {@code @NotBlank}
 * only know the characters up to U+0020, so a no-break space (U+00A0), an
 * ideographic space (U+3000) or a zero-width space (U+200B) passes them as if
 * something had been typed. Text that must hold something a person can read is
 * stripped with this class first, and is missing when nothing is left.
 */
public final class UnicodeText {

    private UnicodeText() {
    }

    /**
     * True for a character that shows nothing on the page: white space and separators of
     * any script, control characters, the format characters (direction marks, embeddings and
     * isolates, invisible operators, the zero-width characters, tags), and the few marks,
     * letters and symbols that are drawn as nothing or as an empty space.
     *
     * <p>This decides only what is cut from the two ends of a text and whether anything is
     * left. A joiner or a selector between two visible characters is never touched.
     */
    public static boolean isBlank(int codePoint) {
        if (Character.isWhitespace(codePoint) || Character.isSpaceChar(codePoint)
                || Character.isISOControl(codePoint)) {
            return true;
        }
        // General category Cf: left-to-right and right-to-left marks, the Arabic letter mark,
        // U+202A to U+202E, U+2066 to U+2069, U+2061 to U+2064, the tag characters.
        if (Character.getType(codePoint) == Character.FORMAT) {
            return true;
        }
        return switch (codePoint) {
            // Soft hyphen, Mongolian vowel separator, zero-width space, non-joiner and joiner,
            // word joiner, zero-width no-break space.
            case 0x00AD, 0x180E, 0x200B, 0x200C, 0x200D, 0x2060, 0xFEFF -> true;
            // Hangul fillers and the empty braille pattern: letters and a symbol with nothing to see.
            case 0x115F, 0x1160, 0x3164, 0xFFA0, 0x2800 -> true;
            // Combining grapheme joiner and the emoji variation selector: marks, not format
            // characters, that draw nothing by themselves.
            case 0x034F, 0xFE0F -> true;
            default -> false;
        };
    }

    /**
     * The text without the blank characters at its start and at its end. What stands
     * between two visible characters is kept as it is.
     *
     * @return never null: "" for null and for text that holds nothing visible
     */
    public static String strip(String text) {
        if (text == null) {
            return "";
        }
        int start = 0;
        int end = text.length();
        while (start < end) {
            int codePoint = text.codePointAt(start);
            if (!isBlank(codePoint)) {
                break;
            }
            start += Character.charCount(codePoint);
        }
        while (end > start) {
            int codePoint = text.codePointBefore(end);
            if (!isBlank(codePoint)) {
                break;
            }
            end -= Character.charCount(codePoint);
        }
        return text.substring(start, end);
    }

    /** True for null and for text in which nothing is visible. */
    public static boolean isBlank(String text) {
        return strip(text).isEmpty();
    }
}
