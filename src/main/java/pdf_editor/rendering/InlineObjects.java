package pdf_editor.rendering;

import pdf_editor.domain.PdfDocument;

/** The drawable for an object span: inline formula, display formula or structure label. */
public final class InlineObjects {
    private InlineObjects() {
    }

    // layout asks for the same span many times per line; labels measure fonts to be made
    private static final java.util.Map<PdfDocument.NoteSpan, InlineObject> CACHED =
            new java.util.LinkedHashMap<>(64, 0.75f, true) {
                @Override
                protected boolean removeEldestEntry(java.util.Map.Entry<PdfDocument.NoteSpan, InlineObject> e) {
                    return size() > 512;
                }
            };

    public static InlineObject of(PdfDocument.NoteSpan span) {
        if (!span.isObject()) {
            throw new IllegalArgumentException("Not an object character");
        }
        if (span.structure() == null) {
            return InlineFormula.of(span.math(), span.size());   // has its own cache
        }
        synchronized (CACHED) {
            return CACHED.computeIfAbsent(span, s -> s.structure().isMath() ? DisplayFormula.of(s)
                    : s.structure().isContents() ? ContentsBlock.of(s)
                    : s.structure().isTable() ? TableBlock.of(s)
                    : s.structure().isPicture() ? PictureBox.of(s) : StructureLabel.of(s));
        }
    }
}
