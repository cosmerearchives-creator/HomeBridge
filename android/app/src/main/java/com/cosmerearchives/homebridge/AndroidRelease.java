package com.cosmerearchives.homebridge;

import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Set;
import org.json.JSONArray;

record AndroidRelease(int version, String url, long size, String digest) {
    private static final String REPO = "cosmerearchives-creator/HomeBridge";
    private static final String APK = "HomeBridge-Android.apk";
    private static final Set<String> HOSTS = Set.of("api.github.com", "github.com",
        "release-assets.githubusercontent.com", "objects.githubusercontent.com");

    static AndroidRelease latest(long installed) throws Exception {
        var bytes = new ByteArrayOutputStream();
        fetch("https://api.github.com/repos/" + REPO + "/releases?per_page=50", bytes, 4194304);
        return select(new JSONArray(bytes.toString(StandardCharsets.UTF_8.name())), installed);
    }

    static AndroidRelease select(JSONArray releases, long installed) throws Exception {
        AndroidRelease best = null;
        for (int i = 0; i < releases.length(); i++) {
            var release = releases.getJSONObject(i);
            String tag = release.optString("tag_name");
            if (release.optBoolean("draft", true) || !tag.matches("android-preview-[1-9][0-9]{0,8}")) continue;
            int version = Integer.parseInt(tag.substring("android-preview-".length()));
            if (version <= installed || (best != null && version <= best.version)) continue;
            String url = "https://github.com/" + REPO + "/releases/download/" + tag + "/" + APK;
            var assets = release.getJSONArray("assets");
            for (int j = 0; j < assets.length(); j++) {
                var asset = assets.getJSONObject(j);
                long size = asset.optLong("size");
                String hash = asset.optString("digest");
                if (APK.equals(asset.optString("name")) && url.equals(asset.optString("browser_download_url"))
                    && size > 0 && size <= 100L * 1024 * 1024 && hash.matches("sha256:[0-9a-fA-F]{64}"))
                    best = new AndroidRelease(version, url, size, hash.substring(7));
            }
        }
        return best;
    }

    static boolean permitted(URL url) {
        return "https".equals(url.getProtocol()) && HOSTS.contains(url.getHost())
            && url.getUserInfo() == null && (url.getPort() == -1 || url.getPort() == 443);
    }

    private static void fetch(String address, OutputStream output, long limit) throws Exception {
        URL url = new URL(address);
        long started = System.nanoTime();
        for (int redirect = 0; redirect <= 5 && permitted(url); redirect++) {
            var connection = (HttpURLConnection)url.openConnection();
            try {
                connection.setInstanceFollowRedirects(false);
                connection.setConnectTimeout(10000);
                connection.setReadTimeout(20000);
                connection.setRequestProperty("User-Agent", "HomeBridge-Android");
                int status = connection.getResponseCode();
                if (status >= 300 && status < 400) {
                    url = new URL(url, connection.getHeaderField("Location"));
                    continue;
                }
                if (status != 200 || connection.getContentLengthLong() > limit) throw new IOException();
                try (var input = connection.getInputStream()) {
                    byte[] buffer = new byte[65536];
                    for (int n; (n = input.read(buffer)) != -1;) {
                        limit -= n;
                        if (limit < 0 || Thread.currentThread().isInterrupted()
                            || System.nanoTime() - started > 180_000_000_000L) throw new IOException();
                        output.write(buffer, 0, n);
                    }
                }
                return;
            } finally { connection.disconnect(); }
        }
        throw new IOException("Unexpected update redirect.");
    }

    void download(File file) throws Exception {
        var sha = MessageDigest.getInstance("SHA-256");
        try (var output = new java.security.DigestOutputStream(new FileOutputStream(file), sha)) {
            fetch(url, output, size);
        }
        if (file.length() != size || !HomeBridgeProtocol.hex(sha.digest()).equalsIgnoreCase(digest))
            throw new IOException("Incomplete or invalid APK.");
    }
}
