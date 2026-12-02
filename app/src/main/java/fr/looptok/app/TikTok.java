package fr.looptok.app;

import android.content.Context;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.CookieManager;
import java.net.CookiePolicy;
import java.net.HttpURLConnection;
import java.net.URI;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.zip.GZIPInputStream;

final class TikTok {
    static final String AGENT = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/145.0.0.0 Safari/537.36";
    private static final Pattern LINK = Pattern.compile("(?i)\\b(?:https?://)?(?:[a-z0-9-]+\\.)*tiktok\\.com/[^\\s<>\\x22]+");
    private static final Pattern POST = Pattern.compile("/(?:video|photo|v)/(\\d{10,22})(?:[/.]|$)");
    private static final Pattern SOUND = Pattern.compile("/(?:music|sound)/(?:[^/]*-)?(\\d{10,22})(?:/|$)");
    private static final Pattern STATE = Pattern.compile("<script\\b[^>]*\\bid=[\"']__UNIVERSAL_DATA_FOR_REHYDRATION__[\"'][^>]*>(.*?)</script>", Pattern.DOTALL);
    private final CookieManager cookies = new CookieManager(null, CookiePolicy.ACCEPT_ORIGINAL_SERVER);
    record Link(String url, String key, String id, boolean sound) {}
    record Media(String url, String fallbackUrl, String title, String artist, String page, String key, float loudness) {}

    static Link find(String text) throws IOException {
        Matcher m = LINK.matcher(text == null ? "" : text);
        while (m.find()) {
            String s = m.group().replaceFirst("[)\\]}>.,;!?'»’…]+$", "");
            if (!s.toLowerCase(Locale.ROOT).startsWith("http")) s = "https://" + s;
            try {
                URL url = new URL(s.replaceFirst("(?i)^http://", "https://"));
                if (allowed(url, false)) return identify(url);
            } catch (Exception ignored) {}
        }
        throw new IOException("Partage le lien d’un son ou d’une vidéo TikTok.");
    }

    private static Link identify(URL url) {
        String path = url.getPath();
        Matcher sound = SOUND.matcher(path), post = POST.matcher(path);
        boolean isSound = sound.find();
        String id = isSound ? sound.group(1) : post.find() ? post.group(1) : null;
        // Share tracking parameters do not identify the media. The short path itself stays intact.
        String clean = "https://" + url.getHost().toLowerCase(Locale.ROOT) + path;
        return new Link(clean, id == null ? clean : (isSound ? "sound/" : "post/") + id, id, isSound);
    }

    Media resolve(Context context, Link input) throws Exception {
        HttpURLConnection conn = open(input.url, false, null);
        String html;
        Link link;
        try {
            link = identify(conn.getURL());
            try (InputStream in = stream(conn)) { html = readText(in); }
        } finally { conn.disconnect(); }
        if (link.id == null) {
            if (input.id != null) link = input;
            else throw new IOException("Ce lien ne mène pas à un son ou à une vidéo TikTok accessible.");
        }
        JSONObject entry = null;
        Matcher match = STATE.matcher(html);
        if (match.find()) {
            JSONObject scope = new JSONObject(match.group(1)).optJSONObject("__DEFAULT_SCOPE__");
            if (scope != null && link.sound) entry = child(scope, "webapp.music-detail", "musicInfo", "music");
            if (scope != null && !link.sound) entry = child(scope, "webapp.video-detail", "itemInfo", "itemStruct");
        }
        if (entry == null || !link.id.equals(entry.optString("id"))) entry = TikTokPage.read(context, link);
        if (entry == null || !link.id.equals(entry.optString("id"))) {
            throw new IOException("TikTok ne donne pas accès à ce média. Tu peux aussi importer un fichier audio ou vidéo.");
        }
        if (link.sound) return music(entry, link);
        if (entry.optBoolean("privateItem") || entry.optBoolean("secret") || entry.optBoolean("isProhibited"))
            throw new IOException("Cette publication n’est pas accessible.");
        JSONObject music = entry.optJSONObject("music");
        if (entry.optJSONObject("imagePost") != null && music != null) return music(music, link);
        JSONObject video = entry.optJSONObject("video");
        String download = address(video, "downloadAddr");
        if (download.isEmpty()) throw new IOException("TikTok ne propose pas cette vidéo au téléchargement. Partage sa page de son ou importe un fichier.");
        String playback = address(video, "playAddr");
        JSONObject volume = video.optJSONObject("volumeInfo");
        float loudness = volume == null ? Float.NaN : (float) volume.optDouble("Loudness", Double.NaN);
        JSONObject author = entry.optJSONObject("author");
        String handle = author == null ? "" : author.optString("uniqueId");
        String fallback = music == null ? "Son TikTok" : music.optString("title", "Son TikTok");
        return new Media(playback.isEmpty() ? download : playback, download,
                Library.clean(entry.optString("desc"), fallback), handle.isEmpty() ? "TikTok" : "@" + handle,
                link.url, link.key, loudness);
    }

