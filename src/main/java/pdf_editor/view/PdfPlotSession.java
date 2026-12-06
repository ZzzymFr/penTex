package pdf_editor.view;

import entity.graph.GraphDefinition;
import interface_adapter.graph.GraphDefinitionMapper;
import interface_adapter.graph.GraphState;
import interface_adapter.graph.GraphViewModel;
import interface_adapter.phase.PhaseDefinitionMapper;
import interface_adapter.phase.PhaseViewModel;
import interface_adapter.phase.PhaseState;
import view.canvas.GraphSession;
import view.canvas.PhaseSession;
import view.graph.GraphCard;
import view.graph.PhaseCard;
import view.graph.PhaseSnapshot;
import view.graph.PlotCard;

import java.awt.image.BufferedImage;
import java.util.function.Consumer;
import java.util.function.Supplier;

/** View-side adapter: both plot engines share placement, mouse input and snapshot lifecycle. */
interface PdfPlotSession {
    PlotCard card();

    boolean synchronousFrame();

    void listen(Consumer<Boolean> changed);

    boolean ready();

    String error();

    void execute(GraphDefinition definition);

    default void restore(GraphDefinition definition) {
    }

    GraphDefinition definition();

    /** Optional pure raster task captured on EDT; null retains the existing graph path. */
    default Supplier<BufferedImage> freezeFallback(int width, int height) {
        return null;
    }

    static PdfPlotSession graph(GraphSession session) {
        return new PdfPlotSession() {
            private final GraphCard card = new GraphCard(session.viewModel(), session.explore());

            @Override
            public PlotCard card() {
                return card;
            }

            @Override
            public boolean synchronousFrame() {
                return session.viewModel().getState().getKind() != GraphState.Kind.SURFACE;
            }

            @Override
            public void listen(Consumer<Boolean> changed) {
                session.viewModel().addPropertyChangeListener(e -> changed.accept(GraphViewModel.STATE_PROPERTY.equals(e.getPropertyName())));
            }

            @Override
            public boolean ready() {
                return session.viewModel().getState().hasGraph();
            }

            @Override
            public String error() {
                return session.viewModel().getState().getError();
            }

            @Override
            public void execute(GraphDefinition d) {
                session.controller().execute(d.functions(), d.xPair(), d.yPair(), d.zPair());
            }

            @Override
            public void restore(GraphDefinition d) {
                card.restoreCamera(d.camera());
            }

            @Override
            public GraphDefinition definition() {
                return GraphDefinitionMapper.from(session.viewModel().getState()).withCamera(card.cameraState());
            }
        };
    }

    static PdfPlotSession phase(PhaseSession session) {
        return new PdfPlotSession() {
            private final PhaseCard card = new PhaseCard(session.viewModel(), session.explore());

            @Override
            public PlotCard card() {
                return card;
            }

            @Override
            public boolean synchronousFrame() {
                return true;
            }

            @Override
            public void listen(Consumer<Boolean> changed) {
                session.viewModel().addPropertyChangeListener(e -> changed.accept(PhaseViewModel.STATE_PROPERTY.equals(e.getPropertyName())));
            }

            @Override
            public boolean ready() {
                return session.viewModel().getState().hasPortrait();
            }

            @Override
            public String error() {
                return session.viewModel().getState().getError();
            }

            @Override
            public void execute(GraphDefinition d) {
                session.controller().execute(PhaseDefinitionMapper.equation(d.functions().get(0)), d.xPair(),
                        d.yPair());
            }

            @Override
            public GraphDefinition definition() {
                return PhaseDefinitionMapper.from(session.viewModel().getState());
            }

            @Override
            public Supplier<BufferedImage> freezeFallback(int width, int height) {
                // The presenter publishes fresh PhaseStates; their field/solution arrays
                // are read-only plot data. No live Swing component is painted on a worker.
                PhaseState frozen = new PhaseState(session.viewModel().getState());
                return () -> PhaseSnapshot.render(frozen, width, height);
            }
        };
    }
}
