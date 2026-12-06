package pdf_editor.rendering;

import pdf_editor.domain.PdfDocument;
import pdf_editor.domain.Structure;

import java.awt.Font;
import java.awt.FontMetrics;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;

/**
 * A structure's mark in the text, as LaTeX prints it:
 * <ul>
 *   <li>headings: "1.2" before the title ("Part I" for parts); \paragraph has none (its title is bold);</li>
 *   <li>statements: "Theorem 2.1."; proof: "Proof." and, at its \end, the square;</li>
 *   <li>items: the bullet or number, right-aligned in the space hanging left of the item's text;</li>
 *   <li>"Abstract" and "References" above their text; "Figure 1: " before a caption;</li>
 *   <li>nothing at all (no width) for title lines and for the begin and end of other environments: their
 *       effect is the paragraph's indentation, alignment and the text style.</li>
 * </ul>
 * It is one object, so numbers change without touching the text. A little room above headings and
 * statements stands in for LaTeX's vertical skips.
 */
public final class StructureLabel implements InlineObject {
    private static final String QED = "∎";

    private final Structure kind;
    private final String number;
    private final String argument;   // a minipage's width, a multicols' columns (kept for the round trip)
    private final int size;
    private final String family;
    private final boolean bold;
    private final boolean italic;   // the style typed after it (kept for the round trip)
    private final Font font;
    private final String text;
    private final int width;
    private final int height;
    private final int ascent;
    private final int room;

    private StructureLabel(Structure kind, String number, String argument, int size, String family, boolean bold,
                           boolean italic) {
        this.kind = kind;
        this.number = number;
        this.argument = argument;
        this.size = Math.max(1, size);
        this.family = family;
        this.bold = bold;
        this.italic = italic;
        text = text(kind, number == null ? "" : number);
        int style = kind.isProof() || kind == Structure.PARAGRAPH ? Font.ITALIC
                : kind.isItem() || kind.isEnd() || kind.isCaption() ? Font.PLAIN : Font.BOLD;
        // the square and some bullets aren't in every text font; the logical serif font has them
        boolean symbol = kind.isEnd() || kind.isItem();
        font = new Font(symbol ? Font.SERIF : family, style, this.size);
        FontMetrics fm = metrics(font);
        room = kind.isHeading() || kind.hasHeadingParagraph() ? Math.round(this.size * 0.6f)
                : kind.isStatement() || kind.isProof() || kind.isCaption() ? Math.round(this.size * 0.3f) : 0;
        width = kind.isItem() && !text.isEmpty() ? ParagraphFormats.ITEM_BOX : endsProof()
                ? Math.round(this.size * 0.45f) + qedSide() + 1 : text.isEmpty() ? 0 : fm.stringWidth(text);
        // like a text glyph in Swing: the font's height, with its baseline at height - descent
        height = fm.getHeight() + room;
        ascent = room + fm.getHeight() - fm.getDescent();
    }

    private static String text(Structure kind, String n) {
        if (kind == Structure.PART) {
            return kind.title() + " " + n + " ";
        }
        if (kind.isHeading()) {
            return n.isEmpty() ? "" : n + " ";
        }
        if (kind.isStatement()) {
            return kind.title() + (n.isEmpty() ? "" : " " + n) + ". ";
        }
        if (kind.isProof()) {
            return kind.title() + ". ";
        }
        if (kind.hasHeadingParagraph()) {
            return kind.title();
        }
        if (kind.isItem()) {
            return n;
        }
        if (kind.isCaption()) {
            return n.isEmpty() ? "" : n + ": ";   // "Figure 2: "
        }
        if (kind.isEnd()) {
            return Structure.PROOF.texName().equals(n) ? " " + QED : "";
        }
        return "";   // title lines, other environments' begin
    }

    // the end of a proof: amsthm's open square, drawn (not a font glyph, which not every font has)
    private boolean endsProof() {
        return kind.isEnd() && Structure.PROOF.texName().equals(number);
    }

    private int qedSide() {
        return Math.max(3, Math.round(size * 0.55f));
    }

    public static StructureLabel of(PdfDocument.NoteSpan span) {
        return new StructureLabel(span.structure(), span.number(), span.source(), span.size(), span.fontFamily(),
                span.bold(), span.italic());
    }

    public Structure kind() {
        return kind;
    }

    /** What it reads, e.g. "Theorem 2.1. " (for tests and accessibility). */
    public String text() {
        return text;
    }

    @Override
    public int getIconWidth() {
        return width;
    }

    @Override
    public int getIconHeight() {
        return height;
    }

    @Override
    public int ascent() {
        return ascent;
    }

    /** Selected, it is highlighted like the text beside it: not the room above a heading. */
    @Override
    public int highlightTop() {
        return room;
    }

    @Override
    public void paint(Graphics2D g, float x, float top) {
        if (text.isEmpty()) {
            return;
        }
        Graphics2D c = (Graphics2D) g.create();
        if (endsProof()) {
            try {
                c.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
                c.setColor(InlineFormula.INK);
                c.setStroke(new java.awt.BasicStroke(Math.max(0.6f, size / 18f)));
                float side = qedSide();
                c.draw(new java.awt.geom.Rectangle2D.Float(x + width - side - 0.5f, top + ascent - side, side, side));
            } finally {
                c.dispose();
            }
            return;
        }
        try {
            c.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
            c.setColor(InlineFormula.INK);
            c.setFont(font);
            // an item's label sits at the right of its hanging space, a small gap before the text
            float at = kind.isItem() ? x + width - c.getFontMetrics().stringWidth(text) - size * 0.4f : x;
            c.drawString(text, at, top + ascent);
        } finally {
            c.dispose();
        }
    }

    @Override
    public PdfDocument.NoteSpan span(int size, String fontFamily, boolean bold, boolean italic) {
        return PdfDocument.NoteSpan.label(kind, argument, bold, italic, size, fontFamily).withNumber(number);
    }

    @Override
    public InlineObject zoomed(int size, double zoom) {
        return new StructureLabel(kind, number, argument, size, family, bold, italic);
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
