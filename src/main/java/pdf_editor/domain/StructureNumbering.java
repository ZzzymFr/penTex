package pdf_editor.domain;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import java.util.Objects;

/**
 * LaTeX's numbering, applied to the text and kept on the spans (in {@code number}) so every view draws
 * the same:
 * <ul>
 *   <li>parts I, II; chapters 1, 2; sections 1 (or 2.1 inside chapter 2); subsections 1.1; ...;</li>
 *   <li>theorem-like statements share one counter that restarts in each section (2.1, 2.2, or 1, 2
 *       before any section); numbered equations count through the document;</li>
 *   <li>items get their list's label: bullets by depth, 1. / (a) / i. / A. by depth, [n] in the bibliography;</li>
 *   <li>a caption gets its float's label, "Figure 2" or "Table 1" (2.1 inside chapter 2); figures and tables
 *       count separately through the document;</li>
 *   <li>an \end records which environment it closes; the table of contents holds its entries.</li>
 * </ul>
 */
public final class StructureNumbering {
    private StructureNumbering() {
    }

    private static final String[] BULLETS = {"•", "–", "∗", "·"};

    /** One line of the table of contents. */
    public record Entry(Structure kind, String number, String title, int page) {
    }

    private static final class Counters {
        int part;
        int chapter;
        int section;
        int subsection;
        int subsubsection;
        int statement;
        int equation;
        int reference;
        int figure;
        int table;
        final Deque<Structure> open = new ArrayDeque<>();
        final Deque<int[]> items = new ArrayDeque<>();   // one counter per open list

        private String sectionNumber() {
            return chapter > 0 ? chapter + "." + section : String.valueOf(section);
        }

        private String statementPrefix() {
            if (section > 0) {
                return sectionNumber() + ".";
            }
            return chapter > 0 ? chapter + "." : "";
        }

        String next(Structure kind) {
            switch (kind) {
                case PART:
                    return roman(++part);
                case CHAPTER:
                    chapter++;
                    section = subsection = subsubsection = statement = figure = table = 0;
                    return String.valueOf(chapter);
                case CAPTION:
                    return caption();
                case SECTION:
                    section++;
                    subsection = subsubsection = statement = 0;
                    return sectionNumber();
                case SUBSECTION:
                    subsubsection = 0;
                    return sectionNumber() + "." + (++subsection);
                case SUBSUBSECTION:
                    return sectionNumber() + "." + subsection + "." + (++subsubsection);
                case EQUATION:
                    return String.valueOf(++equation);
                case ITEM:
                    return itemLabel();
                case END:
                    return open.isEmpty() ? null : close();
                default:
                    break;
            }
            String number = kind.isStatement() ? statementPrefix() + (++statement) : null;
            if (kind.isEnvironment()) {
                open.push(kind);
                if (kind.isList()) {
                    items.push(new int[1]);
                }
            }
            return number;
        }

        private String close() {
            Structure closed = open.pop();
            if (closed.isList()) {
                items.pop();
            }
            return closed.texName();
        }

        // "Figure 3" / "Table 1" (2.1 within chapter 2) for the innermost float; none outside one
        private String caption() {
            for (Structure s : open) {
                if (!s.isFloat()) {
                    continue;
                }
                int n = s == Structure.FIGURE ? ++figure : ++table;
                return s.title() + " " + (chapter > 0 ? chapter + "." + n : String.valueOf(n));
            }
            return null;
        }

        // the innermost list decides; its depth among the open lists of the same kind picks the style
        private String itemLabel() {
            Structure list = null;
            for (Structure s : open) {
                if (s.isList()) {
                    list = s;
                    break;
                }
            }
            if (list == null) {
                return BULLETS[0];
            }
            int depth = 0;
            for (Structure s : open) {
                if (s == list) {
                    depth++;
                }
            }
            int n = ++items.peek()[0];
            return switch (list) {
                case ENUMERATE -> switch ((depth - 1) % 4) {
                    case 0 -> n + ".";
                    case 1 -> "(" + letter(n, false) + ")";
                    case 2 -> roman(n).toLowerCase() + ".";
                    default -> letter(n, true) + ".";
                };
                case BIBLIOGRAPHY -> "[" + (++reference) + "]";
                case DESCRIPTION -> null;   // its term, typed in bold, is the label
                default -> BULLETS[(depth - 1) % BULLETS.length];
            };
        }
    }

    /** {@code story} numbered as if it followed {@code before} (earlier pages); unchanged spans are kept as they are
     * . */
    public static List<PdfDocument.NoteSpan> number(List<PdfDocument.NoteSpan> before,
                                                    List<PdfDocument.NoteSpan> story) {
        Counters counters = new Counters();
        for (PdfDocument.NoteSpan span : before) {
            if (span.structure() != null) {
                counters.next(span.structure());
            }
        }
        return apply(counters, story);
    }

    /** Every page of a document, in order, with its table of contents filled in. */
    public static List<List<PdfDocument.NoteSpan>> numberPages(List<List<PdfDocument.NoteSpan>> pages) {
        Counters counters = new Counters();
        List<List<PdfDocument.NoteSpan>> result = new ArrayList<>();
        for (List<PdfDocument.NoteSpan> page : pages) {
            result.add(apply(counters, page));
        }
        String contents = encode(contents(result));
        List<List<PdfDocument.NoteSpan>> filled = new ArrayList<>();
        for (List<PdfDocument.NoteSpan> page : result) {
            filled.add(withContents(page, contents));
        }
        return filled;
    }

