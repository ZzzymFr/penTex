package data_access;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

/** Locates the per-user store, carrying existing data forward on first use. */
public final class UserDataDirectory {
    private UserDataDirectory() {
    }

    public static Path forStore(String store) {
        return forStore(Path.of(System.getProperty("user.home")), store);
    }

    static Path forStore(Path home, String store) {
        Path destination = home.resolve(".pentex").resolve(store);
        Path legacy = home.resolve(".mathlab").resolve(store);
        if (Files.isDirectory(destination) || !Files.isDirectory(legacy)) {
            return destination;
        }
        try {
            Files.createDirectories(destination.getParent());
            return Files.move(legacy, destination);
        } catch (IOException failure) {
            // Another instance may have completed the move.
            if (Files.isDirectory(destination)) {
                return destination;
            }
            System.err.println("penTex could not move " + legacy + " to " + destination
                    + ". Using " + legacy + " (" + failure.getMessage() + ")");
            return legacy;
        }
    }
}
