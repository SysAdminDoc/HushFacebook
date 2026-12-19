/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.extension.facebook.settings.pictures;

import static app.morphe.extension.facebook.settings.pictures.PicturePair.Phone.HEIGHT;
import static app.morphe.extension.facebook.settings.pictures.PicturePair.Phone.NAVIGATION;
import static app.morphe.extension.facebook.settings.pictures.PicturePair.Phone.STATUS;
import static app.morphe.extension.facebook.settings.pictures.PicturePair.Phone.WIDTH;

import app.morphe.extension.facebook.settings.pictures.PicturePair.Phone;

/**
 * The sketches of reels and videos, for {@link Sketches}' table. A reel is drawn from a {@link Reel} and a feed
 * video from a {@link Video}, each saying every part's color, 0 for a part left out, so a row that hides or adds
 * one part is one line: {@link #hide}, {@link #show}, {@link #hideOnVideo} or {@link #showOnVideo}.
 */
final class ReelSketches {
    private ReelSketches() {
    }

    /** Where a reel's author and caption end, over the progress bar. */
    static final float OVER = HEIGHT - NAVIGATION - 6;

    /** What a reel shows: each part's color, 0 for a part it leaves out. Starts as Facebook draws a reel. */
    static final class Reel {
        int video;
        int title;
        int chips;
        int searchPill;
        int back;
        int topButtons;
        int cast;
        int sound;
        int minutes;
        int like;
        int comment;
        int repost;
        int share;
        int save;
        int whatsapp;
        int download;
        int clean;
        int more;
        int counts;
        int circles;
        int avatar;
        int name;
        int follow;
        int subscribe;
        int social;
        int date;
        int caption;
        int hashtags;
        int audio;
        int aiLabel;
        int support;
        int newForYou;
        int slow;
        int upNext;
        int fullScreen;
        int skip;
        int lockHint;
        int popup;
        int progress;
        int tabBar;
        int boxes;
        boolean squareAvatar;
        boolean speakerAboveMenu;
        boolean dateAfterCaption;
        boolean fullName;
        boolean softBoxes;
        boolean letterboxed;
        boolean landscape;
        boolean thickProgress;
        float avatarSize = 1;
        float textSize = 1;
        int captionLines = 2;
        boolean folded;

        Reel(Phone p) {
            video = p.block;
            title = p.line;
            topButtons = p.line;
            like = p.line;
            comment = p.line;
            share = p.line;
            more = p.line;
            counts = p.line;
            avatar = p.bar;
            name = p.line;
            caption = p.line;
            audio = p.line;
            progress = p.line;
        }
    }

    /** Sets one part of a reel to a color. */
    interface ReelPart {
        void set(Reel reel, int color);
    }

    /** A reel's part in the accent, then gone. */
    static Sketches.Drawer hide(ReelPart part) {
        return (p, on) -> {
            Reel reel = new Reel(p);
            part.set(reel, on ? 0 : p.accent);
            reel(p, reel);
        };
    }

    /** A reel without the part, then with it in the accent. */
    static Sketches.Drawer show(ReelPart part) {
        return (p, on) -> {
            Reel reel = new Reel(p);
            part.set(reel, on ? p.accent : 0);
            reel(p, reel);
        };
    }

