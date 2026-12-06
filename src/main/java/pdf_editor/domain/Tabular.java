package pdf_editor.domain;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Objects;

/**
 * The content of a {@code tabular} or {@code array}: its columns (each aligned left, centred or right),
 * the vertical rules between them, its rows of cells (each cell's LaTeX) and the horizontal rules
 * ({@code \hline}) between rows. It is kept in the text as the LaTeX that follows
 * {@code \begin{tabular}}: the column spec in braces, then the rows, e.g.
 * {@code {|l|c|}\hline a & b \\ \hline c & d \\ \hline}.
 */
public record Tabular(List<Align> columns, List<Boolean> verticalRules, List<List<String>> rows,
                      List<Boolean> horizontalRules) {
    /** How a column sets its cells: LaTeX's l, c and r. */
    public enum Align {
        LEFT('l'), CENTER('c'), RIGHT('r');
        private final char letter;

        Align(char letter) {
            this.letter = letter;
        }

        public char letter() {
            return letter;
        }
    }

    /** Rules ({@code |} and {@code \hline}) as the table editor offers them. */
    public enum Lines { NONE, HEADER, GRID }

    public Tabular {
        columns = List.copyOf(columns);
        verticalRules = List.copyOf(verticalRules);
        horizontalRules = List.copyOf(horizontalRules);
        List<List<String>> copy = new ArrayList<>();
        for (List<String> row : rows) {
            copy.add(List.copyOf(row));
        }
        rows = List.copyOf(copy);
        if (columns.isEmpty() || rows.isEmpty()) {
            throw new IllegalArgumentException("A table has a row and a column");
        }
        if (verticalRules.size() != columns.size() + 1 || horizontalRules.size() != rows.size() + 1) {
            throw new IllegalArgumentException("A rule list has one place more than its columns or rows");
        }
        for (List<String> row : rows) {
            if (row.size() != columns.size()) {
                throw new IllegalArgumentException("Every row has a cell per column");
            }
            for (String cell : row) {
                Objects.requireNonNull(cell, "cell");
            }
        }
    }

    /** An empty table of {@code rows} x {@code columns}, left-aligned, ruled under its first row. */
    public static Tabular empty(int rows, int columns) {
        List<Align> align = Collections.nCopies(Math.max(1, columns), Align.LEFT);
        List<List<String>> cells = new ArrayList<>();
        for (int r = 0; r < Math.max(1, rows); r++) {
            cells.add(Collections.nCopies(align.size(), ""));
        }
        return new Tabular(align, Collections.nCopies(align.size() + 1, false), cells,
                Collections.nCopies(cells.size() + 1, false)).withLines(Lines.HEADER);
    }

    // ---- editing (immutable) ----

    public String cell(int row, int column) {
        return rows.get(row).get(column);
    }

    public Tabular withCell(int row, int column, String text) {
        List<List<String>> cells = mutableRows();
        cells.get(row).set(column, Objects.requireNonNull(text));
        return new Tabular(columns, verticalRules, cells, horizontalRules);
    }

    public Tabular withAlign(int column, Align align) {
        List<Align> a = new ArrayList<>(columns);
        a.set(column, Objects.requireNonNull(align));
        return new Tabular(a, verticalRules, rows, horizontalRules);
    }

    /** An empty row inserted at {@code at} (0..rows); rules keep their places among the old rows. */
    public Tabular withRowAt(int at) {
        List<List<String>> cells = mutableRows();
        cells.add(at, new ArrayList<>(Collections.nCopies(columns.size(), "")));
        List<Boolean> h = new ArrayList<>(horizontalRules);   // h.get(k): the rule above row k (k == rows: below)
        h.add(at < rows.size() ? at + 1 : at, lines() == Lines.GRID);
        return new Tabular(columns, verticalRules, cells, h);
    }

    public Tabular withoutRow(int at) {
        if (rows.size() == 1) {
            return this;
        }
        List<List<String>> cells = mutableRows();
        cells.remove(at);
        List<Boolean> h = new ArrayList<>(horizontalRules);
        h.remove(at < rows.size() - 1 ? at + 1 : at);   // the last row's bottom rule stays at the bottom
        return new Tabular(columns, verticalRules, cells, h);
    }

    /** An empty column inserted at {@code at} (0..columns), aligned like its left neighbour. */
    public Tabular withColumnAt(int at) {
        List<Align> a = new ArrayList<>(columns);
        a.add(at, columns.get(Math.max(0, Math.min(columns.size() - 1, at - 1))));
        List<Boolean> v = new ArrayList<>(verticalRules);   // v.get(k): the rule left of column k
        v.add(at < columns.size() ? at + 1 : at, lines() == Lines.GRID);
        List<List<String>> cells = mutableRows();
        for (List<String> row : cells) {
            row.add(at, "");
        }
        return new Tabular(a, v, cells, horizontalRules);
    }

    public Tabular withoutColumn(int at) {
        if (columns.size() == 1) {
            return this;
        }
        List<Align> a = new ArrayList<>(columns);
        a.remove(at);
        List<Boolean> v = new ArrayList<>(verticalRules);
        v.remove(at < columns.size() - 1 ? at + 1 : at);
        List<List<String>> cells = mutableRows();
        for (List<String> row : cells) {
            row.remove(at);
        }
        return new Tabular(a, v, cells, horizontalRules);
    }

    /** The rules a preset gives: none; booktabs-like lines above, under the first row and below; or a full grid. */
    public Tabular withLines(Lines lines) {
        int c = columns.size();
        int r = rows.size();
        List<Boolean> v = new ArrayList<>(Collections.nCopies(c + 1, lines == Lines.GRID));
        List<Boolean> h = new ArrayList<>(Collections.nCopies(r + 1, lines == Lines.GRID));
        if (lines == Lines.HEADER) {
            h.set(0, true);
            h.set(r, true);
            if (r > 1) {
                h.set(1, true);
            }
        }
        return new Tabular(columns, v, rows, h);
    }

    /** Which preset the rules are, or null when they are some other mix. */
    public Lines lines() {
        for (Lines l : Lines.values()) {
            if (withLines(l).equals(this)) {
                return l;
            }
        }
        return null;
    }

    private List<List<String>> mutableRows() {
        List<List<String>> cells = new ArrayList<>();
        for (List<String> row : rows) {
            cells.add(new ArrayList<>(row));
        }
        return cells;
    }

    // ---- LaTeX ----

    /** The column spec, e.g. {@code |l|c|}. */
    public String spec() {
        StringBuilder out = new StringBuilder();
        for (int i = 0; i <= columns.size(); i++) {
            if (verticalRules.get(i)) {
                out.append('|');
            }
            if (i < columns.size()) {
                out.append(columns.get(i).letter());
            }
        }
        return out.toString();
    }

    /** What follows {@code \begin{tabular}}: {@code {spec}} and the rows, on one line. */
    public String toLatex() {
        StringBuilder out = new StringBuilder("{").append(spec()).append('}');
        int n = rows.size();
        for (int r = 0; r < n; r++) {
            if (horizontalRules.get(r)) {
                out.append("\\hline ");
            }
            out.append(String.join(" & ", rows.get(r).stream().map(String::strip).toList()));
            if (r < n - 1 || horizontalRules.get(n)) {
                out.append(" \\\\ ");
            }
        }
        if (horizontalRules.get(n)) {
            out.append("\\hline");
        }
        return out.toString().strip();
    }

    /**
     * Reads what {@link #toLatex} writes, and the usual hand-written forms: {@code p{..}}/{@code m{..}}/
     * {@code b{..}} columns (set left), {@code *{n}{..}} repeats, {@code @{..}} and similar decorations
     * (dropped), {@code \toprule}/{@code \midrule}/{@code \bottomrule} (as {@code \hline}).
     */
    public static Tabular parse(String latex) {
        String s = Objects.requireNonNull(latex).strip();
        if (!s.startsWith("{")) {
            throw new IllegalArgumentException("A table starts with its column spec in braces");
        }
        int close = matching(s, 0);
        List<Align> align = new ArrayList<>();
        List<Boolean> vertical = new ArrayList<>(List.of(false));
        readSpec(s.substring(1, close), align, vertical);
        if (align.isEmpty()) {
            throw new IllegalArgumentException("A table has at least one column");
        }
        List<List<String>> cells = new ArrayList<>();
        List<Boolean> horizontal = new ArrayList<>(List.of(false));
        for (String row : split(s.substring(close + 1), "\\\\")) {
            String rest = row.strip();
            boolean rule = false;
            while (true) {
                String command = leadingRule(rest);
                if (command == null) {
                    break;
                }
                rule = true;
                rest = rest.substring(command.length()).strip();
            }
            if (rule) {
                horizontal.set(horizontal.size() - 1, true);
            }
            if (rest.isEmpty()) {
                continue;   // a rule alone after the last \\, or a blank line
            }
            List<String> row1 = new ArrayList<>();
            for (String cell : split(rest, "&")) {
                row1.add(cell.strip());
            }
            while (row1.size() < align.size()) {
                row1.add("");
            }
            while (row1.size() > align.size()) {   // extra cells join the last one
                String last = row1.remove(row1.size() - 1);
                row1.set(row1.size() - 1, row1.get(row1.size() - 1) + " & " + last);
            }
            cells.add(row1);
            horizontal.add(false);
        }
        if (cells.isEmpty()) {
            cells.add(new ArrayList<>(Collections.nCopies(align.size(), "")));
            boolean top = horizontal.get(0);
            horizontal = new ArrayList<>(List.of(top, false));
        }
        return new Tabular(align, vertical, cells, horizontal);
    }

    private static void readSpec(String spec, List<Align> align, List<Boolean> vertical) {
        for (int i = 0; i < spec.length(); i++) {
            char c = spec.charAt(i);
            switch (c) {
                case 'l' -> {
                    align.add(Align.LEFT);
                    vertical.add(false);
                }
                case 'c' -> {
                    align.add(Align.CENTER);
                    vertical.add(false);
                }
                case 'r' -> {
                    align.add(Align.RIGHT);
                    vertical.add(false);
                }
                case 'p', 'm', 'b', 'X' -> {
                    align.add(Align.LEFT);
                    vertical.add(false);
                    if (i + 1 < spec.length() && spec.charAt(i + 1) == '{') {
                        i = matching(spec, i + 1);
                    }
                }
                case '|' -> vertical.set(vertical.size() - 1, true);
                case '@', '!', '>', '<' -> {
                    if (i + 1 < spec.length() && spec.charAt(i + 1) == '{') {
                        i = matching(spec, i + 1);
                    }
                }
                case '*' -> {
                    int a = matching(spec, i + 1);
                    int b = matching(spec, a + 1);
                    int times;
                    try {
                        times = Math.max(0, Math.min(64, Integer.parseInt(spec.substring(i + 2, a).strip())));
                    } catch (NumberFormatException bad) {
                        times = 1;
                    }
                    String part = spec.substring(a + 2, b);
                    for (int k = 0; k < times; k++) {
                        readSpec(part, align, vertical);
                    }
                    i = b;
                }
                default -> { /* spaces and anything unknown */ }
            }
        }
    }

    private static String leadingRule(String text) {
        for (String rule : List.of("\\hline", "\\toprule", "\\midrule", "\\bottomrule")) {
            if (text.startsWith(rule) && (text.length() == rule.length() || !Character.isLetter(text.charAt(rule.length())))) {
                return rule;
            }
        }
        return null;
    }

    // the index of the brace closing the one at open
    private static int matching(String s, int open) {
        if (open >= s.length() || s.charAt(open) != '{') {
            throw new IllegalArgumentException("Expected { in table spec");
        }
        int depth = 0;
        for (int i = open; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c == '\\') {
                i++;
                continue;
            }
            if (c == '{') {
                depth++;
            } else if (c == '}' && --depth == 0) {
                return i;
            }
        }
        throw new IllegalArgumentException("Unbalanced braces in table");
    }

    // splits at separators outside braces and math, never at an escaped \& (or the \\ inside \\\\)
    private static List<String> split(String text, String separator) {
        List<String> parts = new ArrayList<>();
        int depth = 0;
        int from = 0;
        boolean math = false;
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (depth == 0 && !math && text.startsWith(separator, i)) {
                parts.add(text.substring(from, i));
                i += separator.length() - 1;
                from = i + 1;
                continue;
            }
            if (c == '\\') {
                i++;
                continue;
            }
            if (c == '{') {
                depth++;
            } else if (c == '}') {
                depth = Math.max(0, depth - 1);
            } else if (c == '$') {
                math = !math;
            }
        }
        parts.add(text.substring(from));
        return parts;
    }
}
