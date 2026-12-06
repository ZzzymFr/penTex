package pdf_editor.rendering;

import javax.swing.text.Element;
import javax.swing.text.IconView;
import javax.swing.text.StyleConstants;
import javax.swing.text.StyledEditorKit;
import javax.swing.text.View;
import javax.swing.text.ViewFactory;

/**
 * Styled text whose inline formulas sit on the text baseline (Swing's plain icon view would rest
 * the formula's bottom on the baseline, lifting fractions and subscripts out of the line), and whose
 * minipage and multicols paragraphs stand in columns (see {@link ColumnSectionView}).
 */
public final class FormulaEditorKit extends StyledEditorKit {
    private final ViewFactory styled = super.getViewFactory();
    private final ViewFactory factory = element -> {
        if (StyleConstants.IconElementName.equals(element.getName())
                && StyleConstants.getIcon(element.getAttributes()) instanceof InlineObject) {
            return new FormulaView(element);
        }
        if (javax.swing.text.AbstractDocument.SectionElementName.equals(element.getName())) {
            return new ColumnSectionView(element);   // minipage and multicols paragraphs side by side
        }
        return styled.create(element);
    };

    @Override
    public ViewFactory getViewFactory() {
        return factory;
    }

    /*
     * Swing's IconView keeps the icon it was made with; ours are replaced when a label is renumbered or
     * text is resized, so this view always asks the element for its current one.
     */
    private static final class FormulaView extends IconView {
        FormulaView(Element element) {
            super(element);
        }

        private javax.swing.Icon icon() {
            return StyleConstants.getIcon(getAttributes());
        }

        @Override
        public float getAlignment(int axis) {
            if (axis == View.Y_AXIS && icon() instanceof InlineObject f) {
                return f.alignment();
            }
            return super.getAlignment(axis);
        }

        @Override
        public float getPreferredSpan(int axis) {
            javax.swing.Icon icon = icon();
            if (icon == null) {
                return 0;
            }
            return axis == View.X_AXIS ? icon.getIconWidth() : icon.getIconHeight();
        }

        @Override
        public void paint(java.awt.Graphics g, java.awt.Shape a) {
            javax.swing.Icon icon = icon();
            java.awt.Rectangle alloc = a.getBounds();
            paintSelection(g, alloc, icon);
            if (icon != null) {
                icon.paintIcon(getContainer(), g, alloc.x, alloc.y);
            }
        }

        // Text shows its selection through its glyph views; an object has to draw it itself, behind it,
        // in the same colour and over the same height as the selected text around it
        private void paintSelection(java.awt.Graphics g, java.awt.Rectangle alloc, javax.swing.Icon icon) {
            if (!(getContainer() instanceof javax.swing.text.JTextComponent text) || text.getCaret() == null
                    || !text.getCaret().isSelectionVisible()) {
                return;
            }
            int from = text.getSelectionStart();
            int to = text.getSelectionEnd();
            if (from == to || to <= getStartOffset() || from >= getEndOffset()) {
                return;
            }
            int top = icon instanceof InlineObject object ? object.highlightTop() : 0;
            java.awt.Color colour = text.getSelectionColor();
            if (colour == null || alloc.width <= 0) {
                return;
            }
            g.setColor(colour);
            g.fillRect(alloc.x, alloc.y + top, alloc.width, Math.max(0, alloc.height - top));
        }

        @Override
        public void changedUpdate(javax.swing.event.DocumentEvent e, java.awt.Shape a, ViewFactory f) {
            preferenceChanged(null, true, true);   // a new icon may have another size
        }
    }
}
