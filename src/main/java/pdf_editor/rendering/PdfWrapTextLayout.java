package pdf_editor.rendering;

import pdf_editor.domain.PdfDocument;

import java.awt.Color;
import java.awt.Font;
import java.awt.FontMetrics;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;

/**
 * Print-layout adapter for the Word-style body. A wrap-text placement creates a
 * rectangular exclusion in the body, with a small text-to-image gutter.
 * Both the on-screen page and PDFBox exporter render the exact same line layout.
 * No Swing view or PDFBox classes leak into the document domain.
 */
public final class PdfWrapTextLayout {
    private static final float GUTTER = 9f;
    private static final float INSET_X = NoteTextDocumentFactory.TEXT_INSETS.left;
    private static final float INSET_Y = NoteTextDocumentFactory.TEXT_INSETS.top;
    private static final Color INK = new Color(31, 48, 72);

    private PdfWrapTextLayout() {
    }

    /** A run of one style on a line; {@code baseline} is where its text (or formula) baseline is drawn. */
    public record Segment(String text, PdfDocument.NoteSpan style, float x, float baseline) {
    }

    public record Line(float top, float baseline, float height, List<Segment> segments) {
    }

    public record Page(int from, int until, List<Line> lines) {
    }

    private record Glyph(char character, PdfDocument.NoteSpan style) {
    }

    private record Slot(float x, float width) {
    }

    private static List<Glyph> glyphs(List<PdfDocument.NoteSpan> spans) {
        List<Glyph> all = new ArrayList<>();
        for (PdfDocument.NoteSpan span : spans) {
            for (char c : span.text().toCharArray()) {
                all.add(new Glyph(c, span));
            }
        }
        return all;
    }

    private static Font font(PdfDocument.NoteSpan span) {
        int style = (span.bold() ? Font.BOLD : 0) | (span.italic() ? Font.ITALIC : 0);
        return new Font(span.fontFamily(), style, span.size());
    }

    private static InlineObject object(PdfDocument.NoteSpan span) {
        return InlineObjects.of(span);
    }

    // Measures match the Swing editor: a formula is its icon; text uses the font's
    // height minus descent above the baseline, as Swing's glyph views do.
    private static float advance(Graphics2D g, Glyph glyph) {
        return glyph.style().isObject() ? object(glyph.style()).getIconWidth()
                : g.getFontMetrics(font(glyph.style())).charWidth(glyph.character());
    }

    private static PdfDocument.NoteSpan asText(PdfDocument.NoteSpan span) {
        return span.isObject() ? new PdfDocument.NoteSpan(" ", span.bold(), span.italic(), span.underline(),
                span.size(), span.fontFamily()) : span;
    }

    // A piece's height in a Swing row (GlyphView/IconView preferred span, truncated to int as BoxView does).
    private static int swingSpan(Graphics2D g, Glyph glyph) {
        if (glyph.style().isObject()) {
            return object(glyph.style()).getIconHeight();
        }
        return g.getFontMetrics(font(glyph.style())).getHeight();
    }

    // Its part above the baseline exactly as BoxView computes it: (int)(alignment * span), with the
    // same float alignment GlyphView ((h - d) / h) and our formula view report.
    private static int swingAscent(Graphics2D g, Glyph glyph) {
        return swingAscent(g, glyph.style());
    }

    private static int swingAscent(Graphics2D g, PdfDocument.NoteSpan style) {
        if (style.isObject()) {
            InlineObject f = object(style);
            return (int) (f.alignment() * f.getIconHeight());
        }
        FontMetrics fm = g.getFontMetrics(font(style));
        float h = fm.getHeight();
        float d = fm.getDescent();
        float align = h > 0 ? (h - d) / h : 0;
        return (int) (align * (int) h);
    }