    private static List<PdfDocument.NoteSpan> apply(Counters counters, List<PdfDocument.NoteSpan> story) {
        List<PdfDocument.NoteSpan> result = null;
        for (int i = 0; i < story.size(); i++) {
            PdfDocument.NoteSpan span = story.get(i);
            if (span.structure() == null || span.structure().isContents()) {
                continue;
            }
            String number = counters.next(span.structure());
            if (Objects.equals(number, span.number())) {
                continue;
            }
            if (result == null) {
                result = new ArrayList<>(story);
            }
            result.set(i, span.withNumber(number));
        }
        return result == null ? story : List.copyOf(result);
    }

    /** Which environments are open at the start of {@code story} after {@code before} (innermost first). */
    public static List<Structure> openEnvironments(List<PdfDocument.NoteSpan> before) {
        return openBegins(before).stream().map(PdfDocument.NoteSpan::structure).toList();
    }

    /** The \begin marks of the environments open after {@code before} (innermost first), with their arguments. */
    public static List<PdfDocument.NoteSpan> openBegins(List<PdfDocument.NoteSpan> before) {
        Deque<PdfDocument.NoteSpan> open = new ArrayDeque<>();
        for (PdfDocument.NoteSpan span : before) {   // as Counters opens and closes them
            Structure kind = span.structure();
            if (kind == null) {
                continue;
            }
            if (kind.isEnd()) {
                if (!open.isEmpty()) {
                    open.pop();
                }
            } else if (kind.isEnvironment()) {
                open.push(span);
            }
        }
        return List.copyOf(open);
    }

    // ---- table of contents ----

    /** The headings of numbered pages (parts down to subsubsections), with the page each starts on (from 1). */
    public static List<Entry> contents(List<List<PdfDocument.NoteSpan>> pages) {
        List<Entry> entries = new ArrayList<>();
        Entry pending = null;
        StringBuilder title = new StringBuilder();
        for (int p = 0; p < pages.size(); p++) {
            for (PdfDocument.NoteSpan span : pages.get(p)) {
                if (pending != null) {
                    if (span.isObject()) {
                        continue;
                    }
                    int newline = span.text().indexOf('\n');
                    title.append(newline < 0 ? span.text() : span.text().substring(0, newline));
                    if (newline < 0) {
                        continue;
                    }
                    entries.add(new Entry(pending.kind(), pending.number(), title.toString().strip(), pending.page()));
                    pending = null;
                    continue;
                }
                Structure kind = span.structure();
                if (kind != null && kind.isHeading() && kind != Structure.PARAGRAPH) {
                    pending = new Entry(kind, span.number(), "", p + 1);
                    title.setLength(0);
                }
            }
        }
        if (pending != null) {
            entries.add(new Entry(pending.kind(), pending.number(), title.toString().strip(), pending.page()));
        }
        return List.copyOf(entries);
    }

    /** Entries as a contents span keeps them: one per line, "kind TAB number TAB page TAB title". */
    public static String encode(List<Entry> entries) {
        StringBuilder out = new StringBuilder();
        for (Entry e : entries) {
            if (out.length() > 0) {
                out.append('\n');
            }
            out.append(e.kind().texName()).append('\t').append(e.number() == null ? "" : e.number()).append('\t')
                    .append(e.page()).append('\t').append(e.title().replace('\t', ' ').replace('\n', ' '));
        }
        return out.length() == 0 ? " " : out.toString();   // never blank: a span's number can't be
    }

    public static List<Entry> decode(String encoded) {
        List<Entry> entries = new ArrayList<>();
        if (encoded == null || encoded.isBlank()) {
            return entries;
        }
        for (String line : encoded.split("\n")) {
            String[] p = line.split("\t", 4);
            if (p.length < 4) {
                continue;
            }
            try {
                entries.add(new Entry(Structure.byTexName(p[0]), p[1].isEmpty() ? null : p[1], p[3],
                        Integer.parseInt(p[2])));
            } catch (IllegalArgumentException bad) { /* skip a damaged line */ }
        }
        return entries;
    }

    /** {@code story} with every table of contents holding {@code encoded} entries. */
    public static List<PdfDocument.NoteSpan> withContents(List<PdfDocument.NoteSpan> story, String encoded) {
        List<PdfDocument.NoteSpan> result = null;
        for (int i = 0; i < story.size(); i++) {
            PdfDocument.NoteSpan span = story.get(i);
            if (span.structure() != Structure.CONTENTS || Objects.equals(span.number(), encoded)) {
                continue;
            }
            if (result == null) {
                result = new ArrayList<>(story);
            }
            result.set(i, span.withNumber(encoded));
        }
        return result == null ? story : List.copyOf(result);
    }

    // ---- counters as LaTeX prints them ----

    static String roman(int n) {
        int[] values = {1000, 900, 500, 400, 100, 90, 50, 40, 10, 9, 5, 4, 1};
        String[] digits = {"M", "CM", "D", "CD", "C", "XC", "L", "XL", "X", "IX", "V", "IV", "I"};
        StringBuilder out = new StringBuilder();
        for (int i = 0; i < values.length && n > 0; i++) {
            while (n >= values[i]) {
                out.append(digits[i]);
                n -= values[i];
            }
        }
        return out.toString();
    }

    private static String letter(int n, boolean upper) {
        StringBuilder out = new StringBuilder();
        for (int k = n; k > 0; k = (k - 1) / 26) {
            out.insert(0, (char) ('a' + (k - 1) % 26));
        }
        return upper ? out.toString().toUpperCase() : out.toString();
    }
}
