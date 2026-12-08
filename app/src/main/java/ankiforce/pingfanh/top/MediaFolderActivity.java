package ankiforce.pingfanh.top;

import android.app.Activity;
import androidx.appcompat.app.AlertDialog;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import android.content.ActivityNotFoundException;
import android.content.ClipData;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.content.ContentResolver;
import android.database.Cursor;
import android.os.Bundle;
import android.os.Environment;
import android.os.ResultReceiver;
import android.text.InputType;
import android.widget.CheckBox;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.Toast;
import android.widget.TextView;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.function.Supplier;

/** Selects media for both the settings screen and the review overlay. */
public final class MediaFolderActivity extends Activity {
    static final String RESULT = "ankiforce.pingfanh.top.MEDIA_RESULT";
    static final int VISIBLE = RESULT_FIRST_USER, AWAY = RESULT_FIRST_USER + 1;
    private static final int FOLDER = 1, FILES = 2;
    private static final int MENU = 0, MANAGERS = 1, PATH = 2, BROWSE = 3;
    private int screen;
    private String managerPackage, draft;
    private boolean pathFallback, root;
    private EditText pathInput;
    private CheckBox rootInput;
    private AlertDialog dialog;
    private boolean waiting;
    private Uri temporaryFolder;
    private String message = "";
    private CompletableFuture<Outcome> work;

    private record Outcome(boolean success, Uri temporaryFolder, String message, List<String> directories) {
        Outcome(boolean success, Uri temporaryFolder, String message) { this(success, temporaryFolder, message, null); }
        static Outcome imported(Context context, MediaFiles.ImportCount count) {
            String text;
            if (count.failed() > 0) text = context.getString(R.string.media_import_partial, count.copied(), count.failed());
            else if (count.copied() > 0) text = context.getString(R.string.media_imported, count.copied());
            else text = context.getString(R.string.no_media_to_import);
            return new Outcome(count.copied() > 0, null, text);
        }
    }