    // Where Swing draws this piece: it hangs from the row baseline by its (clipped) ascent; text is then
    // drawn at height - descent below its top (GlyphPainter1), a formula's own baseline is its ascent.
    private static float drawnBaseline(Graphics2D g, PdfDocument.NoteSpan style, float top, int rowAscent) {
        float pieceTop = top + rowAscent - Math.min(swingAscent(g, style), rowAscent);
        if (style.isObject()) {
            return pieceTop + object(style).ascent();
        }
        FontMetrics fm = g.getFontMetrics(font(style));
        return pieceTop + fm.getHeight() - fm.getDescent();
    }

    private static List<Slot> available(float y, float height, List<PdfDocument.Placement> objects) {
        float left = PdfDocument.BODY_LEFT + INSET_X;
        float right = PdfDocument.BODY_LEFT + PdfDocument.BODY_WIDTH - INSET_X;
        List<float[]> exclusions = new ArrayList<>();
        for (PdfDocument.Placement p : objects) {
            if (p.isNote() || p.imageLayer() != PdfDocument.ImageLayer.WRAP_TEXT) {
                continue;
            }
            if (y + height <= p.y() - GUTTER || y >= p.y() + p.height() + GUTTER) {
                continue;
            }
            float from = Math.max(left, p.x() - GUTTER);
            float to = Math.min(right, p.x() + p.width() + GUTTER);
            if (from < to) {
                exclusions.add(new float[]{from, to});
            }
        }
        exclusions.sort(Comparator.comparingDouble(a -> a[0]));
        List<Slot> slots = new ArrayList<>();
        float start = left;
        for (float[] ex : exclusions) {
            if (ex[0] > start) {
                slots.add(new Slot(start, ex[0] - start));
            }
            start = Math.max(start, ex[1]);
        }
        if (start < right) {
            slots.add(new Slot(start, right - start));
        }
        slots.removeIf(s -> s.width() < 20);
        return slots;
    }

    private static Slot preferredSlot(float y, float height, List<PdfDocument.Placement> placements) {
        return available(y, height, placements).stream().max(Comparator.comparingDouble(Slot::width)).orElse(null);
    }

    /** Place as much text as fits on this A4 page, starting at a story offset. */
    public static Page page(List<PdfDocument.NoteSpan> story, int from,
                            List<PdfDocument.Placement> objects) {
        return page(List.of(), story, from, objects);
    }

    /**
     * Place as much text as fits on this A4 page, starting at a story offset; {@code before} is the text of
     * the pages before the story (the environments still open there indent and align its paragraphs).
     */
    public static Page page(List<PdfDocument.NoteSpan> before, List<PdfDocument.NoteSpan> story, int from,
                            List<PdfDocument.Placement> objects) {
        Objects.requireNonNull(before);
        Objects.requireNonNull(story);
        Objects.requireNonNull(objects);
        List<Glyph> chars = glyphs(story);
        List<ParagraphFormats.Format> formats = ParagraphFormats.of(before, story);
        int[] starts = ParagraphFormats.starts(story);
        if (from < 0 || from > chars.size()) {
            throw new IndexOutOfBoundsException(from);
        }
        BufferedImage measure = new BufferedImage(1, 1, BufferedImage.TYPE_INT_ARGB);
        Graphics2D graphics = measure.createGraphics();
        List<Line> lines = new ArrayList<>();
        int at = from;
        float top = PdfDocument.BODY_TOP + INSET_Y;
        float bottom = PdfDocument.BODY_TOP + PdfDocument.BODY_HEIGHT - INSET_Y;
        try {
            while (at < chars.size()) {
                int paragraph = paragraphAt(starts, at);
                ParagraphFormats.Format format = formats.get(paragraph);
                if (format.column() != null) {
                    // a minipage or multicols: its paragraphs on this page, in their columns
                    Laid group = group(graphics, chars, formats, starts, at, paragraph, top, bottom, lines.isEmpty());
                    if (group == null) {
                        break;
                    }
                    lines.addAll(group.lines());
                    at = group.until();
                    top += group.height();
                    if (group.partial()) {
                        break;
                    }
                    continue;
                }
                FontMetrics initial = graphics.getFontMetrics(font(chars.get(at).style()));
                // Same line pitch as the Swing text editor (font height), so text stays put
                // when the Write editor closes and this layout takes over drawing it.
                float height = Math.max(1, initial.getHeight());
                Slot slot = preferredSlot(top, height, objects);
                if (slot == null) {
                    // An image may span the entire text column; resume below it.
                    top += height;
                    if (top + height > bottom) {
                        break;
                    }
                    continue;
                }
                if (top + height > bottom) {
                    break;
                }
                Row row = row(graphics, chars, starts, formats, at, slot.x(), slot.width(), top);
                if (top + row.line().height() > bottom) {
                    break;
                }
                lines.add(row.line());
                at = row.next();
                top += row.line().height();
            }
        } finally {
            graphics.dispose();
        }
        return new Page(from, at, List.copyOf(lines));
    }

