package fr.looptok.app;

import android.content.ClipData;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.text.Html;
import android.text.Spanned;
import android.text.style.URLSpan;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;

/** A link and the attachments supplied for the same Android share item. */
final class SharedMedia {
    TikTok.Link link;
    final LinkedHashSet<Uri> files = new LinkedHashSet<>();

    static List<SharedMedia> read(Intent intent) {
        boolean multiple = Intent.ACTION_SEND_MULTIPLE.equals(intent.getAction());
        List<SharedMedia> items = new ArrayList<>();
        SharedMedia first = item(items, 0);
        Bundle extras = intent.getExtras();
        if (extras != null) {
            for (String key : List.of(Intent.EXTRA_TEXT, Intent.EXTRA_HTML_TEXT, Intent.EXTRA_STREAM)) {
                Object value = extras.get(key);
                boolean html = Intent.EXTRA_HTML_TEXT.equals(key);
                if (value instanceof List<?> values) {
                    for (int i = 0; i < values.size(); i++)
                        item(items, multiple ? i : 0).accept(values.get(i), html);
                } else {
                    first.accept(value, html);
                }
            }
        }
        first.accept(intent.getData(), false);
        ClipData clip = intent.getClipData();
        if (clip != null) {
            for (int i = 0; i < clip.getItemCount(); i++) {
                ClipData.Item part = clip.getItemAt(i);
                SharedMedia target = item(items, multiple ? i : 0);
                target.accept(part.getText(), false);
                target.accept(part.getHtmlText(), true);
                target.accept(part.getUri(), false);
            }
        }
        if (extras != null) {
            first.accept(extras.get(Intent.EXTRA_SUBJECT), false);
            first.accept(extras.get(Intent.EXTRA_TITLE), false);
        }
        return items;
    }

    private static SharedMedia item(List<SharedMedia> items, int index) {
        while (items.size() <= index) items.add(new SharedMedia());
        return items.get(index);
    }

    private void accept(Object value, boolean html) {
        if (value instanceof Uri uri && "content".equals(uri.getScheme())) {
            files.add(uri);
            return;
        }
        if (link != null || !(value instanceof CharSequence || value instanceof Uri)) return;
        CharSequence text = value instanceof CharSequence chars ? chars : value.toString();
        link = linkIn(text, html);
    }

    static TikTok.Link linkIn(CharSequence text, boolean html) {
        if (html) text = Html.fromHtml(text.toString(), Html.FROM_HTML_MODE_COMPACT);
        TikTok.Link link = TikTok.findOrNull(text.toString());
        if (link == null && text instanceof Spanned spans) {
            for (URLSpan span : spans.getSpans(0, spans.length(), URLSpan.class)) {
                link = TikTok.findOrNull(span.getURL());
                if (link != null) break;
            }
        }
        return link;
    }
}
