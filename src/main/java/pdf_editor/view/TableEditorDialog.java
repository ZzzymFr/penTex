package pdf_editor.view;

import pdf_editor.domain.PdfDocument;
import pdf_editor.domain.Structure;
import pdf_editor.domain.Tabular;
import pdf_editor.rendering.InlineObjects;
import view.glass.GlassDialogs;

import javax.swing.BorderFactory;
import javax.swing.JButton;
import javax.swing.JComboBox;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.JTable;
import javax.swing.ListSelectionModel;
import javax.swing.SwingConstants;
import javax.swing.SwingUtilities;
import javax.swing.table.AbstractTableModel;
import javax.swing.table.DefaultTableCellRenderer;
import javax.swing.table.TableColumn;
import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.Component;
import java.awt.Dimension;
import java.awt.FlowLayout;
import java.awt.Font;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;

/**
 * The table editor: a grid of the table's cells to type in (Tab moves on), rows and columns to add or
 * remove, each column's alignment (click its heading: left, centre, right), the rules, and a preview drawn
 * as the page draws the table. Cells are LaTeX: {@code $x^2$} in a tabular, plain math in an array.
 * Returns the edited table, or null when cancelled.
 */
final class TableEditorDialog {
    private TableEditorDialog() {
    }

    static Tabular show(Component parent, Structure kind, Tabular initial) {
        Editor editor = new Editor(kind, initial);
        SwingUtilities.invokeLater(editor::focusFirstCell);
        String title = kind == Structure.ARRAY ? "Edit array" : "Edit table";
        boolean ok = GlassDialogs.choose(parent, title, editor.content, "OK");
        return ok ? editor.result() : null;
    }

    /** The editor's state and components; separate from the dialog so it can be driven without one. */
    static final class Editor {
        final Structure kind;
        final JPanel content = new JPanel(new BorderLayout(0, 8));
        final JTable grid;
        final JComboBox<String> lines = new JComboBox<>(new String[]{"No rules", "Header rules", "Grid", "Custom"});
        private final JLabel preview = new JLabel(" ", SwingConstants.CENTER);
        private final Model model = new Model();
        private Tabular table;

        Editor(Structure kind, Tabular initial) {
            this.kind = kind;
            this.table = initial;
            grid = new JTable(model);
            grid.setRowHeight(26);
            grid.setFont(new Font(Font.MONOSPACED, Font.PLAIN, 14));
            grid.setCellSelectionEnabled(true);
            grid.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
            grid.putClientProperty("terminateEditOnFocusLost", Boolean.TRUE);
            grid.setSurrendersFocusOnKeystroke(true);
            grid.getTableHeader().setReorderingAllowed(false);
            grid.getTableHeader().setToolTipText("Click a heading to align its column left, centred or right");
            grid.getTableHeader().addMouseListener(new MouseAdapter() {
                @Override
                public void mouseClicked(MouseEvent e) {
                    int column = grid.columnAtPoint(e.getPoint());
                    if (column >= 0) {
                        cycleAlign(column);
                    }
                }
            });
            JScrollPane scroll = new JScrollPane(grid);
            scroll.setPreferredSize(new Dimension(520, 190));

            JPanel tools = new JPanel(new FlowLayout(FlowLayout.LEFT, 6, 0));
            tools.setOpaque(false);
            tools.add(button("+ Row", this::addRow));
            tools.add(button("− Row", this::removeRow));
            tools.add(button("+ Column", this::addColumn));
            tools.add(button("− Column", this::removeColumn));
            tools.add(new JLabel("  Rules:"));
            tools.add(lines);
            lines.addActionListener(e -> {
                int i = lines.getSelectedIndex();
                if (i >= 0 && i < Tabular.Lines.values().length && table.lines() != Tabular.Lines.values()[i]) {
                    change(table.withLines(Tabular.Lines.values()[i]));
                }
            });

            preview.setOpaque(true);
            preview.setBackground(Color.WHITE);
            preview.setBorder(BorderFactory.createLineBorder(new Color(0, 0, 0, 30)));
            preview.setPreferredSize(new Dimension(520, 120));
            JLabel hint = new JLabel(kind == Structure.ARRAY ? "Cells are math (LaTeX). Click a heading to align its column."
                    : "Cells are text; $x^2$ is math. Click a heading to align its column.");
            hint.setFont(hint.getFont().deriveFont(12f));
            hint.setForeground(new Color(71, 85, 105));

            JPanel south = new JPanel(new BorderLayout(0, 6));
            south.setOpaque(false);
            south.add(preview, BorderLayout.CENTER);
            south.add(hint, BorderLayout.SOUTH);
            content.setOpaque(false);
            content.add(tools, BorderLayout.NORTH);
            content.add(scroll, BorderLayout.CENTER);
            content.add(south, BorderLayout.SOUTH);
            refresh(true);
        }

