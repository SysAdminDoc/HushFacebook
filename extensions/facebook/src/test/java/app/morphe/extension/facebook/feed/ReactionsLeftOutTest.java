/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.extension.facebook.feed;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import android.graphics.Canvas;
import android.graphics.ColorFilter;
import android.graphics.PixelFormat;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.Drawable;

import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import app.morphe.extension.facebook.settings.Settings;
import app.morphe.extension.shared.SettingsContextRule;
import app.morphe.extension.shared.diagnostics.HookStatus;
import app.morphe.extension.shared.settings.HushfacebookPause;
import app.morphe.extension.shared.settings.PauseForTests;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

/**
 * Reactions to leave out of previews (#721), through the calls the patch adds: Facebook's loop over
 * a post's top reactions, its token pile and the facepile's draw, each modelled on 591's code.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 30)
public class ReactionsLeftOutTest {
    @Rule public final SettingsContextRule settingsContext = new SettingsContextRule();

    private static final String LIKE = "1635855486666999";
    private static final String LOVE = "1678524932434102";
    private static final String HAHA = "115940658764963";

    /** Facebook's reaction type: an id, and a face made fresh for each call, as 591's LX/02og does. */
    private static final class Reaction {
        final String id;

        Reaction(String id) {
            this.id = id;
        }

        /** The face getter as the patch leaves it: the face is tagged with the id before it's returned. */
        Drawable face() {
            Drawable face = new ColorDrawable();
            ReactionsLeftOut.face(face, id);
            return face;
        }
    }

    /** The type that stands for no reaction, which the loop skips. */
    private static final Reaction NONE = new Reaction("0");

    /**
     * Facebook's loop as the patch leaves it: a fresh pass first, the ask on each type, the skip of
     * the no-reaction type, and the fallback on the list it returns.
     */
    private static List<Reaction> topReactions(Reaction... top) {
        ReactionsLeftOut.passStarts();
        List<Reaction> built = new ArrayList<>();
        for (Reaction reaction : top) {
            Reaction mapped = reaction;
            if (mapped != null && ReactionsLeftOut.leaveOut(mapped, mapped.id)) mapped = NONE;
            if (mapped == NONE) continue;
            built.add(mapped);
        }
        Object first = ReactionsLeftOut.fallback(Collections.unmodifiableList(built));
        return first == null ? built : Collections.singletonList((Reaction) first);
    }

    /** The token pile: one List of faces, filled by its list setter, and a draw that asks first. */
    private static final class Pile extends Drawable {
        final List<Drawable> faces = new ArrayList<>();
        int drawn;

        void setReactions(List<Reaction> reactions) {
            faces.clear();
            for (Reaction reaction : reactions) faces.add(reaction.face());
        }

        @Override
        public void draw(Canvas canvas) {
            if (ReactionsLeftOut.blankPile(this)) return;
            drawn = faces.size();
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

    @Before
    public void start() {
        HookStatus.clear();
    }

    @After
    public void restore() {
        PauseForTests.resume();
        Settings.PREVIEW_LEFT_OUT_REACTIONS.resetToDefault();
        Settings.HIDE_POST_REACTIONS.resetToDefault();
        HookStatus.clear();
    }

    private static List<String> ids(List<Reaction> reactions) {
        List<String> ids = new ArrayList<>();
        for (Reaction reaction : reactions) ids.add(reaction.id);
        return ids;
    }

    @Test
    public void hahaLeftOutDrawsLikeAndLoveOnly() {
        Settings.PREVIEW_LEFT_OUT_REACTIONS.save("haha");
        List<Reaction> picked = topReactions(new Reaction(LIKE), new Reaction(HAHA), new Reaction(LOVE));
        assertEquals("Haha is left out and Love closes up", Arrays.asList(LIKE, LOVE), ids(picked));
        Pile pile = new Pile();
        pile.setReactions(picked);
        pile.draw(new Canvas());
        assertEquals("the pile draws Like and Love", 2, pile.drawn);
        assertFalse("the facepile draws them too", PostPrompts.hideReactionPreview(pile, false));
    }

    @Test
    public void onlyHahaLeftOutDrawsNothingButKeepsTheRow() {
        Settings.PREVIEW_LEFT_OUT_REACTIONS.save("haha");
        List<Reaction> picked = topReactions(new Reaction(HAHA));
        // Facebook drops a row, its count and its tap with it, for an empty list, so the list keeps the one face.
        assertEquals("the list keeps its one reaction, so the row and its tap stay", Collections.singletonList(HAHA), ids(picked));
        Pile pile = new Pile();
        pile.setReactions(picked);
        pile.draw(new Canvas());
        assertEquals("the pile draws nothing", 0, pile.drawn);
        assertTrue("the facepile draws nothing", PostPrompts.hideReactionPreview(pile, false));
        assertTrue("the comment facepile draws nothing", PostPrompts.hideReactionPreview(pile, true));
    }

    @Test
    public void nothingPickedOrPausedKeepsEveryReaction() {
        List<Reaction> picked = topReactions(new Reaction(LIKE), new Reaction(HAHA), new Reaction(LOVE));
        assertEquals("nothing picked: every reaction stays", Arrays.asList(LIKE, HAHA, LOVE), ids(picked));

        Settings.PREVIEW_LEFT_OUT_REACTIONS.save("haha");
        PauseForTests.pause(HushfacebookPause.Reason.SWITCH);
        Pile pile = new Pile();
        pile.setReactions(topReactions(new Reaction(HAHA)));
        pile.draw(new Canvas());
        assertEquals("paused: Haha stays and is drawn", 1, pile.drawn);
    }

    @Test
    public void storedListIsCleanedToTheListsOrder() {
        assertEquals("like,haha,angry", ReactionsLeftOut.clean(" angry,haha,nope,like,haha"));
        assertTrue(ReactionsLeftOut.isClean("love,wow"));
        assertFalse(ReactionsLeftOut.isClean("wow,love"));
        assertTrue(ReactionsLeftOut.isClean(""));
    }
}
