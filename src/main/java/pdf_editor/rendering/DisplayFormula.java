package pdf_editor.rendering;

import pdf_editor.domain.PdfDocument;
import pdf_editor.domain.Structure;

import java.awt.Font;
import java.awt.FontMetrics;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;

/**
 * A formula on a line of its own, in display style, centred across the text column with its equation
 * number (if any) at the right margin, as LaTeX's {@code \[ \]}, {@code equation}, {@code align*} and
 * {@code gather*} set it (align and gather lines are separated by {@code \\}, align columns by {@code &}).
 * It is as wide as the column, so it always takes a row to itself; the room above and below is part of it.
 */
public final class DisplayFormula implements FormulaObject {
    /** The body's text column (page body minus the text insets), less a pixel so it always fits a row. */
    static final float COLUMN = PdfDocument.BODY_WIDTH - NoteTextDocumentFactory.TEXT_INSETS.left
            - NoteTextDocumentFactory.TEXT_INSETS.right - 1;

    private final String latex;
    private final Structure kind;
    private final String number;
    private final int size;
    private final String family;
    private final double zoom;
    private final InlineFormula formula;
    private final Font numberFont;

    private DisplayFormula(String latex, Structure kind, String number, int size, String family, double zoom) {
        this.latex = latex;
        this.kind = kind;
        this.number = number;
        this.size = Math.max(1, size);
        this.family = family;
        this.zoom = zoom;
        this.formula = InlineFormula.of(typeset(kind, latex), this.size);
        this.numberFont = new Font(family, Font.PLAIN, this.size);
    }

    // what is typeset: the lines of align*/gather* inside their amsmath inner environments
    private static String typeset(Structure kind, String latex) {
        return switch (kind) {
            case ALIGN -> "\\displaystyle\\begin{aligned}" + latex + "\\end{aligned}";
            case GATHER -> "\\displaystyle\\begin{gathered}" + latex + "\\end{gathered}";
            default -> "\\displaystyle " + latex;
        };
    }

    public static DisplayFormula of(PdfDocument.NoteSpan span) {
        return new DisplayFormula(span.math(), span.structure(), span.number(), span.size(), span.fontFamily(), 1.0);
    }

    public Structure kind() {
        return kind;
    }

    public boolean numbered() {
        return kind.isNumbered();
    }

    /** Its equation number as printed, e.g. "(3)"; empty when unnumbered or not numbered yet. */
    public String label() {
        return numbered() && number != null ? "(" + number + ")" : "";
    }

    private int room() {
        return Math.round(size * 0.5f);
    }

    @Override
    public String latex() {
        return latex;
    }

    @Override
    public FormulaObject withLatex(String newLatex) {
        return new DisplayFormula(newLatex.strip(), kind, number, size, family, zoom);
    }

    // sizes follow the formula, which changes once TeX's version arrives
    @Override
    public int getIconWidth() {
        return Math.max(1, (int) (COLUMN * zoom));
    }

    @Override
    public int getIconHeight() {
        return room() + formula.getIconHeight() + room();
    }

    @Override
    public int ascent() {
        return room() + formula.ascent();
    }

    /** Drawn by the real TeX engine. */
    public boolean byTex() {
        return formula.byTex();
    }

    @Override
    public void paint(Graphics2D g, float x, float top) {
        int width = getIconWidth();
        formula.paint(g, x + Math.max(0, (width - formula.getIconWidth()) / 2f), top + room());
        String label = label();
        if (label.isEmpty()) {
            return;
        }
        Graphics2D c = (Graphics2D) g.create();
        try {
            c.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
            c.setColor(InlineFormula.INK);
            c.setFont(numberFont);
            c.drawString(label, x + width - metrics(numberFont).stringWidth(label), top + ascent());
        } finally {
            c.dispose();
        }
    }

    @Override
    public PdfDocument.NoteSpan span(int size, String fontFamily, boolean bold, boolean italic) {
        return PdfDocument.NoteSpan.display(latex, kind, size, fontFamily).withNumber(numbered() ? number : null);
    }

    @Override
    public InlineObject zoomed(int size, double zoom) {
        return new DisplayFormula(latex, kind, number, size, family, zoom);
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
