package pdf_editor.data_access;

import entity.EquationDisplay;
import entity.graph.GraphDefinition;
import interface_adapter.graph.GraphDefinitionCodec;
import pdf_editor.domain.PdfDocument;
import pdf_editor.domain.PdfMaterial;
import pdf_editor.domain.SavedPdfDocument;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.math.BigDecimal;
import java.net.URLDecoder;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;
import java.util.zip.ZipOutputStream;

/**
 * Stores an editable PDF document as a LaTeX project: {@code main.tex} is the document itself,
 * pictures sit next to it in {@code figures/}. Every page, text run, formula, text box, picture,
 * position, layer and stacking order is a LaTeX command, so the file reads back losslessly — and its
 * preamble defines those commands with textpos/fontspec, so the same project compiles with XeLaTeX
 * (e.g. on Overleaf) to nearly the same pages. The editor still draws pages itself, unchanged.
 */
final class TexDocumentCodec {
    static final String MAIN = "main.tex";
    static final String THUMBNAIL = "thumbnail.png";
    static final String FIGURES = "figures/";
    private static final int MAX_ENTRY = 64 * 1024 * 1024;
    private static final long MAX_TOTAL = 256L * 1024 * 1024;

    // ---- container ------------------------------------------------------------------------

    void write(OutputStream out, SavedPdfDocument saved, byte[] thumbnail) throws IOException {
        Map<String, byte[]> figures = new LinkedHashMap<>();
        String tex = tex(saved, figures);
        ZipOutputStream zip = new ZipOutputStream(out, StandardCharsets.UTF_8);
        put(zip, MAIN, tex.getBytes(StandardCharsets.UTF_8));
        for (var figure : figures.entrySet()) {
            put(zip, figure.getKey(), figure.getValue());
        }
        if (thumbnail != null) {
            put(zip, THUMBNAIL, thumbnail);
        }
        zip.finish();
    }

    PdfDocumentCodec.Header header(InputStream in) throws IOException {
        Map<String, byte[]> entries = entries(in, true);
        byte[] main = entries.get(MAIN);
        if (main == null) {
            throw new IOException("Not a Math Lab LaTeX document");
        }
        Meta meta = meta(new String(main, StandardCharsets.UTF_8));
        return new PdfDocumentCodec.Header(meta.id, meta.name, meta.modified, meta.pages,
                entries.get(THUMBNAIL), meta.page, meta.zoom, true);
    }

    SavedPdfDocument read(InputStream in) throws IOException {
        Map<String, byte[]> entries = entries(in, false);
        byte[] main = entries.get(MAIN);
        if (main == null) {
            throw new IOException("Not a Math Lab LaTeX document");
        }
        return parse(new String(main, StandardCharsets.UTF_8), entries);
    }

    private static void put(ZipOutputStream zip, String name, byte[] bytes) throws IOException {
        zip.putNextEntry(new ZipEntry(name));
        zip.write(bytes);
        zip.closeEntry();
    }

    // bounded reading: a damaged or hostile file can't exhaust memory
    private static Map<String, byte[]> entries(InputStream in, boolean headerOnly) throws IOException {
        Map<String, byte[]> entries = new HashMap<>();
        long total = 0;
        ZipInputStream zip = new ZipInputStream(in, StandardCharsets.UTF_8);
        for (ZipEntry entry; (entry = zip.getNextEntry()) != null; ) {
            String name = entry.getName();
            boolean wanted = name.equals(MAIN) || name.equals(THUMBNAIL) || !headerOnly && name.startsWith(FIGURES);
            if (!wanted || entry.isDirectory()) {
                continue;
            }
            byte[] bytes = zip.readNBytes(MAX_ENTRY + 1);
            if (bytes.length > MAX_ENTRY || (total += bytes.length) > MAX_TOTAL) {
                throw new IOException("LaTeX document exceeds storage limit");
            }
            entries.put(name, bytes);
        }
        return entries;
    }

    // ---- writing --------------------------------------------------------------------------

