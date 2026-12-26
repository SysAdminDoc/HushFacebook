/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.extension.facebook.reels;

import android.app.Activity;
import android.content.Intent;
import android.graphics.Rect;
import android.os.Bundle;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewTreeObserver;
import android.widget.ImageView;

import androidx.annotation.Nullable;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Iterator;
import java.util.Map;
import java.util.Set;
import java.util.WeakHashMap;
import java.util.regex.Pattern;

import app.morphe.extension.facebook.settings.FamilyNames;
import app.morphe.extension.facebook.settings.Settings;
import app.morphe.extension.shared.L10n;
import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.diagnostics.HookStatus;

/** The native Saved grid has its own reaction row and can open a post without opening a video first. */
final class SavedCards implements ViewTreeObserver.OnPreDrawListener, ViewTreeObserver.OnGlobalLayoutListener {
    private static final Pattern REACTIONS = Pattern.compile("[\\p{Nd}.,\\p{Zs}]+ reactions?", Pattern.CASE_INSENSITIVE);
    private static final Pattern COMMENT_COUNT = Pattern.compile("Comment, [\\p{Nd}.,\\p{Zs}KM]+ comments?", Pattern.CASE_INSENSITIVE);
    private final Activity activity;
    private final View root;
    private final Set<View> hidden = Collections.newSetFromMap(new WeakHashMap<>());
    /** Native Saved pages that showed their filter strip, each with the intent it had then. */
    private static final Map<Activity, Intent> stripSeen = Collections.synchronizedMap(new WeakHashMap<>());

    private SavedCards(Activity activity) {
        this.activity = activity;
        this.root = activity.getWindow().getDecorView();
    }

    /** A collection's named route, or the native Saved dashboard's own filter strip. */
    static boolean onSaved(Activity activity) {
        return savedRoute(activity) || (nativePage(activity) && nativeSaved(activity));
    }

    /**
     * Whether the native page is Saved: it showed Saved's filter strip with the intent it has now.
     * The strip scrolls away with the grid, and the list lets its row go, so a page that showed it
     * stays Saved until it has another intent. Asking for the strip on every frame put the cards'
     * reaction previews back each time it scrolled off and hid them again as it came back (#721).
     */
    private static boolean nativeSaved(Activity activity) {
        Intent intent = activity.getIntent();
        if (stripSeen.containsKey(activity) && stripSeen.get(activity) == intent) return true;
        if (!savedTabs(activity.getWindow().getDecorView())) return false;
        stripSeen.put(activity, intent);
        return true;
    }

    private static boolean nativePage(Activity activity) {
        return "com.facebook.katana.immersiveactivity.ImmersiveActivity".equals(activity.getClass().getName());
    }

    private static boolean savedRoute(Activity activity) {
        try {
            Intent intent = activity.getIntent();
            if (intent == null) return false;
            if ("fb://saved".equals(intent.getDataString())) return true;
            Bundle extras = intent.getExtras();
            if (extras == null) return false;
            if (named(extras)) return true;
            for (String key : extras.keySet()) {
                Object value = extras.get(key);
                if (value instanceof Bundle && named((Bundle) value)) return true;
            }
        } catch (RuntimeException unreadable) {
            Logger.printDebug(() -> "Saved: unreadable route");
        }
        return false;
    }

    private static boolean named(Bundle args) {
        // 591 opens a collection from its saved-list link, with no route or screen container (#721):
        // SaveDashboardReactFragmentFactory makes collection details from these two, both non-empty.
        Object link = args.get("key_uri");
        Object list = args.get("extra_list_id");
        if (link != null && list != null && String.valueOf(link).contains("saved")
                && !String.valueOf(list).isEmpty()) return true;
        // Native collection details on 590 have no dashboard tabs or React route.
        Bundle screen = args.getBundle("key_screen_container_props_bundle");
        if (screen != null && "com.bloks.www.meta.private.sharing.collections.details"
                .equals(screen.getString("key_app_id"))) return true;
        for (String key : new String[]{"route_name", "ReactRouteName"}) {
            String name = args.getString(key);
            if ("SaveDashboardRoute".equals(name) || "SaveDashboardCollectionRoute".equals(name)) return true;
        }
        return false;
    }

