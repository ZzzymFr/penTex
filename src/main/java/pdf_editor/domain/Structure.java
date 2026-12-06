package pdf_editor.domain;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Optional;

/**
 * LaTeX document structure the text can carry, grouped by category. Each is one object character in
 * the text:
 * <ul>
 *   <li>a <b>line</b> command that styles its own paragraph and ends with it (title, author, date,
 *       headings);</li>
 *   <li>the <b>begin</b> of an environment, at the start of its first paragraph; it lasts, over any
 *       number of paragraphs, until an {@link #END} closes it (lists, quotes, theorems, proof, ...);</li>
 *   <li>an <b>item</b> of the list it is in, the table of <b>contents</b>, a <b>display formula</b>, a
 *       <b>table</b> (tabular, array) or a <b>picture</b> (\includegraphics): drawn objects, each a paragraph of
 *       its own, whose content is their LaTeX source;</li>
 *   <li>a <b>caption</b> of the figure or table float it is in (numbered "Figure 1", "Table 1");</li>
 *   <li>the begin of a <b>column</b> layout: minipage (a box of its own width; minipages in a row stand
 *       side by side) or multicols (its paragraphs balanced over a number of columns), with its argument.</li>
 * </ul>
 * Numbers, item labels and contents follow from the document order (see {@link StructureNumbering}).
 */
public enum Structure {
    // ---- document: front matter ----
    TITLE("title", "", Category.DOCUMENT, Role.LINE),
    AUTHOR("author", "", Category.DOCUMENT, Role.LINE),
    DATE("date", "", Category.DOCUMENT, Role.LINE),
    ABSTRACT("abstract", "Abstract", Category.DOCUMENT, Role.HEADED_ENVIRONMENT),
    CONTENTS("tableofcontents", "Contents", Category.DOCUMENT, Role.CONTENTS),

    // ---- sectioning ----
    PART("part", "Part", Category.SECTIONS, Role.HEADING),
    CHAPTER("chapter", "Chapter", Category.SECTIONS, Role.HEADING),
    SECTION("section", "", Category.SECTIONS, Role.HEADING),
    SUBSECTION("subsection", "", Category.SECTIONS, Role.HEADING),
    SUBSUBSECTION("subsubsection", "", Category.SECTIONS, Role.HEADING),
    PARAGRAPH("paragraph", "", Category.SECTIONS, Role.HEADING),

    // ---- lists ----
    ITEMIZE("itemize", "", Category.LISTS, Role.LIST),
    ENUMERATE("enumerate", "", Category.LISTS, Role.LIST),
    DESCRIPTION("description", "", Category.LISTS, Role.LIST),
    BIBLIOGRAPHY("thebibliography", "References", Category.LISTS, Role.LIST),
    ITEM("item", "", Category.LISTS, Role.ITEM),

    // ---- text blocks ----
    QUOTE("quote", "", Category.TEXT, Role.BLOCK),
    QUOTATION("quotation", "", Category.TEXT, Role.BLOCK),
    VERSE("verse", "", Category.TEXT, Role.BLOCK),
    CENTER("center", "", Category.TEXT, Role.BLOCK),
    FLUSHLEFT("flushleft", "", Category.TEXT, Role.BLOCK),
    FLUSHRIGHT("flushright", "", Category.TEXT, Role.BLOCK),
    VERBATIM("verbatim", "", Category.TEXT, Role.BLOCK),

    // ---- theorem-like ----
    THEOREM("theorem", "Theorem", Category.THEOREMS, Role.STATEMENT),
    LEMMA("lemma", "Lemma", Category.THEOREMS, Role.STATEMENT),
    PROPOSITION("proposition", "Proposition", Category.THEOREMS, Role.STATEMENT),
    COROLLARY("corollary", "Corollary", Category.THEOREMS, Role.STATEMENT),
    DEFINITION("definition", "Definition", Category.THEOREMS, Role.UPRIGHT_STATEMENT),
    EXAMPLE("example", "Example", Category.THEOREMS, Role.UPRIGHT_STATEMENT),
    REMARK("remark", "Remark", Category.THEOREMS, Role.UPRIGHT_STATEMENT),
    PROOF("proof", "Proof", Category.THEOREMS, Role.PROOF),

    // ---- display math ----
    DISPLAY("displaymath", "", Category.MATH, Role.MATH),
    EQUATION("equation", "", Category.MATH, Role.NUMBERED_MATH),
    ALIGN("align*", "", Category.MATH, Role.MATH),
    GATHER("gather*", "", Category.MATH, Role.MATH),

    // ---- tables and figures ----
    TABULAR("tabular", "", Category.FLOATS, Role.TABLE),
    ARRAY("array", "", Category.FLOATS, Role.TABLE),
    FIGURE("figure", "Figure", Category.FLOATS, Role.FLOAT),
    TABLE("table", "Table", Category.FLOATS, Role.FLOAT),
    CAPTION("caption", "", Category.FLOATS, Role.CAPTION),
    GRAPHICS("includegraphics", "", Category.FLOATS, Role.PICTURE),

    // ---- columns ----
    MINIPAGE("minipage", "", Category.COLUMNS, Role.BOX),
    MULTICOLS("multicols", "", Category.COLUMNS, Role.COLUMNS),

    // ---- closes the innermost open environment ----
    END("end", "", Category.ENVIRONMENT, Role.END);

    /** How the menu and the code group them. */
    public enum Category {
        DOCUMENT("Document"), SECTIONS("Sections"), LISTS("Lists"), TEXT("Text blocks"),
        THEOREMS("Theorems"), MATH("Display math"), FLOATS("Tables & figures"), COLUMNS("Columns"),
        ENVIRONMENT("Environment");

        private final String title;

        Category(String title) {
            this.title = title;
        }

