package view.canvas;

import interface_adapter.AnswerKind;
import entity.Stroke;
import interface_adapter.MathLabViewModel;
import interface_adapter.evaluate.EvaluateController;
import interface_adapter.graph.GraphController;
import interface_adapter.graph.GraphExploreController;
import interface_adapter.graph.GraphViewModel;
import interface_adapter.phase.PhaseController;
import interface_adapter.phase.PhaseExploreController;
import interface_adapter.phase.PhaseViewModel;
import view.FormulaCapture;
import view.answer.AnswerLayout;
import view.answer.Formula;
import view.stack.Fonts;

import javax.swing.BorderFactory;
import javax.swing.JComponent;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.SwingUtilities;
import javax.swing.Timer;
import java.awt.Color;
import java.awt.FlowLayout;
import java.awt.Font;
import java.awt.Rectangle;
import java.awt.event.ComponentAdapter;
import java.awt.event.ComponentEvent;
import java.util.HashMap;
import java.util.Iterator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.BiConsumer;
import java.util.function.Predicate;

// answer page: pause after an "=" -> popup with the read formula -> Calculate -> answer on the canvas
public class AnswerCanvasPage extends CanvasPage {
    static final int POPUP_DELAY_MILLIS = 500;

    /** Optional source-aware export callback. Older two-argument integrations remain supported. */
    @FunctionalInterface
    public interface FormulaResultSink {
        void accept(long sourceId, String latex, String result);
    }

    private final FormulaResultSink pdfResultSink;
    private final Map<Long, Long> exportedRevisions = new HashMap<>();
    private final AnswerWorker worker;
    private final AnswerPopup popup;
    private final Timer pauseTimer;
    private final Set<Stroke> session = new LinkedHashSet<>();  // loose ink since the last pause
    private final Set<Long> waiting = new LinkedHashSet<>();    // written in the same go, popup still owed
    private Stroke targetStroke;      // new ink to pop up for, or
    private long targetId = -1;       // an edited formula, or
    private boolean targetEdited;     // its ink changed (not just moved), regroups w/ guesses next to it
    private boolean targetPick;       // the lasso pick
    private long pickedId = -1;       // board: formula the lasso picked, gets all 4 buttons
    private long generation;          // bumps on every user action, old results check it
    private FormulaCapture shown;     // formula the popup is about
    private final GlassPageNotices notices = new GlassPageNotices(this);
    private long errorFor = -1;       // formula the error card is about
    private int running;              // Calculate jobs still going
    private Runnable calculating = () -> {
    };  // takes the Calculating… card down
    private PopupGraphing graphing;   // one board only: Graph in the popup
    private PopupPhasePortrait phase; // one board only: Phase Portrait for an ode, null if not wired
    private Predicate<String> differential = latex -> false;
    private PopupHover hover;         // mouse on an unanswered "=" brings the popup back
    private final Map<Long, Read> reads = new HashMap<>();  // last read per formula
    private Predicate<String> graphable = latex -> false;
    private Predicate<String> definitionCheck = latex -> false;
    private Predicate<String> calculable = latex -> true;
    private Predicate<String> question = latex -> false;
    private final PopupGate gate = new PopupGate(latex -> question.test(latex));
    private Predicate<String> faintCheck = latex -> false;
    private final FaintOffer faint;   // faint "=" chip for a done formula w/o one
    private final ReadingHint reading;  // ring at the formula's end while it's being read
    private final CaptureReader reader = new CaptureReader(this::recognizeFormula);  // puts a lost trailing = back

    // no evaluate feature, just a placeholder
    public AnswerCanvasPage(SharedCanvas sharedCanvas) {
        super(sharedCanvas);
        this.pdfResultSink = (id, latex, result) -> {
        };
        this.worker = null;
        this.popup = null;
        this.pauseTimer = null;
        this.faint = null;
        this.reading = null;
        setFunctionArea(placeholder("Answer tools go here: evaluate or solve the expression on the canvas."));
    }

    public AnswerCanvasPage(SharedCanvas sharedCanvas, EvaluateController controller, MathLabViewModel viewModel) {
        this(sharedCanvas, controller, viewModel, (id, latex, result) -> {
        });
    }