    /** One laid row, and where the next one starts; {@code endsParagraph} when it took its paragraph's newline. */
    private record Row(Line line, int next, boolean endsParagraph) {
    }

    /**
     * The row starting at {@code at} in a slot of the text column ({@code slotX}, {@code slotWidth}) with its
     * top at {@code top}: Swing's row layout, integer for integer.
     */
    private static Row row(Graphics2D graphics, List<Glyph> chars, int[] starts, List<ParagraphFormats.Format> formats,
                           int at, float slotX, float slotWidth, float top) {
        float height = Math.max(1, graphics.getFontMetrics(font(chars.get(at).style())).getHeight());
        // the paragraph's indents narrow the slot as Swing's paragraph insets do; its first row
        // moves by the first-line indent (left of the others when an item's label hangs)
        int paragraph = paragraphAt(starts, at);
        ParagraphFormats.Format format = formats.get(paragraph);
        int firstLine = at == starts[paragraph] ? format.firstLine() : 0;
        float rowLeft = slotX + format.left() + firstLine;
        float rowWidth = slotWidth - format.left() - format.right() - firstLine;
        float used = 0;
        int end = at;
        int lastSpace = -1;
        // Swing's row layout, integer for integer: the line holds the tallest part above the
        // baseline plus the deepest part below it (text and inline formulas alike).
        int ascent = swingAscent(graphics, chars.get(at));
        int below = swingSpan(graphics, chars.get(at)) - ascent;
        boolean newline = false;
        while (end < chars.size()) {
            Glyph glyph = chars.get(end);
            if (glyph.character() == '\n') {
                newline = true;
                break;
            }
            float advance = advance(graphics, glyph);
            if (used + advance > rowWidth && end > at) {
                break;
            }
            if (used + advance > rowWidth) {
                end++;
                used += advance;
                break;
            }
            used += advance;
            int glyphAscent = swingAscent(graphics, glyph);
            ascent = Math.max(ascent, glyphAscent);
            below = Math.max(below, swingSpan(graphics, glyph) - glyphAscent);
            if (Character.isWhitespace(glyph.character())) {
                lastSpace = end;
            }
            end++;
        }
        if (!newline && end < chars.size() && lastSpace > at) {
            end = lastSpace + 1;
        }
        if (end == at && !newline) {
            end++;
        }
        // Swing keeps a paragraph's newline on its last row (and an invisible final newline in the
        // text's last font after the very last character); it counts toward that row's height.
        Glyph lineEnd = newline ? chars.get(end)
                : end >= chars.size() ? new Glyph('\n', asText(chars.get(chars.size() - 1).style())) : null;
        if (lineEnd != null) {
            int endAscent = swingAscent(graphics, lineEnd);
            ascent = Math.max(ascent, endAscent);
            below = Math.max(below, swingSpan(graphics, lineEnd) - endAscent);
        }
        int rowHeight = ascent + below;
        float tallest = Math.max(height, rowHeight);
        // BoxView.baselineLayout: the row's baseline is (int)(span * ascent/span), which can land 1px
        // above the tallest ascent; each piece then hangs from it, clipped the same way.
        int rowAscent = rowHeight > 0 ? (int) (rowHeight * ((float) ascent / rowHeight)) : ascent;
        List<Segment> fragments = new ArrayList<>();
        float x = rowLeft + alignment(graphics, chars, at, end, format,
                slotWidth - format.left() - format.right(), firstLine);
        StringBuilder run = new StringBuilder();
        PdfDocument.NoteSpan style = null;
        float runX = x;
        for (int i = at; i < end; i++) {
            Glyph glyph = chars.get(i);
            if (style != glyph.style() && style != null || glyph.style().isObject() && !run.isEmpty()) {
                fragments.add(new Segment(run.toString(), style, runX, drawnBaseline(graphics, style, top, rowAscent)));
                run = new StringBuilder();
                runX = x;
            }
            style = glyph.style();
            run.append(glyph.character());
            x += advance(graphics, glyph);
        }
        if (style != null && !run.isEmpty()) {
            fragments.add(new Segment(run.toString(), style, runX, drawnBaseline(graphics, style, top, rowAscent)));
        }
        int next = newline ? end + 1 : end;
        return new Row(new Line(top, top + rowAscent, tallest, List.copyOf(fragments)), next,
                newline || next >= chars.size());
    }

