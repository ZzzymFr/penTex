package view.board;

import java.awt.BasicStroke;
import java.awt.Graphics2D;
import java.awt.Shape;
import java.awt.geom.AffineTransform;
import java.awt.geom.Arc2D;
import java.awt.geom.Ellipse2D;
import java.awt.geom.Line2D;
import java.awt.geom.Path2D;
import java.awt.geom.Rectangle2D;
import java.awt.geom.RoundRectangle2D;

// line icons on a 20x20 grid centred at 0,0, caller sets the colour
public final class Icons {
    private Icons() {
    }

    // one icon
    public interface Glyph {
        void paint(Graphics2D g);
    }

    private static void prep(Graphics2D g) {
        g.setStroke(new BasicStroke(1.7f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
    }

    public static void scribble(Graphics2D g) {
        prep(g);
        Path2D p = new Path2D.Double();
        p.moveTo(-8, 5);
        p.curveTo(-6, -7, -3, -7, -1, 0);
        p.curveTo(1, 7, 5, 7, 8, -5);
        g.draw(p);
    }

    // inward spiral w/ an arrow on the way in, phase portrait
    public static void phase(Graphics2D g) {
        prep(g);
        Path2D p = new Path2D.Double();
        int n = 64;
        for (int i = 0; i <= n; i++) {
            double t = i * 3.3 * Math.PI / n;
            double r = 8.5 - t * 0.62;
            double x = r * Math.cos(t);
            double y = -r * Math.sin(t);
            if (i == 0) {
                p.moveTo(x, y);
            } else {
                p.lineTo(x, y);
            }
        }
        g.draw(p);
        Path2D head = new Path2D.Double();
        head.moveTo(5.6, -3.4);
        head.lineTo(8.3, -3.6);
        head.lineTo(9.6, -1.2);
        g.draw(head);
    }

    public static void save(Graphics2D g) {
        prep(g);
        g.draw(new RoundRectangle2D.Double(-8, -8, 16, 16, 2, 2));
        g.draw(new Rectangle2D.Double(-4, -8, 8, 6));
        g.draw(new Rectangle2D.Double(-4, 2, 8, 6));
    }

    public static void openFolder(Graphics2D g) {
        prep(g);
        Path2D p = new Path2D.Double();
        p.moveTo(-9, -6);
        p.lineTo(-2, -6);
        p.lineTo(0, -3);
        p.lineTo(9, -3);
        p.lineTo(9, 7);
        p.lineTo(-9, 7);
        p.closePath();
        g.draw(p);
        g.draw(new Line2D.Double(-9, -3, 9, -3));
    }

    public static void fullScreen(Graphics2D g) {
        prep(g);
        g.draw(new Line2D.Double(-8, -3, -8, -8));
        g.draw(new Line2D.Double(-8, -8, -3, -8));
        g.draw(new Line2D.Double(3, -8, 8, -8));
        g.draw(new Line2D.Double(8, -8, 8, -3));
        g.draw(new Line2D.Double(-8, 3, -8, 8));
        g.draw(new Line2D.Double(-8, 8, -3, 8));
        g.draw(new Line2D.Double(3, 8, 8, 8));
        g.draw(new Line2D.Double(8, 8, 8, 3));
    }

    public static void document(Graphics2D g) {
        prep(g);
        Path2D p = new Path2D.Double();
        p.moveTo(-6, -8.5);
        p.lineTo(2, -8.5);
        p.lineTo(6.5, -4);
        p.lineTo(6.5, 8.5);
        p.lineTo(-6, 8.5);
        p.closePath();
        g.draw(p);
        Path2D fold = new Path2D.Double();
        fold.moveTo(2, -8.5);
        fold.lineTo(2, -4);
        fold.lineTo(6.5, -4);
        g.draw(fold);
        g.draw(new Line2D.Double(-3, 0, 3.5, 0));
        g.draw(new Line2D.Double(-3, 4, 3.5, 4));
    }

    /** A three-book stack for the material library, not a history clock. */
    public static void library(Graphics2D g) {
        prep(g);
        g.draw(new RoundRectangle2D.Double(-8.5, -7.5, 5, 15, 1.2, 1.2));
        g.draw(new RoundRectangle2D.Double(-2, -7.5, 5, 15, 1.2, 1.2));
        g.draw(new RoundRectangle2D.Double(4.5, -5.5, 3.8, 13, 1.2, 1.2));
        g.draw(new Line2D.Double(-7.1, 4.5, -4.8, 4.5));
        g.draw(new Line2D.Double(-0.6, 4.5, 1.7, 4.5));
    }

    /** Distinct open-eye outline for read-only preview. */
    public static void preview(Graphics2D g) {
        prep(g);
        Path2D outline = new Path2D.Double();
        outline.moveTo(-9, 0);
        outline.curveTo(-4, -7, 4, -7, 9, 0);
        outline.curveTo(4, 7, -4, 7, -9, 0);
        g.draw(outline);
        g.draw(new Ellipse2D.Double(-2.8, -2.8, 5.6, 5.6));
    }

    public static void equalCircle(Graphics2D g) {
        prep(g);
        g.draw(new Ellipse2D.Double(-8.5, -8.5, 17, 17));
        g.draw(new Line2D.Double(-4, -2.2, 4, -2.2));
        g.draw(new Line2D.Double(-4, 2.2, 4, 2.2));
    }

    /** Ordinary pointer/selection cursor, separate from freehand Lasso and Rectangle. */
    public static void pointer(Graphics2D g) {
        prep(g);
        Path2D arrow = new Path2D.Double();
        arrow.moveTo(-7.5, -9);
        arrow.lineTo(-7.5, 8);
        arrow.lineTo(-2.7, 4.2);
        arrow.lineTo(0.6, 10);
        arrow.lineTo(3.7, 8.4);
        arrow.lineTo(0.4, 2.7);
        arrow.lineTo(6.8, 2.1);
        arrow.closePath();
        g.draw(arrow);
    }

    public static void pencil(Graphics2D g) {
        prep(g);
        AffineTransform t = g.getTransform();
        g.rotate(-Math.PI / 4);
        Path2D p = new Path2D.Double();
        p.moveTo(-6, -2.8);
        p.lineTo(8, -2.8);
        p.lineTo(8, 2.8);
        p.lineTo(-6, 2.8);
        p.lineTo(-10.5, 0);
        p.closePath();
        g.draw(p);
        g.draw(new Line2D.Double(-6, -2.8, -6, 2.8));
        g.draw(new Line2D.Double(5, -2.8, 5, 2.8));
        g.setTransform(t);
    }

    public static void eraser(Graphics2D g) {
        prep(g);
        AffineTransform t = g.getTransform();
        g.rotate(-Math.PI / 4);
        RoundRectangle2D body = new RoundRectangle2D.Double(-8.5, -3.8, 17, 7.6, 3, 3);
        Shape clip = g.getClip();
        g.clip(new Rectangle2D.Double(-9, -5, 7.5, 10));
        g.fill(body);
        g.setClip(clip);
        g.draw(body);
        g.setTransform(t);
        g.draw(new Line2D.Double(-2, 8.5, 8, 8.5));
    }

    // dashed loop with a tail
    public static void lasso(Graphics2D g) {
        g.setStroke(new BasicStroke(1.7f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND, 10f,
                new float[]{3f, 2.6f}, 0f));
        g.draw(new Ellipse2D.Double(-8.5, -8, 17, 11));
        prep(g);
        Path2D tail = new Path2D.Double();
        tail.moveTo(-3, 3);
        tail.curveTo(-4, 6, -1, 7, -2, 9);
        g.draw(tail);
    }

    /** Rectangular marquee, deliberately distinct from the freeform lasso. */
    public static void rectangleSelect(Graphics2D g) {
        g.setStroke(new BasicStroke(1.6f, BasicStroke.CAP_BUTT, BasicStroke.JOIN_MITER,
                10f, new float[]{3f, 2.5f}, 0f));
        g.draw(new Rectangle2D.Double(-8, -7, 16, 14));
        prep(g);
        g.draw(new Line2D.Double(4, 4, 9, 9));
    }

    public static void undo(Graphics2D g) {
        prep(g);
        Path2D p = new Path2D.Double();
        p.moveTo(-7, -3);
        p.lineTo(2, -3);
        p.append(new Arc2D.Double(-2.5, -3, 9, 9, 90, -180, Arc2D.OPEN), true);
        p.lineTo(-3, 6);
        g.draw(p);
        Path2D head = new Path2D.Double();
        head.moveTo(-3.5, -6.5);
        head.lineTo(-7, -3);
        head.lineTo(-3.5, 0.5);
        g.draw(head);
    }

    public static void redo(Graphics2D g) {
        AffineTransform previous = g.getTransform();
        g.scale(-1, 1);
        undo(g);
        g.setTransform(previous);
    }

    public static void trash(Graphics2D g) {
        prep(g);
        g.draw(new Line2D.Double(-7.5, -5.5, 7.5, -5.5));
        Path2D lid = new Path2D.Double();
        lid.moveTo(-2.5, -5.5);
        lid.lineTo(-2.5, -8);
        lid.lineTo(2.5, -8);
        lid.lineTo(2.5, -5.5);
        g.draw(lid);
        Path2D can = new Path2D.Double();
        can.moveTo(-5.5, -5.5);
        can.lineTo(-4.5, 8.5);
        can.lineTo(4.5, 8.5);
        can.lineTo(5.5, -5.5);
        g.draw(can);
        g.draw(new Line2D.Double(-1.8, -2, -1.5, 5.5));
        g.draw(new Line2D.Double(1.8, -2, 1.5, 5.5));
    }

    // clock with a back arrow
    public static void history(Graphics2D g) {
        prep(g);
        g.draw(new Arc2D.Double(-8.5, -8.5, 17, 17, 200, -310, Arc2D.OPEN));
        Path2D head = new Path2D.Double();
        head.moveTo(-9.5, -1);
        head.lineTo(-8, 2.2);
        head.lineTo(-5, 0.6);
        g.draw(head);
        g.draw(new Line2D.Double(0, -4.5, 0, 0));
        g.draw(new Line2D.Double(0, 0, 3.5, 2.5));
    }

    /** Down chevron for the always-available Save options; crisp at every DPI. */
    public static void chevronDown(Graphics2D g) {
        prep(g);
        Path2D p = new Path2D.Double();
        p.moveTo(-5.5, -2);
        p.lineTo(0, 3.5);
        p.lineTo(5.5, -2);
        g.draw(p);
    }

    /** A separate check icon for a canvas whose current contents are already saved. */
    public static void check(Graphics2D g) {
        prep(g);
        Path2D p = new Path2D.Double();
        p.moveTo(-7, 0);
        p.lineTo(-1.8, 5.5);
        p.lineTo(7.5, -5.5);
        g.draw(p);
    }

    public static void close(Graphics2D g) {
        prep(g);
        g.draw(new Line2D.Double(-5.5, -5.5, 5.5, 5.5));
        g.draw(new Line2D.Double(-5.5, 5.5, 5.5, -5.5));
    }

    // 2 x 3 dots
    public static void grip(Graphics2D g) {
        for (int col = 0; col < 2; col++) {
            for (int row = 0; row < 3; row++) {
                g.fill(new Ellipse2D.Double(-3.6 + col * 5.2, -6.6 + row * 5.2, 2.4, 2.4));
            }
        }
    }
}
