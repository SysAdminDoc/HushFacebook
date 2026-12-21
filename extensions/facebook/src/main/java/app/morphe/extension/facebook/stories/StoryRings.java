/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.extension.facebook.stories;

import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.drawable.Drawable;
import android.net.Uri;
import android.util.Base64;
import android.util.SparseArray;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewTreeObserver;

import androidx.annotation.Nullable;

import java.lang.ref.WeakReference;
import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.WeakHashMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import app.morphe.extension.facebook.profile.BloksNode;

import app.morphe.extension.facebook.settings.FamilyNames;
import app.morphe.extension.facebook.settings.Settings;
import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.diagnostics.HookStatus;
import app.morphe.extension.shared.settings.BaseSettings;

/**
 * What the Hide story rings patch asks as a profile picture draws (#397).
 *
 * <p>Facebook draws a ring around someone's picture when they have a story up or are live. A switch
 * each takes it off the pictures at the top of posts, beside comments, and on profiles (with the
 * lists and search results that draw a profile picture the same way). In the feed the picture then
 * opens the profile on a tap, as it does for someone with no story.
 *
 * <p>With View stories anonymously holding views back, Facebook never hears that a story was
 * watched, so a profile picture or a search result kept its blue ring after the story was watched
 * to the end (#666). With Gray out watched stories on too, an unwatched ring on the picture of
 * someone whose stories were all watched here draws as watched, until they post a newer one. Each
 * render tells {@link #ringOwner} whose picture it draws first thing, since the ring hooks come
 * later in the same render. A search result's render keeps an id of its own that isn't always the
 * owner a watch records, so it also tells {@link #ringState} the story bucket a tap on it opens,
 * which a watch here records as well.
 *
 * <p>Off, paused, settings that aren't ready yet or a failure in here, and Facebook draws its own.
 */
public final class StoryRings {
    // The Bloks Search card has no owner or bucket id. The same photo arrives at different
    // sizes and with different signatures. Keep only a digest of a specific uploaded photo.
    private static final Pattern PHOTO_FILE = Pattern.compile("([0-9]{5,}_[0-9]{5,}_[0-9]{5,})_[a-z]+\\.[a-z0-9]+");

    @Nullable
    static String pictureKey(@Nullable String url) throws NoSuchAlgorithmException {
        if (url == null) return null;
        Uri uri = Uri.parse(url);
        String domain = uri.getHost();
        String file = uri.getLastPathSegment();
        if (!"https".equals(uri.getScheme()) || domain == null || !domain.endsWith(".fbcdn.net") || file == null) return null;
        Matcher photo = PHOTO_FILE.matcher(file);
        if (!photo.matches()) return null;
        byte[] key = MessageDigest.getInstance("SHA-256").digest(photo.group(1).getBytes(StandardCharsets.US_ASCII));
        return SeenBuckets.PICTURE_PREFIX + Base64.encodeToString(key, Base64.NO_WRAP);
    }

    // Search wraps a single profile image in five components, with a separate border inside.
    // The description is localized. Match the image type and shape instead of any visible text.
    @Nullable
    private static String pictureOwner(Object model) throws NoSuchAlgorithmException {
        for (int depth = 0; depth <= 5; depth++) {
            if (!(model instanceof BloksNode)) return null;
            SparseArray<?> attributes = ((BloksNode) model).hushfacebookAttributes();
            if (attributes == null) return null;
            if (depth == 5) {
                Object type = attributes.get(73);
                Object picture = attributes.get(41);
                if (!(type instanceof String) || !((String) type).toLowerCase(Locale.ROOT).contains("profile")) return null;
                return picture instanceof String ? pictureKey((String) picture) : null;
            }
            Object children = attributes.get(32);
            if (!(children instanceof List) || ((List<?>) children).size() != 1) return null;
            model = ((List<?>) children).get(0);
        }
        return null;
    }

    // The Search avatar is a Bloks box. Its border is separate from the image and fill.
    private static final Map<View, Picture> PICTURES = new WeakHashMap<>();

