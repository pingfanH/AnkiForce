package ankiforce.pingfanh.top;

import android.annotation.SuppressLint;
import android.content.res.AssetFileDescriptor;
import android.content.res.Configuration;
import android.media.AudioAttributes;
import android.media.MediaPlayer;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.view.ViewGroup;
import android.webkit.MimeTypeMap;
import android.webkit.WebResourceRequest;
import android.webkit.WebResourceResponse;
import android.webkit.WebView;
import android.webkit.WebViewClient;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.function.BiConsumer;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

final class CardView {
    private static final String HOST = "card.ankiforce.invalid";
    private static final String BASE = "https://" + HOST + "/media/";
    private static final Pattern SOUND = Pattern.compile("\\[sound:([^\\]]+)]|\\[anki:play:[qa]:\\d+]", Pattern.CASE_INSENSITIVE);
    private final WebView web;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final MediaFiles media;
    private AnkiDroid.Card card;
    private final BiConsumer<String, Boolean> hint;
    private final CardSpeech speech;
    private record Clip(String file, SpeechTags.Line line) {}
    private final List<Clip> sounds = new ArrayList<>();
    private int missingIndex = -1, replayWhenLoaded = -1;
    private boolean answerSide;
    private int page, playback;
    private record Document(String url, byte[] html) {}
    private volatile Document document;
    private boolean closed;
    private MediaPlayer player;

    @SuppressLint("SetJavaScriptEnabled") // Templates can use JS. The isolated page has no native bridge or network access.
    CardView(WebView web, MediaFiles media, BiConsumer<String, Boolean> hint) {
        this.web = web;
        this.media = media;
        this.hint = hint;
        speech = new CardSpeech(web.getContext());
        web.getSettings().setAllowFileAccess(false);
        web.getSettings().setAllowContentAccess(false);
        web.getSettings().setBlockNetworkLoads(true);
        web.getSettings().setMediaPlaybackRequiresUserGesture(false);
        web.getSettings().setJavaScriptEnabled(true);
        web.setWebViewClient(new WebViewClient() {
            @Override public WebResourceResponse shouldInterceptRequest(WebView v, WebResourceRequest request) {
                Uri uri = request.getUrl();
                Document current = document;
                if (current != null && current.url().equals(uri.toString())) {
                    return new WebResourceResponse("text/html", "UTF-8", new ByteArrayInputStream(current.html()));
                }
                if ("data".equals(uri.getScheme()) || "blob".equals(uri.getScheme()) || "about".equals(uri.getScheme())) return null;
                List<String> path = uri.getPathSegments();
                if ("https".equals(uri.getScheme()) && HOST.equals(uri.getHost()) && path.size() == 2
                        && "media".equals(path.get(0))) {
                    String name = path.get(1);
                    try {
                        InputStream data = media.open(name);
                        if (data != null) return new WebResourceResponse(mime(name), null, data);
                    } catch (IOException | RuntimeException ignored) { }
                }
                return new WebResourceResponse("text/plain", "UTF-8", 404, "Not found", null,
                        new ByteArrayInputStream(new byte[0]));
            }

            @Override public boolean shouldOverrideUrlLoading(WebView v, WebResourceRequest request) {
                Uri uri = request.getUrl();
                if (request.isForMainFrame() && request.hasGesture() && "ankiforce".equals(uri.getScheme())) {
                    if ("replay".equals(uri.getHost())) {
                        try {
                            int index = Integer.parseInt(uri.getLastPathSegment());
                            if (index >= 0 && index < sounds.size()) play(index, false);
                        } catch (NumberFormatException ignored) { }
                    }
                }
                return true;
            }

            @Override public void onPageFinished(WebView v, String url) {
                if (closed || !url.equals(pageUrl())) return;
                if (replayWhenLoaded >= 0 && replayWhenLoaded < sounds.size()) {
                    int replay = replayWhenLoaded;
                    replayWhenLoaded = -1;
                    play(replay, false);
                } else if (card.autoplay() && !sounds.isEmpty()) play(0, true);
            }
        });
    }

