package rendering;

import pdf_editor.adapter.WhiteMatteNormalizer;

import java.awt.image.BufferedImage;

/**
 * Presentation-only normalization for imported opaque white-backed charts.
 * Transparent ink and genuinely transparent PNGs are left unchanged; the
 * original image bytes are never modified. Formula artwork is rendered on
 * transparent pixels directly by MaterialRenderer, without this conversion.
 */
public final class TransparentArtwork {
    private TransparentArtwork() {
    }

    public static BufferedImage removeWhiteMatte(BufferedImage source) {
        return WhiteMatteNormalizer.removeWhiteMatte(source);
    }
}
