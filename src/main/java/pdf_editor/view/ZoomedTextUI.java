package pdf_editor.view;

import javax.swing.JComponent;
import javax.swing.plaf.basic.BasicTextPaneUI;
import javax.swing.text.BadLocationException;
import javax.swing.text.JTextComponent;
import javax.swing.text.Position;
import javax.swing.text.View;
import java.awt.Dimension;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.Insets;
import java.awt.Point;
import java.awt.Rectangle;
import java.awt.geom.Point2D;
import java.awt.geom.Rectangle2D;

/**
 * Lays the text out at 100% (page points, exactly as the page and PDF export do) and only draws it
 * magnified. Laying it out with fonts scaled to the zoom instead would break lines elsewhere than the
 * page does, so text would move when editing ends. Everything that maps between the document and the
 * component (caret, mouse, selection, size) goes through here and is scaled the same way.
 */
final class ZoomedTextUI extends BasicTextPaneUI {
    private final double zoom;

    ZoomedTextUI(double zoom) {
        if (!Double.isFinite(zoom) || zoom <= 0) {
            throw new IllegalArgumentException("Invalid zoom");
        }
        this.zoom = zoom;
    }

    /**
     * Client property: the component's insets at 100%, when it knows them. Its border holds them rounded to
     * the zoom, which can't always be scaled back exactly (7 points at 80% are 6 pixels, which read back as
     * 8 points): the text would then be laid out narrower than on the page.
     */
    static final String LOGICAL_INSETS = "zoomedTextUI.logicalInsets";

    // the component's insets at 100%
    private Insets logicalInsets(JComponent c) {
        if (c.getClientProperty(LOGICAL_INSETS) instanceof Insets known) {
            return (Insets) known.clone();
        }
        Insets i = c.getInsets();
        return new Insets((int) Math.round(i.top / zoom), (int) Math.round(i.left / zoom),
                (int) Math.round(i.bottom / zoom), (int) Math.round(i.right / zoom));
    }

    /** Where the text goes, at 100%. */
    @Override
    protected Rectangle getVisibleEditorRect() {
        JTextComponent c = getComponent();
        if (c.getWidth() <= 0 || c.getHeight() <= 0) {
            return null;
        }
        Insets i = logicalInsets(c);
        int width = (int) Math.round(c.getWidth() / zoom);
        int height = (int) Math.round(c.getHeight() / zoom);
        Rectangle alloc = new Rectangle(i.left, i.top, width - i.left - i.right, height - i.top - i.bottom);
        return alloc.width > 0 && alloc.height > 0 ? alloc : null;
    }

    @Override
    protected void paintSafely(Graphics g) {
        JTextComponent c = getComponent();
        if (c.isOpaque()) {
            paintBackground(g);
        }
        if (c.getHighlighter() != null) {
            c.getHighlighter().paint(g);   // plain highlights map through modelToView
        }
        Rectangle alloc = getVisibleEditorRect();
        if (alloc != null) {
            Graphics2D text = (Graphics2D) g.create();
            try {
                text.scale(zoom, zoom);
                getRootView(c).paint(text, alloc);   // the text, with selections painted in its layers
            } finally {
                text.dispose();
            }
        }
        if (c.getCaret() != null) {
            c.getCaret().paint(g);   // the caret asks modelToView: already scaled
        }
    }

    // ---- document <-> component ----

    private Rectangle2D scaled(Rectangle2D r) {
        if (r == null) {
            return null;
        }
        double x0 = r.getX() * zoom;
        double y0 = r.getY() * zoom;
        return new Rectangle2D.Double(x0, y0, r.getWidth() * zoom, r.getHeight() * zoom);
    }

    private Rectangle scaledInt(Rectangle2D r) {
        if (r == null) {
            return null;
        }
        int x0 = (int) Math.floor(r.getX() * zoom);
        int y0 = (int) Math.floor(r.getY() * zoom);
        int x1 = (int) Math.ceil(r.getMaxX() * zoom);
        int y1 = (int) Math.ceil(r.getMaxY() * zoom);
        return new Rectangle(x0, y0, x1 - x0, y1 - y0);
    }

    private Point2D logical(Point2D p) {
        return new Point2D.Double(p.getX() / zoom, p.getY() / zoom);
    }

    @Override
    public Rectangle2D modelToView2D(JTextComponent tc, int pos, Position.Bias bias) throws BadLocationException {
        return scaled(super.modelToView2D(tc, pos, bias));
    }

    @SuppressWarnings("deprecation")
    @Override
    public Rectangle modelToView(JTextComponent tc, int pos) throws BadLocationException {
        return scaledInt(super.modelToView2D(tc, pos, Position.Bias.Forward));
    }

    @SuppressWarnings("deprecation")
    @Override
    public Rectangle modelToView(JTextComponent tc, int pos, Position.Bias bias) throws BadLocationException {
        return scaledInt(super.modelToView2D(tc, pos, bias));
    }

    @Override
    public int viewToModel2D(JTextComponent tc, Point2D pt, Position.Bias[] biasReturn) {
        return super.viewToModel2D(tc, logical(pt), biasReturn);
    }

    @SuppressWarnings("deprecation")
    @Override
    public int viewToModel(JTextComponent tc, Point pt) {
        return super.viewToModel2D(tc, logical(pt), new Position.Bias[1]);
    }

    @SuppressWarnings("deprecation")
    @Override
    public int viewToModel(JTextComponent tc, Point pt, Position.Bias[] biasReturn) {
        return super.viewToModel2D(tc, logical(pt), biasReturn);
    }

    // a changed range: repaint it all (the editor is one text frame; Swing's own rectangle would be unscaled)
    @Override
    public void damageRange(JTextComponent tc, int p0, int p1) {
        tc.repaint();
    }

    @Override
    public void damageRange(JTextComponent tc, int p0, int p1, Position.Bias b0, Position.Bias b1) {
        tc.repaint();
    }

    /** The text's size at 100%, as the component's size at this zoom. */
    @Override
    public Dimension getPreferredSize(JComponent c) {
        Insets i = logicalInsets(c);
        View root = getRootView((JTextComponent) c);
        javax.swing.text.Document doc = ((JTextComponent) c).getDocument();
        if (doc instanceof javax.swing.text.AbstractDocument a) {
            a.readLock();
        }
        try {
            int width = (int) Math.round(c.getWidth() / zoom);
            int height = (int) Math.round(c.getHeight() / zoom);
            if (width > i.left + i.right && height > i.top + i.bottom) {
                root.setSize(width - i.left - i.right, height - i.top - i.bottom);
            } else if (width == 0 && height == 0) {
                root.setSize(Integer.MAX_VALUE, Integer.MAX_VALUE);
            }
            long w = (long) root.getPreferredSpan(View.X_AXIS) + i.left + i.right;
            long h = (long) root.getPreferredSpan(View.Y_AXIS) + i.top + i.bottom;
            return new Dimension((int) Math.min(Integer.MAX_VALUE, Math.ceil(w * zoom)),
                    (int) Math.min(Integer.MAX_VALUE, Math.ceil(h * zoom)));
        } finally {
            if (doc instanceof javax.swing.text.AbstractDocument a) {
                a.readUnlock();
            }
        }
    }

    @Override
    public Dimension getMinimumSize(JComponent c) {
        Dimension d = super.getMinimumSize(c);
        return new Dimension((int) Math.ceil(d.width * zoom), (int) Math.ceil(d.height * zoom));
    }
}
