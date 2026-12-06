package view.canvas;

import entity.EquationDisplay;
import org.scilab.forge.jlatexmath.TeXConstants;
import org.scilab.forge.jlatexmath.TeXFormula;
import org.scilab.forge.jlatexmath.TeXIcon;
import view.board.BoardTheme;
import view.board.GlassBar;
import view.board.Icons;
import view.board.Motion;
import view.board.Spring;
import view.stack.Fonts;

import javax.swing.JComponent;
import javax.swing.JPanel;
import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Dimension;
import java.awt.Font;
import java.awt.FontMetrics;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.Point;
import java.awt.Rectangle;
import java.awt.RenderingHints;
import java.awt.event.MouseAdapter;
import java.awt.geom.RoundRectangle2D;
import java.util.HashMap;
import java.util.Map;
import java.util.function.Consumer;
import java.util.function.LongSupplier;

// glass capsule (Calculate, Graph, both, or Phase Portrait for an ode) + white card with the recognised formula
public class AnswerPopup extends JPanel {
    private static final float TEX_SIZE = 22f;
    private static final int CARD_SHIFT = 24;   // card sits a bit right of the button
    private static final int GAP = 4;
    private static final int PAD_X = 14;
    private static final int PAD_Y = 10;
    private static final int ARC = 14;
    private static final int SHADOW = 6;
    private static final int MAX_TEXT = 320;
    private static final int EDGE = 10;        // stays this far inside the canvas
    private static final int POPUP_GAP = 8;    // between formula and popup
    private static final int POPUP_LEFT = 40;  // starts a bit left of the formula's right end
    private static final Color BORDER = new Color(203, 213, 225);

    private final GlassBar calcBar;   // Calculate only
    private final GlassBar graphBar;  // Graph only
    private final GlassBar bothBar;   // Calculate + Graph
    private final GlassBar phaseBar;  // Phase Portrait, for an ode
    private final GlassBar.Item calcOnly;
    private final GlassBar.Item graphOnly;
    private final GlassBar.Item calcItem;
    private final GlassBar.Item graphItem;
    private final GlassBar.Item phaseOnly;
    private final GlassBar pickBar;   // lasso: all 4, the ones that don't fit are gray
    private final Map<String, GlassBar.Item> pickItems = new HashMap<>();
    private boolean pickCalc;
    private boolean pickGraph;
    private boolean pickPhase;
    private Runnable onRecognize = () -> {
    };
    private final GlassBar recognizeBar;  // f(x)=... just gets Recognize
    private final GlassBar.Item recognizeOnly;
    private final GlassBar recognizeGraphBar;  // graphable f(x)=...: Recognize + Graph
    private final GlassBar.Item recognizeItem;
    private final GlassBar.Item recognizeGraphItem;
    private GlassBar bar;            // the one on show, null for a problem
    private final Card card = new Card();
    private Runnable onCalculate = () -> {
    };
    private Runnable onGraph = () -> {
    };
    private Runnable onPhase = () -> {
    };
    private String latex;
    private TeXIcon icon;
    // arrives out of the "=" it sits beside: fades in while sliding right from it
    private static final int ARRIVE_SLIDE = 10;
    private final Spring arrive = new Spring(0.004f, true);
    private final Motion.Clock arriveClock = new Motion.Clock();
    private final javax.swing.Timer arriveTimer = new javax.swing.Timer(Motion.FRAME_MS, e -> {
        if (arrive.step(1f, Motion.ENTER, arriveClock.tick())) {
            ((javax.swing.Timer) e.getSource()).stop();
            arriveClock.reset();
        }
        repaint();
    });

    public AnswerPopup(Consumer<Graphics2D> backdrop) {
        this(backdrop, () -> 0L);
    }

