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

    static Release latest() throws IOException {
        return latest(new URL("https://api.github.com/repos/pingfanH/AnkiForce/releases/latest"),
                new URL(RELEASES + "/latest"));
    }

    static Release latest(URL api, URL page) throws IOException {
        try {
            return fromApi(api);
        } catch (IOException | JSONException apiError) {
            try {
                return fromLatestPage(page);
            } catch (IOException pageError) {
                pageError.addSuppressed(apiError);
                throw pageError;
            }
        }
    }

    private static HttpURLConnection connect(URL url) throws IOException {
        HttpURLConnection connection = (HttpURLConnection) url.openConnection();
        connection.setConnectTimeout(5000);
        connection.setReadTimeout(7000);
        connection.setRequestProperty("User-Agent", "AnkiForce/" + BuildConfig.VERSION_NAME);
        return connection;
    }

    private static Release fromApi(URL api) throws IOException, JSONException {
        HttpURLConnection connection = connect(api);
        try {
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

    private static Release fromLatestPage(URL page) throws IOException {
        HttpURLConnection connection = connect(page);
        try {
            connection.setInstanceFollowRedirects(false);
            int status = connection.getResponseCode();
            if (status == 404) return null;
            if (status != 301 && status != 302 && status != 303 && status != 307 && status != 308)
                throw new IOException("GitHub release page: HTTP " + status);
            String location = connection.getHeaderField("Location");
            if (location == null) throw new IOException("Missing Location header on GitHub release page");
            String link = new URL(page, location).toExternalForm();
            if (link.equals(RELEASES) || link.equals(RELEASES + "/")) return null;
            String prefix = RELEASES + "/tag/";
            if (link.startsWith(prefix)) {
                String tag = link.substring(prefix.length());
                if (VERSION.matcher(tag).matches()) return new Release(tag, link, false);
            }
            throw new IOException("Unrecognized GitHub release URL");
        } finally { connection.disconnect(); }
    }

    static Release parse(JSONObject json) throws JSONException {
        if (json.optBoolean("draft") || json.optBoolean("prerelease")) return null;
        String tag = json.getString("tag_name");
        if (!VERSION.matcher(tag).matches()) throw new JSONException("Unrecognized version tag");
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
