package view.board.doc;

import pdf_editor.adapter.PngImages;
import view.glass.GlassDialogs;
import history.adapter.HistoryMaterialMapper;
import pdf_editor.adapter.HistoryMaterialImporter;
import interface_adapter.history.HistoryItem;
import pdf_editor.use_case.MaterialStore;
import pdf_editor.adapter.PdfEditorController;
import pdf_editor.adapter.FormulaRevisionCoordinator;
import pdf_editor.domain.PdfDocument;
import pdf_editor.domain.PdfMaterial;
import pdf_editor.view.FormulaEditDialog;
import pdf_editor.view.PdfPageCanvas;
import view.board.BoardTheme;
import view.board.GlassContextMenu;
import view.board.Icons;
import view.board.PdfWorkspacePort;

import javax.imageio.ImageIO;
import java.awt.event.ComponentAdapter;
import java.awt.event.ComponentEvent;
import java.awt.event.MouseEvent;
import java.awt.event.KeyEvent;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.file.Path;
import java.util.List;
import java.util.Objects;
import java.util.function.Supplier;
import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.Component;
import java.awt.Dialog;
import java.awt.Dimension;
import java.awt.FileDialog;
import java.awt.FlowLayout;
import java.awt.Font;
import java.awt.Frame;
import java.awt.Graphics;
import java.awt.GraphicsEnvironment;
import java.awt.Point;
import java.awt.Rectangle;
import java.awt.Window;
import javax.swing.AbstractAction;
import javax.swing.ActionMap;
import javax.swing.BorderFactory;
import javax.swing.InputMap;
import javax.swing.JButton;
import javax.swing.JComboBox;
import javax.swing.JComponent;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.JSlider;
import javax.swing.JToggleButton;
import javax.swing.KeyStroke;
import javax.swing.SwingUtilities;

/**
 * Word-style presentation adapter for the real PDF document use cases.
 * This replaces the *placeholder* page from the one-board prototype, not its visual concept.
 * All mutations and export flow through PdfEditorController; no persistence is done here.
 */
public final class DocEditorPanel extends JPanel implements PdfWorkspacePort {
    private static final Color DIVIDER = new Color(0, 0, 0, 24);
    private static final Color MUTED = new Color(110, 112, 122);
    static final Color DESK_COLOR = new Color(0xE9E9EF);
    private static final Color DESK = DESK_COLOR;
    private static final int MAX_ZOOM = 300;
    private static final int MIN_ZOOM = 35;

    private final PdfEditorController controller;
    private FormulaRevisionCoordinator formulaRevision;

    public void setGraphSessions(Supplier<view.canvas.GraphSession> sessions) {
        paper.setGraphSessions(sessions);
    }

    private java.util.function.Predicate<String> phaseCheck = equation -> false;

    public void setPhaseSessions(Supplier<view.canvas.PhaseSession> factory,
                                 java.util.function.Predicate<String> checker) {
        phaseCheck = Objects.requireNonNull(checker);
        paper.setPhaseSessions(factory, checker);
    }

    public void setFormulaEditing(FormulaRevisionCoordinator actions) {
        formulaRevision = Objects.requireNonNull(actions);
    }

    private final MaterialStore library;
    private final PdfPageCanvas paper;
    private final JScrollPane pageScroll;
    private final JPanel ribbonHolder = new JPanel(new BorderLayout());
    private final RibbonStage ribbonStage = new RibbonStage();
    private final JLabel pageCount = new JLabel();
    private final JLabel zoomValue = new JLabel("100%");
    private final JLabel title = new JLabel("Untitled document");
    private final JSlider zoomSlider = new JSlider(MIN_ZOOM, MAX_ZOOM, 100);
    private final JPanel workspace = new JPanel(new BorderLayout());
    private final java.util.List<Tab> tabs = new java.util.ArrayList<>();
    private Supplier<BufferedImage> canvasCapture = () -> null;
    private Runnable regionCapture = this::insertCanvasInk;
    private RibbonButton captureButton;
    private boolean capturing;
    private boolean updatingZoom;
    private boolean viewInitialized;
    private Runnable toggleFullscreen = () -> {
    };

    public void setFullscreenAction(Runnable callback) {
        toggleFullscreen = Objects.requireNonNull(callback);
    }


    public DocEditorPanel(PdfEditorController controller) {
        super(new BorderLayout());
        this.controller = Objects.requireNonNull(controller);
        this.library = controller.materials();
        setBackground(DESK);
        paper = new PdfPageCanvas(controller, new PdfPageCanvas.Listener() {
            @Override
            public void contextMenu(MouseEvent e) {
                contextMenu(e);
            }

            @Override
            public void editNote() {
                DocEditorPanel.this.editNote();
            }

            @Override
            public void editFormula() {
                DocEditorPanel.this.editFormula();
            }

            @Override
            public void typeInDocument() {
                DocEditorPanel.this.typeOnPage();
            }

            @Override
            public void typeInDocumentAt(float x, float y) {
                controller.clearSelection();
                paper.editBodyInlineAt(x, y);
            }

            @Override
            public void bodyChanged() {
                updateStatus();
            }

            @Override
            public void bodyOverflow() {
                // Already on the EDT. Do not queue a second page jump that could
                // run after the user has manually navigated back to an earlier page.
                int next = controller.currentPage() + 1;
                if (next < controller.pageCount()) {
                    changePage(next);
                    paper.editBodyInline();
                }
            }
        });
        paper.setBackground(DESK);
        pageScroll = new JScrollPane(new CenteredDesk(paper));
        pageScroll.setBorder(null);
        pageScroll.getViewport().setBackground(DESK);
        pageScroll.getVerticalScrollBar().setUnitIncrement(22);
        pageScroll.getHorizontalScrollBar().setUnitIncrement(22);
        pageScroll.addMouseWheelListener(e -> {
            if (e.isControlDown()) {
                zoom(paper.adjustZoom(e.getPreciseWheelRotation()));
                e.consume();
            }
        });
        workspace.setBackground(DESK);
        workspace.add(pageScroll, BorderLayout.CENTER);
        installDeleteShortcut();
        // A decorative ruler misrepresented measurements and did not scroll with the page.
        // Keep the desk clean until a real, scroll-synchronised editing ruler is added.
        add(workspace, BorderLayout.CENTER);
        add(buildHeader(), BorderLayout.NORTH);
        add(buildStatus(), BorderLayout.SOUTH);
        updateStatus();
        tabs.get(0).select();
        addComponentListener(new ComponentAdapter() {
            @Override
            public void componentResized(ComponentEvent e) {
                ribbonHolder.revalidate();
            }
        });
    }

