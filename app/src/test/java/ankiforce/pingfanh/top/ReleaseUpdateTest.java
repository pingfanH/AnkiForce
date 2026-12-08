package ankiforce.pingfanh.top;

import org.json.JSONObject;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLConnection;
import java.net.URLStreamHandler;

import static org.junit.Assert.*;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 33)
public class ReleaseUpdateTest {
    private static URL response(String url, int status, String location, String body) throws Exception {
        return new URL(null, url, new URLStreamHandler() {
            @Override protected URLConnection openConnection(URL request) {
                return new HttpURLConnection(request) {
                    @Override public void connect() {}
                    @Override public void disconnect() {}
                    @Override public boolean usingProxy() { return false; }
                    @Override public int getResponseCode() { return status; }
                    @Override public String getHeaderField(String key) { return "Location".equals(key) ? location : null; }
                    @Override public InputStream getInputStream() {
                        return new java.io.ByteArrayInputStream(body.getBytes(java.nio.charset.StandardCharsets.UTF_8));
                    }
                };
            }
        });
    }

    @Test public void publicPageRecoversRateLimitedAndMalformedApiResponses() throws Exception {
        String api = "https://api.github.com/repos/pingfanH/AnkiForce/releases/latest";
        URL page = response(ReleaseUpdate.RELEASES + "/latest", 302, "/pingfanH/AnkiForce/releases/tag/v2.3.1", "");
        for (int status : new int[]{403, 429, 200}) {
            var release = ReleaseUpdate.latest(response(api, status, null, "<html>"), page);
            assertEquals("v2.3.1", release.tag());
            assertEquals(ReleaseUpdate.RELEASES + "/tag/v2.3.1", release.link());
            assertFalse(release.apk());
        }
    }

    @Test public void fallbackDistinguishesNoReleaseFromAnInvalidOrUnavailablePage() throws Exception {
        URL api = response("https://api.github.com/", 503, null, "");
        String page = ReleaseUpdate.RELEASES + "/latest";
        assertNull(ReleaseUpdate.latest(api, response(page, 302, ReleaseUpdate.RELEASES, "")));
        assertThrows(IOException.class, () -> ReleaseUpdate.latest(api, response(page, 502, null, "")));
        assertThrows(IOException.class, () -> ReleaseUpdate.latest(api, response(page, 302, "https://example.com/tag/v2", "")));
    }

    @Test public void numericTagsAndStableApkOrReleasePage() throws Exception {
        assertTrue(ReleaseUpdate.compare("v1.22.10", "1.22.8") > 0);
        assertEquals(0, ReleaseUpdate.compare("V2.0", "2.0.0"));
        assertTrue(ReleaseUpdate.compare("v1.21.3", "1.22.8") < 0);
        JSONObject json = new JSONObject().put("tag_name", "v1.22.10");
        assertFalse(ReleaseUpdate.parse(json).apk());
        String url = ReleaseUpdate.RELEASES + "/download/v1.22.10/AnkiForce.apk";
        json.put("assets", new org.json.JSONArray().put(new JSONObject().put("name", "AnkiForce.apk").put("browser_download_url", url)));
        assertEquals(url, ReleaseUpdate.parse(json).link());
        assertTrue(ReleaseUpdate.parse(json).apk());
        assertNull(ReleaseUpdate.parse(json.put("prerelease", true)));
    }
}