        public String title() {
            return title;
        }
    }

    private enum Role {
        LINE, HEADING, HEADED_ENVIRONMENT, CONTENTS, LIST, ITEM, BLOCK, STATEMENT,
        UPRIGHT_STATEMENT, PROOF, MATH, NUMBERED_MATH, TABLE, FLOAT, CAPTION, PICTURE, BOX, COLUMNS, END
    }

    private final String texName;
    private final String title;
    private final Category category;
    private final Role role;

    Structure(String texName, String title, Category category, Role role) {
        this.texName = texName;
        this.title = title;
        this.category = category;
        this.role = role;
    }

    /** Its LaTeX name: the command or environment typed to insert it, and its name in saved files. */
    public String texName() {
        return texName;
    }

    /** The word in its label or heading ("Theorem", "Abstract"); empty when it has none. */
    public String title() {
        return title;
    }

    public Category category() {
        return category;
    }

    /** Title, author, date: centred lines of the title block. */
    public boolean isTitleLine() {
        return role == Role.LINE;
    }

    public boolean isHeading() {
        return role == Role.HEADING;
    }

    /** Styles only its own paragraph, which Enter ends: headings, title lines and captions. */
    public boolean isParagraphScoped() {
        return role == Role.HEADING || role == Role.LINE || role == Role.CAPTION;
    }

    /** Opened by \begin, closed by \end; may span many paragraphs. */
    public boolean isEnvironment() {
        return role == Role.HEADED_ENVIRONMENT || role == Role.LIST || role == Role.BLOCK || isStatement()
                || role == Role.PROOF || role == Role.FLOAT || isColumnLayout();
    }

    /** Figure and table: their content is centred and their captions are numbered after them. */
    public boolean isFloat() {
        return role == Role.FLOAT;
    }

    /** "Figure 1: ..." or "Table 1: ..." in the float it is in. */
    public boolean isCaption() {
        return role == Role.CAPTION;
    }

    /** A table drawn from its LaTeX source: tabular (text cells) or array (math cells). */
    public boolean isTable() {
        return role == Role.TABLE;
    }

    /** A picture (\includegraphics) drawn from its image data. */
    public boolean isPicture() {
        return role == Role.PICTURE;
    }

    /** Minipage and multicols: their paragraphs are set in columns instead of the full text width. */
    public boolean isColumnLayout() {
        return role == Role.BOX || role == Role.COLUMNS;
    }

    /** Multicols: its paragraphs are balanced over its number of columns. */
    public boolean isMulticols() {
        return role == Role.COLUMNS;
    }

    /** Its \begin carries an argument: a minipage's width, the number of multicols columns. */
    public boolean takesArgument() {
        return isColumnLayout();
    }

    /** The argument a new one gets when none is given. */
    public String defaultArgument() {
        return role == Role.BOX ? "0.48\\textwidth" : role == Role.COLUMNS ? "2" : "";
    }

    /** Drawn content on a paragraph of its own: display math, the contents, a table, a picture. */
    public boolean isBlock() {
        return isMath() || isContents() || isTable() || isPicture();
    }

    /**
     * Its span carries LaTeX source (in {@code math}): a display formula's LaTeX, a table's columns and
     * rows, a picture's data, an environment's argument.
     */
    public boolean carriesSource() {
        return isMath() || isTable() || isPicture() || takesArgument();
    }

    public boolean isList() {
        return role == Role.LIST;
    }

    public boolean isItem() {
        return role == Role.ITEM;
    }

    /** Quote, center, verbatim, ...: text set off by indentation or alignment. */
    public boolean isTextBlock() {
        return role == Role.BLOCK;
    }

    /** Its heading ("Abstract", "References") is a paragraph of its own above its text. */
    public boolean hasHeadingParagraph() {
        return role == Role.HEADED_ENVIRONMENT || this == BIBLIOGRAPHY;
    }

    /** Theorem, lemma, ... and definition, example, remark: one shared counter. */
    public boolean isStatement() {
        return role == Role.STATEMENT || role == Role.UPRIGHT_STATEMENT;
    }

    /** Its text is italic (theorem-like statements, as amsthm sets them). */
    public boolean italicBody() {
        return role == Role.STATEMENT;
    }

    public boolean isProof() {
        return role == Role.PROOF;
    }

    public boolean isContents() {
        return role == Role.CONTENTS;
    }

    public boolean isEnd() {
        return role == Role.END;
    }

    /** A display formula (on a line of its own) rather than a label. */
    public boolean isMath() {
        return role == Role.MATH || role == Role.NUMBERED_MATH;
    }

    /** Carries a number of its own: headings (but \paragraph), statements, numbered equations. */
    public boolean isNumbered() {
        return (role == Role.HEADING && this != PARAGRAPH) || isStatement() || role == Role.NUMBERED_MATH;
    }

    /** All structure of one category, in menu order. */
    public static List<Structure> of(Category category) {
        List<Structure> kinds = new ArrayList<>();
        for (Structure s : values()) {
            if (s.category == category) {
                kinds.add(s);
            }
        }
        return kinds;
    }

    /** The structure a typed {@code \name} (or {@code \begin{name}}) stands for, if it is typed that way. */
    public static Optional<Structure> byCommand(String name) {
        if (name == null) {
            return Optional.empty();
        }
        String n = name.toLowerCase(Locale.ROOT);
        for (Structure s : values()) {
            if (s.texName.equals(n) && !s.isMath()) {
                return Optional.of(s);
            }
        }
        return Optional.empty();
    }

    /** Inverse of {@link #texName()} for saved files. */
    public static Structure byTexName(String name) {
        for (Structure s : values()) {
            if (s.texName.equals(name)) {
                return s;
            }
        }
        throw new IllegalArgumentException("Unknown structure " + name);
    }
}
