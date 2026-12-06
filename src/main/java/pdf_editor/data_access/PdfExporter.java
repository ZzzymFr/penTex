package pdf_editor.data_access;

import pdf_editor.rendering.MaterialRenderer;
import pdf_editor.rendering.NoteRenderer;
import pdf_editor.domain.PdfDocument;
import pdf_editor.domain.PdfMaterial;
import pdf_editor.rendering.PdfWrapTextLayout;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.apache.pdfbox.pdmodel.font.PDType1Font;

import java.io.IOException;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.Map;

public final class PdfExporter {
    public void export(PdfDocument document, Path target) throws IOException {
        try (PDDocument pdf = build(document)) {
            pdf.save(target.toFile());
        }
    }

    public PDDocument build(PdfDocument document) throws IOException {
        PDDocument pdf = new PDDocument();
        try {
            for (int pageIndex = 0; pageIndex < document.pageCount(); pageIndex++) {
                java.util.List<PdfDocument.Placement> pageItems = document.placements(pageIndex);
                PDPage page = new PDPage(PDRectangle.A4);
                pdf.addPage(page);
                try (PDPageContentStream stream = new PDPageContentStream(pdf, page)) {
                    // Background pictures, flowing body, then foreground pictures/notes.
                    for (PdfDocument.Placement p : pageItems) {
                        if (!p.isNote() && p.imageLayer() == PdfDocument.ImageLayer.BEHIND_TEXT) {
                            drawPlacement(pdf, stream, p);
                        }
                    }
                    if (!document.body(pageIndex).isEmpty()) {
                        drawBody(pdf, stream, bodyBefore(document, pageIndex), document.body(pageIndex), pageItems);
                    }
                    for (PdfDocument.Placement p : pageItems) {
                        if (p.isNote() || p.imageLayer() != PdfDocument.ImageLayer.BEHIND_TEXT) {
                            drawPlacement(pdf, stream, p);
                        }
                    }
                }
            }
            addAppendix(pdf, document);
            return pdf;
        } catch (IOException | RuntimeException ex) {
            pdf.close();
            throw ex;
        }
    }

    // the text of the pages before: environments still open there indent and align this page
    private static java.util.List<PdfDocument.NoteSpan> bodyBefore(PdfDocument document, int page) {
        java.util.List<PdfDocument.NoteSpan> before = new java.util.ArrayList<>();
        for (int p = 0; p < page; p++) {
            before.addAll(document.body(p));
        }
        return before;
    }

    private static void drawBody(PDDocument pdf, PDPageContentStream stream,
                                 java.util.List<PdfDocument.NoteSpan> before, java.util.List<PdfDocument.NoteSpan> body,
                                 java.util.List<PdfDocument.Placement> placements) throws IOException {
        // Lay out in the same 4x box the screen raster uses, but write vectors, not pixels.
        int w = Math.round(PdfDocument.BODY_WIDTH * 4);
        int h = Math.round(PdfDocument.BODY_HEIGHT * 4);
        VectorArtwork.draw(pdf, stream, PdfDocument.BODY_LEFT, PdfDocument.BODY_TOP,
                PdfDocument.BODY_WIDTH, PdfDocument.BODY_HEIGHT, w, h,
                (g, width, height) -> PdfWrapTextLayout.paint(g, before, body, placements, width, height));
    }

    private static void drawPlacement(PDDocument pdf, PDPageContentStream stream,
                                      PdfDocument.Placement p) throws IOException {
        if (p.width() < 1 || p.height() < 1) {
            return;
        }
        int w = Math.min(3200, Math.max(8, Math.round(p.width() * 4)));
        int h = Math.min(3200, Math.max(8, Math.round(p.height() * 4)));
        VectorArtwork.draw(pdf, stream, p.x(), p.y(), p.width(), p.height(), w, h,
                p.isNote() ? (g, width, height) -> NoteRenderer.paint(g, p, width, height)
                        : (g, width, height) -> MaterialRenderer.paint(g, p.material(), width, height));
    }

    private void addAppendix(PDDocument pdf, PdfDocument document) throws IOException {
        Map<String, PdfMaterial> used = new LinkedHashMap<>();
        for (java.util.List<PdfDocument.Placement> page : document.pages()) {
            for (PdfDocument.Placement placement : page) {
                if (!placement.isNote() && !placement.material().isGraph()) {
                    used.put(placement.material().id(), placement.material());
                }
            }
        }
        if (used.isEmpty()) {
            return;
        }
        PDPage page = null;
        PDPageContentStream stream = null;
        float y = 0;
        try {
            for (PdfMaterial item : used.values()) {
                if (stream == null || y < 110) {
                    if (stream != null) {
                        stream.close();
                    }
                    page = new PDPage(PDRectangle.A4);
                    pdf.addPage(page);
                    stream = new PDPageContentStream(pdf, page);
                    y = 795;
                    text(stream, 16, 45, y, "Appendix - Copyable LaTeX Source");
                    y -= 40;
                }
                text(stream, 12, 45, y, item.title());
                y -= 20;
                y = writeWrapped(stream, item.formula(), y, "Formula: ");
                if (item.result() != null && !item.result().isEmpty()) {
                    y = writeWrapped(stream, item.result(), y, "Result: ");
                }
                y -= 15;
            }
        } finally {
            if (stream != null) {
                stream.close();
            }
        }
    }

    private static float writeWrapped(PDPageContentStream stream, String source, float y, String label) throws IOException {
        // PDFBox's standard Type1 font is ASCII-oriented. Escape non-ASCII rather than dropping content.
        String escaped = ascii(source == null ? "" : source).replace("\r", " ").replace("\n", " ");
        String full = label + escaped;
        while (!full.isEmpty()) {
            int count = Math.min(88, full.length());
            text(stream, 10, 45, y, full.substring(0, count));
            full = full.substring(count);
            y -= 15;
        }
        return y;
    }

    private static String ascii(String text) {
        StringBuilder b = new StringBuilder();
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (c >= 32 && c <= 126) {
                b.append(c);
            } else {
                b.append(String.format("\\u%04X", (int) c));
            }
        }
        return b.toString();
    }

    private static void text(PDPageContentStream stream, int fontSize, float x, float y, String text) throws IOException {
        stream.beginText();
        stream.setFont(PDType1Font.COURIER, fontSize);
        stream.newLineAtOffset(x, y);
        stream.showText(text);
        stream.endText();
    }
}
