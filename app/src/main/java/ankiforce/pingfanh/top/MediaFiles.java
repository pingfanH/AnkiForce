package ankiforce.pingfanh.top;

import android.content.ContentResolver;
import android.content.Context;
import android.content.Intent;
import android.content.res.AssetFileDescriptor;
import android.database.Cursor;
import android.net.Uri;
import android.os.SystemClock;
import android.os.ParcelFileDescriptor;
import android.provider.DocumentsContract;
import android.provider.DocumentsContract.Document;
import android.provider.OpenableColumns;

import java.io.File;
import java.io.FileNotFoundException;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.util.Collection;
import java.util.HashMap;
import java.util.Map;

/** Looks up collection.media filenames through the user's read-only directory grant. */
final class MediaFiles {
    static final class Failure extends IOException {
        final int message;

        Failure(int message) { this(message, null); }

        Failure(int message, Throwable cause) {
            super(cause);
            this.message = message;
        }
    }

    private final Context context;
    private Uri indexedTree;
    private final Map<String, Uri> files = new HashMap<>();
    private long indexedAt;

    MediaFiles(Context context) { this.context = context.getApplicationContext(); }

    static Uri tree(Context context) {
        String value = context.getSharedPreferences("media", Context.MODE_PRIVATE).getString("tree", null);
        return value == null ? null : Uri.parse(value);
    }

    private static File imports(Context context) { return new File(context.getFilesDir(), "imported-media"); }

    static Uri directory(Context context) {
        String value = context.getSharedPreferences("media", Context.MODE_PRIVATE).getString("directory", null);
        return value == null ? null : Uri.parse(value);
    }

    enum Source { AUTO, MODULE, ROOT, FOLDER }

    static Source source(Context c) {
        String saved = c.getSharedPreferences("media", Context.MODE_PRIVATE).getString("source", null);
        if (saved != null) return Source.valueOf(saved);
        return directory(c) != null || tree(c) != null ? Source.FOLDER : Source.AUTO;
    }

    static boolean connected(Context context) {
        if (imports(context).isDirectory()) return true;
        return source(context) == Source.FOLDER ? directory(context) != null || tree(context) != null
                : automaticDirectory(context) != null;
    }

    static String automaticDirectory(Context context) {
        return switch (source(context)) {
            case MODULE -> ModuleMedia.path();
            case ROOT -> Access.rootPath(context);
            case AUTO -> ModuleMedia.path() != null ? ModuleMedia.path() : Access.rootPath(context);
            case FOLDER -> null;
        };
    }

    static String selectedDirectory(Context context) {
        if (source(context) != Source.FOLDER) return automaticDirectory(context);
        Uri file = directory(context);
        if (file != null) return file.getPath();
        Uri folder = tree(context);
        return folder == null ? null : directoryId(context, folder);
    }

    static void selectSource(Context context, Source source) {
        context.getSharedPreferences("media", Context.MODE_PRIVATE).edit().putString("source", source.name()).apply();
    }

    static void linkPath(Context context, String path, boolean root) throws IOException {
        if (!RootMedia.validLine(path) || !new File(path).isAbsolute()) throw new MediaFiles.Failure(R.string.absolute_path_required);
        File dir;
        if (root) {
            dir = new File(RootMedia.checkDirectory(path, context.getCacheDir()));
            Access.rootGranted(context);
        }
        else {
            dir = new File(path).getCanonicalFile();
            try (java.nio.file.DirectoryStream<java.nio.file.Path> listing = Files.newDirectoryStream(dir.toPath())) {
                listing.iterator().hasNext();
            } catch (IOException | SecurityException e) { throw new MediaFiles.Failure(R.string.cannot_read_folder, e); }
        }
        Uri target = Uri.fromFile(dir).buildUpon().scheme(root ? "root" : "file").build();
        Uri old = tree(context);
        context.getSharedPreferences("media", Context.MODE_PRIVATE).edit().remove("tree")
                .putString("directory", target.toString()).putString("source", Source.FOLDER.name()).apply();
        release(context, old);
    }