    /** A reel on the Reels tab as [reel] says. */
    static void reel(Phone p, Reel reel) {
        if (reel.letterboxed) {
            p.rect(0, 0, WIDTH, HEIGHT, 0, p.screen);
            p.rect(0, 40, WIDTH, 120, 0, reel.video);
        } else if (reel.landscape) {
            p.rect(0, 0, WIDTH, HEIGHT, 0, p.screen);
            p.rect(0, 58, WIDTH, 106, 0, reel.video);
        } else {
            p.rect(0, 0, WIDTH, HEIGHT, 0, reel.video);
        }
        p.statusBar(false);
        float top = STATUS + 6;
        float left = 4;
        if (reel.back != 0) {
            p.circle(5, top, 2, reel.back);
            left = 10;
        }
        if (reel.title != 0) p.rect(left, top - 1.8f, left + 16, top + 1.8f, 1.8f, reel.title);
        if (reel.chips != 0) {
            p.rect(left + 19, top - 3, left + 31, top + 3, 3, reel.chips);
            p.rect(left + 33, top - 3, left + 45, top + 3, 3, reel.chips);
        }
        if (reel.minutes != 0) p.rect(left + 19, top - 2.5f, left + 31, top + 2.5f, 2.5f, reel.minutes);
        if (reel.searchPill != 0) p.rect(52, top - 3, 66, top + 3, 3, reel.searchPill);
        if (reel.cast != 0) p.ring(62, top, 2.4f, 0.8f, reel.cast);
        if (reel.topButtons != 0) {
            p.circle(72, top, 2, reel.topButtons);
            p.circle(79, top, 2, reel.topButtons);
        }
        if (reel.sound != 0 && !reel.speakerAboveMenu) p.circle(77, top + 9, 2.2f, reel.sound);
        if (reel.lockHint != 0) p.rect(24, top + 10, 60, top + 16, 3, reel.lockHint);
        if (reel.popup != 0) p.rect(28, 40, 56, 47, 3.5f, reel.popup);
        if (reel.slow != 0) p.rect(14, 78, 70, 86, 3, reel.slow);
        if (reel.skip != 0) {
            p.circle(18, 82, 8, reel.skip);
            p.text(14, 82, 8, p.screen);
        }
        if (reel.fullScreen != 0) p.rect(26, 110, 58, 116, 3, reel.fullScreen);
        // The buttons down the end side, from the top.
        int[] column = {reel.speakerAboveMenu ? reel.sound : 0, reel.like, reel.comment, reel.repost, reel.share,
                reel.save, reel.whatsapp, reel.download, reel.clean, reel.more};
        int buttons = 0;
        for (int color : column) if (color != 0) buttons++;
        float y = OVER - 6 - (buttons - 1) * 10;
        for (int at = 0; at < column.length; at++) {
            int color = column[at];
            if (color == 0) continue;
            if (reel.circles != 0) p.circle(77, y, 3.6f, reel.circles);
            p.circle(77, y, 2.4f, color);
            // The speaker and the menu button have no count.
            boolean counted = at != 0 && at != column.length - 1;
            if (reel.counts != 0 && counted) p.text(74.5f, y + 4.4f, 5, reel.counts);
            y += 10;
        }
        // The author, the caption and the lines round them at the bottom start.
        float boxTop = OVER - 30;
        if (reel.boxes != 0) {
            p.shade(2, boxTop, 66, OVER + 3, reel.softBoxes);
            if (!reel.softBoxes) p.outline(2, boxTop, 66, OVER + 3, 2, 0.8f, reel.boxes);
        }
        if (reel.aiLabel != 0) p.rect(4, OVER - 44, 18, OVER - 40, 2, reel.aiLabel);
        if (reel.support != 0) p.rect(20, OVER - 44, 40, OVER - 40, 2, reel.support);
        if (reel.newForYou != 0) p.rect(4, OVER - 44, 26, OVER - 40, 2, reel.newForYou);
        if (reel.social != 0) p.text(4, OVER - 35, 34, reel.social);
        float author = OVER - 27;
        float radius = 2.8f * reel.avatarSize;
        if (reel.avatar != 0) {
            if (reel.squareAvatar) p.rect(4, author - radius, 4 + radius * 2, author + radius, radius * 0.35f, reel.avatar);
            else p.circle(4 + radius, author, radius, reel.avatar);
        }
        float nameLeft = reel.avatar != 0 ? 7 + radius * 2 : 4;
        float nameWide = reel.fullName ? 40 : 18;
        p.rect(nameLeft, author - 1.2f * reel.textSize, nameLeft + nameWide, author + 1.2f * reel.textSize, 1.2f,
                reel.name);
        float after = nameLeft + nameWide + 2;
        if (reel.follow != 0) {
            p.rect(after, author - 2.5f, after + 10, author + 2.5f, 2, reel.follow);
            after += 12;
        }
        if (reel.subscribe != 0) p.rect(after, author - 2.5f, after + 12, author + 2.5f, 2, reel.subscribe);
        float line = OVER - 20;
        if (reel.date != 0 && !reel.dateAfterCaption) {
            p.text(4, line, 12, reel.date);
            line += 4.5f;
        }
        for (int at = 0; at < reel.captionLines; at++) {
            boolean last = at == reel.captionLines - 1;
            p.rect(4, line - 1.2f * reel.textSize, 4 + (last ? 34 : 56) * reel.textSize, line + 1.2f * reel.textSize,
                    1.2f, reel.caption);
            line += 4 * reel.textSize;
        }
        if (reel.folded) p.text(40, line - 4 * reel.textSize, 10, p.accent);
        if (reel.date != 0 && reel.dateAfterCaption) {
            p.text(4, line, 12, reel.date);
            line += 4;
        }
        if (reel.hashtags != 0) {
            p.text(4, line, 14, reel.hashtags);
            p.text(20, line, 12, reel.hashtags);
            line += 4;
        }
        if (reel.audio != 0) {
            p.circle(5, OVER, 1.2f, reel.audio);
            p.text(8, OVER, 30, reel.audio);
        }
        if (reel.upNext != 0) p.rect(44, OVER - 16, 80, OVER - 4, 2, reel.upNext);
        if (reel.progress != 0) {
            float thick = reel.thickProgress ? 2.4f : 0.8f;
            p.seekBar(0, WIDTH, HEIGHT - NAVIGATION - 1.5f, 0.35f, thick, reel.progress);
        }
        if (reel.tabBar != 0) p.tabBar(HEIGHT - NAVIGATION - 12, reel.tabBar == p.line ? p.bar : p.soft, reel.tabBar);
        p.navigationBar(false);
    }

