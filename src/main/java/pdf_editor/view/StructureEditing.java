package pdf_editor.view;

import pdf_editor.domain.PdfDocument;
import pdf_editor.domain.Structure;
import pdf_editor.rendering.InlineObjects;
import pdf_editor.rendering.StructureLabel;

import javax.swing.JTextPane;
import javax.swing.text.AttributeSet;
import javax.swing.text.BadLocationException;
import javax.swing.text.Element;
import javax.swing.text.MutableAttributeSet;
import javax.swing.text.SimpleAttributeSet;
import javax.swing.text.StyleConstants;
import javax.swing.text.StyledDocument;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.Locale;

/**
 * Edits that put LaTeX structure into the text being typed. Each kind of structure goes in its own way:
 * <ul>
 *   <li>lines (headings, title, author, date) start a paragraph and style it; Enter ends them;</li>
 *   <li>an environment's \begin starts a paragraph and sets the typing style (italic theorems, monospace
 *       verbatim); it goes on until an \end is placed, wherever the user chooses;</li>
 *   <li>items start a paragraph of their list; Enter in a list starts the next item, Enter on an empty
 *       item ends the list;</li>
 *   <li>the table of contents and display formulas are paragraphs of their own.</li>
 * </ul>
 * All offsets are in the editor's document; it holds text at 100% size.
 */
final class StructureEditing {
    private StructureEditing() {
    }

    private static final String MONOSPACE = "Courier New";

    /** Headings and title lines are set larger than the text, as LaTeX's sizes for them are. */
    static int headingSize(Structure kind, int textSize) {
        float scale = switch (kind) {
            case PART, CHAPTER, TITLE -> 1.7f;
            case SECTION -> 1.4f;
            case SUBSECTION, AUTHOR, DATE -> 1.2f;
            case SUBSUBSECTION -> 1.1f;
            default -> 1f;
        };
        return Math.round(textSize * scale);
    }

    // ---- inserting ----

    /**
     * A heading or title line starting a paragraph at {@code offset} (a new paragraph unless it is the start
     * of one), its text in the line's style built on {@code typing}: what was being typed there. A date
     * comes with today's date. Returns where typing goes on.
     */
    static int insertLine(JTextPane pane, int offset, Structure kind, AttributeSet typing) throws BadLocationException {
        if (!kind.isParagraphScoped()) {
            throw new IllegalArgumentException(kind + " is not a line");
        }
        StyledDocument doc = pane.getStyledDocument();
        int textSize = StyleConstants.getFontSize(typing);
        offset = paragraphStart(doc, offset, typing);
        boolean bold = kind.isHeading();
        SimpleAttributeSet text = plain(typing, headingSize(kind, textSize));
        StyleConstants.setBold(text, bold);
        insertMark(doc, offset, PdfDocument.NoteSpan.label(kind, bold, false, headingSize(kind, textSize),
                StyleConstants.getFontFamily(typing)), text);
        restyleRest(doc, offset + 1, text);
        int caret = offset + 1;
        if (kind == Structure.DATE && paragraphEnd(doc, caret) == caret) {
            String today = LocalDate.now().format(DateTimeFormatter.ofPattern("MMMM d, yyyy", Locale.ENGLISH));
            doc.insertString(caret, today, text);
            caret += today.length();
        }
        pane.setCaretPosition(caret);
        typeWith(pane, text);
        return caret;
    }

    /** The \begin of an environment at {@code offset}, in the typing style it gives. Returns where typing goes on. */
    static int insertBegin(JTextPane pane, int offset, Structure kind, AttributeSet typing) throws BadLocationException {
        return insertBegin(pane, offset, kind, kind.takesArgument() ? kind.defaultArgument() : null, typing);
    }