    public static void bindPicture(View host, Object model) {
        try {
            unbindPicture(host);
            if (!(host instanceof ViewGroup) || host.getContentDescription() == null || !Utils.settingsReady()) return;
            if (!Settings.HIDE_PROFILE_STORY_RINGS.get() && !SuggestedStories.grayWatched()) return;
            String owner = pictureOwner(model);
            if (owner == null) return;
            HookStatus.counted(FamilyNames.STORY_RINGS, "Search picture bound");
            Picture picture = new Picture(host, owner);
            PICTURES.put(host, picture);
            host.addOnAttachStateChangeListener(picture);
            if (host.isAttachedToWindow()) picture.onViewAttachedToWindow(host);
            picture.draw();
        } catch (Throwable failure) {
            HookStatus.threw(FamilyNames.STORY_RINGS, "Search picture", failure);
        }
    }

    public static void unbindPicture(View host) {
        try {
            Picture old = PICTURES.remove(host);
            if (old == null) return;
            host.removeOnAttachStateChangeListener(old);
            old.onViewDetachedFromWindow(host);
            old.restore(host);
        } catch (Throwable failure) {
            HookStatus.threw(FamilyNames.STORY_RINGS, "Search picture released", failure);
        }
    }

    /** A story viewer can cover a Search row and return to it without rebuilding the row. */
    private static final class Picture implements View.OnAttachStateChangeListener, ViewTreeObserver.OnWindowFocusChangeListener {
        final WeakReference<View> host;
        final String owner;
        @Nullable Paint stroke;
        int original;
        int applied;
        @Nullable WeakReference<View> box;
        @Nullable CharSequence originalDescription;
        @Nullable String description;

        Picture(View host, String owner) {
            this.host = new WeakReference<>(host);
            this.owner = owner;
        }

        @Override public void onViewAttachedToWindow(View view) {
            view.getViewTreeObserver().addOnWindowFocusChangeListener(this);
            view.post(this::draw);
        }

        @Override public void onViewDetachedFromWindow(View view) {
            ViewTreeObserver observer = view.getViewTreeObserver();
            if (observer.isAlive()) observer.removeOnWindowFocusChangeListener(this);
        }

        @Override public void onWindowFocusChanged(boolean focused) {
            if (focused) draw();
        }

        void restore(View view) {
            if (stroke != null && stroke.getColor() == applied) {
                stroke.setColor(original);
                View painted = box == null ? null : box.get();
                if (painted != null) painted.invalidate();
            }
            if (description != null && description.contentEquals(String.valueOf(view.getContentDescription()))) {
                view.setContentDescription(originalDescription);
            }
            originalDescription = null;
            description = null;
            stroke = null;
            box = null;
        }

        void draw() {
            try {
                View view = host.get();
                if (view == null || PICTURES.get(view) != this) return;
                boolean hide = Utils.settingsReady() && Settings.HIDE_PROFILE_STORY_RINGS.get();
                if (!hide && (!SuggestedStories.grayWatched() || !StorySeen.ownerWatched(owner))) {
                    restore(view);
                    return;
                }
                View target = view;
                for (int depth = 0; depth < 3; depth++) {
                    if (!(target instanceof ViewGroup) || ((ViewGroup) target).getChildCount() != 1) return;
                    target = ((ViewGroup) target).getChildAt(0);
                }
                Paint paint = border(target.getBackground());
                if (paint == null) return;
                int color = hide ? Color.TRANSPARENT : 0xff979a9f;
                if (paint == stroke && paint.getColor() == color) return;
                restore(view);
                stroke = paint;
                original = paint.getColor();
                applied = color;
                paint.setColor(color);
                box = new WeakReference<>(target);
                target.invalidate();
                CharSequence current = view.getContentDescription();
                if ("Profile photo with story ring, unseen story".contentEquals(String.valueOf(current))) {
                    originalDescription = current;
                    description = hide ? "Profile photo" : "Profile photo with story ring, seen story";
                    view.setContentDescription(description);
                }
                HookStatus.counted(FamilyNames.STORY_RINGS, hide ? "Search story ring hidden" : "Search story ring watched here");
            } catch (Throwable failure) {
                HookStatus.threw(FamilyNames.STORY_RINGS, "Search picture border", failure);
            }
        }
    }

