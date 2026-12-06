package pdf_editor.adapter;

import pdf_editor.domain.NoteSpans;
import pdf_editor.use_case.MaterialStore;
import pdf_editor.domain.PdfDocument;
import pdf_editor.domain.PdfMaterial;
import pdf_editor.use_case.AutoLayoutInteractor;
import pdf_editor.use_case.DocumentEditor;
import pdf_editor.use_case.PdfExportInteractor;
import pdf_editor.domain.PdfPreviewPage;

import java.io.IOException;
import java.nio.file.Path;
import java.util.List;
import java.util.Collection;
import java.util.Set;
import java.util.LinkedHashSet;
import java.util.Objects;

/** Interface adapter translating view events into application use-case commands. No Swing dependency. */
public final class PdfEditorController {
    private final MaterialStore library;
    private final DocumentEditor editor;
    private final AutoLayoutInteractor layout;
    private final PdfExportInteractor output;
    private int page;
    private final PdfSelectionModel selection = new PdfSelectionModel();

    private String selectedId() {
        return selection.primary();
    }

    public Set<String> selectedIds() {
        return selection.ids();
    }

    public boolean isSelected(String id) {
        return selection.ids().contains(id);
    }

    /** Select an item without discarding a previous multi-selection only when requested. */
    public void toggleSelection(String id) {
        if (editor.find(page, id) != null) {
            selection.toggle(id);
        }
    }

    public void setSelection(Collection<String> ids, boolean additive) {
        LinkedHashSet<String> valid = new LinkedHashSet<>();
        for (PdfDocument.Placement p : placements()) {
            if (ids.contains(p.id())) {
                valid.add(p.id());
            }
        }
        if (additive) {
            selection.add(valid);
        } else {
            selection.replace(valid);
        }
    }

    public void selectAll() {
        selection.replace(placements().stream().map(PdfDocument.Placement::id).toList());
    }

    public PdfDocument.Placement hitAt(float x, float y) {
        List<PdfDocument.Placement> items = placements();
        for (int i = items.size() - 1; i >= 0; i--) {
            PdfDocument.Placement p = items.get(i);
            if (x >= p.x() && x <= p.x() + p.width() && y >= p.y() && y <= p.y() + p.height()) {
                return p;
            }
        }
        return null;
    }

    public PdfEditorController(MaterialStore library, DocumentEditor editor,
                               AutoLayoutInteractor layout, PdfExportInteractor output, TextReflow reflow) {
        this.library = Objects.requireNonNull(library);
        this.editor = Objects.requireNonNull(editor);
        this.layout = Objects.requireNonNull(layout);
        this.output = Objects.requireNonNull(output);
        this.reflow = Objects.requireNonNull(reflow);
    }

    private final TextReflow reflow;

    public MaterialStore materials() {
        return library;
    }

    public int currentPage() {
        return page;
    }

    public void loadDocument(PdfDocument document, int targetPage) {
        editor.load(document);
        page = Math.max(0, Math.min(targetPage, editor.pageCount() - 1));
        selection.clear();
    }

    public boolean updateGraphView(String id, entity.graph.GraphDefinition definition) {
        return editor.updateGraphView(id, definition);
    }

    public int pageCount() {
        return editor.pageCount();
    }

    public List<PdfDocument.Placement> placements() {
        return editor.placements(page);
    }

    public List<PdfDocument.NoteSpan> body() {
        return editor.body(page);
    }

    public List<PdfDocument.NoteSpan> body(int targetPage) {
        return editor.body(targetPage);
    }

    public void updateFlowingBody(int firstPage, List<List<PdfDocument.NoteSpan>> pages) {
        editor.updateFlowingBody(firstPage, pages);
        refreshEarlierContents(firstPage);
    }

    public void updateFlowingBody(int firstPage, List<List<PdfDocument.NoteSpan>> pages,
                                  java.util.Map<String, pdf_editor.use_case.DocumentEditor.BodyAnchorMove> anchors) {
        editor.updateFlowingBody(firstPage, pages, anchors);
        refreshEarlierContents(firstPage);
    }

    /*
     * Repaginating from the edited page keeps a table of contents there up to date, but one on an earlier
     * page only learns of the change here: if its entries (headings, their pages) changed, lay the body out
     * again from the start, which fills them in.
     */
    private void refreshEarlierContents(int firstPage) {
        List<List<PdfDocument.NoteSpan>> pages = new java.util.ArrayList<>();
        boolean earlier = false;
        for (int p = 0; p < editor.pageCount(); p++) {
            pages.add(editor.body(p));
            if (p < firstPage) {
                for (PdfDocument.NoteSpan span : editor.body(p)) {
                    if (span.structure() == pdf_editor.domain.Structure.CONTENTS) {
                        earlier = true;
                    }
                }
            }
        }
        if (!earlier) {
            return;
        }
        String entries =
                pdf_editor.domain.StructureNumbering.encode(pdf_editor.domain.StructureNumbering.contents(pages));
        for (int p = 0; p < firstPage; p++) {
            for (PdfDocument.NoteSpan span : pages.get(p)) {
                if (span.structure() == pdf_editor.domain.Structure.CONTENTS && !entries.equals(span.number())) {
                    reflowBody();
                    return;
                }
            }
        }
    }

