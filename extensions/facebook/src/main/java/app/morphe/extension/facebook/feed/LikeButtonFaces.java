/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */

package app.morphe.extension.facebook.feed;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.ColorFilter;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.ShapeDrawable;
import android.graphics.drawable.shapes.OvalShape;
import android.view.View;
import android.view.ViewParent;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import java.lang.ref.WeakReference;
import java.lang.reflect.Method;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.WeakHashMap;

import app.morphe.extension.facebook.settings.FamilyNames;
import app.morphe.extension.facebook.settings.Settings;
import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.diagnostics.HookStatus;

/**
 * Show reactions on the Like button (#541). A post's button row in the feed puts its count beside a
 * thumb on the Like button and stacks the top reaction faces at the far end of the row. With the
 * switch on, the faces sit on the Like button instead, right before the count, the way Facebook's
 * older summary line read.
 *
 * <p>Four hooks do it. The Like button's builders, which know the viewer's reaction, hand {@link
 * #remember} each icon they build and the face it stands for. The footer's renderer only fills in
 * the count afterwards, from state of its own, so the swap waits for the button's renderer to be
 * made: {@link #facesFor} gets the finished icon and text, and for an icon a Like builder noted,
 * with a count, answers a {@link Faces} drawable that goes in through Facebook's own drawable icon
 * (the one it uses for a reaction it has a picture of). The Comment and Share buttons' icons were
 * never noted, so they keep theirs. The renderer's drawing then asks {@link #isFaces} and widens
 * that icon's box by {@link #widthBits} so the post's faces fit. The faces at the end of the row are a
 * drawable whose draw asks {@link PostPrompts#hideReactionPreview(Drawable, boolean)} first: with
 * the switch on it lands in {@link #movedFrom}, which notes them against their row and holds them
 * back there while the row's Like button is a {@link Faces}. The button then draws them in its own
 * box.
 *
 * <p>The box is as wide as the post's faces need. The builder of a feed post's Like item hands
 * {@link #pendingStory} the post first, and its faces are counted the way the row's facepile picks
 * them (read from 588, 2026-12-03, `LX/03m0;->A02` and `LX/03ls;->A01`): when any of its top
 * reactions is marked for the bling bar, only those, and otherwise those used by at least one in
 * twenty of the post's reactors, rounded up. Either way only a reaction somebody used shows, three at
 * most (588's feed footer takes three). Every icon the builder notes carries that count to its
 * button. The faces are drawn no larger than the facepile drew them, so every post's faces come out
 * the same size, and a post with one face has no gap before it. A count that can't be read keeps the
 * box wide enough for two.
 *
 * <p>Until a row's faces turn up, and in a row whose end shows something else, the button shows
 * Facebook's own icon at one face's size: the thumb glyph, plain until the viewer likes the post,
 * which {@link #glyph} draws, or the face of the viewer's reaction. Hide the reaction preview on posts overrules this
 * switch, and in the row that puts the counts inside the buttons it also leaves the Like button's count
 * out ({@link #likeText}, #483). Off, paused, before the settings are ready or on a throw, every hook
 * answers as Facebook does.
 *
 * <p>A Like button with no count, on a post nobody reacted to or one whose count is hidden, gets a
 * {@link #NO_COUNT} button: the same icon at the same one face's size in a box one face wide, so it
 * isn't larger than the buttons with a count beside it (#541). It never takes its row's faces, which
 * stay where Facebook put them. With Blue Like on posts with no count on, it draws the face the
 * builders noted, the blue Like or the viewer's reaction, instead of the thumb (#541). On a post
 * nobody reacted to that face is Facebook's gray oval for no reaction, so the button draws
 * Facebook's Like face ({@link #likeFace}), or the {@link BlueLike} drawn here when it has none.
 */
public final class LikeButtonFaces {
    private LikeButtonFaces() {
    }

