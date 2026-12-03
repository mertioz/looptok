package fr.looptok.app;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import android.webkit.RenderProcessGoneDetail;
import android.webkit.WebResourceRequest;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import androidx.webkit.WebViewCompat;
import androidx.webkit.WebViewFeature;
import org.json.JSONObject;
import org.json.JSONTokener;

import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

/** Some sound pages publish their metadata only after the first-party web player loads. */
final class TikTokPage {
    private final Handler main = new Handler(Looper.getMainLooper());
    private final CountDownLatch finished = new CountDownLatch(1);
    private WebView view;
    private TikTok.Detail result;
    private TikTok.Link link;
    private boolean followedCanonical;
    private static final Set<String> ORIGINS = Set.of("https://tiktok.com", "https://www.tiktok.com",
            "https://m.tiktok.com", "https://vm.tiktok.com", "https://vt.tiktok.com");
    private static final String OBSERVE = """
        (() => {
          if (window.__loopTokReading) return;
          window.__loopTokReading = true;
          const sharedId = TARGET_ID, sharedSound = TARGET_IS_SOUND;
          const canonicalUrl = () => document.querySelector('link[rel="canonical"]')?.href
            || document.querySelector('meta[property="og:url"]')?.content;
          function target() {
            if (sharedId) return { id: sharedId, sound: sharedSound };
            for (const address of [location.href, canonicalUrl()]) {
              if (!address) continue;
              let url;
              try { url = new URL(address, location.href); } catch (_) { continue; }
              if (url.protocol !== 'https:' || !/(^|\\.)tiktok\\.com$/.test(url.hostname)) continue;
              const post = url.pathname.match(/\\/(?:video|photo|v)\\/(\\d{10,22})(?:[/.]|$)/);
              if (post) return { id: post[1], sound: false };
              const music = url.pathname.match(/\\/(?:music|sound)\\/(?:[^/]*-)?(\\d{10,22})(?:[/.]|$)/);
              if (music) return { id: music[1], sound: true };
            }
            return null;
          }
          const relevant = url => /\\/api\\/(music\\/(detail|item_list)|item\\/detail)(?:[/?]|$)/.test(url);
          function take(data, primary = false) {
            if (!data || window.__loopTokEntry) return;
            const post = data.itemInfo?.itemStruct;
            const music = data.musicInfo?.music;
            const requested = target();
            if (!requested && !primary) return;
            const sound = requested ? requested.sound : !post && !!music;
            const candidates = sound
              ? [music, post?.music, ...(data.itemList || []).slice(0,40).map(x => x.music)]
              : [post, ...(data.itemList || []).slice(0,40)];
            const entry = candidates.find(x => x && (!requested || String(x.id) === requested.id) &&
              (sound ? x.playUrl || x.play_url : x.video || x.imagePost || x.music));
            if (entry) window.__loopTokEntry = JSON.stringify({ entry, sound, page: location.href });
          }
          let previousState;
          window.__loopTokRead = () => {
            if (!window.__loopTokEntry) {
              const state = document.getElementById('__UNIVERSAL_DATA_FOR_REHYDRATION__')?.textContent;
              if (state && state !== previousState) {
                previousState = state;
                try {
                  const scope = JSON.parse(state).__DEFAULT_SCOPE__;
                  take({ itemInfo: scope?.['webapp.video-detail']?.itemInfo,
                         musicInfo: scope?.['webapp.music-detail']?.musicInfo }, true);
                } catch (_) {}
              }
            }
            if (window.__loopTokEntry) return window.__loopTokEntry;
            const canonical = canonicalUrl();
            if (canonical) {
              try {
                const url = new URL(canonical, location.href);
                if (url.pathname !== location.pathname) return JSON.stringify({ canonical: url.href });
              } catch (_) {}
            }
            return null;
          };
          const oldFetch = window.fetch;
          window.fetch = function(...args) {
            const promise = oldFetch.apply(this,args);
            promise.then(response => {
              if (relevant(response.url)) response.clone().json().then(take).catch(() => {});
            }).catch(() => {});
            return promise;
          };
          const oldOpen = XMLHttpRequest.prototype.open;
          XMLHttpRequest.prototype.open = function(method,url,...rest) {
            if (relevant(String(url))) this.addEventListener('load',() => {
              try { take(this.responseType === 'json' ? this.response : JSON.parse(this.responseText)); } catch (_) {}
            });
            return oldOpen.call(this,method,url,...rest);
          };
        })()
        """;
    static TikTok.Detail read(Context context, TikTok.Link link) throws InterruptedException {
        TikTokPage page = new TikTokPage();
        page.link = link;
        page.main.post(() -> page.start(context.getApplicationContext(),link));
        try {
            return page.finished.await(32, TimeUnit.SECONDS) ? page.result : null;
        } finally { page.main.post(page::close); }
    }