    static String tex(SavedPdfDocument saved, Map<String, byte[]> figures) {
        PdfDocument doc = saved.document();
        StringBuilder t = new StringBuilder();
        t.append("%!mathlab-pdf 1\n");
        t.append("%!id ").append(saved.id()).append('\n');
        t.append("%!name ").append(URLEncoder.encode(saved.name(), StandardCharsets.UTF_8)).append('\n');
        t.append("%!modified ").append(saved.modifiedAt().toEpochMilli()).append('\n');
        t.append("%!pages ").append(doc.pageCount()).append('\n');
        t.append("%!page ").append(saved.page()).append('\n');
        t.append("%!zoom ").append(saved.zoom()).append('\n');
        t.append(preamble());
        t.append("\\begin{document}\n");
        for (int page = 0; page < doc.pageCount(); page++) {
            t.append("\\begin{mlpage}\n");
            List<PdfDocument.Placement> items = doc.placements(page);
            // drawn in the exporter's order: pictures behind the text, the text, then the rest;
            // each keeps its index so reading restores the exact stacking order
            for (int i = 0; i < items.size(); i++) {
                if (behind(items.get(i))) {
                    placement(t, items.get(i), i, figures);
                }
            }
            t.append("\\mlbody{").append(spans(doc.body(page), figures)).append("}\n");
            for (int i = 0; i < items.size(); i++) {
                if (!behind(items.get(i))) {
                    placement(t, items.get(i), i, figures);
                }
            }
            t.append("\\end{mlpage}\n");
        }
        t.append("\\end{document}\n");
        return t.toString();
    }

    private static boolean behind(PdfDocument.Placement p) {
        return !p.isNote() && p.imageLayer() == PdfDocument.ImageLayer.BEHIND_TEXT;
    }

    private static void placement(StringBuilder t, PdfDocument.Placement p, int order, Map<String, byte[]> figures) {
        String geometry = num(p.x()) + "," + num(p.y()) + "," + num(p.width()) + "," + num(p.height());
        String layout = p.imageLayer().name() + "," + p.anchorMode().name() + "," + p.bodyAnchorOffset() + ","
                + p.noteStyle() + "," + p.noteSize() + "," + order;
        if (p.isNote()) {
            t.append("\\mlnote{").append(escape(p.id())).append("}{").append(geometry).append("}{").append(layout)
                    .append("}{").append(escape(p.noteText())).append("}{").append(spans(p.noteSpans(), figures)).append("}\n");
            return;
        }
        PdfMaterial m = p.material();
        String image = "";
        if (m.isGraph()) {
            String path = FIGURES + fileName(m.id()) + ".png";
            figures.putIfAbsent(path, m.imagePng());
            image = path + "," + m.imageWidth() + "," + m.imageHeight();
        }
        if (m.graphDefinition() != null) {
            t.append("\\mlgraph{").append(escape(m.id())).append("}{")
                    .append(base64(GraphDefinitionCodec.encode(m.graphDefinition()))).append("}\n");
        }
        String display = m.isGraph() ? "" : display(m.formula(), m.result());
        t.append("\\mlmaterial{").append(escape(p.id())).append("}{").append(geometry).append("}{").append(layout)
                .append("}{").append(escape(m.id())).append("}{").append(escape(m.title()))
                .append("}{").append(raw(m.formula())).append("}{").append(raw(m.result()))
                .append("}{").append(image).append("}{").append(safeRaw(display) ? display : "").append("}\n");
    }

    // what compiled LaTeX shows for a formula box: "x^2+1 = 2" (the editor draws its own)
    private static String display(String formula, String result) {
        String left = EquationDisplay.formula(formula, result);
        String right = EquationDisplay.answer(result);
        if (right.isBlank()) {
            return left.strip();
        }
        if (left.isBlank()) {
            return right.strip();
        }
        return left + " " + EquationDisplay.latexSeparator(formula, result) + " " + right;
    }

    static String spans(List<PdfDocument.NoteSpan> spans) {
        return spans(spans, null);
    }