    // backdrop paints in canvas coords, version changes when it looks different
    public AnswerPopup(Consumer<Graphics2D> backdrop, LongSupplier version) {
        super(null);
        setOpaque(false);
        calcBar = newBar(backdrop, version);
        calcOnly = calcBar.action("Calculate", Icons::equalCircle, () -> onCalculate.run(), () -> true);
        calcBar.finish();
        graphBar = newBar(backdrop, version);
        graphOnly = graphBar.action("Graph", Icons::scribble, () -> onGraph.run(), () -> true);
        graphBar.finish();
        bothBar = newBar(backdrop, version);
        calcItem = bothBar.action("Calculate", Icons::equalCircle, () -> onCalculate.run(), () -> true);
        graphItem = bothBar.action("Graph", Icons::scribble, () -> onGraph.run(), () -> true);
        bothBar.finish();
        phaseBar = newBar(backdrop, version);
        phaseOnly = phaseBar.action("Phase Portrait", Icons::phase, () -> onPhase.run(), () -> true);
        phaseBar.finish();
        pickBar = newBar(backdrop, version);
        pickItems.put("Calculate", pickBar.action("Calculate", Icons::equalCircle, () -> onCalculate.run(),
                () -> pickCalc));
        pickItems.put("Graph", pickBar.action("Graph", Icons::scribble, () -> onGraph.run(), () -> pickGraph));
        pickItems.put("Recognize", pickBar.action("Recognize", Icons::history, () -> onRecognize.run(), () -> true));
        pickItems.put("Phase Portrait", pickBar.action("Phase Portrait", Icons::phase, () -> onPhase.run(),
                () -> pickPhase));
        pickBar.finish();
        add(pickBar);
        pickBar.setVisible(false);
        recognizeBar = newBar(backdrop, version);
        recognizeOnly = recognizeBar.action("Recognize", Icons::history, () -> onRecognize.run(), () -> true);
        recognizeBar.finish();
        add(recognizeBar);
        recognizeBar.setVisible(false);
        recognizeGraphBar = newBar(backdrop, version);
        recognizeItem = recognizeGraphBar.action("Recognize", Icons::history, () -> onRecognize.run(), () -> true);
        recognizeGraphItem = recognizeGraphBar.action("Graph", Icons::scribble, () -> onGraph.run(), () -> true);
        recognizeGraphBar.finish();
        add(recognizeGraphBar);
        recognizeGraphBar.setVisible(false);
        add(calcBar);
        add(graphBar);
        add(bothBar);
        add(phaseBar);
        add(card);
        calcBar.setVisible(false);
        graphBar.setVisible(false);
        bothBar.setVisible(false);
        phaseBar.setVisible(false);
        setVisible(false);
    }

    @Override
    public void setVisible(boolean visible) {
        if (visible && !isVisible()) {
            arrive.snap(0f);
            arriveClock.reset();
            arriveTimer.start();
        } else if (!visible) {
            arriveTimer.stop();
            arrive.snap(1f);
        }
        super.setVisible(visible);
    }

    @Override
    public void paint(Graphics g) {
        float a = Math.max(0f, Math.min(1f, arrive.x));
        if (a >= 0.999f) {
            super.paint(g);
            return;
        }
        // Fade in place so a button never moves away from its actual hit target.
        Graphics2D g2 = (Graphics2D) g.create();
        g2.setComposite(java.awt.AlphaComposite.SrcOver.derive(a));
        super.paint(g2);
        g2.dispose();
    }

    private GlassBar newBar(Consumer<Graphics2D> backdrop, LongSupplier version) {
        GlassBar[] self = new GlassBar[1];
        self[0] = new GlassBar(BoardTheme.font(14f),
                () -> new Point(getX() + self[0].getX(), getY() + self[0].getY()), backdrop, version);
        return self[0];
    }

    public void showFormula(String latex, Runnable onCalculate) {
        showFormula(latex, onCalculate, null);
    }

    // board popup: null = that button's left out, at least one of them is set
    public void showFormula(String latex, Runnable onCalculate, Runnable onGraph) {
        showFormula(latex, onCalculate, onGraph, null);
    }

    // an ode gets its own Phase Portrait button, nothing else
    public void showFormula(String latex, Runnable onCalculate, Runnable onGraph, Runnable onPhase) {
        this.latex = latex;
        this.onCalculate = onCalculate == null ? () -> {
        } : onCalculate;
        this.onGraph = onGraph == null ? () -> {
        } : onGraph;
        this.onPhase = onPhase == null ? () -> {
        } : onPhase;
        icon = typeset(latex);
        if (onPhase != null) {
            bar = phaseBar;
        } else {
            bar = onGraph == null ? calcBar : onCalculate == null ? graphBar : bothBar;
        }
        relayout();
    }

    // lasso: all 4 buttons, null = gray
    public void showPick(String latex, Runnable onCalculate, Runnable onGraph, Runnable onRecognize,
                         Runnable onPhase) {
        this.latex = latex;
        this.onCalculate = onCalculate == null ? () -> {
        } : onCalculate;
        this.onGraph = onGraph == null ? () -> {
        } : onGraph;
        this.onRecognize = onRecognize == null ? () -> {
        } : onRecognize;
        this.onPhase = onPhase == null ? () -> {
        } : onPhase;
        pickCalc = onCalculate != null;
        pickGraph = onGraph != null;
        pickPhase = onPhase != null;
        icon = typeset(latex);
        bar = pickBar;
        relayout();
    }