    public AnswerCanvasPage(SharedCanvas sharedCanvas, EvaluateController controller, MathLabViewModel viewModel,
                            BiConsumer<String, String> pdfResultSink) {
        this(sharedCanvas, controller, viewModel,
                (sourceId, latex, result) -> pdfResultSink.accept(latex, result));
    }

    public AnswerCanvasPage(SharedCanvas sharedCanvas, EvaluateController controller, MathLabViewModel viewModel,
                            FormulaResultSink pdfResultSink) {
        super(sharedCanvas);
        this.pdfResultSink = java.util.Objects.requireNonNull(pdfResultSink);
        this.worker = new AnswerWorker(controller, viewModel);
        popup = new AnswerPopup(sharedCanvas::paintInkCopy, sharedCanvas.getDrawingCanvas()::contentVersion);
        addCanvasOverlay(popup);
        pauseTimer = new Timer(POPUP_DELAY_MILLIS, e -> paused());
        pauseTimer.setRepeats(false);
        faint = new FaintOffer(sharedCanvas.getDrawingCanvas(), new FaintHost());
        addCanvasOverlay(faint.chip());
        reading = new ReadingHint();
        addCanvasOverlay(reading);

        sharedCanvas.addFormulaChangeListener(this::formulaChanged);
        sharedCanvas.addFormulaMoveListener(this::formulaMoved);
        sharedCanvas.addStrokeListener(this::strokeDone);
        sharedCanvas.addPickListener(this::picked);
        sharedCanvas.addGraphDropHoverListener(this::draggingOverGraph);
        sharedCanvas.addGraphDropListener(this::droppedOnGraph);
        sharedCanvas.addUserActionListener(this::dismiss);
        sharedCanvas.addPageSwitchListener(this::dismiss);
        sharedCanvas.addViewListener(this::placePopup);
        sharedCanvas.addViewListener(faint::place);
        hover = new PopupHover(sharedCanvas, getCanvasArea(), new HoverHost());
        getCanvasArea().addComponentListener(new ComponentAdapter() {
            @Override
            public void componentResized(ComponentEvent e) {
                placePopup();
                faint.place();
                // Restored graphs may finish computing before the Canvas gets its real size.
                if (graphing != null) {
                    graphing.placeRanges();
                }
                if (phase != null) {
                    phase.placeRanges();
                }
            }
        });

        JLabel note = new JLabel("Write a formula with an \"=\" (or lasso one) — it will offer to calculate.");
        note.setFont(Fonts.ui(Font.PLAIN, 13f));
        note.setForeground(new Color(100, 116, 139));
        note.setBorder(BorderFactory.createEmptyBorder(6, 0, 6, 0));
        JPanel tools = new JPanel(new FlowLayout(FlowLayout.LEFT, 8, 0));
        tools.add(note);
        setFunctionArea(tools);
    }

    // one board: popup has Calculate + Graph, no function area. One shared graph session: one live graph.
    public AnswerCanvasPage(SharedCanvas sharedCanvas, EvaluateController controller, MathLabViewModel viewModel,
                            FormulaResultSink resultSink, GraphController graphController,
                            GraphExploreController graphExplore,
                            GraphViewModel graphViewModel, Predicate<String> graphable,
                            java.awt.Color background) {
        this(sharedCanvas, controller, viewModel, resultSink,
                sharedSession(new GraphSession(graphController, graphExplore, graphViewModel)), graphable, background);
    }

    /**
     * One board where every Graph gets a fresh session from {@code graphSessions}, so several graphs
     * stay live on the canvas at the same time, each with its own card and x / y boxes.
     */
    public AnswerCanvasPage(SharedCanvas sharedCanvas, EvaluateController controller, MathLabViewModel viewModel,
                            FormulaResultSink resultSink, java.util.function.Supplier<GraphSession> graphSessions,
                            Predicate<String> graphable, java.awt.Color background) {
        this(sharedCanvas, controller, viewModel, resultSink);
        this.graphable = graphable;
        graphing = new PopupGraphing(sharedCanvas, graphSessions, notices, getCanvasArea(), this::publishFormulaOnly);
        graphing.setLayers(cardLayers());
        useBoardLook(background);
    }

