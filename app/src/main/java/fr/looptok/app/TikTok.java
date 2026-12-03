package fr.looptok.app;

import android.content.Context;
import android.net.Uri;
import org.json.JSONArray;
import org.json.JSONException;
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
import java.net.URISyntaxException;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.zip.GZIPInputStream;

final class TikTok {
    static final String AGENT = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/145.0.0.0 Safari/537.36";
    private static final Pattern LINK = Pattern.compile("(?i)\\b(?:https?://)?(?:[a-z0-9-]+\\.)*tiktok\\.com/[^\\s\\p{Z}\\p{Cf}<>\\x22]+");
    private static final Pattern MEDIA_ID = Pattern.compile("[0-9]{10,22}");
    private static final Pattern CONTENT_RANGE = Pattern.compile("bytes 0-(\\d+)/(\\d+)", Pattern.CASE_INSENSITIVE);
    private static final Pattern POST = Pattern.compile("/(?:video|photo|v)/(\\d{10,22})(?:[/.]|$)");
    private static final Pattern SOUND = Pattern.compile("/(?:music|sound)/(?:[^/]*-)?(\\d{10,22})(?:[/.]|$)");
    private static final Pattern STATE = Pattern.compile("<script\\b[^>]*\\bid=[\"']__UNIVERSAL_DATA_FOR_REHYDRATION__[\"'][^>]*>(.*?)</script>", Pattern.DOTALL);
    private final CookieManager cookies = new CookieManager(null, CookiePolicy.ACCEPT_ORIGINAL_SERVER);
    private android.webkit.CookieManager pageCookies;
    record Link(String url, String key, String id, boolean sound) {}
    record Detail(Link link, JSONObject entry) {}
    record AudioSource(List<String> urls, String title, String artist, float loudness, boolean music) {}
    record Media(Link page, List<AudioSource> sources, Link soundPage) {}
    record Download(AudioFiles.Audio audio, AudioSource source) {}

    static Link find(String text) throws IOException {
        Link link = findOrNull(text);
        if (link != null) return link;
        throw new IOException("Partage le lien d’un son ou d’une vidéo TikTok.");
    }

    static Link findOrNull(String text) {
        if (text == null) return null;
        Matcher m = LINK.matcher(text);
        while (m.find()) {
            String s = m.group().replaceFirst("[)\\]}>.,;!?'»’…]+$", "");
            if (!s.toLowerCase(Locale.ROOT).startsWith("http")) s = "https://" + s;
            try {
                URL url = new URL(s.replaceFirst("(?i)^http://", "https://"));
                if (allowed(url, false)) return identify(url);
            } catch (Exception ignored) {}
        }
        return null;
    }

    private static Link identify(URL url) {
        String path = url.getPath();
        Matcher sound = SOUND.matcher(path), post = POST.matcher(path);
        boolean isSound = sound.find();
        String id = isSound ? sound.group(1) : post.find() ? post.group(1) : null;
        // Some mobile share links carry the item ID or redirect information in the query.
        if (id == null && url.getQuery() != null) {
            Uri uri = Uri.parse(url.toExternalForm());
            for (String param : List.of("item_id", "share_item_id", "modal_id", "music_id")) {
                String value = uri.getQueryParameter(param);
                if (value != null && MEDIA_ID.matcher(value).matches()) {
                    id = value;
                    isSound = param.equals("music_id");
                    break;
                }
            }
        }
        String clean = "https://" + url.getHost().toLowerCase(Locale.ROOT) + path;
        String request = url.getQuery() == null ? clean : clean + "?" + url.getQuery();
        String key = id == null ? clean : (isSound ? "sound/" : "post/") + id;
        // Only a short code identifies the item before the redirect, never a generic query route.
        if (id == null && url.getQuery() != null && !(path.startsWith("/t/") ||
                (url.getHost().matches("(?i)v[mt]\\.tiktok\\.com") && path.length() > 1))) key = null;
        return new Link(request, key, id, isSound);
    }