    // ---- column layouts (minipage, multicols) ----

    /** Lines of a column layout on this page; {@code partial} when its first paragraph had to be cut at the page end
     * . */
    private record Laid(List<Line> lines, int until, float height, boolean partial) {
    }

    /**
     * The paragraphs of the column layout that starts at {@code at} (in {@code paragraph}): as many of them as
     * fit above {@code bottom}, placed by {@link ColumnLayout} from their heights at their column widths, as
     * the editor's view places them. Null when not even the first fits and the page already has lines.
     * A paragraph that runs over from the page before counts from where this page starts it.
     */
    private static Laid group(Graphics2D g, List<Glyph> chars, List<ParagraphFormats.Format> formats, int[] starts,
                              int at, int paragraph, float top, float bottom, boolean pageEmpty) {
        int id = formats.get(paragraph).column().group();
        List<Integer> from = new ArrayList<>();
        List<ColumnLayout.Column> columns = new ArrayList<>();
        for (int p = paragraph; p < formats.size(); p++) {
            ParagraphFormats.Format f = formats.get(p);
            int start = p == paragraph ? at : starts[p];
            // the empty paragraph after the text's final newline isn't laid out (nor set in columns)
            if (f.column() == null || f.column().group() != id || start >= chars.size()) {
                break;
            }
            from.add(start);
            columns.add(f.column());
        }
        float left = PdfDocument.BODY_LEFT + INSET_X;
        int text = (int) (PdfDocument.BODY_LEFT + PdfDocument.BODY_WIDTH - INSET_X - left);
        java.util.Map<Long, Integer> measured = new java.util.HashMap<>();
        for (int m = columns.size(); m >= 1; m--) {
            List<ColumnLayout.Column> prefix = columns.subList(0, m);
            int[] widths = ColumnLayout.widths(text, prefix);
            int[] heights = new int[m];
            for (int i = 0; i < m; i++) {
                int index = i;
                int width = widths[i];
                heights[i] = measured.computeIfAbsent(((long) i << 32) | width,
                        k -> paragraphHeight(g, chars, starts, formats, from.get(index), width));
            }
            ColumnLayout.Placed placed = ColumnLayout.place(text, prefix, heights);
            if (top + placed.height() > bottom) {
                continue;
            }
            List<Line> lines = new ArrayList<>();
            int until = at;
            for (int i = 0; i < m; i++) {
                float rowTop = top + placed.y()[i];
                Row row;
                int next = from.get(i);
                do {
                    row = row(g, chars, starts, formats, next, left + placed.x()[i], widths[i], rowTop);
                    lines.add(row.line());
                    rowTop += row.line().height();
                    next = row.next();
                } while (!row.endsParagraph());
                until = next;
            }
            return new Laid(lines, until, placed.height(), false);
        }
        if (!pageEmpty) {
            return null;
        }
        // not even its first paragraph fits on an empty page: as many of its rows as fit, in its column
        int width = ColumnLayout.widths(text, columns.subList(0, 1))[0];
        int x = ColumnLayout.place(text, columns.subList(0, 1), new int[]{0}).x()[0];
        List<Line> lines = new ArrayList<>();
        float rowTop = top;
        int next = at;
        while (next < chars.size()) {
            Row row = row(g, chars, starts, formats, next, left + x, width, rowTop);
            if (rowTop + row.line().height() > bottom) {
                break;
            }
            lines.add(row.line());
            rowTop += row.line().height();
            next = row.next();
            if (row.endsParagraph()) {
                break;
            }
        }
        return lines.isEmpty() ? null : new Laid(lines, next, rowTop - top, true);
    }

