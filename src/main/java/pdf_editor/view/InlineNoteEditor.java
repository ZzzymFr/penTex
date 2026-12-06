package pdf_editor.view;

import pdf_editor.rendering.NoteTextDocumentFactory;
import pdf_editor.domain.PdfDocument;
import pdf_editor.domain.Picture;
import pdf_editor.domain.Tabular;

import javax.swing.border.Border;
import javax.swing.text.SimpleAttributeSet;
import javax.swing.text.StyleConstants;
import java.awt.event.FocusAdapter;
import java.awt.event.FocusEvent;
import java.util.List;
import java.util.Objects;
import java.util.function.Consumer;
import java.awt.Color;
import java.awt.Font;
import java.awt.Insets;
import java.awt.Point;
import javax.swing.AbstractAction;
import javax.swing.Action;
import javax.swing.BorderFactory;
import javax.swing.JTextPane;
import javax.swing.KeyStroke;
import javax.swing.SwingUtilities;

/** Page-local editor: type directly on A4, then commit immutable note spans via its callback. */
public final class InlineNoteEditor extends JTextPane {
    private final Consumer<List<PdfDocument.NoteSpan>> commit;
    private boolean finished;
    private final double zoom;
    private final Runnable textChanged;
    private java.util.function.Predicate<Point> passThroughHit = point -> false;

    public InlineNoteEditor(PdfDocument.Placement note, Consumer<List<PdfDocument.NoteSpan>> commit) {
        this(note, 1.0, commit, () -> {
        });
    }

    public InlineNoteEditor(PdfDocument.Placement note, double zoom,
                            Consumer<List<PdfDocument.NoteSpan>> commit, Runnable textChanged) {
        this.commit = Objects.requireNonNull(commit);
        if (!Double.isFinite(zoom) || zoom <= 0) {
            throw new IllegalArgumentException("Invalid zoom");
        }
        this.zoom = zoom;
        this.textChanged = Objects.requireNonNull(textChanged);
        setUI(new ZoomedTextUI(zoom));   // laid out at 100% like the page, drawn at the zoom
        setEditorKit(new pdf_editor.rendering.FormulaEditorKit());   // formulas sit on the text baseline
        setStyledDocument(NoteTextDocumentFactory.createEditable(note, 1.0).getStyledDocument());
        setFont(new Font("Times New Roman", Font.PLAIN, Math.max(1, note.noteSize())));
        // Keep the edited text visible while allowing top-layer History materials
        // to show through the body editor instead of hiding them behind white.
        setOpaque(false);
        setBackground(Color.WHITE);
        // PPT-like text frame: border marks the box, with the same inner text margins as export.
        // A custom border replaces Swing's margin border, so the gap must live in the border itself.
        Border outline = BorderFactory.createLineBorder(new Color(60, 126, 216, 180), 1, true);
        setBorder(BorderFactory.createCompoundBorder(outline, textGap(outline)));
        getDocument().addDocumentListener(new javax.swing.event.DocumentListener() {
            private void refresh() {
                SwingUtilities.invokeLater(() -> {
                    if (!finished) {
                        InlineNoteEditor.this.textChanged.run();
                    }
                });
            }

            @Override
            public void insertUpdate(javax.swing.event.DocumentEvent e) {
                refresh();
            }

            @Override
            public void removeUpdate(javax.swing.event.DocumentEvent e) {
                refresh();
            }

            @Override
            public void changedUpdate(javax.swing.event.DocumentEvent e) {
                refresh();
            }
        });
        // Follow-up edits happen inside the same edit, on the thread making it: never queued for later,
        // so they can't race with whoever changes the text next.
        ((javax.swing.text.AbstractDocument) getDocument()).setDocumentFilter(new FormulaFilter());
        addFocusListener(new FocusAdapter() {
            @Override
            public void focusLost(FocusEvent e) {
                if (!held) {
                    finish();
                }
            }
        });
        addMouseListener(new java.awt.event.MouseAdapter() {
            @Override
            public void mouseClicked(java.awt.event.MouseEvent e) {
                if (e.getClickCount() != 2) {
                    return;
                }
                int at = formulaUnder(e.getPoint());
                int table = at < 0 ? objectUnder(e.getPoint(), pdf_editor.rendering.TableBlock.class) : -1;
                if (at < 0 && table < 0) {
                    return;
                }
                e.consume();
                if (at >= 0) {
                    editFormula(at);
                } else {
                    editTable(table);
                }
            }
        });
        getInputMap().put(KeyStroke.getKeyStroke("control ENTER"), "finish-inline-note");
        getActionMap().put("finish-inline-note", new AbstractAction() {
            @Override
            public void actionPerformed(java.awt.event.ActionEvent e) {
                finish();
            }
        });
        getInputMap().put(KeyStroke.getKeyStroke("ESCAPE"), "finish-inline-note");
        getActionMap().put("finish-inline-note", new AbstractAction() {
            @Override
            public void actionPerformed(java.awt.event.ActionEvent e) {
                finish();
            }
        });
        // Swing's Enter puts the typing style back to what it was before the newline: after a heading or
        // a title line, that would carry its bold/large text on. Re-apply what the newline's follow-up chose.
        Action insertBreak = getActionMap().get(javax.swing.text.DefaultEditorKit.insertBreakAction);
        if (insertBreak != null) {
            getActionMap().put(javax.swing.text.DefaultEditorKit.insertBreakAction, new AbstractAction() {
                @Override
                public void actionPerformed(java.awt.event.ActionEvent e) {
                    afterBreak = null;
                    insertBreak.actionPerformed(e);
                    if (!finished && afterBreak != null) {
                        StructureEditing.typeWith(InlineNoteEditor.this, afterBreak);
                    }
                    afterBreak = null;
                }
            });
        }
        bindStyle("control B", StyleConstants.Bold);
        bindStyle("control I", StyleConstants.Italic);
        bindStyle("control U", StyleConstants.Underline);
    }