    /**
     * Text runs as LaTeX commands. A picture's PNG goes into {@code figures} (its file beside main.tex);
     * without a map it is written into the command itself.
     */
    static String spans(List<PdfDocument.NoteSpan> spans, Map<String, byte[]> figures) {
        StringBuilder out = new StringBuilder();
        for (PdfDocument.NoteSpan s : spans) {
            String flags = (s.bold() ? "b" : "") + (s.italic() ? "i" : "") + (s.underline() ? "u" : "");
            if (s.structure() != null) {
                // \mlx: a structure mark (heading, title line, \begin, \item, \end, caption, contents), with an
                // environment's argument; \mld: drawn content (display formula, table, picture) with its
                // LaTeX. Numbers and contents aren't stored: they follow from the order, as in LaTeX. An \end
                // names what it closes, for LaTeX (the editor works it out itself).
                pdf_editor.domain.Structure kind = s.structure();
                boolean drawn = kind.isMath() || kind.isTable() || kind.isPicture();
                String last = kind.isPicture() ? picture(s.source(), figures)
                        : drawn || kind.takesArgument() ? raw(s.source()) : kind.isEnd() && s.number() != null
                        ? ("verbatim".equals(s.number()) ? "mlverbatim" : s.number()) : "";
                out.append(drawn ? "\\mld{" : "\\mlx{").append(escape(s.fontFamily())).append("}{").append(s.size())
                        .append("}{").append(flags).append("}{").append(s.structure().texName()).append("}{")
                        .append(last).append('}');
                continue;
            }
            out.append(s.isFormula() ? "\\mlm{" : "\\mls{").append(escape(s.fontFamily())).append("}{")
                    .append(s.size()).append("}{").append(flags).append("}{")
                    .append(s.isFormula() ? raw(s.math()) : escape(s.text())).append('}');
        }
        return out.toString();
    }

    // \includegraphics's argument: "[width=..bp,height=..bp]{figures/....png}", the PNG put beside main.tex
    private static String picture(String source, Map<String, byte[]> figures) {
        pdf_editor.domain.Picture picture;
        try {
            picture = pdf_editor.domain.Picture.decode(source);
        } catch (IllegalArgumentException unreadable) {
            return raw(source);
        }
        if (figures == null) {
            return "\\mlraw{" + base64(source) + "}";
        }
        byte[] png = picture.png();
        String path = FIGURES + "picture-" + UUID.nameUUIDFromBytes(png) + ".png";
        figures.putIfAbsent(path, png);
        return "[width=" + num(picture.width()) + "bp,height=" + num(picture.height()) + "bp]{" + path + "}";
    }

    private static final java.util.regex.Pattern GRAPHIC = java.util.regex.Pattern.compile(
            "\\[width=([0-9.]+)bp,height=([0-9.]+)bp]\\{(" + FIGURES + "[A-Za-z0-9_.-]+)}");

    // the inverse of picture()
    private static String pictureSource(String arg, Map<String, byte[]> files) throws IOException {
        if (arg.startsWith("\\mlraw{")) {
            return unraw(arg);
        }
        java.util.regex.Matcher m = GRAPHIC.matcher(arg);
        if (!m.matches()) {
            throw new IOException("Unreadable \\includegraphics " + arg);
        }
        byte[] png = files == null ? null : files.get(m.group(3));
        if (png == null) {
            throw new IOException("Picture " + m.group(3) + " is missing");
        }
        try {
            return new pdf_editor.domain.Picture(png, Float.parseFloat(m.group(1)), Float.parseFloat(m.group(2))).encode();
        } catch (IllegalArgumentException bad) {
            throw new IOException("Invalid picture " + m.group(3), bad);
        }
    }

