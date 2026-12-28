/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.extension.facebooklite.ads;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import app.morphe.extension.facebooklite.settings.LiteSettings;
import app.morphe.extension.facebooklite.settings.LiteSettingsForTests;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;

public class SponsoredLabelsTest {
    private static final int ROW_HEIGHT = 300;

    private SponsoredLabels.Tree stock;

    @Before
    public void readsTheFakeFeed() {
        stock = SponsoredLabels.tree;
        SponsoredLabels.tree = new FakeTree();
    }

    @After
    public void putsTheStubsBack() {
        SponsoredLabels.tree = stock;
        LiteSettingsForTests.reset();
    }

    @Test
    public void aPostLabelledSponsoredOrAdGoesWithEveryRowOfItsGroup() {
        Component friend = row(1, "Alice", "Lunch was great");
        Component friendPhoto = row(1);
        Component adHeader = row(2, "Shop Co", "Sponsored");
        Component adMedia = row(2);
        Component adButtons = row(2, "Like", "Comment");
        Component smallAd = row(3, "Seller", "Ad");
        Component plainWords = row(4, "Ad hoc", "Sponsored by my brother");
        Component feed = list(SponsoredLabels.FEED_LIST, friend, friendPhoto, adHeader, adMedia, adButtons, smallAd, plainWords);

        SponsoredLabels.layingOut(feed);

        for (Component ad : Arrays.asList(adHeader, adMedia, adButtons, smallAd)) {
            assertTrue("an ad's row is hidden", ad.hidden);
            assertEquals("an ad's row takes no room", 0, ad.height);
        }
        for (Component kept : Arrays.asList(friend, friendPhoto, plainWords)) {
            assertFalse("a friend's row stays", kept.hidden);
            assertEquals("a friend's row keeps its height", ROW_HEIGHT, kept.height);
        }
    }

    @Test
    public void anUpdatedRowReachesTheFeedButOtherListsAndTheSwitchOffLeaveAdsAlone() {
        Component adHeader = row(7, "Shop Co", "Sponsored");
        Component adMedia = row(7);
        Component feed = list(SponsoredLabels.FEED_LIST, row(6, "Alice"), adHeader, adMedia);
        Component elsewhere = row(8, "Shop Co", "Sponsored");
        list(12345, elsewhere);

        LiteSettingsForTests.set(LiteSettings.Toggle.HIDE_SPONSORED, false);
        SponsoredLabels.layingOut(feed);
        assertFalse("the switch off keeps the ad", adHeader.hidden);

        LiteSettingsForTests.set(LiteSettings.Toggle.HIDE_SPONSORED, true);
        SponsoredLabels.layingOut(elsewhere);
        assertFalse("a list that isn't the feed keeps its rows", elsewhere.hidden);

        // The server updated only the ad's header: its layout reaches the feed through its parent.
        SponsoredLabels.layingOut(adHeader);
        assertTrue(adHeader.hidden);
        assertTrue(adMedia.hidden);
    }

    /** A feed row of [group]: a container holding a container of [texts]. */
    private static Component row(int group, String... texts) {
        Component row = new Component(1, group, null);
        Component inner = new Component(2, 0, null);
        row.add(inner);
        for (String text : texts) inner.add(new Component(3, 0, text));
        return row;
    }

    private static Component list(int id, Component... rows) {
        Component list = new Component(id, 0, null);
        for (Component row : rows) list.add(row);
        return list;
    }

    private static final class Component {
        final int id;
        final int group;
        final String text;
        final List<Object> children = new ArrayList<>();
        Component parent;
        int height = ROW_HEIGHT;
        boolean hidden;

        Component(int id, int group, String text) {
            this.id = id;
            this.group = group;
            this.text = text;
        }

        void add(Component child) {
            child.parent = this;
            children.add(child);
        }
    }

    private static final class FakeTree implements SponsoredLabels.Tree {
        @Override
        public boolean isComponent(Object object) {
            return object instanceof Component;
        }

        @Override
        public boolean isText(Object component) {
            return ((Component) component).text != null;
        }

        @Override
        public int id(Object component) {
            return ((Component) component).id;
        }

        @Override
        public int group(Object component) {
            return ((Component) component).group;
        }

        @Override
        public int height(Object component) {
            return ((Component) component).height;
        }

        @Override
        public Object parent(Object component) {
            return ((Component) component).parent;
        }

        @Override
        public Object children(Object component) {
            return ((Component) component).children;
        }

        @Override
        public String text(Object component) {
            return ((Component) component).text;
        }

        @Override
        public void hide(Object component) {
            ((Component) component).hidden = true;
            ((Component) component).height = 0;
        }
    }
}