    private static Media music(JSONObject m, Link link) throws IOException {
        String audio = address(m, "playUrl");
        if (audio.isEmpty()) throw new IOException("TikTok ne fournit pas de piste audio pour ce son.");
        String artist = Library.clean(m.optString("authorName"), "TikTok");
        String title = Library.clean(m.optString("title"), "Son de " + artist);
        if (title.equalsIgnoreCase("original sound") || title.equalsIgnoreCase("son original")) title = "Son de " + artist;
        return new Media(audio, audio, title, artist, link.url, link.key, Float.NaN);
    }

    static JSONObject child(JSONObject obj, String... path) {
        for (String key : path) obj = obj == null ? null : obj.optJSONObject(key);
        return obj;
    }
    private static String address(JSONObject obj, String key) {
        if (obj == null) return "";
        Object value = obj.opt(key);
        if (value instanceof String text) return text;
        if (value instanceof JSONObject address) {
            for (String k : List.of("UrlList", "urlList", "url_list")) {
                if (address.optJSONArray(k) != null) return address.optJSONArray(k).optString(0, "");
            }
        }
        return "";
    }
    void download(Media media, File target) throws Exception {
        HttpURLConnection conn;
        try {
            conn = open(media.url, true, media.page);
        } catch (IOException unavailable) {
            if (media.url.equals(media.fallbackUrl)) throw unavailable;
            conn = open(media.fallbackUrl, true, media.page);
        }
        try {
            if (conn.getContentLengthLong() > AudioFiles.MAX_INPUT) throw new IOException("Ce fichier dépasse la limite de 512 Mo.");
            try (InputStream in = stream(conn); FileOutputStream out = new FileOutputStream(target)) {
                AudioFiles.copy(in, out, AudioFiles.MAX_INPUT);
            }
        } finally { conn.disconnect(); }
    }

    private static boolean host(String h, String parent) { return h.equals(parent) || h.endsWith("." + parent); }
    private static boolean allowed(URL u, boolean media) {
        if (!u.getProtocol().equals("https") || u.getUserInfo() != null || (u.getPort() != -1 && u.getPort() != 443)) return false;
        String h = u.getHost().toLowerCase(Locale.ROOT);
        if (host(h,"tiktok.com")) return true;
        if (!media) return false;
        return host(h,"tiktokcdn.com") || host(h,"tiktokcdn-eu.com") || host(h,"tiktokcdn-us.com")
                || host(h,"tiktokv.com") || host(h,"tiktokv.us") || host(h,"tiktok.us")
                || host(h,"tiktokcdn-us.net") || host(h,"muscdn.com") || host(h,"byteoversea.com")
                || host(h,"akamaized.net") || host(h,"byteoversea.net");
    }

    private HttpURLConnection open(String address, boolean media, String referer) throws Exception {
        URL url = new URL(address);
        for (int i = 0; i < 9; i++) {
            if (!allowed(url, media)) throw new IOException("L’adresse fournie par TikTok n’est pas prise en charge.");
            HttpURLConnection c = (HttpURLConnection) url.openConnection();
            try {
                c.setInstanceFollowRedirects(false);
                c.setUseCaches(false);
                c.setConnectTimeout(12000);
                c.setReadTimeout(20000);
                c.setRequestProperty("User-Agent", AGENT);
                c.setRequestProperty("Accept-Language", "fr-FR,fr;q=0.9,en;q=0.7");
                c.setRequestProperty("Accept", media ? "*/*" : "text/html,application/xhtml+xml,*/*;q=0.8");
                c.setRequestProperty("Accept-Encoding", media ? "identity" : "gzip");
                if (referer != null) c.setRequestProperty("Referer", referer);
                URI uri = url.toURI();
                for (Map.Entry<String,List<String>> h : cookies.get(uri, Map.of()).entrySet()) {
                    if (!h.getValue().isEmpty()) c.setRequestProperty(h.getKey(), String.join("; ", h.getValue()));
                }
                int status = c.getResponseCode();
                cookies.put(uri, c.getHeaderFields());
                if (status >= 300 && status < 400 && c.getHeaderField("Location") != null) {
                    url = new URL(url, c.getHeaderField("Location"));
                    c.disconnect();
                    continue;
                }
                if (status < 200 || status >= 300) throw new IOException(status == 404 || status == 410
                        ? "Ce média TikTok n’est plus disponible." : "TikTok n’a pas rendu ce média accessible (" + status + ").");
                return c;
            } catch (Exception e) { c.disconnect(); throw e; }
        }
        throw new IOException("Le lien partagé contient trop de redirections.");
    }
    private static InputStream stream(HttpURLConnection c) throws IOException {
        return "gzip".equalsIgnoreCase(c.getContentEncoding()) ? new GZIPInputStream(c.getInputStream()) : c.getInputStream();
    }
    private static String readText(InputStream in) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buffer = new byte[32768];
        int n;
        while ((n = in.read(buffer)) != -1) {
            if (out.size() + n > 8 * 1024 * 1024) throw new IOException("La page TikTok est trop volumineuse.");
            out.write(buffer,0,n);
        }
        return out.toString(StandardCharsets.UTF_8.name());
    }
}
