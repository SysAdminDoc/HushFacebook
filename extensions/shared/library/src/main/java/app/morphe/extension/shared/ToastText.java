/*
 * Copyright 2026 HushThreads contributors
 * https://github.com/SysAdminDoc/HushThreads
 */
package app.morphe.extension.shared;

import android.content.Context;
import android.os.Build;
import android.text.StaticLayout;
import android.text.TextPaint;
import android.widget.Toast;

import java.text.BreakIterator;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;

/**
 * Splits a message into toasts Android shows whole. From Android 12 the system draws a text toast
 * and cuts it after two lines, so a longer message goes out as several toasts, which queue.
 */
public final class ToastText {

    private ToastText() {}

    /** The lines Android 12 and newer leave a text toast. */
    static final int LINES = 2;

    /**
     * The width of one of those lines, in text sizes. An S22 at font scale 1 cut its toasts at 15.1
     * text sizes, the ellipsis included. The rest is room for a phone with a wider font.
     */
    static final float LINE_WIDTH = 14.5f;

    /** Any size does, since the width above is counted in it. Large, so rounding doesn't matter. */
    static final float TEXT_SIZE = 100f;

    /**
     * Shows [message], as one toast after another where one would lose its end. Call it on the main
     * thread, like the toasts themselves.
     *
     * @param duration Either {@link Toast#LENGTH_SHORT} or {@link Toast#LENGTH_LONG}.
     */
    public static void show(Context context, String message, int duration) {
        for (String part : parts(context, message)) Toast.makeText(context, part, duration).show();
    }

    /** [message] as the toasts to show one after another: itself alone where it fits. */
    public static List<String> parts(Context context, String message) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return Collections.singletonList(message);

        Locale locale = L10n.locale(context);
        TextPaint paint = new TextPaint();
        paint.setTextSize(TEXT_SIZE);
        paint.setTextLocale(locale);
        // The toast's text grows with the phone's font size and its width doesn't.
        float scale = Math.max(1f, context.getResources().getConfiguration().fontScale);
        int width = Math.round(TEXT_SIZE * LINE_WIDTH / scale);
        if (cutAt(message, paint, width) < 0) return Collections.singletonList(message);

        List<String> parts = new ArrayList<>();
        String held = "";
        BreakIterator sentences = BreakIterator.getSentenceInstance(locale);
        sentences.setText(message);
        int from = sentences.first();
        for (int to = sentences.next(); to != BreakIterator.DONE; from = to, to = sentences.next()) {
            String sentence = message.substring(from, to);
            if (cutAt((held + sentence).trim(), paint, width) < 0) {
                held += sentence;
                continue;
            }
            add(parts, held);
            // A sentence too long for a toast of its own goes on in the next one.
            held = sentence.trim();
            for (int cut = cutAt(held, paint, width); cut > 0; cut = cutAt(held, paint, width)) {
                add(parts, held.substring(0, cut));
                held = held.substring(cut);
            }
        }
        add(parts, held);
        return parts;
    }

    private static void add(List<String> parts, String part) {
        String text = part.trim();
        if (!text.isEmpty()) parts.add(text);
    }

    /** Where Android would cut [text], or -1 when all of it shows. */
    static int cutAt(String text, TextPaint paint, int width) {
        StaticLayout lines = StaticLayout.Builder.obtain(text, 0, text.length(), paint, width).build();
        return lines.getLineCount() > LINES ? lines.getLineStart(LINES) : -1;
    }
}