    /*
     * Swing's text views ask to repaint what changed in their own (100%) coordinates, while the caret asks
     * in the zoomed ones; at any zoom but 100% part of a change would stay unpainted and leave stale
     * pixels (cut glyphs, stray lines). The editor is one frame of text: repaint all of it.
     */
    @Override
    public void repaint(long tm, int x, int y, int width, int height) {
        super.repaint(tm, 0, 0, getWidth(), getHeight());
    }

    // a look-and-feel change must not bring back a UI that lays the text out at the zoomed size
    @Override
    public void updateUI() {
        if (getUI() instanceof ZoomedTextUI) {
            setUI(new ZoomedTextUI(zoom));
        } else {
            super.updateUI();
        }
    }

    /** Page-body editing: no visible frame, but text keeps the exact position it is drawn at afterwards. */
    public void useBorderlessFrame() {
        setBorder(textGap(null));
    }

    // TEXT_INSETS at this zoom, minus whatever the outline already takes up.
    private Border textGap(Border outline) {
        Insets taken = outline == null ? new Insets(0, 0, 0, 0) : outline.getBorderInsets(this);
        Insets gap = NoteTextDocumentFactory.TEXT_INSETS;
        // the text lies TEXT_INSETS in at 100%, exactly as on the page, whatever this zoom rounds them to
        putClientProperty(ZoomedTextUI.LOGICAL_INSETS, gap.clone());
        return BorderFactory.createEmptyBorder(
                Math.max(0, (int) Math.round(gap.top * zoom) - taken.top),
                Math.max(0, (int) Math.round(gap.left * zoom) - taken.left),
                Math.max(0, (int) Math.round(gap.bottom * zoom) - taken.bottom),
                Math.max(0, (int) Math.round(gap.right * zoom) - taken.right));
    }
    // ---- inline formulas ----

    private boolean held;

    /** Run a dialog without the editor closing itself when the dialog takes the focus. */
    public <T> T holdOpen(java.util.function.Supplier<T> dialog) {
        held = true;
        try {
            return dialog.get();
        } finally {
            held = false;
            requestFocusInWindow();
        }
    }

    /** Formulas changed size (TeX's version arrived): have Swing measure them again. */
    public void refreshFormulas() {
        if (finished) {
            return;
        }
        javax.swing.text.StyledDocument doc = getStyledDocument();
        for (int i = 0; i < doc.getLength(); ) {
            javax.swing.text.Element element = doc.getCharacterElement(i);
            int end = Math.min(doc.getLength(), element.getEndOffset());
            javax.swing.text.AttributeSet attrs = element.getAttributes();
            if (javax.swing.text.StyleConstants.getIcon(attrs) instanceof pdf_editor.rendering.InlineObject) {
                doc.setCharacterAttributes(i, end - i, new javax.swing.text.SimpleAttributeSet(attrs), false);   //
                // same attributes: views re-measure
            }
            i = Math.max(end, i + 1);
        }
        revalidate();
        repaint();
    }

