package ankiforce.pingfanh.top;

import android.content.ContentProviderClient;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.os.ParcelFileDescriptor;
import android.os.RemoteException;
import android.os.ResultReceiver;
import android.os.SystemClock;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

final class ModuleMedia {
    static final String ACTION = "ankiforce.pingfanh.top.CONNECT_ANKI_MEDIA";
    static final String PERMISSION = "ankiforce.pingfanh.top.permission.ANKI_MEDIA";
    private static volatile IAnkiMedia host;
    private static volatile String path;
    private static long lastAttempt;

    static boolean active() { IAnkiMedia h = host; return h != null && h.asBinder().isBinderAlive(); }
    static String path() { return active() ? path : null; }

    // Called on a worker. The callback runs on a Binder thread independently of the waiting worker.
    static synchronized void probe(Context app, boolean refresh) {
        if (active()) {
            if (!refresh) return;
        } else {
            long now = SystemClock.elapsedRealtime();
            if (!refresh && lastAttempt != 0 && now - lastAttempt < 10000) return;
            lastAttempt = now;
            host = null;
            path = null;
            CompletableFuture<IAnkiMedia> response = new CompletableFuture<>();
            ResultReceiver reply = new ResultReceiver(null) {
                @Override protected void onReceiveResult(int code, Bundle data) {
                    if (code == 1 && data != null) response.complete(IAnkiMedia.Stub.asInterface(data.getBinder("media")));
                }
            };
            try (ContentProviderClient client = app.getContentResolver().acquireUnstableContentProviderClient(
                    Uri.parse("content://com.ichi2.anki.flashcards"))) {
                if (client == null) return;
                app.sendBroadcast(new Intent(ACTION).setPackage(AnkiDroid.PACKAGE).putExtra("reply", reply));
                host = response.get(1600, TimeUnit.MILLISECONDS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            } catch (ExecutionException | TimeoutException | RuntimeException ignored) { }
        }
        try { path = host == null || !AnkiDroid.hasPermission(app) ? null : host.directory(); }
        catch (RemoteException | RuntimeException e) { path = null; }
    }

    static void showWhenAnkiVisible(android.app.PendingIntent review) {
        IAnkiMedia current = host;
        if (current == null) return;
        try { current.showReviewWhenVisible(review); }
        catch (RemoteException | RuntimeException ignored) { } // An older host may still be running after an update.
    }

    static ParcelFileDescriptor open(Context app, String name) {
        if (!ImportedMedia.validName(name) || !AnkiDroid.hasPermission(app)) return null;
        probe(app, false);
        IAnkiMedia current = host;
        try { return current == null ? null : current.openMedia(name); }
        catch (RemoteException | SecurityException e) { return null; }
    }
}