    static final String BUTTON = "reactions on the Like button";
    /** The hook's name for the count left off the Like button by Hide the reaction preview on posts. */
    static final String LIKE_COUNT = "Like button count";
    /** Counted under the patch's name each time a row's faces are held back for its Like button. */
    static final String MOVED = "Reaction faces moved to the Like button";
    /** Each face's share of the box, in icon heights: the facepile's own face size. */
    static final float FACE_WIDTH = 0.8f;
    /** The most faces the button row's facepile shows, as 588's feed footer takes them. */
    static final int MAX_FACES = 3;
    /** How wide the faces' box is, in icon heights, when the post's count of faces isn't known: two faces. */
    static final float BOX_WIDTH = FACE_WIDTH * 2;
    /** A count of faces that wasn't read. */
    static final int UNKNOWN = 0;
    /** A Like button with no count beside it: a post nobody reacted to, or one whose count is hidden. */
    static final int NO_COUNT = -1;
    /** The gray of the oval Facebook draws for a reaction it has no picture of (590 `LX/02pU;->A00`). */
    static final int GRAY_OVAL = 0xFFE8EAEE;
    /** The GraphQL field of a top reaction edge that says how many people used it. */
    static final int REACTION_COUNT_KEY = "reaction_count".hashCode();
    /** The GraphQL field of a top reaction edge that marks it for the facepile, over any share. */
    static final int BLING_BAR_KEY = "visible_in_bling_bar".hashCode();
    /** The GraphQL field of a top reaction edge's reaction that holds its id, as 591 `LX/03tO` reads it. */
    static final int ID_KEY = "id".hashCode();
    /** The share of a post's reactors a top reaction needs before the facepile shows it, when none is marked. */
    static final double FACEPILE_SHARE = 0.05;
    /** How many of the latest Like icons keep their post's count of faces. */
    private static final int COUNTED = 128;
    /** How far up from a drawable's host a row's LithoView is looked for. */
    private static final int HOPS = 40;
    private static final String FAMILY = FamilyNames.POST_PROMPTS;

    /** Each row's faces from the end of its button row, by the row's LithoView. Main thread only. */
    private static final Map<View, WeakReference<Drawable>> rowFaces = new WeakHashMap<>();
    /** Each row's Like button faces, so a row whose faces arrive later redraws its button. */
    private static final Map<View, WeakReference<Faces>> rowButtons = new WeakHashMap<>();
    private static final Map<Class<?>, Boolean> lithoClasses = new HashMap<>();
    /** True while a button draws its row's faces, so their own draw doesn't hold them back. */
    private static boolean drawingFaces;
    private static volatile boolean logged;
    /**
     * Each icon a Like button's builders made, with the face that button would show: the viewer's
     * reaction, or Like. Builders run on Litho's layout threads, so it's read and written locked.
     */
    private static final Map<Object, Drawable> likeIcons = new WeakHashMap<>();
    /**
     * The latest Like icons with their post's count of faces, matched by identity: Facebook's icon
     * equals every other icon of the same reaction, whatever the post. Read and written locked.
     */
    private static final WeakReference<?>[] countedIcons = new WeakReference<?>[COUNTED];
    private static final int[] iconCounts = new int[COUNTED];
    private static int nextCounted;
    /** The count of faces of the post whose Like item this thread is building. */
    private static final ThreadLocal<Integer> pending = new ThreadLocal<>();

    /** Draws a Like icon the way Facebook draws it on the button: the patch's helper, or a test's. */
    interface Glyphs {
        @Nullable
        Drawable draw(Context context, Object icon);
    }

    static final Glyphs PATCHED_GLYPHS = LikeButtonFaces::glyph;

    /**
     * Injection point, filled in by the patch: [icon] drawn as a Drawable when it's Facebook's thumb
     * glyph, in its own color, or null for any other icon.
     */
    @Nullable
    public static Drawable glyph(Context context, Object icon) {
        return null;
    }

    /** Facebook's Like face, for a button with no count: the patch's stub, or a test's (#541). */
    interface LikeFace {
        @Nullable
        Drawable get();
    }

    static final LikeFace PATCHED_LIKE = LikeButtonFaces::likeFace;

    /**
     * Injection point, filled in by the patch: Facebook's face for Like, the one a counted post's
     * button shows, or the gray oval Facebook hands out when it has no picture of it.
     */
    @Nullable
    public static Drawable likeFace() {
        return null;
    }

    /**
     * The five reads a post's faces are counted through: the patch's accessors, or a test's. The
     * fifth, a top reaction edge's reaction, is only read while a reaction is left out of previews.
     */
    static final class Readers {
        final StoryFlag.Accessor feedback;
        final StoryFlag.Accessor topReactions;
        final StoryFlag.Accessor edges;
        final StoryFlag.Accessor reactors;
        final StoryFlag.Accessor node;

        Readers(StoryFlag.Accessor feedback, StoryFlag.Accessor topReactions, StoryFlag.Accessor edges,
                StoryFlag.Accessor reactors) {
            this(feedback, topReactions, edges, reactors, edge -> StoryFlag.NOT_PATCHED);
        }

        Readers(StoryFlag.Accessor feedback, StoryFlag.Accessor topReactions, StoryFlag.Accessor edges,
                StoryFlag.Accessor reactors, StoryFlag.Accessor node) {
            this.feedback = feedback;
            this.topReactions = topReactions;
            this.edges = edges;
            this.reactors = reactors;
            this.node = node;
        }
    }

    private static final Readers PATCHED = new Readers(LikeButtonFaces::feedback, LikeButtonFaces::topReactions,
            LikeButtonFaces::reactionEdges, LikeButtonFaces::reactors, LikeButtonFaces::reactionNode);

