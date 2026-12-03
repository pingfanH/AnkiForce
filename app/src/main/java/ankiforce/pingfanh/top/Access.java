package ankiforce.pingfanh.top;

import android.content.Context;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Environment;
import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

final class Access {
    static volatile boolean moduleInThisProcess;
    static final ExecutorService IO = Executors.newSingleThreadExecutor();
    static SharedPreferences state(Context c) { return c.getSharedPreferences("capabilities", Context.MODE_PRIVATE); }
    static boolean root(Context c) { return state(c).getBoolean("root", false); }
    enum WindowMode { AUTO, ACCESSIBILITY, ROOT }
    static WindowMode windowMode(Context c) {
        return WindowMode.valueOf(state(c).getString("window_mode", WindowMode.AUTO.name()));
    }
    static void selectWindow(Context c, WindowMode mode) {
        state(c).edit().putString("window_mode", mode.name()).apply();
        ReviewController.route();
        ReviewRecovery.schedule(c);
        EnhancedReviewService.sync(c);
    }
    static boolean privileged(Context c) {
        return switch (windowMode(c)) {
            case ACCESSIBILITY -> false;
            case ROOT -> root(c);
            case AUTO -> moduleInThisProcess || root(c) || state(c).getBoolean("module", false);
        };
    }
    static String rootPath(Context c) { return root(c) ? state(c).getString("media", null) : null; }

    static void rootGranted(Context c) { state(c).edit().putBoolean("root", true).apply(); }

    static boolean usesRoot(Context c) {
        if (windowMode(c) != WindowMode.ACCESSIBILITY) return true;
        return switch (MediaFiles.source(c)) {
            case AUTO, ROOT -> true;
            case MODULE -> false;
            case FOLDER -> {
                Uri directory = MediaFiles.directory(c);
                yield directory != null && "root".equals(directory.getScheme());
            }
        };
    }

    static void refresh(Context c, boolean requestRoot) {
        ModuleMedia.probe(c, true);
        SharedPreferences prefs = state(c);
        prefs.edit().putBoolean("module", ModuleMedia.active()).apply();
        Uri previous = MediaFiles.directory(c);
        boolean verify = requestRoot || (usesRoot(c) && (root(c)
                || (!prefs.contains("root") && previous != null && "root".equals(previous.getScheme()))));
        if (verify) {
            SharedPreferences.Editor edit = prefs.edit();
            boolean allowed = false;
            try { allowed = RootMedia.authorized(c.getCacheDir()); } catch (IOException ignored) { }
            edit.putBoolean("root", allowed);
            String path = null;
            if (allowed) {
                try { path = discover(c); } catch (IOException | PackageManager.NameNotFoundException ignored) { }
            }
            if (path == null) edit.remove("media"); else edit.putString("media", path);
            edit.apply();
        }
    }

    @SuppressWarnings("deprecation")
    private static String discover(Context c) throws PackageManager.NameNotFoundException, IOException {
        String pkg = AnkiDroid.PACKAGE;
        File data = new File(c.getPackageManager().getApplicationInfo(pkg, 0).dataDir);
        String configured = null;
        try {
            configured = RootMedia.configuredCollection(new File(data, "shared_prefs/" + pkg + "_preferences.xml").getPath(), c.getCacheDir());
        } catch (IOException ignored) { }
        List<String> candidates = new ArrayList<>();
        if (RootMedia.validLine(configured) && new File(configured).isAbsolute()) {
            candidates.add(new File(configured, "collection.media").getPath());
        } else {
            File storage = Environment.getExternalStorageDirectory();
            candidates.add(new File(storage, "Android/data/" + pkg + "/files/AnkiDroid/collection.media").getPath());
            candidates.add(new File(storage, "AnkiDroid/collection.media").getPath());
            candidates.add(new File(data, "files/AnkiDroid/collection.media").getPath());
        }
        return RootMedia.firstMediaDirectory(candidates, c.getCacheDir());
    }
}
