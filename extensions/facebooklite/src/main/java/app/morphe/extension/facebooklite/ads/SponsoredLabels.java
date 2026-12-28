/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 *
 * Hiding a Lite ad by its "Sponsored" or "Ad" label, together with every feed row of the ad's
 * group, with Lite's hidden flag set and no height, follows ngkbthg/facebook-lite-morphe
 * (GPL-3.0, the BlazeFTL lineage, named in NOTICE). This code,
 * its hook on the feed list's own layout and the reads the patch fills in are Hushfacebook's.
 */
package app.morphe.extension.facebooklite.ads;

import android.util.Log;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.WeakHashMap;
import java.util.regex.Pattern;

import app.morphe.extension.facebooklite.settings.LiteSettings;

/**
 * Lite draws its news feed from a tree of components the server sends. The feed list is the
 * component with id 30001, and one post is a run of its rows (header, text, media, buttons) that
 * share a group number. An ad's header holds a text that is only its label, "Sponsored" or "Ad",
 * or Lite's word for it in the phone's language. Just before the list stacks its rows by height,
 * this finds the labelled rows, and every row of their groups gets Lite's hidden flag, which
 * drawing and taps skip, and a height of 0, so the rows below move up. The rows stay in the list,
 * since the server updates it by index.
 *
 * Lite renames its classes in every build, so the patch fills in the stubs at the bottom with
 * reads of the fields it found in the APK it patched.
 */
public final class SponsoredLabels {
    private static final String TAG = "morphe: SponsoredLabels";

    /** The id of Lite's news feed list. */
    static final int FEED_LIST = 30001;

    /** A row at least this tall (in pixels) is a Reels unit, which this leaves alone. */
    static final int REELS_HEIGHT = 1800;

    /** How many components of one row are read for a label, and how deep. */
    private static final int MAX_COMPONENTS = 400;
    private static final int MAX_DEPTH = 40;

    /** Facebook's label for an ad, lowercase, as the whole text of a component. */
    private static final Set<String> LABELS = new HashSet<>(Arrays.asList(
            "sponsored", "ad", "publicidad", "patrocinado", "patrocinada", "sponsorisé", "sponsorisée",
            "gesponsert", "sponsorizzato", "sponsorizzata", "bersponsor", "iklan", "được tài trợ", "quảng cáo",
            "sponsorlu", "reklam", "реклама", "спонсорирано", "sponsorowane", "reklama", "gesponsord", "sponsrad",
            "प्रायोजित", "স্পনসর্ড", "বিজ্ঞাপন", "سپانسرڈ", "ممول", "مُموَّل", "إعلان", "ได้รับการสนับสนุน", "โฆษณา",
            "赞助内容", "赞助", "贊助", "広告", "광고"));

    /** Lite's style markup in a text, a backslash and one character, and control characters. */
    private static final Pattern MARKUP = Pattern.compile("\\\\[\\s\\S]");
    private static final Pattern CONTROL = Pattern.compile("[\\x00-\\x1f]");

    private static final Object[] NONE = new Object[0];

    /** Rows found to hold a label, so a row is read once. A row's texts can arrive after it, so a miss isn't kept. */
    private static final Map<Object, Boolean> LABELLED = Collections.synchronizedMap(new WeakHashMap<>());

    /** Reads Lite's components: the patch's stubs in the app, a fake in a JVM test. */
    interface Tree {
        boolean isComponent(Object object);

        boolean isText(Object component);

        int id(Object component);

        int group(Object component);

        int height(Object component);

        Object parent(Object component);

        Object children(Object component);

        String text(Object component);

        void hide(Object component);
    }

    static volatile Tree tree = new Stubs();

    private static volatile boolean broken;
    private static volatile boolean logged;

    private SponsoredLabels() {
    }

    /**
     * Called at the top of a list's layout, before it stacks its rows by height. The feed list
     * itself, or one of its rows when the server updates only that row.
     */
    public static void layingOut(Object list) {
        if (list == null || broken) return;
        try {
            Tree components = tree;
            if (!components.isComponent(list)) return;
            Object feed = list;
            if (components.id(list) != FEED_LIST) {
                Object parent = components.parent(list);
                if (parent == null || !components.isComponent(parent) || components.id(parent) != FEED_LIST) return;
                feed = parent;
            }
            if (!LiteSettings.get(LiteSettings.Toggle.HIDE_SPONSORED)) return;
            if (hideLabelledPosts(components, feed) > 0 && !logged) {
                logged = true;
                Log.i(TAG, "Hiding feed posts labelled as ads");
            }
        } catch (Throwable failure) {
            // A build whose components don't read as the patch found them: leave the feed as Lite draws it.
            broken = true;
            Log.e(TAG, "Couldn't read Lite's feed, so labelled ads stay until Lite restarts", failure);
        }
    }

