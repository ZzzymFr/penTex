package pdf_editor.rendering;

/**
 * Port to a real TeX engine. Looking up a formula never blocks: a formula that isn't typeset yet is
 * queued, and listeners hear (on the Swing thread) when new artwork is ready. Implemented in data_access.
 */
public interface TexTypesetter {
    /** No engine: every formula stays with JLaTeXMath. */
    TexTypesetter NONE = new TexTypesetter() {
        @Override
        public TexArtwork artwork(String latex) {
            return null;
        }

        @Override
        public void addListener(Runnable listener) {
        }
    };

    /** Ready artwork for {@code latex}, or null (it is then queued, unless TeX can't typeset it). */
    TexArtwork artwork(String latex);

    void addListener(Runnable listener);
}