    /** Plain text as LaTeX text: every special character escaped, layout characters as commands. */
    static String escape(String text) {
        StringBuilder out = new StringBuilder(text.length() + 16);
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            switch (c) {
                case '\\' -> out.append("\\textbackslash{}");
                case '{', '}', '$', '&', '#', '_', '%' -> out.append('\\').append(c);
                case '^' -> out.append("\\textasciicircum{}");
                case '~' -> out.append("\\textasciitilde{}");
                case '\n' -> out.append("\\mlnl{}");
                case '\t' -> out.append("\\mltab{}");
                case '\uFFFC' -> out.append("\\mlobj{}");
                default -> {
                    if (c < 32 || c == 127) {
                        out.append("\\mlchar{").append((int) c).append('}');
                    } else {
                        out.append(c);
                    }
                }
            }
        }
        return out.toString();
    }

    /** LaTeX written as is when it can sit safely inside {...}; otherwise base64 in \mlraw{...}. */
    static String raw(String latex) {
        return safeRaw(latex) ? latex : "\\mlraw{" + base64(latex) + "}";
    }

    private static boolean safeRaw(String latex) {
        if (latex.contains("%") || latex.contains("#") || latex.startsWith("\\mlraw{")) {
            return false;
        }
        int depth = 0;
        for (int i = 0; i < latex.length(); i++) {
            char c = latex.charAt(i);
            if (c == '\\') {
                if (i + 1 >= latex.length()) {
                    return false;   // a final backslash would swallow the closing brace
                }
                i++;
                continue;
            }
            if (c == '{') {
                depth++;
            } else if (c == '}' && --depth < 0) {
                return false;
            } else if (c == '\n' || c == '\r') {
                return false;
            }
        }
        return depth == 0;
    }

    private static String fileName(String id) {
        return id.matches("[A-Za-z0-9_-]{1,80}") ? id
                : "m" + UUID.nameUUIDFromBytes(id.getBytes(StandardCharsets.UTF_8));
    }

    private static String num(float value) {
        return new BigDecimal(Float.toString(value)).stripTrailingZeros().toPlainString();
    }

    private static String base64(String text) {
        return Base64.getEncoder().encodeToString(text.getBytes(StandardCharsets.UTF_8));
    }

    private static String unbase64(String text) throws IOException {
        try {
            return new String(Base64.getDecoder().decode(text), StandardCharsets.UTF_8);
        } catch (IllegalArgumentException bad) {
            throw new IOException("Damaged \\mlraw value", bad);
        }
    }

    // compiles with XeLaTeX; the editor only needs the command names
    private static String preamble() {
        float left = PdfDocument.BODY_LEFT + 7;
        float top = PdfDocument.BODY_TOP + 6;
        float width = PdfDocument.BODY_WIDTH - 14;
        return """
                \\documentclass{article}
                \\usepackage[paperwidth=%sbp,paperheight=%sbp,margin=0bp]{geometry}
                \\usepackage{fontspec}
                \\usepackage{amsmath,amssymb,amsthm}
                \\usepackage{graphicx}
                \\usepackage[normalem]{ulem}
                \\usepackage{float,multicol}
                \\usepackage[absolute,overlay]{textpos}
                \\setlength{\\TPHorizModule}{1bp}\\setlength{\\TPVertModule}{1bp}
                \\setlength{\\parindent}{0pt}
                \\pagestyle{empty}
                \\makeatletter
                %% Math Lab document commands. The editor reads these; LaTeX draws them.
                \\newcommand{\\ml@font}[2]{\\IfFontExistsTF{#1}{\\fontspec{#1}}{\\fontspec{TeX Gyre Termes}}%%
                  \\fontsize{#2bp}{1.2\\dimexpr#2bp\\relax}\\selectfont}
                \\newcommand{\\mls}[4]{{\\ml@font{#1}{#2}\\in@{b}{#3}\\ifin@\\bfseries\\fi
                  \\in@{i}{#3}\\ifin@\\itshape\\fi\\in@{u}{#3}\\ifin@\\uline{#4}\\else#4\\fi}}
                \\newcommand{\\mlm}[4]{{\\ml@font{#1}{#2}\\ensuremath{#4}}}
                %% ---- structure: \\mlx{font}{size}{style}{kind}{closes or argument} marks; \\mld{font}{size}{style}{kind}{latex} ----
                \\newcommand{\\mlx}[5]{\\def\\ml@closes{#5}\\ifcsname ml@x@#4\\endcsname\\csname ml@x@#4\\endcsname\\fi}
                %% document: title lines, abstract, contents
                \\def\\ml@x@title{\\par\\noindent}\\def\\ml@x@author{\\par\\noindent}\\def\\ml@x@date{\\par\\noindent}
                \\def\\ml@x@abstract{\\par\\begin{abstract}}
                \\def\\ml@x@tableofcontents{\\par\\tableofcontents}
                %% sections (article has no chapters or parts of its own here: they count by themselves)
                \\newcounter{mlpart}\\newcounter{mlchapter}
                \\def\\ml@x@part{\\par\\refstepcounter{mlpart}\\textbf{Part \\Roman{mlpart}}\\quad}
                \\def\\ml@x@chapter{\\par\\refstepcounter{mlchapter}\\textbf{\\arabic{mlchapter}}\\quad}
                \\def\\ml@x@section{\\par\\refstepcounter{section}\\textbf{\\thesection}\\quad}
                \\def\\ml@x@subsection{\\par\\refstepcounter{subsection}\\textbf{\\thesubsection}\\quad}
                \\def\\ml@x@subsubsection{\\par\\refstepcounter{subsubsection}\\textbf{\\thesubsubsection}\\quad}
                \\def\\ml@x@paragraph{\\par}
                %% lists
                \\def\\ml@x@itemize{\\par\\begin{itemize}}\\def\\ml@x@enumerate{\\par\\begin{enumerate}}
                \\def\\ml@x@description{\\par\\begin{description}}
                \\def\\ml@x@thebibliography{\\par\\begin{thebibliography}{99}}
                \\def\\ml@x@item{\\item}
                %% text blocks
                \\def\\ml@x@quote{\\par\\begin{quote}}\\def\\ml@x@quotation{\\par\\begin{quotation}}
                \\def\\ml@x@verse{\\par\\begin{verse}}\\def\\ml@x@center{\\par\\begin{center}}
                \\def\\ml@x@flushleft{\\par\\begin{flushleft}}\\def\\ml@x@flushright{\\par\\begin{flushright}}
                \\newenvironment{mlverbatim}{\\par\\ttfamily}{\\par}\\def\\ml@x@verbatim{\\begin{mlverbatim}}
                %% theorem-like (amsthm): one counter, numbered within sections
                \\newtheorem{theorem}{Theorem}[section]\\newtheorem{lemma}[theorem]{Lemma}
                \\newtheorem{proposition}[theorem]{Proposition}\\newtheorem{corollary}[theorem]{Corollary}
                \\theoremstyle{definition}\\newtheorem{definition}[theorem]{Definition}
                \\newtheorem{example}[theorem]{Example}\\newtheorem{remark}[theorem]{Remark}
                \\def\\ml@x@theorem{\\par\\begin{theorem}}\\def\\ml@x@lemma{\\par\\begin{lemma}}
                \\def\\ml@x@proposition{\\par\\begin{proposition}}\\def\\ml@x@corollary{\\par\\begin{corollary}}
                \\def\\ml@x@definition{\\par\\begin{definition}}\\def\\ml@x@example{\\par\\begin{example}}
                \\def\\ml@x@remark{\\par\\begin{remark}}\\def\\ml@x@proof{\\par\\begin{proof}}
                %% tables and figures: floats stay where they are (as [H]), centred; captions number by their float
                \\def\\ml@x@figure{\\par\\begin{figure}[H]\\centering}\\def\\ml@x@table{\\par\\begin{table}[H]\\centering}
                \\def\\ml@x@caption{\\par\\@ifundefined{@captype}{}{\\refstepcounter{\\@captype}%%
                  \\csname fnum@\\@captype\\endcsname: }}
                %% columns: a minipage of its width, multicols of its count (the last argument)
                \\def\\ml@x@minipage{\\par\\noindent\\begin{minipage}[t]{\\ml@closes}}
                \\def\\ml@x@multicols{\\par\\begin{multicols}{\\ml@closes}}
                %% the end of the innermost environment, named by the last argument
                \\def\\ml@x@end{\\expandafter\\end\\expandafter{\\ml@closes}}
                %% drawn content: display math, tables (the column spec and rows), pictures
                \\newcommand{\\mld}[5]{\\@ifundefined{ml@d@#4}{\\[#5\\]}{\\csname ml@d@#4\\endcsname{#5}}}
                \\@namedef{ml@d@displaymath}#1{\\[#1\\]}
                \\@namedef{ml@d@equation}#1{\\begin{equation}#1\\end{equation}}
                \\@namedef{ml@d@align*}#1{\\begin{align*}#1\\end{align*}}
                \\@namedef{ml@d@gather*}#1{\\begin{gather*}#1\\end{gather*}}
                \\@namedef{ml@d@tabular}#1{\\begin{tabular}#1\\end{tabular}}
                \\@namedef{ml@d@array}#1{\\[\\begin{array}#1\\end{array}\\]}
                \\@namedef{ml@d@includegraphics}#1{\\includegraphics#1}
                \\newcommand{\\mlnl}{\\newline}
                \\newcommand{\\mltab}{\\quad}
                \\newcommand{\\mlobj}{}
                \\newcommand{\\mlchar}[1]{}
                \\newcommand{\\mlraw}[1]{\\mbox{?}}
                \\newcommand{\\mlgraph}[2]{}
                \\def\\ml@geometry#1,#2,#3,#4\\relax{\\def\\ml@x{#1}\\def\\ml@y{#2}\\def\\ml@w{#3}\\def\\ml@h{#4}}
                \\def\\ml@image#1,#2,#3\\relax{\\def\\ml@file{#1}}
                \\newenvironment{mlpage}{\\null}{\\clearpage}
                \\newcommand{\\mlbody}[1]{\\begin{textblock*}{%sbp}(%sbp,%sbp)\\raggedright#1\\end{textblock*}}
                \\newcommand{\\mlnote}[5]{\\ml@geometry#2\\relax
                  \\begin{textblock*}{\\dimexpr\\ml@w bp-14bp\\relax}(\\dimexpr\\ml@x bp+7bp\\relax,\\dimexpr\\ml@y bp+6bp\\relax)%%
                  \\raggedright\\def\\ml@spans{#5}\\ifx\\ml@spans\\@empty#4\\else#5\\fi\\end{textblock*}}
                \\newcommand{\\mlmaterial}[9]{\\ml@geometry#2\\relax\\ml@image#8,,\\relax
                  \\begin{textblock*}{\\ml@w bp}(\\ml@x bp,\\ml@y bp)\\centering
                  \\ifx\\ml@file\\@empty\\resizebox{!}{0.45\\dimexpr\\ml@h bp\\relax}{$\\displaystyle#9$}%%
                  \\else\\includegraphics[width=\\ml@w bp,height=\\ml@h bp,keepaspectratio]{\\ml@file}\\fi
                  \\end{textblock*}}
                \\makeatother
                """.formatted(num(PdfDocument.PAGE_WIDTH), num(PdfDocument.PAGE_HEIGHT), num(width), num(left),
                num(top));
    }

    // ---- reading --------------------------------------------------------------------------

    private record Meta(UUID id, String name, Instant modified, int pages, int page, double zoom) {
    }

    private static Meta meta(String tex) throws IOException {
        Map<String, String> values = new HashMap<>();
        for (String line : tex.split("\n")) {
            if (!line.startsWith("%!")) {
                if (line.startsWith("\\documentclass")) {
                    break;
                }
                continue;
            }
            int space = line.indexOf(' ');
            if (space > 2) {
                values.put(line.substring(2, space), line.substring(space + 1).strip());
            }
        }
        try {
            if (!"1".equals(values.get("mathlab-pdf"))) {
                throw new IOException("Unsupported LaTeX document version");
            }
            Meta meta = new Meta(UUID.fromString(values.get("id")),
                    URLDecoder.decode(values.get("name"), StandardCharsets.UTF_8),
                    Instant.ofEpochMilli(Long.parseLong(values.get("modified"))),
                    Integer.parseInt(values.get("pages")), Integer.parseInt(values.get("page")),
                    Double.parseDouble(values.get("zoom")));
            if (meta.pages < 1 || meta.pages > 1000 || meta.name.isBlank() || meta.name.length() > 200
                    || meta.page < 0 || meta.page >= meta.pages || !Double.isFinite(meta.zoom)
                    || meta.zoom < 0.35 || meta.zoom > 3) {
                throw new IOException("Invalid LaTeX document header");
            }
            return meta;
        } catch (RuntimeException bad) {
            throw new IOException("Invalid LaTeX document header", bad);
        }
    }

    static SavedPdfDocument parse(String tex, Map<String, byte[]> files) throws IOException {
        Meta meta = meta(tex);
        int start = tex.indexOf("\\begin{document}");
        if (start < 0) {
            throw new IOException("LaTeX document has no \\begin{document}");
        }
        Reader r = new Reader(tex, start + "\\begin{document}".length());
        PdfDocument doc = new PdfDocument();
        Map<String, GraphDefinition> graphs = new HashMap<>();
        int page = 0;
        try {
            while (true) {
                r.skip();
                if (r.at("\\end{document}")) {
                    break;
                }
                r.expect("\\begin{mlpage}");
                if (page > 0) {
                    doc.addPage();
                }
                List<Object[]> placed = new ArrayList<>();   // {order, placement}
                while (true) {
                    r.skip();
                    if (r.at("\\end{mlpage}")) {
                        r.expect("\\end{mlpage}");
                        break;
                    }
                    String command = r.command();
                    switch (command) {
                        case "mlbody" -> doc.setBody(page, parseSpans(r.arg(), files));
                        case "mlgraph" -> {
                            String id = unescape(r.arg());
                            graphs.put(id, GraphDefinitionCodec.decode(unbase64(r.arg())));
                        }
                        case "mlnote" -> {
                            String id = unescape(r.arg());
                            float[] g = geometry(r.arg());
                            String[] layout = r.arg().split(",", -1);
                            String text = unescape(r.arg());
                            List<PdfDocument.NoteSpan> spans =   // a text box numbers on its own
                                    pdf_editor.domain.StructureNumbering.number(List.of(), parseSpans(r.arg(), files));
                            placed.add(new Object[]{Integer.parseInt(layout[5]), PdfDocument.Placement.restore(id, null,
                                    g[0], g[1], g[2], g[3], text, spans, Integer.parseInt(layout[3]),
                                    Integer.parseInt(layout[4]), PdfDocument.ImageLayer.valueOf(layout[0]),
                                    PdfDocument.AnchorMode.valueOf(layout[1]), Integer.parseInt(layout[2]))});
                        }
                        case "mlmaterial" -> {
                            String id = unescape(r.arg());
                            float[] g = geometry(r.arg());
                            String[] layout = r.arg().split(",", -1);
                            String materialId = unescape(r.arg());
                            String title = unescape(r.arg());
                            String formula = unraw(r.arg());
                            String result = unraw(r.arg());
                            String image = r.arg();
                            r.arg();   // display copy, for LaTeX only
                            byte[] png = null;
                            int width = 0;
                            int height = 0;
                            if (!image.isEmpty()) {
                                String[] parts = image.split(",", -1);
                                png = files.get(parts[0]);
                                if (png == null) {
                                    throw new IOException("Picture " + parts[0] + " is missing");
                                }
                                width = Integer.parseInt(parts[1]);
                                height = Integer.parseInt(parts[2]);
                            }
                            PdfMaterial material = PdfMaterial.restore(materialId, title, formula, result, png,
                                    width, height, graphs.get(materialId));
                            placed.add(new Object[]{Integer.parseInt(layout[5]), PdfDocument.Placement.restore(id,
                                    material, g[0], g[1], g[2], g[3], null, List.of(), Integer.parseInt(layout[3]),
                                    Integer.parseInt(layout[4]), PdfDocument.ImageLayer.valueOf(layout[0]),
                                    PdfDocument.AnchorMode.valueOf(layout[1]), Integer.parseInt(layout[2]))});
                        }
                        default -> throw new IOException("Unknown command \\" + command + " in the document");
                    }
                }
                placed.sort(Comparator.comparingInt(o -> (Integer) o[0]));
                for (Object[] item : placed) {
                    doc.add(page, (PdfDocument.Placement) item[1]);
                }
                page++;
            }
        } catch (RuntimeException bad) {
            throw new IOException("Invalid LaTeX document near character " + r.pos, bad);
        }
        if (page != meta.pages) {
            throw new IOException("LaTeX document page count mismatch");
        }
        List<List<PdfDocument.NoteSpan>> bodies = new ArrayList<>();
        for (int p = 0; p < doc.pageCount(); p++) {
            bodies.add(doc.body(p));
        }
        List<List<PdfDocument.NoteSpan>> numbered = pdf_editor.domain.StructureNumbering.numberPages(bodies);
        for (int p = 0; p < doc.pageCount(); p++) {
            doc.setBody(p, numbered.get(p));
        }
        try {
            return new SavedPdfDocument(meta.id, meta.name, meta.modified, doc, meta.page, meta.zoom);
        } catch (IllegalArgumentException bad) {
            throw new IOException("Invalid LaTeX document", bad);
        }
    }

    private static float[] geometry(String text) {
        String[] parts = text.split(",", -1);
        return new float[]{Float.parseFloat(parts[0]), Float.parseFloat(parts[1]),
                Float.parseFloat(parts[2]), Float.parseFloat(parts[3])};
    }

    static List<PdfDocument.NoteSpan> parseSpans(String text) throws IOException {
        return parseSpans(text, null);
    }

    /** Inverse of {@link #spans(List, Map)}; pictures are read from {@code files}. */
    static List<PdfDocument.NoteSpan> parseSpans(String text, Map<String, byte[]> files) throws IOException {
        Reader r = new Reader(text, 0);
        List<PdfDocument.NoteSpan> spans = new ArrayList<>();
        while (true) {
            r.skip();
            if (r.pos >= text.length()) {
                return spans;
            }
            String command = r.command();
            if (!List.of("mls", "mlm", "mlx", "mld").contains(command)) {
                throw new IOException("Unexpected \\" + command + " in text");
            }
            String family = unescape(r.arg());
            int size = Integer.parseInt(r.arg());
            String flags = r.arg();
            String content = r.arg();
            boolean bold = flags.contains("b");
            boolean italic = flags.contains("i");
            boolean underline = flags.contains("u");
            if (command.equals("mlx") || command.equals("mld")) {
                pdf_editor.domain.Structure kind = pdf_editor.domain.Structure.byTexName(content);
                String latex = r.arg();
                if (command.equals("mld")) {
                    spans.add(kind.isMath() ? PdfDocument.NoteSpan.display(unraw(latex), kind, size, family)
                            : PdfDocument.NoteSpan.block(kind, kind.isPicture() ? pictureSource(latex, files) :
                                    unraw(latex),
                            size, family));
                } else {
                    spans.add(PdfDocument.NoteSpan.label(kind, kind.takesArgument() ? unraw(latex) : null,
                            bold, italic, size, family));
                }
                continue;
            }
            spans.add(command.equals("mlm")
                    ? new PdfDocument.NoteSpan(PdfDocument.NoteSpan.FORMULA_CHAR, bold, italic, underline, size,
                    family, unraw(content))
                    : new PdfDocument.NoteSpan(unescape(content), bold, italic, underline, size, family));
        }
    }

    private static String unraw(String arg) throws IOException {
        if (arg.startsWith("\\mlraw{") && arg.endsWith("}")) {
            return unbase64(arg.substring(7, arg.length() - 1));
        }
        return arg;
    }

    /** Inverse of {@link #escape}. */
    static String unescape(String tex) throws IOException {
        StringBuilder out = new StringBuilder(tex.length());
        for (int i = 0; i < tex.length(); i++) {
            char c = tex.charAt(i);
            if (c != '\\') {
                out.append(c);
                continue;
            }
            if (i + 1 >= tex.length()) {
                throw new IOException("Stray backslash in text");
            }
            char next = tex.charAt(i + 1);
            if ("{}$&#_%".indexOf(next) >= 0) {
                out.append(next);
                i++;
                continue;
            }
            int end = i + 1;
            while (end < tex.length() && Character.isLetter(tex.charAt(end))) {
                end++;
            }
            String name = tex.substring(i + 1, end);
            if (name.equals("mlchar")) {
                int close = tex.indexOf('}', end);
                out.append((char) Integer.parseInt(tex.substring(end + 1, close)));
                i = close;
                continue;
            }
            if (!tex.startsWith("{}", end)) {
                throw new IOException("Unexpected \\" + name + " in text");
            }
            out.append(switch (name) {
                case "textbackslash" -> '\\';
                case "textasciicircum" -> '^';
                case "textasciitilde" -> '~';
                case "mlnl" -> '\n';
                case "mltab" -> '\t';
                case "mlobj" -> '\uFFFC';
                default -> throw new IOException("Unexpected \\" + name + " in text");
            });
            i = end + 1;
        }
        return out.toString();
    }

    /** Reads the commands {@link #tex} writes: names and brace-balanced arguments, skipping comments. */
    private static final class Reader {
        final String s;
        int pos;

        Reader(String s, int pos) {
            this.s = s;
            this.pos = pos;
        }

        void skip() {
            while (pos < s.length()) {
                char c = s.charAt(pos);
                if (Character.isWhitespace(c)) {
                    pos++;
                } else if (c == '%') {
                    while (pos < s.length() && s.charAt(pos) != '\n') {
                        pos++;
                    }
                } else {
                    return;
                }
            }
        }

        boolean at(String text) {
            return s.startsWith(text, pos);
        }

        void expect(String text) throws IOException {
            if (!at(text)) {
                throw new IOException("Expected " + text + " at character " + pos);
            }
            pos += text.length();
        }

        String command() throws IOException {
            if (pos >= s.length() || s.charAt(pos) != '\\') {
                throw new IOException("Expected a command at character " + pos);
            }
            int start = ++pos;
            while (pos < s.length() && Character.isLetter(s.charAt(pos))) {
                pos++;
            }
            return s.substring(start, pos);
        }

        String arg() throws IOException {
            if (pos >= s.length() || s.charAt(pos) != '{') {
                throw new IOException("Expected { at character " + pos);
            }
            int depth = 0;
            int start = pos + 1;
            for (int i = pos; i < s.length(); i++) {
                char c = s.charAt(i);
                if (c == '\\') {
                    i++;
                    continue;
                }
                if (c == '{') {
                    depth++;
                } else if (c == '}' && --depth == 0) {
                    pos = i + 1;
                    return s.substring(start, i);
                }
            }
            throw new IOException("Missing } after character " + start);
        }
    }

    /** For tests: the whole project as bytes. */
    byte[] bytes(SavedPdfDocument saved, byte[] thumbnail) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        write(out, saved, thumbnail);
        return out.toByteArray();
    }
}
