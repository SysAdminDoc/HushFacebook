/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.extension.facebook.settings.pictures;

import static app.morphe.extension.facebook.settings.pictures.PicturePair.Phone.HEIGHT;
import static app.morphe.extension.facebook.settings.pictures.PicturePair.Phone.NAVIGATION;
import static app.morphe.extension.facebook.settings.pictures.PicturePair.Phone.STATUS;
import static app.morphe.extension.facebook.settings.pictures.PicturePair.Phone.TAB_BAR;
import static app.morphe.extension.facebook.settings.pictures.PicturePair.Phone.TOP_BAR;
import static app.morphe.extension.facebook.settings.pictures.PicturePair.Phone.WIDTH;

import app.morphe.extension.facebook.settings.pictures.PicturePair.Phone;

/**
 * The sketches of Facebook's look: the bars and the see-through ones, the rounded and glass tab bar, the
 * colors and dark modes, banners and big screens, and the settings' own look, for {@link Sketches}' table.
 */
final class GlassSketches {
    private GlassSketches() {
    }

    /** The top of a tab bar at the bottom, over the gesture line. */
    static final float TABS = HEIGHT - NAVIGATION - TAB_BAR;
    /** The rounded tab bar's floating pill. */
    static final float PILL_TOP = HEIGHT - NAVIGATION - 18;
    static final float PILL_BOTTOM = HEIGHT - NAVIGATION - 4;

    /** Home with the feed down to the bottom and the rounded tab bar floating over it, [side] in from each edge. */
    private static void roundedHome(Phone p, float side, float top, float bottom, float round, boolean changed) {
        p.statusBar(false);
        p.topBar(STATUS);
        p.feed(STATUS + TOP_BAR + 1, HEIGHT);
        p.pill(side, top, WIDTH - side, bottom, round, changed, Phone.ALL_TABS);
        p.navigationBar(false);
    }

    /** The flat tab bar along the bottom, then the rounded one floating over the feed. */
    static void roundedTabBar(Phone p, boolean on) {
        if (on) {
            roundedHome(p, 6, PILL_TOP, PILL_BOTTOM, 7, true);
            return;
        }
        p.homeTabsBelow();
        p.tabBar(TABS, p.soft, p.accent);
    }

    /** The rounded tab bar narrow, then wide. */
    static void tabBarWidth(Phone p, boolean on) {
        roundedHome(p, on ? 2 : 16, PILL_TOP, PILL_BOTTOM, 7, true);
    }

    /** The rounded tab bar trimmed low, then tall. */
    static void tabBarHeight(Phone p, boolean on) {
        float tall = on ? 20 : 10;
        roundedHome(p, 6, PILL_BOTTOM - tall, PILL_BOTTOM, 5, true);
    }

    /** The rounded tab bar solid, then glass with the feed showing through it. */
    static void glassTabBar(Phone p, boolean on) {
        p.statusBar(false);
        p.topBar(STATUS);
        p.feed(STATUS + TOP_BAR + 1, HEIGHT);
        if (on) {
            p.glass(6, PILL_TOP, WIDTH - 6, PILL_BOTTOM, 7);
            p.outline(6, PILL_TOP, WIDTH - 6, PILL_BOTTOM, 7, 0.7f, p.accent);
            p.tabs(6, WIDTH - 6, (PILL_TOP + PILL_BOTTOM) / 2f, Phone.ALL_TABS, p.accent, -1, 0);
        } else {
            p.pill(6, PILL_TOP, WIDTH - 6, PILL_BOTTOM, 7, true, Phone.ALL_TABS);
        }
        p.navigationBar(false);
    }

