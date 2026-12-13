package com.cosmerearchives.homebridge;

import java.net.URL;
import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Test;
import static org.junit.Assert.*;

public class AndroidReleaseTest {
    private JSONObject release(int n) throws Exception {
        String tag = "android-preview-" + n;
        var asset = new JSONObject().put("name", "HomeBridge-Android.apk").put("size", 500)
            .put("digest", "sha256:" + "ab".repeat(32))
            .put("browser_download_url", "https://github.com/cosmerearchives-creator/HomeBridge/releases/download/" + tag + "/HomeBridge-Android.apk");
        return new JSONObject().put("tag_name", tag).put("draft", false).put("assets", new JSONArray().put(asset));
    }

    @Test public void choosesNewestEligibleVersion() throws Exception {
        var list = new JSONArray().put(release(9)).put(release(11).put("draft", true)).put(release(10)).put(release(8));
        assertEquals(10, AndroidRelease.select(list, 5).version());
        assertNull(AndroidRelease.select(list, 10));
    }

    @Test public void rejectsWrongAssetOrDigestOrSize() throws Exception {
        for (String field : new String[]{"browser_download_url", "digest", "name", "size"}) {
            var row = release(7);
            row.getJSONArray("assets").getJSONObject(0).put(field, "bad");
            assertNull(AndroidRelease.select(new JSONArray().put(row), 6));
        }
    }

    @Test public void confinesRedirectsToGithubHttps() throws Exception {
        assertTrue(AndroidRelease.permitted(new URL("https://release-assets.githubusercontent.com/file")));
        for (String url : new String[]{"http://github.com/", "https://github.com.example.org/", "https://github.com:8080/", "https://user@github.com/"})
            assertFalse(AndroidRelease.permitted(new URL(url)));
    }
}