    /** Insert a formula at the caret, replacing any selection. */
    public void insertFormula(String latex) {
        if (finished || latex == null || latex.isBlank()) {
            return;
        }
        replaceSelection("");
        int at = getCaretPosition();
        NoteTextDocumentFactory.insertFormula(this, at, latex);
        setCaretPosition(Math.min(getDocument().getLength(), at + 1));
    }

    private java.util.function.UnaryOperator<String> formulaPrompt = current -> InlineFormulaDialog.show(this, current);

    /** How a formula's new LaTeX is asked for (a preview dialog by default): "" removes it, null cancels. */
    public void setFormulaPrompt(java.util.function.UnaryOperator<String> prompt) {
        formulaPrompt = Objects.requireNonNull(prompt);
    }

    /** Double-click support: edit the formula or table drawn under {@code point} (editor coordinates), if any. */
    public boolean editFormulaAt(Point point) {
        int at = formulaUnder(point);
        if (at >= 0) {
            editFormula(at);
            return true;
        }
        int table = objectUnder(point, pdf_editor.rendering.TableBlock.class);
        return table >= 0 && editTable(table);
    }

    /** Ask for new LaTeX for the formula at {@code offset}; an empty answer removes it. */
    public void editFormula(int offset) {
        String current = NoteTextDocumentFactory.formulaAt(this, offset);
        if (current == null || finished) {
            return;
        }
        String changed = holdOpen(() -> formulaPrompt.apply(current));
        if (changed != null && !finished) {
            NoteTextDocumentFactory.replaceFormula(this, offset, changed);
            setCaretPosition(Math.min(getDocument().getLength(), offset + (changed.isBlank() ? 0 : 1)));
        }
    }

    // the formula character drawn under a point (its left or right half), or -1
    private int formulaUnder(Point point) {
        return objectUnder(point, pdf_editor.rendering.FormulaObject.class);
    }

    // the object character of a kind drawn under a point (its left or right half), or -1
    private int objectUnder(Point point, Class<?> kind) {
        int at = viewToModel2D(point);
        for (int candidate : new int[]{at, at - 1}) {
            if (candidate < 0 || candidate >= getDocument().getLength() || !kind.isInstance(
                    StyleConstants.getIcon(getStyledDocument().getCharacterElement(candidate).getAttributes()))) {
                continue;
            }
            try {
                java.awt.geom.Rectangle2D left = modelToView2D(candidate);
                java.awt.geom.Rectangle2D right = modelToView2D(candidate + 1);
                if (left != null && right != null && point.x >= left.getX() - 1 && point.x <= right.getX() + 1) {
                    return candidate;
                }
            } catch (javax.swing.text.BadLocationException ignored) { /* checked above */ }
        }
        return -1;
    }

    /**
     * After each edit: a just-typed closing '$' turns "$x^2$" into a formula, and the invisible final
     * newline takes the last character's font (so the last line keeps the height the page draws).
     */
    private final class FormulaFilter extends javax.swing.text.DocumentFilter {
        private boolean converting;

        @Override
        public void insertString(FilterBypass fb, int offset, String text, javax.swing.text.AttributeSet attrs)
                throws javax.swing.text.BadLocationException {
            fb.insertString(offset, text, attrs);
            after(fb, offset, text);
        }

        @Override
        public void replace(FilterBypass fb, int offset, int length, String text,
                            javax.swing.text.AttributeSet attrs) throws javax.swing.text.BadLocationException {
            fb.replace(offset, length, text, attrs);
            after(fb, offset, text);
        }

        @Override
        public void remove(FilterBypass fb, int offset, int length) throws javax.swing.text.BadLocationException {
            fb.remove(offset, length);
            NoteTextDocumentFactory.matchTrailingNewline(getStyledDocument());
            if (!converting && structureChanged()) {
                restructure();
            }
        }