    private static void release(Context context, Uri old) {
        if (old == null) return;
        try { context.getContentResolver().releasePersistableUriPermission(old, Intent.FLAG_GRANT_READ_URI_PERMISSION); }
        catch (SecurityException ignored) { }
    }

    static Intent folderPicker(Context context) {
        Uri folder = tree(context);
        Uri initial = folder == null
                ? DocumentsContract.buildDocumentUri("com.android.externalstorage.documents", "primary:AnkiDroid/collection.media")
                : DocumentsContract.buildDocumentUriUsingTree(folder, directoryId(context, folder));
        Intent treePicker = new Intent(Intent.ACTION_OPEN_DOCUMENT_TREE).putExtra(DocumentsContract.EXTRA_INITIAL_URI, initial)
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION);
        return treePicker;
    }

    static Intent filePicker(Context context) {
        Intent pick = new Intent(Intent.ACTION_GET_CONTENT).setType("*/*")
                .addCategory(Intent.CATEGORY_OPENABLE).putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true);
        return Intent.createChooser(pick, context.getString(R.string.pick_media_files));
    }

    private static String directoryId(Context context, Uri uri) {
        return DocumentsContract.isDocumentUri(context, uri) ? DocumentsContract.getDocumentId(uri)
                : DocumentsContract.getTreeDocumentId(uri);
    }

    private static Uri children(Context context, Uri folder) {
        String id = directoryId(context, folder);
        return DocumentsContract.isTreeUri(folder) ? DocumentsContract.buildChildDocumentsUriUsingTree(folder, id)
                : DocumentsContract.buildChildDocumentsUri(folder.getAuthority(), id);
    }

    static boolean linkFolder(Context context, Uri uri) throws IOException {
        ContentResolver resolver = context.getContentResolver();
        if (!ContentResolver.SCHEME_CONTENT.equals(uri.getScheme())
                || !(DocumentsContract.isTreeUri(uri) || DocumentsContract.isDocumentUri(context, uri))) {
            throw new IOException("Missing directory URI");
        }
        Uri document = DocumentsContract.isDocumentUri(context, uri) ? uri
                : DocumentsContract.buildDocumentUriUsingTree(uri, directoryId(context, uri));
        if (!Document.MIME_TYPE_DIR.equals(resolver.getType(document))) throw new IOException("Expected directory");
        try (Cursor c = resolver.query(children(context, uri), new String[]{Document.COLUMN_DOCUMENT_ID}, null, null, null)) {
            if (c == null) throw new IOException("Directory unavailable");
            c.moveToFirst();
        }
        if (!DocumentsContract.isTreeUri(uri)) return false;
        Uri old = tree(context);
        try {
            resolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION);
        } catch (SecurityException e) {
            return false;
        }
        context.getSharedPreferences("media", Context.MODE_PRIVATE).edit().remove("directory").putString("tree", uri.toString())
                .putString("source", Source.FOLDER.name()).apply();
        if (!uri.equals(old)) release(context, old);
        return true;
    }

    record ImportCount(int copied, int failed) {}

    static ImportCount importFolder(Context context, Uri folder) throws IOException {
        int copied = 0, failed = 0;
        try (Cursor c = context.getContentResolver().query(children(context, folder),
                new String[]{Document.COLUMN_DOCUMENT_ID, Document.COLUMN_DISPLAY_NAME, Document.COLUMN_MIME_TYPE},
                null, null, null)) {
            if (c == null) throw new IOException("Directory unavailable");
            while (c.moveToNext()) {
                if (Document.MIME_TYPE_DIR.equals(c.getString(2))) continue;
                String id = c.getString(0);
                Uri item = DocumentsContract.isTreeUri(folder) ? DocumentsContract.buildDocumentUriUsingTree(folder, id)
                        : DocumentsContract.buildDocumentUri(folder.getAuthority(), id);
                try {
                    copy(context, item, c.getString(1));
                    copied++;
                } catch (IOException | RuntimeException e) { failed++; }
            }
        }
        return new ImportCount(copied, failed);
    }

    private static void copy(Context context, Uri uri, String name) throws IOException {
        try (InputStream input = context.getContentResolver().openInputStream(uri)) {
            if (input == null) throw new IOException("File unavailable");
            ImportedMedia.copy(imports(context), context.getCacheDir(), name, input);
        }
    }

    static ImportCount importFiles(Context context, Collection<Uri> files) {
        ContentResolver resolver = context.getContentResolver();
        int copied = 0;
        for (Uri uri : files) {
            if (!ContentResolver.SCHEME_CONTENT.equals(uri.getScheme())) continue;
            try (Cursor info = resolver.query(uri, new String[]{OpenableColumns.DISPLAY_NAME}, null, null, null)) {
                if (info == null || !info.moveToFirst()) continue;
                String name = info.getString(0);
                copy(context, uri, name);
                copied++;
            } catch (IOException | RuntimeException ignored) { } // Other selected files may still be readable.
        }
        return new ImportCount(copied, files.size() - copied);
    }

    private synchronized Uri resolveTree(Uri tree, String filename) throws FileNotFoundException {
        if (tree == null) throw new FileNotFoundException();
        long now = SystemClock.elapsedRealtime();
        if (!tree.equals(indexedTree) || (!files.containsKey(filename) && now - indexedAt > 3000)) {
            Uri children = children(context, tree);
            Map<String, Uri> found = new HashMap<>();
            try (Cursor c = context.getContentResolver().query(children,
                    new String[]{Document.COLUMN_DISPLAY_NAME, Document.COLUMN_DOCUMENT_ID}, null, null, null)) {
                if (c == null) throw new FileNotFoundException();
                while (c.moveToNext()) found.put(c.getString(0), DocumentsContract.buildDocumentUriUsingTree(tree, c.getString(1)));
            }
            files.clear();
            files.putAll(found);
            indexedTree = tree;
            indexedAt = now;
        }
        Uri file = files.get(filename);
        if (file == null) throw new FileNotFoundException();
        return file;
    }

    AssetFileDescriptor asset(String name) throws IOException {
        if (!ImportedMedia.validName(name)) throw new FileNotFoundException();
        File imported = new File(imports(context), name);
        if (imported.isFile()) return descriptor(imported);
        Source source = source(context);
        if (source != Source.FOLDER) {
            if (source != Source.ROOT) {
                ParcelFileDescriptor moduleFile = ModuleMedia.open(context, name);
                if (moduleFile != null) return new AssetFileDescriptor(moduleFile, 0, AssetFileDescriptor.UNKNOWN_LENGTH);
            }
            String automatic = source == Source.MODULE ? null : Access.rootPath(context);
            if (automatic == null) throw new FileNotFoundException();
            return rootAsset(automatic, name);
        }
        Uri dir = directory(context);
        Uri tree = tree(context);
        if (dir == null && tree != null) {
            Uri file = resolveTree(tree, name);
            AssetFileDescriptor asset = context.getContentResolver().openAssetFileDescriptor(file, "r");
            if (asset == null) throw new FileNotFoundException();
            return asset;
        }
        if (dir == null) throw new FileNotFoundException();
        String path = dir.getPath();
        if ("root".equals(dir.getScheme())) return rootAsset(path, name);
        File file = new File(path, name);
        if (!file.getCanonicalFile().equals(file) || !file.isFile()) throw new FileNotFoundException();
        return descriptor(file);
    }

    private AssetFileDescriptor rootAsset(String path, String name) throws IOException {
        File file = RootMedia.readFile(path, name, context.getCacheDir());
        try { return descriptor(file); }
        finally { Files.deleteIfExists(file.toPath()); }
    }

    private static AssetFileDescriptor descriptor(File file) throws IOException {
        return new AssetFileDescriptor(ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY),
                0, AssetFileDescriptor.UNKNOWN_LENGTH);
    }

    InputStream open(String name) throws IOException {
        AssetFileDescriptor file = asset(name);
        try { return file.createInputStream(); }
        catch (IOException | RuntimeException e) { file.close(); throw e; }
    }
}