    /** getCachedString(int) of the tree model class it was looked up on. */
    private static volatile Method stringReader;

    /** Injection point, filled in by the patch: a GraphQLStory's {@code feedback}, or null. */
    public static Object feedback(Object story) {
        return StoryFlag.NOT_PATCHED;
    }

    /** Injection point, filled in by the patch: a GraphQLFeedback's {@code top_reactions}, or null. */
    public static Object topReactions(Object feedback) {
        return StoryFlag.NOT_PATCHED;
    }

    /** Injection point, filled in by the patch: a top reactions connection's {@code edges}, or null. */
    public static Object reactionEdges(Object topReactions) {
        return StoryFlag.NOT_PATCHED;
    }

    /** Injection point, filled in by the patch: a GraphQLFeedback's {@code reactors}, or null. */
    public static Object reactors(Object feedback) {
        return StoryFlag.NOT_PATCHED;
    }

    /** Injection point, filled in by the patch: a top reaction edge's {@code node}, its reaction, or null. */
    public static Object reactionNode(Object edge) {
        return StoryFlag.NOT_PATCHED;
    }

    /**
     * The hook first thing in the builder of a feed post's Like item, handed what it reads as the
     * post's GraphQLStory: the post's count of faces is read now, for the icons the builder notes.
     */
    public static void pendingStory(@Nullable Object story) {
        pendingStory(story, PATCHED);
    }

    static void pendingStory(@Nullable Object story, Readers readers) {
        pending.remove();
        try {
            if (story == null || !on()) return;
            int faces = facesOf(story, readers);
            if (faces != UNKNOWN) pending.set(faces);
        } catch (Throwable failure) {
            HookStatus.threw(FAMILY, BUTTON, failure);
        }
    }

    /** The hook at every return of that builder: icons noted after it aren't this post's. */
    public static void clearPending() {
        pending.remove();
    }

    /**
     * How many faces the row's facepile shows for [story], picked the way Facebook picks them: the
     * top reactions marked for the bling bar when any is, else those used by at least one in twenty
     * of the post's reactors, rounded up, in their order, only those somebody used, three at most.
     * {@link #UNKNOWN} when they can't be read. The viewer's own reaction, which Facebook shows under
     * that share too, isn't read, so a post the viewer reacted to that rarely counts one face short.
     * A reaction left out of previews (#721) gets no face and the ones after it close up, as they do in
     * the facepile; when every face is left out, the facepile keeps one blank face, so one is counted.
     */
    static int facesOf(Object story, Readers readers) throws Exception {
        PostText.Members found = PostText.members();
        Class<?> storyClass = found.story;
        Class<?> treeModel = found.treeModel;
        if (storyClass == null || !storyClass.isInstance(story) || FeedFilter.released(story)) return UNKNOWN;
        Method cachedInt = PostReactions.cachedInt(treeModel);
        if (cachedInt == null) return UNKNOWN;
        Object feedback = live(readers.feedback.model(story), "the feedback accessor");
        Object top = feedback == null ? null : live(readers.topReactions.model(feedback), "the top reactions accessor");
        Object edges = top == null ? null : readers.edges.model(top);
        if (edges == StoryFlag.NOT_PATCHED) HookStatus.missingMember(FAMILY, "method", "top_reactions", "the edges accessor");
        if (!(edges instanceof List)) return UNKNOWN;
        List<?> all = (List<?>) edges;
        Method markedReader = StoryFlag.members().cachedBoolean;
        Set<String> leftOutIds = ReactionsLeftOut.leftOutIds();
        Method idReader = leftOutIds.isEmpty() ? null : stringReader(treeModel);
        int[] used = new int[all.size()];
        boolean[] marked = new boolean[all.size()];
        boolean[] leftOut = new boolean[all.size()];
        boolean anyMarked = false;
        long sum = 0;
        for (int i = 0; i < all.size(); i++) {
            Object edge = all.get(i);
            if (!treeModel.isInstance(edge) || FeedFilter.released(edge)) continue;
            Object count = cachedInt.invoke(edge, REACTION_COUNT_KEY);
            used[i] = count instanceof Integer ? (Integer) count : 0;
            if (used[i] > 0) sum += used[i];
            marked[i] = markedReader != null && Boolean.TRUE.equals(markedReader.invoke(edge, BLING_BAR_KEY));
            anyMarked |= marked[i];
            leftOut[i] = idReader != null && used[i] > 0 && isLeftOut(edge, readers, treeModel, idReader, leftOutIds);
        }
        long least = anyMarked ? 1 : (long) Math.ceil(reactorsOf(feedback, readers, treeModel, cachedInt, sum) * FACEPILE_SHARE);
        int faces = 0;
        boolean anyLeftOut = false;
        for (int i = 0; i < all.size() && faces < MAX_FACES; i++) {
            if (used[i] > 0 && (anyMarked ? marked[i] : used[i] >= least)) {
                if (leftOut[i]) anyLeftOut = true;
                else faces++;
            }
        }
        return faces == 0 && anyLeftOut ? 1 : faces;
    }