        private void after(FilterBypass fb, int offset, String text) throws javax.swing.text.BadLocationException {
            if (converting) {
                return;   // our own follow-up edits
            }
            javax.swing.text.Document doc = fb.getDocument();
            converting = true;
            try {
                if ("$".equals(text)) {
                    String all = doc.getText(0, doc.getLength());
                    int display = DollarMath.displayOpening(all, offset);
                    int open = display >= 0 ? -1 : DollarMath.opening(all, offset);
                    if (display >= 0) {
                        String latex = all.substring(display + 2, offset - 1);
                        fb.remove(display, offset - display + 1);
                        StructureEditing.insertDisplay(InlineNoteEditor.this, display, latex,
                                pdf_editor.domain.Structure.DISPLAY);
                    } else if (open >= 0) {
                        String latex = doc.getText(open + 1, offset - open - 1);
                        fb.remove(open, offset - open + 1);
                        NoteTextDocumentFactory.insertFormula(InlineNoteEditor.this, open, latex);
                        setCaretPosition(Math.min(doc.getLength(), open + 1));
                    }
                } else if ("]".equals(text)) {
                    String all = doc.getText(0, doc.getLength());
                    int open = DollarMath.bracketOpening(all, offset);
                    if (open >= 0) {
                        String latex = all.substring(open + 2, offset - 1);
                        fb.remove(open, offset - open + 1);
                        StructureEditing.insertDisplay(InlineNoteEditor.this, open, latex,
                                pdf_editor.domain.Structure.DISPLAY);
                    }
                } else if (" ".equals(text) || "}".equals(text)) {
                    // "\section ", "\item ", "\begin{itemize}", "\begin{multicols}{3}", "\end " at a paragraph's
                    // start become structure
                    var command = StructureEditing.typedCommand(getStyledDocument(), offset, text.charAt(0));
                    pdf_editor.domain.Structure kind = command == null ? null : command.kind();
                    if (kind == pdf_editor.domain.Structure.CAPTION
                            && !insideFloat(StructureEditing.commandStart(getStyledDocument(), offset))) {
                        kind = null;   // only in a float
                    }
                    if (kind != null && (kind != pdf_editor.domain.Structure.END || openEnvironment() != null)) {
                        int start = StructureEditing.commandStart(getStyledDocument(), offset);
                        // in the style the command was typed in (not the heading the paragraph may follow)
                        var typed =
                                StructureEditing.resolved(getStyledDocument().getCharacterElement(start).getAttributes());
                        fb.remove(start, offset - start + 1);
                        typedStructure(kind, start, typed, command.argument());
                    }
                } else if ("\n".equals(text)) {
                    afterBreak = StructureEditing.afterNewline(InlineNoteEditor.this, offset, getFont().getSize());
                }
            } finally {
                converting = false;
            }
            NoteTextDocumentFactory.matchTrailingNewline(getStyledDocument());
            if (structureChanged()) {
                restructure();
            }
        }
    }

    // ---- structure: document, sections, environments, items, contents, display math ----

    private javax.swing.text.AttributeSet afterBreak;   // the typing style the last newline's follow-up chose
    private List<List<PdfDocument.NoteSpan>> pagesBefore = List.of();
    private List<List<PdfDocument.NoteSpan>> pagesAfter = List.of();
    private String structureOutline;

    /**
     * The pages around the edited text: it continues the numbering and the open environments of the pages
     * before it, and its table of contents lists the headings of all of them.
     */
    public void setSurroundings(List<List<PdfDocument.NoteSpan>> before, List<List<PdfDocument.NoteSpan>> after) {
        pagesBefore = List.copyOf(before);
        pagesAfter = List.copyOf(after);
        restructure();
    }

    private List<PdfDocument.NoteSpan> textBefore() {
        return pdf_editor.domain.NoteSpans.concat(pagesBefore);
    }

    /**
     * Put structure at the caret: a line, an environment's \begin, an item, \end, the contents; a table
     * (asked for with the table editor), a picture (asked for from the document's pictures), or a figure or
     * table float with its caption (a table float asks for its table, a figure for its picture).
     */
    public void insertStructure(pdf_editor.domain.Structure kind) {
        if (finished || kind.isMath()) {
            return;
        }
        if (kind == pdf_editor.domain.Structure.END && openEnvironment() == null) {
            return;
        }
        if (kind.isTable()) {
            Tabular table = holdOpen(() -> tablePrompt.apply(kind, Tabular.empty(2, 2)));
            if (table != null) {
                insertTable(kind, table);
            }
            return;
        }
        if (kind.isPicture()) {
            Picture picture = holdOpen(picturePrompt);
            if (picture != null) {
                insertPicture(picture);
            }
            return;
        }
        if (kind == pdf_editor.domain.Structure.TABLE) {
            Tabular table = holdOpen(() -> tablePrompt.apply(pdf_editor.domain.Structure.TABULAR, Tabular.empty(2, 2)));
            insertFloat(kind, table == null ? null : PdfDocument.NoteSpan.block(pdf_editor.domain.Structure.TABULAR,
                    table.toLatex(), typingSize(), typingFamily()));
            return;
        }
        if (kind == pdf_editor.domain.Structure.FIGURE) {
            Picture picture = holdOpen(picturePrompt);
            insertFloat(kind, picture == null ? null : PdfDocument.NoteSpan.block(pdf_editor.domain.Structure.GRAPHICS,
                    picture.encode(), typingSize(), typingFamily()));
            return;
        }
        replaceSelection("");
        int at = getCaretPosition();
        try {
            place(kind, at, StructureEditing.typingStyle(this, at));
        } catch (javax.swing.text.BadLocationException e) {
            throw new IllegalStateException(e);
        }
    }