        private static JButton button(String text, Runnable action) {
            JButton b = new JButton(text);
            b.addActionListener(e -> action.run());
            return b;
        }

        void focusFirstCell() {
            grid.requestFocusInWindow();
            grid.changeSelection(0, 0, false, false);
        }

        /** The table as edited so far (a cell being typed in counts). */
        Tabular result() {
            if (grid.isEditing() && grid.getCellEditor() != null) {
                grid.getCellEditor().stopCellEditing();
            }
            return table;
        }

        void setCell(int row, int column, String text) {
            change(table.withCell(row, column, cell(text)));
        }

        void cycleAlign(int column) {
            Tabular.Align[] all = Tabular.Align.values();
            change(table.withAlign(column, all[(table.columns().get(column).ordinal() + 1) % all.length]));
        }

        void addRow() {
            change(table.withRowAt(selectedRow() + 1));
        }

        void removeRow() {
            change(table.withoutRow(Math.max(0, selectedRow())));
        }

        void addColumn() {
            change(table.withColumnAt(selectedColumn() + 1));
        }

        void removeColumn() {
            change(table.withoutColumn(Math.max(0, selectedColumn())));
        }

        private int selectedRow() {
            return grid.getSelectedRow() >= 0 ? grid.getSelectedRow() : table.rows().size() - 1;
        }

        private int selectedColumn() {
            return grid.getSelectedColumn() >= 0 ? grid.getSelectedColumn() : table.columns().size() - 1;
        }

        private void change(Tabular next) {
            if (grid.isEditing() && grid.getCellEditor() != null) {
                grid.getCellEditor().cancelCellEditing();
            }
            boolean shape = next.rows().size() != table.rows().size() || next.columns().size() != table.columns().size()
                    || !next.columns().equals(table.columns());
            table = next;
            refresh(shape);
        }

        private void refresh(boolean shape) {
            if (shape) {
                model.fireTableStructureChanged();
                for (int c = 0; c < table.columns().size(); c++) {
                    TableColumn column = grid.getColumnModel().getColumn(c);
                    DefaultTableCellRenderer renderer = new DefaultTableCellRenderer();
                    renderer.setHorizontalAlignment(switch (table.columns().get(c)) {
                        case CENTER -> SwingConstants.CENTER;
                        case RIGHT -> SwingConstants.RIGHT;
                        default -> SwingConstants.LEFT;
                    });
                    column.setCellRenderer(renderer);
                }
            } else {
                model.fireTableDataChanged();
            }
            Tabular.Lines preset = table.lines();
            lines.setSelectedIndex(preset == null ? 3 : preset.ordinal());
            showPreview();
        }

        private void showPreview() {
            preview.setIcon(InlineObjects.of(PdfDocument.NoteSpan.block(kind, table.toLatex(), 16, "Times New Roman")));
        }

        // a cell's text kept inside its cell: a bare & or \\ would end it, a newline has no place in it
        private String cell(String text) {
            String s = text.replace('\n', ' ').replace("\\\\", " ");
            StringBuilder out = new StringBuilder();
            for (int i = 0; i < s.length(); i++) {
                char c = s.charAt(i);
                if (c == '\\' && i + 1 < s.length()) {
                    out.append(c).append(s.charAt(++i));
                    continue;
                }
                if (c == '&') {
                    out.append('\\');
                }
                out.append(c);
            }
            return out.toString();
        }

        private final class Model extends AbstractTableModel {
            @Override
            public int getRowCount() {
                return table.rows().size();
            }

            @Override
            public int getColumnCount() {
                return table.columns().size();
            }

            @Override
            public String getColumnName(int column) {
                String align = switch (table.columns().get(column)) {
                    case CENTER -> "centre";
                    case RIGHT -> "right";
                    default -> "left";
                };
                return (column + 1) + " · " + align;
            }

            @Override
            public Object getValueAt(int row, int column) {
                return table.cell(row, column);
            }

            @Override
            public boolean isCellEditable(int row, int column) {
                return true;
            }

            @Override
            public void setValueAt(Object value, int row, int column) {
                String text = value == null ? "" : value.toString();
                if (cell(text).equals(table.cell(row, column))) {
                    return;
                }
                table = table.withCell(row, column, cell(text));   // the grid is mid-edit: only the preview changes
                showPreview();
            }
        }
    }
}