    /** Whether [edge]'s reaction is one [ids] leaves out. False when its reaction or id can't be read. */
    private static boolean isLeftOut(Object edge, Readers readers, Class<?> treeModel, Method idReader, Set<String> ids)
            throws Exception {
        Object node = readers.node.model(edge);
        if (node == StoryFlag.NOT_PATCHED) {
            HookStatus.missingMember(FAMILY, "method", "a top reaction", "the reaction accessor");
            return false;
        }
        if (!treeModel.isInstance(node) || FeedFilter.released(node)) return false;
        Object id = idReader.invoke(node, ID_KEY);
        return id instanceof String && ids.contains(id);
    }

    /** The public getCachedString(int) of [treeModel], or null when it has none. */
    @Nullable
    private static Method stringReader(Class<?> treeModel) {
        Method known = stringReader;
        if (known != null && known.getDeclaringClass().isAssignableFrom(treeModel)) return known;
        try {
            known = treeModel.getMethod("getCachedString", int.class);
        } catch (NoSuchMethodException missing) {
            HookStatus.missingMember(FAMILY, "method", StoryFlag.TREE_MODEL_CLASS, "getCachedString(int)");
            return null;
        }
        stringReader = known;
        return known;
    }

    /**
     * How many people reacted to the post, the total the facepile's share is of: its feedback's
     * reactors' count, as Facebook reads it (none counts 0), or [sum], its top reactions' own counts,
     * when that can't be read.
     */
    private static long reactorsOf(Object feedback, Readers readers, Class<?> treeModel, Method cachedInt, long sum)
            throws Exception {
        Object reactors = readers.reactors.model(feedback);
        if (reactors == StoryFlag.NOT_PATCHED) {
            HookStatus.missingMember(FAMILY, "method", "a post's reactions", "the reactors accessor");
            return sum;
        }
        if (reactors == null) return 0;
        if (!treeModel.isInstance(reactors) || FeedFilter.released(reactors)) return sum;
        Object count = cachedInt.invoke(reactors, PostReactions.COUNT_KEY);
        return count instanceof Integer ? Math.max(0, (Integer) count) : sum;
    }

    /** A model a read answered, or null when there's none, it's released or the read wasn't patched. */
    @Nullable
    private static Object live(@Nullable Object model, String accessor) {
        if (model == StoryFlag.NOT_PATCHED) {
            HookStatus.missingMember(FAMILY, "method", "a post's reactions", accessor);
            return null;
        }
        return model == null || FeedFilter.released(model) ? null : model;
    }

    /** Notes [icon] as one of a post with [faces] faces. */
    private static void count(Object icon, int faces) {
        synchronized (countedIcons) {
            countedIcons[nextCounted] = new WeakReference<>(icon);
            iconCounts[nextCounted] = faces;
            nextCounted = (nextCounted + 1) % COUNTED;
        }
    }

    /** The count of faces [icon]'s post was noted with, or {@link #UNKNOWN}. */
    static int countOf(Object icon) {
        synchronized (countedIcons) {
            for (int i = 0; i < COUNTED; i++) {
                WeakReference<?> held = countedIcons[i];
                if (held != null && held.get() == icon) return iconCounts[i];
            }
        }
        return UNKNOWN;
    }

    /** The switch, on and ready, and not overruled by Hide the reaction preview on posts. */
    static boolean on() {
        return Utils.settingsReady() && Settings.REACTIONS_ON_LIKE_BUTTON.get()
                && !Settings.HIDE_POST_REACTIONS.get();
    }

    /**
     * The hook first thing in the Like button's builders: whether to note the icon they built, for
     * faces or for {@link #likeText} to tell the Like button from the others.
     */
    public static boolean remembering() {
        try {
            HookStatus.invoked(FAMILY);
            return on() || Utils.settingsReady() && Settings.HIDE_POST_REACTIONS.get();
        } catch (Throwable failure) {
            HookStatus.threw(FAMILY, BUTTON, failure);
            return false;
        }
    }

    /** The hook in the Like button's builders, handed the icon they built and the face it stands for. */
    public static void remember(@Nullable Object icon, @Nullable Drawable face) {
        try {
            if (icon == null || face instanceof Faces) return;
            synchronized (likeIcons) {
                likeIcons.put(icon, face);
            }
            Integer faces = pending.get();
            if (faces != null) count(icon, faces);
        } catch (Throwable failure) {
            HookStatus.threw(FAMILY, BUTTON, failure);
        }
    }