    private static <T> java.util.function.Supplier<T> sharedSession(T session) {
        return () -> session;
    }

    // live cards float over the ink but under the docks, their range boxes above everything
    private PopupCardTool.Layers cardLayers() {
        return new PopupCardTool.Layers() {
            @Override
            public void underlay(JComponent card) {
                addCanvasUnderlay(card);
            }

            @Override
            public void overlay(JComponent ranges) {
                addCanvasOverlay(ranges);
            }
        };
    }

    // ode -> Phase Portrait in the popup, its own use case + card next to Graph's (one shared session)
    public void enablePhasePortrait(PhaseController controller, PhaseExploreController explore,
                                    PhaseViewModel viewModel, Predicate<String> isDifferentialEquation) {
        enablePhasePortrait(sharedSession(new PhaseSession(controller, explore, viewModel)), isDifferentialEquation);
    }

    /** Phase Portrait with a fresh session per portrait, so several stay live next to the graphs. */
    public void enablePhasePortrait(java.util.function.Supplier<PhaseSession> phaseSessions,
                                    Predicate<String> isDifferentialEquation) {
        if (graphing == null || phase != null) {
            return;   // board only, once
        }
        phase = new PopupPhasePortrait(getSharedCanvas(), phaseSessions, notices, getCanvasArea(),
                this::publishFormulaOnly);
        phase.setLayers(cardLayers());
        differential = isDifferentialEquation;
    }

    /** Only successful, newly created native Graph cards publish to History and Library. */
    public void setGraphCreatedListener(java.util.function.BiConsumer<entity.graph.GraphDefinition,
            java.awt.image.BufferedImage> publisher) {
        if (graphing != null) {
            graphing.setGraphCreatedListener(publisher);
        }
    }

    /** History restoration uses sessions without the new-graph publication listener. */
    public void setGraphRestoreSessions(java.util.function.Supplier<GraphSession> factory) {
        if (graphing != null) {
            graphing.setRestoreKits(factory);
        }
    }

    /** Quiet ODE sessions use the existing phase tool and never publish another History entry. */
    public void setPhaseRestoreSessions(java.util.function.Supplier<PhaseSession> factory) {
        if (phase != null) {
            phase.setRestoreKits(factory);
        }
    }

    /** A History phase portrait uses the same restoration/card lifecycle as native graphs.
     * The archived display title may contain the presenter's system separator; the existing
     * differential equation parser accepts it. Legacy archives contain no viewport ranges. */
    public boolean restoreHistoryPhase(String latex, java.awt.Point canvasTopLeft) {
        if (phase == null || latex == null || latex.isBlank()) {
            return false;
        }
        String equation = interface_adapter.phase.PhaseDefinitionMapper.equation(latex);
        if (!differential.test(equation)) {
            return false;
        }
        phase.restore(java.util.List.of(equation), null, null, null, canvasTopLeft, null);
        return true;
    }

    /** History restoration uses the same interactive graph engine as freshly recognized ink. */
    public boolean restoreHistoryGraph(entity.graph.GraphDefinition definition, java.awt.Point canvasTopLeft) {
        if (graphing == null) {
            return false;
        }
        java.util.Objects.requireNonNull(definition);
        if (phase != null && interface_adapter.phase.PhaseDefinitionMapper.isPhase(definition, differential)) {
            phase.restore(java.util.List.of(interface_adapter.phase.PhaseDefinitionMapper.equation(definition.functions().get(0))),
                    definition.xPair(), definition.yPair(), null, canvasTopLeft, null);
        } else {
            graphing.restore(definition, canvasTopLeft);
        }
        return true;
    }

