/*
 * Copyright 2026 HushThreads contributors
 * https://github.com/SysAdminDoc/HushThreads
 */
package app.morphe.extension.shared;

import android.content.Context;
import android.content.res.Configuration;
import android.graphics.Typeface;
import android.os.Build;
import android.text.StaticLayout;
import android.text.TextDirectionHeuristics;
import android.text.TextPaint;
import android.text.TextUtils;
import android.util.DisplayMetrics;
import android.util.TypedValue;
import android.view.View;
import android.view.accessibility.AccessibilityManager;
import android.widget.Toast;

import androidx.annotation.RequiresApi;

import java.text.BreakIterator;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;

/**
 * Shows a message in toasts Android shows whole. From Android 12 the system draws a text toast
 * and cuts it after two lines, so a longer message goes out as several toasts, one after another.
 */
public final class ToastText {

    private ToastText() {}

    /** The lines Android 12 and newer leave a text toast. */
    private static final int LINES = 2;

    /**
     * The width of one of those lines, in text sizes. An S22 at font scale 1 cut its toasts at 15.1
     * text sizes, the ellipsis included. The rest is room for a phone with a wider font.
     */
    private static final float LINE_WIDTH = 14.5f;

    /** The size of a toast's text, in sp. */
    private static final float TOAST_SP = 14f;

    /**
     * Android keeps five of an app's toasts at a time and drops any after that without a word, so
     * the rest wait here. One place is left for a toast of Facebook's own.
     */
    private static final int MOST_QUEUED = 4;

    /** How long a long toast stays up, unless the phone's accessibility settings give more time to read. */
    private static final int LONG_TOAST_MS = 3_500;

    /** The rest of a message Android has the start of, and how many toasts it has. Main thread only. */
    private static final ArrayDeque<Toast> waiting = new ArrayDeque<>();
    private static int queued;

    /**
     * The newest message Android has none of yet. A newer one takes its place: twenty videos saved
     * in a row would otherwise go on saying so for a minute after the last.
     */
    private static final ArrayDeque<Toast> next = new ArrayDeque<>();

    /** Unicode's marks for text that reads from the right and from the left. They draw nothing. */
    private static final char RIGHT_TO_LEFT = (char) 0x200F;
    private static final char LEFT_TO_RIGHT = (char) 0x200E;

    /** Any size does, since the width above is counted in it. Large, so rounding doesn't matter. */
    private static final float TEXT_SIZE = 100f;

    /**
     * Shows [message], in as many toasts as it takes, after what is already on its way. Main thread only.
     *
     * @param duration Either {@link Toast#LENGTH_SHORT} or {@link Toast#LENGTH_LONG}.
     */
    public static void show(Context context, String message, int duration) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) {
            Toast.makeText(context, parts(context, message).get(0), duration).show();
            return;
        }
        next.clear();
        for (String part : parts(context, message)) next.add(Toast.makeText(context, part, duration));
        handOver(context);
    }

    /** Gives Android the next toasts, up to what it keeps, and again each time one of them is gone. */
    @RequiresApi(Build.VERSION_CODES.S)
    private static void handOver(Context context) {
        while (queued < MOST_QUEUED) {
            if (waiting.isEmpty()) {
                waiting.addAll(next);
                next.clear();
            }
            if (waiting.isEmpty()) return;
            Toast toast = waiting.remove();
            queued++;
            Runnable gone = new Runnable() {
                private boolean counted;

                @Override public void run() {
                    if (counted) return;
                    counted = true;
                    queued--;
                    handOver(context);
                }
            };
            toast.addCallback(new Toast.Callback() {
                @Override public void onToastHidden() {
                    Utils.runOnMainThreadNowOrLater(gone);
                }
            });
            // Android can also drop a toast, which is then never hidden. Go on without it well after
            // it and the ones before it would have been.
            long stays = context.getSystemService(AccessibilityManager.class)
                    .getRecommendedTimeoutMillis(LONG_TOAST_MS, AccessibilityManager.FLAG_CONTENT_TEXT);
            Utils.runOnMainThreadDelayed(gone, queued * 3 * stays);
            toast.show();
        }
    }

    /** What one test left waiting would hold up the next one's. */
    static void forgetForTests() {
        waiting.clear();
        next.clear();
        queued = 0;
    }

    /**
     * [message] as the toasts to show one after another: itself alone where it fits.
     *
     * <p>Android lays a toast out from the side its first letter reads from. An Arabic one that starts
     * with "Marketplace", or an English one that starts with an Arabic name, would have its words in
     * the wrong order, so a toast that would turn around starts with a mark of its language's direction.
     */
    static List<String> parts(Context context, String message) {
        // A message in letters that all read from the left is English no table has a line for.
        boolean rightToLeft = TextUtils.getLayoutDirectionFromLocale(L10n.textLocale(context)) == View.LAYOUT_DIRECTION_RTL
                && TextDirectionHeuristics.ANYRTL_LTR.isRtl(message, 0, message.length());
        List<String> parts = new ArrayList<>();
        for (String part : split(context, message)) {
            boolean turned = TextDirectionHeuristics.FIRSTSTRONG_LTR.isRtl(part, 0, part.length()) != rightToLeft;
            parts.add(turned ? (rightToLeft ? RIGHT_TO_LEFT : LEFT_TO_RIGHT) + part : part);
        }
        return parts;
    }

    private static List<String> split(Context context, String message) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return Collections.singletonList(message);

        Locale locale = L10n.locale(context);
        TextPaint paint = new TextPaint();
        paint.setTextSize(TEXT_SIZE);
        paint.setTextLocale(locale);
        // Android's Bold text setting makes a toast's letters wider too.
        int bolder = context.getResources().getConfiguration().fontWeightAdjustment;
        if (bolder != 0 && bolder != Configuration.FONT_WEIGHT_ADJUSTMENT_UNDEFINED) {
            paint.setTypeface(Typeface.create(Typeface.DEFAULT, Math.max(1, Math.min(1000, 400 + bolder)), false));
        }
        // The toast's text grows with the phone's font size and its width doesn't. From Android 14
        // text this small grows by more than the font size says, so ask for the size it comes out at.
        DisplayMetrics metrics = context.getResources().getDisplayMetrics();
        float scale = Math.max(1f, TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, TOAST_SP, metrics)
                / (TOAST_SP * metrics.density));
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
            // A sentence too long for a toast of its own goes on in the next one. It keeps the space
            // after it, for a next sentence that shares its last toast.
            held = sentence;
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
    private static int cutAt(String text, TextPaint paint, int width) {
        StaticLayout lines = StaticLayout.Builder.obtain(text, 0, text.length(), paint, width).build();
        return lines.getLineCount() > LINES ? lines.getLineStart(LINES) : -1;
    }
}