    /** As {@link #insertBegin(JTextPane, int, Structure, AttributeSet)}, with the \begin's argument (or null). */
    static int insertBegin(JTextPane pane, int offset, Structure kind, String argument, AttributeSet typing)
            throws BadLocationException {
        if (!kind.isEnvironment()) {
            throw new IllegalArgumentException(kind + " is not an environment");
        }
        if (kind.takesArgument() && (argument == null || argument.isBlank())) {
            argument = kind.defaultArgument();
        }
        StyledDocument doc = pane.getStyledDocument();
        int textSize = StyleConstants.getFontSize(typing);
        // begun on a fresh, empty item, it belongs to the item before (as "\item a \begin{itemize}" does
        // in LaTeX): the empty item goes
        if (offset > 0 && markAt(doc, offset - 1) == Structure.ITEM && paragraphEnd(doc, offset) == offset
                && onlyMarksBefore(doc, offset)) {
            doc.remove(offset - 1, 1);
            offset--;
        }
        offset = paragraphStart(doc, offset, typing);
        SimpleAttributeSet text = plain(typing, textSize);
        StyleConstants.setItalic(text, kind.italicBody());
        if (kind == Structure.VERBATIM) {
            StyleConstants.setFontFamily(text, MONOSPACE);
        }
        insertMark(doc, offset, PdfDocument.NoteSpan.label(kind, kind.takesArgument() ? argument : null, false,
                kind.italicBody(), textSize, StyleConstants.getFontFamily(typing)), text);
        int caret = offset + 1;
        if (kind.hasHeadingParagraph()) {   // "Abstract" / "References" on a line of their own
            doc.insertString(caret, "\n", plain(typing, textSize));
            caret++;
        }
        if (kind.isList()) {
            insertMark(doc, caret, PdfDocument.NoteSpan.label(Structure.ITEM, false, false, textSize,
                    StyleConstants.getFontFamily(typing)), text);
            caret++;
        }
        restyleRest(doc, caret, text);
        pane.setCaretPosition(caret);
        typeWith(pane, text);
        return caret;
    }

    /** An \item starting a paragraph at {@code offset}. Returns where typing goes on. */
    static int insertItem(JTextPane pane, int offset, AttributeSet typing) throws BadLocationException {
        StyledDocument doc = pane.getStyledDocument();
        offset = paragraphStart(doc, offset, typing);
        SimpleAttributeSet text = resolved(typing);
        insertMark(doc, offset, PdfDocument.NoteSpan.label(Structure.ITEM, false, false,
                StyleConstants.getFontSize(typing), StyleConstants.getFontFamily(typing)), text);
        pane.setCaretPosition(offset + 1);
        return offset + 1;
    }

    /**
     * \end of the innermost environment, placed where the user is: at the end of this paragraph, which
     * then is the last one inside (a new paragraph follows, outside); or, from an empty paragraph, at the
     * end of the one before it, so this one is already outside. Typing goes on in {@code outside}'s style.
     * Returns where typing goes on.
     */
    static int insertEnd(JTextPane pane, int offset, AttributeSet outside) throws BadLocationException {
        StyledDocument doc = pane.getStyledDocument();
        Element paragraph = doc.getParagraphElement(offset);
        int start = paragraph.getStartOffset();
        int end = paragraphEnd(doc, offset);
        SimpleAttributeSet plain = resolved(outside);
        StyleConstants.setBold(plain, false);
        StyleConstants.setItalic(plain, false);
        AttributeSet before =
                doc.getCharacterElement(Math.max(0, start == end && start > 0 ? start - 1 : end - 1)).getAttributes();
        SimpleAttributeSet mark = resolved(before);
        int caret;
        if (start == end && start > 0) {   // an empty paragraph: close the environment before it
            insertMark(doc, start - 1, endSpan(before), mark);
            caret = start + 1;
        } else {
            insertMark(doc, end, endSpan(before), mark);
            doc.insertString(end + 1, "\n", plain);
            caret = end + 2;
        }
        pane.setCaretPosition(Math.min(caret, doc.getLength()));
        typeWith(pane, plain);
        return pane.getCaretPosition();
    }

    private static PdfDocument.NoteSpan endSpan(AttributeSet near) {
        return PdfDocument.NoteSpan.label(Structure.END, false, false, StyleConstants.getFontSize(near),
                StyleConstants.getFontFamily(near));
    }

    /** The table of contents, as a paragraph of its own at {@code offset}. Returns where typing goes on. */
    static int insertContents(JTextPane pane, int offset, AttributeSet typing) throws BadLocationException {
        StyledDocument doc = pane.getStyledDocument();
        offset = paragraphStart(doc, offset, typing);
        SimpleAttributeSet text = resolved(typing);
        insertMark(doc, offset, PdfDocument.NoteSpan.label(Structure.CONTENTS, false, false,
                StyleConstants.getFontSize(typing), StyleConstants.getFontFamily(typing)), text);
        int after = offset + 1;
        if (after >= doc.getLength() || !"\n".equals(doc.getText(after, 1))) {
            doc.insertString(after, "\n", text);
        }
        pane.setCaretPosition(after + 1);
        return after + 1;
    }

