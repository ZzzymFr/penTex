package view.board.doc;

import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.Graphics;
import java.awt.RenderingHints;
import javax.swing.BorderFactory;
import javax.swing.JPanel;


/** Floating panels around the title and the toolbar: white rounded rectangles, not full-width strips. */
class Capsule extends JPanel {
    Capsule(java.awt.LayoutManager layout) {
        super(layout);
        setOpaque(false);
        setBorder(BorderFactory.createEmptyBorder(5, 8, 5, 8));
    }

    int arc() {
        return DocChrome.PANEL_ARC;
    }

    @Override
    protected void paintComponent(Graphics g) {
        Graphics2D g2 = (Graphics2D) g.create();
        g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        int arc = arc();
        for (int i = 1; i <= 3; i++) {
            g2.setColor(new Color(0, 0, 0, 6));
            g2.fillRoundRect(0, i, getWidth() - 1, getHeight() - 3, arc, arc);
        }
        g2.setColor(Color.WHITE);
        g2.fillRoundRect(0, 0, getWidth() - 1, getHeight() - 3, arc, arc);
        g2.setColor(new Color(0, 0, 0, 22));
        g2.drawRoundRect(0, 0, getWidth() - 1, getHeight() - 3, arc, arc);
        g2.dispose();
        super.paintComponent(g);
    }
}