    /** Canvas ink is captured only on demand, never from an outdated opening screenshot. */
    public void setCanvasCapture(Supplier<BufferedImage> capture) {
        canvasCapture = Objects.requireNonNull(capture);
    }

    /** Request a temporary screenshot selection on the visible Canvas. */
    public void setRegionCapture(Runnable command) {
        regionCapture = Objects.requireNonNull(command);
    }

    public void setCaptureAreaActive(boolean active) {
        capturing = active;
        if (captureButton != null) {
            captureButton.setActive(active);
        }
    }

    public boolean isCaptureAreaActive() {
        return capturing;
    }

    /** Called only by the actual app composition root, not by headless editor unit tests. */
    public void enablePersistence(pdf_editor.use_case.PdfWorkspace documents,
                                  pdf_editor.use_case.PdfPreviewGateway previewer) {
        if (persistence != null) {
            return;
        }
        persistence = new pdf_editor.view.PdfWorkspaceDialogs(this, controller, paper, documents, previewer,
                saved -> {
                    zoom(saved.zoom());
                    updateStatus();
                }, title::setText);
        for (Component action : persistenceActions.getComponents()) {
            action.setEnabled(true);
        }
        persistence.start();
        revalidate();
        repaint();
        int shortcut = GraphicsEnvironment.isHeadless() ? KeyEvent.CTRL_DOWN_MASK
                : java.awt.Toolkit.getDefaultToolkit().getMenuShortcutKeyMaskEx();
        getInputMap(JComponent.WHEN_ANCESTOR_OF_FOCUSED_COMPONENT)
                .put(KeyStroke.getKeyStroke(KeyEvent.VK_S, shortcut), "savePdfDocument");
        getInputMap(JComponent.WHEN_ANCESTOR_OF_FOCUSED_COMPONENT)
                .put(KeyStroke.getKeyStroke(KeyEvent.VK_S, shortcut | KeyEvent.SHIFT_DOWN_MASK), "savePdfDocumentAs");
        getActionMap().put("savePdfDocument", new AbstractAction() {
            @Override
            public void actionPerformed(java.awt.event.ActionEvent e) {
                persistence.save();
            }
        });
        getActionMap().put("savePdfDocumentAs", new AbstractAction() {
            @Override
            public void actionPerformed(java.awt.event.ActionEvent e) {
                persistence.saveAs();
            }
        });
    }

    private final JPanel persistenceActions = new JPanel(new FlowLayout(FlowLayout.LEFT, 3, 0));
    private pdf_editor.view.PdfWorkspaceDialogs persistence;

    private void buildPersistenceActions() {
        persistenceActions.setOpaque(false);
        persistenceActions.setVisible(true);
        JButton[] saveButton = new JButton[1];
        RoundedActionButton save = new RoundedActionButton("Save", () -> {
            if (persistence == null) {
                return;
            }
            GlassContextMenu menu = new GlassContextMenu();
            menu.addAction("Save", persistence::save);
            menu.addAction("Save As...", persistence::saveAs);
            menu.show(saveButton[0], 0, saveButton[0].getHeight());
        }, false);
        saveButton[0] = save;
        save.setName("pdfSaveButton");
        save.setEnabled(false);
        save.setToolTipText("Save editable PDF document");
        RoundedActionButton open = new RoundedActionButton("Open", () -> {
            if (persistence != null) {
                persistence.open();
            }
        }, false);
        open.setName("pdfOpenButton");
        open.setEnabled(false);
        open.setToolTipText("Open a saved editable PDF document");
        persistenceActions.add(save);
        persistenceActions.add(open);
    }

    public void close() {
        if (persistence != null) {
            persistence.close();
        }
    }

    public PdfPageCanvas pageView() {
        return paper;
    }

    public PdfEditorController documentController() {
        return controller;
    }


    private SegmentTrack segmentTrack;