    /** A display formula of {@code kind} as a paragraph of its own at {@code offset}; returns where typing goes on. */
    static int insertDisplay(JTextPane pane, int offset, String latex, Structure kind) throws BadLocationException {
        return insertBlock(pane, offset, false, (size, family) -> PdfDocument.NoteSpan.display(latex, kind, size,
                family));
    }

    /**
     * Drawn content (a display formula, a table, a picture) as a paragraph of its own at {@code offset}, made
     * by {@code block} at the size and font of the text there. With {@code joinMarks}, right after the marks
     * that begin a paragraph it joins that paragraph (a figure's picture goes with the figure's \begin).
     * Returns where typing goes on.
     */
    static int insertBlock(JTextPane pane, int offset, boolean joinMarks,
                           java.util.function.BiFunction<Integer, String, PdfDocument.NoteSpan> block)
            throws BadLocationException {
        StyledDocument doc = pane.getStyledDocument();
        AttributeSet near = textAttributes(pane, offset);
        int size = StyleConstants.getFontSize(near);
        if (offset > 0 && !"\n".equals(doc.getText(offset - 1, 1)) && !(joinMarks && onlyMarksBefore(doc, offset))) {
            doc.insertString(offset, "\n", plain(near, size));
            offset++;
        }
        SimpleAttributeSet attrs = plain(near, size);
        StyleConstants.setIcon(attrs, InlineObjects.of(block.apply(size, StyleConstants.getFontFamily(near))));
        doc.insertString(offset, PdfDocument.NoteSpan.FORMULA_CHAR, attrs);
        int after = offset + 1;
        if (after >= doc.getLength() || !"\n".equals(doc.getText(after, 1))) {
            doc.insertString(after, "\n", plain(near, size));
        }
        pane.setCaretPosition(after + 1);
        typeWith(pane, plain(near, size));
        return after + 1;
    }

    /**
     * A figure or table float at {@code offset}, as paragraphs of their own before the text there: its
     * {@code content} (a picture or table, or an empty paragraph when null) and its caption, which goes
     * below a figure's content and above a table's, as LaTeX documents set them; then its \end. Typing goes
     * on in the caption, whose number ("Figure 2: ") follows. Returns that caret.
     */
    static int insertFloat(JTextPane pane, int offset, Structure kind, PdfDocument.NoteSpan content,
                           AttributeSet typing)
            throws BadLocationException {
        if (!kind.isFloat()) {
            throw new IllegalArgumentException(kind + " is not a float");
        }
        StyledDocument doc = pane.getStyledDocument();
        int size = StyleConstants.getFontSize(typing);
        String family = StyleConstants.getFontFamily(typing);
        SimpleAttributeSet text = plain(typing, size);
        offset = paragraphStart(doc, offset, typing);
        int at = offset;
        insertMark(doc, at++, PdfDocument.NoteSpan.label(kind, false, false, size, family), text);
        int caption = -1;
        int empty = -1;
        String[] parts = kind == Structure.FIGURE ? new String[]{"content", "caption"} : new String[]{"caption",
                "content"};
        for (String part : parts) {
            if (part.equals(parts[1])) {
                doc.insertString(at++, "\n", text);
            }
            if (part.equals("caption")) {
                insertMark(doc, at++, PdfDocument.NoteSpan.label(Structure.CAPTION, false, false, size, family), text);
                caption = at;
            } else if (content != null) {
                SimpleAttributeSet attrs = new SimpleAttributeSet(text);
                StyleConstants.setIcon(attrs, InlineObjects.of(content));
                doc.insertString(at++, PdfDocument.NoteSpan.FORMULA_CHAR, attrs);
            } else {
                empty = at;
            }
        }
        insertMark(doc, at++, endSpan(text), text);
        doc.insertString(at, "\n", text);
        int caret = content == null && empty >= 0 ? empty : caption;
        pane.setCaretPosition(caret);
        typeWith(pane, text);
        return caret;
    }

