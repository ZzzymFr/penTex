package pdf_editor.rendering;

import pdf_editor.domain.NoteSpans;
import pdf_editor.domain.PdfDocument;
import pdf_editor.domain.Structure;
import pdf_editor.domain.StructureNumbering;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;

/**
 * How each paragraph is set, from the environments it is in, as LaTeX sets them: lists and quotes are
 * indented, items hang their label to the left, center/flushright align the lines, title lines are centred.
 * The page layout and the text editor both take paragraph formats from here, so they agree.
 */
public final class ParagraphFormats {
    /** Indentation of each list level, of quote-like blocks, and the space an item's label hangs in (points). */
    public static final int LIST_INDENT = 24;
    public static final int BLOCK_INDENT = 24;
    public static final int ITEM_BOX = 18;
    public static final int QUOTATION_INDENT = 12;

    private ParagraphFormats() {
    }

    public enum Align { LEFT, CENTER, RIGHT }

    /**
     * Left/right indent, extra indent of the first line (negative to hang), alignment; in points. A
     * paragraph in a minipage or multicols has its {@code column} there (see {@link ColumnLayout}); null
     * when it runs across the text width.
     */
    public record Format(int left, int right, int firstLine, Align align, ColumnLayout.Column column) {
        public static final Format PLAIN = new Format(0, 0, 0, Align.LEFT);

        public Format(int left, int right, int firstLine, Align align) {
            this(left, right, firstLine, align, null);
        }

        /** The same, in a column layout (or none). */
        public Format in(ColumnLayout.Column place) {
            return new Format(left, right, firstLine, align, place);
        }
    }

    /** Where each paragraph of {@code story} starts (offsets into its plain text). */
    public static int[] starts(List<PdfDocument.NoteSpan> story) {
        String text = NoteSpans.plainText(story);
        List<Integer> starts = new ArrayList<>(List.of(0));
        for (int i = 0; i < text.length(); i++) {
            if (text.charAt(i) == '\n' && i + 1 <= text.length()) {
                starts.add(i + 1);
            }
        }
        int[] out = new int[starts.size()];
        for (int i = 0; i < out.length; i++) {
            out[i] = starts.get(i);
        }
        return out;
    }

    /**
     * One format per paragraph of {@code story} (see {@link #starts}), which follows {@code before}: the
     * environments open there carry on, and a first paragraph that continues one from {@code before} has
     * no first-line indent of its own.
     */
    public static List<Format> of(List<PdfDocument.NoteSpan> before, List<PdfDocument.NoteSpan> story) {
        Deque<Structure> open = new ArrayDeque<>(StructureNumbering.openEnvironments(before));
        // the same environments as their \begin marks, each with an id of its own (for column groups)
        Deque<Begun> begun = new ArrayDeque<>();
        int ids = 0;
        for (PdfDocument.NoteSpan span : StructureNumbering.openBegins(before)) {
            begun.addLast(new Begun(span, ids++));
        }
        String previous = NoteSpans.plainText(before);
        boolean continues = !previous.isEmpty() && !previous.endsWith("\n");
        List<Format> formats = new ArrayList<>();
        List<List<PdfDocument.NoteSpan>> paragraphs = split(story);
        Begun lastColumn = null;   // the column layout the paragraph before was in
        int group = -1;
        int box = 0;
        for (int p = 0; p < paragraphs.size(); p++) {
            List<PdfDocument.NoteSpan> paragraph = paragraphs.get(p);
            boolean item = false;
            boolean title = false;
            boolean heading = false;
            Structure headed = null;
            for (PdfDocument.NoteSpan span : paragraph) {   // the marks at the paragraph's start
                Structure kind = span.structure();
                if (kind == null || kind.isBlock()) {
                    break;
                }
                if (kind.isEnvironment()) {
                    open.push(kind);
                    begun.push(new Begun(span, ids++));
                    if (kind.hasHeadingParagraph()) {
                        heading = true;
                        headed = kind;
                    }
                } else if (kind.isItem()) {
                    item = true;
                } else if (kind.isTitleLine() || kind.isCaption()) {
                    title = true;
                } else if (kind.isEnd()) {
                    continue;
                } else {
                    break;
                }
            }
            Format format = format(open, headed);
            if (heading) {
                format = new Format(format.left(), format.right(), 0,
                        headed == Structure.ABSTRACT ? Align.CENTER : Align.LEFT);
            } else if (title) {
                format = new Format(format.left(), format.right(), 0, Align.CENTER);
            } else if (item) {
                format = new Format(format.left(), format.right(), hang(open), format.align());
            } else if (!open.isEmpty() && open.peek() == Structure.QUOTATION) {
                format = new Format(format.left(), format.right(), QUOTATION_INDENT, format.align());
            }
            if (p == 0 && continues) {
                format = new Format(format.left(), format.right(), 0, format.align());
            }
            // the outermost column layout it is in: the same one as the paragraph before (or, for
            // minipages, the next one of a row) keeps its group
            Begun column = outermostColumn(begun);
            ColumnLayout.Column place = null;
            if (column != null) {
                Structure kind = column.span().structure();
                boolean sameRow = lastColumn != null && (lastColumn.id() == column.id()
                        || !kind.isMulticols() && !lastColumn.span().structure().isMulticols());
                if (!sameRow) {
                    group++;
                    box = 0;
                } else if (lastColumn.id() != column.id()) {
                    box++;
                }
                place = kind.isMulticols()
                        ? new ColumnLayout.Column(group, ColumnLayout.columns(column.span().source()), 0, "",
                        Align.LEFT)
                        : new ColumnLayout.Column(group, 0, box, column.span().source(), outerAlign(begun, column));
            }
            lastColumn = column;
            formats.add(format.in(place));
            for (PdfDocument.NoteSpan span : paragraph) {   // ends close after the paragraph they end
                if (span.structure() == Structure.END && !open.isEmpty()) {
                    open.pop();
                    begun.pop();
                }
            }
        }
        return formats;
    }