    /** Hides every row of each group holding a label, and a labelled row with no group alone. Answers how many it hid. */
    static int hideLabelledPosts(Tree components, Object feed) {
        Object[] rows = children(components, feed);
        Set<Integer> groups = new HashSet<>();
        int hidden = 0;
        for (Object row : rows) {
            if (!components.isComponent(row) || components.height(row) >= REELS_HEIGHT || !labelled(components, row)) continue;
            int group = components.group(row);
            if (group != 0) {
                groups.add(group);
            } else {
                components.hide(row);
                hidden++;
            }
        }
        if (groups.isEmpty()) return hidden;
        for (Object row : rows) {
            if (components.isComponent(row) && groups.contains(components.group(row))) {
                components.hide(row);
                hidden++;
            }
        }
        return hidden;
    }

    private static boolean labelled(Tree components, Object row) {
        if (LABELLED.containsKey(row)) return true;
        boolean found = holdsLabel(components, row, 0, new int[] {MAX_COMPONENTS});
        if (found) LABELLED.put(row, Boolean.TRUE);
        return found;
    }

    private static boolean holdsLabel(Tree components, Object component, int depth, int[] budget) {
        if (component == null || depth > MAX_DEPTH || --budget[0] < 0 || !components.isComponent(component)) return false;
        if (components.isText(component) && isLabel(components.text(component))) return true;
        for (Object child : children(components, component)) {
            if (holdsLabel(components, child, depth + 1, budget)) return true;
        }
        return false;
    }

    /** A copy of a component's children, read by index, since Lite changes its lists as it runs. */
    private static Object[] children(Tree components, Object component) {
        Object children = components.children(component);
        if (!(children instanceof List)) return NONE;
        List<?> list = (List<?>) children;
        int size = list.size();
        List<Object> copy = new ArrayList<>(size);
        for (int i = 0; i < size; i++) {
            try {
                copy.add(list.get(i));
            } catch (IndexOutOfBoundsException shrunk) {
                break;
            }
        }
        return copy.toArray();
    }

    /**
     * True for a text that is only an ad's label, or a long label followed by a dot and more
     * ("Sponsored · Paid for by ..."). A short word counts only alone, so "Ad hoc" doesn't.
     */
    static boolean isLabel(String text) {
        if (text == null) return false;
        String plain = CONTROL.matcher(MARKUP.matcher(text).replaceAll("")).replaceAll("").trim().toLowerCase(Locale.ROOT);
        if (plain.isEmpty() || plain.length() > 40) return false;
        if (LABELS.contains(plain)) return true;
        for (String label : LABELS) {
            if (label.length() >= 6 && (plain.startsWith(label + " ·") || plain.startsWith(label + "·"))) return true;
        }
        return false;
    }

    /** The stubs below, as the patch fills them in. */
    private static final class Stubs implements Tree {
        @Override
        public boolean isComponent(Object object) {
            return isLiteComponent(object);
        }

        @Override
        public boolean isText(Object component) {
            return isLiteText(component);
        }

        @Override
        public int id(Object component) {
            return componentId(component);
        }

        @Override
        public int group(Object component) {
            return componentGroup(component);
        }

        @Override
        public int height(Object component) {
            return componentHeight(component);
        }

        @Override
        public Object parent(Object component) {
            return componentParent(component);
        }

        @Override
        public Object children(Object component) {
            return componentChildren(component);
        }

        @Override
        public String text(Object component) {
            return componentText(component);
        }

        @Override
        public void hide(Object component) {
            hideComponent(component, true, 0);
        }
    }

    // The patch rewrites each of these to read Lite's own component. Until then none finds one.

    static boolean isLiteComponent(Object object) {
        return false;
    }

    static boolean isLiteText(Object component) {
        return false;
    }

    static int componentId(Object component) {
        return 0;
    }

    static int componentGroup(Object component) {
        return 0;
    }

    static int componentHeight(Object component) {
        return 0;
    }

    static Object componentParent(Object component) {
        return null;
    }

    static Object componentChildren(Object component) {
        return null;
    }

    static String componentText(Object component) {
        return null;
    }

    static void hideComponent(Object component, boolean hidden, int height) {
    }
}
