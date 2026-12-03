package ankiforce.pingfanh.top;

import static org.junit.Assert.*;

import java.io.ByteArrayInputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

public class ImportedMediaTest {
    @Rule public final TemporaryFolder temp = new TemporaryFolder();

    @Test public void validMediaNamesPreserveOriginalSpellingAndStayInsideTheDirectory() {
        for (String name : new String[]{"发音 1.mp3", "_myfont.woff2", "a#b.wav"}) assertTrue(ImportedMedia.validName(name));
        for (String name : new String[]{"", "..", ".", "../f", "/a", "a\\b", "a\0b"}) assertFalse(ImportedMedia.validName(name));
    }

    @Test public void replacingAFileIsAtomicEvenIfTheProviderStopsSendingData() throws IOException {
        File root = temp.newFolder("media"), cache = temp.newFolder("cache");
        String name = "发音 1.mp3";
        ImportedMedia.copy(root, cache, name, new ByteArrayInputStream(new byte[]{1, 2}));
        InputStream broken = new InputStream() {
            @Override public int read() throws IOException { throw new IOException("Provider closed"); }
        };
        assertThrows(IOException.class, () -> ImportedMedia.copy(root, cache, name, broken));
        assertArrayEquals(new byte[]{1, 2}, Files.readAllBytes(new File(root, name).toPath()));
        ImportedMedia.copy(root, cache, name, new ByteArrayInputStream(new byte[]{3}));
        assertArrayEquals(new byte[]{3}, Files.readAllBytes(new File(root, name).toPath()));
        assertArrayEquals(new String[0], cache.list());
    }
}