    public boolean imageLayout(PdfDocument.ImageLayer layer, PdfDocument.AnchorMode mode,
                               java.util.Map<String, Integer> anchorOffsets) {
        return editor.layoutSelectedImages(page, selection.ids(), layer, mode, anchorOffsets);
    }

    /** Set an actual image layout and repaginate the body in the same Undo step. */
    public boolean imageLayoutAndReflow(PdfDocument.ImageLayer layer) {
        PdfDocument draft = editor.snapshot();
        boolean changed = false;
        for (PdfDocument.Placement placement : draft.placements(page)) {
            if (!placement.isNote() && selection.ids().contains(placement.id()) &&
                    (placement.imageLayer() != layer ||
                            placement.anchorMode() != PdfDocument.AnchorMode.FIXED_ON_PAGE)) {
                draft.replace(page, placement.withLayout(layer, PdfDocument.AnchorMode.FIXED_ON_PAGE, -1));
                changed = true;
            }
        }
        if (!changed) {
            return false;
        }
        var body = new java.util.ArrayList<java.util.List<PdfDocument.NoteSpan>>();
        for (int i = 0; i < draft.pageCount(); i++) {
            body.add(draft.body(i));
        }
        var flow = reflow.paginate(NoteSpans.concat(body), draft);
        return editor.imageLayoutAndReflow(page, selection.ids(), layer, flow);
    }

    /** Reflow after an existing move/resize snapshot; do not create an extra Undo step. */
    /**
     * Re-flow the page text across pages, e.g. after formulas changed size because the TeX engine's
     * version replaced the preview. Not an undo step: the text itself is unchanged.
     */
    public boolean reflowBody() {
        PdfDocument draft = editor.snapshot();
        var parts = new java.util.ArrayList<java.util.List<PdfDocument.NoteSpan>>();
        for (int i = 0; i < draft.pageCount(); i++) {
            parts.add(draft.body(i));
        }
        if (NoteSpans.plainText(NoteSpans.concat(parts)).isEmpty()) {
            return false;
        }
        return editor.repaginateAfterImageMove(reflow.paginate(NoteSpans.concat(parts), draft));
    }

    public boolean reflowAfterImageMove() {
        PdfDocument draft = editor.snapshot();
        boolean wrapping = draft.pages().stream().flatMap(java.util.List::stream)
                .anyMatch(item -> !item.isNote() && item.imageLayer() == PdfDocument.ImageLayer.WRAP_TEXT);
        if (!wrapping) {
            return false;
        }
        var parts = new java.util.ArrayList<java.util.List<PdfDocument.NoteSpan>>();
        for (int i = 0; i < draft.pageCount(); i++) {
            parts.add(draft.body(i));
        }
        var flow = reflow.paginate(NoteSpans.concat(parts), draft);
        return editor.repaginateAfterImageMove(flow);
    }

    public PdfDocument.Placement selected() {
        return editor.find(page, selectedId());
    }

    public void select(String id) {
        selection.select(editor.find(page, id) == null ? null : id);
    }

    public void clearSelection() {
        selection.clear();
    }

    public void selectAt(float x, float y) {
        PdfDocument.Placement hit = hitAt(x, y);
        selection.select(hit == null ? null : hit.id());
    }

    public void switchPage(int target) {
        if (target < 0 || target >= pageCount()) {
            return;
        }
        page = target;
        selection.clear();
    }

    public void addPage() {
        switchPage(editor.addPage());
    }

    public boolean deletePage() {
        if (pageCount() <= 1) {
            return false;
        }
        editor.removePage(page);
        switchPage(Math.min(page, pageCount() - 1));
        return true;
    }

    public PdfDocument.Placement place(PdfMaterial material, float x, float y, float width, float height) {
        PdfDocument.Placement placed = editor.place(page, material, x, y, width, height);
        select(placed.id());
        return placed;
    }

    /** Update the high-resolution visual of a live graph without changing its editable definition. */
    public boolean updateGraphSnapshot(String placementId, byte[] png, int width, int height) {
        return editor.updateGraphSnapshot(placementId, png, width, height);
    }

    public PdfDocument.Placement addNote() {
        return addNoteAt(75, 95);
    }

    public PdfDocument.Placement addNoteAt(float x, float y) {
        PdfDocument.Placement placed = editor.addNote(page, "", x, y);
        select(placed.id());
        return placed;
    }

    public void updateRichNote(List<PdfDocument.NoteSpan> spans) {
        if (selected() != null && selected().isNote()) {
            editor.updateRichNote(page, selectedId(), spans);
        }
    }

    /** Formatting is an application command, never state directly mutated by the view. */
    public boolean toggleSelectedNoteStyle(pdf_editor.use_case.NoteFormatting.Style style) {
        PdfDocument.Placement note = selected();
        if (note == null || !note.isNote()) {
            return false;
        }
        editor.updateRichNote(page, selectedId(), pdf_editor.use_case.NoteFormatting.toggle(
                note.noteSpans(), note.noteText(), note.noteSize(), style));
        return true;
    }