    /** A tap opening Home, then a finger slid along the tab bar to the fourth tab, which opened on the way. */
    static void slideTabBar(Phone p, boolean on) {
        p.statusBar(false);
        p.topBar(STATUS);
        p.feed(STATUS + TOP_BAR + 1, TABS);
        p.rect(0, TABS, WIDTH, HEIGHT - NAVIGATION, 0, p.bar);
        float slot = WIDTH / 6f;
        float middle = TABS + TAB_BAR / 2f;
        int reached = on ? 3 : 0;
        if (on) {
            // The finger's path from Home along the bar.
            p.rect(slot * 0.5f, middle + 4, slot * (reached + 0.5f), middle + 5, 0.5f,
                    (p.accent & 0x00ffffff) | 0x80000000);
        }
        p.tabs(0, WIDTH, middle, Phone.ALL_TABS, p.line, reached, p.accent);
        p.rect(slot * reached + 2, TABS + TAB_BAR - 1, slot * (reached + 1) - 2, TABS + TAB_BAR, 0, p.accent);
        p.circle(slot * (reached + 0.5f), middle + 4.5f, 2.5f, (p.accent & 0x00ffffff) | 0x90000000);
        p.navigationBar(false);
    }

    /** Solid top and tab bars, then see-through ones with the feed under them. */
    static void seeThroughBars(Phone p, boolean on) {
        p.statusBar(false);
        if (on) {
            p.feed(STATUS, HEIGHT);
            p.glass(STATUS, STATUS + TOP_BAR);
            p.topBar(STATUS, p.accent, p.accent, p.accent, p.accent);
            p.glass(TABS, HEIGHT - NAVIGATION);
            p.tabs(0, WIDTH, TABS + TAB_BAR / 2f, Phone.ALL_TABS, p.accent, -1, 0);
        } else {
            p.rect(0, STATUS, WIDTH, STATUS + TOP_BAR, 0, p.soft);
            p.topBar(STATUS, p.accent, p.accent, p.accent, p.accent);
            p.feed(STATUS + TOP_BAR, TABS);
            p.tabBar(TABS, p.soft, p.accent);
        }
        p.navigationBar(false);
    }

    /** See-through bars keeping little of their color, then most of it. */
    static void barOpacity(Phone p, boolean on) {
        p.statusBar(false);
        p.feed(STATUS, HEIGHT);
        int alpha = on ? 0xe0000000 : 0x50000000;
        p.rect(0, STATUS, WIDTH, STATUS + TOP_BAR, 0, (p.accent & 0x00ffffff) | alpha);
        p.topBar(STATUS);
        p.rect(0, TABS, WIDTH, HEIGHT - NAVIGATION, 0, (p.accent & 0x00ffffff) | alpha);
        p.tabs(0, WIDTH, TABS + TAB_BAR / 2f, Phone.ALL_TABS, p.line, -1, 0);
        p.navigationBar(false);
    }

    /** See-through bars over a sharp feed, then blurring it. */
    static void barBlur(Phone p, boolean on) {
        p.statusBar(false);
        p.feed(STATUS, HEIGHT);
        if (on) {
            p.frost(STATUS + TOP_BAR, STATUS + TOP_BAR + 10);
            p.frost(TABS, TABS - 10);
            p.glass(STATUS, STATUS + TOP_BAR);
            p.glass(TABS, HEIGHT - NAVIGATION);
        } else {
            p.rect(0, STATUS, WIDTH, STATUS + TOP_BAR, 0, (p.accent & 0x00ffffff) | 0x60000000);
            p.rect(0, TABS, WIDTH, HEIGHT - NAVIGATION, 0, (p.accent & 0x00ffffff) | 0x60000000);
        }
        p.topBar(STATUS);
        p.tabs(0, WIDTH, TABS + TAB_BAR / 2f, Phone.ALL_TABS, p.line, -1, 0);
        p.navigationBar(false);
    }

    /** The feed starting under the status bar, then running on behind it. */
    static void feedBehindStatusBar(Phone p, boolean on) {
        if (on) {
            p.feed(0, HEIGHT);
            p.tint(0, STATUS);
            p.statusBar(false);
        } else {
            p.statusBar(true);
            p.feed(STATUS, HEIGHT);
        }
    }

    /** The status bar over Facebook, then gone, the screen to the top. */
    static void hideStatusBar(Phone p, boolean on) {
        float top = on ? 0 : STATUS;
        if (!on) p.statusBar(true);
        p.topBar(top);
        p.tabBar(top + TOP_BAR, false);
        p.feed(top + TOP_BAR + TAB_BAR + 2, HEIGHT);
    }