    Media resolve(Context context, Link input) throws Exception {
        HttpURLConnection conn = open(input.url, false, null);
        String html;
        Link link;
        try {
            Link destination = identify(conn.getURL());
            link = input.id != null && (!input.id.equals(destination.id) || input.sound != destination.sound) ? input : destination;
            try (InputStream in = stream(conn)) { html = readText(in); }
        } finally { conn.disconnect(); }
        Detail detail = null;
        Matcher match = STATE.matcher(html);
        if (match.find()) {
            try {
                JSONObject scope = new JSONObject(match.group(1)).optJSONObject("__DEFAULT_SCOPE__");
                detail = detail(link, child(scope, "webapp.video-detail", "itemInfo", "itemStruct"), false);
                if (detail == null) detail = detail(link, child(scope, "webapp.music-detail", "musicInfo", "music"), true);
            } catch (JSONException ignored) { /* The web player can also publish the page data after loading. */ }
        }
        if (detail == null) {
            detail = TikTokPage.read(context, link);
            if (detail != null) pageCookies = android.webkit.CookieManager.getInstance();
        }
        if (detail == null) {
            throw new IOException("TikTok ne donne pas accès à ce média. Tu peux aussi importer un fichier audio ou vidéo.");
        }
        link = detail.link;
        JSONObject entry = detail.entry;
        if (link.sound) return new Media(link, List.of(music(entry)), null);
        if (entry.optBoolean("privateItem") || entry.optBoolean("secret") || entry.optBoolean("isProhibited"))
            throw new IOException("Cette publication n’est pas accessible.");
        JSONObject song = entry.optJSONObject("music");
        List<AudioSource> sources = new ArrayList<>();
        JSONObject video = entry.optJSONObject("video");
        if (video != null && entry.optJSONObject("imagePost") == null) {
            List<String> urls = videoUrls(video);
            if (!urls.isEmpty()) {
                JSONObject volume = video.optJSONObject("volumeInfo");
                float loudness = volume == null ? Float.NaN : (float) volume.optDouble("Loudness", Double.NaN);
                JSONObject author = entry.optJSONObject("author");
                String handle = author == null ? "" : author.optString("uniqueId");
                String fallback = song == null ? "Son TikTok" : song.optString("title", "Son TikTok");
                sources.add(new AudioSource(urls, Library.clean(entry.optString("desc"), fallback),
                        handle.isEmpty() ? "TikTok" : "@" + handle, loudness, false));
            }
        }
        if (song != null) sources.add(music(song));
        return new Media(link, sources, soundPage(song));
    }

    static Detail detail(Link page, JSONObject entry, boolean sound) {
        if (entry == null) return null;
        String id = entry.optString("id");
        if (!MEDIA_ID.matcher(id).matches() || (page.id != null && (!page.id.equals(id) || page.sound != sound))) return null;
        if (sound && musicUrls(entry).isEmpty()) return null;
        if (!sound && !entry.has("video") && !entry.has("imagePost") && !entry.has("music") && !entry.optBoolean("privateItem")
                && !entry.optBoolean("secret") && !entry.optBoolean("isProhibited")) return null;
        String referer = Uri.parse(page.url).buildUpon().clearQuery().build().toString();
        return new Detail(new Link(referer, (sound ? "sound/" : "post/") + id, id, sound), entry);
    }

    private static AudioSource music(JSONObject m) {
        String artist = Library.clean(m.optString("authorName"), "TikTok");
        String title = Library.clean(m.optString("title"), "Son de " + artist);
        if (title.equalsIgnoreCase("original sound") || title.equalsIgnoreCase("son original")) title = "Son de " + artist;
        return new AudioSource(musicUrls(m), title, artist, Float.NaN, true);
    }

    private static Link soundPage(JSONObject song) {
        if (song == null) return null;
        String id = song.optString("id");
        if (!MEDIA_ID.matcher(id).matches()) return null;
        Link shared = findOrNull(song.optString("shareUrl"));
        if (shared != null && shared.sound && id.equals(shared.id)) return shared;
        String slug = song.optString("title").replaceAll("[^\\p{L}\\p{M}\\p{N}]+", "-").replaceAll("^-|-$", "");
        String path = Uri.encode((slug.isEmpty() ? "original-sound" : slug) + "-" + id);
        return new Link("https://www.tiktok.com/music/" + path, "sound/" + id, id, true);
    }

    static JSONObject child(JSONObject obj, String... path) {
        for (String key : path) obj = obj == null ? null : obj.optJSONObject(key);
        return obj;
    }
    private static void collectUrls(LinkedHashSet<String> urls, Object value) {
        if (value instanceof JSONObject address) {
            for (String k : List.of("UrlList", "urlList", "url_list")) {
                if (address.optJSONArray(k) != null) { value = address.optJSONArray(k); break; }
            }
        }
        if (value instanceof String url && !url.isEmpty()) urls.add(url);
        if (value instanceof JSONArray list) {
            for (int i = 0; i < list.length(); i++) {
                if (list.opt(i) instanceof String url && !url.isEmpty()) urls.add(url);
            }
        }
    }

    private static List<String> musicUrls(JSONObject music) {
        LinkedHashSet<String> urls = new LinkedHashSet<>();
        collectUrls(urls, music.opt("playUrl"));
        collectUrls(urls, music.opt("play_url"));
        return new ArrayList<>(urls);
    }

