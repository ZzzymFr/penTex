package pdf_editor.rendering;

import pdf_editor.domain.PdfDocument;

import javax.swing.JTextPane;
import javax.swing.text.BadLocationException;
import javax.swing.text.SimpleAttributeSet;
import javax.swing.text.StyleConstants;
import javax.swing.text.StyledDocument;
import javax.swing.text.Element;
import javax.swing.text.AttributeSet;
import java.util.ArrayList;
import java.util.List;
import java.awt.Color;
import java.awt.Font;

/** Swing adapter shared by the note editor and preview renderer; domain contains only NoteSpan values. */
public final class NoteTextDocumentFactory {
    /** Gap between a text frame's edge and its text, in page points; editor, page and PDF all use it. */
    public static final java.awt.Insets TEXT_INSETS = new java.awt.Insets(6, 7, 6, 7);

    private NoteTextDocumentFactory() {
    }

    public static JTextPane createPane(PdfDocument.Placement note) {
        JTextPane pane = new JTextPane();
        pane.setEditorKit(new FormulaEditorKit());
        pane.setFont(new Font("Times New Roman", Font.PLAIN, 16));
        pane.setMargin((java.awt.Insets) TEXT_INSETS.clone());
        StyledDocument doc = pane.getStyledDocument();
        try {
            if (note.noteSpans().isEmpty()) {
                SimpleAttributeSet attrs = new SimpleAttributeSet();
                StyleConstants.setFontFamily(attrs, "Times New Roman");
                StyleConstants.setFontSize(attrs, note.noteSize());
                StyleConstants.setBold(attrs, (note.noteStyle() & Font.BOLD) != 0);
                StyleConstants.setItalic(attrs, (note.noteStyle() & Font.ITALIC) != 0);
                doc.insertString(0, note.noteText(), attrs);
            } else {
                for (PdfDocument.NoteSpan span : note.noteSpans()) {
                    doc.insertString(doc.getLength(), span.text(), attributes(span));
                }
            }
        } catch (BadLocationException ex) {
            throw new IllegalStateException(ex);
        }
        matchTrailingNewline(doc);
        return pane;
    }

    /**
     * Every Swing document ends in an invisible newline that sits on the last line. Left with the
     * default font it makes that line taller than the page layout draws it, so the last line would jump
     * when the editor closes. Give it the font of the last character instead (never a formula icon).
     */
    public static void matchTrailingNewline(StyledDocument doc) {
        int length = doc.getLength();
        if (length == 0) {
            return;
        }
        // Copy the *resolved* font: typed text often inherits it from the paragraph style, and copying
        // an attribute set copies only what is set on the character itself.
        AttributeSet last = doc.getCharacterElement(length - 1).getAttributes();
        SimpleAttributeSet wanted = new SimpleAttributeSet();
        StyleConstants.setFontFamily(wanted, StyleConstants.getFontFamily(last));
        StyleConstants.setFontSize(wanted, StyleConstants.getFontSize(last));
        StyleConstants.setBold(wanted, StyleConstants.isBold(last));
        StyleConstants.setItalic(wanted, StyleConstants.isItalic(last));
        StyleConstants.setForeground(wanted, StyleConstants.getForeground(last));
        AttributeSet current = doc.getCharacterElement(length).getAttributes();
        if (sameFont(current, wanted) && StyleConstants.getIcon(current) == null) {
            return;
        }
        doc.setCharacterAttributes(length, 1, wanted, true);
    }

    private static boolean sameFont(AttributeSet a, AttributeSet b) {
        return StyleConstants.getFontFamily(a).equals(StyleConstants.getFontFamily(b))
                && StyleConstants.getFontSize(a) == StyleConstants.getFontSize(b)
                && StyleConstants.isBold(a) == StyleConstants.isBold(b)
                && StyleConstants.isItalic(a) == StyleConstants.isItalic(b);
    }

    /** Scale an editable copy of the styled document so in-place text matches preview at any zoom. */
    public static JTextPane createEditable(PdfDocument.Placement note, double zoom) {
        JTextPane pane = createPane(note);
        javax.swing.text.StyledDocument document = pane.getStyledDocument();
        if (zoom != 1) {
            for (int i = 0; i < document.getLength(); ) {
                Element element = document.getCharacterElement(i);
                int end = Math.min(document.getLength(), element.getEndOffset());
                SimpleAttributeSet attrs = new SimpleAttributeSet(element.getAttributes());
                int scaled = Math.max(1, (int) Math.round(StyleConstants.getFontSize(attrs) * zoom));
                StyleConstants.setFontSize(attrs, scaled);
                if (StyleConstants.getIcon(attrs) instanceof InlineObject object) {
                    StyleConstants.setIcon(attrs, object.zoomed(scaled, zoom));
                }
                document.setCharacterAttributes(i, end - i, attrs, true);
                i = end;
            }
        }
        pane.setFont(pane.getFont().deriveFont((float) (note.noteSize() * zoom)));
        matchTrailingNewline(document);
        return pane;
    }