    // ---- tables, pictures, floats ----

    private java.util.function.BiFunction<pdf_editor.domain.Structure, Tabular, Tabular> tablePrompt =
            (kind, table) -> TableEditorDialog.show(this, kind, table);
    private java.util.function.Supplier<Picture> picturePrompt = () -> null;

    /** How a table is edited (the table editor by default): returns the changed table, or null to cancel. */
    public void setTablePrompt(java.util.function.BiFunction<pdf_editor.domain.Structure, Tabular, Tabular> prompt) {
        tablePrompt = Objects.requireNonNull(prompt);
    }

    /** Where pictures come from (the document's pictures, offered by the page): one, or null for none. */
    public void setPicturePrompt(java.util.function.Supplier<Picture> prompt) {
        picturePrompt = Objects.requireNonNull(prompt);
    }

    private int typingSize() {
        return StyleConstants.getFontSize(StructureEditing.typingStyle(this, getCaretPosition()));
    }

    private String typingFamily() {
        return StyleConstants.getFontFamily(StructureEditing.typingStyle(this, getCaretPosition()));
    }

    /** A tabular or array at the caret, on a paragraph of its own. */
    public void insertTable(pdf_editor.domain.Structure kind, Tabular table) {
        if (finished || table == null) {
            return;
        }
        replaceSelection("");
        try {
            StructureEditing.insertBlock(this, getCaretPosition(), true,
                    (size, family) -> PdfDocument.NoteSpan.block(kind, table.toLatex(), size, family));
        } catch (javax.swing.text.BadLocationException e) {
            throw new IllegalStateException(e);
        }
    }

    /** A picture (\includegraphics) at the caret, on a paragraph of its own. */
    public void insertPicture(Picture picture) {
        if (finished || picture == null) {
            return;
        }
        replaceSelection("");
        try {
            StructureEditing.insertBlock(this, getCaretPosition(), true, (size, family) ->
                    PdfDocument.NoteSpan.block(pdf_editor.domain.Structure.GRAPHICS, picture.encode(), size, family));
        } catch (javax.swing.text.BadLocationException e) {
            throw new IllegalStateException(e);
        }
    }

    /** A figure or table float at the caret holding {@code content} (a picture or table span, or null), with its
     * caption. */
    public void insertFloat(pdf_editor.domain.Structure kind, PdfDocument.NoteSpan content) {
        if (finished) {
            return;
        }
        replaceSelection("");
        int at = getCaretPosition();
        try {
            StructureEditing.insertFloat(this, at, kind, content, StructureEditing.typingStyle(this, at));
        } catch (javax.swing.text.BadLocationException e) {
            throw new IllegalStateException(e);
        }
    }

    /** Edit the table at {@code offset} with the table prompt; a cancelled or unchanged table stays. */
    public boolean editTable(int offset) {
        if (finished || offset < 0 || offset >= getDocument().getLength()) {
            return false;
        }
        javax.swing.text.Element element = getStyledDocument().getCharacterElement(offset);
        if (!(StyleConstants.getIcon(element.getAttributes()) instanceof pdf_editor.rendering.TableBlock block)) {
            return false;
        }
        Tabular changed = holdOpen(() -> tablePrompt.apply(block.kind(), block.table()));
        if (changed == null || finished || changed.toLatex().equals(block.latex())) {
            return true;
        }
        SimpleAttributeSet attrs = new SimpleAttributeSet(element.getAttributes());
        StyleConstants.setIcon(attrs, pdf_editor.rendering.InlineObjects.of(PdfDocument.NoteSpan.block(block.kind(),
                changed.toLatex(), StyleConstants.getFontSize(attrs), StyleConstants.getFontFamily(attrs))));
        getStyledDocument().setCharacterAttributes(offset, 1, attrs, true);
        return true;
    }