    /** With the status bar hidden, a reel up under the camera, then stopping below it. */
    static void reelsBelowCamera(Phone p, boolean on) {
        float top = on ? STATUS : 0;
        p.rect(0, 0, WIDTH, HEIGHT, 0, 0xFF000000);
        p.rect(0, top, WIDTH, HEIGHT, 0, p.accent);
        // The camera's punch hole.
        p.rect(WIDTH / 2f - 4, STATUS / 2f - 4, WIDTH / 2f + 4, STATUS / 2f + 4, 4, 0xFF3A3B3C);
    }

    /** The Reels tab's bars dark in light mode, then light like the other tabs. */
    static void lightReelsBars(Phone p, boolean on) {
        int bars = on ? 0xFFF0F2F5 : 0xFF18191A;
        p.rect(0, 0, WIDTH, HEIGHT, 0, p.block);
        p.rect(0, 0, WIDTH, STATUS + TOP_BAR, 0, bars);
        p.rect(0, TABS, WIDTH, HEIGHT, 0, bars);
        p.rect(0, STATUS + TOP_BAR - 1, WIDTH, STATUS + TOP_BAR, 0, p.accent);
        p.rect(0, TABS, WIDTH, TABS + 1, 0, p.accent);
        p.tabs(0, WIDTH, TABS + TAB_BAR / 2f, Phone.ALL_TABS, on ? 0xFF65676B : 0xFFB0B3B8, -1, 0);
    }

    /** In dark mode, a dark tab bar, then a light one. */
    static void lightTabBarInDark(Phone p, boolean on) {
        p.homeTabsBelow();
        p.rect(0, TABS, WIDTH, HEIGHT - NAVIGATION, 0, on ? 0xFFF0F2F5 : 0xFF242526);
        p.rect(0, TABS, WIDTH, TABS + 1, 0, p.accent);
        p.tabs(0, WIDTH, TABS + TAB_BAR / 2f, Phone.ALL_TABS, on ? 0xFF65676B : 0xFFB0B3B8, -1, 0);
    }

    /** Facebook in light mode, then made dark. */
    static void forceDarkMode(Phone p, boolean on) {
        p.rect(0, 0, WIDTH, HEIGHT, 0, on ? 0xFF18191A : 0xFFF0F2F5);
        p.outline(0, 0, WIDTH, HEIGHT, 0, 2, p.accent);
        p.home(HEIGHT);
    }

    /** Dark mode in Facebook's dark gray, then black. */
    static void amoledBlack(Phone p, boolean on) {
        p.rect(0, 0, WIDTH, HEIGHT, 0, on ? 0xFF000000 : 0xFF242526);
        p.outline(0, 0, WIDTH, HEIGHT, 0, 2, p.accent);
        p.home(HEIGHT);
    }

    /** The page behind the feed black, then the color picked. */
    static void amoledBackground(Phone p, boolean on) {
        p.rect(0, 0, WIDTH, HEIGHT, 0, on ? p.soft : 0xFF000000);
        p.home(HEIGHT);
    }

    /** The light page white, then the color picked. */
    static void lightBackground(Phone p, boolean on) {
        p.rect(0, 0, WIDTH, HEIGHT, 0, on ? p.soft : 0xFFFFFFFF);
        p.home(HEIGHT);
    }

    /** Cards raised off the black page, then flat on it. */
    static void flatCards(Phone p, boolean on) {
        p.statusBar(false);
        p.topBar(STATUS);
        p.tabBar(STATUS + TOP_BAR, false);
        for (float card = FeedSketches.FEED_TOP; card < HEIGHT; card += 46) {
            p.rect(on ? 0 : 3, card, on ? WIDTH : WIDTH - 3, card + 42, on ? 0 : 4, on ? p.screen : p.soft);
            p.circle(9, card + 7, 4, p.block);
            p.text(16, card + 6, 22, p.line);
            p.rect(on ? 0 : 3, card + 13, on ? WIDTH : WIDTH - 3, card + 36, 0, p.block);
            if (on) p.outline(0, card, WIDTH, card + 42, 0, 0.6f, p.accent);
        }
    }