    private JComponent buildHeader() {
        JPanel top = new JPanel(new BorderLayout());
        top.setBackground(DESK);
        JPanel nameRow = new JPanel(new FlowLayout(FlowLayout.LEFT, 12, 9));
        nameRow.setOpaque(false);
        nameRow.setBorder(BorderFactory.createEmptyBorder(BoardTheme.TOP + 2, 10, 1, 0));
        Capsule document = new Capsule(new FlowLayout(FlowLayout.LEFT, 8, 2));
        title.setFont(BoardTheme.semibold(14f));
        document.add(DocumentGlyphs.component(23, Icons::document));
        document.add(title);
        nameRow.add(document);
        top.add(nameRow, BorderLayout.NORTH);

        JPanel tabsRow = new JPanel(new WrapLayout(FlowLayout.CENTER, 7, 3));
        tabsRow.setOpaque(false);
        segmentTrack = new SegmentTrack();
        JPanel names = segmentTrack;
        tabs.add(new Tab("Home", homeRibbon()));
        tabs.add(new Tab("Insert", insertRibbon()));
        tabs.add(new Tab("Layout", layoutRibbon()));
        tabs.add(new Tab("View", viewRibbon()));
        for (Tab tab : tabs) {
            names.add(tab.button);
        }
        tabsRow.add(names);
        JButton export = new RoundedActionButton("Export PDF", this::export, true);
        export.setToolTipText("Save your document as a PDF file");
        tabsRow.add(export);
        // Save/Open occupy the former Library position.
        buildPersistenceActions();
        tabsRow.add(persistenceActions, 0);
        top.add(tabsRow, BorderLayout.CENTER);
        ribbonHolder.setOpaque(false);
        ribbonHolder.setBorder(BorderFactory.createEmptyBorder(4, 10, 6, 10));
        top.add(ribbonHolder, BorderLayout.SOUTH);
        return top;
    }

    private JPanel ribbon() {
        JPanel row = new JPanel(new WrapLayout(FlowLayout.LEFT, 6, 6));
        row.setOpaque(false);
        row.setBorder(BorderFactory.createEmptyBorder(4, 10, 4, 10));
        return row;
    }

    private RibbonButton command(JPanel row, RibbonButton b, Runnable action) {
        row.add(b.onClick(action));
        return b;
    }

    private JPanel homeRibbon() {
        JPanel row = ribbon();
        command(row, RibbonButton.icon(Icons::undo, "Undo"), this::undo);
        command(row, RibbonButton.icon(DocIcons::redo, "Redo"), this::redo);
        command(row, RibbonButton.labeled(DocIcons::deletePage, "Delete item"), this::deleteSelectedItem);
        command(row, RibbonButton.letter("B", Font.BOLD, false, false, "Bold selected note"), () -> setNoteStyle(
                "bold"));
        command(row, RibbonButton.letter("I", Font.ITALIC, false, false, "Italic selected note"), () -> setNoteStyle(
                "italic"));
        command(row, RibbonButton.letter("U", Font.PLAIN, true, false, "Underline selected note"),
                () -> setNoteStyle("underline"));
        JComboBox<Integer> sizes = new JComboBox<>(new Integer[]{8, 10, 12, 14, 16, 18, 20, 24, 28, 32, 36, 48, 60,
                72});
        sizes.setSelectedItem(16);
        sizes.setToolTipText("Font size — applies to highlighted text");
        sizes.setFont(BoardTheme.font(DocChrome.TOOL_TEXT - 1f));
        sizes.setPreferredSize(new Dimension(72, RibbonButton.H));
        sizes.setFocusable(false);
        sizes.addActionListener(e -> {
            Integer size = (Integer) sizes.getSelectedItem();
            if (size != null) {
                applyNoteFontSize(size);
            }
        });
        row.add(sizes);
        JComboBox<String> families = new JComboBox<>(new String[]{"Times New Roman", "Arial", "Calibri", "Georgia",
                "Courier New", "Segoe UI"});
        families.setToolTipText("Font family for document text");
        families.setFont(BoardTheme.font(DocChrome.TOOL_TEXT - 1f));
        families.setPreferredSize(new Dimension(170, RibbonButton.H));
        families.setFocusable(false);
        families.addActionListener(e -> {
            String chosen = (String) families.getSelectedItem();
            if (chosen == null) {
                return;
            }
            if (paper.isEditingNote()) {
                paper.setInlineFontFamily(chosen);
            } else {
                controller.changeSelectedNoteFont(chosen);
            }
        });
        row.add(families);
        command(row, RibbonButton.labeled(DocIcons::formula, "Edit math"), this::editFormula);
        return row;
    }

    private JPanel insertRibbon() {
        JPanel row = ribbon();
        command(row, RibbonButton.labeled(DocIcons::formula, "Formula"), this::insertFormula);
        command(row, RibbonButton.labeled(DocIcons::formula, "Structure…"), this::structureMenu);
        captureButton = command(row, RibbonButton.labeled(DocIcons::image, "Capture area"), () -> regionCapture.run());
        captureButton.setActive(capturing);
        command(row, RibbonButton.labeled(DocIcons::pageBreak, "New page"), this::addPage);
        return row;
    }

    private JPanel layoutRibbon() {
        JPanel row = ribbon();
        command(row, RibbonButton.labeled(DocIcons::pageBreak, "Add page"), this::addPage);
        command(row, RibbonButton.labeled(DocIcons::deletePage, "Delete page"), this::deletePage);
        command(row, RibbonButton.labeled(DocIcons.align(0), "Auto layout"), this::autoLayout);
        command(row, RibbonButton.labeled(DocIcons::movePage, "Move page"), this::moveToPageMenu);
        command(row, RibbonButton.letter("↑", Font.PLAIN, false, false, "Bring selected object forward one layer"),
                () -> arrange(1));
        command(row, RibbonButton.letter("↓", Font.PLAIN, false, false, "Send selected object backward one layer"),
                () -> arrange(-1));
        command(row, RibbonButton.labeled(DocIcons::layers, "Arrange…"), this::arrangeMenu);
        return row;
    }