    /** A full-sized dialog can also be a picker. A post has its own row of actions. */
    static boolean postActions(View view) {
        if (!(view instanceof ViewGroup) || view.getVisibility() != View.VISIBLE || view.getAlpha() <= 0f) return false;
        ViewGroup group = (ViewGroup) view;
        Rect[] actions = null;
        for (int i = 0; i < group.getChildCount(); i++) {
            View child = group.getChildAt(i);
            if (child.getVisibility() != View.VISIBLE || child.getAlpha() <= 0f) continue;
            if (child.isClickable() && child.isEnabled()) {
                if (child instanceof android.widget.Checkable || child.getHeight() <= 0 || child.getWidth() <= 0) continue;
                String label = SavedChain.labelOf(child);
                if (label == null || label.length() > 80) continue;
                String name = label.trim();
                int action;
                // In 590 the labels include spoken hints. Keep the action and its hint
                // together so a choice named "Like, checkbox" still cannot match.
                if ("Like".equalsIgnoreCase(name) || name.startsWith("Like button. Double tap and hold to react")
                        || L10n.t(view.getContext(), "Like").equalsIgnoreCase(name)) {
                    action = 0;
                } else if ("Share".equalsIgnoreCase(name) || name.startsWith("Share button. Double tap to share the post")
                        || L10n.t(view.getContext(), "Share").equalsIgnoreCase(name)) {
                    action = 1;
                } else if ("Comment".equalsIgnoreCase(name) || COMMENT_COUNT.matcher(name).matches()) {
                    action = 2;
                } else continue;
                // Pickers use the same labels. A post has two distinct, visible actions
                // side by side, even when a parent clips or scales the row.
                Rect bounds = new Rect();
                if (!child.getGlobalVisibleRect(bounds) || bounds.isEmpty()) continue;
                if (actions == null) actions = new Rect[3];
                actions[action] = bounds;
                for (Rect other : actions) {
                    if (other == null || other == bounds) continue;
                    if ((bounds.right <= other.left || other.right <= bounds.left)
                            && Math.abs(bounds.exactCenterY() - other.exactCenterY())
                                < Math.min(bounds.height(), other.height()) / 2f) return true;
                }
            } else if (postActions(child)) {
                return true;
            }
        }
        return false;
    }

    /** 590: the same horizontal list holds Reels, Posts, Marketplace and Collections. */
    private static boolean savedTabs(View root) {
        ArrayList<View> matches = new ArrayList<>();
        String reels = L10n.t(root.getContext(), "Reels");
        String posts = L10n.t(root.getContext(), "Posts");
        String market = L10n.t(root.getContext(), "Marketplace");
        root.findViewsWithText(matches, reels, View.FIND_VIEWS_WITH_CONTENT_DESCRIPTION);
        if (!"Reels".equals(reels)) root.findViewsWithText(matches, "Reels", View.FIND_VIEWS_WITH_CONTENT_DESCRIPTION);
        for (View view : matches) {
            if (!(view.getParent() instanceof View)) continue;
            View parent = (View) view.getParent();
            for (int i = 0; i < 4 && parent instanceof ViewGroup; i++) {
                ViewGroup strip = (ViewGroup) parent;
                if (SavedChain.isList(strip) || strip.canScrollHorizontally(1) || strip.canScrollHorizontally(-1)) {
                    int found = 0;
                    for (int j = 0; j < strip.getChildCount(); j++) {
                        String label = SavedChain.labelOf(strip.getChildAt(j));
                        if (label == null) continue;
                        if (label.startsWith("Reels, ")) found |= 1;
                        if (label.startsWith("Posts, ")) found |= 2;
                        if (label.startsWith("Collections, ")) found |= 4;
                        // In a translated strip, require the three consecutive filters in their
                        // Saved positions. A lone translated label also occurs on Search.
                        if (j == 1 && label.startsWith(reels + ",")) found |= 8;
                        if (j == 2 && label.startsWith(posts + ",")) found |= 16;
                        if (j == 3 && label.startsWith(market + ",")) found |= 32;
                    }
                    if ((found & 7) == 7 || (!"Posts".equals(posts) && (found & 56) == 56)) return true;
                    break;
                }
                if (!(parent.getParent() instanceof View)) break;
                parent = (View) parent.getParent();
            }
        }
        return false;
    }