    // what a typed command puts in; a table opens its cells for editing once this edit is over, a picture
    // is asked for then
    private void typedStructure(pdf_editor.domain.Structure kind, int at, javax.swing.text.AttributeSet typing,
                                String argument) throws javax.swing.text.BadLocationException {
        if (kind.isTable()) {
            Tabular table = Tabular.empty(2, 2);
            if (argument != null) {
                try {
                    Tabular spec = Tabular.parse(argument);
                    table = Tabular.empty(2, spec.columns().size());
                    for (int c = 0; c < spec.columns().size(); c++) {
                        table = table.withAlign(c, spec.columns().get(c));
                    }
                    table = new Tabular(table.columns(), spec.verticalRules(), table.rows(), table.horizontalRules());
                } catch (IllegalArgumentException unreadable) { /* the default table */ }
            }
            Tabular made = table;
            int caret = StructureEditing.insertBlock(this, at, true,
                    (size, family) -> PdfDocument.NoteSpan.block(kind, made.toLatex(), size, family));
            int object = caret - 2;   // the table, then its newline
            SwingUtilities.invokeLater(() -> editTable(object));
            return;
        }
        if (kind.isPicture()) {
            SwingUtilities.invokeLater(() -> {
                if (finished) {
                    return;
                }
                Picture picture = holdOpen(picturePrompt);
                if (picture == null || finished) {
                    return;
                }
                setCaretPosition(Math.min(at, getDocument().getLength()));
                insertPicture(picture);
            });
            return;
        }
        place(kind, at, typing, argument);
    }

    private boolean insideFloat(int offset) {
        List<PdfDocument.NoteSpan> upTo = new java.util.ArrayList<>(textBefore());
        upTo.addAll(pdf_editor.domain.NoteSpans.slice(NoteTextDocumentFactory.toSpans(this), 0, offset));
        return pdf_editor.domain.StructureNumbering.openEnvironments(upTo).stream().anyMatch(pdf_editor.domain.Structure::isFloat);
    }

    private void place(pdf_editor.domain.Structure kind, int at, javax.swing.text.AttributeSet typing)
            throws javax.swing.text.BadLocationException {
        place(kind, at, typing, null);
    }

    private void place(pdf_editor.domain.Structure kind, int at, javax.swing.text.AttributeSet typing, String argument)
            throws javax.swing.text.BadLocationException {
        if (kind.isParagraphScoped()) {
            StructureEditing.insertLine(this, at, kind, typing);
        } else if (kind.isEnvironment()) {
            StructureEditing.insertBegin(this, at, kind, argument, typing);
        } else if (kind.isItem()) {
            StructureEditing.insertItem(this, at, typing);
        } else if (kind.isEnd()) {
            StructureEditing.insertEnd(this, at, outsideStyle());
        } else if (kind.isContents()) {
            StructureEditing.insertContents(this, at, typing);
        }
    }

    /** Put a display formula (optionally numbered) at the caret, on a paragraph of its own. */
    public void insertDisplayFormula(String latex, boolean numbered) {
        insertDisplayFormula(latex, numbered ? pdf_editor.domain.Structure.EQUATION :
                pdf_editor.domain.Structure.DISPLAY);
    }

    /** Put a display formula of {@code kind} (\[ \], equation, align*, gather*) at the caret. */
    public void insertDisplayFormula(String latex, pdf_editor.domain.Structure kind) {
        if (finished || latex == null || latex.isBlank()) {
            return;
        }
        replaceSelection("");
        try {
            StructureEditing.insertDisplay(this, getCaretPosition(), latex, kind);
        } catch (javax.swing.text.BadLocationException e) {
            throw new IllegalStateException(e);
        }
    }

    /** The innermost environment open at the caret (what \end would close there), or null. */
    public pdf_editor.domain.Structure openEnvironment() {
        List<PdfDocument.NoteSpan> upTo = new java.util.ArrayList<>(textBefore());
        try {
            int caret = getCaretPosition();
            upTo.addAll(pdf_editor.domain.NoteSpans.slice(NoteTextDocumentFactory.toSpans(this), 0, caret));
        } catch (IllegalArgumentException outside) {
            return null;
        }
        List<pdf_editor.domain.Structure> open = pdf_editor.domain.StructureNumbering.openEnvironments(upTo);
        return open.isEmpty() ? null : open.get(0);
    }