    private JPanel viewRibbon() {
        JPanel row = ribbon();
        command(row, RibbonButton.labeled(Icons::preview, "Preview"), this::preview);
        command(row, RibbonButton.labeled(Icons::fullScreen, "Full screen"), () -> toggleFullscreen.run());
        command(row, RibbonButton.labeled(DocIcons::fitPage, "Fit page"), this::fitPage);
        command(row, RibbonButton.labeled(DocIcons::layers, "Image Layout…"), this::showImageLayoutMenu);
        command(row, RibbonButton.labeled(Icons::pointer, "Select all"), this::selectAllPdfObjects);
        command(row, RibbonButton.letter("−", Font.PLAIN, false, false, "Zoom out"), () -> zoom(paper.zoom() / 1.15));
        command(row, RibbonButton.letter("+", Font.PLAIN, false, false, "Zoom in"), () -> zoom(paper.zoom() * 1.15));
        return row;
    }

    private JComponent buildStatus() {
        JPanel bar = new JPanel(new BorderLayout(8, 0));
        bar.setBackground(DESK);
        bar.setBorder(BorderFactory.createCompoundBorder(BorderFactory.createEmptyBorder(0, 0, 0, 0),
                BorderFactory.createEmptyBorder(4, 10, 4, 10)));
        pageCount.setFont(BoardTheme.font(12f));
        pageCount.setForeground(MUTED);
        JPanel left = new JPanel(new FlowLayout(FlowLayout.LEFT, 5, 0));
        left.setOpaque(false);
        left.add(flatButton("‹", () -> changePage(controller.currentPage() - 1)));
        left.add(pageCount);
        left.add(flatButton("›", () -> changePage(controller.currentPage() + 1)));
        bar.add(left, BorderLayout.WEST);
        JPanel right = new JPanel(new FlowLayout(FlowLayout.RIGHT, 5, 0));
        right.setOpaque(false);
        right.add(flatButton("−", () -> zoom(paper.zoom() / 1.15)));
        zoomSlider.setPreferredSize(new Dimension(85, 24));
        zoomSlider.setOpaque(false);
        zoomSlider.addChangeListener(e -> {
            if (!updatingZoom) {
                zoom(zoomSlider.getValue() / 100.0);
            }
        });
        right.add(zoomSlider);
        zoomValue.setForeground(MUTED);
        zoomValue.setFont(BoardTheme.font(12f));
        right.add(zoomValue);
        right.add(flatButton("+", () -> zoom(paper.zoom() * 1.15)));
        bar.add(right, BorderLayout.EAST);
        return bar;
    }

    private JButton flatButton(String text, Runnable task) {
        RoundedActionButton b = new RoundedActionButton(text, task, false);
        b.quiet = true;  // footer arrows / zoom: nothing until hovered
        b.setBorder(BorderFactory.createEmptyBorder(4, 9, 4, 9));
        b.setFont(BoardTheme.font(14f));
        return b;
    }

    private void updateStatus() {
        pageCount.setText("Page " + (controller.currentPage() + 1) + " of " + controller.pageCount());
        paper.refreshInteractiveGraphs();
        paper.repaint();
    }

    private void changePage(int target) {
        paper.finishInlineEdit();
        controller.switchPage(target);
        paper.clearPageSelection();
        updateStatus();
    }

    private void zoom(double z) {
        viewInitialized = true;
        double actual = paper.setZoom(z);
        updatingZoom = true;
        try {
            zoomSlider.setValue((int) Math.round(100 * actual));
            zoomValue.setText((int) Math.round(100 * actual) + "%");
        } finally {
            updatingZoom = false;
        }
        // CenteredDesk computes its preferred size from the zoomed page; invalidate
        // the viewport view too, otherwise its GridBag positions the new page at the
        // old (100%) dimensions and it looks left aligned at Fit Page.
        JComponent desk = (JComponent) pageScroll.getViewport().getView();
        desk.revalidate();
        Dimension desired = desk.getPreferredSize();
        desk.setSize(Math.max(desired.width, pageScroll.getViewport().getWidth()),
                Math.max(desired.height, pageScroll.getViewport().getHeight()));
        desk.doLayout();
        pageScroll.getViewport().revalidate();
        pageScroll.revalidate();
        workspace.repaint();
    }

    @Override
    public void fitWhenOpened() {
        if (!viewInitialized) {
            fitPage();
        }
    }

    private void fitPage() {
        int w = pageScroll.getViewport().getWidth();
        int h = pageScroll.getViewport().getHeight();
        if (w > 0 && h > 0) {
            zoom(paper.fitZoom(w, h));
        }
    }

    @Override
    public Rectangle interactiveGraphPreviewBounds(Point cursorOnScreen, double aspectRatio) {
        if (!paper.isShowing()) {
            return null;
        }
        Point onPage = new Point(cursorOnScreen);
        SwingUtilities.convertPointFromScreen(onPage, paper);
        Rectangle pageBounds = paper.interactiveGraphPreviewBounds(onPage, aspectRatio);
        Point at = pageBounds.getLocation();
        SwingUtilities.convertPointToScreen(at, paper);
        return new Rectangle(at.x, at.y, pageBounds.width, pageBounds.height);
    }

    /** A cross-divider Graph copy publishes one reusable History thumbnail and one live PDF placement. */
    @Override
    public boolean dropInteractiveGraph(entity.graph.GraphDefinition definition,
                                        BufferedImage thumbnail, Point cursorOnScreen) {
        Objects.requireNonNull(definition);
        Objects.requireNonNull(thumbnail);
        Point spot = new Point(cursorOnScreen);
        if (paper.isShowing()) {
            SwingUtilities.convertPointFromScreen(spot, paper);
        }
        MaterialStore.Material material = library.addInteractiveGraph(definition, PngImages.encode(thumbnail));
        addMaterial(material, paper.isShowing() ? Math.max(0, paper.pageX(spot.x)) : 75,
                paper.isShowing() ? Math.max(0, paper.pageY(spot.y)) : 108);
        library.archive(material);
        return true;
    }

