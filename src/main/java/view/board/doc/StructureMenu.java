package view.board.doc;

import pdf_editor.domain.Structure;
import view.board.GlassContextMenu;

import java.awt.Component;
import java.util.Locale;
import java.util.function.Consumer;

/**
 * The Structure menu: LaTeX structure by category (Document, Sections, Lists, Text blocks, Theorems,
 * Display math, Tables &amp; figures, Columns), each category a second menu listing what it holds with the
 * LaTeX that inserts it. Tables open the table editor; figures and pictures offer the document's pictures.
 * When the caret is inside an environment, its \end comes first.
 */
final class StructureMenu {
    private final Consumer<Structure> insert;
    private final Consumer<Structure> insertMath;

    /**
     * @param insert     puts a line, environment, item, \end or contents at the caret
     * @param insertMath asks for LaTeX and puts a display formula of that kind at the caret
     */
    StructureMenu(Consumer<Structure> insert, Consumer<Structure> insertMath) {
        this.insert = insert;
        this.insertMath = insertMath;
    }

    /** The categories, with "End …" first when {@code open} (the innermost environment at the caret) is set. */
    void show(Component owner, int x, int y, Structure open) {
        GlassContextMenu menu = new GlassContextMenu();
        if (open != null) {
            menu.addAction("End " + name(open) + "   \\end{" + open.texName() + "}",
                    () -> insert.accept(Structure.END));
            menu.addSeparator();
        }
        for (Structure.Category category : Structure.Category.values()) {
            if (Structure.of(category).stream().allMatch(Structure::isEnd)) {
                continue;
            }
            menu.addAction(category.title() + "   ›", () -> showCategory(owner, x, y, category));
        }
        menu.show(owner, x, y);
    }

    private void showCategory(Component owner, int x, int y, Structure.Category category) {
        GlassContextMenu menu = new GlassContextMenu();
        for (Structure kind : Structure.of(category)) {
            if (kind.isMath()) {
                menu.addAction(name(kind) + "   " + latex(kind), () -> insertMath.accept(kind));
            } else {
                menu.addAction(name(kind) + "   " + latex(kind), () -> insert.accept(kind));
            }
        }
        menu.show(owner, x, y);
    }

    /** What the menu calls it. */
    static String name(Structure kind) {
        return switch (kind) {
            case CONTENTS -> "Table of contents";
            case BIBLIOGRAPHY -> "Bibliography";
            case FLUSHLEFT -> "Flush left";
            case FLUSHRIGHT -> "Flush right";
            case DISPLAY -> "Display formula";
            case EQUATION -> "Numbered equation";
            case ALIGN -> "Aligned equations";
            case GATHER -> "Gathered equations";
            case TABULAR -> "Table grid";
            case ARRAY -> "Math array";
            case FIGURE -> "Figure with caption";
            case TABLE -> "Table with caption";
            case GRAPHICS -> "Picture";
            case MULTICOLS -> "Multiple columns";
            default -> {
                String n = kind.texName();
                yield n.substring(0, 1).toUpperCase(Locale.ROOT) + n.substring(1);
            }
        };
    }

    /** The LaTeX that inserts it (also what can be typed at a paragraph's start). */
    static String latex(Structure kind) {
        if (kind == Structure.DISPLAY) {
            return "$$ … $$";
        }
        if (kind.isTable()) {
            return "\\begin{" + kind.texName() + "}{…}";
        }
        if (kind.takesArgument()) {
            return "\\begin{" + kind.texName() + "}{" + kind.defaultArgument() + "}";
        }
        if (kind.isMath() || kind.isEnvironment()) {
            return "\\begin{" + kind.texName() + "}";
        }
        return "\\" + kind.texName();
    }
}