    /** Posts running together on the black page, then a thin line between them. */
    static void feedGaps(Phone p, boolean on) {
        p.statusBar(false);
        p.topBar(STATUS);
        p.tabBar(STATUS + TOP_BAR, false);
        for (float card = FeedSketches.FEED_TOP; card < HEIGHT; card += 40) {
            p.circle(8, card + 6, 3.6f, p.block);
            p.text(15, card + 5, 22, p.line);
            p.text(4, card + 14, 60, p.line);
            p.text(4, card + 18, 44, p.line);
            p.buttons(card + 30, new int[]{p.line, p.line, p.line});
            if (on) p.rect(0, card + 37, WIDTH, card + 38, 0, p.accent);
        }
    }

    /** Facebook's blue on its buttons and links, then the color picked. */
    static void accentColor(Phone p, boolean on) {
        int blue = on ? p.picked : Phone.FACEBOOK_BLUE;
        p.statusBar(false);
        p.topBar(STATUS, blue, p.line, p.line, p.line);
        p.rect(0, STATUS + TOP_BAR, WIDTH, STATUS + TOP_BAR + TAB_BAR, 0, p.bar);
        p.tabs(0, WIDTH, STATUS + TOP_BAR + TAB_BAR / 2f, Phone.ALL_TABS, p.line, Phone.HOME, blue);
        p.rect(2, STATUS + TOP_BAR + TAB_BAR - 1, WIDTH / 6f - 2, STATUS + TOP_BAR + TAB_BAR, 0, blue);
        FeedSketches.Post post = new FeedSketches.Post(p);
        post.like = blue;
        post.link = blue;
        post.subscribe = blue;
        FeedSketches.post(p, post, FeedSketches.FEED_TOP);
    }

    /** The Material You theme off, Facebook's blue, then the wallpaper's colors on the bars and buttons. */
    static void materialYou(Phone p, boolean on) {
        int tone = on ? p.accent : Phone.FACEBOOK_BLUE;
        p.statusBar(false);
        if (on) p.rect(0, 0, WIDTH, HEIGHT, 0, p.soft);
        p.topBar(STATUS, tone, p.line, p.line, p.line);
        p.tabs(0, WIDTH, STATUS + TOP_BAR + TAB_BAR / 2f, Phone.ALL_TABS, p.line, Phone.HOME, tone);
        FeedSketches.Post post = new FeedSketches.Post(p);
        post.like = tone;
        post.subscribe = tone;
        FeedSketches.post(p, post, FeedSketches.FEED_TOP);
    }

    /** The red count on the tabs, then the color picked. */
    static void badgeColor(Phone p, boolean on) {
        p.home(HEIGHT);
        int color = on ? p.picked : Phone.FACEBOOK_RED;
        float middle = STATUS + TOP_BAR + 3;
        for (int tab : new int[]{2, 4, 5}) p.badge(WIDTH / 6f * (tab + 0.5f) + 3, middle, color);
        p.badge(79, STATUS + 3, color);
    }

    /** The wordmark in Facebook's blue, then the color picked. */
    static void logoColor(Phone p, boolean on) {
        p.statusBar(false);
        p.topBar(STATUS, on ? p.picked : Phone.FACEBOOK_BLUE, p.line, p.line, p.line);
        p.tabBar(STATUS + TOP_BAR, false);
        p.feed(FeedSketches.FEED_TOP, HEIGHT);
    }

    /** The open tab in Facebook's blue, then the color picked. */
    static void tabColor(Phone p, boolean on) {
        int color = on ? p.picked : Phone.FACEBOOK_BLUE;
        p.statusBar(false);
        p.topBar(STATUS);
        p.rect(0, STATUS + TOP_BAR, WIDTH, STATUS + TOP_BAR + TAB_BAR, 0, p.bar);
        p.tabs(0, WIDTH, STATUS + TOP_BAR + TAB_BAR / 2f, Phone.ALL_TABS, p.line, Phone.HOME, color);
        p.rect(2, STATUS + TOP_BAR + TAB_BAR - 1, WIDTH / 6f - 2, STATUS + TOP_BAR + TAB_BAR, 0, color);
        p.feed(FeedSketches.FEED_TOP, HEIGHT);
    }

