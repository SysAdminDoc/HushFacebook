/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.extension.facebook.menu;

import android.text.TextPaint;
import android.util.SparseArray;

import androidx.annotation.Nullable;

import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.WeakHashMap;

import app.morphe.extension.facebook.profile.BloksFacts;
import app.morphe.extension.facebook.profile.BloksNode;
import app.morphe.extension.facebook.settings.FamilyNames;
import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.diagnostics.HookStatus;
import app.morphe.extension.shared.settings.HushfacebookPause;

/**
 * Your name at the top of the Menu, kept in whole words with a big font (#605).
 *
 * <p>The name sits in a column between your picture and the account switcher. With a big font or a
 * zoomed screen a word of it can be wider than that column, and Android then breaks the word itself,
 * so "John Michael" comes out as "John", "Michae" and an "l" on a line of its own. Facebook makes
 * each text layout of more than one line through the extension's stand-in for
 * StaticLayout.Builder.obtain, which asks {@link #paint} for the paint to lay the text out in. When
 * the text is exactly your name and a word of it is wider than the line, the answer is a copy a
 * little smaller, just enough for the widest word, so the name wraps between its words instead.
 *
 * <p>The name comes from the Menu's Bloks view ({@link #read}, from {@link MenuBloks#children}): the
 * node for your own timeline's bookmark ({@link #SELF_TIMELINE}) holds your name as its first plain
 * string, in any language.
 *
 * <p>Paused, settings that aren't ready, no name seen yet, or any failure, and the text is laid out
 * as Facebook lays it out.
 */
public final class MenuName {
    /** What the bookmark JSON on the node for your own timeline holds. */
    static final String SELF_TIMELINE = "\"bookmark_type\":\"type_self_timeline\"";

    /** The smallest share of Facebook's size the name is ever laid out at. */
    static final float SMALLEST = 0.6f;

    /** How far below a list's child the bookmark node is looked for; deeper lists come to {@link #read} on their own. */
    static final int NEAR = 3;

    /** The Hook status name, and what each layout kept whole is counted under. */
    static final String HOOK = "Menu name";
    static final String KEPT_WHOLE = "name kept in whole words";

    /** Your name, as the Menu last gave it. */
    @Nullable private static volatile String name;

    /** The list children {@link #read} has looked at, of a class the patch didn't give {@link BloksNode}. Bloks nodes keep Object's identity equality. */
    private static final Map<Object, Boolean> SEEN = Collections.synchronizedMap(new WeakHashMap<>());

    private MenuName() {
    }

    /** Remembers the name of the own-timeline bookmark at or near any child of [list]. Never throws. */
    static void read(List<?> list) {
        try {
            for (int index = 0, size = list.size(); index < size; index++) {
                Object child = list.get(index);
                if (child == null || child instanceof String || child instanceof Number || child instanceof Boolean) continue;
                if (child instanceof BloksNode) {
                    if ((((BloksNode) child).hushfacebookFacts() & BloksFacts.NAME_SEEN) != 0) continue;
                    BloksFacts.add(child, BloksFacts.NAME_SEEN);
                } else if (SEEN.put(child, Boolean.TRUE) != null) {
                    continue;
                }
                String found = nameAt(child, 0);
                if (found != null && !found.equals(name)) {
                    name = found;
                    Logger.printDebug(() -> "Menu name: read your name from the Menu");
                }
            }
        } catch (Throwable failure) {
            HookStatus.threw(FamilyNames.MENU_PROMOTIONS, HOOK, failure);
        }
    }

    @Nullable
    private static String nameAt(@Nullable Object node, int depth) throws IllegalAccessException {
        SparseArray<?> attributes = BloksFacts.attributesOf(node);
        if (attributes == null) return null;
        String own = ownName(attributes);
        if (own != null || depth >= NEAR) return own;
        for (int index = 0, size = attributes.size(); index < size; index++) {
            Object attribute = attributes.valueAt(index);
            if (attribute instanceof List) {
                List<?> items = (List<?>) attribute;
                for (int at = 0, count = items.size(); at < count; at++) {
                    String found = nameAt(items.get(at), depth + 1);
                    if (found != null) return found;
                }
            } else {
                String found = nameAt(attribute, depth + 1);
                if (found != null) return found;
            }
        }
        return null;
    }

    /**
     * The name a node's own attributes give when one of its strings is your timeline's bookmark: its
     * first string, by key, that's neither empty nor JSON. Null for every other node.
     */
    @Nullable
    static String ownName(SparseArray<?> attributes) {
        boolean self = false;
        String first = null;
        for (int index = 0, size = attributes.size(); index < size; index++) {
            Object attribute = attributes.valueAt(index);
            if (!(attribute instanceof String)) continue;
            String text = (String) attribute;
            if (text.contains(SELF_TIMELINE)) self = true;
            else if (first == null && !text.trim().isEmpty() && text.charAt(0) != '{') first = text.trim();
        }
        return self ? first : null;
    }

    /**
     * The paint StaticLayout.Builder.obtain lays [source] from [start] to [end] out in at [width]:
     * [paint], or a smaller copy when that text is your name and its widest word is wider than
     * [width]. Never throws.
     */
    public static TextPaint paint(@Nullable CharSequence source, int start, int end, TextPaint paint, int width) {
        String own = name;
        if (own == null || source == null || paint == null || width <= 0 || end - start != own.length()) return paint;
        try {
            for (int at = 0; at < own.length(); at++) {
                if (source.charAt(start + at) != own.charAt(at)) return paint;
            }
            if (!Utils.settingsReady() || HushfacebookPause.isPaused()) return paint;
            HookStatus.invoked(FamilyNames.MENU_PROMOTIONS);
            HookStatus.bound(FamilyNames.MENU_PROMOTIONS, HOOK);
            float size = paint.getTextSize();
            float widest = widestWord(source, start, end, paint);
            if (widest <= width || size <= 0) return paint;
            TextPaint fitted = new TextPaint(paint);
            float share = Math.max(SMALLEST, width / widest);
            fitted.setTextSize(size * share);
            while (share > SMALLEST && widestWord(source, start, end, fitted) > width) {
                share = Math.max(SMALLEST, share - 0.02f);
                fitted.setTextSize(size * share);
            }
            HookStatus.counted(FamilyNames.MENU_PROMOTIONS, KEPT_WHOLE);
            int percent = Math.round(share * 100);
            Logger.printDebug(() -> "Menu name: laid out at " + percent + "% so no word of it breaks");
            return fitted;
        } catch (Throwable failure) {
            HookStatus.threw(FamilyNames.MENU_PROMOTIONS, HOOK, failure);
            return paint;
        }
    }

    /** The width of the widest run of [source] between whitespace, from [start] to [end], in [paint]. */
    static float widestWord(CharSequence source, int start, int end, TextPaint paint) {
        float widest = 0;
        int word = start;
        for (int at = start; at <= end; at++) {
            if (at == end || Character.isWhitespace(source.charAt(at))) {
                if (at > word) widest = Math.max(widest, paint.measureText(source, word, at));
                word = at + 1;
            }
        }
        return widest;
    }

    /** Forgets the name and every node looked at, for tests. */
    static void forgetForTests() {
        name = null;
        SEEN.clear();
    }

    /** The name remembered, for tests. */
    @Nullable
    static String nameForTests() {
        return name;
    }
}
