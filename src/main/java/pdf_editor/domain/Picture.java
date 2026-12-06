package pdf_editor.domain;

import java.util.Base64;
import java.util.Objects;

/**
 * A picture in the text ({@code \includegraphics}): PNG bytes and the size it is set at, in page points.
 * Kept in its span as {@code width,height,base64}; saved files keep the PNG beside the LaTeX instead.
 */
public record Picture(byte[] png, float width, float height) {
    public Picture {
        Objects.requireNonNull(png, "png");
        if (png.length == 0) {
            throw new IllegalArgumentException("Empty picture");
        }
        if (!Float.isFinite(width) || !Float.isFinite(height) || width <= 0 || height <= 0) {
            throw new IllegalArgumentException("Invalid picture size");
        }
        png = png.clone();
    }

    @Override
    public byte[] png() {
        return png.clone();
    }

    public String encode() {
        return num(width) + "," + num(height) + "," + Base64.getEncoder().encodeToString(png);
    }

    public static Picture decode(String source) {
        String[] parts = Objects.requireNonNull(source).split(",", 3);
        if (parts.length != 3) {
            throw new IllegalArgumentException("Not a picture");
        }
        return new Picture(Base64.getDecoder().decode(parts[2].strip()), Float.parseFloat(parts[0]),
                Float.parseFloat(parts[1]));
    }

    private static String num(float value) {
        return value == Math.rint(value) ? String.valueOf((long) value) : String.valueOf(value);
    }

    @Override
    public boolean equals(Object other) {
        return other instanceof Picture p && width == p.width && height == p.height && java.util.Arrays.equals(png,
                p.png);
    }

    @Override
    public int hashCode() {
        return Objects.hash(width, height, java.util.Arrays.hashCode(png));
    }

    @Override
    public String toString() {
        return "Picture[" + width + "x" + height + ", " + png.length + " bytes]";
    }
}