    /**
     * The hook as a button's renderer is made, handed the button's finished icon and text. Answers
     * the faces to draw instead of that icon, or null to keep it: only an icon a Like button's
     * builders noted gets them. A button whose text has no count, since nobody reacted or the count
     * is hidden, gets a {@link #NO_COUNT} button, which draws the icon at the size the others draw
     * it and leaves the row's faces alone (#541).
     */
    @Nullable
    public static Drawable facesFor(@Nullable Object icon, @Nullable String text) {
        return facesDrawnWith(icon, text, PATCHED_GLYPHS);
    }

    /** {@link #facesFor}, with Facebook's thumb drawn through [glyphs]: the patch's helper, or a test's. */
    @Nullable
    static Drawable facesDrawnWith(@Nullable Object icon, @Nullable String text, Glyphs glyphs) {
        return facesDrawnWithLike(icon, text, glyphs, PATCHED_LIKE);
    }

    /** {@link #facesDrawnWith}, with Facebook's Like face read through [like]: the patch's stub, or a test's. */
    @Nullable
    static Drawable facesDrawnWithLike(@Nullable Object icon, @Nullable String text, Glyphs glyphs, LikeFace like) {
        try {
            if (icon == null || !on()) return null;
            Drawable face;
            synchronized (likeIcons) {
                if (!likeIcons.containsKey(icon)) return null;
                face = likeIcons.get(icon);
            }
            HookStatus.bound(FAMILY, BUTTON);
            boolean counted = hasCount(text);
            // Blue Like on posts with no count (#541): the face it noted goes before Facebook's thumb.
            boolean faceFirst = !counted && Settings.LIKE_FACE_WITHOUT_COUNT.get();
            Drawable shown = faceFirst ? noCountFace(face, like) : null;
            return new Faces(face, counted ? countOf(icon) : NO_COUNT, icon, glyphs, faceFirst, shown);
        } catch (Throwable failure) {
            HookStatus.threw(FAMILY, BUTTON, failure);
            return null;
        }
    }

    /**
     * The face a button with no count draws with Blue Like on posts with no count on: the one its
     * builders noted, unless that's Facebook's gray oval, which is what a post nobody reacted to
     * notes, since Facebook has no picture for no reaction (#541). Then Facebook's Like face from
     * [like], and when Facebook has no picture of that either, the {@link BlueLike} drawn here.
     */
    @NonNull
    static Drawable noCountFace(@Nullable Drawable noted, LikeFace like) {
        if (noted != null && !isGrayOval(noted)) return noted;
        Drawable face = null;
        try {
            face = like.get();
        } catch (Throwable failure) {
            HookStatus.threw(FAMILY, BUTTON, failure);
        }
        return face != null && !isGrayOval(face) ? face : new BlueLike();
    }

    /** Whether [face] is Facebook's stand-in for a reaction it has no picture of: a plain oval in {@link #GRAY_OVAL}. */
    static boolean isGrayOval(Drawable face) {
        if (!(face instanceof ShapeDrawable)) return false;
        ShapeDrawable shape = (ShapeDrawable) face;
        return shape.getShape() instanceof OvalShape && shape.getPaint().getColor() == GRAY_OVAL;
    }

    /**
     * The hook as a button's renderer is made, before {@link #facesFor}, handed the button's finished
     * icon and text. In the row that puts the counts inside the buttons, a Like button's text is its
     * reaction count ("12"), which Hide the reaction preview on posts leaves out: an icon a Like
     * button's builders noted gets an empty text, the one Facebook builds for a post nobody reacted
     * to, so the button keeps its icon and its tap (#483). The Comment and Share buttons, a text
     * without a count, everything with Keep the reaction count on (#721), and everything with the
     * switch off, paused or on a throw keep their own.
     */
    @Nullable
    public static String likeText(@Nullable Object icon, @Nullable String text) {
        try {
            if (icon == null || !hasCount(text) || !Utils.settingsReady() || !Settings.HIDE_POST_REACTIONS.get()
                    || PostPrompts.keepsReactionCount()) {
                return text;
            }
            synchronized (likeIcons) {
                if (!likeIcons.containsKey(icon)) return text;
            }
            HookStatus.bound(FAMILY, LIKE_COUNT);
            HookStatus.counted(FAMILY, PostPrompts.COUNT_HIDDEN);
            return "";
        } catch (Throwable failure) {
            HookStatus.threw(FAMILY, LIKE_COUNT, failure);
            return text;
        }
    }

    /** Whether a button's text has a count in it. */
    static boolean hasCount(@Nullable String text) {
        if (text == null) return false;
        for (int i = 0; i < text.length(); i++) {
            if (Character.isDigit(text.charAt(i))) return true;
        }
        return false;
    }

