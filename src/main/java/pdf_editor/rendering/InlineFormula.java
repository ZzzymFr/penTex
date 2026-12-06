package pdf_editor.rendering;

import org.scilab.forge.jlatexmath.TeXConstants;
import org.scilab.forge.jlatexmath.TeXFormula;
import org.scilab.forge.jlatexmath.TeXIcon;

import java.awt.Color;
import java.awt.Component;
import java.awt.Font;
import java.awt.FontMetrics;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.Insets;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.lang.ref.WeakReference;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * One formula inside running text. Typeset by a real TeX engine when one is installed (see
 * {@link #useTex}); until that artwork is ready — or if TeX can't typeset it — JLaTeXMath draws it from
 * its bundled fonts. The text editor, the page layout and PDF export all size it with these exact
 * integers, so a line with a formula sits at the same place while typing and after the editor closes.
 */
public final class InlineFormula implements FormulaObject {
    static final Color INK = new Color(31, 48, 72);
    private static final Color BROKEN = new Color(196, 43, 28);
    private static final int CACHE = 512;
    private static final double BP_PER_PT = 72.0 / 72.27;   // TeX points -> PDF points
    private static final Map<String, InlineFormula> CACHED = new LinkedHashMap<>(64, 0.75f, true) {
        @Override
        protected boolean removeEldestEntry(Map.Entry<String, InlineFormula> eldest) {
            return size() > CACHE;
        }
    };

    /** Rendering hint: set (to TRUE) on graphics that produce vector output, e.g. PDF export. */
    public static final RenderingHints.Key VECTOR_OUTPUT = new RenderingHints.Key(0x4d4c5458) {
        @Override
        public boolean isCompatibleValue(Object value) {
            return value instanceof Boolean;
        }
    };

    private static volatile TexTypesetter tex = TexTypesetter.NONE;
    private static final List<WeakReference<Runnable>> LISTENERS = new CopyOnWriteArrayList<>();

    /** Use a real TeX engine for formulas from now on (application start-up). */
    public static void useTex(TexTypesetter typesetter) {
        tex = typesetter == null ? TexTypesetter.NONE : typesetter;
        tex.addListener(InlineFormula::texReady);
    }

    /**
     * Hear (on the Swing thread) when TeX artwork arrived and formulas may have changed size.
     * Held weakly: the caller keeps the listener object alive as long as it wants updates.
     */
    public static void addTexListener(Runnable listener) {
        LISTENERS.add(new WeakReference<>(listener));
    }

    private static void texReady() {
        for (WeakReference<Runnable> ref : LISTENERS) {
            Runnable listener = ref.get();
            if (listener == null) {
                LISTENERS.remove(ref);
            } else {
                listener.run();
            }
        }
    }

    private final String latex;
    private final int size;
    private final TeXIcon icon;        // JLaTeXMath version; null when it can't typeset the LaTeX
    private final Font fallbackFont;
    private final int width;
    private final int height;
    private final int ascent;
    // TeX version, once its artwork has arrived (immutable from then on)
    private volatile TexArtwork texArt;
    private int texWidth;
    private int texHeight;
    private int texAscent;
    private float texScale;
    private float texTopInset;

    private InlineFormula(String latex, int size) {
        this.latex = latex;
        this.size = size;
        TeXIcon typeset = null;
        try {
            typeset = new TeXFormula(latex).createTeXIcon(TeXConstants.STYLE_TEXT, size);
            typeset.setInsets(new Insets(0, 0, 0, 0));
            typeset.setForeground(INK);
        } catch (RuntimeException | StackOverflowError bad) {
            typeset = null;
        }
        icon = typeset;
        fallbackFont = new Font(Font.SERIF, Font.ITALIC, Math.max(1, size));
        if (icon != null) {
            width = Math.max(1, icon.getIconWidth());
            height = Math.max(1, icon.getIconHeight());
            ascent = Math.max(0, Math.min(height, (int) (icon.getBaseLine() * height)));
        } else {
            FontMetrics fm = metrics(fallbackFont);
            width = Math.max(1, fm.stringWidth(latex));
            height = fm.getAscent() + fm.getDescent();
            ascent = fm.getAscent();
        }
    }

    /** The formula at a text size (in the same units as the surrounding font size). */
    public static InlineFormula of(String latex, int size) {
        String key = size + "\u0000" + latex;
        synchronized (CACHED) {
            return CACHED.computeIfAbsent(key, k -> new InlineFormula(latex, size));
        }
    }

    // TeX artwork if it is ready (asking queues it otherwise); sizes it to this text size once
    private TexArtwork tex() {
        TexArtwork known = texArt;
        if (known != null) {
            return known;
        }
        TexArtwork art = tex.artwork(latex);
        if (art == null) {
            return null;
        }
        synchronized (this) {
            if (texArt == null) {
                // the artwork is set at 10pt: scale it to this text size
                float scale = size / 10f;
                double w = art.width() * BP_PER_PT * scale;
                double h = art.height() * BP_PER_PT * scale;
                double d = art.depth() * BP_PER_PT * scale;
                texWidth = Math.max(1, (int) Math.ceil(w));
                texAscent = (int) Math.ceil(h);
                texHeight = Math.max(1, texAscent + (int) Math.ceil(d));
                texScale = scale;
                texTopInset = (float) (texAscent - h);   // keep TeX's baseline exactly on ours
                texArt = art;
            }
            return texArt;
        }
    }

    @Override
    public String latex() {
        return latex;
    }

    @Override
    public FormulaObject withLatex(String newLatex) {
        return of(newLatex.strip(), size);
    }

    @Override
    public pdf_editor.domain.PdfDocument.NoteSpan span(int size, String fontFamily, boolean bold, boolean italic) {
        return pdf_editor.domain.PdfDocument.NoteSpan.formula(latex, size, fontFamily);
    }

    @Override
    public InlineObject zoomed(int size, double zoom) {
        return of(latex, size);
    }

    /** Something can draw it: TeX, or JLaTeXMath. */
    public boolean typeset() {
        return tex() != null || icon != null;
    }

    /** Drawn by the real TeX engine (rather than JLaTeXMath or the red fallback). */
    public boolean byTex() {
        return tex() != null;
    }

    @Override
    public int getIconWidth() {
        return tex() != null ? texWidth : width;
    }

    @Override
    public int getIconHeight() {
        return tex() != null ? texHeight : height;
    }

    /** Height above the baseline. */
    @Override
    public int ascent() {
        return tex() != null ? texAscent : ascent;
    }

    /** Below the baseline. */
    public int descent() {
        return getIconHeight() - ascent();
    }

    /** For Swing's row layout: the baseline lies this fraction down the icon (rounds back to {@link #ascent}). */
    @Override
    public float alignment() {
        return Math.min(1f, (ascent() + 0.5f) / getIconHeight());
    }

    /** Draw with the top-left corner at (x, y). */
    @Override
    public void paintIcon(Component c, Graphics g, int x, int y) {
        paint((Graphics2D) g, x, y);
    }

    @Override
    public void paint(Graphics2D g, float x, float top) {
        TexArtwork art = tex();
        if (art != null) {
            art.paint(g, x, top + texTopInset, texScale);
            return;
        }
        Graphics2D c = (Graphics2D) g.create();   // TeXIcon leaves its own font and transform behind
        try {
            c.translate(x, top);
            if (icon != null) {
                icon.paintIcon(null, c, 0, 0);
            } else {
                c.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
                c.setFont(fallbackFont);
                c.setColor(BROKEN);
                c.drawString(latex, 0, ascent);
            }
        } finally {
            c.dispose();
        }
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