    // a paragraph's height (from start, to its newline) at a column width: the sum of its rows', as Swing's
    // paragraph view adds them up
    private static int paragraphHeight(Graphics2D g, List<Glyph> chars, int[] starts,
                                       List<ParagraphFormats.Format> formats,
                                       int start, int width) {
        float height = 0;
        int next = start;
        Row row;
        do {
            row = row(g, chars, starts, formats, next, 0, width, 0);
            height += row.line().height();
            next = row.next();
        } while (!row.endsParagraph());
        return (int) height;
    }

    private static int paragraphAt(int[] starts, int offset) {
        int p = java.util.Arrays.binarySearch(starts, offset);
        return p >= 0 ? p : -p - 2;
    }

    // Centred and right-aligned rows, as Swing's paragraph lays out its rows: the row's width (its pieces,
    // a trailing space included, plus its first-line indent) is set off by (int)(spare * alignment).
    private static float alignment(Graphics2D g, List<Glyph> chars, int at, int end, ParagraphFormats.Format format,
                                   float span, int firstLine) {
        if (format.align() == ParagraphFormats.Align.LEFT) {
            return 0;
        }
        int width = firstLine;
        for (int i = at; i < end; i++) {
            if (chars.get(i).character() != '\n') {
                width += (int) advance(g, chars.get(i));
            }
        }
        if (width >= span) {
            return 0;
        }
        float align = format.align() == ParagraphFormats.Align.CENTER ? 0.5f : 1f;
        return (int) ((span - width) * align);
    }

    /** The whole story reflowed from the first page: what {@code TextReflow} is bound to. */
    public static List<List<PdfDocument.NoteSpan>> reflow(List<PdfDocument.NoteSpan> story, PdfDocument snapshot) {
        return paginate(story, snapshot, 0);
    }

    /** Reflow the whole story, taking each page's actual wrap-text images into account. */
    public static List<List<PdfDocument.NoteSpan>> paginate(List<PdfDocument.NoteSpan> story,
                                                            PdfDocument snapshot, int firstPage) {
        Objects.requireNonNull(snapshot);
        // numbers follow on from the pages before, and label widths depend on them: number first
        List<PdfDocument.NoteSpan> before = new ArrayList<>();
        for (int p = 0; p < Math.min(firstPage, snapshot.pageCount()); p++) {
            before.addAll(snapshot.body(p));
        }
        story = pdf_editor.domain.StructureNumbering.number(before, story);
        if (PdfBodyFlowLayout.plainText(story).isEmpty()) {
            return List.of(List.of());
        }
        List<List<PdfDocument.NoteSpan>> result = layOut(before, story, snapshot, firstPage);
        // a table of contents lists the headings with their pages: fill it in, and lay out again if that
        // moved anything (its length can change); page numbers settle in a pass or two, as with LaTeX
        for (int pass = 0; pass < 3; pass++) {
            List<List<PdfDocument.NoteSpan>> all = new ArrayList<>();
            for (int p = 0; p < Math.min(firstPage, snapshot.pageCount()); p++) {
                all.add(snapshot.body(p));
            }
            all.addAll(result);
            List<PdfDocument.NoteSpan> filled = pdf_editor.domain.StructureNumbering.withContents(story,
                    pdf_editor.domain.StructureNumbering.encode(pdf_editor.domain.StructureNumbering.contents(all)));
            if (filled == story) {
                break;
            }
            story = filled;
            result = layOut(before, story, snapshot, firstPage);
        }
        return result;
    }

