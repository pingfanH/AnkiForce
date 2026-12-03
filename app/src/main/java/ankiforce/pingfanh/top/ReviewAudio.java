package ankiforce.pingfanh.top;

import android.content.Context;
import android.media.AudioAttributes;
import android.media.AudioFocusRequest;
import android.media.AudioManager;
import android.os.SystemClock;
import android.util.Log;
import android.view.KeyEvent;

final class ReviewAudio {
    private final AudioManager manager;
    private final AudioFocusRequest focus;
    private boolean active, granted;

    ReviewAudio(Context context, Runnable interruptCard) {
        manager = context.getSystemService(AudioManager.class);
        focus = new AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT)
                .setAudioAttributes(new AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build())
                .setOnAudioFocusChangeListener(change -> {
                    if (active && change < 0) interruptCard.run();
                }).build();
    }

    void enter() {
        if (active) return;
        active = true;
        // Send a pause-only key before the card starts its own recording or TTS.
        try {
            if (manager.isMusicActive()) {
                long now = SystemClock.uptimeMillis();
                manager.dispatchMediaKeyEvent(new KeyEvent(now, now, KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_MEDIA_PAUSE, 0));
                manager.dispatchMediaKeyEvent(new KeyEvent(now, now, KeyEvent.ACTION_UP, KeyEvent.KEYCODE_MEDIA_PAUSE, 0));
            }
        } catch (SecurityException e) {
            Log.w("AnkiForce", "Media pause was denied", e);
        }
        try {
            granted = manager.requestAudioFocus(focus) == AudioManager.AUDIOFOCUS_REQUEST_GRANTED;
        } catch (SecurityException e) {
            Log.w("AnkiForce", "Audio focus was denied", e);
        }
    }

    void leave() {
        active = false;
        if (granted) {
            granted = false;
            try { manager.abandonAudioFocusRequest(focus); }
            catch (SecurityException e) { Log.w("AnkiForce", "Releasing audio focus was denied", e); }
        }
    }
}