    private void addMaterial(PdfMaterial material, float x, float y) {
        // Imported History must be clickable immediately: an active JTextPane
        // otherwise remains above the page and intercepts mouse input.
        paper.finishInlineEdit();
        pdf_editor.view.GraphPlacementSizing.Size graphSize = material.isGraph()
                ? pdf_editor.view.GraphPlacementSizing.forImage(
                Math.max(1, material.imageWidth()), Math.max(1, material.imageHeight()))
                : null;
        float w = graphSize != null ? graphSize.width() : 320;
        float h = graphSize != null ? graphSize.height() : 90;
        controller.place(material, x, y, w, h);
        updateStatus();
    }

    @Override
    public void addHistoryItem(HistoryItem item) {
        Objects.requireNonNull(item);
        if (goesIntoText(item)) {   // formulas join the page text, at its end (and still reach the Library)
            HistoryMaterialImporter.importRecord(item, library, phaseCheck);
            if (!paper.isEditingNote()) {
                paper.editBodyInline();
            }
            paper.insertInlineFormula(historyLatex(item));
            updateStatus();
            return;
        }
        addMaterial(HistoryMaterialImporter.importRecord(item, library, phaseCheck), 75, 108);
    }

    @Override
    public Rectangle historyPreviewBounds(HistoryItem item, Point cursorOnScreen) {
        if (!paper.isShowing() || goesIntoText(item)) {
            return null;   // text has no box to preview
        }
        Point onPage = new Point(cursorOnScreen);
        SwingUtilities.convertPointFromScreen(onPage, paper);
        var size = item.hasImage() ? pdf_editor.view.GraphPlacementSizing.forImage(
                item.entry().imageWidth(), item.entry().imageHeight()) : null;
        Rectangle bounds = paper.materialPreviewBounds(onPage, size == null ? 320f : size.width(),
                size == null ? 90f : size.height());
        Point top = bounds.getLocation();
        SwingUtilities.convertPointToScreen(top, paper);
        return new Rectangle(top.x, top.y, bounds.width, bounds.height);
    }

    /** Copy the original archived record, without creating a second History record. */
    @Override
    public boolean dropHistoryItem(HistoryItem item, Point cursorScreen) {
        Objects.requireNonNull(item, "item");
        Objects.requireNonNull(cursorScreen, "cursorScreen");
        Point spot = new Point(cursorScreen);
        if (paper.isShowing()) {
            SwingUtilities.convertPointFromScreen(spot, paper);
        }
        float x = paper.isShowing() ? Math.max(0, paper.pageX(spot.x)) : 75;
        float y = paper.isShowing() ? Math.max(0, paper.pageY(spot.y)) : 108;
        if (goesIntoText(item)) {   // a formula lands in the page text where it is dropped (and in the Library)
            HistoryMaterialImporter.importRecord(item, library, phaseCheck);
            controller.clearSelection();
            paper.editBodyInlineAt(x, y);
            paper.insertInlineFormula(historyLatex(item));
            updateStatus();
            return true;
        }
        // Use the structured original, never the scaled drag thumbnail.
        MaterialStore.Material material = HistoryMaterialImporter.importRecord(item, library, phaseCheck);
        addMaterial(material, x, y);
        return true;
    }

    private void addPage() {
        paper.finishInlineEdit();
        controller.addPage();
        updateStatus();
    }

    private void deletePage() {
        paper.finishInlineEdit();
        if (!controller.deletePage()) {
            GlassDialogs.warning(this, "The document must contain one page.");
        }
        updateStatus();
    }

    /** Delete the selected PDF placement, never the source Canvas or History item. */
    private void deleteSelectedItem() {
        if (paper.isEditingNote()) {
            return; // Editing text must retain normal Delete/Backspace.
        }
        if (controller.deleteSelected()) {
            updateStatus();
        }
    }

    /** Shortcuts are scoped to the PDF workspace, not the whole Math Lab window. */
    private void installDeleteShortcut() {
        InputMap keys = workspace.getInputMap(JComponent.WHEN_ANCESTOR_OF_FOCUSED_COMPONENT);
        ActionMap actions = workspace.getActionMap();
        String action = "deletePdfSelection";
        keys.put(KeyStroke.getKeyStroke(KeyEvent.VK_DELETE, 0), action);
        keys.put(KeyStroke.getKeyStroke(KeyEvent.VK_BACK_SPACE, 0), action);
        int shortcut = GraphicsEnvironment.isHeadless() ? KeyEvent.CTRL_DOWN_MASK
                : java.awt.Toolkit.getDefaultToolkit().getMenuShortcutKeyMaskEx();
        keys.put(KeyStroke.getKeyStroke(KeyEvent.VK_A, shortcut), "selectAllPdfObjects");
        actions.put("selectAllPdfObjects", new AbstractAction() {
            @Override
            public void actionPerformed(java.awt.event.ActionEvent event) {
                if (!paper.isEditingNote()) {
                    selectAllPdfObjects();
                }
            }
        });
        keys.put(KeyStroke.getKeyStroke(KeyEvent.VK_ESCAPE, 0), "clearPdfSelection");
        actions.put("clearPdfSelection", new AbstractAction() {
            @Override
            public void actionPerformed(java.awt.event.ActionEvent event) {
                paper.clearPageSelection();
            }
        });
        actions.put(action, new AbstractAction() {
            @Override
            public void actionPerformed(java.awt.event.ActionEvent event) {
                deleteSelectedItem();
            }
        });
    }