    private static List<List<PdfDocument.NoteSpan>> layOut(List<PdfDocument.NoteSpan> before,
                                                           List<PdfDocument.NoteSpan> story,
                                                           PdfDocument snapshot, int firstPage) {
        String text = PdfBodyFlowLayout.plainText(story);
        List<List<PdfDocument.NoteSpan>> result = new ArrayList<>();
        int offset = 0;
        int page = firstPage;
        while (offset < text.length()) {
            List<PdfDocument.Placement> images = page < snapshot.pageCount()
                    ? snapshot.placements(page) : List.of();
            Page layout = page(before, story, offset, images);
            if (layout.until() <= offset) {
                throw new IllegalStateException("Text cannot fit on page " + (page + 1));
            }
            result.add(PdfBodyFlowLayout.slice(story, offset, layout.until()));
            offset = layout.until();
            page++;
        }
        return List.copyOf(result);
    }

    /** Raster shared by PDF preview, export and the Swing page. */
    public static BufferedImage render(List<PdfDocument.NoteSpan> spans,
                                       List<PdfDocument.Placement> placements, int width, int height) {
        return render(List.of(), spans, placements, width, height);
    }

    /** As {@link #render(List, List, int, int)}, for a page that follows the text {@code before}. */
    public static BufferedImage render(List<PdfDocument.NoteSpan> before, List<PdfDocument.NoteSpan> spans,
                                       List<PdfDocument.Placement> placements, int width, int height) {
        width = Math.max(8, width);
        height = Math.max(8, height);
        BufferedImage image = new BufferedImage(width, height, BufferedImage.TYPE_INT_ARGB);
        Graphics2D g = image.createGraphics();
        try {
            paint(g, before, spans, placements, width, height);
        } finally {
            g.dispose();
        }
        return image;
    }

    /** Draw the body into a {@code width x height} box on any Graphics2D (screen raster or vector PDF). */
    public static void paint(Graphics2D g, List<PdfDocument.NoteSpan> spans,
                             List<PdfDocument.Placement> placements, int width, int height) {
        paint(g, List.of(), spans, placements, width, height);
    }

    /** As {@link #paint(Graphics2D, List, List, int, int)}, for a page that follows the text {@code before}. */
    public static void paint(Graphics2D g, List<PdfDocument.NoteSpan> before, List<PdfDocument.NoteSpan> spans,
                             List<PdfDocument.Placement> placements, int width, int height) {
        width = Math.max(8, width);
        height = Math.max(8, height);
        g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
        g.scale(width / (double) PdfDocument.BODY_WIDTH, height / (double) PdfDocument.BODY_HEIGHT);
        g.translate(-PdfDocument.BODY_LEFT, -PdfDocument.BODY_TOP);
        g.setColor(INK);
        for (Line line : page(before, spans, 0, placements).lines()) {
            for (Segment run : line.segments()) {
                if (run.style().isObject()) {
                    InlineObject f = object(run.style());
                    f.paint(g, run.x(), run.baseline() - f.ascent());
                    continue;
                }
                g.setFont(font(run.style()));
                g.drawString(run.text(), run.x(), run.baseline());
                if (run.style().underline()) {
                    FontMetrics fm = g.getFontMetrics();
                    float under = run.baseline() + Math.max(1, fm.getDescent() / 2f);
                    g.drawLine(Math.round(run.x()), Math.round(under),
                            Math.round(run.x() + fm.stringWidth(run.text())), Math.round(under));
                }
            }
        }
    }
}