    /** Clear the previous Canvas's live UI and rebuild its saved graph cards without republishing History. */
    public void restoreSavedCanvasGraphs(workspace.domain.CanvasState state) {
        if (graphing != null) {
            graphing.clearLives();
        }
        if (phase != null) {
            phase.clearLives();
        }
        if (graphing == null) {
            return;
        }
        for (workspace.domain.CanvasState.Asset asset : state.assets()) {
            if (!asset.graph() || asset.graphDefinition().isEmpty()) {
                continue;
            }
            try {
                entity.graph.GraphDefinition definition =
                        interface_adapter.graph.GraphDefinitionCodec.decode(asset.graphDefinition());
                graphing.restoreSaved(definition, new java.awt.geom.Rectangle2D.Double(
                        asset.x(), asset.y(), asset.width(), asset.height()), asset.graphDefinition());
            } catch (IllegalArgumentException invalid) {
                // Retain the archived PNG placeholder for a damaged or unsupported definition.
                System.err.println("Cannot restore native graph: " + invalid.getMessage());
            }
        }
    }

    /** Cross-divider handoff is injected by the board, not implemented in the graph use case. */
    public void setGraphDropHandler(GraphDropHandler handler) {
        if (graphing != null) {
            graphing.setPdfDropHandler(handler);
        }
        if (phase != null) {
            phase.setCopyHandoff(handler,
                    session -> interface_adapter.phase.PhaseDefinitionMapper.from(session.viewModel().getState()));
        }
    }

    // the area the board floats things over (same coords as the canvas)
    public JComponent boardArea() {
        return getCanvasArea();
    }

    public void addBoardOverlay(JComponent overlay) {
        addCanvasOverlay(overlay);
    }

    // f(x)=... lines get a Recognize button, saved only when clicked
    public void setDefinitionCheck(Predicate<String> definitionCheck) {
        this.definitionCheck = definitionCheck;
    }

    // only-graphable lines (y=3x, f(x)=x^2) drop Calculate
    public void setCalculateCheck(Predicate<String> calculable) {
        this.calculable = calculable;
    }

    // done comparisons (2x>5) pop up w/o an "="
    public void setQuestionCheck(Predicate<String> question) {
        this.question = question;
    }

    // formulas w/o "=" this says can be worked out get the faint = chip; never if not set
    public void setFaintEqualsCheck(Predicate<String> check) {
        this.faintCheck = check;
    }

    // tests use a short wait
    void setFaintDelay(int millis) {
        faint.setDelay(millis);
    }

    // null when not up
    FaintEquals visibleFaint() {
        return faint == null ? null : faint.visible();
    }

    // tests type ranges like the user
    void setRangeText(String x, String y) {
        graphing.setRangeText(x, y);
    }

    // tests use a short wait
    void setPopupDelay(int millis) {
        pauseTimer.setInitialDelay(millis);
    }

    // null when hidden
    AnswerPopup visiblePopup() {
        return popup != null && popup.isVisible() ? popup : null;
    }

    private boolean inFront() {
        return getSharedCanvas().isAttachedTo(this);
    }

    // pen lifted; bound strokes already came in through formulaChanged
    private void strokeDone(Stroke s) {
        if (!inFront() || getSharedCanvas().isBound(s)) {
            return;
        }
        session.add(s);
        targetStroke = s;
        targetId = -1;
        targetPick = false;
        restartPause();
    }

    // ink of a formula changed: answer is gone already, offer again after a pause
    private void formulaChanged(long id) {
        hover.forgetSpot(id);  // undo/redo can put it back where it was w/ the same revision
        if (id == errorFor) {
            notices.clearError();  // they're fixing it
            errorFor = -1;
        }
        if (!inFront()) {
            return;
        }
        offerAgain(id);
        targetEdited = true;
    }

    // whole formula dragged / resized: same ink, offer it again like an edit, error card stays
    private void formulaMoved(long id) {
        hover.forgetSpot(id);
        Formula f = formula(id);
        if (graphing != null && getSharedCanvas().selectionIsFormula(id)) {
            picked();  // board: still the lasso pick after the move, 4 buttons again
            return;
        }
        if (!inFront() || f == null || f.getAnswer() != null) {
            return;  // answered ones stay quiet, don't let one steal the target
        }
        offerAgain(id);
    }

    // that formula gets the popup / chip after a pause
    private void offerAgain(long id) {
        targetStroke = null;
        targetId = id;
        targetEdited = false;
        targetPick = false;
        restartPause();
    }