    private void undo() {
        paper.finishInlineEdit();
        PdfDocument before = controller.documentSnapshot();
        if (controller.undo()) {
            reconcileFormulaUndo(before);
        }
        updateStatus();
    }

    private void redo() {
        paper.finishInlineEdit();
        PdfDocument before = controller.documentSnapshot();
        if (controller.redo()) {
            reconcileFormulaUndo(before);
        }
        updateStatus();
    }

    private void reconcileFormulaUndo(PdfDocument before) {
        if (formulaRevision == null) {
            return;
        }
        try {
            formulaRevision.reconcileDocumentUndo(before, controller.documentSnapshot());
        } catch (java.io.IOException failure) {
            GlassDialogs.error(this, "Could not synchronize formula revision: " + failure.getMessage());
        }
    }

    private void autoLayout() {
        controller.autoLayout();
        updateStatus();
    }

    private void selectAllPdfObjects() {
        paper.finishInlineEdit();
        controller.selectAll();
        updateStatus();
    }

    private void changeImageLayout(PdfDocument.ImageLayer layer) {
        paper.finishInlineEdit();
        if (controller.imageLayoutAndReflow(layer)) {
            updateStatus();
        }
    }

    /** The three options are real layout operations, not placeholder menu states. */
    private void showImageLayoutMenu() {
        if (controller.selectedIds().stream().noneMatch(id -> controller.placements().stream()
                .anyMatch(p -> p.id().equals(id) && !p.isNote()))) {
            GlassDialogs.warning(this, "Select an image, graph or formula first.");
            return;
        }
        GlassContextMenu menu = new GlassContextMenu();
        addImageLayoutActions(menu);
        menu.show(this, Math.max(14, getWidth() / 3), 105);
    }

    private void addImageLayoutActions(GlassContextMenu menu) {
        PdfDocument.Placement chosen = controller.selected();
        PdfDocument.ImageLayer current = chosen == null || chosen.isNote()
                ? PdfDocument.ImageLayer.IN_FRONT_OF_TEXT : chosen.imageLayer();
        item(menu, current == PdfDocument.ImageLayer.IN_FRONT_OF_TEXT
                        ? "In Front of Text  (Current)" : "In Front of Text",
                () -> changeImageLayout(PdfDocument.ImageLayer.IN_FRONT_OF_TEXT));
        item(menu, current == PdfDocument.ImageLayer.BEHIND_TEXT
                        ? "Behind Text  (Current)" : "Behind Text",
                () -> changeImageLayout(PdfDocument.ImageLayer.BEHIND_TEXT));
        item(menu, current == PdfDocument.ImageLayer.WRAP_TEXT
                        ? "Wrap Text  (Current)" : "Wrap Text",
                () -> changeImageLayout(PdfDocument.ImageLayer.WRAP_TEXT));
    }

    /** Word-like body is a separate flowing document layer, never a large text box. */
    public void typeOnPage() {
        controller.clearSelection();
        paper.editBodyInline();
        updateStatus();
    }

    /** A formula inside the text: at the caret, or at the end of the page text when nothing is being edited. */
    private void insertFormula() {
        if (!paper.isEditingNote()) {
            paper.editBodyInline();
        }
        String latex = paper.holdInlineEditor(() ->
                GlassDialogs.input(this, "Insert formula", "LaTeX formula, e.g. \\frac{a}{b} or x^2", "", "Insert"));
        if (latex == null || latex.isBlank()) {
            return;
        }
        paper.insertInlineFormula(latex);
        updateStatus();
    }

    /** LaTeX structure at the caret, by category; "End …" closes the environment the caret is in. */
    private void structureMenu() {
        if (!paper.isEditingNote()) {
            paper.editBodyInline();
        }
        new StructureMenu(this::insertStructure, this::insertDisplayFormula)
                .show(this, Math.max(12, getWidth() / 3), 106, paper.openEnvironment());
    }

    private void insertStructure(pdf_editor.domain.Structure kind) {
        if (!paper.isEditingNote()) {
            paper.editBodyInline();
        }
        paper.insertStructure(kind);
        updateStatus();
    }

    private void insertDisplayFormula(pdf_editor.domain.Structure kind) {
        if (!paper.isEditingNote()) {
            paper.editBodyInline();
        }
        String latex = paper.holdInlineEditor(() -> GlassDialogs.input(this,
                "Insert " + StructureMenu.name(kind).toLowerCase(),
                "LaTeX formula, e.g. \\int_0^1 x^2\\,dx = \\frac{1}{3}", "", "Insert"));
        if (latex == null || latex.isBlank()) {
            return;
        }
        paper.insertDisplayFormula(latex, kind);
        updateStatus();
    }

    // a History calculation as one inline formula: "x^2+1 = 2", or "... \Rightarrow ..." for a transformation
    private static String historyLatex(HistoryItem item) {
        String formula = item.getLatex();
        String result = item.getAnswer();
        String left = entity.EquationDisplay.formula(formula, result);
        String right = entity.EquationDisplay.answer(result);
        if (right.isBlank()) {
            return left.strip();
        }
        if (left.isBlank()) {
            return right.strip();
        }
        return (left + " " + entity.EquationDisplay.latexSeparator(formula, result) + " " + right).strip();
    }

