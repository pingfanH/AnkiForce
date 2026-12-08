package ankiforce.pingfanh.top;

import static org.junit.Assert.*;
import java.io.File;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

public class RootMediaTest {
    @Rule public final TemporaryFolder temp = new TemporaryFolder();

    private int read(File directory, String name, File output) throws Exception {
        String script = RootMedia.READ.replace("/system/bin/readlink", "readlink").replace("/system/bin/cat", "cat");
        Process process = new ProcessBuilder("sh", "-c", script).redirectOutput(output).start();
        try (OutputStream stdin = process.getOutputStream()) {
            stdin.write((directory.getCanonicalPath() + "\n" + name + "\n").getBytes(StandardCharsets.UTF_8));
        }
        return process.waitFor();
    }

    @Test public void readsExactBytesFromTheChosenDirectoryAndRejectsSymlinks() throws Exception {
        File dir = temp.newFolder("媒体 ' $5"), output = temp.newFile();
        File media = new File(dir, "a ' $x.wav");
        byte[] bytes = {0, 1, 10, 13, -1};
        Files.write(media.toPath(), bytes);
        assertEquals(0, read(dir, media.getName(), output));
        assertArrayEquals(bytes, Files.readAllBytes(output.toPath()));
        Files.createSymbolicLink(new File(dir, "link.wav").toPath(), temp.newFile().toPath());
        assertNotEquals(0, read(dir, "link.wav", output));
        assertNotEquals(0, read(dir, "missing", output));
    }

    @Test public void invalidNamesFailBeforeStartingSu() {
        for (String name : new String[]{"../other", "/other", "a\nb", "a\rb", "a\0b"}) {
            assertThrows(java.io.IOException.class, () -> RootMedia.readFile("/data/media", name, temp.getRoot()));
        }
        assertFalse(RootMedia.validLine("dir\nother"));
    }

    @Test public void restartNeedsRootAndTargetsAnkiLauncherInOwnProfile() throws Exception {
        for (int profile : new int[]{0, 10}) {
            String script = RootMedia.restartCommand(profile * 100000 + 10423)
                    .replace("/system/bin/id", "test_id").replace("/system/bin/am", "/usr/bin/env echo");
            for (int caller : new int[]{10423, 0}) {
                Process process = new ProcessBuilder("sh", "-c", "test_id() { echo " + caller + "; }\n" + script).start();
                String out = new String(process.getInputStream().readAllBytes(), StandardCharsets.UTF_8).trim();
                assertEquals(caller == 0 ? 0 : 4, process.waitFor());
                assertEquals(caller == 0 ? "start -S -W --user " + profile
                        + " -a android.intent.action.MAIN -c android.intent.category.LAUNCHER -p com.ichi2.anki" : "", out);
            }
        }
    }

    @Test public void wakingAnkiOnlyRequestsTheDeckMimeTypeInTheCallersProfile() {
        for (int profile : new int[]{0, 10}) {
            String command = RootMedia.wakeAnkiCommand(profile * 100000 + 10423);
            assertEquals("exec /system/bin/content gettype --user " + profile
                    + " --uri content://com.ichi2.anki.flashcards/decks", command.split("\n")[1]);
        }
    }
}
