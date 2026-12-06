package pdf_editor.data_access;

import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.rendering.ImageType;
import org.apache.pdfbox.rendering.PDFRenderer;
import pdf_editor.rendering.InlineFormula;
import pdf_editor.rendering.TexArtwork;
import pdf_editor.rendering.TexTypesetter;

import javax.swing.SwingUtilities;
import java.awt.Graphics2D;
import java.awt.geom.AffineTransform;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;

/**
 * Typesets inline formulas with the bundled pdfTeX, run as a separate process (a crash or an endless
 * loop in TeX can never take the editor down). Formulas are compiled in batches on one background thread,
 * each as a tight PDF page whose exact box TeX writes to its log, and kept in a disk cache by content.
 * The engine is confined to the bundled tree: no shell escape, no reading or writing outside its folder.
 */
public final class PdfTexTypesetter implements TexTypesetter, AutoCloseable {
    /** Bump when the format, macro or colour changes: it is part of every cache key. */
    static final String VERSION = "3";
    private static final int GATHER_MS = 60;
    private static final int BATCH = 40;

    private final Path executable;
    private final PdfTexProcesses processes;
    private final Path texmf;
    private final Path work;
    private final Path cache;
    private final Consumer<Runnable> publish;
    private final Map<String, Artwork> ready = new ConcurrentHashMap<>();
    private final Set<String> failed = ConcurrentHashMap.newKeySet();
    private final Set<String> queued = ConcurrentHashMap.newKeySet();
    private final List<Runnable> listeners = new CopyOnWriteArrayList<>();
    private final AtomicBoolean drainScheduled = new AtomicBoolean();
    private final ExecutorService worker = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "pdftex-formulas");
        t.setDaemon(true);
        return t;
    });
    private volatile boolean broken;
    private boolean formatReady;

    /**
     * @param engineRoot the bundled tex-engine folder (windows/, macos/, texmf/)
     * @param work       where formats, scratch files and the cache live
     * @param publish    how results reach the UI thread (tests may run them directly)
     */
    PdfTexTypesetter(Path engineRoot, Path work, Consumer<Runnable> publish) throws IOException {
        this.executable = executable(engineRoot);
        this.texmf = engineRoot.resolve("texmf");
        this.work = work;
        this.cache = work.resolve("cache");
        this.publish = publish;
        if (!Files.isDirectory(texmf)) {
            throw new IOException("No texmf tree in " + engineRoot);
        }
        Files.createDirectories(cache);
        this.processes = new PdfTexProcesses(executable, texmf, work);
    }

    /**
     * The bundled engine, if this machine has one: system property {@code mathlab.texEngine}, environment
     * variable {@code MATHLAB_TEX_ENGINE}, or a {@code tex-engine} folder in or above the working directory.
     * Empty (formulas stay with JLaTeXMath) when none is found or the platform isn't supported.
     */
    public static Optional<PdfTexTypesetter> locate() {
        List<Path> candidates = new ArrayList<>();
        String property = System.getProperty("mathlab.texEngine");
        String env = System.getenv("MATHLAB_TEX_ENGINE");
        if (property != null && !property.isBlank()) {
            candidates.add(Path.of(property));
        }
        if (env != null && !env.isBlank()) {
            candidates.add(Path.of(env));
        }
        for (Path dir = Path.of(System.getProperty("user.dir")).toAbsolutePath(); dir != null && candidates.size() < 8;
             dir = dir.getParent()) {
            candidates.add(dir.resolve("tex-engine"));
        }
        Path work = workFolder();
        for (Path root : candidates) {
            if (!Files.isDirectory(root)) {
                continue;
            }
            try {
                return Optional.of(new PdfTexTypesetter(root, work, SwingUtilities::invokeLater));
            } catch (IOException | RuntimeException unusable) {
                System.err.println("TeX engine at " + root + " can't be used: " + unusable.getMessage());
            }
        }
        return Optional.empty();
    }

    /**
     * The platform's cache folder. No folder in the path may start with a dot: TeX's paranoid file
     * mode (which keeps formulas from writing anywhere else) refuses to write inside such folders.
     */
    static Path workFolder() {
        String override = System.getProperty("mathlab.texWork");
        if (override != null && !override.isBlank()) {
            return Path.of(override);
        }
        String os = System.getProperty("os.name", "").toLowerCase(Locale.ROOT);
        String home = System.getProperty("user.home");
        Path folder;
        if (os.contains("win") && System.getenv("LOCALAPPDATA") != null) {
            folder = Path.of(System.getenv("LOCALAPPDATA"), "MathLab", "tex");
        } else if (os.contains("mac")) {
            folder = Path.of(home, "Library", "Caches", "MathLab", "tex");
        } else {
            folder = Path.of(System.getProperty("java.io.tmpdir"), "mathlab-tex");
        }
        for (Path part : folder.toAbsolutePath()) {
            if (part.toString().startsWith(".")) {
                return Path.of(System.getProperty("java.io.tmpdir"), "mathlab-tex");
            }
        }
        return folder;
    }

    private static Path executable(Path root) throws IOException {
        String os = System.getProperty("os.name", "").toLowerCase(Locale.ROOT);
        Path exe;
        if (os.contains("win")) {
            exe = root.resolve("windows").resolve("pdftex.exe");
        } else if (os.contains("mac")) {
            exe = root.resolve("macos").resolve("pdftex");
        } else {
            throw new IOException("No bundled pdfTeX for " + os);
        }
        if (!Files.isRegularFile(exe)) {
            throw new IOException("Missing " + exe);
        }
        File file = exe.toFile();
        if (!file.canExecute() && !file.setExecutable(true)) {
            throw new IOException(exe + " isn't executable");
        }
        return exe;
    }

    // ---- TexTypesetter ---------------------------------------------------------------------

    @Override
    public TexArtwork artwork(String latex) {
        Artwork known = ready.get(latex);
        if (known != null || broken || failed.contains(latex)) {
            return known;
        }
        if (!acceptable(latex)) {
            failed.add(latex);
            return null;
        }
        if (queued.add(latex) && drainScheduled.compareAndSet(false, true)) {
            worker.execute(this::drain);
        }
        return null;
    }

    @Override
    public void addListener(Runnable listener) {
        listeners.add(listener);
    }

    /** Stops the background thread and the waiting pdfTeX. */
    @Override
    public void close() {
        worker.shutdownNow();
        processes.close();
    }

    /** Build the formats in the background now (first start only), so the first formula doesn't wait for it. */
    public void warmUp() {
        worker.execute(() -> {
            try {
                if (!ensureFormat()) {
                    broken = true;
                }
            } catch (IOException | RuntimeException problem) {
                System.err.println("TeX warm-up failed: " + problem.getMessage());
            }
        });
    }

    /*
     * TeX can read any file (as of TeX Live 2026 openin_any has no effect), so formulas that could reach
     * a file, write anything, or build such a command name in disguise never get to TeX. A formula needs
     * none of these. The format also switches the reading primitives off (see \mlsandbox), as a second wall.
     */
    private static final java.util.regex.Pattern FORBIDDEN = java.util.regex.Pattern.compile(
            "\\\\(input|endinput|include|includeonly|InputIfFileExists|IfFileExists|openin|openout|read|readline"
                    + "|write|immediate|closein|closeout|special|scantokens|csname|catcode|lccode|uccode|endlinechar"
                    + "|pdfprimitive|primitive|pdffiledump|pdfmdfivesum|pdffilesize|pdffilemoddate|pdfximage"
                    + "|pdfrefximage|pdfobj|pdfliteral|usepackage|RequirePackage|documentclass|makeatletter|makeatother"
                    + "|def|edef|gdef|xdef|let|futurelet|newcommand|renewcommand|providecommand|DeclareRobustCommand"
                    + "|newenvironment|renewenvironment|typeout|message|errmessage|mlsandbox|mlformula|batchmode"
                    + "|nonstopmode|scrollmode|errorstopmode)(?![A-Za-z])");

    /** Formulas TeX is given at all: balanced braces, no comments, no file or I/O commands. */
    static boolean acceptable(String latex) {
        if (latex == null || latex.isBlank() || latex.length() > 4000) {
            return false;
        }
        if (latex.contains("\\begin{document}") || latex.contains("\\end{document}")) {
            return false;
        }
        if (latex.contains("^^") || FORBIDDEN.matcher(latex).find()) {
            return false;
        }
        for (int i = 0; i < latex.length(); i++) {
            if (latex.charAt(i) < 32 && latex.charAt(i) != '\n' && latex.charAt(i) != '\t') {
                return false;
            }
        }
        int depth = 0;
        for (int i = 0; i < latex.length(); i++) {
            char c = latex.charAt(i);
            if (c == '\\') {
                i++;
                continue;
            }
            if (c == '%') {
                return false;
            }
            if (c == '{') {
                depth++;
            } else if (c == '}' && --depth < 0) {
                return false;
            }
        }
        return depth == 0;
    }

    // ---- worker ---------------------------------------------------------------------------

    private void drain() {
        try {
            Thread.sleep(GATHER_MS);
        } catch (InterruptedException stop) {
            Thread.currentThread().interrupt();
            return;
        }
        drainScheduled.set(false);
        List<String> batch = new ArrayList<>(queued);
        Map<String, Artwork> done = new LinkedHashMap<>();
        try {
            List<String> missing = new ArrayList<>();
            for (String latex : batch) {
                Artwork cached = fromCache(latex);
                if (cached != null) {
                    done.put(latex, cached);
                } else {
                    missing.add(latex);
                }
            }
            if (!missing.isEmpty()) {
                if (ensureFormat()) {
                    compileAll(missing, done);
                } else {
                    broken = true;
                }
            }
        } catch (IOException | RuntimeException problem) {
            System.err.println("TeX formulas failed: " + problem.getMessage());
        }
        publish.accept(() -> {
            ready.putAll(done);
            batch.forEach(queued::remove);
            if (!done.isEmpty()) {
                listeners.forEach(Runnable::run);
            }
        });
    }

    private void compileAll(List<String> formulas, Map<String, Artwork> done) throws IOException {
        for (int from = 0; from < formulas.size(); from += BATCH) {
            List<String> chunk = formulas.subList(from, Math.min(formulas.size(), from + BATCH));
            List<Artwork> compiled = compile(chunk);
            if (compiled != null) {
                for (int i = 0; i < chunk.size(); i++) {
                    done.put(chunk.get(i), compiled.get(i));
                }
                continue;
            }
            // one bad formula fails the whole run: find it by compiling the rest one by one
            for (String latex : chunk) {
                List<Artwork> single = chunk.size() > 1 ? compile(List.of(latex)) : null;
                if (single != null) {
                    done.put(latex, single.get(0));
                } else {
                    failed.add(latex);
                }
            }
        }
    }

    /** One pdfTeX run; null if TeX reported an error. */
    private List<Artwork> compile(List<String> formulas) throws IOException {
        StringBuilder tex = new StringBuilder("\\begin{document}\\mlsandbox\n");
        for (String latex : formulas) {
            tex.append("\\mlformula{").append(latex).append("}\n");
        }
        tex.append("\\end{document}\n");
        String job = processes.typeset("mlformula", tex);
        if (job == null) {
            return null;
        }
        try {
            return pages(formulas, work.resolve(job + ".pdf"), work.resolve(job + ".log"));
        } finally {
            processes.discard(job);
        }
    }

    // one artwork per formula: its page of the run's PDF and the box TeX logged for it
    private List<Artwork> pages(List<String> formulas, Path pdf, Path log) throws IOException {
        List<double[]> boxes = boxes(Files.readAllLines(log, StandardCharsets.ISO_8859_1));
        if (boxes.size() != formulas.size()) {
            return null;
        }
        List<Artwork> result = new ArrayList<>();
        try (PDDocument all = PDDocument.load(pdf.toFile())) {
            if (all.getNumberOfPages() != formulas.size()) {
                return null;
            }
            for (int i = 0; i < formulas.size(); i++) {
                byte[] page;
                try (PDDocument one = new PDDocument()) {
                    one.importPage(all.getPage(i));
                    ByteArrayOutputStream out = new ByteArrayOutputStream();
                    one.save(out);
                    page = out.toByteArray();
                }
                double[] box = boxes.get(i);
                toCache(formulas.get(i), page, box);
                result.add(new Artwork(box[0], box[1], box[2], page));
            }
        }
        return result;
    }

    private static List<double[]> boxes(List<String> log) {
        List<double[]> boxes = new ArrayList<>();
        for (String line : log) {
            if (!line.startsWith("MLFORMULA ")) {
                continue;
            }
            String[] p = line.substring(10).replace("pt", "").trim().split("\\s+");
            boxes.add(new double[]{Double.parseDouble(p[0]), Double.parseDouble(p[1]), Double.parseDouble(p[2])});
        }
        return boxes;
    }

    // First use only: the LaTeX format, then one with amsmath/amssymb/preview and the measuring macro.
    private synchronized boolean ensureFormat() throws IOException {
        if (formatReady) {
            return true;
        }
        Path stamp = work.resolve("format.version");
        String expected = VERSION + "|" + executable + "|" + texmf;
        if (Files.exists(work.resolve("mlformula.fmt")) && Files.exists(stamp)
                && Files.readString(stamp, StandardCharsets.UTF_8).equals(expected)) {
            return formatReady();
        }
        StringBuilder map = new StringBuilder();
        for (String part : List.of("cm", "cmextra", "symbols", "latxfont", "euler")) {
            Path file = texmf.resolve("fonts/map/dvips/amsfonts/" + part + ".map");
            if (Files.exists(file)) {
                map.append(Files.readString(file, StandardCharsets.ISO_8859_1)).append('\n');
            }
        }
        Files.writeString(work.resolve("pdftex.map"), map, StandardCharsets.ISO_8859_1);
        Files.writeString(work.resolve("mlformula.tex"), """
                \\documentclass{article}
                \\usepackage{amsmath,amssymb}
                \\usepackage[active,tightpage]{preview}
                \\setlength\\PreviewBorder{0pt}
                \\pagestyle{empty}
                \\pdfmapfile{=pdftex.map}
                \\nofiles
                \\newsavebox\\mlbox
                % load every font definition a formula may use now, so typesetting never reads a file later
                \\sbox\\mlbox{$\\mathrm{a}\\mathit{a}\\mathbf{a}\\mathsf{a}\\mathtt{a}\\mathcal{A}\\mathbb{A}%
                  \\boldsymbol{\\alpha}\\text{a\\textbf{b}\\textit{c}\\textsf{d}\\texttt{e}\\textsl{f}\\textsc{g}}%
                  \\scriptstyle a\\scriptscriptstyle a\\displaystyle\\sum\\int\\binom{a}{b}$}
                % one formula = one tight page in the text colour; its exact box goes to the log
                \\newcommand\\mlformula[1]{\\sbox\\mlbox{\\pdfliteral{0.122 0.188 0.282 rg 0.122 0.188 0.282 RG}$#1$}%
                  \\typeout{MLFORMULA \\the\\wd\\mlbox\\space\\the\\ht\\mlbox\\space\\the\\dp\\mlbox}%
                  \\begin{preview}\\usebox\\mlbox\\end{preview}}
                % second wall after the Java filter: no reading files once the document has begun
                \\makeatletter
                \\def\\ml@nofile{\\errmessage{File access is disabled in formulas}}
                \\newcommand\\mlsandbox{\\let\\input\\ml@nofile\\let\\@@input\\ml@nofile\\let\\@input\\ml@nofile
                  \\let\\openin\\ml@nofile\\let\\read\\ml@nofile\\let\\readline\\ml@nofile\\let\\openout\\ml@nofile
                  \\let\\pdfprimitive\\ml@nofile\\let\\pdffiledump\\ml@nofile\\let\\pdfmdfivesum\\ml@nofile
                  \\let\\pdffilesize\\ml@nofile\\let\\pdffilemoddate\\ml@nofile\\let\\pdfximage\\ml@nofile
                  \\let\\pdfobj\\ml@nofile}
                \\makeatother
                \\dump
                """, StandardCharsets.UTF_8);
        if (processes.run(List.of("-ini", "-etex", "-interaction=nonstopmode", "-jobname=pdflatex",
                "-progname=pdflatex", "pdflatex.ini")) != 0
                || processes.run(List.of("-ini", "-interaction=nonstopmode", "-jobname=mlformula",
                "&pdflatex", "mlformula.tex")) != 0
                || !Files.exists(work.resolve("mlformula.fmt"))) {
            System.err.println("Couldn't build the TeX formula format; see " + work.resolve("mlformula.log"));
            return false;
        }
        Files.writeString(stamp, expected, StandardCharsets.UTF_8);
        return formatReady();
    }

    // the formats exist: have a pdfTeX loaded and waiting, so the next batch skips TeX's start-up
    private boolean formatReady() throws IOException {
        formatReady = true;
        processes.prepare("mlformula");
        return true;
    }

    // ---- disk cache ------------------------------------------------------------------------

    private Artwork fromCache(String latex) throws IOException {
        String key = key(latex);
        Path pdf = cache.resolve(key + ".pdf");
        Path box = cache.resolve(key + ".box");
        if (!Files.exists(pdf) || !Files.exists(box)) {
            return null;
        }
        String[] p = Files.readString(box, StandardCharsets.UTF_8).trim().split(" ");
        return new Artwork(Double.parseDouble(p[0]), Double.parseDouble(p[1]), Double.parseDouble(p[2]),
                Files.readAllBytes(pdf));
    }

    private void toCache(String latex, byte[] pdf, double[] box) throws IOException {
        String key = key(latex);
        Files.write(cache.resolve(key + ".pdf"), pdf);
        Files.writeString(cache.resolve(key + ".box"), box[0] + " " + box[1] + " " + box[2], StandardCharsets.UTF_8);
    }

    private static String key(String latex) {
        try {
            MessageDigest sha = MessageDigest.getInstance("SHA-256");
            return HexFormat.of().formatHex(sha.digest((VERSION + "\n" + latex).getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException impossible) {
            throw new IllegalStateException(impossible);
        }
    }

    // ---- artwork ---------------------------------------------------------------------------

    /** One compiled formula: its TeX box and a one-page PDF drawn as vectors (export) or a cached raster (screen). */
    static final class Artwork implements TexArtwork {
        private static final int RASTERS = 6;
        private final double width;
        private final double height;
        private final double depth;
        private final byte[] pdf;
        private PDDocument document;
        private PDFRenderer renderer;
        private final Map<Integer, BufferedImage> rasters = new LinkedHashMap<>(8, 0.75f, true) {
            @Override
            protected boolean removeEldestEntry(Map.Entry<Integer, BufferedImage> eldest) {
                return size() > RASTERS;
            }
        };

        Artwork(double width, double height, double depth, byte[] pdf) {
            this.width = width;
            this.height = height;
            this.depth = depth;
            this.pdf = pdf;
        }

        @Override
        public double width() {
            return width;
        }

        @Override
        public double height() {
            return height;
        }

        @Override
        public double depth() {
            return depth;
        }

        @Override
        public synchronized void paint(Graphics2D g, float x, float top, float scale) {
            Graphics2D c = (Graphics2D) g.create();
            try {
                open();
                c.translate(x, top);
                if (Boolean.TRUE.equals(g.getRenderingHint(InlineFormula.VECTOR_OUTPUT))) {
                    renderer.renderPageToGraphics(0, c, scale);   // vector shapes, for PDF export
                    return;
                }
                // on screen: a raster at the device resolution, reused while the zoom stays the same
                AffineTransform t = c.getTransform();
                double device = Math.max(1e-3, Math.hypot(t.getScaleX(), t.getShearY()));
                int bucket = (int) Math.round(scale * device * 20);   // 1/20 steps of pixel scale
                float pixelScale = Math.max(0.05f, bucket / 20f);
                BufferedImage image = rasters.get(bucket);
                if (image == null) {
                    image = renderer.renderImage(0, pixelScale, ImageType.ARGB);
                    rasters.put(bucket, image);
                }
                c.scale(scale / pixelScale, scale / pixelScale);
                c.drawImage(image, 0, 0, null);
            } catch (IOException damaged) {
                // a damaged cache entry draws nothing rather than breaking the page
            } finally {
                c.dispose();
            }
        }

        private void open() throws IOException {
            if (document == null) {
                document = PDDocument.load(pdf);
                renderer = new PDFRenderer(document);
            }
        }
    }
}
