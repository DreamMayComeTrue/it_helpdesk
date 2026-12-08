package com.rootcause.fixdesk.report;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;

import com.rootcause.fixdesk.common.UnicodeText;

/**
 * Writes the export files. A ticket title is text somebody typed, and a
 * spreadsheet runs a cell that starts with "=", "+", "-" or "@" as a formula:
 * such a cell gets an apostrophe in front, so it is shown as text. A spreadsheet
 * may drop white space and invisible characters before it looks at the start of a
 * cell, and may read the full-width form of a sign as the sign, so both are
 * treated the same way here.
 */
public final class CsvWriter {

    private static final byte[] UTF8_BOM = {(byte) 0xEF, (byte) 0xBB, (byte) 0xBF};
    /** The four signs, and their full-width forms U+FF1D, U+FF0B, U+FF0D and U+FF20. */
    private static final String FORMULA_SIGNS = "=+-@＝＋－＠";

    private CsvWriter() {
    }

    /**
     * One cell: never a formula, always in quotes, every quote inside doubled. Nothing of
     * the text is removed: a cell that could be read as a formula only gets the apostrophe.
     */
    public static String cell(String raw) {
        String value = raw == null ? "" : raw;
        if (startsLikeAFormula(value)) {
            value = "'" + value;
        }
        return '"' + value.replace("\"", "\"\"") + '"';
    }

    /**
     * True for a tab or a carriage return in the first place, and for a sign that is the
     * first character after the leading white space, control and invisible characters.
     */
    private static boolean startsLikeAFormula(String value) {
        if (value.isEmpty()) {
            return false;
        }
        char first = value.charAt(0);
        if (first == '\t' || first == '\r') {
            return true;
        }
        int at = 0;
        while (at < value.length()) {
            int codePoint = value.codePointAt(at);
            // White space of any script, control characters such as a line feed, zero-width characters.
            if (!UnicodeText.isBlank(codePoint)) {
                return FORMULA_SIGNS.indexOf(codePoint) >= 0;
            }
            at += Character.charCount(codePoint);
        }
        // Nothing visible in the cell: nothing to run.
        return false;
    }

    /** The whole file: byte order mark, a comma between cells, CR LF after every line. */
    public static byte[] toBytes(List<List<String>> rows) {
        StringBuilder text = new StringBuilder();
        for (List<String> row : rows) {
            for (int i = 0; i < row.size(); i++) {
                if (i > 0) {
                    text.append(',');
                }
                text.append(cell(row.get(i)));
            }
            text.append("\r\n");
        }
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        out.writeBytes(UTF8_BOM);
        out.writeBytes(text.toString().getBytes(StandardCharsets.UTF_8));
        return out.toByteArray();
    }
}
