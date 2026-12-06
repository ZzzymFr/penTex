package pdf_editor.rendering;

import pdf_editor.domain.PdfDocument;
import pdf_editor.domain.Structure;
import pdf_editor.domain.Tabular;

import java.awt.BasicStroke;
import java.awt.Font;
import java.awt.FontMetrics;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.geom.Line2D;
import java.awt.image.BufferedImage;
import java.util.ArrayList;
import java.util.List;

/**
 * A {@code tabular} or {@code array}, drawn from its LaTeX: columns as wide as their widest cell, cells
 * aligned as their column says, {@code |} and {@code \hline} rules. Tabular cells are text that may hold
 * {@code $...$} formulas (and {@code \textbf{..}}/{@code \textit{..}} around a whole cell); array cells
 * are formulas. It sits alone on its paragraph, which places it (left, or centred in a float or center);
 * a table wider than the text column is drawn smaller to fit it. Sizes follow its formulas, which change
 * once TeX's versions arrive, so they are measured when asked.
 */
public final class TableBlock implements InlineObject {
    private final String latex;
    private final Structure kind;
    private final int size;
    private final String family;
    private final double zoom;
    private final Tabular table;
    private final Font plain;
    private final Font bold;
    private final Font italic;
    private final FontMetrics plainMetrics;
    private final FontMetrics boldMetrics;
    private final FontMetrics italicMetrics;
    private final List<List<Cell>> cells = new ArrayList<>();

    private record Piece(String text, InlineFormula formula) {
    }

    private record Cell(Font font, List<Piece> pieces) {
    }

    private record Geometry(int[] columns, int[] ascents, int[] descents, int width, int height, double scale) {
    }

    private Geometry geometry;
    private long measuredWith = Long.MIN_VALUE;

    private TableBlock(String latex, Structure kind, int size, String family, double zoom) {
        this.latex = latex;
        this.kind = kind;
        this.size = Math.max(1, size);
        this.family = family;
        this.zoom = zoom;
        Tabular parsed;
        try {
            parsed = Tabular.parse(latex);
        } catch (RuntimeException unreadable) {
            parsed = Tabular.empty(1, 1).withCell(0, 0, latex);
        }
        table = parsed;
        plain = new Font(family, Font.PLAIN, this.size);
        bold = plain.deriveFont(Font.BOLD);
        italic = plain.deriveFont(Font.ITALIC);
        plainMetrics = metrics(plain);
        boldMetrics = metrics(bold);
        italicMetrics = metrics(italic);
        for (List<String> row : table.rows()) {
            List<Cell> line = new ArrayList<>();
            for (String cell : row) {
                line.add(cell(cell));
            }
            cells.add(line);
        }
    }

    public static TableBlock of(PdfDocument.NoteSpan span) {
        return new TableBlock(span.source(), span.structure(), span.size(), span.fontFamily(), 1.0);
    }

    public Structure kind() {
        return kind;
    }

    /** What follows its \begin: the column spec and the rows. */
    public String latex() {
        return latex;
    }

    public Tabular table() {
        return table;
    }

    // ---- cells ----

