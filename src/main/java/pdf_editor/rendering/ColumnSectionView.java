package pdf_editor.rendering;

import javax.swing.SizeRequirements;
import javax.swing.text.BoxView;
import javax.swing.text.Element;
import javax.swing.text.View;
import java.awt.Rectangle;
import java.util.ArrayList;
import java.util.List;

/**
 * The text's paragraphs, one below the other as Swing stacks them, except the paragraphs of a minipage or
 * multicols: those are set in their column widths and placed side by side by {@link ColumnLayout}, from
 * the heights Swing measures them at, just as {@link PdfWrapTextLayout} places them on the page. A
 * paragraph's place comes from its {@link ColumnLayout#KEY} attribute (set from {@link ParagraphFormats}).
 * Text without column layouts is laid out exactly as by Swing's own section view.
 */
final class ColumnSectionView extends BoxView {
    private int text;               // the width the paragraphs share
    private int[] x = new int[0];   // each paragraph's left edge, once placed in columns

    ColumnSectionView(Element element) {
        super(element, View.Y_AXIS);
    }

    // a paragraph's column layout, or null; never for the empty paragraph after the text's final newline
    private ColumnLayout.Column column(int index) {
        View child = getView(index);
        Element element = child.getElement();
        if (index == getViewCount() - 1 && element.getStartOffset() >= element.getDocument().getLength()) {
            return null;
        }
        Object value = element.getAttributes().getAttribute(ColumnLayout.KEY);
        return value instanceof ColumnLayout.Column c && !c.isFlow() ? c : null;
    }

    private boolean hasColumns() {
        for (int i = 0; i < getViewCount(); i++) {
            if (column(i) != null) {
                return true;
            }
        }
        return false;
    }

    // runs of paragraphs in one column layout: {first, end}
    private List<int[]> groups() {
        List<int[]> groups = new ArrayList<>();
        int n = getViewCount();
        for (int i = 0; i < n; ) {
            ColumnLayout.Column c = column(i);
            if (c == null) {
                i++;
                continue;
            }
            int j = i + 1;
            while (j < n && column(j) != null && column(j).group() == c.group()) {
                j++;
            }
            groups.add(new int[]{i, j});
            i = j;
        }
        return groups;
    }

    private List<ColumnLayout.Column> columns(int[] group) {
        List<ColumnLayout.Column> list = new ArrayList<>();
        for (int i = group[0]; i < group[1]; i++) {
            list.add(column(i));
        }
        return list;
    }

    @Override
    protected void layoutMinorAxis(int targetSpan, int axis, int[] offsets, int[] spans) {
        super.layoutMinorAxis(targetSpan, axis, offsets, spans);
        text = targetSpan;
        for (int[] group : groups()) {   // each paragraph of a column layout is set in its column's width
            int[] widths = ColumnLayout.widths(targetSpan, columns(group));
            for (int i = group[0]; i < group[1]; i++) {
                spans[i] = widths[i - group[0]];
                offsets[i] = 0;
            }
        }
    }

    @Override
    protected void layoutMajorAxis(int targetSpan, int axis, int[] offsets, int[] spans) {
        super.layoutMajorAxis(targetSpan, axis, offsets, spans);
        int n = getViewCount();
        x = new int[n];
        if (!hasColumns()) {
            return;
        }
        int y = 0;
        int i = 0;
        for (int[] group : groups()) {
            for (; i < group[0]; i++) {
                offsets[i] = y;
                y += spans[i];
            }
            int[] heights = new int[group[1] - group[0]];
            for (int k = group[0]; k < group[1]; k++) {
                heights[k - group[0]] = spans[k] = (int) getView(k).getPreferredSpan(axis);
            }
            ColumnLayout.Placed placed = ColumnLayout.place(text, columns(group), heights);
            for (int k = group[0]; k < group[1]; k++) {
                offsets[k] = y + placed.y()[k - group[0]];
                x[k] = placed.x()[k - group[0]];
            }
            y += placed.height();
            i = group[1];
        }
        for (; i < n; i++) {
            offsets[i] = y;
            y += spans[i];
        }
    }

    @Override
    protected SizeRequirements calculateMajorAxisRequirements(int axis, SizeRequirements r) {
        r = super.calculateMajorAxisRequirements(axis, r);
        if (!hasColumns()) {
            return r;
        }
        int n = getViewCount();
        int total = 0;
        int i = 0;
        for (int[] group : groups()) {
            for (; i < group[0]; i++) {
                total += (int) getView(i).getPreferredSpan(axis);
            }
            int[] heights = new int[group[1] - group[0]];
            for (int k = group[0]; k < group[1]; k++) {
                heights[k - group[0]] = (int) getView(k).getPreferredSpan(axis);
            }
            total += ColumnLayout.place(text, columns(group), heights).height();
            i = group[1];
        }
        for (; i < n; i++) {
            total += (int) getView(i).getPreferredSpan(axis);
        }
        r.preferred = total;
        r.minimum = Math.min(r.minimum, total);
        r.maximum = Math.max(r.maximum, total);
        return r;
    }

    @Override
    protected int getOffset(int axis, int childIndex) {
        if (axis == X_AXIS && childIndex < x.length && x[childIndex] != 0) {
            return x[childIndex];
        }
        return super.getOffset(axis, childIndex);
    }

    // the paragraph under a point, now that paragraphs may stand side by side: the one whose box holds
    // it, else the nearest
    @Override
    protected View getViewAtPoint(int px, int py, Rectangle alloc) {
        if (x.length != getViewCount() || !hasColumns()) {
            return super.getViewAtPoint(px, py, alloc);
        }
        int best = 0;
        long bestDistance = Long.MAX_VALUE;
        for (int i = 0; i < getViewCount(); i++) {
            int left = alloc.x + getOffset(X_AXIS, i);
            int top = alloc.y + getOffset(Y_AXIS, i);
            int right = left + getSpan(X_AXIS, i);
            int bottom = top + getSpan(Y_AXIS, i);
            long dx = px < left ? left - px : px >= right ? px - right + 1 : 0;
            long dy = py < top ? top - py : py >= bottom ? py - bottom + 1 : 0;
            long distance = dx * dx + dy * dy * 4;   // rows count more than columns
            if (distance < bestDistance) {
                bestDistance = distance;
                best = i;
            }
            if (distance == 0) {
                break;
            }
        }
        childAllocation(best, alloc);
        return getView(best);
    }
}
