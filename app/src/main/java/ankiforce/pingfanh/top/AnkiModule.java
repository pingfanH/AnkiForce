package ankiforce.pingfanh.top;

import android.app.Application;
import android.app.Activity;
import android.app.ActivityOptions;
import android.app.PendingIntent;
import android.os.Binder;
import android.os.Handler;
import android.os.Looper;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.os.Build;
import android.os.Bundle;
import android.os.ParcelFileDescriptor;
import android.os.ResultReceiver;
import android.system.ErrnoException;
import android.system.Os;
import android.system.OsConstants;
import java.io.File;
import java.io.FileDescriptor;
import java.io.IOException;
import de.robv.android.xposed.IXposedHookLoadPackage;
import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XposedBridge;
import de.robv.android.xposed.XposedHelpers;
import de.robv.android.xposed.callbacks.XC_LoadPackage;

/** The module entry point is loaded only by the framework inside the selected application processes. */
public final class AnkiModule implements IXposedHookLoadPackage {
    @Override public void handleLoadPackage(XC_LoadPackage.LoadPackageParam pkg) {
        if (!pkg.packageName.equals(pkg.processName)) return;
        if ("ankiforce.pingfanh.top".equals(pkg.packageName)) {
            // The module and the installed app can have different class loaders.
            Class<?> access = XposedHelpers.findClass("ankiforce.pingfanh.top.Access", pkg.classLoader);
            XposedHelpers.setStaticBooleanField(access, "moduleInThisProcess", true);
            return;
        }
        if (!AnkiDroid.PACKAGE.equals(pkg.packageName)) return;
        XposedHelpers.findAndHookMethod(Application.class, "attach", Context.class, new XC_MethodHook() {
            @Override protected void afterHookedMethod(MethodHookParam param) {
                Application app = (Application) param.thisObject;
                if (!AnkiDroid.PACKAGE.equals(app.getPackageName())) return;
                try { register(app); }
                catch (RuntimeException e) { XposedBridge.log("AnkiForce: media endpoint unavailable"); }
            }
        });
    }

    @android.annotation.SuppressLint("UnspecifiedRegisterReceiverFlag") // API 26–32 uses the signature sender permission.
    private static void register(Application host) {
        Handler main = new Handler(Looper.getMainLooper());
        class Foreground implements Application.ActivityLifecycleCallbacks {
            Activity resumed;
            PendingIntent pendingReview;
            public void onActivityResumed(Activity a) {
                resumed = a;
                main.post(this::deliver);
            }

            void deliver() {
                Activity visible = resumed;
                if (pendingReview == null || visible == null || visible.isFinishing() || visible.isDestroyed()) return;
                PendingIntent entry = pendingReview;
                pendingReview = null;
                ActivityOptions options = ActivityOptions.makeBasic();
                if (Build.VERSION.SDK_INT >= 34)
                    options.setPendingIntentBackgroundActivityStartMode(ActivityOptions.MODE_BACKGROUND_ACTIVITY_START_ALLOWED);
                try { entry.send(visible, 0, null, null, null, null, options.toBundle()); }
                catch (PendingIntent.CanceledException | SecurityException ignored) { }
            }
            public void onActivityPaused(Activity a) { if (resumed == a) resumed = null; }
            public void onActivityDestroyed(Activity a) { if (resumed == a) resumed = null; }
            public void onActivityCreated(Activity a, Bundle b) {}
            public void onActivitySaveInstanceState(Activity a, Bundle b) {}
            public void onActivityStarted(Activity a) {}
            public void onActivityStopped(Activity a) {}
        }
        Foreground foreground = new Foreground();
        host.registerActivityLifecycleCallbacks(foreground);
        IAnkiMedia.Stub media = new IAnkiMedia.Stub() {
            @Override public void showReviewWhenVisible(PendingIntent review) {
                host.enforceCallingPermission(ModuleMedia.PERMISSION, "AnkiForce signature required");
                if (review == null || Binder.getCallingUid() != review.getCreatorUid()
                        || !"ankiforce.pingfanh.top".equals(review.getCreatorPackage())) return;
                main.post(() -> {
                    foreground.pendingReview = review;
                    foreground.deliver();
                });
            }

            private File folder() {
                host.enforceCallingPermission(ModuleMedia.PERMISSION, "AnkiForce signature required");
                host.enforceCallingPermission(AnkiDroid.PERMISSION, "AnkiDroid access required");
                try {
                    Class<?> helper = host.getClassLoader().loadClass("com.ichi2.anki.common.storage.CollectionHelper");
                    Object result = helper.getMethod("getMediaDirectory", Context.class)
                            .invoke(helper.getField("INSTANCE").get(null), host);
                    if (result instanceof File f && "collection.media".equals(f.getName()) && f.isDirectory()) return f;
                } catch (ReflectiveOperationException | RuntimeException ignored) { }
                // AnkiDroid 2.25 stores its active collection directory in its deckPath preference.
                String path = host.getSharedPreferences(host.getPackageName() + "_preferences", Context.MODE_PRIVATE)
                        .getString("deckPath", null);
                if (path == null || !new File(path).isAbsolute()) return null;
                File dir = new File(path, "collection.media");
                return dir.isDirectory() ? dir : null;
            }

            @Override public String directory() {
                File dir = folder();
                return dir == null ? null : dir.getAbsolutePath();
            }

            @Override public ParcelFileDescriptor openMedia(String name) {
                File dir = folder();
                if (dir == null || !ImportedMedia.validName(name)) return null;
                FileDescriptor fd = null;
                try {
                    File file = new File(dir.getCanonicalFile(), name);
                    int flags = OsConstants.O_RDONLY | OsConstants.O_NOFOLLOW | OsConstants.O_NONBLOCK;
                    if (Build.VERSION.SDK_INT >= 27) flags |= OsConstants.O_CLOEXEC;
                    fd = Os.open(file.getPath(), flags, 0);
                    if (!OsConstants.S_ISREG(Os.fstat(fd).st_mode)) return null;
                    ParcelFileDescriptor result = ParcelFileDescriptor.dup(fd);
                    try {
                        if (file.getPath().equals(Os.readlink("/proc/self/fd/" + result.getFd()))) return result;
                    } catch (ErrnoException e) { result.close(); return null; }
                    result.close();
                } catch (IOException | ErrnoException ignored) {
                } finally {
                    if (fd != null) try { Os.close(fd); } catch (ErrnoException ignored) { }
                }
                return null;
            }
        };
        BroadcastReceiver endpoint = new BroadcastReceiver() {
            @SuppressWarnings("deprecation")
            @Override public void onReceive(Context context, Intent intent) {
                if (!ModuleMedia.ACTION.equals(intent.getAction())) return;
                ResultReceiver reply = intent.getParcelableExtra("reply");
                if (reply != null) {
                    Bundle bundle = new Bundle();
                    bundle.putBinder("media", media);
                    reply.send(1, bundle);
                }
            }
        };
        IntentFilter filter = new IntentFilter(ModuleMedia.ACTION);
        if (Build.VERSION.SDK_INT >= 33) host.registerReceiver(endpoint, filter, ModuleMedia.PERMISSION, null, Context.RECEIVER_EXPORTED);
        else host.registerReceiver(endpoint, filter, ModuleMedia.PERMISSION, null);
    }
}