    @SuppressWarnings("unchecked")
    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        if (state != null) {
            screen = state.getInt("screen");
            draft = state.getString("draft");
            root = state.getBoolean("root");
            pathFallback = state.getBoolean("pathFallback");
            managerPackage = state.getString("manager");
            waiting = state.getBoolean("waiting");
            String folder = state.getString("temporaryFolder");
            if (folder != null) temporaryFolder = Uri.parse(folder);
            message = state.getString("message", "");
            work = (CompletableFuture<Outcome>) getLastNonConfigurationInstance();
            if (work == null && state.getBoolean("working")) message = getString(R.string.media_read_interrupted);
        }
        if (work != null) observe();
        else if (!waiting) resumeDialog();
    }

    @Override public Object onRetainNonConfigurationInstance() { return work; }

    @Override protected void onSaveInstanceState(Bundle state) {
        super.onSaveInstanceState(state);
        state.putInt("screen", screen);
        state.putString("draft", screen == PATH && pathInput != null ? pathInput.getText().toString() : draft);
        state.putBoolean("root", screen == PATH && rootInput != null ? rootInput.isChecked() : root);
        state.putBoolean("pathFallback", pathFallback);
        state.putString("manager", managerPackage);
        state.putBoolean("waiting", waiting);
        state.putBoolean("working", work != null);
        state.putString("message", message);
        if (temporaryFolder != null) state.putString("temporaryFolder", temporaryFolder.toString());
    }

    private AlertDialog.Builder prompt() {
        if (dialog != null) dialog.dismiss();
        return new MaterialAlertDialogBuilder(this)
                .setOnCancelListener(d -> finishPicker(RESULT_CANCELED));
    }

    private void showOptions() {
        screen = MENU;
        if (temporaryFolder != null) {
            dialog = prompt().setTitle(R.string.import_folder_copy)
                    .setMessage(R.string.import_folder_description)
                    .setPositiveButton(R.string.import_action, (d, w) -> {
                        Uri folder = temporaryFolder;
                        temporaryFolder = null;
                        Context app = getApplicationContext();
                        startWork(() -> {
                            try { return Outcome.imported(app, MediaFiles.importFolder(app, folder)); }
                            catch (IOException e) { return unreadableFolder(); }
                        });
                    }).setNegativeButton(android.R.string.cancel, (d, w) -> finishPicker(RESULT_CANCELED)).show();
            return;
        }
        String current = MediaFiles.selectedDirectory(this);
        CharSequence[] choices = {
                OptionText.describe(this, getString(R.string.select_automatically), R.string.media_auto_summary),
                OptionText.describe(this, ModuleMedia.active() ? getString(R.string.module_connected) : getString(R.string.module_disconnected), R.string.media_module_summary),
                OptionText.describe(this, Access.root(this) ? getString(R.string.root_granted) : getString(R.string.root_pending), R.string.media_root_summary),
                OptionText.describe(this, getString(R.string.choose_folder_option), R.string.media_folder_summary),
                OptionText.describe(this, getString(R.string.import_media_option), R.string.media_import_summary)};
        AlertDialog.Builder builder = prompt().setTitle(R.string.drawer_media)
                .setSingleChoiceItems(choices, MediaFiles.source(this).ordinal(), (d, which) -> {
                    message = "";
                    switch (which) {
                        case 0 -> { MediaFiles.selectSource(this, MediaFiles.Source.AUTO); finishPicker(RESULT_OK); }
                        case 1 -> connectSource(MediaFiles.Source.MODULE);
                        case 2 -> connectSource(MediaFiles.Source.ROOT);
                        case 3 -> showManagers();
                        case 4 -> { d.dismiss(); launch(FILES, MediaFiles.filePicker(this)); }
                        default -> throw new AssertionError(which);
                    }
                }).setNeutralButton(R.string.manage_module, (d, w) -> openModuleManager())
                .setNegativeButton(android.R.string.cancel, (d, w) -> finishPicker(RESULT_CANCELED));
        if (current != null || !message.isEmpty()) {
            TextView detail = new TextView(builder.getContext());
            int pad = Math.round(20 * getResources().getDisplayMetrics().density);
            detail.setPadding(pad, pad / 2, pad, 0);
            detail.setTextAppearance(com.google.android.material.R.style.TextAppearance_Material3_BodySmall);
            detail.setTextColor(getColor(R.color.home_muted));
            String path = current == null ? "" : getString(R.string.current_directory, current);
            detail.setText(message.isEmpty() ? path : path.isEmpty() ? message : message + "\n" + path);
            builder.setView(detail);
        }
        dialog = builder.show();
    }

    private void openModuleManager() {
        Intent manager = getPackageManager().getLaunchIntentForPackage("org.lsposed.manager");
        showOptions();
        if (manager != null) {
            try { startActivity(manager); return; }
            catch (ActivityNotFoundException | SecurityException ignored) { }
        }
        Toast.makeText(this, getString(R.string.open_module_manager_hint), Toast.LENGTH_LONG).show();
    }

    private void connectSource(MediaFiles.Source source) {
        Context app = getApplicationContext();
        work = CompletableFuture.supplyAsync(() -> {
            if (source == MediaFiles.Source.MODULE) {
                ModuleMedia.probe(app, true);
                if (ModuleMedia.path() == null) return new Outcome(false, null,
                        getString(R.string.module_media_unavailable));
            } else {
                Access.refresh(app, true, Access.RootWindowSetup.SKIP);
                if (!Access.root(app)) return new Outcome(false, null, getString(R.string.root_not_granted));
                if (Access.rootPath(app) == null) return new Outcome(false, null, getString(R.string.media_folder_not_found));
            }
            MediaFiles.selectSource(app, source);
            return new Outcome(true, null, "");
        }, Access.IO);
        observe();
    }

    private void resumeDialog() {
        if (temporaryFolder != null) showOptions();
        else if (screen == BROWSE) browse();
        else if (screen == PATH) showPath();
        else if (screen == MANAGERS) showManagers();
        else showOptions();
    }

    private void showManagers() {
        screen = MANAGERS;
        List<FolderManagers.Choice> choices = FolderManagers.available(this);
        String[] labels = new String[choices.size() + 1];
        labels[0] = getString(R.string.enter_folder_path);
        for (int i = 0; i < choices.size(); i++) labels[i + 1] = choices.get(i).label();
        dialog = prompt().setTitle(R.string.choose_folder).setItems(labels, (d, i) -> {
            message = "";
            if (i == 0) { managerPackage = null; editPath(null); return; }
            Intent intent = choices.get(i - 1).intent();
            managerPackage = intent.getComponent().getPackageName();
            pathFallback = !Intent.ACTION_OPEN_DOCUMENT_TREE.equals(intent.getAction());
            launch(FOLDER, intent);
        }).setNegativeButton(android.R.string.cancel, (d, w) -> finishPicker(RESULT_CANCELED)).show();
    }

    private void editPath(String proposed) {
        Uri current = MediaFiles.directory(this);
        draft = proposed != null ? proposed : current != null ? current.getPath()
                : new File(Environment.getExternalStorageDirectory(), "Android/data/com.ichi2.anki/files/AnkiDroid/collection.media").getPath();
        root = current != null && "root".equals(current.getScheme()) || !new File(draft).canRead();
        showPath();
    }

    private void showPath() {
        screen = PATH;
        int pad = Math.round(getResources().getDisplayMetrics().density * 20);
        LinearLayout form = new LinearLayout(this);
        form.setPadding(pad, pad / 2, pad, 0);
        form.setOrientation(LinearLayout.VERTICAL);
        pathInput = new EditText(this);
        pathInput.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        pathInput.setSingleLine(true);
        pathInput.setSelectAllOnFocus(true);
        pathInput.setHint(getString(R.string.absolute_path_hint));
        pathInput.setText(draft);
        form.addView(pathInput);
        rootInput = new CheckBox(this);
        rootInput.setText(R.string.root_read);
        rootInput.setChecked(root);
        form.addView(rootInput);
        Button browse = new Button(this);
        browse.setText(R.string.browse_folders);
        browse.setOnClickListener(v -> {
            draft = pathInput.getText().toString();
            root = rootInput.isChecked();
            browse();
        });
        form.addView(browse);
        String tip = getString(R.string.enter_folder_path_hint);
        AlertDialog.Builder builder = prompt().setTitle(R.string.connect_folder_path)
                .setMessage(message.isEmpty() ? tip : message + "\n\n" + tip).setView(form)
                .setNegativeButton(R.string.back, (d, w) -> showManagers())
                .setPositiveButton(R.string.connect, (d, w) -> {
                    draft = pathInput.getText().toString();
                    root = rootInput.isChecked();
                    connectPath();
                });
        Intent browser = managerPackage == null ? null : getPackageManager().getLaunchIntentForPackage(managerPackage);
        if (browser == null) browser = getPackageManager().getLaunchIntentForPackage("bin.mt.plus");
        if (browser == null) browser = getPackageManager().getLaunchIntentForPackage("bin.mt.plus.canary");
        if (browser != null) builder.setNeutralButton(R.string.open_file_manager, null);
        dialog = builder.show();
        if (browser != null) {
            Intent open = browser;
            dialog.getButton(AlertDialog.BUTTON_NEUTRAL).setOnClickListener(v -> {
                try { startActivity(open); }
                catch (ActivityNotFoundException | SecurityException e) { Toast.makeText(this, getString(R.string.open_file_manager_failed), Toast.LENGTH_SHORT).show(); }
            });
        }
    }

    private void connectPath() {
        String path = draft;
        boolean asRoot = root;
        Context app = getApplicationContext();
        startWork(() -> {
            try {
                MediaFiles.linkPath(app, path, asRoot);
                return new Outcome(true, null, getString(R.string.media_folder_connected));
            } catch (IOException e) { return new Outcome(false, null, getString(e instanceof MediaFiles.Failure failure ? failure.message : R.string.media_read_failed)); }
        });
    }

    private void browse() {
        screen = BROWSE;
        File directory = new File(draft);
        boolean asRoot = root;
        File cache = getCacheDir();
        startWork(() -> {
            try {
                if (!directory.isAbsolute()) throw new MediaFiles.Failure(R.string.absolute_path_required);
                List<String> names;
                if (asRoot) {
                    names = RootMedia.directories(directory.getPath(), cache);
                    Access.rootGranted(getApplicationContext());
                }
                else {
                    String[] dirs = directory.list((parent, name) -> new File(parent, name).isDirectory());
                    if (dirs == null) throw new MediaFiles.Failure(R.string.cannot_browse_folder);
                    names = new ArrayList<>(Arrays.asList(dirs));
                }
                names.sort(String.CASE_INSENSITIVE_ORDER);
                return new Outcome(false, null, "", names);
            } catch (IOException e) { return new Outcome(false, null, getString(e instanceof MediaFiles.Failure failure ? failure.message : R.string.media_read_failed)); }
        });
    }

    private void showDirectory(List<String> names) {
        File directory = new File(draft);
        File parent = directory.getParentFile();
        List<String> rows = new ArrayList<>(names);
        if (parent != null) rows.add(0, getString(R.string.parent_folder));
        dialog = prompt().setTitle(directory.getPath()).setItems(rows.toArray(new String[0]), (d, i) -> {
            draft = parent != null && i == 0 ? parent.getPath() : new File(directory, rows.get(i)).getPath();
            browse();
        }).setPositiveButton(R.string.use_current_folder, (d, w) -> connectPath())
                .setNegativeButton(R.string.edit_path, (d, w) -> showPath()).show();
    }

    private void launch(int request, Intent intent) {
        try {
            waiting = true;
            startActivityForResult(intent, request);
        } catch (ActivityNotFoundException | SecurityException e) {
            waiting = false;
            message = getString(R.string.no_file_picker);
            showOptions();
        }
    }

    private Outcome unreadableFolder() {
        return new Outcome(false, null, getString(R.string.unreadable_returned_folder));
    }

    @android.annotation.SuppressLint("SdCardPath") // Recognize an alias in an external app's result.
    private String returnedPath(Intent result, Uri uri) {
        String path = null;
        boolean pickedFile = false;
        if (uri == null) {
            String extra = result.getStringExtra("org.openintents.extra.ABSOLUTE_PATH");
            if (extra != null) path = extra;
        } else if (uri.getScheme() == null || "file".equals(uri.getScheme())) path = uri.getPath();
        else if (ContentResolver.SCHEME_CONTENT.equals(uri.getScheme())) {
            try (Cursor c = getContentResolver().query(uri, new String[]{"_data"}, null, null, null)) {
                if (c != null && c.moveToFirst() && c.getColumnIndex("_data") >= 0) path = c.getString(c.getColumnIndexOrThrow("_data"));
            } catch (RuntimeException ignored) { }
            // Some providers expose a literal absolute filesystem path in addition to the URI grant.
            String authority = uri.getAuthority();
            String candidate = uri.getPath();
            if (path == null && ("bin.mt.plus.fp".equals(authority) || "bin.mt.plus.canary.fp".equals(authority))
                    && candidate != null && (candidate.startsWith("/storage/") || candidate.startsWith("/sdcard/")
                    || candidate.startsWith("/data/"))) path = candidate;
            try {
                String type = getContentResolver().getType(uri);
                pickedFile = type != null && !type.equals(android.provider.DocumentsContract.Document.MIME_TYPE_DIR)
                        && !type.equals("resource/folder") && !type.equals("inode/directory");
            } catch (RuntimeException ignored) { }
        }
        if (!RootMedia.validLine(path) || !path.startsWith("/")) return null;
        File target = new File(path);
        return target.isFile() || pickedFile && !target.isDirectory() ? target.getParent() : path;
    }

    @Override protected void onActivityResult(int request, int result, Intent data) {
        super.onActivityResult(request, result, data);
        if (request != FOLDER && request != FILES) return;
        waiting = false;
        if (result != RESULT_OK || data == null) {
            if (request == FOLDER && pathFallback) { editPath(null); return; }
            finishPicker(RESULT_CANCELED);
            return;
        }
        Context app = getApplicationContext();
        if (request == FOLDER) {
            Uri uri = data.getData();
            if (uri == null || !"content".equals(uri.getScheme()) || !(android.provider.DocumentsContract.isTreeUri(uri)
                    || android.provider.DocumentsContract.isDocumentUri(this, uri))) {
                String path = returnedPath(data, uri);
                message = path == null ? unreadableFolder().message() : getString(R.string.verify_returned_folder);
                editPath(path);
                return;
            }
            screen = PATH;
            Uri current = MediaFiles.directory(this);
            draft = current == null ? "" : current.getPath();
            root = true;
            startWork(() -> {
                try {
                    boolean linked = MediaFiles.linkFolder(app, uri);
                    return new Outcome(linked, linked ? null : uri, "");
                } catch (IOException | RuntimeException e) { return unreadableFolder(); }
            });
        } else {
            Set<Uri> files = new LinkedHashSet<>();
            if (data.getData() != null) files.add(data.getData());
            ClipData clip = data.getClipData();
            if (clip != null) {
                for (int i = 0; i < clip.getItemCount(); i++) {
                    Uri uri = clip.getItemAt(i).getUri();
                    if (uri != null) files.add(uri);
                }
            }
            startWork(() -> Outcome.imported(app, MediaFiles.importFiles(app, files)));
        }
    }

    private void startWork(Supplier<Outcome> operation) {
        work = CompletableFuture.supplyAsync(operation);
        observe();
    }

    private void observe() {
        dialog = prompt().setMessage(R.string.loading_media).setCancelable(false).show();
        work.whenComplete((outcome, error) -> runOnUiThread(() -> {
            if (isFinishing() || isDestroyed() || isChangingConfigurations()) return;
            work = null;
            message = error == null ? outcome.message() : getString(R.string.media_read_failed);
            if (error == null && outcome.directories() != null) {
                showDirectory(outcome.directories());
            } else if (error == null && outcome.success()) {
                if (!message.isEmpty()) Toast.makeText(this, message, Toast.LENGTH_LONG).show();
                finishPicker(RESULT_OK);
            } else {
                if (screen == BROWSE) screen = PATH;
                temporaryFolder = error == null ? outcome.temporaryFolder() : null;
                resumeDialog();
            }
        }));
    }

    @Override protected void onResume() {
        super.onResume();
        notifyReview(VISIBLE);
    }

    @Override protected void onPause() {
        notifyReview(isFinishing() ? RESULT_CANCELED : AWAY);
        super.onPause();
    }

    @SuppressWarnings("deprecation")
    private void notifyReview(int result) {
        ResultReceiver receiver = getIntent().getParcelableExtra(RESULT);
        if (receiver != null) receiver.send(result, null);
    }

    private void finishPicker(int result) {
        notifyReview(result);
        getIntent().removeExtra(RESULT);
        setResult(result);
        finish();
    }

    @Override protected void onDestroy() {
        if (dialog != null) dialog.dismiss();
        super.onDestroy();
    }
}
