package ankiforce.pingfanh.top;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;

final class ImportedMedia {
    static boolean validName(String name) {
        return name != null && !name.isEmpty() && !name.equals(".") && !name.equals("..")
                && name.indexOf('/') < 0 && name.indexOf('\\') < 0 && name.indexOf('\0') < 0;
    }

    static void copy(File directory, File cache, String name, InputStream input) throws IOException {
        if (!validName(name)) throw new IOException("Invalid filename");
        Path temp = Files.createTempFile(cache.toPath(), "anki-media-", ".tmp");
        try {
            Files.copy(input, temp, StandardCopyOption.REPLACE_EXISTING);
            Path destination = Files.createDirectories(directory.toPath()).resolve(name);
            Files.move(temp, destination, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
        } finally {
            Files.deleteIfExists(temp);
        }
    }
}