    // lasso/box let go on some ink: offer it as one formula, no "=" needed
    private void picked() {
        if (!inFront()) {
            return;
        }
        targetStroke = null;
        targetId = -1;
        targetPick = true;
        restartPause();
    }

    private void restartPause() {
        pickedId = -1;
        hidePopup();
        generation++;
        pauseTimer.restart();
    }

    // user went on to do something else
    private void dismiss() {
        pauseTimer.stop();
        targetStroke = null;
        targetId = -1;
        targetPick = false;
        pickedId = -1;
        generation++;
        hidePopup();
    }

    private void hidePopup() {
        hover.forget();
        closePopup();
        faint.hide();
        reading.hideNow();
    }

    // just take it down, hover keeps its state
    private void closePopup() {
        shown = null;
        if (popup.isVisible()) {
            popup.setVisible(false);
            getCanvasArea().repaint();
        }
    }

    private void paused() {
        if (!inFront()) {
            return;
        }
        if (getSharedCanvas().isBusy()) {
            pauseTimer.restart();  // mouse still down, wait more
            return;
        }
        FormulaCapture capture = null;
        if (targetPick) {
            capture = getSharedCanvas().registerSelection();
            if (capture == null && graphing != null) {
                capture = getSharedCanvas().capturePickedAnswered();  // board: answered ones too
            }
            if (capture != null) {
                gate.picked(capture.getId());
                pickedId = graphing != null ? capture.getId() : -1;
            }
        } else if (targetStroke != null) {
            capture = getSharedCanvas().registerNewInk(targetStroke, session);
            queueRest(capture);
            session.clear();
        } else if (targetId >= 0) {
            FormulaCapture loose = registerLeftovers();  // first, it may fold into the edited one
            capture = targetEdited ? getSharedCanvas().captureEdited(targetId)
                    : getSharedCanvas().captureForRecalculation(targetId);
            if (capture == null) {
                capture = loose;
            }
            queueRest(capture);
            session.clear();
        }
        boolean pick = targetPick;
        targetStroke = null;
        targetId = -1;
        targetPick = false;
        if (capture == null && !pick) {
            capture = nextWaiting();  // a pick is on purpose, never swap in another formula
        }
        if (capture != null) {
            recognize(capture, generation);
        }
    }

    // loose ink written before the edit gets bound too instead of dropped; null if none
    private FormulaCapture registerLeftovers() {
        Stroke last = null;
        for (Stroke s : session) {
            if (!getSharedCanvas().isBound(s)) {
                last = s;
            }
        }
        return last == null ? null : getSharedCanvas().registerNewInk(last, session);
    }

    // other formulas of this round got bound too, only the last one gets the popup now
    private void queueRest(FormulaCapture offered) {
        for (Stroke s : session) {
            long id = getSharedCanvas().formulaIdOf(s);
            if (id >= 0 && (offered == null || id != offered.getId())) {
                waiting.add(id);
            }
        }
    }

    // oldest one still there w/o an answer, null if none
    private FormulaCapture nextWaiting() {
        FormulaCapture capture = null;
        Iterator<Long> ids = waiting.iterator();
        while (capture == null && ids.hasNext()) {
            capture = getSharedCanvas().captureForRecalculation(ids.next());
            ids.remove();
        }
        return capture;
    }

    private void recognize(FormulaCapture capture, long gen) {
        Read r = reads.get(capture.getId());
        boolean known = r != null && r.revision == capture.getRevision();  // same ink, read it already
        if (!known) {
            reading.showSoon(readingSpot(capture.getId()));
        }
        worker.recognize(known ? () -> r.latex : () -> reader.read(capture),
                (latex, problem) -> recognized(capture, gen, latex, problem));
    }

    // a little square just past the formula's right end, like the faint "=" chip
    private Rectangle readingSpot(long id) {
        Rectangle world = getSharedCanvas().formulaBounds(id);
        if (world == null) {
            return null;
        }
        Rectangle f = toArea(world);
        return FaintEquals.spot(f, Math.max(18, Math.min(f.height, 60)));
    }