    /** The hook in the button's renderer: whether this icon is faces, whose box gets widened. */
    public static boolean isFaces(@Nullable Drawable icon) {
        return icon instanceof Faces;
    }

    /**
     * The width of a faces icon's box for an icon [size] dp tall, in the bits Facebook's style takes:
     * room for its post's faces, for two when their count isn't known, or for one face's size on a
     * button with no count.
     */
    public static long widthBits(@Nullable Drawable icon, float size) {
        int faces = icon instanceof Faces ? ((Faces) icon).faces : UNKNOWN;
        float width = faces == NO_COUNT ? FACE_WIDTH
                : faces >= 1 && faces <= MAX_FACES ? FACE_WIDTH * faces : BOX_WIDTH;
        return Double.doubleToRawLongBits(size * width);
    }

    /**
     * Through {@link PostPrompts#hideReactionPreview(Drawable, boolean)}, at the start of the draw of
     * a post's faces at the end of its button row. They're noted against the row either way, so a
     * Like button drawn after them finds them. True holds them back, and the row's Like button,
     * which is faces, draws them. False leaves them where they are, for a row whose Like button
     * isn't faces (or isn't drawn yet), or while that button is drawing them itself.
     */
    static boolean movedFrom(@Nullable Drawable facepile) {
        try {
            if (drawingFaces || facepile == null || !on()) return false;
            View row = rowOf(hostOf(facepile));
            if (row == null) return false;
            WeakReference<Drawable> had = rowFaces.put(row, new WeakReference<>(facepile));
            Faces button = buttonIn(row);
            if (button == null) return false;
            if (had == null || had.get() != facepile) button.invalidateSelf();
            HookStatus.counted(FAMILY, MOVED);
            if (!logged) {
                logged = true;
                Logger.printDebug(() -> "Post prompts: a post's reaction faces moved to its Like button");
            }
            return true;
        } catch (Throwable failure) {
            HookStatus.threw(FAMILY, BUTTON, failure);
            return false;
        }
    }

    /** The row's Like button faces, when one is still drawn in that row. */
    @Nullable
    private static Faces buttonIn(View row) {
        WeakReference<Faces> held = rowButtons.get(row);
        Faces button = held == null ? null : held.get();
        if (button == null || rowOf(hostOf(button)) != row) {
            rowButtons.remove(row);
            return null;
        }
        return button;
    }

    /** The row's faces from the end of its button row, when they're still drawn in that row. */
    @Nullable
    private static Drawable facesIn(View row) {
        WeakReference<Drawable> held = rowFaces.get(row);
        Drawable faces = held == null ? null : held.get();
        if (faces == null || rowOf(hostOf(faces)) != row) {
            rowFaces.remove(row);
            return null;
        }
        return faces;
    }

    /** The view a drawable is drawn in, through any drawable that wraps it. */
    @Nullable
    static View hostOf(Drawable drawable) {
        Object callback = drawable.getCallback();
        for (int i = 0; i < 8 && callback instanceof Drawable; i++) {
            callback = ((Drawable) callback).getCallback();
        }
        return callback instanceof View ? (View) callback : null;
    }

    /** The nearest LithoView holding [view], the button row's own. */
    @Nullable
    static View rowOf(@Nullable View view) {
        View at = view;
        for (int i = 0; i < HOPS && at != null; i++) {
            if (isLitho(at.getClass())) return at;
            ViewParent parent = at.getParent();
            at = parent instanceof View ? (View) parent : null;
        }
        return null;
    }

    private static boolean isLitho(Class<?> type) {
        Boolean known = lithoClasses.get(type);
        if (known != null) return known;
        boolean litho = false;
        for (Class<?> at = type; at != null && at != View.class; at = at.getSuperclass()) {
            if ("LithoView".equals(at.getSimpleName())) {
                litho = true;
                break;
            }
        }
        lithoClasses.put(type, litho);
        return litho;
    }

    /**
     * The Like button's icon while the switch is on: its row's faces, right-aligned against the
     * count, fitted to the icon's box and never larger than the facepile drew them. Until the row has
     * faces to give, the icon Facebook would have shown at one face's size, so a wide box doesn't
     * blow it up: its thumb glyph, else the face it noted. A button with no count draws the noted face
     * first while Blue Like on posts with no count is on (#541).
     * Equal to another for the same face, count of faces, icon and that choice, so a button drawn
     * again keeps it and one the viewer just liked doesn't.
     */
    static final class Faces extends Drawable {
        @Nullable private final Drawable source;
        @Nullable private final Drawable face;
        /** How many faces the post's facepile shows, or {@link #UNKNOWN}. */
        final int faces;
        /** The icon Facebook built for the button, drawn through [glyphs] when it's a glyph. */
        @Nullable private final Object icon;
        @Nullable private final Glyphs glyphs;
        /** Whether the noted face goes before Facebook's thumb, on a button with no count (#541). */
        final boolean faceFirst;
        @Nullable private Drawable glyph;
        private boolean glyphAsked;
        /** Whether this button's first draw with its row's faces has been logged. */
        private boolean pileNoted;
        /** Whether this button's first draw without its row's faces has been logged. */
        private boolean thumbNoted;
        private int alpha = 255;
        @Nullable private ColorFilter filter;