    private static String mime(String name) {
        String ext = name.substring(name.lastIndexOf('.') + 1).toLowerCase(Locale.ROOT);
        String type = MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext);
        if (type != null) return type;
        if (ext.equals("woff2") || ext.equals("woff")) return "font/" + ext;
        if (ext.equals("js")) return "application/javascript";
        return "application/octet-stream";
    }

    private String pageUrl() { return BASE + "__face_" + page + ".html"; }

    void show(AnkiDroid.Card card, boolean answer) {
        this.card = card;
        page++;
        answerSide = answer;
        missingIndex = -1;
        replayWhenLoaded = -1;
        stopAudio();
        sounds.clear();
        String face = answer ? card.back() : card.front();
        Matcher tags = SOUND.matcher(face);
        StringBuffer body = new StringBuffer();
        boolean recording = false;
        while (tags.find()) {
            String file = tags.group(1);
            String link = "ankiforce://replay/" + sounds.size();
            if (file != null) recording = true;
            sounds.add(new Clip(file, file == null ? card.speech().get(tags.group()) : null));
            tags.appendReplacement(body, "<a class='replay-button soundLink' aria-label='播放原声' href='" + link
                    + "'><span><svg viewBox='0 0 32 32' aria-hidden='true'><path d='M8 4v24l20-12z'/></svg></span></a>");
        }
        tags.appendTail(body);
        if (recording && !MediaFiles.connected(web.getContext())) {
            hint.accept("选择 collection.media 文件夹或导入录音，即可在这里播放。", true);
        } else hint.accept("", false);
        boolean dark = (web.getResources().getConfiguration().uiMode & Configuration.UI_MODE_NIGHT_MASK)
                == Configuration.UI_MODE_NIGHT_YES;
        String classes = "card card" + (card.key().ord() + 1) + (dark ? " nightMode night_mode ankidroid_dark_mode" : "");
        String html = "<!doctype html><html class='mobile android linux js'><head><meta charset='utf-8'>"
                + "<meta name='viewport' content='width=device-width, initial-scale=1'>"
                + "<meta http-equiv='Content-Security-Policy' content=\"default-src 'none'; img-src 'self' data: blob:; "
                + "style-src 'self' 'unsafe-inline'; font-src 'self' data:; script-src 'self' 'unsafe-inline'; "
                + "media-src 'self' data: blob:; form-action 'none'; base-uri 'none'\">"
                + "<style>body{margin:0;overflow-wrap:break-word}#content{margin:.5em}img,video{max-width:100%}"
                + ".replay-button{text-decoration:none}.replay-button span{display:inline-block;vertical-align:middle;padding:5px}"
                + ".replay-button svg{width:1em;height:1em;min-width:32px;min-height:32px;fill:black}.night_mode .replay-button svg{fill:white}"
                + "body.nightMode{color:white;background:#303030}</style><style>" + card.css()
                + "</style></head><body class='" + classes + "'><div id='content' dir='auto'><div id='qa'>"
                + body + "</div></div></body></html>";
        document = new Document(pageUrl(), html.getBytes(StandardCharsets.UTF_8));
        web.loadUrl(document.url());
    }

    private void play(int index, boolean sequence) {
        stopAudio();
        int request = playback;
        Clip clip = sounds.get(index);
        if (clip.file() == null) {
            speech.play(clip.line(), () -> finished(request, index, sequence), message -> {
                if (!closed && request == playback) hint.accept(message, false);
            });
            return;
        }
        String file = clip.file();
        AnkiDroid.IO.execute(() -> {
            try {
                AssetFileDescriptor source = media.asset(file);
                main.post(() -> {
                    try (source) {
                        if (closed || request != playback) return;
                        player = new MediaPlayer();
                        player.setAudioAttributes(new AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA)
                                .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build());
                        if (source.getDeclaredLength() < 0) player.setDataSource(source.getFileDescriptor());
                        else player.setDataSource(source.getFileDescriptor(), source.getStartOffset(), source.getDeclaredLength());
                        player.setOnPreparedListener(p -> {
                            if (!closed && request == playback && player == p) p.start();
                        });
                        player.setOnCompletionListener(p -> {
                            if (closed || request != playback || player != p) return;
                            finished(request, index, sequence);
                        });
                        player.setOnErrorListener((p, what, extra) -> { audioMissing(request, index); return true; });
                        player.prepareAsync();
                    } catch (IOException | RuntimeException e) { audioMissing(request, index); }
                });
            } catch (IOException | RuntimeException e) {
                web.post(() -> audioMissing(request, index));
            }
        });
    }

    private void finished(int request, int index, boolean sequence) {
        if (closed || request != playback) return;
        if (sequence && index + 1 < sounds.size()) play(index + 1, true);
        else stopAudio();
    }

    private void audioMissing(int request, int index) {
        if (closed || request != playback) return;
        stopAudio();
        missingIndex = index;
        hint.accept("请确认「" + sounds.get(index).file() + "」已同步，可选择媒体文件夹或导入这段录音。", true);
    }

    void mediaChanged() {
        int retry = missingIndex;
        show(card, answerSide);
        replayWhenLoaded = retry;
    }

    private void stopAudio() {
        playback++;
        speech.stop();
        if (player != null) {
            player.release();
            player = null;
        }
    }

    void interruptAudio() {
        if (closed) return;
        stopAudio();
        web.evaluateJavascript("document.querySelectorAll('audio,video').forEach(e=>e.pause())", null);
    }

    void close() {
        if (closed) return;
        closed = true;
        stopAudio();
        speech.close();
        web.stopLoading();
        if (web.getParent() instanceof ViewGroup parent) parent.removeView(web);
        web.destroy();
    }
}
