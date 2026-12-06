package pdf_editor.view;

import pdf_editor.adapter.PngImages;
import pdf_editor.domain.PdfDocument;
import pdf_editor.domain.PdfMaterial;
import pdf_editor.domain.Picture;
import pdf_editor.rendering.MaterialRenderer;
import view.glass.GlassDialogs;

import javax.swing.DefaultListCellRenderer;
import javax.swing.ImageIcon;
import javax.swing.JLabel;
import javax.swing.JList;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.ListSelectionModel;
import java.awt.BorderLayout;
import java.awt.Component;
import java.awt.Dimension;
import java.awt.Image;
import java.awt.image.BufferedImage;
import java.util.ArrayList;
import java.util.List;

/**
 * The pictures a figure (or {@code \includegraphics}) can hold: the document's own — graphs, handwriting,
 * formula boxes placed on its pages — each as a PNG at the size it has on its page. Choosing one copies
 * it into the text; the original stays where it is.
 */
final class DocumentPictures {
    private DocumentPictures() {
    }

    /** One picture of the document, where it is, and how it is listed. */
    record Choice(String label, PdfMaterial material, float width, float height) {
        /** The picture as the text keeps it: graph PNGs as they are, anything else drawn at twice its size. */
        Picture picture() {
            byte[] png = material.isGraph() && material.imagePng() != null ? material.imagePng()
                    : PngImages.encode(MaterialRenderer.render(material, Math.round(width * 2),
                    Math.round(height * 2))).png();
            return new Picture(png, width, height);
        }
    }

    /** Every material placed on the document's pages, page by page. */
    static List<Choice> of(PdfDocument document) {
        List<Choice> choices = new ArrayList<>();
        for (int page = 0; page < document.pageCount(); page++) {
            for (PdfDocument.Placement p : document.placements(page)) {
                if (p.isNote()) {
                    continue;
                }
                String title = p.material().title().isBlank() ? (p.material().isGraph() ? "Picture" : "Formula")
                        : p.material().title();
                choices.add(new Choice(title + "  (page " + (page + 1) + ")", p.material(), p.width(), p.height()));
            }
        }
        return choices;
    }

    /** Ask which of the document's pictures to use; null when there are none or none was chosen. */
    static Picture choose(Component parent, PdfDocument document) {
        List<Choice> choices = of(document);
        if (choices.isEmpty()) {
            GlassDialogs.info(parent, "There are no pictures in this document yet. Place a graph, handwriting or a "
                    + "formula on a page first; a figure can then hold a copy of it.");
            return null;
        }
        JList<Choice> list = new JList<>(choices.toArray(Choice[]::new));
        list.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
        list.setSelectedIndex(0);
        list.setCellRenderer(new DefaultListCellRenderer() {
            @Override
            public Component getListCellRendererComponent(JList<?> l, Object value, int index, boolean selected,
                                                          boolean focus) {
                JLabel label = (JLabel) super.getListCellRendererComponent(l, value, index, selected, focus);
                Choice c = (Choice) value;
                label.setText(c.label());
                label.setIcon(new ImageIcon(thumbnail(c)));
                label.setIconTextGap(12);
                return label;
            }
        });
        JScrollPane scroll = new JScrollPane(list);
        scroll.setPreferredSize(new Dimension(420, 260));
        JPanel content = new JPanel(new BorderLayout(0, 8));
        content.setOpaque(false);
        content.add(new JLabel("A copy of the chosen picture goes into the text."), BorderLayout.NORTH);
        content.add(scroll, BorderLayout.CENTER);
        boolean ok = GlassDialogs.choose(parent, "Choose a picture", content, "Insert");
        Choice chosen = list.getSelectedValue();
        return ok && chosen != null ? chosen.picture() : null;
    }

    private static Image thumbnail(Choice c) {
        float scale = Math.min(64 / Math.max(1f, c.width()), 48 / Math.max(1f, c.height()));
        int w = Math.max(8, Math.round(c.width() * scale));
        int h = Math.max(8, Math.round(c.height() * scale));
        BufferedImage image = MaterialRenderer.render(c.material(), w * 2, h * 2);
        return image.getScaledInstance(w, h, Image.SCALE_SMOOTH);
    }
}