    /** The top bar in the page's color, then the color picked, or the two colors picked as a fade when [fade]. */
    static Sketches.Drawer topBarColor(boolean fade) {
        return (p, on) -> {
            p.statusBar(false);
            p.feed(FeedSketches.FEED_TOP, HEIGHT);
            float bottom = STATUS + TOP_BAR + TAB_BAR;
            if (!on) {
                p.rect(0, 0, WIDTH, bottom, 0, p.screen);
            } else if (fade) {
                p.rect(0, 0, WIDTH / 2f, bottom, 0, p.accent);
                p.rect(WIDTH / 2f, 0, WIDTH, bottom, 0, p.picked);
            } else {
                p.rect(0, 0, WIDTH, bottom, 0, p.accent);
            }
            p.statusBar(false);
            p.topBar(STATUS);
            p.tabs(0, WIDTH, STATUS + TOP_BAR + TAB_BAR / 2f, Phone.ALL_TABS, p.line, -1, 0);
        };
    }

    /** A banner over the feed, then the feed without it. */
    static void banner(Phone p, boolean on) {
        p.statusBar(false);
        p.topBar(STATUS);
        p.tabBar(STATUS + TOP_BAR, false);
        float top = FeedSketches.FEED_TOP;
        if (!on) {
            p.rect(0, top, WIDTH, top + 10, 0, p.accent);
            p.text(5, top + 5, 40, p.screen);
            top += 12;
        }
        p.feed(top, HEIGHT);
    }

    /** On a big screen, the feed stretched across it, then in a column in its middle. */
    static void centerFeed(Phone p, boolean on) {
        p.statusBar(false);
        p.topBar(STATUS);
        float left = on ? 16 : 0;
        float right = on ? WIDTH - 16 : WIDTH;
        for (float top = FeedSketches.FEED_TOP; top < HEIGHT; top += 44) {
            p.circle(left + 5, top + 5, 3, p.block);
            p.text(left + 10, top + 4, 18, p.line);
            p.rect(left, top + 10, right, top + 36, 0, p.accent);
        }
    }

    /** On a big screen, Facebook's tabs in a rail down the side, then in the phone's tab bar. */
    static void phoneLayout(Phone p, boolean on) {
        p.statusBar(false);
        if (on) {
            p.topBar(STATUS);
            p.tabBar(STATUS + TOP_BAR, p.soft, p.accent);
            p.feed(FeedSketches.FEED_TOP, HEIGHT);
            return;
        }
        p.rect(0, STATUS, 14, HEIGHT, 0, p.soft);
        for (int tab = 0; tab < 6; tab++) p.tab(tab, 7, STATUS + 10 + tab * 14, p.accent);
        int saved = p.clip(STATUS, HEIGHT);
        for (float top = STATUS + 4; top < HEIGHT; top += 44) {
            p.circle(21, top + 5, 3, p.block);
            p.text(26, top + 4, 18, p.line);
            p.rect(16, top + 10, WIDTH, top + 36, 0, p.block);
        }
        p.unclip(saved);
    }

    /** Facebook's text at one size, then larger. */
    static void textSize(Phone p, boolean on) {
        float scale = on ? 1.4f : 0.8f;
        p.statusBar(false);
        p.topBar(STATUS);
        p.tabBar(STATUS + TOP_BAR, false);
        float top = FeedSketches.FEED_TOP;
        p.circle(8, top + 7, 4, p.block);
        p.rect(15, top + 5 - 1.2f * scale, 15 + 22 * scale, top + 5 + 1.2f * scale, 1.2f, p.accent);
        float y = top + 16;
        for (int line = 0; line < 3; line++) {
            p.rect(4, y - 1.2f * scale, 4 + (line == 2 ? 30 : 46) * scale, y + 1.2f * scale, 1.2f, p.accent);
            y += 4.5f * scale;
        }
        p.rect(0, y, WIDTH, y + 26, 0, p.block);
        p.buttons(y + 32, new int[]{p.line, p.line, p.line});
    }