    /** The Reels tab's tab bar over the reel, then the reel to the bottom. */
    static void reelsTabBar(Phone p, boolean on) {
        Reel reel = new Reel(p);
        reel.tabBar = on ? 0 : p.accent;
        reel(p, reel);
    }

    /** Clean mode off, the buttons down the side, then Clean mode with them gone. */
    static void cleanMode(Phone p, boolean on) {
        Reel reel = new Reel(p);
        int color = on ? 0 : p.accent;
        reel.like = color;
        reel.comment = color;
        reel.share = color;
        reel.more = color;
        reel.counts = color;
        reel(p, reel);
    }

    /** In Clean mode, its exit button bright, then faint. */
    static void cleanExitFaint(Phone p, boolean on) {
        Reel reel = new Reel(p);
        reel.like = 0;
        reel.comment = 0;
        reel.share = 0;
        reel.more = 0;
        reel.counts = 0;
        reel(p, reel);
        p.circle(77, OVER - 6, 2.6f, on ? p.soft : p.accent);
    }

    /** A reel's buttons, caption and bars at full strength, then dimmed after a while untouched. */
    static void burnIn(Phone p, boolean on) {
        Reel reel = new Reel(p);
        int color = on ? p.soft : p.accent;
        reel.like = color;
        reel.comment = color;
        reel.share = color;
        reel.more = color;
        reel.name = color;
        reel.caption = color;
        reel(p, reel);
    }

    /** The reel in color, then in grays. */
    static void grayReels(Phone p, boolean on) {
        Reel reel = new Reel(p);
        reel.video = on ? p.bar : p.accent;
        reel(p, reel);
    }

    /** A reel fitted between bars, then filling the screen. */
    static void fillReels(Phone p, boolean on) {
        Reel reel = new Reel(p);
        reel.video = p.accent;
        reel.letterboxed = !on;
        reel(p, reel);
    }

    /** A long video without the buttons down its side, then with them. */
    static void longVideoButtons(Phone p, boolean on) {
        Reel reel = new Reel(p);
        reel.landscape = true;
        int color = on ? p.accent : 0;
        reel.like = color;
        reel.comment = color;
        reel.share = color;
        reel.save = color;
        reel.counts = 0;
        reel(p, reel);
    }

    /** The date before the caption, then after it. */
    static void dateAfterCaption(Phone p, boolean on) {
        Reel reel = new Reel(p);
        reel.date = p.accent;
        reel.dateAfterCaption = on;
        reel(p, reel);
    }

    /** The speaker button at the top, then above the menu button down the side. */
    static void speakerAboveMenu(Phone p, boolean on) {
        Reel reel = new Reel(p);
        reel.sound = p.accent;
        reel.speakerAboveMenu = on;
        reel(p, reel);
    }

    /** The buttons with a circle behind each, then plain. */
    static void buttonCircles(Phone p, boolean on) {
        Reel reel = new Reel(p);
        reel.circles = on ? 0 : p.accent;
        reel(p, reel);
    }

    /** A round picture by the author's name, then a square one. */
    static void squarePictures(Phone p, boolean on) {
        Reel reel = new Reel(p);
        reel.avatar = p.accent;
        reel.squareAvatar = on;
        reel(p, reel);
    }