    private void start(Context context, TikTok.Link link) {
        try {
            String js = OBSERVE.replace("TARGET_ID", link.id() == null ? "null" : JSONObject.quote(link.id()))
                    .replace("TARGET_IS_SOUND", Boolean.toString(link.sound()));
            view = new WebView(context);
            view.getSettings().setJavaScriptEnabled(true);
            view.getSettings().setDomStorageEnabled(true);
            view.getSettings().setAllowFileAccess(false);
            view.getSettings().setAllowContentAccess(false);
            view.getSettings().setLoadsImagesAutomatically(false);
            view.getSettings().setMediaPlaybackRequiresUserGesture(true);
            view.getSettings().setUserAgentString(TikTok.AGENT);
            boolean documentStart = WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT);
            if (documentStart) WebViewCompat.addDocumentStartJavaScript(view, js, ORIGINS);
            view.setWebViewClient(new WebViewClient() {
                @Override public boolean shouldOverrideUrlLoading(WebView w, WebResourceRequest request) {
                    return !ORIGINS.contains(request.getUrl().getScheme() + "://" + request.getUrl().getAuthority());
                }
                @Override public void onPageStarted(WebView w, String url, android.graphics.Bitmap icon) {
                    if (!documentStart) w.evaluateJavascript(js, null);
                }
                @Override public boolean onRenderProcessGone(WebView w, RenderProcessGoneDetail detail) {
                    finished.countDown();
                    return true;
                }
            });
            view.loadUrl(link.url());
            main.postDelayed(this::poll, 400);
        } catch (RuntimeException e) { finished.countDown(); }
    }
    private void poll() {
        if (view == null || finished.getCount() == 0) return;
        view.evaluateJavascript("window.__loopTokRead?.() || null", value -> {
            if (view == null) return;
            if (value != null && !value.equals("null") && value.length() < 1024 * 1024) {
                try {
                    Object raw = new JSONTokener(value).nextValue();
                    if (raw instanceof String s) {
                        JSONObject data = new JSONObject(s);
                        if (data.has("entry")) {
                            TikTok.Link page = TikTok.findOrNull(data.optString("page"));
                            TikTok.Link requested = link.id() == null && page != null ? page : link;
                            result = TikTok.detail(requested, data.optJSONObject("entry"), data.optBoolean("sound"));
                        } else if (!followedCanonical) {
                            TikTok.Link page = TikTok.findOrNull(data.optString("canonical"));
                            if (page != null && page.id() != null && (link.id() == null
                                    || (link.id().equals(page.id()) && link.sound() == page.sound()))) {
                                followedCanonical = true;
                                link = page;
                                view.loadUrl(page.url());
                            }
                        }
                    }
                } catch (Exception ignored) {}
            }
            if (result != null) finished.countDown();
            else main.postDelayed(this::poll, 400);
        });
    }
    private void close() {
        main.removeCallbacksAndMessages(null);
        if (view != null) {
            view.stopLoading();
            view.destroy();
            view = null;
        }
    }
}
