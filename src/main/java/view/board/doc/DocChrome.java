package view.board.doc;

/**
 * Shared shape and size of the PDF editor's chrome: rounded rectangles (not capsules) and a roomy
 * toolbar. Corner values are arc diameters, as {@link java.awt.geom.RoundRectangle2D} takes them.
 */
final class DocChrome {
    private DocChrome() {
    }

    /** Buttons, tab highlights and dropdowns. */
    static final int BUTTON_ARC = 12;
    /** The tab track and the panels around the title and the toolbar. */
    static final int PANEL_ARC = 18;
    /** Height of toolbar buttons and dropdowns. */
    static final int TOOL_HEIGHT = 38;
    /** Text size in the toolbar and header buttons. */
    static final float TOOL_TEXT = 14f;
}