    /** A small picture by the author's name, then a large one. */
    static void pictureSize(Phone p, boolean on) {
        Reel reel = new Reel(p);
        reel.avatar = p.accent;
        reel.avatarSize = on ? 1.6f : 0.7f;
        reel(p, reel);
    }

    /** A long caption folded, then whole. */
    static void fullCaptions(Phone p, boolean on) {
        Reel reel = new Reel(p);
        reel.caption = p.accent;
        reel.captionLines = on ? 4 : 1;
        reel.folded = !on;
        reel(p, reel);
    }

    /** A long caption folded where Facebook folds it, then after fewer lines. */
    static void foldCaptions(Phone p, boolean on) {
        Reel reel = new Reel(p);
        reel.caption = p.accent;
        reel.captionLines = on ? 1 : 3;
        reel.folded = true;
        reel(p, reel);
    }

    /** A long name cut short, then whole. */
    static void fullNames(Phone p, boolean on) {
        Reel reel = new Reel(p);
        reel.name = p.accent;
        reel.fullName = on;
        reel(p, reel);
    }

    /** A reel's open caption bright, then dimmed. */
    static void dimOpenCaptions(Phone p, boolean on) {
        Reel reel = new Reel(p);
        reel.caption = on ? p.soft : p.accent;
        reel.captionLines = 4;
        reel(p, reel);
    }

    /** A reel's folded caption bright, then dimmed. */
    static void dimFoldedCaptions(Phone p, boolean on) {
        Reel reel = new Reel(p);
        reel.caption = on ? p.soft : p.accent;
        reel.captionLines = 1;
        reel.folded = true;
        reel(p, reel);
    }

    /** The author's name bright, then dimmed. */
    static void dimNames(Phone p, boolean on) {
        Reel reel = new Reel(p);
        reel.name = on ? p.soft : p.accent;
        reel(p, reel);
    }

    /** Small caption text, then large. */
    static void textSize(Phone p, boolean on) {
        Reel reel = new Reel(p);
        reel.caption = p.accent;
        reel.name = p.accent;
        reel.textSize = on ? 1.4f : 0.8f;
        reel(p, reel);
    }

    /** The dark boxes behind captions and names ending sharp, then fading out at their edges. */
    static void softBoxes(Phone p, boolean on) {
        Reel reel = new Reel(p);
        reel.boxes = p.accent;
        reel.softBoxes = on;
        reel.video = p.line;
        reel(p, reel);
    }

    /** The dark boxes faint, then dark. */
    static void boxDarkness(Phone p, boolean on) {
        Reel reel = new Reel(p);
        reel.video = p.line;
        reel(p, reel);
        p.rect(2, OVER - 30, 66, OVER + 3, 2, on ? 0xd0000000 : 0x40000000);
        p.outline(2, OVER - 30, 66, OVER + 3, 2, 0.8f, p.accent);
    }

    /** The collection picker keeps its create button above the same three rows in either order. */
    static void collections(Phone p, boolean on) {
        reel(p, new Reel(p));
        p.rect(0, 70, WIDTH, HEIGHT, 5, p.screen);
        p.rect(6, 78, WIDTH - 6, 89, 3, p.accent);
        int[] order = on ? new int[]{0, 1, 2} : new int[]{2, 0, 1};
        for (int row = 0; row < order.length; row++) {
            int item = order[row];
            int y = 102 + row * 18;
            p.rect(6, y - 6, 18, y + 6, 2, item == 0 ? p.accent : item == 1 ? p.block : p.line);
            p.text(24, y, 18 + 11 * item, p.line);
        }
    }

    /** A profile's reels in Facebook's order, then with Latest, Most popular and Oldest over them. */
    static void profileSortButtons(Phone p, boolean on) {
        FeedSketches.profile(p, 0, 0, p.line, p.line, 0, 0);
        p.rect(0, 74, WIDTH, HEIGHT, 0, p.screen);
        float top = 76;
        if (on) {
            for (int button = 0; button < 3; button++) p.rect(4 + button * 22, top, 24 + button * 22, top + 6, 3, p.accent);
            top += 9;
        }
        int saved = p.clip(top, HEIGHT);
        for (float row = top; row < HEIGHT; row += 37) {
            for (int column = 0; column < 3; column++) p.rect(column * 28.5f, row, column * 28.5f + 27, row + 36, 0, p.block);
        }
        p.unclip(saved);
    }