    private static boolean goesIntoText(HistoryItem item) {
        return !item.hasImage() && !historyLatex(item).isBlank();
    }

    private void insertCanvasInk() {
        BufferedImage image = canvasCapture.get();
        if (image == null) {
            GlassDialogs.warning(this, "Select some handwriting on the Canvas first.");
            return;
        }
        addMaterial(library.addInk("Handwriting", PngImages.encode(image)), 85, 110);
    }

    private void editFormula() {
        PdfDocument.Placement selected = controller.selected();
        if (selected == null || selected.isNote() || selected.material().isGraph()) {
            GlassDialogs.warning(this, "Select a formula on the page first.");
            return;
        }
        if (formulaRevision == null) {
            GlassDialogs.warning(this, "Formula recalculation is not configured.");
            return;
        }
        PdfMaterial original = selected.material();
        FormulaEditDialog.Result change = FormulaEditDialog.show(
                SwingUtilities.getWindowAncestor(this), original, formulaRevision::recalculate);
        if (change == null) {
            return;
        }
        try {
            formulaRevision.editPdf(controller, original, change.formula(), change.result());
            updateStatus();
        } catch (java.io.IOException | RuntimeException problem) {
            GlassDialogs.error(this, "Could not save formula revision: " + problem.getMessage());
        }
    }

    /** Existing formula editor, now reached from the sole History archive. */
    public void editHistoryFormula(HistoryItem item) {
        if (item == null || item.hasImage() || formulaRevision == null) {
            return;
        }
        PdfMaterial original = HistoryMaterialMapper.toPdfMaterial(item.entry());
        FormulaEditDialog.Result change = FormulaEditDialog.show(
                SwingUtilities.getWindowAncestor(this), original, formulaRevision::recalculate);
        if (change == null) {
            return;
        }
        try {
            formulaRevision.editHistory(controller, item.entry(), change.formula(), change.result());
            updateStatus();
        } catch (java.io.IOException | RuntimeException problem) {
            GlassDialogs.error(this, "Could not save History revision: " + problem.getMessage());
        }
    }

    private void editNote() {
        if (!paper.editNoteInline()) {
            GlassDialogs.warning(this, "Select a text box to edit it, or click on the page to type in the document.");
        }
    }

    private void setNoteStyle(String style) {
        pdf_editor.use_case.NoteFormatting.Style requested = switch (style) {
            case "bold" -> pdf_editor.use_case.NoteFormatting.Style.BOLD;
            case "italic" -> pdf_editor.use_case.NoteFormatting.Style.ITALIC;
            default -> pdf_editor.use_case.NoteFormatting.Style.UNDERLINE;
        };
        if (paper.isEditingNote()) {
            paper.toggleInlineStyle(switch (requested) {
                case BOLD -> javax.swing.text.StyleConstants.Bold;
                case ITALIC -> javax.swing.text.StyleConstants.Italic;
                case UNDERLINE -> javax.swing.text.StyleConstants.Underline;
            });
        } else if (!controller.toggleSelectedNoteStyle(requested)) {
            GlassDialogs.warning(this, "Select or edit a text box first.");
        }
        updateStatus();
    }

    private void applyNoteFontSize(int size) {
        if (paper.isEditingNote()) {
            paper.setInlineFontSize(size);
        } else {
            controller.resizeSelectedNote(size);
        }
        updateStatus();
    }

    private void arrange(int direction) {
        paper.finishInlineEdit();
        controller.arrange(direction);
        updateStatus();
    }

    private void arrangeMenu() {
        if (controller.selected() == null) {
            GlassDialogs.warning(this, "Select a page object first.");
            return;
        }
        GlassContextMenu menu = new GlassContextMenu();
        item(menu, "Bring forward", () -> arrange(1));
        item(menu, "Send backward", () -> arrange(-1));
        item(menu, "Bring to front", () -> arrange(2));
        item(menu, "Send to back", () -> arrange(-2));
        item(menu, "Move to page…", this::moveToPageMenu);
        menu.show(this, Math.max(12, getWidth() / 3), 100);
    }

    /** Append native-feeling page targets directly to the shared glass menu, not a legacy JMenu. */
    private void addPageDestinations(GlassContextMenu menu) {
        for (int i = 0; i < controller.pageCount(); i++) {
            if (i == controller.currentPage()) {
                continue;
            }
            final int destination = i;
            item(menu, "Move to Page " + (i + 1), () -> moveSelectedToPage(destination));
        }
        item(menu, "Move to New Page", () -> moveSelectedToPage(-1));
    }

    private void moveSelectedToPage(int destination) {
        paper.finishInlineEdit();
        controller.moveSelectedToPage(destination);
        updateStatus();
    }

    private void moveToPageMenu() {
        if (controller.selected() == null) {
            GlassDialogs.warning(this, "Select a page object first.");
            return;
        }
        GlassContextMenu menu = new GlassContextMenu();
        for (int i = 0; i < controller.pageCount(); i++) {
            if (i == controller.currentPage()) {
                continue;
            }
            final int destination = i;
            menu.addAction("Page " + (i + 1), () -> moveSelectedToPage(destination));
        }
        menu.addAction("New page", () -> moveSelectedToPage(-1));
        menu.show(this, Math.max(12, getWidth() / 3), 106);
    }