    /** Bloks ignores Drawable.setColorFilter. Only touch the single solid stroke. */
    @Nullable
    private static Paint border(@Nullable Drawable box) throws IllegalAccessException {
        if (box == null) return null;
        Paint stroke = null;
        for (Field field : box.getClass().getDeclaredFields()) {
            if (field.getType() != Paint.class || Modifier.isStatic(field.getModifiers())) continue;
            field.setAccessible(true);
            Paint paint = (Paint) field.get(box);
            if (paint == null || paint.getStyle() != Paint.Style.STROKE || paint.getStrokeWidth() <= 0) continue;
            if (stroke != null || paint.getShader() != null) return null;
            stroke = paint;
        }
        return stroke;
    }


    /** Counted each time a post header's picture is drawn without its ring. */
    static final String FEED_RING_HIDDEN = "feed story ring hidden";

    /** Counted each time a comment's picture is drawn without its ring. */
    static final String COMMENT_RING_HIDDEN = "comment story ring hidden";

    /** Counted each time a profile picture is drawn without its ring. */
    static final String PROFILE_RING_HIDDEN = "profile story ring hidden";

    /** Counted each time a profile picture's unwatched ring is drawn as watched, for a story watched here (#666). */
    static final String PROFILE_RING_WATCHED = "profile story ring watched here";

    /** The ring kind Facebook draws for stories all watched, by its kept name. */
    private static final String SEEN_RING = "STORY_SEEN";

    /** The ring kinds for a story not watched yet, which a watch here turns into {@link #SEEN_RING}. */
    private static final String UNSEEN_RING = "STORY_UNSEEN";

    /** Whose picture the render on this thread draws, as it told {@link #ringOwner}. */
    private static final ThreadLocal<String> OWNER = new ThreadLocal<>();

    /** The story bucket a tap on the picture the render on this thread draws opens, as it told {@link #ringState}. */
    private static final ThreadLocal<String> BUCKET = new ThreadLocal<>();

    /** How many pictures' unwatched rings get a debug line, each once (#666). */
    static final int NOTED_OWNERS = 32;

    /** The owners whose unwatched ring got its debug line, "" for a render that told none. */
    private static final Set<String> NOTED = new HashSet<>();

    private StoryRings() {
    }

    /** Injection point, first thing in each render that tests for a profile ring: the id of whose picture it draws. */
    public static void ringOwner(@Nullable String owner) {
        OWNER.set(owner);
        BUCKET.remove();
    }

    /**
     * Injection point, in a search result's render right before it reads its ring kind off its ring
     * state: the id of the story bucket a tap on the picture opens (#666). The id the render keeps
     * of its own isn't always the owner a watch here records, so the ring goes by this one too. A
     * render that never says one goes by its owner alone, since {@link #ringOwner} forgets the last.
     */
    public static void ringState(@Nullable String bucket) {
        BUCKET.set(bucket);
    }

    /**
     * Facebook's answer to whether a post header's picture gets a story or LIVE ring, or false with
     * the feed switch on. Takes an int, since the answer can come from a register typed as one.
     */
    public static boolean feedRing(int shown) {
        try {
            HookStatus.invoked(FamilyNames.STORY_RINGS);
            HookStatus.bound(FamilyNames.STORY_RINGS, "feed ring check");
            if (shown == 0) return false;
            if (!Utils.settingsReady() || !Settings.HIDE_FEED_STORY_RINGS.get()) return true;
            HookStatus.counted(FamilyNames.STORY_RINGS, FEED_RING_HIDDEN);
            return false;
        } catch (Throwable failure) {
            HookStatus.threw(FamilyNames.STORY_RINGS, "feed ring check", failure);
            return shown != 0;
        }
    }

    /** Whether a comment's picture skips its story ring, which the comments switch decides. */
    public static boolean hideCommentRing() {
        try {
            HookStatus.invoked(FamilyNames.STORY_RINGS);
            HookStatus.bound(FamilyNames.STORY_RINGS, "comment ring");
            if (!Utils.settingsReady() || !Settings.HIDE_COMMENT_STORY_RINGS.get()) return false;
            HookStatus.counted(FamilyNames.STORY_RINGS, COMMENT_RING_HIDDEN);
            return true;
        } catch (Throwable failure) {
            HookStatus.threw(FamilyNames.STORY_RINGS, "comment ring", failure);
            return false;
        }
    }

