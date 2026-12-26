/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.extension.facebook.reels;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;

import com.facebook.katana.immersiveactivity.ImmersiveActivity;

import org.junit.After;
import org.junit.Rule;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import app.morphe.extension.facebook.settings.Settings;
import app.morphe.extension.shared.SettingsContextRule;

/**
 * Hide reaction counts on Saved's own grid (#721). A collection 591 opens from its saved-list link,
 * with no dashboard route, is Saved too, and the native Saved page stays Saved once its filter strip
 * scrolls away, so its cards' reaction previews don't come back and go again as the grid scrolls.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 30)
public class SavedCardsTest {
    @Rule public final SettingsContextRule settingsContext = new SettingsContextRule();

    /** A horizontal list by name, as SavedChain.isList knows Facebook's. */
    static final class StripRecyclerView extends LinearLayout {
        StripRecyclerView(Context context) {
            super(context);
            setOrientation(HORIZONTAL);
        }
    }

    @After
    public void restore() {
        Settings.HIDE_POST_REACTIONS.resetToDefault();
    }

    /** A card's reaction preview: three faces and the count, under one label. */
    private static FrameLayout preview(Activity page) {
        FrameLayout preview = new FrameLayout(page);
        preview.setContentDescription("345 reactions");
        for (int i = 0; i < 3; i++) preview.addView(new ImageView(page), 16, 16);
        View count = new View(page);
        count.setContentDescription("345");
        preview.addView(count, 25, 20);
        return preview;
    }

    /** Saved's filter strip: All, Reels, Posts, Marketplace and Collections. */
    private static StripRecyclerView strip(Activity page) {
        StripRecyclerView strip = new StripRecyclerView(page);
        for (String name : new String[]{"All", "Reels", "Posts", "Marketplace", "Collections"}) {
            View chip = new View(page);
            chip.setContentDescription(name + ", tab");
            strip.addView(chip, 120, 40);
        }
        return strip;
    }

    private static void draw(Activity page) {
        page.getWindow().getDecorView().getViewTreeObserver().dispatchOnPreDraw();
    }

    @Test
    public void aCollectionOpenedFromItsSavedListLinkHidesItsReactionPreviews() {
        Settings.HIDE_POST_REACTIONS.save(true);
        Intent intent = new Intent().putExtra("key_uri", "fb://saved/list/123").putExtra("extra_list_id", "123");
        Activity page = Robolectric.buildActivity(Activity.class, intent).setup().get();
        FrameLayout content = new FrameLayout(page);
        FrameLayout preview = preview(page);
        content.addView(preview, 96, 24);
        page.setContentView(content);
        assertTrue("591's collection details aren't Saved", SavedCards.onSaved(page));
        SavedCards cards = SavedCards.watch(page);
        assertNotNull(cards);
        draw(page);
        assertEquals("the collection's reaction preview stayed", 0f, preview.getAlpha(), 0f);

        page.setIntent(new Intent().putExtra("key_uri", "fb://profile/123").putExtra("extra_list_id", "123"));
        assertFalse("a list that isn't a saved one", SavedCards.onSaved(page));
        page.setIntent(new Intent().putExtra("key_uri", "fb://saved/list/123"));
        assertFalse("a saved link without its list", SavedCards.onSaved(page));
        cards.detach();
        assertEquals(1f, preview.getAlpha(), 0f);
    }

    @Test
    public void theNativeSavedPageStaysSavedOnceItsFilterStripScrollsAway() {
        Settings.HIDE_POST_REACTIONS.save(true);
        Activity page = Robolectric.buildActivity(ImmersiveActivity.class).setup().get();
        FrameLayout content = new FrameLayout(page);
        StripRecyclerView strip = strip(page);
        content.addView(strip);
        FrameLayout preview = preview(page);
        content.addView(preview, 96, 24);
        page.setContentView(content);
        SavedCards cards = SavedCards.watch(page);
        assertNotNull(cards);
        draw(page);
        assertEquals(0f, preview.getAlpha(), 0f);

        // The grid scrolled down and the list let go of the strip's row.
        content.removeView(strip);
        draw(page);
        assertEquals("the reaction preview came back as the strip scrolled away", 0f, preview.getAlpha(), 0f);
        assertTrue(SavedCards.onSaved(page));

        // The same activity reused for another screen is no longer Saved until it shows the strip.
        page.setIntent(new Intent(page, ImmersiveActivity.class));
        draw(page);
        assertEquals(1f, preview.getAlpha(), 0f);
        assertFalse(SavedCards.onSaved(page));
        cards.detach();
    }
}