    private void recognized(FormulaCapture capture, long gen, String latex, String problem) {
        if (gen == generation) {
            reading.hideNow();
        }
        if (!getSharedCanvas().isCurrent(capture.getId(), capture.getRevision())) {
            return;  // ink changed while we were reading it
        }
        reads.put(capture.getId(), new Read(capture.getRevision(), latex, problem));  // for hovering later
        offer(capture, gen, latex, problem);
    }

    private void offer(FormulaCapture capture, long gen, String latex, String problem) {
        if (gen != generation || !inFront()) {
            return;  // user moved on
        }
        if (!gate.allows(formula(capture.getId()), latex)) {
            if (hover.offered() == capture.getId()) {
                hover.forget();  // hovered one has no "=" after all
            }
            if (problem == null && faintCheck.test(latex)) {
                faint.queue(capture.getId(), gen);
            }
            offerNext(gen);  // no "=" yet, quietly try the next one
            return;
        }
        present(capture, latex, problem);
    }

    private void offerNext(long gen) {
        FormulaCapture next = nextWaiting();
        if (next != null) {
            recognize(next, gen);
        }
    }

    private Formula formula(long id) {
        for (Formula f : getSharedCanvas().getFormulas()) {
            if (f.getId() == id) {
                return f;
            }
        }
        return null;
    }

    private void present(FormulaCapture capture, String latex, String problem) {
        faint.hide();  // popup wins
        if (problem != null) {
            hidePopup();
            showError(capture, "Can't read formula", problem);
            return;
        } else if (capture.getId() == pickedId) {
            showPick(capture, latex);
        } else if (definitionCheck.test(latex)) {
            // f(x)=... saves only if asked; a drawable one can also go straight to a graph
            boolean canGraph = graphing != null && graphable.test(latex);
            popup.showRecognize(latex, () -> saveToHistory(capture, latex),
                    canGraph ? () -> graph(capture, latex) : null);
        } else if (phase != null && differential.test(latex)) {
            popup.showFormula(latex, null, null, () -> phasePortrait(capture, latex));
        } else if (graphing != null) {
            boolean canGraph = graphable.test(latex);
            boolean canCalc = !canGraph || calculable.test(latex);  // neither -> Calculate says why
            popup.showFormula(latex, canCalc ? () -> calculate(capture, latex) : null,
                    canGraph ? () -> graph(capture, latex) : null);
        } else {
            popup.showFormula(latex, () -> calculate(capture, latex));
        }
        shown = capture;
        popup.setVisible(true);
        placePopup();
    }

    // lasso: all 4, gray where it doesn't fit; Calculate stays lit if nothing else is, it says why
    private void showPick(FormulaCapture capture, String latex) {
        Formula f = formula(capture.getId());
        boolean canGraph = graphable.test(latex);
        boolean canPhase = phase != null && differential.test(latex);
        boolean canCalc = (f == null || f.getAnswer() == null)
                && (calculable.test(latex) || !canGraph && !canPhase);
        popup.showPick(latex, canCalc ? () -> calculate(capture, latex) : null,
                canGraph ? () -> graph(capture, latex) : null,
                () -> saveToHistory(capture, latex),
                canPhase ? () -> phasePortrait(capture, latex) : null);
    }

    // Recognize: f(x)=... saves like Calculate (again, so an older f wins back), the rest just goes to History
    private void saveToHistory(FormulaCapture capture, String latex) {
        if (definitionCheck.test(latex)) {
            calculate(capture, latex);
            return;
        }
        hidePopup();
        boolean sentAlready = Objects.equals(exportedRevisions.get(capture.getId()), capture.getRevision());
        publishFormulaOnly(capture, latex);
        notices.success(sentAlready ? "Already in History" : "Added to History", latex);
    }

    private void placePopup() {
        if (shown == null || !popup.isVisible()) {
            return;
        }
        Rectangle world = getSharedCanvas().formulaBounds(shown.getId());
        if (world == null) {
            hidePopup();
            return;
        }
        JComponent area = getCanvasArea();
        Rectangle f = toArea(world);
        Rectangle eqWorld = hover.equalsOf(shown.getId());
        Rectangle eq = eqWorld == null ? null : toArea(eqWorld);
        Formula answered = formula(shown.getId());
        if (answered != null && answered.getAnswer() != null) {
            f = f.union(toArea(answered.getAnswer().getBox().getBounds()));  // lasso'd answered one: keep the answer
            // clear
            eq = null;
        }
        popup.fitWidth(area.getWidth());
        popup.setBounds(popup.spotBeside(f, eq, area.getWidth(), area.getHeight()));
        area.repaint();
    }

