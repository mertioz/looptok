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
    private JSONObject result;
    private static final String OBSERVE = """
        (() => {
          if (window.__loopTokReading) return;
          window.__loopTokReading = true;
          const wanted = TARGET_ID, sound = TARGET_IS_SOUND;
          const relevant = url => /\\/api\\/(music\\/(detail|item_list)|item\\/detail)\\//.test(url);
          function take(data) {
            if (!data || window.__loopTokEntry) return;
            const post = data.itemInfo?.itemStruct;
            const candidates = sound
              ? [data.musicInfo?.music, post?.music, ...(data.itemList || []).slice(0,40).map(x => x.music)]
              : [post, ...(data.itemList || []).slice(0,40)];
            const entry = candidates.find(x => x && String(x.id) === wanted &&
              (sound ? x.playUrl : x.video || x.imagePost));
            if (entry) window.__loopTokEntry = JSON.stringify(entry);
          }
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
    static JSONObject read(Context context, TikTok.Link link) throws InterruptedException {
        TikTokPage page = new TikTokPage();
        page.main.post(() -> page.start(context.getApplicationContext(),link));
        try {
            return page.finished.await(32, TimeUnit.SECONDS) ? page.result : null;
        } finally { page.main.post(page::close); }
    }

    private void start(Context context, TikTok.Link link) {
        try {
            String js = OBSERVE.replace("TARGET_ID", JSONObject.quote(link.id()))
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
            if (documentStart) WebViewCompat.addDocumentStartJavaScript(view, js, Set.of("https://www.tiktok.com", "https://m.tiktok.com"));
            view.setWebViewClient(new WebViewClient() {
                @Override public boolean shouldOverrideUrlLoading(WebView w, WebResourceRequest request) {
                    String h = request.getUrl().getHost();
                    return !"https".equals(request.getUrl().getScheme()) || !("www.tiktok.com".equals(h) || "m.tiktok.com".equals(h));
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
        view.evaluateJavascript("window.__loopTokEntry || null", value -> {
            if (view == null) return;
            if (value != null && !value.equals("null") && value.length() < 1024 * 1024) {
                try {
                    Object raw = new JSONTokener(value).nextValue();
                    if (raw instanceof String s) result = new JSONObject(s);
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