    // ---- after Enter ----

    /**
     * Just after a newline typed at {@code newline}: a heading or title line ends, so the next paragraph
     * is plain text again; in a list, the next paragraph is the next item, and Enter on an empty item ends
     * the list instead. Returns the typing style to go on with, or null to leave it.
     */
    static AttributeSet afterNewline(JTextPane pane, int newline, int fallbackSize) throws BadLocationException {
        StyledDocument doc = pane.getStyledDocument();
        Element ended = doc.getParagraphElement(newline);
        int start = ended.getStartOffset();
        Structure kind = firstMark(doc, start);
        if (kind != null && kind.isParagraphScoped()) {
            SimpleAttributeSet plain = new SimpleAttributeSet();
            StyleConstants.setBold(plain, false);
            StyleConstants.setItalic(plain, false);
            StyleConstants.setFontSize(plain, textSize(doc, start, kind, fallbackSize));
            int next = newline + 1;
            int end = paragraphEnd(doc, next);
            if (end > next) {
                doc.setCharacterAttributes(next, end - next, plain, false);
            }
            typeWith(pane, plain);
            return plain;
        }
        if (itemAt(doc, start) || itemAfterBegin(doc, start)) {
            int itemAt = itemAt(doc, start) ? start : firstItem(doc, start);
            if (newline == itemAt + 1) {   // Enter on an empty item: the list ends here
                AttributeSet near = doc.getCharacterElement(itemAt).getAttributes();
                doc.remove(itemAt, 2);   // the empty item and its newline
                SimpleAttributeSet outside = resolved(near);
                if (itemAt > 0 && itemAt == start) {
                    insertEnd(pane, itemAt, outside);
                    // back in an outer list: this line is its next item
                    int caret = pane.getCaretPosition();
                    var open = pdf_editor.domain.StructureNumbering.openEnvironments(pdf_editor.domain.NoteSpans.slice(
                            pdf_editor.rendering.NoteTextDocumentFactory.toSpans(pane), 0, caret));
                    if (!open.isEmpty() && open.get(0).isList()) {
                        insertItem(pane, caret, resolved(near));
                    }
                } else {   // the list's first item: drop the list's begin as well
                    if (itemAt != start) {
                        doc.remove(itemAt - 1, 1);   // the list's \begin, just before its item
                    }
                    pane.setCaretPosition(itemAt == start ? start : itemAt - 1);
                }
                return null;
            }
            AttributeSet near = doc.getCharacterElement(itemAt).getAttributes();
            insertMark(doc, newline + 1, PdfDocument.NoteSpan.label(Structure.ITEM, false, false,
                    StyleConstants.getFontSize(near), StyleConstants.getFontFamily(near)), resolved(near));
            pane.setCaretPosition(newline + 2);
        }
        return null;
    }

    private static boolean itemAt(StyledDocument doc, int offset) {
        return offset < doc.getLength() && markAt(doc, offset) == Structure.ITEM;
    }

    private static boolean itemAfterBegin(StyledDocument doc, int start) {
        return firstItem(doc, start) > start;
    }

    // the item after the \begin marks that start a paragraph ("\begin{multicols}{2}\begin{enumerate}\item"),
    // or the paragraph's start itself
    private static int firstItem(StyledDocument doc, int start) {
        int at = start;
        while (markAt(doc, at) != null && markAt(doc, at).isEnvironment()) {
            at++;
        }
        return at > start && itemAt(doc, at) && markAt(doc, at - 1).isList() ? at : start;
    }

    /**
     * The body text size around a line starting at {@code start}: a heading is larger, so take the text
     * before it (the nearest paragraph that isn't a heading or title line).
     */
    private static int textSize(StyledDocument doc, int start, Structure kind, int fallback) {
        for (int i = start - 1; i >= 0; i--) {
            Structure around = firstMark(doc, doc.getParagraphElement(i).getStartOffset());
            if (around != null && around.isParagraphScoped()) {
                i = doc.getParagraphElement(i).getStartOffset();
                continue;
            }
            AttributeSet attrs = doc.getCharacterElement(i).getAttributes();
            if (StyleConstants.getIcon(attrs) != null) {
                continue;
            }
            return StyleConstants.getFontSize(attrs);
        }
        return fallback;
    }