    // f(x)=...: one Recognize button, saving it is the user's call
    public void showRecognize(String latex, Runnable onRecognize) {
        showRecognize(latex, onRecognize, null);
    }

    // f(x)=... that can be drawn: Graph sits next to Recognize, null = Recognize only
    public void showRecognize(String latex, Runnable onRecognize, Runnable onGraph) {
        this.latex = latex;
        this.onRecognize = onRecognize == null ? () -> {
        } : onRecognize;
        this.onGraph = onGraph == null ? () -> {
        } : onGraph;
        icon = typeset(latex);
        bar = onGraph == null ? recognizeBar : recognizeGraphBar;
        relayout();
    }

    // pick bar is wide: icons only on a narrow canvas (labels go to tooltips), labels back when there's room
    void fitWidth(int areaWidth) {
        if (bar == pickBar) {
            pickBar.fitTo(areaWidth - 2 * EDGE - GlassBar.MARGIN);
            relayout();
        }
    }

    // no "=" known: above-right of the formula, below if no room, always inside the canvas
    Rectangle spotBeside(Rectangle formula, int areaWidth, int areaHeight) {
        return spotBeside(formula, null, areaWidth, areaHeight);
    }

    // right next to the "=", buttons level with it; above/below the formula if ink's in the way
    Rectangle spotBeside(Rectangle formula, Rectangle equals, int areaWidth, int areaHeight) {
        Dimension d = getPreferredSize();
        int m = bar != null ? GlassBar.MARGIN : 0;  // clear shadow margin top-left
        if (equals != null) {
            int capH = bar != null ? GlassBar.CAP_H : d.height;
            int x = equals.x + equals.width + POPUP_GAP - m;
            int y = equals.y + equals.height / 2 - capH / 2 - m;
            y = Math.max(EDGE - m, Math.min(y, areaHeight - d.height - EDGE));
            Rectangle seen = new Rectangle(x + m, y + m, d.width - m, d.height - m);
            if (x + d.width <= areaWidth - EDGE && !seen.intersects(formula)) {
                return new Rectangle(x, y, d.width, d.height);
            }
        }
        int x = equals != null ? equals.x - m : formula.x + formula.width - POPUP_LEFT - m;
        int y = formula.y - POPUP_GAP - d.height;
        if (y + m < EDGE) {
            // The whole popup (not just its visible glass capsule) must clear
            // the ink rectangle. Subtracting the glass margin caused overlap.
            y = formula.y + formula.height + POPUP_GAP;
        }
        x = Math.max(EDGE - m, Math.min(x, areaWidth - d.width - EDGE));
        y = Math.max(EDGE - m, Math.min(y, areaHeight - d.height - EDGE));
        return new Rectangle(x, y, d.width, d.height);
    }

    // what you actually see (capsule + card), parent coords; the glass margin is see-through
    Rectangle visibleBounds() {
        Rectangle r = card.getBounds();
        if (bar != null) {
            r = r.union(new Rectangle(GlassBar.MARGIN, GlassBar.MARGIN, bar.capsuleWidth(), GlassBar.CAP_H));
        }
        r.translate(getX(), getY());
        return r;
    }

    String getLatex() {
        return latex;
    }

    boolean hasCalculate() {
        return bar == calcBar || bar == bothBar;
    }

    boolean hasGraph() {
        return bar == graphBar || bar == bothBar || bar == recognizeGraphBar;
    }

    boolean hasPhasePortrait() {
        return bar == phaseBar;
    }

    void clickPhasePortrait() {
        if (hasPhasePortrait()) {
            bar.activate(phaseOnly);
        }
    }

    void clickGraph() {
        if (hasGraph()) {
            bar.activate(bar == bothBar ? graphItem : bar == recognizeGraphBar ? recognizeGraphItem : graphOnly);
        }
    }

    boolean hasRecognize() {
        return bar == recognizeBar || bar == recognizeGraphBar;
    }

    void clickRecognize() {
        if (hasRecognize()) {
            bar.activate(bar == recognizeGraphBar ? recognizeItem : recognizeOnly);
        }
    }

