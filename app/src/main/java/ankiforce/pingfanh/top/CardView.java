package ankiforce.pingfanh.top;

import android.annotation.SuppressLint;
import android.content.res.Configuration;
import android.net.Uri;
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
import java.util.List;
import java.util.Locale;
import java.util.function.BiConsumer;

final class CardView {
    private static final String HOST = "card.ankiforce.invalid";
    private static final String BASE = "https://" + HOST + "/media/";
    private final WebView web;
    private final MediaFiles media;
    private AnkiDroid.Card card;
    private final BiConsumer<String, Boolean> hint;
    private final CardPlayback playback;
    private int replayWhenLoaded = -1;
    private boolean answerSide;
    private int page;
    private record Document(String url, byte[] html) {}
    private volatile Document document;
    private boolean closed;

    @SuppressLint("SetJavaScriptEnabled") // Templates can use JS. The isolated page has no native bridge or network access.
    CardView(WebView web, MediaFiles media, BiConsumer<String, Boolean> hint) {
        this.web = web;
        this.media = media;
        this.hint = hint;
        playback = new CardPlayback(web.getContext(), media, hint);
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
                            if (index >= 0 && index < playback.size()) playback.play(index, false);
                        } catch (NumberFormatException ignored) { }
                    }
                }
                return true;
            }

            @Override public void onPageFinished(WebView v, String url) {
                if (closed || !url.equals(pageUrl())) return;
                if (replayWhenLoaded >= 0 && replayWhenLoaded < playback.size()) {
                    int replay = replayWhenLoaded;
                    replayWhenLoaded = -1;
                    playback.play(replay, false);
                } else if (card.autoplay() && playback.size() > 0) playback.play(0, true);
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
        replayWhenLoaded = -1;
        String body = playback.prepare(card, answer ? card.back() : card.front(), true);
        if (playback.hasRecording() && !MediaFiles.connected(web.getContext())) {
            hint.accept(web.getContext().getString(R.string.recording_folder_hint), true);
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

    void mediaChanged() {
        int retry = playback.missingIndex();
        show(card, answerSide);
        replayWhenLoaded = retry;
    }

    void interruptAudio() {
        if (closed) return;
        playback.stop();
        web.evaluateJavascript("document.querySelectorAll('audio,video').forEach(e=>e.pause())", null);
    }

    void close() {
        if (closed) return;
        closed = true;
        playback.close();
        web.stopLoading();
        if (web.getParent() instanceof ViewGroup parent) parent.removeView(web);
        web.destroy();
    }
}
