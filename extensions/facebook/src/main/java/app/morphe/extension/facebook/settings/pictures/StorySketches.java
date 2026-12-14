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
 * The sketches of stories, on Home's row of them and open full screen, for {@link Sketches}' table. An open
 * story is drawn from a {@link Story} that says each part's color, 0 for a part left out.
 */
final class StorySketches {
    private StorySketches() {
    }

    /** Where Home's stories row starts, under the bars and the "What's on your mind?" row. */
    static final float TRAY = STATUS + TOP_BAR + TAB_BAR + 15;

    /** Home's top: the bars, the "What's on your mind?" row and the stories row as [tray] draws it. */
    private static void home(Phone p, Runnable tray) {
        p.statusBar(false);
        p.topBar(STATUS);
        p.tabBar(STATUS + TOP_BAR, false);
        p.composer(STATUS + TOP_BAR + TAB_BAR + 2, p.line);
        tray.run();
        p.feed(TRAY + 40, HEIGHT);
    }

    /** The Create story card first in the row, then the row without it. */
    static void createStory(Phone p, boolean on) {
        home(p, () -> {
            if (on) {
                p.storyCards(TRAY, 34, Phone.FACEBOOK_BLUE, p.block);
                return;
            }
            p.rect(3, TRAY, 22, TRAY + 34, 3, p.accent);
            p.circle(12.5f, TRAY + 22, 3, p.screen);
            int saved = p.clip(TRAY, TRAY + 34);
            for (int card = 1; card < 4; card++) {
                float left = 3 + card * 21;
                p.rect(left, TRAY, left + 19, TRAY + 34, 3, p.block);
                p.ring(left + 5, TRAY + 5, 3.4f, 1, Phone.FACEBOOK_BLUE);
            }
            p.unclip(saved);
        });
    }

    /** A story you've watched in its colors, then grayed. */
    static void grayWatched(Phone p, boolean on) {
        home(p, () -> {
            p.storyCards(TRAY, 34, Phone.FACEBOOK_BLUE, p.block);
            p.rect(45, TRAY, 64, TRAY + 34, 3, on ? p.bar : p.accent);
            p.ring(50, TRAY + 5, 3.4f, 1, on ? p.line : Phone.FACEBOOK_BLUE);
        });
    }

    /** The stories row as tall cards, then as round pictures. */
    static void trayCircles(Phone p, boolean on) {
        home(p, () -> {
            if (!on) {
                p.storyCards(TRAY, 34, p.accent, p.accent);
                return;
            }
            for (int story = 0; story < 5; story++) {
                float center = 10 + story * 16;
                p.ring(center, TRAY + 8, 7, 1.2f, p.accent);
                p.circle(center, TRAY + 8, 5.4f, p.block);
                p.text(center - 5, TRAY + 19, 10, p.line);
            }
        });
    }

    /** The round pictures small, then large. */
    static void traySize(Phone p, boolean on) {
        home(p, () -> {
            float radius = on ? 10 : 5;
            for (int story = 0; story < 5; story++) {
                float center = 4 + radius + story * (radius * 2 + 4);
                p.ring(center, TRAY + 2 + radius, radius, 1.2f, p.accent);
                p.circle(center, TRAY + 2 + radius, radius - 1.6f, p.block);
            }
        });
    }

    /** Names on the story cards bright, then dimmed. */
    static void dimNames(Phone p, boolean on) {
        home(p, () -> {
            p.storyCards(TRAY, 34, Phone.FACEBOOK_BLUE, p.block);
            for (int card = 0; card < 4; card++) {
                float left = 3 + card * 21;
                p.rect(left + 2, TRAY + 28, left + 17, TRAY + 33, 1.5f, p.block);
                p.text(left + 3, TRAY + 31, 11, on ? p.soft : p.accent);
            }
        });
    }

    /** What an open story shows: each part's color, 0 for a part it leaves out. Starts as Facebook draws one. */
    static final class Story {
        int progress;
        int name;
        int time;
        int follow;
        int subscribe;
        int credits;
        int eye;
        int play;
        int suggestions;
        int reply;
        int bottomBar;
        int seek;
        int seekTimes;
        int ring;
        boolean seekFaded;
        boolean dim;

        Story(Phone p) {
            progress = p.line;
            name = p.line;
            reply = p.line;
        }
    }

    /** Sets one part of an open story to a color. */
    interface StoryPart {
        void set(Story story, int color);
    }

    /** A story's part in the accent, then gone. */
    static Sketches.Drawer hide(StoryPart part) {
        return (p, on) -> {
            Story story = new Story(p);
            part.set(story, on ? 0 : p.accent);
            story(p, story);
        };
    }

    /** A story without the part, then with it in the accent. */
    static Sketches.Drawer show(StoryPart part) {
        return (p, on) -> {
            Story story = new Story(p);
            part.set(story, on ? p.accent : 0);
            story(p, story);
        };
    }

