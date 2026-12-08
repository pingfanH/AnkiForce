package ankiforce.pingfanh.top;

import java.io.File;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;

/** Runs fixed commands through the user's installed superuser manager. */
final class RootMedia {
    private static final String REQUIRE_ROOT = "[ \"$(/system/bin/id -u)\" = 0 ] || exit 4\n";
    private static final String ENTER = "IFS= read -r dir || exit 2\ncd -P \"$dir\" || exit 3\n";
    private static final String CHECK = REQUIRE_ROOT + ENTER
            + "[ -r . ] && [ -x . ] && pwd -P\n";
    static final String LIST = REQUIRE_ROOT + ENTER + "exec /system/bin/find . -mindepth 1 -maxdepth 1 -type d -print0\n";
    static final String READ = ENTER
            + "IFS= read -r name || exit 2\n"
            + "[ \"$(pwd -P)\" = \"$dir\" ] || exit 3\n"
            + "[ -f \"./$name\" ] && [ ! -L \"./$name\" ] || exit 3\n"
            + "exec < \"./$name\" || exit 3\n"
            + "[ -f /proc/self/fd/0 ] && [ \"$(/system/bin/readlink /proc/self/fd/0)\" = \"${dir%/}/$name\" ] || exit 3\n"
            + "exec /system/bin/cat\n";

    static boolean validLine(String value) {
        return value != null && !value.isEmpty() && value.indexOf('\n') < 0
                && value.indexOf('\r') < 0 && value.indexOf('\0') < 0;
    }

    private static String text(String script, String input, File cache) throws IOException {
        return text(script, input, cache, 90);
    }

    private static String text(String script, String input, File cache, int timeoutSeconds) throws IOException {
        File result = File.createTempFile("anki-root-", ".tmp", cache);
        try {
            run(script, input, result, timeoutSeconds);
            return new String(Files.readAllBytes(result.toPath()), StandardCharsets.UTF_8).trim();
        } finally { Files.deleteIfExists(result.toPath()); }
    }

    static boolean authorized(File cache) throws IOException {
        return "0".equals(text("exec /system/bin/id -u", "", cache));
    }

    static String firstMediaDirectory(List<String> candidates, File cache) throws IOException {
        StringBuilder input = new StringBuilder();
        for (String path : candidates) if (validLine(path) && path.startsWith("/")) input.append(path).append('\n');
        String path = text("while IFS= read -r d; do\n"
                + "  if [ -d \"$d\" ] && [ -r \"$d\" ] && [ -x \"$d\" ]; then cd -P \"$d\" && pwd -P; exit; fi\n"
                + "done", input.toString(), cache);
        return validLine(path) && path.startsWith("/") ? path : null;
    }

    static void allowReviewOverlay(File cache) throws IOException {
        int user = android.os.Process.myUid() / 100000;
        text(REQUIRE_ROOT + "exec /system/bin/cmd appops set --user " + user
                + " ankiforce.pingfanh.top SYSTEM_ALERT_WINDOW allow", "", cache, 6);
    }

    static void allowBackgroundReview(File cache) throws IOException {
        text(REQUIRE_ROOT + "exec /system/bin/cmd deviceidle whitelist +" + BuildConfig.APPLICATION_ID, "", cache, 6);
    }

    static String wakeAnkiCommand(int uid) {
        // Asking the provider for its deck MIME type starts its process without opening a task.
        return REQUIRE_ROOT + "exec /system/bin/content gettype --user " + uid / 100000
                + " --uri content://com.ichi2.anki.flashcards/decks";
    }

    static boolean wakeAnki(File cache) throws IOException {
        String result = text(wakeAnkiCommand(android.os.Process.myUid()), "", cache, 6);
        return result.endsWith("vnd.android.cursor.dir/vnd.com.ichi2.anki.deck");
    }

    static String restartCommand(int uid) {
        // Android assigns each user a range of 100000 UIDs, including managed profiles.
        int user = uid / 100000;
        return REQUIRE_ROOT + "exec /system/bin/am start -S -W --user " + user
                + " -a android.intent.action.MAIN -c android.intent.category.LAUNCHER -p " + AnkiDroid.PACKAGE;
    }