    // ---- reading ----

    /** The structure mark at {@code offset}, if that character is one. */
    static Structure markAt(StyledDocument doc, int offset) {
        if (offset < 0 || offset >= doc.getLength()) {
            return null;
        }
        return StyleConstants.getIcon(doc.getCharacterElement(offset).getAttributes()) instanceof StructureLabel label
                ? label.kind() : null;
    }

    /** The mark that starts the paragraph beginning at {@code start}, if any. */
    static Structure firstMark(StyledDocument doc, int start) {
        return markAt(doc, start);
    }

    /**
     * For a space or '}' just typed at {@code at}: the structure a command typed at the start of the
     * paragraph names — "\section ", "\item ", "\end ", "\begin{itemize}", "\end{itemize}" — or null.
     */
    static Typed typedCommand(StyledDocument doc, int at, char typed) throws BadLocationException {
        int start = commandStart(doc, at);
        String command = doc.getText(start, at - start + 1);
        if (typed == '}') {
            java.util.regex.Matcher begin = BEGIN.matcher(command);
            if (begin.matches()) {
                Structure kind = Structure.byCommand(begin.group(1)).orElse(null);
                String argument = begin.group(2);
                if (kind == null || !kind.isEnvironment() && !kind.isTable()) {
                    return null;
                }
                boolean wantsArgument = kind.takesArgument() || kind.isTable();
                if (wantsArgument != (argument != null)) {
                    return null;   // \begin{multicols} waits for {3}
                }
                if (kind.isTable()) {
                    argument = "{" + argument + "}";
                }
                return new Typed(kind, argument);
            }
            return command.matches("\\\\end\\{[A-Za-z*]+}") ? new Typed(Structure.END, null) : null;
        }
        if (typed != ' ' || command.length() < 3 || command.charAt(0) != '\\') {
            return null;
        }
        // "\begin{minipage} " or "\begin{tabular} ": with the default argument
        java.util.regex.Matcher begin = BEGIN.matcher(command.strip());
        if (begin.matches() && begin.group(2) == null) {
            Structure kind = Structure.byCommand(begin.group(1)).orElse(null);
            if (kind == null || !kind.takesArgument() && !kind.isTable()) {
                return null;
            }
            return new Typed(kind, null);
        }
        String name = command.substring(1, command.length() - 1);
        for (int i = 0; i < name.length(); i++) {
            if (!Character.isLetter(name.charAt(i))) {
                return null;
            }
        }
        Structure kind = Structure.byCommand(name).orElse(null);
        return kind == null ? null : new Typed(kind, null);
    }

    /** A command typed at a paragraph's start: what it puts there, and its argument (a table's "{spec}"), or null. */
    record Typed(Structure kind, String argument) {
    }

    private static final java.util.regex.Pattern BEGIN =
            java.util.regex.Pattern.compile("\\\\begin\\{([A-Za-z*]+)}(?:\\{([^{}\\n]*(?:\\{[^{}\\n]*}[^{}\\n]*)*)})?");

    /**
     * Where a command typed at {@code at} may start: the paragraph's start, or just after the marks that
     * begin it ("\begin{quote}" then "\begin{center}" nests the two on one paragraph).
     */
    static int commandStart(StyledDocument doc, int at) {
        int start = doc.getParagraphElement(at).getStartOffset();
        while (start < at && markAt(doc, start) != null) {
            start++;
        }
        return start;
    }

    // ---- helpers ----

    // only structure marks between the paragraph's start and offset: offset counts as the paragraph's start
    private static boolean onlyMarksBefore(StyledDocument doc, int offset) {
        int start = doc.getParagraphElement(offset).getStartOffset();
        for (int i = start; i < offset; i++) {
            if (markAt(doc, i) == null) {
                return false;
            }
        }
        return true;
    }

    // the start of a paragraph at offset: offset itself when it is one (or only marks precede it on its
    // paragraph), else a new paragraph made there
    private static int paragraphStart(StyledDocument doc, int offset, AttributeSet typing) throws BadLocationException {
        if (offset > 0 && !"\n".equals(doc.getText(offset - 1, 1)) && !onlyMarksBefore(doc, offset)) {
            doc.insertString(offset, "\n", plain(typing, StyleConstants.getFontSize(typing)));
            return offset + 1;
        }
        return offset;
    }