    /** A reel's progress bar thin, then kept at full size. */
    static void keepProgressBar(Phone p, boolean on) {
        Reel reel = new Reel(p);
        reel.progress = p.accent;
        reel.thickProgress = on;
        reel(p, reel);
    }

    /** The elapsed and total time gone with the bar, then kept at its ends. */
    static void keepProgressBarTime(Phone p, boolean on) {
        Reel reel = new Reel(p);
        reel.progress = p.line;
        reel.thickProgress = true;
        reel(p, reel);
        if (!on) return;
        p.text(3, HEIGHT - NAVIGATION - 6, 8, p.accent);
        p.text(73, HEIGHT - NAVIGATION - 6, 8, p.accent);
    }

    /** Pressing the progress bar clears the name, caption and buttons, then leaves them. */
    static void keepOverlay(Phone p, boolean on) {
        Reel reel = new Reel(p);
        int color = on ? p.accent : 0;
        reel.like = color;
        reel.comment = color;
        reel.share = color;
        reel.more = color;
        reel.counts = color;
        reel.name = color;
        reel.caption = color;
        reel.audio = color;
        reel.avatar = color;
        reel.progress = p.accent;
        reel.thickProgress = true;
        reel(p, reel);
    }

    // Feed videos.

    /** What a feed video shows: each part's color, 0 for a part it leaves out. Starts as Facebook draws one. */
    static final class Video {
        int video;
        int buttons;
        int fullPlayer;
        int skip;
        int pause;
        int speed;
        int seek;
        int times;
        int length;
        int cast;
        int pip;
        int background;
        int controls;
        int name;
        int speaker;
        boolean fullPlayerInCorner;
        boolean seekFaded;
        boolean seekLower;
        boolean seekEdge;
        boolean seekThin;
        boolean timesTogether;
        boolean speakerAbovePlay;
        boolean tall;
        boolean cropped;

        Video(Phone p) {
            video = p.block;
            speaker = p.line;
            name = p.line;
        }
    }

    /** Sets one part of a feed video to a color. */
    interface VideoPart {
        void set(Video video, int color);
    }

    /** A feed video's part in the accent, then gone. */
    static Sketches.Drawer hideOnVideo(VideoPart part) {
        return (p, on) -> {
            Video video = new Video(p);
            part.set(video, on ? 0 : p.accent);
            video(p, video);
        };
    }

    /** A feed video without the part, then with it in the accent. */
    static Sketches.Drawer showOnVideo(VideoPart part) {
        return (p, on) -> {
            Video video = new Video(p);
            part.set(video, on ? p.accent : 0);
            video(p, video);
        };
    }

    /** A video post on Home as [video] says. */
    static void video(Phone p, Video video) {
        p.statusBar(false);
        p.topBar(STATUS);
        p.tabBar(STATUS + Phone.TOP_BAR, false);
        float top = FeedSketches.FEED_TOP;
        p.circle(8, top + 7, 4, p.block);
        p.text(15, top + 5, 22, video.name);
        p.text(15, top + 9.5f, 12, p.block);
        p.text(4, top + 16, 50, p.line);
        float start = top + 20;
        float end = start + (video.tall ? 70 : video.cropped ? 40 : 48);
        p.rect(0, start, WIDTH, end, 0, video.video);
        float middle = (start + end) / 2f;
        if (video.pause != 0) p.play(42, middle, 6, video.pause);
        if (video.skip != 0) {
            p.circle(22, middle, 4, video.skip);
            p.circle(62, middle, 4, video.skip);
        }
        float seek = video.seekEdge ? end - 0.8f : video.seekLower ? end - 3 : end - 7;
        float corner = video.seekEdge ? end - 6 : end - 12;
        if (video.speaker != 0) {
            if (video.speakerAbovePlay) p.circle(42, middle - 12, 2.4f, video.speaker);
            else p.circle(video.fullPlayerInCorner ? 70 : 77, corner, 2.4f, video.speaker);
        }
        if (video.fullPlayer != 0) {
            float y = video.fullPlayerInCorner ? corner : start + 6;
            p.outline(74, y - 3, 80, y + 3, 0.8f, 0.9f, video.fullPlayer);
        }
        float buttonsAt = start + 6;
        for (int button : new int[]{video.speed, video.cast, video.pip, video.background}) {
            if (button == 0) continue;
            p.rect(4, buttonsAt - 2.5f, 14, buttonsAt + 2.5f, 2, button);
            buttonsAt += 7;
        }
        if (video.buttons != 0) {
            p.circle(70, end - 6, 2.4f, video.buttons);
            p.circle(77, end - 6, 2.4f, video.buttons);
        }
        if (video.seek != 0) {
            float left = video.timesTogether ? 25 : video.times != 0 ? 14 : 3;
            float right = !video.timesTogether && (video.length != 0 || video.times != 0) ? 70 : 81;
            p.seekBar(left, right, seek, 0.4f, video.seekThin ? 0.8f : 2, video.seek);
            if (video.seekFaded) p.frost(seek + 4, seek - 4);
            if (video.times != 0) p.text(2, seek, video.timesTogether ? 20 : 9, video.times);
            if (video.length != 0) p.text(72, seek, 10, video.length);
        }
        float under = end;
        if (video.controls != 0) {
            p.rect(0, end, WIDTH, end + 8, 0, p.bar);
            p.play(6, end + 4, 2.6f, video.controls);
            p.seekBar(12, 66, end + 4, 0.4f, 1.2f, video.controls);
            p.circle(72, end + 4, 2, video.controls);
            p.circle(79, end + 4, 2, video.controls);
            under += 8;
        }
        p.buttons(under + 5, new int[]{p.line, p.line, p.line});
        p.rect(0, under + 10, WIDTH, under + 14, 0, p.bar);
        int saved = p.clip(under + 14, HEIGHT);
        p.post(under + 14);
        p.unclip(saved);
    }