    private void contextMenu(MouseEvent event) {
        GlassContextMenu menu = new GlassContextMenu();
        PdfDocument.Placement selected = controller.selected();
        if (selected == null) {
            item(menu, "Write here", () -> {
                controller.clearSelection();
                paper.editBodyInlineAt(paper.pageX(event.getX()), paper.pageY(event.getY()));
            });
            item(menu, "Insert formula", this::insertFormula);
            item(menu, "Capture Canvas area", () -> regionCapture.run());
        } else {
            if (selected.isNote()) {
                item(menu, "Type / edit text in place", this::editNote);
            } else if (!selected.material().isGraph()) {
                item(menu, "Edit formula / recalculate or manual...", this::editFormula);
                if (selected.material().hasResult()) {
                    item(menu, "Split formula and answer", () -> {
                        controller.splitSelected();
                        updateStatus();
                    });
                }
            }
            item(menu, "Bring forward one layer", () -> arrange(1));
            item(menu, "Send backward one layer", () -> arrange(-1));
            item(menu, "Bring to front", () -> arrange(2));
            item(menu, "Send to back", () -> arrange(-2));
            if (controller.selectedIds().stream().anyMatch(id -> controller.placements().stream()
                    .anyMatch(p -> p.id().equals(id) && !p.isNote()))) {
                addImageLayoutActions(menu);
            }
            addPageDestinations(menu);
            item(menu, controller.selectedIds().size() > 1 ? "Delete selected items" : "Delete selected item",
                    this::deleteSelectedItem);
        }
        menu.show(paper, event.getX(), event.getY());
    }

    private static void item(GlassContextMenu menu, String title, Runnable action) {
        menu.addAction(title, action);
    }

    private void preview() {
        paper.prepareGraphSnapshots(() -> {
            try {
                List<pdf_editor.domain.PdfPreviewPage> previews = controller.preview();
                if (previews.isEmpty()) {
                    return;
                }
                java.util.List<BufferedImage> pages = new java.util.ArrayList<>();
                for (var preview : previews) {
                    BufferedImage image = ImageIO.read(new ByteArrayInputStream(preview.png()));
                    if (image != null) {
                        pages.add(image);
                    }
                }
                if (!pages.isEmpty()) {
                    WordPreviewDialog.show(this, pages);
                }
            } catch (IOException bad) {
                error("Preview failed", bad);
            }
        }, problem -> GlassDialogs.error(this, "Graph preview failed: " + problem));
    }

    private void export() {
        // the system's own save panel (NSSavePanel on macOS, the Windows one there), not JFileChooser
        Window owner = SwingUtilities.getWindowAncestor(this);
        FileDialog chooser = owner instanceof Dialog d ? new FileDialog(d, "Export PDF", FileDialog.SAVE)
                : new FileDialog(owner instanceof Frame f ? f : null, "Export PDF", FileDialog.SAVE);
        chooser.setFile("math-lab.pdf");
        Path selected;
        try {
            chooser.setVisible(true);
            if (chooser.getFile() == null) {
                return;
            }
            selected = Path.of(chooser.getDirectory() == null ? "" : chooser.getDirectory(), chooser.getFile());
        } finally {
            chooser.dispose();
        }
        Path target = selected;
        if (!target.toString().toLowerCase(java.util.Locale.ROOT).endsWith(".pdf")) {
            target = Path.of(target.toString() + ".pdf");
        }
        if (java.nio.file.Files.exists(target) && !GlassDialogs.confirm(this,
                "Confirm export", "Replace existing file?", "Replace")) {
            return;
        }
        final Path output = target;
        paper.prepareGraphSnapshots(() -> {
            try {
                controller.export(output);

            } catch (IOException bad) {
                error("Export failed", bad);
            }
        }, problem -> GlassDialogs.error(this, "Graph export failed: " + problem));
    }

    private void error(String message, Exception e) {
        GlassDialogs.error(this, message + ": " + e.getMessage());
    }

    private final class Tab {
        private final String text;
        private final JPanel ribbon;
        private final JToggleButton button;

        private Tab(String text, JPanel ribbon) {
            this.text = text;
            this.ribbon = ribbon;
            button = new JToggleButton(text) {
                @Override
                protected void paintComponent(Graphics g) {
                    // the track draws the sliding pill; here just the word
                    setForeground(isSelected() ? BoardTheme.LABEL : getModel().isRollover()
                            ? BoardTheme.LABEL : BoardTheme.LABEL_SECONDARY);
                    super.paintComponent(g);
                }
            };
            button.setContentAreaFilled(false);
            button.setOpaque(false);
            button.setBorderPainted(false);
            button.setBorder(BorderFactory.createEmptyBorder(8, 18, 8, 18));
            button.setFocusable(false);
            button.setRolloverEnabled(true);
            button.setFont(BoardTheme.font(DocChrome.TOOL_TEXT - 0.5f));
            button.addActionListener(e -> select());
        }

        private void select() {
            int from = -1;
            for (int i = 0; i < tabs.size(); i++) {
                if (tabs.get(i).button.isSelected()) {
                    from = i;
                }
            }
            for (Tab tab : tabs) {
                tab.button.setSelected(tab == this);
            }
            if (segmentTrack != null) {
                segmentTrack.choose(button);
            }
            // one capsule that stays; only the row inside it changes, sliding toward the picked tab
            if (ribbonStage.getParent() == null) {
                Capsule capsule = new Capsule(new BorderLayout());
                capsule.add(ribbonStage, BorderLayout.CENTER);
                ribbonHolder.add(capsule, BorderLayout.CENTER);
            }
            int to = tabs.indexOf(this);
            ribbonStage.show(ribbon, from < 0 ? 0 : to - from);
            ribbonHolder.revalidate();
            ribbonHolder.repaint();
        }
    }
}