    private record Begun(PdfDocument.NoteSpan span, int id) {
    }

    private static Begun outermostColumn(Deque<Begun> begun) {
        for (var it = begun.descendingIterator(); it.hasNext(); ) {
            Begun b = it.next();
            if (b.span().structure().isColumnLayout()) {
                return b;
            }
        }
        return null;
    }

    // how the environments around a column layout align (a lone minipage follows it)
    private static Align outerAlign(Deque<Begun> begun, Begun column) {
        Deque<Structure> outside = new ArrayDeque<>();
        for (var it = begun.descendingIterator(); it.hasNext(); ) {
            Begun b = it.next();
            if (b == column) {
                break;
            }
            outside.push(b.span().structure());
        }
        return format(outside, null).align();
    }

    // the indentation and alignment the open environments give (innermost alignment wins); an
    // environment whose heading is this paragraph doesn't indent its own heading
    private static Format format(Deque<Structure> open, Structure skip) {
        int left = 0;
        int right = 0;
        Align align = null;
        boolean skipped = false;
        for (Structure s : open) {   // innermost first
            if (s == skip && !skipped) {
                skipped = true;
                continue;
            }
            if (s.isList()) {
                left += LIST_INDENT;
            }
            if (s == Structure.QUOTE || s == Structure.QUOTATION || s == Structure.VERSE || s == Structure.ABSTRACT) {
                left += BLOCK_INDENT;
                right += BLOCK_INDENT;
            }
            if (align == null) {
                if (s == Structure.CENTER) {
                    align = Align.CENTER;
                } else if (s == Structure.FLUSHRIGHT) {
                    align = Align.RIGHT;
                } else if (s == Structure.FLUSHLEFT) {
                    align = Align.LEFT;
                } else if (s.isFloat()) {
                    align = Align.CENTER;   // as \centering in a figure or table
                } else if (s == Structure.MINIPAGE) {
                    align = Align.LEFT;   // a minipage starts afresh (\@parboxrestore)
                }
            }
        }
        return new Format(left, right, 0, align == null ? Align.LEFT : align);
    }

    // an item's label hangs left of its text: into the item box, or (description) the whole list indent
    private static int hang(Deque<Structure> open) {
        for (Structure s : open) {
            if (s.isList()) {
                return s == Structure.DESCRIPTION ? -LIST_INDENT : -ITEM_BOX;
            }
        }
        return -ITEM_BOX;
    }

    // the story's paragraphs, each with its spans (a span across a newline is split there)
    private static List<List<PdfDocument.NoteSpan>> split(List<PdfDocument.NoteSpan> story) {
        List<List<PdfDocument.NoteSpan>> paragraphs = new ArrayList<>();
        List<PdfDocument.NoteSpan> current = new ArrayList<>();
        for (PdfDocument.NoteSpan span : story) {
            if (span.isObject()) {
                current.add(span);
                continue;
            }
            String text = span.text();
            int from = 0;
            for (int i = 0; i < text.length(); i++) {
                if (text.charAt(i) != '\n') {
                    continue;
                }
                current.add(span.withText(text.substring(from, i + 1)));
                paragraphs.add(current);
                current = new ArrayList<>();
                from = i + 1;
            }
            if (from < text.length()) {
                current.add(span.withText(text.substring(from)));
            }
        }
        paragraphs.add(current);
        return paragraphs;
    }
}
