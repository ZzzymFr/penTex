package pdf_editor.data_access;

import de.rototor.pdfbox.graphics2d.PdfBoxGraphics2D;
import de.rototor.pdfbox.graphics2d.PdfBoxGraphics2DFontTextDrawer;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.graphics.form.PDFormXObject;
import org.apache.pdfbox.util.Matrix;
import pdf_editor.domain.PdfDocument;

import java.awt.Graphics2D;
import java.io.IOException;

/**
 * Draws shared Graphics2D artwork into a PDF page as vector content instead of a bitmap.
 * The painter lays out in the same pixel box the screen raster uses, so line breaks and
 * formula sizes match the preview exactly; only the output surface changes.
 * Text is written as glyph outlines: sharp at any zoom and identical on Windows and macOS,
 * because it never depends on which fonts the PDF viewer has installed.
 */
final class VectorArtwork {
    @FunctionalInterface
    interface Painter {
        void paint(Graphics2D g, int width, int height);
    }

    private VectorArtwork() {
    }

    /** Place artwork painted in a {@code pixelWidth x pixelHeight} box at a page rectangle in PDF points. */
    static void draw(PDDocument pdf, PDPageContentStream stream, float x, float top, float width, float height,
                     int pixelWidth, int pixelHeight, Painter painter) throws IOException {
        PdfBoxGraphics2D surface = new PdfBoxGraphics2D(pdf, width, height);
        try {
            // No registered fonts: every glyph falls back to its outline.
            surface.setFontTextDrawer(new PdfBoxGraphics2DFontTextDrawer());
            Graphics2D g = (Graphics2D) surface.create();
            try {
                // TeX-typeset formulas then draw as vectors rather than screen rasters
                g.setRenderingHint(pdf_editor.rendering.InlineFormula.VECTOR_OUTPUT, Boolean.TRUE);
                g.scale(width / pixelWidth, height / pixelHeight);
                painter.paint(g, pixelWidth, pixelHeight);
            } finally {
                g.dispose();
            }
        } finally {
            surface.dispose();
        }
        PDFormXObject form = surface.getXFormObject();
        stream.saveGraphicsState();
        stream.transform(Matrix.getTranslateInstance(x, PdfDocument.PAGE_HEIGHT - top - height));
        stream.drawForm(form);
        stream.restoreGraphicsState();
    }
}
