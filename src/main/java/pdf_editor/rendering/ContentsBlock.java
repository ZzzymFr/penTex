package pdf_editor.rendering;

import pdf_editor.domain.PdfDocument;
import pdf_editor.domain.Structure;
import pdf_editor.domain.StructureNumbering;

import java.awt.BasicStroke;
import java.awt.Font;
import java.awt.FontMetrics;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.util.List;

/**
 * The table of contents, as \tableofcontents prints it: a "Contents" heading, then one line per heading
 * with its number, title, dotted leaders and page. As wide as the text column, so it takes rows to itself.
 */
public final class ContentsBlock implements InlineObject {
    private final List<StructureNumbering.Entry> entries;
    private final String encoded;
    private final int size;
    private final String family;
    private final double zoom;
    private final Font heading;
    private final Font plain;
    private final Font strong;
    private final int headingHeight;
    private final int lineHeight;
    private final int room;

    private ContentsBlock(String encoded, int size, String family, double zoom) {
        this.encoded = encoded;
        this.entries = StructureNumbering.decode(encoded);
        this.size = Math.max(1, size);
        this.family = family;
        this.zoom = zoom;
        heading = new Font(family, Font.BOLD, Math.round(this.size * 1.4f));
        plain = new Font(family, Font.PLAIN, this.size);
        strong = new Font(family, Font.BOLD, this.size);
        headingHeight = metrics(heading).getHeight();
        lineHeight = metrics(plain).getHeight();
        room = Math.round(this.size * 0.6f);
    }

    public static ContentsBlock of(PdfDocument.NoteSpan span) {
        return new ContentsBlock(span.number(), span.size(), span.fontFamily(), 1.0);
    }

    public List<StructureNumbering.Entry> entries() {
        return entries;
    }

    @Override
    public int getIconWidth() {
        return Math.max(1, (int) (DisplayFormula.COLUMN * zoom));
    }

    @Override
    public int getIconHeight() {
        return room + headingHeight + room / 2 + entries.size() * lineHeight + room;
    }

    @Override
    public int ascent() {
        return room + metrics(heading).getAscent();
    }

    private static int indent(Structure kind, int size) {
        return switch (kind) {
            case SUBSECTION -> Math.round(size * 1.5f);
            case SUBSUBSECTION -> Math.round(size * 3.8f);
            default -> 0;
        };
    }

    @Override
    public void paint(Graphics2D g, float x, float top) {
        Graphics2D c = (Graphics2D) g.create();
        try {
            c.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
            c.setColor(InlineFormula.INK);
            c.setFont(heading);
            float y = top + room + c.getFontMetrics().getAscent();
            c.drawString(Structure.CONTENTS.title(), x, y);
            y = top + room + headingHeight + room / 2f;
            float right = x + getIconWidth();
            for (StructureNumbering.Entry e : entries) {
                boolean bold =
                        e.kind() == Structure.PART || e.kind() == Structure.CHAPTER || e.kind() == Structure.SECTION;
                c.setFont(bold ? strong : plain);
                FontMetrics fm = c.getFontMetrics();
                float baseline = y + fm.getAscent();
                float at = x + indent(e.kind(), size);
                String number = e.number() == null ? "" : (e.kind() == Structure.PART ? "Part " : "") + e.number();
                if (!number.isEmpty()) {
                    c.drawString(number, at, baseline);
                    at += Math.max(fm.stringWidth(number) + size * 0.8f, size * 2.3f);
                }
                String page = String.valueOf(e.page());
                float pageX = right - fm.stringWidth(page);
                String title = e.title();
                while (!title.isEmpty() && at + fm.stringWidth(title) > pageX - size) {
                    title = title.substring(0, title.length() - 1);
                }
                c.drawString(title, at, baseline);
                c.drawString(page, pageX, baseline);
                // dotted leaders between title and page
                float from = at + fm.stringWidth(title) + size * 0.5f;
                float to = pageX - size * 0.5f;
                if (to > from) {
                    c.setStroke(new BasicStroke(Math.max(0.6f, size / 14f), BasicStroke.CAP_ROUND,
                            BasicStroke.JOIN_ROUND,
                            1f, new float[]{0.01f, size * 0.45f}, 0f));
                    c.draw(new java.awt.geom.Line2D.Float(from, baseline - 1, to, baseline - 1));
                }
                y += lineHeight;
            }
        } finally {
            c.dispose();
        }
    }

    @Override
    public PdfDocument.NoteSpan span(int size, String fontFamily, boolean bold, boolean italic) {
        return PdfDocument.NoteSpan.label(Structure.CONTENTS, false, false, size, fontFamily).withNumber(encoded);
    }

    @Override
    public InlineObject zoomed(int size, double zoom) {
        return new ContentsBlock(encoded, size, family, zoom);
    }

    private static FontMetrics metrics(Font font) {
        BufferedImage scratch = new BufferedImage(1, 1, BufferedImage.TYPE_INT_ARGB);
        Graphics2D g = scratch.createGraphics();
        try {
            return g.getFontMetrics(font);
        } finally {
            g.dispose();
        }
    }
}