    private Cell cell(String source) {
        String text = source.strip();
        Font font = plain;
        if (kind == Structure.ARRAY) {   // math cells
            return new Cell(font, text.isEmpty() ? List.of() : List.of(new Piece(null, InlineFormula.of(text, size))));
        }
        for (String[] wrap : new String[][]{{"\\textbf{", "b"}, {"\\textit{", "i"}, {"\\emph{", "i"}}) {
            if (text.startsWith(wrap[0]) && text.endsWith("}") && balanced(text.substring(wrap[0].length(),
                    text.length() - 1))) {
                text = text.substring(wrap[0].length(), text.length() - 1);
                font = wrap[1].equals("b") ? bold : italic;
            }
        }
        List<Piece> pieces = new ArrayList<>();
        StringBuilder run = new StringBuilder();
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (c == '\\' && i + 1 < text.length() && "&%$#_{}".indexOf(text.charAt(i + 1)) >= 0) {
                run.append(text.charAt(++i));
                continue;
            }
            if (c == '~') {
                run.append(' ');
                continue;
            }
            if (c == '$') {
                int end = text.indexOf('$', i + 1);
                while (end > 0 && text.charAt(end - 1) == '\\') {
                    end = text.indexOf('$', end + 1);
                }
                if (end > i + 1) {
                    if (!run.isEmpty()) {
                        pieces.add(new Piece(run.toString(), null));
                        run.setLength(0);
                    }
                    pieces.add(new Piece(null, InlineFormula.of(text.substring(i + 1, end), size)));
                    i = end;
                    continue;
                }
            }
            run.append(c);
        }
        if (!run.isEmpty()) {
            pieces.add(new Piece(run.toString(), null));
        }
        return new Cell(font, pieces);
    }

    private static boolean balanced(String text) {
        int depth = 0;
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (c == '\\') {
                i++;
                continue;
            }
            if (c == '{') {
                depth++;
            } else if (c == '}' && --depth < 0) {
                return false;
            }
        }
        return depth == 0;
    }

    private FontMetrics metrics(Cell cell) {
        return cell.font() == bold ? boldMetrics : cell.font() == italic ? italicMetrics : plainMetrics;
    }

    private int width(Cell cell) {
        int w = 0;
        for (Piece p : cell.pieces()) {
            w += p.formula() != null ? p.formula().getIconWidth() : metrics(cell).stringWidth(p.text());
        }
        return w;
    }

    // ---- geometry (in points at this size, before scaling to fit) ----

    private int pad() {
        return Math.round(size * 0.5f);
    }

    private int vpad() {
        return Math.round(size * 0.15f);
    }

    private int room() {
        return Math.round(size * 0.4f);
    }

    private Geometry geometry() {
        long signature = 17;
        for (List<Cell> row : cells) {
            for (Cell cell : row) {
                for (Piece p : cell.pieces()) {
                    if (p.formula() != null) {
                        signature =
                                signature * 31 + p.formula().getIconWidth() * 7919L + p.formula().getIconHeight() * 31L
                                + p.formula().ascent();
                    }
                }
            }
        }
        if (geometry != null && signature == measuredWith) {
            return geometry;
        }
        int columns = table.columns().size();
        int rows = cells.size();
        int[] widths = new int[columns];
        int[] ascents = new int[rows];
        int[] descents = new int[rows];
        for (int r = 0; r < rows; r++) {
            ascents[r] = plainMetrics.getAscent();
            descents[r] = plainMetrics.getDescent();
            for (int c = 0; c < columns; c++) {
                Cell cell = cells.get(r).get(c);
                widths[c] = Math.max(widths[c], width(cell));
                for (Piece p : cell.pieces()) {
                    if (p.formula() == null) {
                        continue;
                    }
                    ascents[r] = Math.max(ascents[r], p.formula().ascent());
                    descents[r] = Math.max(descents[r], p.formula().getIconHeight() - p.formula().ascent());
                }
            }
        }
        int width = 0;
        int height = 2 * room();
        for (int c = 0; c < columns; c++) {
            widths[c] += 2 * pad();
            width += widths[c];
        }
        for (int r = 0; r < rows; r++) {
            height += ascents[r] + descents[r] + 2 * vpad();
        }
        double cap = DisplayFormula.COLUMN * zoom;
        double scale = width > cap ? cap / width : 1;
        geometry = new Geometry(widths, ascents, descents, width, height, scale);
        measuredWith = signature;
        return geometry;
    }

    @Override
    public int getIconWidth() {
        Geometry g = geometry();
        return Math.max(1, (int) (g.width() * g.scale()));
    }

    @Override
    public int getIconHeight() {
        Geometry g = geometry();
        return Math.max(1, (int) (g.height() * g.scale()));
    }

    /** It rests on the baseline: the text after it (its newline) hangs below. */
    @Override
    public int ascent() {
        return getIconHeight();
    }

    @Override
    public void paint(Graphics2D g, float x, float top) {
        Geometry geo = geometry();
        Graphics2D c = (Graphics2D) g.create();
        try {
            c.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            c.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
            c.translate(x, top);
            c.scale(geo.scale(), geo.scale());
            c.setColor(InlineFormula.INK);
            c.setStroke(new BasicStroke(Math.max(0.5f, size / 25f)));
            int columns = geo.columns().length;
            int rows = cells.size();
            float[] lefts = new float[columns + 1];
            for (int k = 0; k < columns; k++) {
                lefts[k + 1] = lefts[k] + geo.columns()[k];
            }
            float[] tops = new float[rows + 1];
            tops[0] = room();
            for (int r = 0; r < rows; r++) {
                tops[r + 1] = tops[r] + geo.ascents()[r] + geo.descents()[r] + 2 * vpad();
            }
            for (int r = 0; r <= rows; r++) {
                if (table.horizontalRules().get(r)) {
                    c.draw(new Line2D.Float(0, tops[r], lefts[columns], tops[r]));
                }
            }
            for (int k = 0; k <= columns; k++) {
                if (table.verticalRules().get(k)) {
                    c.draw(new Line2D.Float(lefts[k], tops[0], lefts[k], tops[rows]));
                }
            }
            for (int r = 0; r < rows; r++) {
                float baseline = tops[r] + vpad() + geo.ascents()[r];
                for (int k = 0; k < columns; k++) {
                    Cell cell = cells.get(r).get(k);
                    int spare = geo.columns()[k] - 2 * pad() - width(cell);
                    float at = lefts[k] + pad() + switch (table.columns().get(k)) {
                        case CENTER -> spare / 2f;
                        case RIGHT -> spare;
                        default -> 0;
                    };
                    c.setFont(cell.font());
                    for (Piece p : cell.pieces()) {
                        if (p.formula() != null) {
                            p.formula().paint(c, at, baseline - p.formula().ascent());
                            at += p.formula().getIconWidth();
                        } else {
                            c.drawString(p.text(), at, baseline);
                            at += metrics(cell).stringWidth(p.text());
                        }
                    }
                }
            }
        } finally {
            c.dispose();
        }
    }

    @Override
    public PdfDocument.NoteSpan span(int size, String fontFamily, boolean bold, boolean italic) {
        return PdfDocument.NoteSpan.block(kind, latex, size, fontFamily);
    }

    @Override
    public InlineObject zoomed(int size, double zoom) {
        return new TableBlock(latex, kind, size, family, zoom);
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