    /** An open story as [story] says. */
    static void story(Phone p, Story story) {
        p.rect(0, 0, WIDTH, HEIGHT, 0, p.block);
        p.statusBar(false);
        float top = STATUS + 2;
        if (story.progress != 0) {
            p.rect(3, top, 41, top + 1.2f, 0.6f, story.progress);
            p.rect(43, top, 81, top + 1.2f, 0.6f, p.bar);
        }
        float middle = top + 8;
        p.circle(8, middle, 3.6f, p.bar);
        if (story.ring != 0) p.ring(8, middle, 4.8f, 1, story.ring);
        p.text(14, middle - (story.credits != 0 ? 1.6f : 0), 16, story.name);
        if (story.time != 0) p.text(32, middle, 6, story.time);
        if (story.credits != 0) p.text(14, middle + 2.4f, 24, story.credits);
        if (story.follow != 0) p.rect(40, middle - 3, 52, middle + 3, 2, story.follow);
        if (story.subscribe != 0) p.rect(40, middle - 3, 56, middle + 3, 2, story.subscribe);
        if (story.eye != 0) eye(p, 64, middle, story.eye);
        FeedSketches.cross(p, 76, middle, p.line);
        p.rect(14, 44, 70, 104, 3, p.bar);
        if (story.play != 0) p.play(42, 74, 7, story.play);
        if (story.dim) p.rect(0, 0, WIDTH, HEIGHT, 0, 0x99000000);
        float bottom = HEIGHT - NAVIGATION - 3;
        if (story.seek != 0) {
            float seek = bottom - 13;
            p.seekBar(story.seekTimes != 0 ? 14 : 4, story.seekTimes != 0 ? 70 : 80, seek, 0.4f, 1.6f, story.seek);
            if (story.seekFaded) p.frost(seek + 3, seek - 3);
            if (story.seekTimes != 0) {
                p.text(3, seek, 8, story.seekTimes);
                p.text(73, seek, 8, story.seekTimes);
            }
        }
        if (story.suggestions != 0) {
            for (int chip = 0; chip < 3; chip++) p.rect(4 + chip * 26, bottom - 20, 28 + chip * 26, bottom - 14, 3, story.suggestions);
        }
        if (story.reply != 0) {
            p.outline(4, bottom - 9, 64, bottom, 4.5f, 0.8f, story.reply);
            p.circle(72, bottom - 4.5f, 2.4f, story.reply == p.line ? p.line : story.reply);
            p.circle(79, bottom - 4.5f, 2.4f, story.reply == p.line ? p.line : story.reply);
        }
        if (story.bottomBar != 0) p.rect(0, HEIGHT - NAVIGATION - 1.5f, WIDTH, HEIGHT - NAVIGATION, 0, story.bottomBar);
        p.navigationBar(false);
    }

    /** An eye: a ring with its pupil, centered on ([centerX], [centerY]). */
    private static void eye(Phone p, float centerX, float centerY, int color) {
        p.ring(centerX, centerY, 3, 0.8f, color);
        p.circle(centerX, centerY, 1.2f, color);
    }

    /** Stories turning like a cube to the next person, then sliding flat. */
    static void flatSlide(Phone p, boolean on) {
        p.rect(0, 0, WIDTH, HEIGHT, 0, p.screen);
        if (on) {
            p.rect(-30, 10, 38, HEIGHT - 10, 3, p.accent);
            p.rect(42, 10, 110, HEIGHT - 10, 3, p.block);
            return;
        }
        p.rect(0, 22, 36, HEIGHT - 22, 3, p.accent);
        p.rect(38, 8, WIDTH, HEIGHT - 8, 3, p.block);
        p.text(44, 20, 20, p.line);
    }

    /** A zoomed photo with the screen around it as it was, then darkened. */
    static void pinchDim(Phone p, boolean on) {
        FeedSketches.home(p, new FeedSketches.Post(p));
        if (on) p.rect(0, 0, WIDTH, HEIGHT, 0, 0xb0000000);
        p.rect(-6, 46, 90, 112, 0, p.accent);
    }

    /** A story's seek bar solid, then faded until you touch it. */
    static void seekBarFade(Phone p, boolean on) {
        Story story = new Story(p);
        story.seek = p.accent;
        story.seekFaded = on;
        story(p, story);
    }

    /** A feed post's picture in a story ring, then without it. */
    static void feedStoryRings(Phone p, boolean on) {
        FeedSketches.Post post = new FeedSketches.Post(p);
        post.storyRing = on ? 0 : p.accent;
        FeedSketches.home(p, post);
    }

    /** A comment's picture in a story ring, then without it. */
    static void commentStoryRings(Phone p, boolean on) {
        FeedSketches.Comments comments = new FeedSketches.Comments(p);
        comments.storyRing = on ? 0 : p.accent;
        FeedSketches.comments(p, comments);
    }
}