    // the text style outside the innermost environment: as its \begin was typed, upright, in the text font
    private javax.swing.text.AttributeSet outsideStyle() {
        javax.swing.text.SimpleAttributeSet style = StructureEditing.typingStyle(this, getCaretPosition());
        if (pdf_editor.domain.Structure.VERBATIM == openEnvironment()) {
            StyleConstants.setFontFamily(style, getFont().getFamily());
        }
        return style;
    }

    // structure changed when its marks did (which, in what order) or the paragraphs (formats are per paragraph)
    private boolean structureChanged() {
        StringBuilder outline = new StringBuilder();
        try {
            String text = getDocument().getText(0, getDocument().getLength());
            for (int i = 0; i < text.length(); i++) {
                char c = text.charAt(i);
                if (c == '\n') {
                    outline.append('\n');
                } else if (c == PdfDocument.NoteSpan.FORMULA_CHAR.charAt(0)) {
                    Object icon = StyleConstants.getIcon(getStyledDocument().getCharacterElement(i).getAttributes());
                    outline.append(icon instanceof pdf_editor.rendering.StructureLabel l ? l.kind().name()
                            : icon == null ? "?" : icon.getClass().getSimpleName()).append(',');
                }
            }
        } catch (javax.swing.text.BadLocationException impossible) {
            return false;
        }
        boolean changed = !outline.toString().equals(structureOutline);
        structureOutline = outline.toString();
        return changed;
    }

    private void restructure() {
        if (finished) {
            return;
        }
        renumber();
        reformat();
    }

    // every label, item, \end and contents gets its current number or entries (they shift as structure changes)
    private void renumber() {
        List<PdfDocument.NoteSpan> spans = NoteTextDocumentFactory.toSpans(this);
        List<PdfDocument.NoteSpan> before = textBefore();
        List<PdfDocument.NoteSpan> numbered = pdf_editor.domain.StructureNumbering.number(before, spans);
        // the contents list every page's headings, numbered as the whole document numbers them
        List<List<PdfDocument.NoteSpan>> pages = new java.util.ArrayList<>(pagesBefore);
        pages.add(numbered);
        pages.addAll(pagesAfter);
        numbered = pdf_editor.domain.StructureNumbering.withContents(numbered,
                pdf_editor.domain.StructureNumbering.encode(
                pdf_editor.domain.StructureNumbering.contents(pdf_editor.domain.StructureNumbering.numberPages(pages))));
        if (numbered == spans || numbered.size() != spans.size()) {
            return;
        }
        javax.swing.text.StyledDocument doc = getStyledDocument();
        int offset = 0;
        for (int i = 0; i < spans.size(); i++) {
            PdfDocument.NoteSpan was = spans.get(i);
            PdfDocument.NoteSpan now = numbered.get(i);
            if (was.isObject() && !Objects.equals(was.number(), now.number())) {
                javax.swing.text.SimpleAttributeSet attrs =
                        new javax.swing.text.SimpleAttributeSet(doc.getCharacterElement(offset).getAttributes());
                StyleConstants.setIcon(attrs, pdf_editor.rendering.InlineObjects.of(now));
                doc.setCharacterAttributes(offset, 1, attrs, true);
            }
            offset += was.text().length();
        }
    }

    // each paragraph's indents and alignment, as the page layout sets them (see ParagraphFormats)
    private void reformat() {
        javax.swing.text.StyledDocument doc = getStyledDocument();
        List<pdf_editor.rendering.ParagraphFormats.Format> formats =
                pdf_editor.rendering.ParagraphFormats.of(textBefore(), NoteTextDocumentFactory.toSpans(this));
        javax.swing.text.Element root = doc.getDefaultRootElement();
        for (int i = 0; i < root.getElementCount() && i < formats.size(); i++) {
            javax.swing.text.Element paragraph = root.getElement(i);
            pdf_editor.rendering.ParagraphFormats.Format f = formats.get(i);
            javax.swing.text.AttributeSet has = paragraph.getAttributes();
            int align = switch (f.align()) {
                case CENTER -> StyleConstants.ALIGN_CENTER;
                case RIGHT -> StyleConstants.ALIGN_RIGHT;
                default -> StyleConstants.ALIGN_LEFT;
            };
            Object column = f.column() == null ? pdf_editor.rendering.ColumnLayout.FLOW : f.column();
            if (StyleConstants.getLeftIndent(has) == f.left() && StyleConstants.getRightIndent(has) == f.right()
                    && StyleConstants.getFirstLineIndent(has) == f.firstLine() && StyleConstants.getAlignment(has) == align
                    && column.equals(has.getAttribute(pdf_editor.rendering.ColumnLayout.KEY))) {
                continue;
            }
            javax.swing.text.SimpleAttributeSet set = new javax.swing.text.SimpleAttributeSet();
            set.addAttribute(pdf_editor.rendering.ColumnLayout.KEY, column);   // minipage and multicols columns
            StyleConstants.setLeftIndent(set, f.left());
            StyleConstants.setRightIndent(set, f.right());
            StyleConstants.setFirstLineIndent(set, f.firstLine());
            StyleConstants.setAlignment(set, align);
            doc.setParagraphAttributes(paragraph.getStartOffset(), 0, set, false);
        }
    }