    /** The full player button at the top of a video, then in its bottom corner beside the speaker. */
    static void fullPlayerCorner(Phone p, boolean on) {
        Video video = new Video(p);
        video.fullPlayer = p.accent;
        video.fullPlayerInCorner = on;
        video(p, video);
    }

    /** The seek bar solid, then faded until you touch it. */
    static void seekBarFade(Phone p, boolean on) {
        Video video = new Video(p);
        video.seek = p.accent;
        video.seekFaded = on;
        video(p, video);
    }

    /** The seek bar where Facebook puts it, then lower. */
    static void seekBarLower(Phone p, boolean on) {
        Video video = new Video(p);
        video.seek = p.accent;
        video.seekLower = on;
        video(p, video);
    }

    /** The seek bar above the video's edge, then right on it. */
    static void seekBarEdge(Phone p, boolean on) {
        Video video = new Video(p);
        video.seek = p.accent;
        video.seekEdge = on;
        video(p, video);
    }

    /** The seek bar thick, then thin. */
    static void seekBarThin(Phone p, boolean on) {
        Video video = new Video(p);
        video.seek = p.accent;
        video.seekThin = on;
        video(p, video);
    }

    /** The time left at the seek bar's end, then the video's whole length. */
    static void seekBarLength(Phone p, boolean on) {
        Video video = new Video(p);
        video.seek = p.line;
        video.times = p.line;
        video(p, video);
        p.text(72, FeedSketches.FEED_TOP + 61, on ? 10 : 6, p.accent);
    }

    /** A feed video's times at the bar's two ends, then together at its left end (#730). */
    static void seekBarTimesTogether(Phone p, boolean on) {
        Video video = new Video(p);
        video.seek = p.line;
        video.times = on ? p.accent : p.line;
        video.length = on ? 0 : p.line;
        video.timesTogether = on;
        video(p, video);
    }

    /** The speaker in the video's corner, then above its play button. */
    static void speakerAbovePlay(Phone p, boolean on) {
        Video video = new Video(p);
        video.speaker = p.accent;
        video.pause = p.line;
        video.speakerAbovePlay = on;
        video(p, video);
    }

    /** A tall reel in the feed cut to a square, then whole. */
    static void uncroppedFeedReels(Phone p, boolean on) {
        Video video = new Video(p);
        video.video = p.accent;
        video.cropped = !on;
        video.tall = on;
        video(p, video);
    }

    /** A full-screen video at the top of the screen, then in its middle. */
    static void centerFullScreen(Phone p, boolean on) {
        p.rect(0, 0, WIDTH, HEIGHT, 0, p.screen);
        p.statusBar(false);
        float top = on ? 60 : STATUS + 4;
        p.rect(0, top, WIDTH, top + 48, 0, p.accent);
        p.seekBar(4, 80, HEIGHT - NAVIGATION - 8, 0.4f, 1.2f, p.line);
        p.navigationBar(false);
    }
}