    private Rectangle toArea(Rectangle world) {
        return SwingUtilities.convertRectangle(getSharedCanvas().getDrawingCanvas(),
                getSharedCanvas().worldToScreen(world).getBounds(), getCanvasArea());
    }

    // Calculate in the popup: use the latex we already have, no second read
    private void calculate(FormulaCapture capture, String latex) {
        hidePopup();  // hover the "=" to get it back
        if (!waiting.isEmpty()) {
            restartPause();  // this one's handled, offer the next after a beat
        }
        calculating.run();  // newest one gets the card
        calculating = notices.progress("Calculating", latex);
        running++;
        worker.calculate(latex, outcome -> deliver(capture, latex, outcome));
    }

    // Graph in the popup: same latex, no second read
    private void graph(FormulaCapture capture, String latex) {
        hidePopup();
        Rectangle world = getSharedCanvas().formulaBounds(capture.getId());
        graphing.graph(latex, world, capture);
    }

    // lassoed ink dragged over a card: light up a graph that can take it
    private void draggingOverGraph(Object tag) {
        if (graphing != null) {
            graphing.showDropTarget(inFront() ? tag : null);
        }
        if (phase != null) {
            phase.showDropTarget(inFront() ? tag : null);
        }
    }

    // lassoed formula let go on a card: read it, then it joins that graph in its own colour
    private void droppedOnGraph(Object tag) {
        draggingOverGraph(null);
        if (!inFront() || worker == null) {
            return;
        }
        if (graphing == null || !graphing.owns(tag)) {
            if (phase != null && phase.owns(tag)) {
                notices.error("Can't add to a phase portrait", "Only 2D and 3D graphs can show a second function.");
            }
            return;
        }
        hidePopup();
        FormulaCapture capture = getSharedCanvas().registerSelection();
        if (capture == null) {
            notices.error("Can't add to the graph", "Lasso one formula, then drag it onto the graph.");
            return;
        }
        Read r = reads.get(capture.getId());
        boolean known = r != null && r.revision == capture.getRevision();
        worker.recognize(known ? () -> r.latex : () -> reader.read(capture), (latex, problem) -> {
            if (problem != null) {
                notices.error("Can't read formula", problem);
                return;
            }
            reads.put(capture.getId(), new Read(capture.getRevision(), latex, null));
            if (!graphing.addTo(tag, latex)) {
                notices.error("Can't add to the graph", "That graph is gone.");
            }
        });
    }

    // Phase Portrait in the popup: same latex, no second read
    private void phasePortrait(FormulaCapture capture, String latex) {
        hidePopup();
        Rectangle world = getSharedCanvas().formulaBounds(capture.getId());
        phase.draw(latex, world, capture);
    }

    /** Publish only after an explicit Calculate action, never while merely recognizing ink. */
    private void publishFormulaOnly(FormulaCapture capture, String latex) {
        if (latex != null && !latex.isBlank()
                && getSharedCanvas().isCurrent(capture.getId(), capture.getRevision())
                && !java.util.Objects.equals(exportedRevisions.get(capture.getId()), capture.getRevision())) {
            exportedRevisions.put(capture.getId(), capture.getRevision());
            pdfResultSink.accept(capture.getId(), latex, "");
        }
    }

