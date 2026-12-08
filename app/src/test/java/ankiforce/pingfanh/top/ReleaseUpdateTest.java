package ankiforce.pingfanh.top;

import org.json.JSONObject;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import static org.junit.Assert.*;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 33)
public class ReleaseUpdateTest {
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
