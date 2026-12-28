/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.extension.facebook.feed;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.ColorFilter;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.ShapeDrawable;
import android.graphics.drawable.shapes.OvalShape;
import android.widget.FrameLayout;

import com.facebook.graphql.model.GraphQLFeedback;
import com.facebook.graphql.model.GraphQLStory;
import com.facebook.graphql.modelutil.BaseModelWithTree;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;

import app.morphe.extension.facebook.settings.FamilyNames;
import app.morphe.extension.facebook.settings.Settings;
import app.morphe.extension.shared.SettingsContextRule;
import app.morphe.extension.shared.diagnostics.HookStatus;
import app.morphe.extension.shared.settings.HushfacebookPause;
import app.morphe.extension.shared.settings.PauseForTests;

/**
 * Show reactions on the Like button (#541): a button with a count asks for faces, the faces drawn
 * at the end of a post's button row move onto the Like button of the same row, whichever of the
 * two draws first, and the end of the row keeps them while the switch is off, paused or overruled
 * by Hide the reaction preview on posts. A comment's faces never move. The faces are never drawn
 * larger than the facepile drew them, and until they turn up the button shows Facebook's own thumb.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 30)
public class LikeButtonFacesTest {
    @Rule public final SettingsContextRule settingsContext = new SettingsContextRule();

    private final Canvas canvas = new Canvas(Bitmap.createBitmap(200, 40, Bitmap.Config.ARGB_8888));

    /** Litho's row view, which the extension knows by its simple name. */
    static final class LithoView extends FrameLayout {
        LithoView(Context context) {
            super(context);
        }
    }

    /** A view inside the row that drawables are mounted on, counting the redraws they ask for. */
    static final class Host extends FrameLayout {
        int invalidations;

        Host(Context context) {
            super(context);
        }

        @Override
        public void invalidateDrawable(Drawable who) {
            invalidations++;
        }
    }

    /** The faces at the end of a button row, whose draw asks first the way the patched one does. */
    static final class Pile extends Drawable {
        int drawn;
        int invalidated;

        Pile() {
            setBounds(0, 0, 60, 20);
        }

        @Override
        public void draw(Canvas canvas) {
            if (PostPrompts.hideReactionPreview(this, false)) return;
            drawn++;
        }

        @Override
        public void invalidateSelf() {
            invalidated++;
            super.invalidateSelf();
        }

        @Override
        public void setAlpha(int alpha) {
        }

        @Override
        public void setColorFilter(ColorFilter filter) {
        }

        @Override
        public int getOpacity() {
            return PixelFormat.TRANSLUCENT;
        }
    }

    /** The one face Facebook would put on the button. */
    static final class Face extends Drawable {
        int drawn;

        @Override
        public void draw(Canvas canvas) {
            drawn++;
        }

        @Override
        public void setAlpha(int alpha) {
        }

        @Override
        public void setColorFilter(ColorFilter filter) {
        }

        @Override
        public int getOpacity() {
            return PixelFormat.TRANSLUCENT;
        }
    }

    /** One post's button row: the Like button on one host, the faces at its end on another. */
    private static final class Row {
        final LithoView row;
        final Host buttonHost;
        final Host pileHost;
        final Face face = new Face();
        final Pile pile = new Pile();
        final LikeButtonFaces.Faces button;

        Row() {
            this(null, null);
        }

        /** A row whose Like icon is [icon], drawn through [glyphs] when there are no faces to show. */
        Row(Object icon, LikeButtonFaces.Glyphs glyphs) {
            this(RuntimeEnvironment.getApplication(), LikeButtonFaces.UNKNOWN, icon, glyphs);
        }

        private Row(Context context, int faces, Object icon, LikeButtonFaces.Glyphs glyphs) {
            row = new LithoView(context);
            buttonHost = new Host(context);
            pileHost = new Host(context);
            row.addView(buttonHost);
            row.addView(pileHost);
            button = glyphs == null ? new LikeButtonFaces.Faces(face, faces)
                    : new LikeButtonFaces.Faces(face, faces, icon, glyphs);
            button.setBounds(0, 0, 48, 20);
            button.setCallback(buttonHost);
            pile.setCallback(pileHost);
        }
    }

    /** A canvas that keeps the last scale it was given, the size the button draws its row's faces at. */
    private static final class ScaleCanvas extends Canvas {
        float scaled = Float.NaN;

        ScaleCanvas() {
            super(Bitmap.createBitmap(200, 60, Bitmap.Config.ARGB_8888));
        }

        @Override
        public void scale(float sx, float sy) {
            scaled = sx;
            super.scale(sx, sy);
        }
    }

    @Before
    public void start() {
        HookStatus.clear();
    }

    @After
    public void restore() {
        PauseForTests.resume();
        Settings.REACTIONS_ON_LIKE_BUTTON.resetToDefault();
        Settings.LIKE_FACE_WITHOUT_COUNT.resetToDefault();
        Settings.HIDE_POST_REACTIONS.resetToDefault();
        Settings.HIDE_COMMENT_REACTIONS.resetToDefault();
        LikeButtonFaces.clearPending();
        PostText.cachedMembers = null;
        HookStatus.clear();
    }

    private static String statusLine() {
        for (String line : HookStatus.report()) {
            if (line.startsWith(FamilyNames.POST_PROMPTS + ":")) return line;
        }
        return "";
    }

    /** A Like button's icon, as its builders hand it over: equal to another made the same way. */
    private static final class Glyph {
        final String name;

        Glyph(String name) {
            this.name = name;
        }

        @Override
        public boolean equals(Object other) {
            return other instanceof Glyph && ((Glyph) other).name.equals(name);
        }

        @Override
        public int hashCode() {
            return name.hashCode();
        }
    }

    @Test
    public void onlyANotedLikeIconWithACountTurnsIntoFaces() {
        Glyph thumb = new Glyph("thumb");
        Face like = new Face();
        assertFalse("the switch doesn't start off", Settings.REACTIONS_ON_LIKE_BUTTON.get());
        assertFalse("the builders noted icons with the switch off", LikeButtonFaces.remembering());
        LikeButtonFaces.remember(thumb, like);
        assertNull("a Like button got faces with the switch off", LikeButtonFaces.facesFor(thumb, "12"));

        Settings.REACTIONS_ON_LIKE_BUTTON.save(true);
        assertTrue("the builders don't note icons with the switch on", LikeButtonFaces.remembering());
        Drawable faces = LikeButtonFaces.facesFor(thumb, "12");
        assertTrue("a Like button with a count didn't get faces", LikeButtonFaces.isFaces(faces));
        assertTrue("a Like button with a short count didn't get faces", LikeButtonFaces.isFaces(LikeButtonFaces.facesFor(thumb, "1.2K")));
        assertTrue("the count's own rebuild of the icon lost the faces",
                LikeButtonFaces.isFaces(LikeButtonFaces.facesFor(new Glyph("thumb"), "12")));
        assertNull("the Comment button got faces", LikeButtonFaces.facesFor(new Glyph("comment"), "12"));
        assertNull("the Comment button with no count got faces", LikeButtonFaces.facesFor(new Glyph("comment"), "Comment"));
        assertNull("faces were wrapped in faces again", LikeButtonFaces.facesFor(faces, "12"));
        LikeButtonFaces.remember(new Glyph("again"), faces);
        assertNull("faces were noted as a Like button's face", LikeButtonFaces.facesFor(new Glyph("again"), "12"));

        Settings.HIDE_POST_REACTIONS.save(true);
        assertNull("Hide the reaction preview on posts didn't overrule it", LikeButtonFaces.facesFor(thumb, "12"));
        assertTrue("the builders stopped noting icons, so the count can't be left off the Like button",
                LikeButtonFaces.remembering());
        Settings.HIDE_POST_REACTIONS.save(false);

        PauseForTests.pause(HushfacebookPause.Reason.SWITCH);
        assertNull("a paused Hushfacebook gave faces", LikeButtonFaces.facesFor(thumb, "12"));
        assertFalse("a paused Hushfacebook noted icons", LikeButtonFaces.remembering());
        PauseForTests.resume();
        assertNotNull("resumed, the Like button didn't get faces again", LikeButtonFaces.facesFor(thumb, "12"));
    }

    @Test
    public void hideTheReactionPreviewLeavesTheCountOffTheLikeButtonOnly() {
        // Its own name: the other tests note "thumb", and the noted icons outlive a test.
        Glyph thumb = new Glyph("counted thumb");
        assertEquals("the count went with the switch off", "12", LikeButtonFaces.likeText(thumb, "12"));

        Settings.HIDE_POST_REACTIONS.save(true);
        assertTrue("the builders don't note the Like icon for Hide the reaction preview on posts",
                LikeButtonFaces.remembering());
        assertEquals("an icon no builder noted lost its count", "12", LikeButtonFaces.likeText(thumb, "12"));
        LikeButtonFaces.remember(thumb, new Face());
        assertEquals("the Like button kept its count", "", LikeButtonFaces.likeText(thumb, "12"));
        assertEquals("the count's own rebuild of the icon kept it", "", LikeButtonFaces.likeText(new Glyph("counted thumb"), "1.2K"));
        assertTrue("the count left out wasn't counted", statusLine().contains(PostPrompts.COUNT_HIDDEN));
        assertEquals("the Comment button lost its count", "3", LikeButtonFaces.likeText(new Glyph("comment"), "3"));
        assertEquals("the Like label changed", "Like", LikeButtonFaces.likeText(thumb, "Like"));
        assertEquals("an empty text changed", "", LikeButtonFaces.likeText(thumb, ""));
        assertNull("no text turned into one", LikeButtonFaces.likeText(thumb, null));
        assertEquals("no icon took the count", "12", LikeButtonFaces.likeText(null, "12"));

        Settings.REACTIONS_ON_LIKE_BUTTON.save(true);
        assertEquals("with Show reactions on the Like button on too, the count came back", "",
                LikeButtonFaces.likeText(thumb, "12"));
        assertNull("the overruled switch still gave faces", LikeButtonFaces.facesFor(thumb, ""));
        Settings.REACTIONS_ON_LIKE_BUTTON.save(false);

        // #721: Keep the reaction count puts the number back on the Like button, faces still hidden.
        Settings.KEEP_REACTION_COUNT.save(true);
        assertEquals("Keep the reaction count left the Like button's count out", "12", LikeButtonFaces.likeText(thumb, "12"));
        assertNull("Keep the reaction count gave the button faces", LikeButtonFaces.facesFor(thumb, "12"));
        Settings.KEEP_REACTION_COUNT.save(false);
        assertEquals("the count stayed with Keep the reaction count off again", "", LikeButtonFaces.likeText(thumb, "12"));

        PauseForTests.pause(HushfacebookPause.Reason.SWITCH);
        assertEquals("a paused Hushfacebook left the count out", "12", LikeButtonFaces.likeText(thumb, "12"));
        PauseForTests.resume();
        Settings.HIDE_POST_REACTIONS.save(false);
        assertEquals("the count stayed out with the switch off", "12", LikeButtonFaces.likeText(thumb, "12"));
    }

    @Test
    public void aButtonsFacesStayTheSameIconAndGetAWideBox() {
        Glyph thumb = new Glyph("thumb");
        Face like = new Face();
        Settings.REACTIONS_ON_LIKE_BUTTON.save(true);
        LikeButtonFaces.remember(thumb, like);
        Drawable faces = LikeButtonFaces.facesFor(thumb, "12");
        assertFalse("Facebook's own face reads as faces", LikeButtonFaces.isFaces(like));
        assertEquals("a button made again for the same face isn't the same icon", faces, LikeButtonFaces.facesFor(thumb, "13"));
        Glyph unknown = new Glyph("no face");
        LikeButtonFaces.remember(unknown, null);
        assertTrue("a Like button with no face of its own got no faces", LikeButtonFaces.isFaces(LikeButtonFaces.facesFor(unknown, "12")));
        assertEquals("the box isn't 1.6 icons wide", 16f * 1.6f,
                (float) Double.longBitsToDouble(LikeButtonFaces.widthBits(faces, 16f)), 0.001f);
        // The Like builders hand the same face for a plain thumb and a liked one; only the icon differs.
        Glyph liked = new Glyph("liked thumb");
        LikeButtonFaces.remember(liked, like);
        assertNotEquals("liking the post kept the plain thumb's icon", faces, LikeButtonFaces.facesFor(liked, "13"));
    }

    /**
     * #721 follow-up: with a reaction left out of previews, the facepile closes up over it, so the
     * Like button's box counts the faces left, reading each top reaction's id (591 `LX/03tO;->A03`
     * reads `node`, then `id`). Ids from ReactionsLeftOut's own table.
     */
    @Test
    public void aReactionLeftOutOfPreviewsTakesNoSlotOnTheLikeButton() throws Exception {
        Settings.REACTIONS_ON_LIKE_BUTTON.save(true);
        String like = "1635855486666999";
        String haha = "115940658764963";
        String love = "1678524932434102";
        LikeButtonFaces.Readers post = postWithIds(new String[]{like, haha, love}, 9, 5, 3);
        assertEquals("nothing left out", 3, faces(post));

        Settings.PREVIEW_LEFT_OUT_REACTIONS.save("haha");
        assertEquals("Haha left out still took a slot", 2, faces(post));
        assertEquals("the box isn't two faces wide", 16f * 1.6f,
                width(build(new GraphQLStory(), post, new Glyph("thumb"))), 0.001f);

        Settings.PREVIEW_LEFT_OUT_REACTIONS.save("like,haha,love");
        assertEquals("every face left out: the facepile keeps one blank face", 1, faces(post));

        Settings.PREVIEW_LEFT_OUT_REACTIONS.save("haha");
        LikeButtonFaces.Readers unpatched = new LikeButtonFaces.Readers(post.feedback, post.topReactions,
                post.edges, post.reactors, edge -> StoryFlag.NOT_PATCHED);
        assertEquals("a build without the reaction accessor lost a face", 3, faces(unpatched));
        Settings.PREVIEW_LEFT_OUT_REACTIONS.resetToDefault();
    }

    /** A post whose top reactions have the reaction ids [ids], each used by [used] people. */
    private static LikeButtonFaces.Readers postWithIds(String[] ids, int... used) {
        LikeButtonFaces.Readers plain = post(new int[1], used);
        List<?> edges = (List<?>) plain.edges.model(plain.topReactions.model(plain.feedback.model(new GraphQLStory())));
        java.util.Map<Object, Object> nodes = new java.util.IdentityHashMap<>();
        for (int i = 0; i < ids.length; i++) nodes.put(edges.get(i), new BaseModelWithTree(0).with("id", ids[i]));
        return new LikeButtonFaces.Readers(plain.feedback, plain.topReactions, plain.edges, plain.reactors, nodes::get);
    }

    /** A post's reads, its top reactions each used by [used] people, all of whom it counts as reactors. */
    private static LikeButtonFaces.Readers post(int[] reads, int... used) {
        int reactors = 0;
        for (int count : used) reactors += count;
        return post(reads, reactors, new boolean[used.length], used);
    }

    /**
     * A post's four reads: [reactors] people reacted to it (null for none, NOT_PATCHED for a read the
     * patch didn't fill), and its top reactions are each used by [used] people and marked for the
     * bling bar by [marked]. Counts every read of its feedback.
     */
    private static LikeButtonFaces.Readers post(int[] reads, Object reactors, boolean[] marked, int... used) {
        GraphQLFeedback feedback = new GraphQLFeedback();
        BaseModelWithTree top = new BaseModelWithTree(0);
        List<Object> edges = new ArrayList<>();
        for (int i = 0; i < used.length; i++) {
            edges.add(new BaseModelWithTree(0).with("visible_in_bling_bar", marked[i]).number("reaction_count", used[i]));
        }
        Object counted = reactors instanceof Integer ? new BaseModelWithTree(0).number("count", (Integer) reactors) : reactors;
        return new LikeButtonFaces.Readers(story -> {
            reads[0]++;
            return story instanceof GraphQLStory ? feedback : null;
        }, model -> model == feedback ? top : null, model -> model == top ? edges : null,
                model -> model == feedback ? counted : null);
    }

    /** How many faces [readers]' post was counted. */
    private static int faces(LikeButtonFaces.Readers readers) throws Exception {
        return LikeButtonFaces.facesOf(new GraphQLStory(), readers);
    }

    private static float width(Drawable faces) {
        return (float) Double.longBitsToDouble(LikeButtonFaces.widthBits(faces, 16f));
    }

    /** The Like item's builder for one post: the post first, then the icon, then its return. */
    private static Drawable build(Object story, LikeButtonFaces.Readers readers, Object icon) {
        LikeButtonFaces.pendingStory(story, readers);
        LikeButtonFaces.remember(icon, new Face());
        LikeButtonFaces.clearPending();
        return LikeButtonFaces.facesFor(icon, "12");
    }

    @Test
    public void theBoxFitsThePostsFacesAtTheSameFaceSize() {
        Settings.REACTIONS_ON_LIKE_BUTTON.save(true);
        int[] reads = new int[1];
        // 588's feed footer takes three faces, so on Home a post with three kinds of reactions shows
        // three, and a box for two squeezed them smaller than every other post's.
        int[][] posts = {{4}, {9, 2}, {9, 2, 1}, {9, 2, 1, 1}, {7, 0}, {5, 0, 3, 0, 2}};
        float[] boxes = {0.8f, 1.6f, 2.4f, 2.4f, 0.8f, 2.4f};
        Glyph[] icons = new Glyph[posts.length];
        for (int i = 0; i < posts.length; i++) {
            // Every post's icon equals every other's, as Facebook's Like icons do.
            icons[i] = new Glyph("thumb");
            Drawable faces = build(new GraphQLStory(), post(reads, posts[i]), icons[i]);
            assertEquals("the box of a post with reactions " + Arrays.toString(posts[i]),
                    16f * boxes[i], width(faces), 0.001f);
        }
        for (int i = 0; i < posts.length; i++) {
            assertEquals("a later post's count reached an earlier post's equal icon",
                    16f * boxes[i], width(LikeButtonFaces.facesFor(icons[i], "12")), 0.001f);
        }
        assertFalse("one face and two faces read as the same icon",
                build(new GraphQLStory(), post(reads, 3), new Glyph("thumb"))
                        .equals(build(new GraphQLStory(), post(reads, 3, 3), new Glyph("thumb"))));

        Glyph later = new Glyph("thumb");
        LikeButtonFaces.remember(later, new Face());
        assertEquals("an icon noted after the builder returned took a post's count",
                16f * 1.6f, width(LikeButtonFaces.facesFor(later, "12")), 0.001f);
        assertEquals("something that isn't a story got a count",
                16f * 1.6f, width(build("props", post(reads, 1), new Glyph("thumb"))), 0.001f);
        LikeButtonFaces.Readers unpatched = new LikeButtonFaces.Readers(story -> StoryFlag.NOT_PATCHED,
                model -> StoryFlag.NOT_PATCHED, model -> StoryFlag.NOT_PATCHED, model -> StoryFlag.NOT_PATCHED);
        assertEquals("an unpatched build got a count",
                16f * 1.6f, width(build(new GraphQLStory(), unpatched, new Glyph("thumb"))), 0.001f);
        assertEquals("a post nobody reacted to got a count",
                16f * 1.6f, width(build(new GraphQLStory(), post(reads), new Glyph("thumb"))), 0.001f);

        Settings.REACTIONS_ON_LIKE_BUTTON.save(false);
        int before = reads[0];
        LikeButtonFaces.pendingStory(new GraphQLStory(), post(reads, 1));
        assertEquals("a post was read with the switch off", before, reads[0]);
    }

    /**
     * #541 on the S22: a post counted three faces while its facepile drew two, leaving a gap before
     * them. Facebook's facepile only shows a reaction used by at least one in twenty of the post's
     * reactors, rounded up (588 `LX/03m0;->A02`), so the count follows the same rule.
     */
    @Test
    public void aReactionUsedByUnderOneInTwentyOfThePostsReactorsGetsNoFace() throws Exception {
        int[] reads = new int[1];
        boolean[] none = new boolean[3];
        assertEquals("a reaction used by 2 of 62 people was counted", 2, faces(post(reads, 50, 10, 2)));
        assertEquals("a reaction used by 3 of 60 people wasn't counted", 3, faces(post(reads, 60, none, 50, 7, 3)));
        assertEquals("the share isn't of the post's reactors", 2, faces(post(reads, 100, none, 80, 6, 4)));
        assertEquals("one in twenty of 100 isn't 5", 3, faces(post(reads, 100, none, 80, 6, 5)));
        assertEquals("one in twenty of 41 isn't rounded up to 3", 2, faces(post(reads, 41, none, 36, 3, 2)));
        assertEquals("a post with no reactors kept only some faces", 3, faces(post(reads, null, none, 50, 1, 1)));
        assertEquals("without the reactors read, the share isn't of its top reactions' counts", 2,
                faces(post(reads, StoryFlag.NOT_PATCHED, none, 50, 10, 2)));
        assertEquals("a reaction nobody used was counted", 2, faces(post(reads, 0, none, 0, 3, 1)));
        assertEquals("a fourth reaction over the share was counted", 3,
                faces(post(reads, 40, new boolean[4], 10, 10, 10, 10)));
    }

    /** A top reaction marked for the bling bar shows over any share, and then only the marked ones show. */
    @Test
    public void reactionsMarkedForTheBlingBarAreTheOnlyFaces() throws Exception {
        int[] reads = new int[1];
        assertEquals("unmarked reactions showed beside a marked one", 2,
                faces(post(reads, 12, new boolean[] {true, false, true}, 9, 2, 1)));
        assertEquals("a marked reaction under the share didn't show", 2,
                faces(post(reads, 1000, new boolean[] {true, true, false}, 990, 1, 9)));
        assertEquals("a marked reaction nobody used showed", 1,
                faces(post(reads, 12, new boolean[] {true, true, false}, 9, 0, 3)));
    }

    /**
     * #541 on the S22: a button with no faces in its row yet drew Facebook's thumb as tall as its
     * box, larger than the faces beside it on other posts. It's drawn at one face's size, right-aligned.
     */
    @Test
    public void theThumbIsDrawnAtOneFacesSize() {
        Settings.REACTIONS_ON_LIKE_BUTTON.save(true);
        Glyph thumb = new Glyph("thumb");
        Face glyph = new Face();
        Row post = new Row(thumb, (context, icon) -> glyph);
        post.button.setBounds(0, 0, 135, 56);
        post.button.draw(canvas);
        assertEquals("the thumb wasn't drawn", 1, glyph.drawn);
        assertEquals("the thumb isn't one face's size", new Rect(90, 5, 135, 50), glyph.getBounds());

        post.button.setBounds(0, 0, 40, 56);
        post.button.draw(canvas);
        assertEquals("a box narrower than a face didn't shrink the thumb", new Rect(0, 8, 40, 48), glyph.getBounds());
    }

    /**
     * #541 (lotslove, 2026-12-07): on a post with zero likes, and on one whose like count is hidden,
     * the Like button kept Facebook's thumb at its full size, larger than every button with a count,
     * whose thumb is drawn at one face's size. A button with no count draws it at that size too, in a
     * box one face wide, and leaves its row's faces where they are.
     */
    @Test
    public void aLikeButtonWithNoCountDrawsItsThumbAtTheSameSize() {
        Settings.REACTIONS_ON_LIKE_BUTTON.save(true);
        Glyph thumb = new Glyph("thumb");
        LikeButtonFaces.remember(thumb, new Face());
        for (String text : new String[] {"Like", "", null}) {
            Drawable plain = LikeButtonFaces.facesFor(thumb, text);
            assertTrue("a Like button reading \"" + text + "\" kept Facebook's full-size thumb", LikeButtonFaces.isFaces(plain));
            assertEquals("a Like button reading \"" + text + "\" isn't one face wide", 16f * 0.8f, width(plain), 0.001f);
            assertNotEquals("a button with no count reads as one with a count", plain, LikeButtonFaces.facesFor(thumb, "1"));
        }

        Face glyph = new Face();
        Row counted = new Row(thumb, (context, icon) -> glyph);
        counted.button.setBounds(0, 0, 135, 56);
        counted.button.draw(canvas);
        Rect withCount = new Rect(glyph.getBounds());

        // The same post's row with the button Facebook asks about while it reads Like.
        Glyph liked = new Glyph("liked");
        Face like = new Face();
        LikeButtonFaces.remember(liked, like);
        Row none = new Row();
        Drawable plain = LikeButtonFaces.facesFor(liked, "Like");
        plain.setBounds(0, 0, Math.round(56 * 0.8f), 56);
        plain.setCallback(none.buttonHost);
        plain.draw(canvas);
        assertEquals("the face on a button with no count wasn't drawn", 1, like.drawn);
        assertEquals("the face on a button with no count isn't the size a counted button draws it",
                withCount.height(), like.getBounds().height());
        assertEquals("the face on a button with no count isn't one face's size", 45, like.getBounds().width());

        // A post with a hidden count can still show faces at the end of its row: they stay there.
        none.pile.draw(canvas);
        plain.draw(canvas);
        none.pile.draw(canvas);
        assertEquals("a button with no count took its row's faces", 2, none.pile.drawn);
        assertEquals("the faces moved off the end of a row whose Like button has no count", 0, none.pile.invalidated);
    }

    /**
     * #541 (lotslove, 2026-12-13): a post with zero likes, or with its count hidden, showed
     * Facebook's plain thumb on its Like button while every counted post showed the blue Like face.
     * With Blue Like on posts with no count on, such a button draws the face its builders noted,
     * the blue Like or the viewer's own reaction, at the same one face's size. Off, it keeps the
     * thumb, and a button with a count still shows the thumb until its row's faces turn up.
     */
    @Test
    public void blueLikeOnPostsWithNoCountDrawsTheNotedFaceInsteadOfTheThumb() {
        Settings.REACTIONS_ON_LIKE_BUTTON.save(true);
        Glyph icon = new Glyph("thumb");
        Face like = new Face();
        Face thumb = new Face();
        LikeButtonFaces.Glyphs glyphs = (context, drawn) -> thumb;
        LikeButtonFaces.remember(icon, like);
        Row row = new Row();
        Rect box = new Rect(0, 0, Math.round(56 * 0.8f), 56);

        Drawable plain = LikeButtonFaces.facesDrawnWith(icon, "Like", glyphs);
        plain.setBounds(box);
        plain.setCallback(row.buttonHost);
        plain.draw(canvas);
        assertEquals("off, a button with no count didn't keep Facebook's thumb", 1, thumb.drawn);
        assertEquals("off, a button with no count drew the Like face", 0, like.drawn);

        Settings.LIKE_FACE_WITHOUT_COUNT.save(true);
        for (String text : new String[] {"Like", "", null}) {
            Drawable blue = LikeButtonFaces.facesDrawnWith(icon, text, glyphs);
            assertNotEquals("a button reading \"" + text + "\" kept the plain thumb's icon", plain, blue);
            blue.setBounds(box);
            blue.setCallback(row.buttonHost);
            int before = like.drawn;
            blue.draw(canvas);
            assertEquals("a button reading \"" + text + "\" didn't draw the Like face", before + 1, like.drawn);
            assertEquals("the Like face on a button with no count isn't one face's size", 45, like.getBounds().width());
        }
        assertEquals("a button with no count drew Facebook's thumb too", 1, thumb.drawn);

        Drawable counted = LikeButtonFaces.facesDrawnWith(icon, "12", glyphs);
        counted.setBounds(0, 0, 135, 56);
        counted.setCallback(new Row().buttonHost);
        counted.draw(canvas);
        assertEquals("a button with a count lost the thumb it shows until its row's faces turn up", 2, thumb.drawn);
    }

    /** The blue at the bottom of the blue Like drawn when Facebook has no Like face to give: Facebook's own. */
    private static final int FACEBOOK_BLUE = 0xFF0866FF;
    /** Facebook's stand-in for a reaction it has no picture of, the gray of 590's `LX/02pU;->A00`. */
    private static final int GRAY = 0xFFE8EAEE;

    /** A canvas that keeps the colors of the ovals and paths drawn on it. */
    private static final class ShapesCanvas extends Canvas {
        final List<Integer> ovals = new ArrayList<>();
        final List<Integer> paths = new ArrayList<>();

        ShapesCanvas() {
            super(Bitmap.createBitmap(60, 60, Bitmap.Config.ARGB_8888));
        }

        @Override
        public void drawOval(RectF oval, Paint paint) {
            ovals.add(paint.getColor());
        }

        @Override
        public void drawPath(Path path, Paint paint) {
            paths.add(paint.getColor());
        }
    }

    /** Facebook's face for a reaction it has no picture of, made the way 590 makes it. */
    private static ShapeDrawable grayOval() {
        ShapeDrawable gray = new ShapeDrawable(new OvalShape());
        gray.getPaint().setColor(GRAY);
        return gray;
    }

    /**
     * #541, pass 32 on the S22 (590): with Blue Like on posts with no count on, a post nobody reacted
     * to drew a flat gray disc (232, 234, 238) on its Like button. The face its builders noted is the
     * one for no reaction, and Facebook has no picture of that, so it hands back a gray oval. Such a
     * button draws Facebook's Like face instead, and when Facebook has none to give either, a blue Like
     * of its own. A post the viewer reacted to keeps that face.
     */
    @Test
    public void blueLikeOnAPostNobodyReactedToDrawsLikeInsteadOfAGrayDisc() {
        Settings.REACTIONS_ON_LIKE_BUTTON.save(true);
        Settings.LIKE_FACE_WITHOUT_COUNT.save(true);
        Glyph icon = new Glyph("nobody");
        LikeButtonFaces.remember(icon, grayOval());
        Face thumb = new Face();
        Face like = new Face();
        LikeButtonFaces.Glyphs glyphs = (context, drawn) -> thumb;
        Row row = new Row();
        Rect box = new Rect(0, 0, Math.round(56 * 0.8f), 56);

        Drawable liked = LikeButtonFaces.facesDrawnWithLike(icon, "Like", glyphs, () -> like);
        liked.setBounds(box);
        liked.setCallback(row.buttonHost);
        ShapesCanvas drawn = new ShapesCanvas();
        liked.draw(drawn);
        assertEquals("a post nobody reacted to didn't draw Facebook's Like face", 1, like.drawn);
        assertEquals("the Like face on a button with no count isn't one face's size", 45, like.getBounds().width());
        assertFalse("a post nobody reacted to drew Facebook's gray disc", drawn.ovals.contains(GRAY));
        assertEquals("the same button drawn again isn't equal, so it's swapped on every render", liked,
                LikeButtonFaces.facesDrawnWithLike(icon, "Like", glyphs, () -> like));

        // Facebook with no picture of Like either: nothing, or its gray oval again. The blue Like then.
        LikeButtonFaces.LikeFace[] missing = {() -> null, LikeButtonFacesTest::grayOval};
        for (LikeButtonFaces.LikeFace none : missing) {
            Drawable blue = LikeButtonFaces.facesDrawnWithLike(icon, "", glyphs, none);
            blue.setBounds(box);
            blue.setCallback(row.buttonHost);
            ShapesCanvas shapes = new ShapesCanvas();
            blue.draw(shapes);
            assertEquals("with no Like face to give, the button didn't draw one blue disc",
                    Arrays.asList(FACEBOOK_BLUE), shapes.ovals);
            assertEquals("the blue Like has no white thumb", Arrays.asList(Color.WHITE), shapes.paths);
        }
        assertEquals("a button with no count drew Facebook's thumb", 0, thumb.drawn);

        Glyph loved = new Glyph("loved");
        Face love = new Face();
        LikeButtonFaces.remember(loved, love);
        Drawable own = LikeButtonFaces.facesDrawnWithLike(loved, "", glyphs, () -> like);
        own.setBounds(box);
        own.setCallback(row.buttonHost);
        own.draw(new ShapesCanvas());
        assertEquals("the viewer's own reaction gave way to Like", 1, love.drawn);
        assertEquals("a post the viewer reacted to drew Like too", 1, like.drawn);
    }

    @Test
    public void facesDrawnBeforeTheirButtonMoveOnceTheButtonDraws() {
        Settings.REACTIONS_ON_LIKE_BUTTON.save(true);
        Row post = new Row();

        post.pile.draw(canvas);
        assertEquals("faces with no button in their row yet weren't drawn where they are", 1, post.pile.drawn);

        post.button.draw(canvas);
        assertEquals("the button didn't draw its row's faces", 2, post.pile.drawn);
        assertEquals("the button drew its own face over its row's faces", 0, post.face.drawn);
        assertEquals("the faces weren't asked to draw again so they leave the end of the row",
                1, post.pile.invalidated);

        post.pile.draw(canvas);
        assertEquals("the faces stayed at the end of the row", 2, post.pile.drawn);
        assertTrue("the status line doesn't count the moved faces",
                statusLine().contains(LikeButtonFaces.MOVED + " 1"));

        post.button.draw(canvas);
        assertEquals("the button stopped drawing its row's faces", 3, post.pile.drawn);
        assertEquals("the same button asked the faces to redraw again", 1, post.pile.invalidated);
    }

    @Test
    public void facesDrawnAfterTheirButtonMoveStraightAway() {
        Settings.REACTIONS_ON_LIKE_BUTTON.save(true);
        Row post = new Row();

        post.button.draw(canvas);
        assertEquals("a button with no faces in its row yet didn't draw Facebook's face", 1, post.face.drawn);

        post.pile.draw(canvas);
        assertEquals("the faces stayed at the end of the row", 0, post.pile.drawn);
        assertEquals("the button wasn't asked to redraw with its row's faces", 1, post.buttonHost.invalidations);

        post.pile.draw(canvas);
        assertEquals("the same faces asked the button to redraw again", 1, post.buttonHost.invalidations);

        post.button.draw(canvas);
        assertEquals("the button didn't draw its row's faces", 1, post.pile.drawn);
        assertEquals("the button drew its own face over its row's faces", 1, post.face.drawn);
    }

    @Test
    public void facesAreNeverDrawnLargerThanTheFacepileDrewThem() {
        Settings.REACTIONS_ON_LIKE_BUTTON.save(true);
        Row post = new Row();
        // A box taller than the 60 by 20 facepile and wide enough for it, as a post whose count of
        // faces wasn't read gets.
        post.button.setBounds(0, 0, 96, 40);
        post.pile.draw(canvas);

        ScaleCanvas drawn = new ScaleCanvas();
        post.button.draw(drawn);
        assertEquals("the button didn't draw its row's faces", 2, post.pile.drawn);
        assertEquals("the faces came out larger than the facepile drew them", 1f, drawn.scaled, 0.001f);

        // A box narrower than the facepile still shrinks them to fit.
        post.button.setBounds(0, 0, 48, 20);
        post.button.draw(drawn);
        assertEquals("the faces didn't shrink to the box", 0.8f, drawn.scaled, 0.001f);
    }

    @Test
    public void theButtonShowsFacebooksThumbUntilItsRowHasFaces() {
        Settings.REACTIONS_ON_LIKE_BUTTON.save(true);
        Glyph thumb = new Glyph("thumb");
        Face glyph = new Face();
        int[] asked = new int[1];
        Row post = new Row(thumb, (context, icon) -> {
            asked[0]++;
            assertNotNull("the glyph was drawn with no context", context);
            return icon.equals(thumb) ? glyph : null;
        });

        post.button.draw(canvas);
        post.button.draw(canvas);
        assertEquals("the button didn't show Facebook's thumb", 2, glyph.drawn);
        assertEquals("the button showed the Like face instead of the thumb", 0, post.face.drawn);
        assertEquals("the thumb was drawn again for every draw", 1, asked[0]);

        post.pile.draw(canvas);
        post.button.draw(canvas);
        assertEquals("the button didn't draw its row's faces", 1, post.pile.drawn);
        assertEquals("the thumb showed with the faces", 2, glyph.drawn);

        // An icon that isn't a glyph, like a reaction's picture, keeps the face its builders noted.
        Row reacted = new Row(new Glyph("love"), (context, icon) -> null);
        reacted.button.draw(canvas);
        assertEquals("a reaction with no glyph lost its face", 1, reacted.face.drawn);

        Row broken = new Row(thumb, (context, icon) -> {
            throw new IllegalStateException("no glyphs here");
        });
        broken.button.draw(canvas);
        assertEquals("a glyph that threw left the button empty", 1, broken.face.drawn);
        assertTrue("the throw wasn't reported", statusLine().contains("threw"));
    }

    @Test
    public void facesOnlyMoveToTheLikeButtonOfTheirOwnRow() {
        Settings.REACTIONS_ON_LIKE_BUTTON.save(true);
        Row post = new Row();
        Row other = new Row();
        post.button.draw(canvas);

        other.pile.draw(canvas);
        assertEquals("faces moved to another row's button", 1, other.pile.drawn);
        assertEquals("another row's faces redrew this button", 0, post.buttonHost.invalidations);
    }

    @Test
    public void theEndOfTheRowKeepsItsFacesUnlessTheSwitchIsOn() {
        Row post = new Row();
        post.button.draw(canvas);

        post.pile.draw(canvas);
        assertEquals("faces moved with the switch off", 1, post.pile.drawn);

        Settings.REACTIONS_ON_LIKE_BUTTON.save(true);
        PauseForTests.pause(HushfacebookPause.Reason.SWITCH);
        post.pile.draw(canvas);
        assertEquals("faces moved while paused", 2, post.pile.drawn);
        PauseForTests.resume();

        assertFalse("a comment's faces moved", PostPrompts.hideReactionPreview(post.pile, true));

        Settings.HIDE_POST_REACTIONS.save(true);
        assertTrue("Hide the reaction preview on posts no longer hides them",
                PostPrompts.hideReactionPreview(post.pile, false));
        Settings.HIDE_POST_REACTIONS.save(false);

        post.pile.draw(canvas);
        assertEquals("with the switch on, the faces stayed at the end of the row", 2, post.pile.drawn);
    }
}