    public boolean resizeSelectedNote(int fontSize) {
        PdfDocument.Placement note = selected();
        if (note == null || !note.isNote()) {
            return false;
        }
        editor.updateRichNote(page, selectedId(), pdf_editor.use_case.NoteFormatting.resize(
                note.noteSpans(), note.noteText(), note.noteSize(), fontSize));
        return true;
    }

    public boolean changeSelectedNoteFont(String family) {
        PdfDocument.Placement note = selected();
        if (note == null || !note.isNote()) {
            return false;
        }
        editor.updateRichNote(page, selectedId(), pdf_editor.use_case.NoteFormatting.family(
                note.noteSpans(), note.noteText(), note.noteSize(), family));
        return true;
    }

    /** Delete the entire selection in one Undo step (including a box/lasso selection). */
    public boolean deleteSelected() {
        int changed = editor.deleteMany(page, selection.ids());
        if (changed > 0) {
            selection.clear();
        }
        return changed > 0;
    }

    public boolean editSelectedFormula(String formula, String result) {
        PdfDocument.Placement item = selected();
        if (item == null || item.isNote() || item.material().isGraph()) {
            return false;
        }
        editor.editFormula(page, selectedId(), formula, result);
        return true;
    }

    /** Preserve Library source identity; all PDF copies revise together as one Undo operation. */
    public int reviseSelectedFormula(String formula, String result) {
        PdfDocument.Placement current = selected();
        if (current == null || current.isNote() || current.material().isGraph()) {
            return 0;
        }
        return editor.reviseFormulaMaterials(current.material().id(), formula, result);
    }

    /** Updating a Library entry refreshes all placements that originated from it. */
    public int refreshMaterial(String materialId, String formula, String result) {
        return editor.reviseFormulaMaterials(materialId, formula, result);
    }

    /** Apply one precise-eraser gesture to PDF ink, without affecting other PDF objects. */
    public void replaceInkImages(java.util.Map<String, java.awt.image.BufferedImage> images) {
        if (images.isEmpty()) {
            return;
        }
        java.util.Map<String, pdf_editor.domain.PdfMaterial> materials = new java.util.LinkedHashMap<>();
        images.forEach((id, image) -> materials.put(id, MaterialStore.region("PDF ink stroke",
                PngImages.encode(image))));
        editor.replaceInkMaterials(page, materials);
    }

    public void arrange(int direction) {
        if (selected() != null) {
            editor.arrange(page, selectedId(), direction);
        }
    }

    public boolean splitSelected() {
        if (selected() == null) {
            return false;
        }
        PdfDocument.Placement[] split = editor.splitCalculation(page, selectedId());
        if (split == null) {
            return false;
        }
        selection.select(split[0].id());
        return true;
    }

    public void beginGroupTransform(java.util.Set<String> ids) {
        editor.beginGroupTransform(page, ids);
    }

    public void transformGroup(java.util.Map<String, PdfDocument.Placement> originals, float dx, float dy) {
        editor.transformGroup(page, originals, dx, dy);
    }

    public void beginTransform() {
        if (selected() != null) {
            editor.beginTransform(page, selectedId());
        }
    }

    public void transform(float x, float y, float width, float height) {
        if (selected() != null) {
            editor.transform(page, selectedId(), x, y, width, height);
        }
    }

    public boolean moveSelectedToPage(int target) {
        if (selection.ids().isEmpty() || target == page) {
            return false;
        }
        final List<String> ids = placements().stream().map(PdfDocument.Placement::id)
                .filter(selection.ids()::contains).toList();
        final int from = page;
        final int[] destination = {target};
        editor.transaction(() -> {
            if (destination[0] == -1) {
                destination[0] = editor.addPage();
            }
            for (String id : ids) {
                editor.moveToPage(from, destination[0], id);
            }
        });
        switchPage(destination[0]);
        selection.replace(ids);
        return true;
    }

    /** Image positions are currently page-fixed; front/behind changes only the text stacking. */
    public boolean layoutSelectedMaterials(boolean inFrontOfText) {
        return editor.layoutMaterialsRelativeToText(page, selection.ids(), inFrontOfText);
    }

    public int autoLayout() {
        if (library.items().isEmpty()) {
            return 0;
        }
        int count = library.items().size();
        switchPage(layout.importMaterials(page, library.items()));
        return count;
    }

    public boolean undo() {
        if (!editor.undo()) {
            return false;
        }
        switchPage(Math.min(page, pageCount() - 1));
        return true;
    }

    public boolean redo() {
        if (!editor.redo()) {
            return false;
        }
        switchPage(Math.min(page, pageCount() - 1));
        return true;
    }

    public List<PdfPreviewPage> preview() throws IOException {
        return output.preview(editor.snapshot());
    }

    public void export(Path destination) throws IOException {
        output.export(editor.snapshot(), destination);
    }

    public PdfDocument documentSnapshot() {
        return editor.snapshot();
    }
}