    /** Convert Swing styled text to immutable domain spans at the view-adapter boundary. */
    public static List<PdfDocument.NoteSpan> toSpans(JTextPane pane) {
        return toSpans(pane, 1.0);
    }

    public static List<PdfDocument.NoteSpan> toSpans(JTextPane pane, double zoom) {
        if (!Double.isFinite(zoom) || zoom <= 0) {
            throw new IllegalArgumentException("Invalid zoom");
        }
        StyledDocument doc = pane.getStyledDocument();
        List<PdfDocument.NoteSpan> spans = new ArrayList<>();
        try {
            for (int i = 0; i < doc.getLength(); ) {
                Element element = doc.getCharacterElement(i);
                int end = Math.min(doc.getLength(), element.getEndOffset());
                AttributeSet attr = element.getAttributes();
                int size = Math.max(8, (int) Math.round(StyleConstants.getFontSize(attr) / zoom));
                if (StyleConstants.getIcon(attr) instanceof InlineObject object) {
                    // Swing may join neighbouring identical formulas into one element: one span per character
                    for (int k = i; k < end; k++) {
                        spans.add(object.span(size, StyleConstants.getFontFamily(attr),
                                StyleConstants.isBold(attr), StyleConstants.isItalic(attr)));
                    }
                } else {
                    spans.add(new PdfDocument.NoteSpan(doc.getText(i, end - i),
                            StyleConstants.isBold(attr), StyleConstants.isItalic(attr),
                            StyleConstants.isUnderline(attr), size, StyleConstants.getFontFamily(attr)));
                }
                i = end;
            }
        } catch (BadLocationException e) {
            throw new IllegalStateException(e);
        }
        return spans;
    }

    private static SimpleAttributeSet attributes(PdfDocument.NoteSpan span) {
        SimpleAttributeSet attrs = new SimpleAttributeSet();
        StyleConstants.setFontFamily(attrs, span.fontFamily());
        StyleConstants.setFontSize(attrs, span.size());
        StyleConstants.setBold(attrs, span.bold());
        StyleConstants.setItalic(attrs, span.italic());
        StyleConstants.setUnderline(attrs, span.underline());
        StyleConstants.setForeground(attrs, new Color(31, 48, 72));
        if (span.isObject()) {
            StyleConstants.setIcon(attrs, InlineObjects.of(span));
        }
        return attrs;
    }

    /** Insert an inline formula at {@code offset}, sized like the text being typed there. */
    public static void insertFormula(JTextPane pane, int offset, String latex) {
        if (latex == null || latex.isBlank()) {
            return;
        }
        // the resolved font of the text just before (typed text often inherits it from the paragraph)
        AttributeSet near = offset > 0 ? pane.getStyledDocument().getCharacterElement(offset - 1).getAttributes()
                : pane.getInputAttributes();
        SimpleAttributeSet attrs = new SimpleAttributeSet();
        StyleConstants.setFontFamily(attrs, StyleConstants.getFontFamily(near));
        StyleConstants.setFontSize(attrs, StyleConstants.getFontSize(near));
        StyleConstants.setForeground(attrs, StyleConstants.getForeground(near));
        int size = StyleConstants.getFontSize(near);
        StyleConstants.setIcon(attrs, InlineFormula.of(latex.strip(), size));
        try {
            pane.getDocument().insertString(offset, PdfDocument.NoteSpan.FORMULA_CHAR, attrs);
        } catch (BadLocationException e) {
            throw new IllegalArgumentException("Offset outside the text", e);
        }
    }

    /** The LaTeX of the formula at {@code offset}, or null when that character is plain text. */
    public static String formulaAt(JTextPane pane, int offset) {
        if (offset < 0 || offset >= pane.getDocument().getLength()) {
            return null;
        }
        Element element = pane.getStyledDocument().getCharacterElement(offset);
        return StyleConstants.getIcon(element.getAttributes()) instanceof FormulaObject f ? f.latex() : null;
    }

    /** Replace the formula at {@code offset} (blank LaTeX removes it). */
    public static void replaceFormula(JTextPane pane, int offset, String latex) {
        if (formulaAt(pane, offset) == null) {
            return;
        }
        Element element = pane.getStyledDocument().getCharacterElement(offset);
        SimpleAttributeSet attrs = new SimpleAttributeSet(element.getAttributes());
        FormulaObject formula = (FormulaObject) StyleConstants.getIcon(attrs);
        try {
            pane.getDocument().remove(offset, 1);
            if (latex != null && !latex.isBlank()) {
                StyleConstants.setIcon(attrs, formula.withLatex(latex));   // a display formula stays one
                pane.getDocument().insertString(offset, PdfDocument.NoteSpan.FORMULA_CHAR, attrs);
            }
        } catch (BadLocationException e) {
            throw new IllegalStateException(e);
        }
    }
}
