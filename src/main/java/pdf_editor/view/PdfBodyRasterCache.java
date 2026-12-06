package pdf_editor.view;

import pdf_editor.rendering.PdfWrapTextLayout;
import pdf_editor.domain.PdfDocument;

import java.awt.image.BufferedImage;
import java.util.List;
import java.util.Objects;

/** One EDT-owned body raster, independent of the material raster LRU.
 * Moving non-wrapping media or selecting any object cannot invalidate typography.
 * The existing layout renderer is still the sole source of the body pixels.
 */
final class PdfBodyRasterCache {
    // what the page's look depends on from earlier pages: the environments still open, and whether its
    // first paragraph continues one from there
    private record Key(List<PdfDocument.NoteSpan> spans, List<PdfDocument.NoteSpan> open, boolean continues,
                       List<PdfPageDamage.WrapBounds> wrapping, int width, int height) {
    }

    private Key key;
    private BufferedImage image;

    /** A page that starts the document (nothing before it). */
    BufferedImage render(List<PdfDocument.NoteSpan> spans, List<PdfDocument.Placement> placements, int width,
                         int height) {
        return render(List.of(), spans, placements, width, height);
    }

    BufferedImage render(List<PdfDocument.NoteSpan> before, List<PdfDocument.NoteSpan> spans,
                         List<PdfDocument.Placement> placements, int width, int height) {
        String previous = pdf_editor.domain.NoteSpans.plainText(before);
        Key next = new Key(List.copyOf(spans), pdf_editor.domain.StructureNumbering.openBegins(before),   // with
                // their arguments (columns)
                !previous.isEmpty() && !previous.endsWith("\n"), PdfPageDamage.wrappingBounds(placements), width,
                height);
        if (image == null || !Objects.equals(key, next)) {
            clear();
            image = PdfWrapTextLayout.render(before, spans, placements, width, height);
            key = next;
        }
        return image;
    }

    void clear() {
        if (image != null) {
            image.flush();
        }
        image = null;
        key = null;
    }
}
