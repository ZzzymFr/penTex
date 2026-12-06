package pdf_editor.data_access;

import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.TimeUnit;

/**
 * Starts the bundled pdfTeX, confined to its own tree, in one work folder. To hide TeX's start-up (loading
 * the format and fonts is most of a short run), one process is started ahead of time and waits on its
 * standard input; a job then only has to name its source file. TeX can't be reset after a document, so
 * each spare runs one job and a fresh one is started right after. If the spare is gone, a job starts cold.
 */
final class PdfTexProcesses implements AutoCloseable {
    private static final long TIMEOUT_SECONDS = 20;
    private static final String SPARE_DRIVER = "mlspare.tex";

    private final Path executable;
    private final Path texmf;
    private final Path work;
    /** Unique per app instance, so two instances sharing the work folder never write the same files. */
    private final String prefix = "mljob-" + ProcessHandle.current().pid() + "-";
    private int jobs;
    private Spare spare;
    private boolean closed;
    private final Thread shutdown = new Thread(this::close, "pdftex-shutdown");

    private record Spare(Process process, String job, String format) {
    }

    PdfTexProcesses(Path executable, Path texmf, Path work) {
        this.executable = executable;
        this.texmf = texmf;
        this.work = work;
        Runtime.getRuntime().addShutdownHook(shutdown);
    }

    /** One cold run in the work folder (format building); the exit code, or -1 if it was killed. */
    int run(List<String> arguments) throws IOException {
        List<String> command = new ArrayList<>(List.of(executable.toString()));
        command.addAll(arguments);
        ProcessBuilder builder = confined(new ProcessBuilder(command))
                .redirectErrorStream(true).redirectOutput(work.resolve("engine.out").toFile());
        return await(builder.start());
    }

    /**
     * Typesets {@code source} with {@code format}. Returns the job name, whose {@code .pdf} and {@code .log}
     * are in the work folder (remove them with {@link #discard}), or null if TeX failed.
     */
    synchronized String typeset(String format, CharSequence source) throws IOException {
        Spare ready = spare;
        spare = null;
        boolean warm = ready != null && ready.process.isAlive() && ready.format.equals(format);
        if (ready != null && !warm) {
            ready.process.destroyForcibly();
            discard(ready.job);
        }
        String job = warm ? ready.job : nextJob();
        Files.writeString(work.resolve(job + ".tex"), source, StandardCharsets.UTF_8);
        int exit;
        if (warm) {
            exit = request(ready.process, job);
        } else {
            exit = await(confined(new ProcessBuilder(executable.toString(), "-fmt=" + format,
                    "-interaction=batchmode", "-halt-on-error", "-no-shell-escape", "-jobname=" + job, job + ".tex"))
                    .redirectErrorStream(true).redirectOutput(ProcessBuilder.Redirect.DISCARD).start());
        }
        prepare(format);   // the next job's process starts loading while this one's results are read
        if (exit == 0 && Files.exists(work.resolve(job + ".pdf"))) {
            return job;
        }
        discard(job);
        return null;
    }

    /** Removes a finished job's files. */
    void discard(String job) {
        for (String ext : List.of(".pdf", ".log", ".tex")) {
            try {
                Files.deleteIfExists(work.resolve(job + ext));
            } catch (IOException stillOpen) { /* next start */ }
        }
    }

    /** Starts a process for {@code format} that waits for its job, unless one is waiting already. */
    synchronized void prepare(String format) throws IOException {
        if (closed || spare != null && spare.process.isAlive() && spare.format.equals(format)) {
            return;
        }
        if (spare != null) {
            spare.process.destroyForcibly();
        }
        Path driver = work.resolve(SPARE_DRIVER);
        // reading the terminal needs scroll mode; the job itself runs in batch mode like a cold one
        String text = "\\read16 to\\mlnext \\batchmode \\input{\\mlnext}\n";
        if (!Files.exists(driver) || !Files.readString(driver, StandardCharsets.UTF_8).equals(text)) {
            Files.writeString(driver, text, StandardCharsets.UTF_8);
        }
        String job = nextJob();
        Process process = confined(new ProcessBuilder(executable.toString(), "-fmt=" + format,
                "-interaction=scrollmode", "-halt-on-error", "-no-shell-escape", "-jobname=" + job, SPARE_DRIVER))
                .redirectErrorStream(true).redirectOutput(ProcessBuilder.Redirect.DISCARD).start();
        spare = new Spare(process, job, format);
    }

    /** Stops the waiting process. Also runs at JVM exit; if the app dies, the spare reads end-of-input and quits. */
    @Override
    public synchronized void close() {
        closed = true;
        if (spare != null) {
            spare.process.destroyForcibly();
            discard(spare.job);
            spare = null;
        }
        if (Thread.currentThread() != shutdown) {
            try {
                Runtime.getRuntime().removeShutdownHook(shutdown);
            } catch (IllegalStateException exiting) { /* fine */ }
        }
    }

    /** The process waiting for the next job, if any (for tests). */
    synchronized java.util.Optional<Process> waiting() {
        return spare == null ? java.util.Optional.empty() : java.util.Optional.of(spare.process);
    }

    private String nextJob() {
        return prefix + (++jobs);
    }

    private static int request(Process process, String job) {
        try (OutputStream in = process.getOutputStream()) {
            in.write((job + ".tex\n").getBytes(StandardCharsets.UTF_8));
        } catch (IOException gone) {
            process.destroyForcibly();
            return -1;
        }
        return await(process);
    }

    // killed if it runs too long
    private static int await(Process process) {
        try {
            if (!process.waitFor(TIMEOUT_SECONDS, TimeUnit.SECONDS)) {
                process.destroyForcibly();
                return -1;
            }
            return process.exitValue();
        } catch (InterruptedException stop) {
            process.destroyForcibly();
            Thread.currentThread().interrupt();
            return -1;
        }
    }

    // the work folder, and only the bundled tree: no system TeX, no font generation, writes kept local
    private ProcessBuilder confined(ProcessBuilder builder) {
        builder.directory(work.toFile());
        Map<String, String> env = builder.environment();
        env.keySet().removeIf(key -> {
            String k = key.toUpperCase(Locale.ROOT);
            return k.startsWith("TEX") || k.startsWith("MKTEX") || k.startsWith("OPENIN") || k.startsWith("OPENOUT");
        });
        String tree = slashes(texmf);
        String here = slashes(work);
        env.put("TEXMFCNF", tree + "/web2c");
        env.put("TEXMF", tree);
        env.put("TEXMFDIST", tree);
        for (String empty : List.of("TEXMFLOCAL", "TEXMFHOME", "TEXMFSYSCONFIG", "TEXMFCONFIG", "TEXMFAUXTREES")) {
            env.put(empty, "");
        }
        env.put("TEXMFVAR", here + "/var");
        env.put("TEXMFSYSVAR", here + "/var");
        env.put("TEXFORMATS", here);
        for (String off : List.of("MKTEXTFM", "MKTEXPK", "MKTEXFMT", "MKTEXMF")) {
            env.put(off, "0");
        }
        env.put("openout_any", "p");   // writes stay in the work folder (reading is guarded by the caller)
        return builder;
    }

    private static String slashes(Path path) {
        return path.toAbsolutePath().toString().replace('\\', '/');
    }
}
