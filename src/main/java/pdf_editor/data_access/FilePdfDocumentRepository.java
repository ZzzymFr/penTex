package pdf_editor.data_access;

import data_access.UserDataDirectory;
import pdf_editor.domain.SavedPdfDocument;
import pdf_editor.use_case.PdfDocumentRepository;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.DataInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;


/**
 * Local storage with atomic replacement, separate recovery draft, and header-only listing.
 * Documents are saved as LaTeX projects (main.tex + figures, see {@link TexDocumentCodec});
 * files saved by older versions in the binary format still open.
 */
public final class FilePdfDocumentRepository implements PdfDocumentRepository {
    private static final long MAX_FILE_BYTES = 256L * 1024 * 1024;
    private final Path directory;
    private final PdfDocumentCodec codec = new PdfDocumentCodec();
    private final TexDocumentCodec tex = new TexDocumentCodec();

    public FilePdfDocumentRepository(Path directory) {
        this.directory = Objects.requireNonNull(directory);
    }

    public static Path defaultDirectory() {
        return UserDataDirectory.forStore("pdf-documents");
    }

    private Path named(UUID id) {
        return directory.resolve(Objects.requireNonNull(id) + ".mlpdf");
    }

    private Path recovery() {
        return directory.resolve("last-session.recovery");
    }

    @Override
    public synchronized List<Summary> list() throws IOException {
        if (!Files.isDirectory(directory)) {
            return List.of();
        }
        List<Summary> results = new ArrayList<>();
        try (var paths = Files.newDirectoryStream(directory, "*.mlpdf")) {
            for (Path file : paths) {
                try {
                    var h = header(file);
                    if (!file.getFileName().equals(named(h.id()).getFileName())) {
                        continue;
                    }
                    results.add(new Summary(h.id(), h.name(), h.modified(), h.pages(), h.thumbnail()));
                } catch (IOException | IllegalArgumentException malformed) {
                    // Corrupt saves cannot prevent other documents from appearing.
                }
            }
        }
        return List.copyOf(results);
    }

    @Override
    public synchronized SavedPdfDocument open(UUID id) throws IOException {
        SavedPdfDocument saved = read(named(id));
        if (!id.equals(saved.id())) {
            throw new IOException("PDF document ID mismatch");
        }
        return saved;
    }

    @Override
    public synchronized void save(SavedPdfDocument doc, byte[] thumbnail) throws IOException {
        write(named(doc.id()), doc, thumbnail);
    }

    @Override
    public synchronized Optional<SavedPdfDocument> recover() throws IOException {
        return Files.exists(recovery()) ? Optional.of(read(recovery())) : Optional.empty();
    }

    @Override
    public synchronized void saveRecovery(SavedPdfDocument doc) throws IOException {
        write(recovery(), doc, null);
    }

    @Override
    public synchronized SavedPdfDocument rename(UUID id, String name, java.time.Instant modifiedAt) throws IOException {
        SavedPdfDocument old = open(id);
        byte[] thumbnail = header(named(id)).thumbnail();
        SavedPdfDocument renamed = new SavedPdfDocument(id, name, modifiedAt, old.document(), old.page(), old.zoom());
        write(named(id), renamed, thumbnail);
        return renamed;
    }

    @Override
    public synchronized void delete(UUID id) throws IOException {
        Files.delete(named(id));
    }

    private DataInputStream input(Path file) throws IOException {
        if (Files.size(file) > MAX_FILE_BYTES) {
            throw new IOException("PDF save exceeds storage limit");
        }
        return new DataInputStream(new BufferedInputStream(Files.newInputStream(file)));
    }

    private SavedPdfDocument read(Path file) throws IOException {
        try (DataInputStream in = input(file)) {
            return latex(file) ? tex.read(in) : codec.read(in);
        }
    }

    private PdfDocumentCodec.Header header(Path file) throws IOException {
        try (DataInputStream in = input(file)) {
            return latex(file) ? tex.header(in) : codec.header(in);
        }
    }

    // LaTeX projects are zip files ("PK\3\4"); older saves start with the binary format's magic number
    private static boolean latex(Path file) throws IOException {
        try (InputStream in = Files.newInputStream(file)) {
            byte[] head = in.readNBytes(4);
            return head.length == 4 && head[0] == 'P' && head[1] == 'K' && head[2] == 3 && head[3] == 4;
        }
    }

    private void write(Path target, SavedPdfDocument document, byte[] thumbnail) throws IOException {
        Files.createDirectories(directory);
        Path temp = Files.createTempFile(directory, "pdf-", ".tmp");
        try {
            try (OutputStream out = new BufferedOutputStream(Files.newOutputStream(temp))) {
                tex.write(out, document, thumbnail);
            }
            if (Files.size(temp) > MAX_FILE_BYTES) {
                throw new IOException("PDF save exceeds storage limit");
            }
            try {
                Files.move(temp, target, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
            } catch (AtomicMoveNotSupportedException unsupported) {
                Files.move(temp, target, StandardCopyOption.REPLACE_EXISTING);
            }
        } finally {
            Files.deleteIfExists(temp);
        }
    }
}
