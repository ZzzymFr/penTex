package pdf_editor.view;

import pdf_editor.domain.PdfDocument;

/**
 * Typing {@code $x^2$} in text turns into a formula, as in Overleaf or Notion. To leave prices alone
 * ("costs $5 and $10"), the opening $ must be followed by a non-space, the closing $ preceded by one,
 * and the closing $ not followed by a digit (the rule Pandoc uses).
 */
final class DollarMath {
    private DollarMath() {
    }

    /** For a '$' just typed at {@code close}: the opening '$' it pairs with, or -1. */
    static int opening(String text, int close) {
        if (close <= 0 || close >= text.length() || text.charAt(close) != '$') {
            return -1;
        }
        if (escaped(text, close)) {
            return -1;
        }
        char before = text.charAt(close - 1);
        if (Character.isWhitespace(before) || before == '$') {
            return -1;
        }
        if (close + 1 < text.length() && Character.isDigit(text.charAt(close + 1))) {
            return -1;
        }
        for (int i = close - 1; i >= 0; i--) {
            char c = text.charAt(i);
            if (c == '\n' || PdfDocument.NoteSpan.FORMULA_CHAR.charAt(0) == c) {
                return -1;
            }
            if (c == '$' && !escaped(text, i)) {
                if (i + 1 >= close || Character.isWhitespace(text.charAt(i + 1))) {
                    return -1;
                }
                if (i > 0 && text.charAt(i - 1) == '$') {
                    return -1;   // $$ is not inline math
                }
                return i;
            }
        }
        return -1;
    }

    /**
     * For a '$' just typed at {@code close} that completes "$$": where the "$$…$$" display formula starts,
     * or -1. Both pairs sit in one paragraph and hold some LaTeX.
     */
    static int displayOpening(String text, int close) {
        if (close < 3 || close >= text.length() || text.charAt(close) != '$' || text.charAt(close - 1) != '$') {
            return -1;
        }
        if (escaped(text, close - 1)) {
            return -1;
        }
        for (int i = close - 3; i >= 1; i--) {
            char c = text.charAt(i);
            if (c == '\n' || PdfDocument.NoteSpan.FORMULA_CHAR.charAt(0) == c) {
                return -1;
            }
            if (c == '$' && text.charAt(i - 1) == '$' && !escaped(text, i - 1)) {
                return text.substring(i + 1, close - 1).isBlank() ? -1 : i - 1;
            }
        }
        return -1;
    }

    /** For a ']' just typed at {@code close} that completes "\]": where "\[…\]" starts, or -1. */
    static int bracketOpening(String text, int close) {
        if (close < 3 || close >= text.length() || text.charAt(close) != ']' || text.charAt(close - 1) != '\\') {
            return -1;
        }
        if (escaped(text, close - 1)) {
            return -1;   // "\\]" is a line break followed by ]
        }
        for (int i = close - 2; i >= 1; i--) {
            char c = text.charAt(i);
            if (c == '\n' || PdfDocument.NoteSpan.FORMULA_CHAR.charAt(0) == c) {
                return -1;
            }
            if (c == '[' && text.charAt(i - 1) == '\\' && !escaped(text, i - 1)) {
                return text.substring(i + 1, close - 1).isBlank() ? -1 : i - 1;
            }
        }
        return -1;
    }

    private static boolean escaped(String text, int index) {
        int slashes = 0;
        for (int i = index - 1; i >= 0 && text.charAt(i) == '\\'; i--) {
            slashes++;
        }
        return slashes % 2 == 1;
    }
}