    static void restartAnki(File cache) throws IOException {
        String output = text(restartCommand(android.os.Process.myUid()), "", cache);
        if (!java.util.Arrays.asList(output.split("\\r?\\n")).contains("Status: ok")) {
            throw new MediaFiles.Failure(R.string.anki_start_not_confirmed);
        }
    }

    static String configuredCollection(String prefsFile, File cache) throws IOException {
        if (!validLine(prefsFile)) return null;
        String line = text("IFS= read -r file || exit 2\n"
                + "exec /system/bin/sed -n 's@^[[:space:]]*<string name=\"deckPath\">\\([^<]*\\)</string>[[:space:]]*$@\\1@p' \"$file\"",
                prefsFile + "\n", cache);
        if (line.isEmpty()) return null;
        try {
            org.xmlpull.v1.XmlPullParser xml = android.util.Xml.newPullParser();
            xml.setInput(new java.io.StringReader("<path>" + line + "</path>"));
            xml.nextTag();
            return xml.nextText();
        } catch (org.xmlpull.v1.XmlPullParserException e) { return null; }
    }

    static String checkDirectory(String path, File cache) throws IOException {
        if (!validLine(path) || !path.startsWith("/")) throw new MediaFiles.Failure(R.string.absolute_path_required);
        File result = File.createTempFile("anki-dir-", ".tmp", cache);
        try {
            run(CHECK, path + "\n", result);
            String canonical = new String(Files.readAllBytes(result.toPath()), StandardCharsets.UTF_8);
            if (canonical.endsWith("\n")) canonical = canonical.substring(0, canonical.length() - 1);
            if (!validLine(canonical) || !canonical.startsWith("/")) throw new MediaFiles.Failure(R.string.root_invalid_directory);
            return canonical;
        } finally { Files.deleteIfExists(result.toPath()); }
    }

    static File readFile(String directory, String name, File cache) throws IOException {
        if (!validLine(directory) || !directory.startsWith("/") || !validLine(name) || !ImportedMedia.validName(name)) {
            throw new MediaFiles.Failure(R.string.invalid_media_path);
        }
        File file = File.createTempFile("anki-play-", ".tmp", cache);
        try {
            run(READ, directory + "\n" + name + "\n", file);
            return file;
        } catch (IOException | RuntimeException e) {
            Files.deleteIfExists(file.toPath());
            throw e;
        }
    }

    static List<String> directories(String path, File cache) throws IOException {
        if (!validLine(path) || !path.startsWith("/")) throw new MediaFiles.Failure(R.string.absolute_path_required);
        File result = File.createTempFile("anki-folders-", ".tmp", cache);
        try {
            run(LIST, path + "\n", result);
            List<String> names = new ArrayList<>();
            String output = new String(Files.readAllBytes(result.toPath()), StandardCharsets.UTF_8);
            for (String entry : output.split("\0")) {
                if (!entry.startsWith("./")) continue;
                String name = entry.substring(2);
                if (validLine(name) && ImportedMedia.validName(name)) names.add(name);
            }
            return names;
        } finally { Files.deleteIfExists(result.toPath()); }
    }

    private static void run(String script, String input, File output) throws IOException {
        run(script, input, output, 90);
    }

    private static void run(String script, String input, File output, int timeoutSeconds) throws IOException {
        Process process;
        try {
            process = new ProcessBuilder("su", "-c", script).redirectOutput(output)
                    .redirectError(new File("/dev/null")).start();
        } catch (IOException e) { throw new MediaFiles.Failure(R.string.root_su_failed, e); }
        try {
            try (OutputStream stdin = process.getOutputStream()) {
                stdin.write(input.getBytes(StandardCharsets.UTF_8));
            }
            if (!process.waitFor(timeoutSeconds, TimeUnit.SECONDS)) throw new MediaFiles.Failure(R.string.root_timeout);
            if (process.exitValue() != 0) throw new MediaFiles.Failure(R.string.root_read_failed);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new MediaFiles.Failure(R.string.root_read_interrupted, e);
        } finally { process.destroyForcibly(); }
    }
}