        Faces(@Nullable Drawable source) {
            this(source, UNKNOWN);
        }

        Faces(@Nullable Drawable source, int faces) {
            this(source, faces, null, null);
        }

        Faces(@Nullable Drawable source, int faces, @Nullable Object icon, @Nullable Glyphs glyphs) {
            this(source, faces, icon, glyphs, false);
        }

        Faces(@Nullable Drawable source, int faces, @Nullable Object icon, @Nullable Glyphs glyphs,
                boolean faceFirst) {
            this(source, faces, icon, glyphs, faceFirst, null);
        }

        /**
         * A button noting [source], drawing [shown] in its place when that's given: the face a button
         * with no count shows for a post nobody reacted to (#541). Equality still goes by [source],
         * so a button drawn again keeps it.
         */
        Faces(@Nullable Drawable source, int faces, @Nullable Object icon, @Nullable Glyphs glyphs,
                boolean faceFirst, @Nullable Drawable shown) {
            this.source = source;
            this.face = own(shown != null ? shown : source);
            this.faces = faces;
            this.icon = icon;
            this.glyphs = glyphs;
            this.faceFirst = faceFirst;
        }

        @Nullable
        private static Drawable own(@Nullable Drawable source) {
            if (source == null) return null;
            Drawable.ConstantState state = source.getConstantState();
            return state != null ? state.newDrawable().mutate() : source;
        }

        @Override
        public void draw(@NonNull Canvas canvas) {
            Rect box = getBounds();
            if (box.isEmpty()) return;
            View host = hostOf(this);
            // A button with no count never takes its row's faces: the row keeps them.
            View row = this.faces == NO_COUNT ? null : rowOf(host);
            Drawable faces = null;
            if (row != null) {
                WeakReference<Faces> was = rowButtons.put(row, new WeakReference<>(this));
                faces = facesIn(row);
                // Faces drawn before this button showed at the end of the row: draw them again, so
                // they find this button and hold back there.
                if (faces != null && (was == null || was.get() != this)) faces.invalidateSelf();
            }
            if (faces != null && !pileNoted) {
                pileNoted = true;
                logBox("its row's faces " + size(faces.getBounds()) + " from " + hostName(hostOf(faces)), box);
            }
            if (faces != null && drawFaces(canvas, faces, box)) return;
            Drawable shown = faceFirst && face != null ? face : glyphFor(host);
            if (shown == null) shown = face;
            if (shown == null) {
                if (!thumbNoted) {
                    thumbNoted = true;
                    logBox("nothing", box);
                }
                return;
            }
            // One face's size, the size each of the row's faces comes out at.
            int side = Math.min(box.width(), Math.round(box.height() * FACE_WIDTH));
            int top = box.top + (box.height() - side) / 2;
            shown.setBounds(box.right - side, top, box.right, top + side);
            if (!thumbNoted) {
                thumbNoted = true;
                logBox((shown == glyph ? "Facebook's thumb " : "the reaction's face ") + size(shown.getBounds()), box);
            }
            shown.draw(canvas);
        }

        /** Facebook's thumb glyph for the button's icon, drawn once with [host]'s context, or null. */
        @Nullable
        private Drawable glyphFor(@Nullable View host) {
            if (glyphAsked || icon == null || glyphs == null || host == null) return glyph;
            glyphAsked = true;
            try {
                Drawable drawn = own(glyphs.draw(host.getContext(), icon));
                if (drawn != null) {
                    if (alpha != 255) drawn.setAlpha(alpha);
                    if (filter != null) drawn.setColorFilter(filter);
                }
                glyph = drawn;
            } catch (Throwable failure) {
                HookStatus.threw(FAMILY, BUTTON, failure);
            }
            return glyph;
        }

        /** One debug line for what this button draws in [box]: the post's count, the box and [what]. */
        private void logBox(String what, Rect box) {
            int counted = this.faces;
            Logger.printDebug(() -> "Post prompts: a Like button counted " + counted + " faces, its box is "
                    + size(box) + ", and it draws " + what);
        }

        private static String size(Rect bounds) {
            return bounds.width() + "x" + bounds.height();
        }

        private static String hostName(@Nullable View host) {
            if (host == null) return "no view";
            CharSequence said = host.getContentDescription();
            return host.getClass().getSimpleName() + (said == null ? "" : " \"" + said + "\"");
        }

