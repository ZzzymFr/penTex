package history.adapter;

import history.domain.HistoryEntry;
import history.use_case.HistoryInteractor;
import interface_adapter.history.HistoryItem;
import interface_adapter.history.HistoryViewModel;
import interface_adapter.UiThread;

import java.io.IOException;
import java.util.List;
import java.util.Objects;

/** Maps history domain records into view data without putting filesystem code in Swing. */
public final class HistoryBoardPresenter {
    private final HistoryInteractor history;
    private final HistoryViewModel model;

    /** @param ui the thread the view model is updated on */
    public HistoryBoardPresenter(HistoryInteractor history, HistoryViewModel model, UiThread ui) {
        this.history = Objects.requireNonNull(history);
        this.model = Objects.requireNonNull(model);
        Objects.requireNonNull(ui, "ui");
        history.onChange(() -> ui.later(this::refresh));
    }

    public void refresh() {
        try {
            // Formula-only entries are produced after an explicit Graph/Calculate action.
            // They have no numerical answer but must be visible and reusable.
            List<HistoryItem> items = history.list().stream()
                    .filter(entry -> (entry.kind() == HistoryEntry.Kind.FORMULA && meaningfulFormula(entry.formula()))
                            || entry.kind() == HistoryEntry.Kind.CALCULATION
                            || entry.kind() == HistoryEntry.Kind.GRAPH || entry.kind() == HistoryEntry.Kind.INK)
                    .map(HistoryItem::new).toList();
            model.setItems(items);
        } catch (IOException e) {
            System.err.println("Math Lab history load failed: " + e.getMessage());
            model.setItems(List.of());
        }
    }

    /** A bare punctuation recognition from legacy versions is not a saved mathematical expression. */
    static boolean meaningfulFormula(String latex) {
        return latex != null && latex.codePoints().anyMatch(Character::isLetterOrDigit);
    }

    /** A single persistent clear command; report failures to the view for feedback. */
    public boolean clearAll() {
        try {
            history.clearAll();
            return true;
        } catch (IOException e) {
            System.err.println("Math Lab history clear failed: " + e.getMessage());
            return false;
        }
    }

    public boolean undoDelete() {
        try {
            return history.undoDelete();
        } catch (IOException e) {
            System.err.println("Math Lab history restore failed: " + e.getMessage());
            return false;
        }
    }

    public boolean delete(String id) {
        try {
            return history.delete(id);
        } catch (IOException e) {
            System.err.println("Math Lab history delete failed: " + e.getMessage());
            return false;
        }
    }
}