    @Nullable
    static SavedCards watch(Activity activity) {
        if (!Utils.settingsReady() || !Settings.HIDE_POST_REACTIONS.get()) return null;
        boolean named = savedRoute(activity);
        if (!named && !nativePage(activity)) return null;
        SavedCards page = new SavedCards(activity);
        if (named || nativeSaved(activity)) page.root.getViewTreeObserver().addOnPreDrawListener(page);
        else page.root.getViewTreeObserver().addOnGlobalLayoutListener(page);
        return page;
    }

    @Override
    public void onGlobalLayout() {
        if (!nativeSaved(activity)) return;
        root.getViewTreeObserver().removeOnGlobalLayoutListener(this);
        root.getViewTreeObserver().addOnPreDrawListener(this);
    }

    void detach() {
        ViewTreeObserver observer = root.getViewTreeObserver();
        if (observer.isAlive()) {
            observer.removeOnPreDrawListener(this);
            observer.removeOnGlobalLayoutListener(this);
        }
        restore();
    }

    private void restore() {
        for (View view : hidden) if (view.getAlpha() == 0f) view.setAlpha(1f);
        hidden.clear();
    }

    @Override
    public boolean onPreDraw() {
        try {
            if (!Settings.HIDE_POST_REACTIONS.get()) {
                detach();
                return true;
            }
            if (!onSaved(activity)) {
                restore();
                return true;
            }
            for (Iterator<View> it = hidden.iterator(); it.hasNext(); ) {
                View view = it.next();
                if (!view.isAttachedToWindow() || !preview(view)) {
                    if (view.getAlpha() == 0f) view.setAlpha(1f);
                    it.remove();
                }
            }
            hidePreviews(root);
        } catch (Throwable failure) {
            HookStatus.threw(FamilyNames.POST_PROMPTS, "Saved reaction preview", failure);
        }
        return true;
    }

    private void hidePreviews(View view) {
        if (!(view instanceof ViewGroup) || view.getVisibility() != View.VISIBLE) return;
        if (view.getAlpha() == 1f && preview(view)) {
            view.setAlpha(0f);
            if (hidden.add(view)) HookStatus.counted(FamilyNames.POST_PROMPTS, "Saved reaction preview hidden");
            return;
        }
        ViewGroup group = (ViewGroup) view;
        for (int i = 0; i < group.getChildCount(); i++) hidePreviews(group.getChildAt(i));
    }

    /** The count and up to three faces share this label. Share is a separate sibling. */
    private static boolean preview(View view) {
        CharSequence label = view.getContentDescription();
        if (label == null || view.isClickable() || !(view instanceof ViewGroup)) return false;
        ViewGroup group = (ViewGroup) view;
        int size = group.getChildCount();
        if (size < 2 || size > 4) return false;
        for (int i = 0; i < size - 1; i++) {
            View icon = group.getChildAt(i);
            if (icon instanceof ViewGroup && ((ViewGroup) icon).getChildCount() == 1) {
                icon = ((ViewGroup) icon).getChildAt(0);
            }
            if (!(icon instanceof ImageView)) return false;
        }
        if (REACTIONS.matcher(label).matches()) return true;
        // With translated labels, require both the local reaction word and the same
        // numeric count on its own child. Never hide a row on the number alone.
        CharSequence number = group.getChildAt(size - 1).getContentDescription();
        if (number == null || number.length() == 0 || !Character.isDigit(number.charAt(0))) return false;
        String word = L10n.t(view.getContext(), "Reaction");
        if ("Reaction".equals(word)) return false;
        String text = label.toString().trim();
        if (!text.startsWith(number + " ") && !text.endsWith(" " + number)) return false;
        String noun = text.replace(number, "").trim();
        return noun.equalsIgnoreCase(word) || noun.equalsIgnoreCase(word + "s");
    }
}