    private static void insertMark(StyledDocument doc, int offset, PdfDocument.NoteSpan mark, AttributeSet text)
            throws BadLocationException {
        SimpleAttributeSet attrs = new SimpleAttributeSet(text);
        StyleConstants.setIcon(attrs, InlineObjects.of(mark));
        doc.insertString(offset, PdfDocument.NoteSpan.FORMULA_CHAR, attrs);
    }

    // the paragraph's text after the mark takes the structure's style
    private static void restyleRest(StyledDocument doc, int from, AttributeSet text) {
        int end = paragraphEnd(doc, from);
        if (end > from) {
            doc.setCharacterAttributes(from, end - from, styleOnly(text), false);
        }
    }

    /** The font, size and colour of {@code attrs} as Swing resolves them (inherited defaults included). */
    static SimpleAttributeSet resolved(AttributeSet attrs) {
        SimpleAttributeSet copy = new SimpleAttributeSet();
        StyleConstants.setFontFamily(copy, StyleConstants.getFontFamily(attrs));
        StyleConstants.setFontSize(copy, StyleConstants.getFontSize(attrs));
        StyleConstants.setForeground(copy, StyleConstants.getForeground(attrs));
        StyleConstants.setBold(copy, StyleConstants.isBold(attrs));
        StyleConstants.setItalic(copy, StyleConstants.isItalic(attrs));
        return copy;
    }

    /** What typing at {@code offset} would produce: the text there, with the editor's pending style on top. */
    static SimpleAttributeSet typingStyle(JTextPane pane, int offset) {
        SimpleAttributeSet style = resolved(textAttributes(pane, offset));
        MutableAttributeSet input = pane.getInputAttributes();
        for (Object key : new Object[]{StyleConstants.FontFamily, StyleConstants.FontSize, StyleConstants.Foreground,
                StyleConstants.Bold, StyleConstants.Italic}) {
            if (input.isDefined(key)) {
                style.addAttribute(key, input.getAttribute(key));
            }
        }
        return style;
    }

    // the text style at offset: the character before (or after, at the start), never a mark's icon
    private static AttributeSet textAttributes(JTextPane pane, int offset) {
        StyledDocument doc = pane.getStyledDocument();
        for (int at : new int[]{offset - 1, offset}) {
            if (at < 0 || at >= doc.getLength()) {
                continue;
            }
            AttributeSet attrs = doc.getCharacterElement(at).getAttributes();
            if (StyleConstants.getIcon(attrs) == null) {
                return attrs;
            }
        }
        // the document's final newline: it inherits the editor's font, which bare input attributes don't
        return doc.getCharacterElement(doc.getLength()).getAttributes();
    }

    private static SimpleAttributeSet plain(AttributeSet near, int size) {
        SimpleAttributeSet attrs = new SimpleAttributeSet();
        StyleConstants.setFontFamily(attrs, StyleConstants.getFontFamily(near));
        StyleConstants.setFontSize(attrs, size);
        StyleConstants.setForeground(attrs, StyleConstants.getForeground(near));
        StyleConstants.setBold(attrs, false);
        StyleConstants.setItalic(attrs, false);
        return attrs;
    }

    private static SimpleAttributeSet styleOnly(AttributeSet text) {
        SimpleAttributeSet style = new SimpleAttributeSet();
        StyleConstants.setBold(style, StyleConstants.isBold(text));
        StyleConstants.setItalic(style, StyleConstants.isItalic(text));
        StyleConstants.setFontSize(style, StyleConstants.getFontSize(text));
        StyleConstants.setFontFamily(style, StyleConstants.getFontFamily(text));
        return style;
    }

    private static int paragraphEnd(StyledDocument doc, int offset) {
        int end = doc.getParagraphElement(Math.min(offset, doc.getLength())).getEndOffset() - 1;
        return Math.max(offset, Math.min(end, doc.getLength()));
    }

    static void typeWith(JTextPane pane, AttributeSet style) {
        MutableAttributeSet input = pane.getInputAttributes();
        input.removeAttribute(StyleConstants.IconAttribute);
        input.addAttributes(style);
    }
}