    /** Allow the page to receive clicks on materials layered above the edited note. */
    public void setPassThroughHit(java.util.function.Predicate<Point> predicate) {
        passThroughHit = Objects.requireNonNull(predicate);
    }

    @Override
    public boolean contains(int x, int y) {
        return !passThroughHit.test(new Point(x, y)) && super.contains(x, y);
    }

    private void bindStyle(String key, Object style) {
        String name = "inline-" + key;
        getInputMap().put(KeyStroke.getKeyStroke(key), name);
        getActionMap().put(name, new AbstractAction() {
            @Override
            public void actionPerformed(java.awt.event.ActionEvent e) {
                toggleStyle(style);
            }
        });
    }

    public void toggleStyle(Object style) {
        NoteTextFormatting.toggle(this, style);
    }

    public void fontFamily(String family) {
        if (family == null || family.isBlank()) {
            throw new IllegalArgumentException("Font required");
        }
        SimpleAttributeSet attrs = new SimpleAttributeSet();
        StyleConstants.setFontFamily(attrs, family);
        format(attrs);
    }

    public void fontSize(int size) {
        if (size < 8 || size > 72) {
            throw new IllegalArgumentException("Font size out of range");
        }
        SimpleAttributeSet attrs = new SimpleAttributeSet();
        StyleConstants.setFontSize(attrs, size);   // the text is held at 100%
        format(attrs);
    }

    /*
     * Font and size apply to the selection. A heading's number (or a statement's label) goes with its
     * text: selecting the text after it takes it along. Labels and formulas are drawn objects, so they
     * are redrawn at the new font and size, as text would be.
     */
    private void format(javax.swing.text.AttributeSet attrs) {
        int start = getSelectionStart();
        int end = getSelectionEnd();
        int from = withLabel(start, end);
        if (from != start) {
            select(from, end);
        }
        NoteTextFormatting.apply(this, attrs);
        redrawObjects(from, end);
        if (from != start) {
            select(start, end);
        }
    }

    // the selection's start, moved back over the label that begins its paragraph when it starts right after it
    private int withLabel(int start, int end) {
        if (start >= end || start == 0) {
            return start;
        }
        int paragraph = getStyledDocument().getParagraphElement(start).getStartOffset();
        return paragraph == start - 1 && StyleConstants.getIcon(getStyledDocument().getCharacterElement(paragraph)
                .getAttributes()) instanceof pdf_editor.rendering.StructureLabel ? paragraph : start;
    }

    private void redrawObjects(int from, int to) {
        javax.swing.text.StyledDocument doc = getStyledDocument();
        for (int i = from; i < to; i++) {
            javax.swing.text.AttributeSet attrs = doc.getCharacterElement(i).getAttributes();
            if (!(StyleConstants.getIcon(attrs) instanceof pdf_editor.rendering.InlineObject object)) {
                continue;
            }
            SimpleAttributeSet changed = new SimpleAttributeSet(attrs);
            StyleConstants.setIcon(changed, pdf_editor.rendering.InlineObjects.of(object.span(
                    StyleConstants.getFontSize(attrs), StyleConstants.getFontFamily(attrs),
                    StyleConstants.isBold(attrs), StyleConstants.isItalic(attrs))));
            doc.setCharacterAttributes(i, 1, changed, true);
        }
    }

    public void finish() {
        if (finished) {
            return;
        }
        finished = true;
        commit.accept(NoteTextDocumentFactory.toSpans(this));
    }
}