        private static boolean drawFaces(Canvas canvas, Drawable faces, Rect box) {
            Rect from = faces.getBounds();
            if (from.isEmpty()) return false;
            // Fitted to the box, but never larger than the facepile drew them.
            float scale = Math.min(1f, (float) box.height() / from.height());
            if (from.width() * scale > box.width()) scale = (float) box.width() / from.width();
            float width = from.width() * scale;
            float height = from.height() * scale;
            int saved = canvas.save();
            drawingFaces = true;
            try {
                canvas.translate(box.right - width, box.top + (box.height() - height) / 2f);
                canvas.scale(scale, scale);
                canvas.translate(-from.left, -from.top);
                faces.draw(canvas);
            } finally {
                drawingFaces = false;
                canvas.restoreToCount(saved);
            }
            return true;
        }

        @Override
        public void setAlpha(int alpha) {
            this.alpha = alpha;
            if (face != null) face.setAlpha(alpha);
            if (glyph != null) glyph.setAlpha(alpha);
        }

        @Override
        public void setColorFilter(@Nullable ColorFilter filter) {
            this.filter = filter;
            if (face != null) face.setColorFilter(filter);
            if (glyph != null) glyph.setColorFilter(filter);
        }

        @Override
        public int getOpacity() {
            return PixelFormat.TRANSLUCENT;
        }

        @Override
        public boolean equals(Object other) {
            return other instanceof Faces && ((Faces) other).source == source && ((Faces) other).faces == faces
                    && Objects.equals(((Faces) other).icon, icon) && ((Faces) other).faceFirst == faceFirst;
        }

        @Override
        public int hashCode() {
            return ((System.identityHashCode(source) * 31 + faces) * 31 + Objects.hashCode(icon)) * 31
                    + (faceFirst ? 1 : 0);
        }
    }

    /**
     * The blue Like face, drawn here: a blue disc, lighter at the top, with a white thumb up, for a
     * button with no count when Facebook has no picture of the Like face to give (#541). Its thumb
     * is drawn on a 24-unit square: a cuff on the left and the hand beside it, thumb raised.
     */
    static final class BlueLike extends Drawable {
        /** The disc's blue at its top and bottom; the bottom is the blue Facebook writes a Like in. */
        static final int TOP = 0xFF45A6FF;
        static final int BOTTOM = 0xFF0866FF;

        private final Paint disc = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint thumb = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Path hand = new Path();
        private final RectF oval = new RectF();

        BlueLike() {
            disc.setColor(BOTTOM);
            thumb.setColor(Color.WHITE);
        }

        @Override
        protected void onBoundsChange(@NonNull Rect bounds) {
            float side = Math.min(bounds.width(), bounds.height());
            float left = bounds.exactCenterX() - side / 2;
            float top = bounds.exactCenterY() - side / 2;
            oval.set(left, top, left + side, top + side);
            disc.setShader(new LinearGradient(0, top, 0, top + side, TOP, BOTTOM, Shader.TileMode.CLAMP));
            float u = side / 24;
            hand.reset();
            hand.addRoundRect(new RectF(left + 5.5f * u, top + 10.5f * u, left + 8f * u, top + 17.5f * u),
                    0.6f * u, 0.6f * u, Path.Direction.CW);
            hand.moveTo(left + 9f * u, top + 10.5f * u);
            hand.lineTo(left + 11.8f * u, top + 6.6f * u);
            hand.quadTo(left + 12.5f * u, top + 5.6f * u, left + 13.4f * u, top + 6f * u);
            hand.quadTo(left + 14.3f * u, top + 6.5f * u, left + 14f * u, top + 7.6f * u);
            hand.lineTo(left + 13.5f * u, top + 9.6f * u);
            hand.lineTo(left + 17f * u, top + 9.6f * u);
            hand.quadTo(left + 18.6f * u, top + 9.7f * u, left + 18.4f * u, top + 11.3f * u);
            hand.lineTo(left + 17.6f * u, top + 16.4f * u);
            hand.quadTo(left + 17.4f * u, top + 17.5f * u, left + 16.2f * u, top + 17.5f * u);
            hand.lineTo(left + 9f * u, top + 17.5f * u);
            hand.close();
        }

        @Override
        public void draw(@NonNull Canvas canvas) {
            if (oval.isEmpty()) return;
            canvas.drawOval(oval, disc);
            canvas.drawPath(hand, thumb);
        }

        @Override
        public void setAlpha(int alpha) {
            disc.setAlpha(alpha);
            thumb.setAlpha(alpha);
        }

        @Override
        public void setColorFilter(@Nullable ColorFilter filter) {
            disc.setColorFilter(filter);
            thumb.setColorFilter(filter);
        }

        @Override
        public int getOpacity() {
            return PixelFormat.TRANSLUCENT;
        }
    }
}