    private void deliver(FormulaCapture capture, String latex, CalculationOutcome outcome) {
        AnswerKind kind = outcome.kind;
        String result = outcome.result;
        String error = outcome.error;
        if (--running == 0) {
            calculating.run();  // all back, before the result card shows
        }
        if (!error.isEmpty()) {
            // popup only, nothing drawn
            if (getSharedCanvas().isCurrent(capture.getId(), capture.getRevision())) {
                showError(capture, outcome.errorTitle, error);
                // any Calculate goes to PDF Studio, errors just w/ no answer (y=3x, x+1=...)
                publishFormulaOnly(capture, latex);
            }
        } else if (outcome.definition) {
            notices.success(result, outcome.definedLatex);
            // Definitions have no numeric answer but are still explicitly requested work.
            publishFormulaOnly(capture, latex);
        } else {
            boolean drawn = getSharedCanvas().showTypesetAnswer(capture.getId(), capture.getRevision(), kind,
                    outcome.answerText, outcome.answerLatex);
            if (drawn) {
                notices.clearError();  // answer's on the canvas, that's the success
            }
            if (drawn && latex != null && !latex.isBlank()
                    && !java.util.Objects.equals(exportedRevisions.get(capture.getId()), capture.getRevision())) {
                exportedRevisions.put(capture.getId(), capture.getRevision());
                pdfResultSink.accept(capture.getId(), latex, result);
            }
        }
    }

    // error card stays till X or the formula gets fixed
    private void showError(FormulaCapture capture, String title, String reason) {
        errorFor = capture.getId();
        notices.error(title, reason);
    }

    // tests peek at what the cards said
    GlassPageNotices notices() {
        return notices;
    }


    private final class FaintHost implements FaintOffer.Host {
        @Override
        public boolean stillWanted(long id, long gen) {
            Formula f = formula(id);
            return gen == generation && inFront() && !popup.isVisible() && f != null && f.getAnswer() == null;
        }

        @Override
        public Rectangle spotFor(long id) {
            Rectangle world = getSharedCanvas().formulaBounds(id);
            Formula f = formula(id);
            if (world == null || f == null) {
                return null;
            }
            return FaintEquals.spot(toArea(world), f.getCharHeight() * getSharedCanvas().getZoom());
        }

        // same popup a lasso pick gets, w/ the read we have; one-shot, later edits still wait for an "="
        @Override
        public void tapped(long id) {
            FormulaCapture capture = getSharedCanvas().captureForRecalculation(id);
            Read r = reads.get(id);
            if (!inFront() || capture == null || r == null || r.revision != capture.getRevision()) {
                return;
            }
            generation++;
            present(capture, r.latex, r.problem);
        }
    }

    private final class HoverHost implements PopupHover.Host {
        @Override
        public boolean canOffer(long id) {
            boolean showingIt = popup.isVisible() && shown != null && shown.getId() == id;
            return inFront() && !showingIt && !inkComingFor(id) && !getSharedCanvas().isBusy();
        }

        // wait only if the pending pause will change this formula, other ink doesn't matter
        private boolean inkComingFor(long id) {
            if (!pauseTimer.isRunning()) {
                return false;
            }
            Formula f = formula(id);
            Rectangle box = getSharedCanvas().formulaBounds(id);
            if (targetPick || targetId == id || f == null || box == null) {
                return true;
            }
            for (Stroke s : session) {
                if (AnswerLayout.joins(box, f.getCharHeight(), AnswerLayout.bounds(List.of(s)))) {
                    return true;
                }
            }
            return false;
        }

        // read it again only if the ink changed since
        @Override
        public void offer(long id) {
            FormulaCapture capture = getSharedCanvas().captureForRecalculation(id);
            if (capture == null) {
                hover.forget();  // answered or gone meanwhile
                return;
            }
            Read r = reads.get(id);
            generation++;
            closePopup();  // some other formula's popup gives way
            if (r != null && r.revision == capture.getRevision()) {
                present(capture, r.latex, r.problem);
            } else {
                recognize(capture, generation);
            }
        }

        @Override
        public void withdraw() {
            generation++;  // drops a read still on its way
            hidePopup();
        }

        @Override
        public boolean wanted(Formula f) {
            return gate.allows(f, latexOf(f.getId(), f.getRevision()));  // saved f(x)=... too, for its Graph
        }

        @Override
        public Rectangle popupBounds() {
            return popup.isVisible() ? popup.visibleBounds() : null;
        }

        @Override
        public String latexOf(long id, long revision) {
            Read r = reads.get(id);
            return r != null && r.revision == revision ? r.latex : null;
        }
    }
}
