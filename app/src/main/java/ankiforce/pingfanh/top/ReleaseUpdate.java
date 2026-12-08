package ankiforce.pingfanh.top;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.math.BigInteger;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.regex.Pattern;

final class ReleaseUpdate {
    static final String RELEASES = "https://github.com/pingfanH/AnkiForce/releases";
    private static final Pattern VERSION = Pattern.compile("[vV]?[0-9]+(?:\\.[0-9]+)*");
    record Release(String tag, String link, boolean apk) {}

    static Release latest() throws IOException, JSONException {
        URL api = new URL("https://api.github.com/repos/pingfanH/AnkiForce/releases/latest");
        HttpURLConnection connection = (HttpURLConnection) api.openConnection();
        try {
            connection.setConnectTimeout(8000);
            connection.setReadTimeout(10000);
            connection.setRequestProperty("User-Agent", "AnkiForce/" + BuildConfig.VERSION_NAME);
            connection.setRequestProperty("Accept", "application/vnd.github+json");
            int status = connection.getResponseCode();
            if (status == 404) return null;
            if (status != 200) throw new IOException("HTTP " + status);
            StringBuilder json = new StringBuilder();
            try (BufferedReader reader = new BufferedReader(new InputStreamReader(connection.getInputStream(), StandardCharsets.UTF_8))) {
                for (String line; (line = reader.readLine()) != null;) json.append(line);
            }
            return parse(new JSONObject(json.toString()));
        } finally { connection.disconnect(); }
    }

    static Release parse(JSONObject json) throws JSONException {
        if (json.optBoolean("draft") || json.optBoolean("prerelease")) return null;
        String tag = json.getString("tag_name");
        if (!VERSION.matcher(tag).matches()) throw new JSONException("无法识别的版本号");
        JSONArray assets = json.optJSONArray("assets");
        String first = null;
        if (assets != null) for (int i = 0; i < assets.length(); i++) {
            JSONObject asset = assets.getJSONObject(i);
            String name = asset.optString("name"), url = asset.optString("browser_download_url");
            if (!name.endsWith(".apk") || !url.startsWith(RELEASES + "/download/") || !url.endsWith(".apk")) continue;
            if (name.equalsIgnoreCase("AnkiForce.apk")) return new Release(tag, url, true);
            if (first == null) first = url;
        }
        return first == null ? new Release(tag, RELEASES + "/tag/" + tag, false) : new Release(tag, first, true);
    }

    static int compare(String first, String second) {
        String[] a = first.replaceFirst("^[vV]", "").split("\\."), b = second.replaceFirst("^[vV]", "").split("\\.");
        for (int i = 0; i < Math.max(a.length, b.length); i++) {
            BigInteger x = i < a.length ? new BigInteger(a[i]) : BigInteger.ZERO;
            BigInteger y = i < b.length ? new BigInteger(b[i]) : BigInteger.ZERO;
            int diff = x.compareTo(y);
            if (diff != 0) return diff;
        }
        return 0;
    }
}
