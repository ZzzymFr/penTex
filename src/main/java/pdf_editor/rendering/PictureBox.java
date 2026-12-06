package pdf_editor.rendering;

import pdf_editor.domain.PdfDocument;
import pdf_editor.domain.Picture;
import pdf_editor.domain.Structure;

import javax.imageio.ImageIO;
import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.geom.Rectangle2D;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.IOException;

/**
 * A picture in the text ({@code \includegraphics}) at its size in points, made smaller to fit the text
 * column if it is wider. It sits alone on its paragraph, which places it (centred in a figure), a little
 * room above it.
 */
public final class PictureBox implements InlineObject {
    private final String source;
    private final double zoom;
    private final int size;
    private final BufferedImage image;
    private final int width;
    private final int height;
    private final int room;

    private PictureBox(String source, int size, double zoom) {
        this.source = source;
        this.size = Math.max(1, size);
        this.zoom = zoom;
        Picture picture = null;
        BufferedImage read = null;
        try {
            picture = Picture.decode(source);
            read = ImageIO.read(new ByteArrayInputStream(picture.png()));
        } catch (IOException | RuntimeException unreadable) { /* drawn as an empty frame */ }
        image = read;
        double w = picture == null ? 48 : picture.width();
        double h = picture == null ? 36 : picture.height();
        double cap = DisplayFormula.COLUMN;
        double scale = (w > cap ? cap / w : 1) * zoom;
        width = Math.max(1, (int) (w * scale));
        height = Math.max(1, (int) (h * scale));
        room = Math.round(this.size * 0.3f);
    }

    public static PictureBox of(PdfDocument.NoteSpan span) {
        return new PictureBox(span.source(), span.size(), 1.0);
    }

    /** Whether its image could be read. */
    public boolean readable() {
        return image != null;
    }

    @Override
    public int getIconWidth() {
        return width;
    }

    @Override
    public int getIconHeight() {
        return room + height;
    }

    @Override
    public int ascent() {
        return room + height;
    }

    @Override
    public void paint(Graphics2D g, float x, float top) {
        Graphics2D c = (Graphics2D) g.create();
        try {
            c.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BICUBIC);
            if (image != null) {
                c.translate(x, top + room);
                c.scale(width / (double) image.getWidth(), height / (double) image.getHeight());
                c.drawImage(image, 0, 0, null);
            } else {
                c.setColor(new Color(196, 43, 28));
                c.setStroke(new BasicStroke(1f));
                c.draw(new Rectangle2D.Float(x, top + room, width - 1, height - 1));
            }
        } finally {
            c.dispose();
        }
    }

    @Override
    public PdfDocument.NoteSpan span(int size, String fontFamily, boolean bold, boolean italic) {
        return PdfDocument.NoteSpan.block(Structure.GRAPHICS, source, size, fontFamily);
    }

    @Override
    public InlineObject zoomed(int size, double zoom) {
        return new PictureBox(source, size, zoom);
    }
}
