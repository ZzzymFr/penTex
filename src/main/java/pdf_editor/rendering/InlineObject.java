package pdf_editor.rendering;

import pdf_editor.domain.PdfDocument;

import javax.swing.Icon;
import java.awt.Graphics2D;

/**
 * Something drawn in place of one object character in the text: an inline formula, a display formula
 * or a structure label. The Swing editor, the page layout and PDF export all size it with these integers,
 * so text sits at the same place while typing and after the editor closes.
 */
public interface InlineObject extends Icon {
    /** Height above the baseline. */
    int ascent();

    /** For Swing's row layout: the baseline lies this fraction down the icon (rounds back to {@link #ascent}). */
    default float alignment() {
        return Math.min(1f, (ascent() + 0.5f) / Math.max(1, getIconHeight()));
    }

    /** How far down from its top a selection highlight starts (below room left above it, as for headings). */
    default int highlightTop() {
        return 0;
    }

    /** Draw with the top-left corner at (x, top). */
    void paint(Graphics2D g, float x, float top);

    @Override
    default void paintIcon(java.awt.Component c, java.awt.Graphics g, int x, int y) {
        paint((Graphics2D) g, x, y);
    }

    /** The span this stands for, given its text attributes with the editor's zoom taken out. */
    PdfDocument.NoteSpan span(int size, String fontFamily, boolean bold, boolean italic);

    /** The same object for an editor at {@code zoom}, whose font size there is {@code size}. */
    InlineObject zoomed(int size, double zoom);
}