    boolean isPick() {
        return bar == pickBar;
    }

    boolean pickEnabled(String label) {
        return isPick() && pickItems.get(label).isEnabled();
    }

    // like a real click, gray does nothing
    void clickInPick(String label) {
        if (isPick()) {
            bar.activate(pickItems.get(label));
        }
    }

    boolean isTypeset() {
        return icon != null;
    }

    void clickCalculate() {
        if (hasCalculate()) {
            bar.activate(bar == bothBar ? calcItem : calcOnly);
        }
    }

    private static TeXIcon typeset(String latex) {
        try {
            return new TeXFormula(EquationDisplay.typeset(latex)).createTeXIcon(TeXConstants.STYLE_DISPLAY, TEX_SIZE);
        } catch (RuntimeException | Error bad) {  // bad latex -> plain text
            return null;
        }
    }

    // the bar has a clear margin for its shadow, the card lines up with the capsule
    private void relayout() {
        calcBar.setVisible(bar == calcBar);
        graphBar.setVisible(bar == graphBar);
        bothBar.setVisible(bar == bothBar);
        phaseBar.setVisible(bar == phaseBar);
        pickBar.setVisible(bar == pickBar);
        recognizeBar.setVisible(bar == recognizeBar);
        recognizeGraphBar.setVisible(bar == recognizeGraphBar);
        Dimension c = card.getPreferredSize();
        if (bar != null) {
            Dimension d = bar.getPreferredSize();
            bar.setBounds(0, 0, d.width, d.height);
            card.setBounds(GlassBar.MARGIN + CARD_SHIFT, GlassBar.MARGIN + GlassBar.CAP_H + GAP, c.width, c.height);
        } else {
            card.setBounds(0, 0, c.width, c.height);
        }
        setSize(getPreferredSize());
        revalidate();
        repaint();
    }

    @Override
    public Dimension getPreferredSize() {
        Dimension c = card.getPreferredSize();
        if (bar == null) {
            return c;
        }
        Dimension d = bar.getPreferredSize();
        return new Dimension(Math.max(d.width, GlassBar.MARGIN + CARD_SHIFT + c.width),
                GlassBar.MARGIN + GlassBar.CAP_H + GAP + c.height);
    }

    // white rounded card, eats clicks so they never hit the canvas
    private final class Card extends JComponent {
        Card() {
            addMouseListener(new MouseAdapter() {
            });
            addMouseMotionListener(new MouseAdapter() {
            });
        }

        private Font textFont() {
            return Fonts.ui(Font.PLAIN, 16f);
        }

        private String text() {
            return latex == null ? "" : latex;
        }

        @Override
        public Dimension getPreferredSize() {
            int w;
            int h;
            if (icon != null) {
                w = icon.getIconWidth();
                h = icon.getIconHeight();
            } else {
                FontMetrics fm = getFontMetrics(textFont());
                w = Math.min(MAX_TEXT, fm.stringWidth(text()));
                h = fm.getHeight();
            }
            return new Dimension(w + 2 * PAD_X + SHADOW, h + 2 * PAD_Y + SHADOW);
        }

        @Override
        protected void paintComponent(Graphics g) {
            Graphics2D g2 = (Graphics2D) g.create();
            g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            g2.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
            int w = getWidth() - SHADOW;
            int h = getHeight() - SHADOW;
            for (int i = 1; i <= SHADOW; i++) {
                g2.setColor(new Color(15, 23, 42, 7));
                g2.fill(new RoundRectangle2D.Double(i * 0.4, i * 0.8, w + i * 0.2,
                        h + i * 0.2, ARC + i, ARC + i));
            }
            RoundRectangle2D shape = new RoundRectangle2D.Double(0, 0, w - 1, h - 1, ARC, ARC);
            g2.setColor(Color.WHITE);
            g2.fill(shape);
            g2.setStroke(new BasicStroke(1f));
            g2.setColor(BORDER);
            g2.draw(shape);
            if (icon != null) {
                icon.setForeground(Color.BLACK);
                icon.paintIcon(this, g2, PAD_X, PAD_Y);
            } else {
                g2.setFont(textFont());
                g2.setColor(Color.DARK_GRAY);
                FontMetrics fm = g2.getFontMetrics();
                g2.clipRect(PAD_X, 0, Math.max(1, w - 2 * PAD_X), h);
                g2.drawString(text(), PAD_X, PAD_Y + fm.getAscent());
            }
            g2.dispose();
        }

    }
}
