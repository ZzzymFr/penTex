package view.board;

import view.DrawingCanvas;

import javax.swing.JComponent;
import javax.swing.SwingUtilities;
import java.awt.Graphics2D;
import java.awt.Point;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;

/** EDT-side optical scene adapter. Canvas remains the sole owner of its rendering and tools. */
final class CanvasGlassBackdrop {
    private final DrawingCanvas canvas;
    private final JComponent page;
    private long revision;

    CanvasGlassBackdrop(DrawingCanvas canvas, JComponent page, Runnable repaint) {
        this.canvas = canvas;
        this.page = page;
        Runnable changed = () -> {
            revision++;
            repaint.run();
        };
        // The canvas input router is already installed. Its mouse events update the
        // preview first; repaint is deferred by Swing until that event has completed.
        MouseAdapter mouse = new MouseAdapter() {
            @Override
            public void mousePressed(MouseEvent e) {
                changed.run();
            }

            @Override
            public void mouseDragged(MouseEvent e) {
                changed.run();
            }

            @Override
            public void mouseReleased(MouseEvent e) {
                changed.run();
            }
        };
        canvas.addMouseListener(mouse);
        canvas.addMouseMotionListener(mouse);
        canvas.addInkChangeListener(changed);
        canvas.addGraphStateListener(changed);
        canvas.addViewListener(changed);
        canvas.addPickListener(changed);
        canvas.addUserActionListener(changed);
        canvas.addFormulaChangeListener(id -> changed.run());
        canvas.addFormulaMoveListener(id -> changed.run());
    }

    long version() {
        return revision * 31 + canvas.contentVersion();
    }

    /** Screen paint, not export paint: use the existing selection preview and clip.
     * Covered live graph cards are painted by the existing page when they overlap. */
    void paint(Graphics2D g) {
        if (canvas.hasGraph() && page != canvas && SwingUtilities.isDescendingFrom(canvas, page)) {
            Point origin = SwingUtilities.convertPoint(page, 0, 0, canvas);
            Graphics2D copy = (Graphics2D) g.create();
            try {
                copy.translate(origin.x, origin.y);
                page.print(copy);
            } finally {
                copy.dispose();
            }
        } else {
            canvas.print(g);
        }
    }
}
