package pdf_editor.rendering;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Where the paragraphs of a column layout go, in whole paragraphs, given each one's height: the page
 * layout and the text editor's view both ask here, with the same integers, so they agree.
 * <ul>
 *   <li><b>multicols</b>{n}: n equal columns {@link #GAP} apart; the paragraphs, in order, are balanced
 *       over them so the tallest column is as short as it can be (as multicol balances);</li>
 *   <li><b>minipage</b>{width}: a box of that width holding its paragraphs. Minipages that follow each
 *       other stand side by side, spread over the text width (as with {@code \hfill} between them); a lone
 *       one sits left, centred or right as the text around it is aligned.</li>
 * </ul>
 * A paragraph is not split between columns; a column layout inside another one sets no columns of its own.
 */
public final class ColumnLayout {
    /** Space between columns (LaTeX's \columnsep is 10pt). */
    public static final int GAP = 12;
    /** The paragraph attribute that carries a paragraph's {@link Column} in the editor. */
    public static final Object KEY = new Object() {
        @Override
        public String toString() {
            return "columnLayout";
        }
    };
    /** In the editor, the attribute value of a paragraph in no column layout. */
    public static final Column FLOW = new Column(-1, 0, 0, "", ParagraphFormats.Align.LEFT);

    private ColumnLayout() {
    }

    /**
     * A paragraph's place in a column layout: its {@code group} (paragraphs of one group are laid out
     * together); a multicols' {@code count} of columns, or (count 0) a minipage: its {@code box} (which
     * minipage of the group) and {@code width} argument; {@code align}: how a lone minipage is set.
     */
    public record Column(int group, int count, int box, String width, ParagraphFormats.Align align) {
        public boolean isFlow() {
            return group < 0;
        }

        public boolean isMulticols() {
            return count > 0;
        }
    }

    /** Positions of a group's paragraphs relative to its top-left, and its height. */
    public record Placed(int[] x, int[] y, int height) {
    }

    private static final Pattern RELATIVE = Pattern.compile(
            "([0-9]*\\.?[0-9]+)?\\s*\\\\(textwidth|linewidth|columnwidth|hsize)");
    private static final Pattern ABSOLUTE = Pattern.compile("([0-9]*\\.?[0-9]+)\\s*(pt|bp|cm|mm|in|em)");

    /** A minipage width argument ("0.45\textwidth", "5cm", ...) in points, for a text column {@code text} wide. */
    public static int boxWidth(String argument, int text) {
        String a = argument == null ? "" : argument.strip().toLowerCase(Locale.ROOT);
        double width = text * 0.48;
        Matcher relative = RELATIVE.matcher(a);
        Matcher absolute = ABSOLUTE.matcher(a);
        if (relative.matches()) {
            width = text * (relative.group(1) == null ? 1 : Double.parseDouble(relative.group(1)));
        } else if (absolute.matches()) {
            double v = Double.parseDouble(absolute.group(1));
            width = switch (absolute.group(2)) {
                case "cm" -> v * 72 / 2.54;
                case "mm" -> v * 72 / 25.4;
                case "in" -> v * 72;
                case "em" -> v * 12;
                default -> v;
            };
        }
        return (int) Math.max(24, Math.min(text, width));
    }

    /** The number of columns a multicols argument asks for (2 when it can't be read). */
    public static int columns(String argument) {
        try {
            return Math.max(1, Math.min(8, Integer.parseInt(argument == null ? "" : argument.strip())));
        } catch (NumberFormatException bad) {
            return 2;
        }
    }

    /** The width each paragraph of a group is set in (one entry per paragraph). */
    public static int[] widths(int text, List<Column> group) {
        int[] widths = new int[group.size()];
        if (group.isEmpty()) {
            return widths;
        }
        if (group.get(0).isMulticols()) {
            int n = group.get(0).count();
            java.util.Arrays.fill(widths, Math.max(1, (text - (n - 1) * GAP) / n));
            return widths;
        }
        int[] boxes = boxWidths(text, group);
        List<Integer> index = boxIndex(group);
        for (int i = 0; i < widths.length; i++) {
            widths[i] = boxes[index.get(i)];
        }
        return widths;
    }

    /** Where each paragraph of a group goes, given its height ({@code heights} as Swing measures them). */
    public static Placed place(int text, List<Column> group, int[] heights) {
        int n = group.size();
        int[] x = new int[n];
        int[] y = new int[n];
        if (n == 0) {
            return new Placed(x, y, 0);
        }
        int[] widths = widths(text, group);
        int height = 0;
        if (group.get(0).isMulticols()) {
            int columns = group.get(0).count();
            int limit = balance(heights, columns);
            int column = 0;
            int used = 0;
            for (int i = 0; i < n; i++) {
                if (used > 0 && used + heights[i] > limit && column < columns - 1) {
                    column++;
                    used = 0;
                }
                x[i] = column * (widths[i] + GAP);
                y[i] = used;
                used += heights[i];
                height = Math.max(height, used);
            }
            return new Placed(x, y, height);
        }
        int[] boxes = boxWidths(text, group);
        List<Integer> index = boxIndex(group);
        int[] left = boxLefts(text, boxes, group.get(0).align());
        int[] used = new int[boxes.length];
        for (int i = 0; i < n; i++) {
            int b = index.get(i);
            x[i] = left[b];
            y[i] = used[b];
            used[b] += heights[i];
            height = Math.max(height, used[b]);
        }
        return new Placed(x, y, height);
    }

    /** The smallest height the columns need when {@code heights}, in order, fill at most {@code columns} of them. */
    static int balance(int[] heights, int columns) {
        int low = 0;
        int high = 0;
        for (int h : heights) {
            low = Math.max(low, h);
            high += h;
        }
        while (low < high) {
            int mid = low + (high - low) / 2;
            if (fits(heights, columns, mid)) {
                high = mid;
            } else {
                low = mid + 1;
            }
        }
        return low;
    }

    private static boolean fits(int[] heights, int columns, int limit) {
        int column = 1;
        int used = 0;
        for (int h : heights) {
            if (used > 0 && used + h > limit) {
                column++;
                used = 0;
            }
            used += h;
        }
        return column <= columns;
    }

    // which minipage each paragraph is in: 0, 1, ... in order (a new box when the box number changes)
    private static List<Integer> boxIndex(List<Column> group) {
        List<Integer> index = new ArrayList<>();
        int box = -1;
        int last = Integer.MIN_VALUE;
        for (Column c : group) {
            if (c.box() != last) {
                box++;
                last = c.box();
            }
            index.add(box);
        }
        return index;
    }

    private static int[] boxWidths(int text, List<Column> group) {
        List<Integer> widths = new ArrayList<>();
        int last = Integer.MIN_VALUE;
        for (Column c : group) {
            if (c.box() == last) {
                continue;
            }
            last = c.box();
            widths.add(boxWidth(c.width(), text));
        }
        int k = widths.size();
        int total = 0;
        for (int w : widths) {
            total += w;
        }
        int[] out = new int[k];
        int room = text - (k - 1) * GAP;
        for (int i = 0; i < k; i++) {   // too wide together: all shrink alike
            out[i] = k > 1 && total > text ? Math.max(1, (int) ((long) widths.get(i) * room / total)) : widths.get(i);
        }
        return out;
    }

    private static int[] boxLefts(int text, int[] widths, ParagraphFormats.Align align) {
        int k = widths.length;
        int total = 0;
        for (int w : widths) {
            total += w;
        }
        int[] left = new int[k];
        if (k == 1) {
            int spare = Math.max(0, text - widths[0]);
            left[0] = align == ParagraphFormats.Align.CENTER ? spare / 2 : align == ParagraphFormats.Align.RIGHT ?
                    spare : 0;
            return left;
        }
        int spare = Math.max(0, text - total);
        int at = 0;
        for (int i = 0; i < k; i++) {
            left[i] = at + (int) ((long) spare * i / (k - 1));
            at += widths[i];
        }
        return left;
    }
}
