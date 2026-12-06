package pdf_editor.view;

import pdf_editor.rendering.InlineFormula;
import view.glass.GlassDialogs;

import javax.swing.BorderFactory;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JTextField;
import javax.swing.SwingConstants;
import javax.swing.SwingUtilities;
import javax.swing.event.DocumentEvent;
import javax.swing.event.DocumentListener;
import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.Component;
import java.awt.Dimension;
import java.awt.Font;

/** Edit one inline formula's LaTeX with a live preview. Returns the new LaTeX, "" to remove it, or null to cancel. */
final class InlineFormulaDialog {
    private InlineFormulaDialog() {
    }

    static String show(Component parent, String latex) {
        JTextField field = new JTextField(latex == null ? "" : latex, 34);
        field.setFont(new Font(Font.MONOSPACED, Font.PLAIN, 15));
        JLabel preview = new JLabel(" ", SwingConstants.CENTER);
        preview.setPreferredSize(new Dimension(440, 90));
        preview.setOpaque(true);
        preview.setBackground(Color.WHITE);
        preview.setBorder(BorderFactory.createLineBorder(new Color(0, 0, 0, 30)));
        JLabel hint = new JLabel("Leave empty to remove the formula.");
        hint.setFont(hint.getFont().deriveFont(12f));
        hint.setForeground(new Color(71, 85, 105));
        Runnable render = () -> {
            String text = field.getText().strip();
            InlineFormula formula = text.isEmpty() ? null : InlineFormula.of(text, 30);
            preview.setIcon(formula);
            preview.setText(text.isEmpty() ? "(removed)" : null);
            hint.setText(formula != null && !formula.typeset() ? "This LaTeX can't be typeset yet (shown in red)."
                    : "Leave empty to remove the formula.");
        };
        field.getDocument().addDocumentListener(new DocumentListener() {
            @Override
            public void insertUpdate(DocumentEvent e) {
                render.run();
            }

            @Override
            public void removeUpdate(DocumentEvent e) {
                render.run();
            }

            @Override
            public void changedUpdate(DocumentEvent e) {
            }
        });
        render.run();
        JPanel content = new JPanel(new BorderLayout(0, 8));
        content.setOpaque(false);
        content.add(field, BorderLayout.NORTH);
        content.add(preview, BorderLayout.CENTER);
        content.add(hint, BorderLayout.SOUTH);
        SwingUtilities.invokeLater(() -> {
            field.requestFocusInWindow();
            field.selectAll();
        });
        boolean ok = GlassDialogs.choose(parent, "Edit formula", content, "OK",
                accept -> field.addActionListener(e -> accept.run()));
        return ok ? field.getText().strip() : null;
    }
}