    private static List<String> videoUrls(JSONObject video) {
        LinkedHashSet<String> urls = new LinkedHashSet<>();
        collectUrls(urls, video.opt("playAddr"));
        collectUrls(urls, video.opt("play_addr"));
        collectUrls(urls, video.opt("downloadAddr"));
        collectUrls(urls, video.opt("download_addr"));
        JSONArray variants = video.optJSONArray("bitrateInfo");
        if (variants == null) variants = video.optJSONArray("bit_rate");
        if (variants != null) {
            for (int i = 0; i < variants.length(); i++) {
                JSONObject variant = variants.optJSONObject(i);
                if (variant == null) continue;
                collectUrls(urls, variant.opt("PlayAddr"));
                collectUrls(urls, variant.opt("playAddr"));
                collectUrls(urls, variant.opt("play_addr"));
            }
        }
        return new ArrayList<>(urls);
    }

    Download downloadAudio(Context context, Media media, File input, File output) throws Exception {
        try {
            return downloadSources(media, input, output);
        } catch (IOException unavailable) {
            if (media.soundPage == null) throw unavailable;
            try { return downloadSources(resolve(context, media.soundPage), input, output); }
            catch (IOException fallback) { fallback.addSuppressed(unavailable); throw fallback; }
        }
    }

    private Download downloadSources(Media media, File input, File output) throws IOException {
        IOException last = null;
        for (AudioSource source : media.sources) {
            for (String url : source.urls) {
                try { return new Download(downloadAndExtract(url, media.page.url, input, output), source); }
                catch (IOException unavailable) { last = unavailable; }
            }
        }
        if (last != null) throw last;
        throw new IOException("TikTok ne fournit aucune piste audio accessible pour cette publication.");
    }

    private AudioFiles.Audio downloadAndExtract(String address, String page, File input, File output) throws IOException {
        HttpURLConnection conn = open(address, true, page);
        try {
            long expected = conn.getContentLengthLong();
            if (expected > AudioFiles.MAX_INPUT) throw new IOException("Ce fichier dépasse la limite de 512 Mo.");
            String type = conn.getContentType();
            if (type != null && (type.startsWith("text/html") || type.contains("json")))
                throw new IOException("TikTok a renvoyé une page à la place du média.");
            try (InputStream in = stream(conn); FileOutputStream out = new FileOutputStream(input)) {
                AudioFiles.copy(in, out, AudioFiles.MAX_INPUT);
            }
            if (conn.getResponseCode() == HttpURLConnection.HTTP_PARTIAL) {
                String range = conn.getHeaderField("Content-Range");
                Matcher bytes = CONTENT_RANGE.matcher(range == null ? "" : range);
                if (!bytes.matches() || !Long.toString(input.length() - 1).equals(bytes.group(1))
                        || !Long.toString(input.length()).equals(bytes.group(2)))
                    throw new IOException("Le téléchargement du média est incomplet.");
            }
            if (expected >= 0 && conn.getContentEncoding() == null && input.length() != expected)
                throw new IOException("Le téléchargement du média est incomplet.");
        } finally { conn.disconnect(); }
        return AudioFiles.extract(input, output);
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

    private HttpURLConnection open(String address, boolean media, String referer) throws IOException {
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
                // The web player may have established the session that issued the media URL.
                if (pageCookies != null) {
                    String scoped = pageCookies.getCookie(url.toExternalForm());
                    if (scoped != null && !scoped.isEmpty()) c.setRequestProperty("Cookie", scoped);
                }
                int status = c.getResponseCode();
                cookies.put(uri, c.getHeaderFields());
                if (pageCookies != null) {
                    for (Map.Entry<String,List<String>> header : c.getHeaderFields().entrySet()) {
                        if ("Set-Cookie".equalsIgnoreCase(header.getKey())) {
                            for (String cookie : header.getValue()) pageCookies.setCookie(url.toExternalForm(), cookie);
                        }
                    }
                }
                if (status >= 300 && status < 400 && c.getHeaderField("Location") != null) {
                    url = new URL(url, c.getHeaderField("Location"));
                    c.disconnect();
                    continue;
                }
                if (status < 200 || status >= 300) throw new IOException(status == 404 || status == 410
                        ? "Ce média TikTok n’est plus disponible." : "TikTok n’a pas rendu ce média accessible (" + status + ").");
                return c;
            } catch (URISyntaxException invalid) {
                c.disconnect();
                throw new IOException("L’adresse fournie par TikTok est illisible.", invalid);
            } catch (IOException | RuntimeException e) { c.disconnect(); throw e; }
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
