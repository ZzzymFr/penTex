package pdf_editor.rendering;

import java.awt.Graphics2D;

/** One formula typeset by a real TeX engine at 10pt. Sizes are TeX points (1/72.27 inch). */
public interface TexArtwork {
    double width();

    /** Above the baseline. */
    double height();

    /** Below the baseline. */
    double depth();

    /**
     * Draw with the box's top-left corner at (x, top). {@code scale} converts the artwork's PDF points
     * into the caller's units. Graphics flagged {@link InlineFormula#VECTOR_OUTPUT} get vector shapes.
     */
    void paint(Graphics2D g, float x, float top, float scale);
}