    /** A logo or picture behind the top bar, [part] drawing it in [color] when [on]. */
    static Sketches.Drawer header(int part) {
        return (p, on) -> {
            p.statusBar(false);
            if (on && part == 0) {
                p.rect(0, 0, WIDTH, STATUS + TOP_BAR, 0, p.accent);
                p.statusBar(false);
            }
            int logo = part == 1 ? 0 : (on && part == 0 ? p.screen : Phone.FACEBOOK_BLUE);
            p.topBar(STATUS, logo, p.line, p.line, p.line);
            if (part == 1) {
                if (on) p.circle(9, STATUS + TOP_BAR / 2f, 4.5f, p.accent);
                else p.rect(5, STATUS + TOP_BAR / 2f - 1.8f, 29, STATUS + TOP_BAR / 2f + 1.8f, 1.8f, p.accent);
            }
            p.tabBar(STATUS + TOP_BAR, false);
            if (part != 2) {
                p.feed(FeedSketches.FEED_TOP, HEIGHT);
                return;
            }
            // The Home feed picture shows in the gaps between posts.
            p.rect(0, FeedSketches.FEED_TOP, WIDTH, HEIGHT, 0, on ? p.accent : p.bar);
            int saved = p.clip(FeedSketches.FEED_TOP, HEIGHT);
            for (float post = FeedSketches.FEED_TOP + 3; post < HEIGHT; post += Phone.POST + 6) {
                p.rect(0, post, WIDTH, post + Phone.POST, 0, p.screen);
                p.post(post);
            }
            p.unclip(saved);
        };
    }

    // The settings' own look.

    /** Every switch's description under its title, then behind a "?" at its end. */
    static void descriptionsBehindInfo(Phone p, boolean on) {
        p.statusBar(false);
        float top = STATUS + 6;
        for (int card = 0; card < 3; card++) {
            p.settingsCard(top, 3, !on, p.line);
            if (on) {
                for (int row = 0; row < 3; row++) {
                    float middle = top + row * 9 + 4.5f;
                    p.circle(44, middle, 2, p.accent);
                }
            } else {
                for (int row = 0; row < 3; row++) p.text(10, top + row * 13 + 6.5f + 2.4f, 44, p.accent);
            }
            top += on ? 34 : 46;
        }
    }

    /** The categories as a list, then as a grid of tiles. */
    static void categoryGrid(Phone p, boolean on) {
        p.statusBar(false);
        float top = STATUS + 6;
        if (!on) {
            p.rect(5, top, WIDTH - 5, top + 96, 4, p.block);
            for (int row = 0; row < 8; row++) {
                float middle = top + row * 12 + 6;
                p.rect(9, middle - 3, 15, middle + 3, 1.5f, p.accent);
                p.text(19, middle, 30, p.line);
            }
            return;
        }
        for (int tile = 0; tile < 8; tile++) {
            float left = tile % 2 == 0 ? 5 : 43;
            float upper = top + (tile / 2) * 24;
            p.rect(left, upper, left + 36, upper + 22, 4, p.block);
            p.rect(left + 4, upper + 4, left + 11, upper + 11, 1.5f, p.accent);
            p.text(left + 4, upper + 16, 22, p.line);
        }
    }

    /** A category opening in place under its row, then on a page of its own. */
    static void categoryOwnPage(Phone p, boolean on) {
        p.statusBar(false);
        float top = STATUS + 6;
        if (on) {
            p.circle(6, top, 2, p.line);
            p.rect(30, top + 4, 38, top + 12, 2, p.accent);
            p.text(41, top + 8, 18, p.accent);
            p.settingsCard(top + 18, 6, false, p.line);
            return;
        }
        p.rect(5, top, WIDTH - 5, top + 12, 4, p.block);
        p.rect(9, top + 3, 15, top + 9, 1.5f, p.accent);
        p.text(19, top + 6, 30, p.line);
        p.chevronDown(72, top + 8, p.line);
        p.settingsCard(top + 14, 4, false, p.line);
        p.outline(5, top + 14, WIDTH - 5, top + 50, 4, 0.8f, p.accent);
        p.settingsCard(top + 54, 3, false, p.line);
    }
}