    /**
     * The ring a profile picture is about to draw with, or null, Facebook's own answer for someone
     * with no story, when the profiles switch is on. Otherwise an unwatched ring of someone whose
     * stories were all watched here answers the watched ring (#666).
     */
    public static Object profileRing(Object ring) {
        try {
            HookStatus.invoked(FamilyNames.STORY_RINGS);
            HookStatus.bound(FamilyNames.STORY_RINGS, "profile ring");
            if (ring == null || !Utils.settingsReady()) return ring;
            if (Settings.HIDE_PROFILE_STORY_RINGS.get()) {
                HookStatus.counted(FamilyNames.STORY_RINGS, PROFILE_RING_HIDDEN);
                return null;
            }
            String owner = OWNER.get();
            String bucket = BUCKET.get();
            Object watched = watchedRing(ring, owner, bucket);
            if (watched != ring) HookStatus.counted(FamilyNames.STORY_RINGS, PROFILE_RING_WATCHED);
            else noteUnwatched(ring, owner, bucket);
            return watched;
        } catch (Throwable failure) {
            HookStatus.threw(FamilyNames.STORY_RINGS, "profile ring", failure);
            return ring;
        }
    }

    /**
     * The watched ring of [ring]'s kind when [ring] is an unwatched one, a close friend's included,
     * and [owner]'s stories, or those of the story [bucket] a tap opens, were all watched here with
     * Gray out watched stories on. [ring] otherwise.
     */
    private static Object watchedRing(Object ring, @Nullable String owner, @Nullable String bucket) {
        if (owner == null && bucket == null || !(ring instanceof Enum) || !((Enum<?>) ring).name().startsWith(UNSEEN_RING)) {
            return ring;
        }
        if (!SuggestedStories.grayWatched() || !StorySeen.ownerWatched(owner) && !StorySeen.ownerWatched(bucket)) return ring;
        for (Object kind : ((Enum<?>) ring).getDeclaringClass().getEnumConstants()) {
            if (SEEN_RING.equals(((Enum<?>) kind).name())) return kind;
        }
        return ring;
    }

    /**
     * With Debug logging on, says once per picture owner why an unwatched profile ring stays
     * Facebook's (#666): the render told no owner, a switch is off, or that owner's stories weren't
     * recorded as all watched here. The owner shows only as the shape of their id, which the line
     * {@link StorySeen} writes for a watch can be matched against, and so does the story bucket a
     * search result says a tap opens. Up to {@link #NOTED_OWNERS}.
     */
    private static void noteUnwatched(Object ring, @Nullable String owner, @Nullable String bucket) {
        if (!(ring instanceof Enum) || !((Enum<?>) ring).name().startsWith(UNSEEN_RING) || !BaseSettings.DEBUG.get()) return;
        synchronized (NOTED) {
            if (NOTED.size() >= NOTED_OWNERS || !NOTED.add(owner == null ? "" : owner)) return;
        }
        if (owner == null && bucket == null) {
            Logger.printDebug(() -> "Story rings: an unwatched profile ring whose render didn't say whose picture it is");
            return;
        }
        String why = !SuggestedStories.grayWatched() ? "Gray out watched stories is off"
                : !StorySeen.holdsViewsBack() ? "View stories anonymously is off or paused"
                : StorySeen.ownerWatched(owner) || StorySeen.ownerWatched(bucket) ? "its ring kinds have no watched one"
                : "their stories weren't all watched here";
        String whose = owner == null ? "no id of its own" : "the id of " + StorySeen.idShape(owner);
        String opens = bucket == null ? "" : " opening the story bucket of the id of " + StorySeen.idShape(bucket);
        Logger.printDebug(() -> "Story rings: an unwatched profile ring for " + whose + opens + " stays Facebook's, " + why);
    }

    /** Lets every owner's unwatched ring have its debug line again. */
    static void forgetNoted() {
        synchronized (NOTED) {
            NOTED.clear();
        }
    }
}
