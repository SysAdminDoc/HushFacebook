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
 * The sketches of posts on Home, comments, profiles, the menu, search, Marketplace and chats, for
 * {@link Sketches}' table. Most rows hide or add one part of a post or a comment, so a post and the comments
 * are drawn from a {@link Post} or {@link Comments} that says each part's color, 0 for a part left out, and
 * {@link #hide} and {@link #show} make a row's sketch from the one part it changes.
 */
final class FeedSketches {
    private FeedSketches() {
    }

    /** Where the feed starts under the top bar and the tab bar. */
    static final float FEED_TOP = STATUS + TOP_BAR + TAB_BAR + 2;

    /** What one post shows: each part's color, 0 for a part it leaves out. Starts as Facebook draws a post. */
    static final class Post {
        int avatar;
        int name;
        int time;
        int more;
        int close;
        int subscribe;
        int join;
        int songs;
        int commission;
        int text;
        int link;
        int photo;
        int bubble;
        int metaAi;
        int sendMessage;
        int faces;
        int counts;
        int reactors;
        int like;
        int comment;
        int repost;
        int send;
        int share;
        int stars;
        int save;
        int download;
        int previews;
        int questions;
        int storyRing;
        boolean squareAvatar;
        boolean boldTime;
        boolean facesOnLike;
        boolean fullName;
        boolean carousel;
        boolean roundMedia;
        boolean heading;
        float avatarSize = 1;
        float facesSize = 1;
        int lines = 2;
        boolean folded;

        Post(Phone p) {
            avatar = p.block;
            name = p.line;
            time = p.block;
            more = p.line;
            close = p.line;
            text = p.line;
            photo = p.block;
            faces = p.line;
            counts = p.line;
            like = p.line;
            comment = p.line;
            share = p.line;
        }
    }

    /** Sets one part of a post to a color. */
    interface PostPart {
        void set(Post post, int color);
    }

    /** A post's part in the accent, then gone. */
    static Sketches.Drawer hide(PostPart part) {
        return (p, on) -> {
            Post post = new Post(p);
            part.set(post, on ? 0 : p.accent);
            home(p, post);
        };
    }

    /** A post without the part, then with it in the accent. */
    static Sketches.Drawer show(PostPart part) {
        return (p, on) -> {
            Post post = new Post(p);
            part.set(post, on ? p.accent : 0);
            home(p, post);
        };
    }

    /** Home with [post] first and a plain post after it. */
    static void home(Phone p, Post post) {
        p.statusBar(false);
        p.topBar(STATUS);
        p.tabBar(STATUS + TOP_BAR, false);
        float end = post(p, post, FEED_TOP);
        p.rect(0, end, WIDTH, end + 4, 0, p.bar);
        int saved = p.clip(end + 4, HEIGHT);
        p.post(end + 4);
        p.unclip(saved);
    }

    /** Draws [post] from [top] and answers where it ends. */
    static float post(Phone p, Post post, float top) {
        float radius = 4 * post.avatarSize;
        float left = 4;
        if (post.avatar != 0) {
            if (post.squareAvatar) {
                p.rect(4, top + 7 - radius, 4 + radius * 2, top + 7 + radius, radius * 0.35f, post.avatar);
            } else {
                p.circle(4 + radius, top + 7, radius, post.avatar);
            }
            if (post.storyRing != 0) p.ring(4 + radius, top + 7, radius + 1.4f, 0.9f, post.storyRing);
            left = 7 + radius * 2;
        }
        float nameWide = post.fullName ? 44 : 22;
        p.text(left, top + 5, nameWide, post.name);
        if (post.subscribe != 0) p.text(left + nameWide + 2, top + 5, 10, post.subscribe);
        if (post.time != 0) {
            float half = post.boldTime ? 1.8f : 1.2f;
            p.rect(left, top + 9.5f - half, left + 12, top + 9.5f + half, half, post.time);
        }
        if (post.songs != 0) p.text(left + 14, top + 9.5f, 16, post.songs);
        if (post.commission != 0) p.text(left + 14, top + 9.5f, 22, post.commission);
        if (post.join != 0) p.rect(52, top + 3, 63, top + 8, 2, post.join);
        if (post.more != 0) p.text(66, top + 6, 6, post.more);
        if (post.close != 0) cross(p, 77.5f, top + 6, post.close);
        float y = top + 15.5f;
        if (post.heading) {
            p.rect(4, y - 2, 56, y + 2, 2, post.text);
            y += 6;
        }
        for (int line = 0; line < post.lines; line++) {
            boolean last = line == post.lines - 1;
            p.text(4, y, last && !post.folded ? 40 : 62, post.text);
            y += 4;
        }
        if (post.folded) {
            p.text(4, y, 14, p.accent);
            y += 4;
        }
        if (post.link != 0) {
            p.text(4, y, 16, post.link);
            y += 4;
        }
        y += 1;
        float photoBottom = y + 26;
        if (post.carousel) {
            p.rect(0, y, 58, photoBottom, 2, post.photo);
            p.rect(60, y, 110, photoBottom, 2, post.photo);
        } else if (post.photo != 0) {
            p.rect(0, y, WIDTH, photoBottom, post.roundMedia ? 4 : 0, post.photo);
        }
        if (post.bubble != 0) {
            p.circle(74, photoBottom - 6, 3.6f, post.bubble);
            p.circle(77, photoBottom - 3.4f, 1.5f, p.screen);
        }
        if (post.metaAi != 0) p.rect(4, photoBottom - 7, 32, photoBottom - 2, 2.5f, post.metaAi);
        y = photoBottom;
        if (post.sendMessage != 0) {
            p.rect(0, y, WIDTH, y + 7, 0, p.bar);
            p.text(4, y + 3.5f, 24, p.line);
            p.rect(56, y + 1.2f, 80, y + 5.8f, 2.3f, post.sendMessage);
            y += 7;
        }
        float counts = y + 4;
        if (post.faces != 0 && !post.facesOnLike) {
            float faceRadius = 1.8f * post.facesSize;
            p.circle(4.2f + faceRadius, counts, faceRadius, post.faces);
        }
        if (post.reactors != 0) p.text(10, counts, 30, post.reactors);
        else if (post.counts != 0) p.text(10, counts, 8, post.counts);
        if (post.counts != 0) p.text(58, counts, 22, post.counts);
        int[] all = {post.like, post.comment, post.repost, post.send, post.share, post.stars, post.save, post.download};
        int shown = 0;
        for (int color : all) if (color != 0) shown++;
        int[] colors = new int[shown];
        int at = 0;
        for (int color : all) if (color != 0) colors[at++] = color;
        float buttons = counts + 7;
        if (shown > 0) p.buttons(buttons, colors);
        if (post.facesOnLike && post.faces != 0) p.circle(WIDTH / Math.max(1, shown) / 2f + 7, buttons, 1.6f, post.faces);
        y = buttons + 4;
        if (post.previews != 0) {
            p.circle(7, y + 3, 2.4f, post.previews);
            p.rect(11, y + 1, 52, y + 5, 2, post.previews);
            y += 7;
        }
        if (post.questions != 0) {
            p.rect(4, y + 1, 38, y + 5.5f, 2.2f, post.questions);
            p.rect(40, y + 1, 76, y + 5.5f, 2.2f, post.questions);
            y += 7;
        }
        return y + 1;
    }

    /** A small cross centered on ([centerX], [centerY]). */
    static void cross(Phone p, float centerX, float centerY, int color) {
        p.rect(centerX - 2.4f, centerY - 0.6f, centerX + 2.4f, centerY + 0.6f, 0.6f, color);
        p.rect(centerX - 0.6f, centerY - 2.4f, centerX + 0.6f, centerY + 2.4f, 0.6f, color);
    }

    // Single posts.

    /** The reaction faces after the counts, then on the Like button. */
    static void reactionsOnLike(Phone p, boolean on) {
        Post post = new Post(p);
        post.faces = p.accent;
        post.facesOnLike = on;
        home(p, post);
    }

    /** The reaction faces at Facebook's size, then bigger. */
    static void reactionFaceSize(Phone p, boolean on) {
        Post post = new Post(p);
        post.faces = p.accent;
        post.facesSize = on ? 1.6f : 1f;
        home(p, post);
    }

    /** A round picture, then a square one. */
    static void squarePictures(Phone p, boolean on) {
        Post post = new Post(p);
        post.avatar = p.accent;
        post.squareAvatar = on;
        home(p, post);
    }

    /** A small picture on posts, then a large one. */
    static void postPictureSize(Phone p, boolean on) {
        Post post = new Post(p);
        post.avatar = p.accent;
        post.avatarSize = on ? 1.5f : 0.7f;
        home(p, post);
    }

    /** The time under the name in regular weight, then bold. */
    static void boldTimes(Phone p, boolean on) {
        Post post = new Post(p);
        post.time = p.accent;
        post.boldTime = on;
        home(p, post);
    }

    /** A long post folded where Facebook folds it, then after fewer lines. */
    static void foldPosts(Phone p, boolean on) {
        Post post = new Post(p);
        post.text = p.accent;
        post.lines = on ? 2 : 4;
        post.folded = true;
        home(p, post);
    }

    /** A post with a big bold heading, then in the regular size. */
    static void plainText(Phone p, boolean on) {
        Post post = new Post(p);
        post.text = p.accent;
        post.heading = !on;
        post.lines = on ? 3 : 2;
        home(p, post);
    }

    /** A long name cut short, then whole. */
    static void fullNames(Phone p, boolean on) {
        Post post = new Post(p);
        post.name = p.accent;
        post.fullName = on;
        home(p, post);
    }

    /** Several photos in a grid, then in a row you swipe through. */
    static void photoCarousel(Phone p, boolean on) {
        Post post = new Post(p);
        post.photo = p.accent;
        post.carousel = on;
        if (on) {
            home(p, post);
            return;
        }
        post.photo = 0;
        home(p, post);
        float top = FEED_TOP + 25.5f;
        p.rect(0, top, 41, top + 26, 0, p.accent);
        p.rect(43, top, WIDTH, top + 12, 0, p.accent);
        p.rect(43, top + 14, WIDTH, top + 26, 0, p.accent);
    }

    /** A post's photo under a cover with an eye struck out and a button, then the photo itself. */
    static void sensitiveCover(Phone p, boolean on) {
        Post post = new Post(p);
        if (on) post.photo = p.accent;
        home(p, post);
        if (on) return;
        float top = FEED_TOP + 25.5f;
        float middle = WIDTH / 2f;
        p.ring(middle, top + 6.5f, 3.4f, 1, p.line);
        p.circle(middle, top + 6.5f, 1.2f, p.line);
        p.rect(middle - 6, top + 5.9f, middle + 6, top + 7.1f, 0.6f, p.line);
        p.text(middle - 16, top + 13.5f, 32, p.line);
        p.rect(middle - 12, top + 17, middle + 12, top + 23, 3, p.accent);
    }

    /** A post's photo with square corners, then rounded. */
    static void roundedMedia(Phone p, boolean on) {
        Post post = new Post(p);
        post.photo = p.accent;
        post.roundMedia = on;
        home(p, post);
    }

    /** The post's menu on a solid sheet, then on frosted glass with the feed showing through. */
    static void frostedPostMenu(Phone p, boolean on) {
        home(p, new Post(p));
        float top = 92;
        if (on) p.glass(0, top, WIDTH, HEIGHT, 6);
        else p.rect(0, top, WIDTH, HEIGHT, 6, p.soft);
        for (float row = top + 10; row < HEIGHT - 10; row += 11) {
            p.circle(8, row, 2.2f, p.accent);
            p.text(14, row, 36, p.accent);
        }
    }

    /** Home's "What's on your mind?" row over the feed, then the feed straight under the tab bar. */
    static void homeComposer(Phone p, boolean on) {
        p.statusBar(false);
        p.topBar(STATUS);
        p.tabBar(STATUS + TOP_BAR, false);
        float top = FEED_TOP;
        if (!on) {
            p.composer(top, p.accent);
            top += 13;
        }
        p.feed(top, HEIGHT);
    }

    /** The Reels row on Home under its title, then without the title. */
    static void reelsRowTitle(Phone p, boolean on) {
        p.statusBar(false);
        p.topBar(STATUS);
        p.tabBar(STATUS + TOP_BAR, false);
        float top = FEED_TOP + 2;
        if (!on) {
            p.circle(6, top + 3, 2, p.accent);
            p.text(10, top + 3, 16, p.accent);
            top += 8;
        }
        for (int reel = 0; reel < 4; reel++) p.rect(3 + reel * 21, top, 22 + reel * 21, top + 32, 3, p.block);
        p.feed(top + 36, HEIGHT);
    }

    /** The Feeds tab's row of filters over its posts, then the posts alone. */
    static void feedsHeader(Phone p, boolean on) {
        p.statusBar(false);
        p.topBar(STATUS);
        p.tabBar(STATUS + TOP_BAR, false);
        float top = FEED_TOP;
        if (!on) {
            for (int chip = 0; chip < 4; chip++) p.rect(4 + chip * 20, top + 1, 21 + chip * 20, top + 7, 3, p.accent);
            top += 10;
        }
        p.feed(top, HEIGHT);
    }

    /** A post marked Sponsored at the top of Home over the feed, then the feed's own posts straight under the tab bar. */
    static void sponsoredPosts(Phone p, boolean on) {
        p.statusBar(false);
        p.topBar(STATUS);
        p.tabBar(STATUS + TOP_BAR, false);
        float top = FEED_TOP;
        if (!on) {
            p.post(top);
            p.text(15, top + 9.5f, 12, p.accent);
            p.tint(top, top + Phone.POST);
            p.rect(0, top + Phone.POST, WIDTH, top + Phone.POST + 4, 0, p.bar);
            top += Phone.POST + 4;
        }
        p.feed(top, HEIGHT);
    }

    // Profiles.

    /**
     * A profile: the cover, the picture with its note, the name, the gifts row, and Add friend, Message and
     * Follow, each part in its color, 0 to leave it out.
     */
    static void profile(Phone p, int note, int gifts, int addFriend, int message, int follow, int ring) {
        p.statusBar(false);
        p.rect(0, STATUS, WIDTH, STATUS + 30, 0, p.block);
        p.circle(18, STATUS + 32, 11, p.screen);
        p.circle(18, STATUS + 32, 9.5f, p.bar);
        if (ring != 0) p.ring(18, STATUS + 32, 11, 1.4f, ring);
        if (note != 0) {
            p.rect(20, STATUS + 14, 44, STATUS + 21, 3.5f, note);
            p.circle(24, STATUS + 23, 1.2f, note);
        }
        float y = STATUS + 48;
        p.rect(5, y - 2, 40, y + 2, 2, p.line);
        p.text(5, y + 6, 24, p.block);
        y += 12;
        if (gifts != 0) {
            for (int gift = 0; gift < 3; gift++) p.rect(5 + gift * 11, y, 14 + gift * 11, y + 7, 2, gifts);
            y += 10;
        }
        float at = 4;
        for (int button : new int[]{addFriend, message, follow}) {
            if (button == 0) continue;
            p.rect(at, y, at + 24, y + 7, 2.5f, button == p.line ? p.bar : button);
            at += 26;
        }
        p.feed(y + 12, HEIGHT);
    }

    /** One of a profile's parts, by its place in {@link #profile}'s list. */
    static Sketches.Drawer hideOnProfile(int part) {
        return (p, on) -> {
            int[] colors = {p.line, 0, p.line, p.line, p.line};
            if (part == 1) colors[1] = p.line;
            colors[part] = on ? 0 : p.accent;
            profile(p, colors[0], colors[1], colors[2], colors[3], colors[4], 0);
        };
    }

    /** A profile picture's story ring, then none. */
    static void profileStoryRings(Phone p, boolean on) {
        profile(p, 0, 0, p.line, p.line, 0, on ? 0 : p.accent);
    }

    // Comments.

    /** What the comments show: each part's color, 0 for a part left out. Starts as Facebook draws them. */
    static final class Comments {
        int photo;
        int like;
        int reply;
        int downvote;
        int block;
        int faces;
        int count;
        int badge;
        int replies;
        int summary;
        int typing;
        int newPill;
        int search;
        int box;
        int boxLine;
        int emojiRow;
        int gifButtons;
        int storyRing;
        float photoSize = 1;
        int lines = 2;
        boolean everyFace;
        boolean folded;
        boolean full;

        Comments(Phone p) {
            photo = p.block;
            like = p.line;
            reply = p.line;
            faces = p.line;
            count = p.line;
            replies = p.line;
            box = p.line;
            boxLine = p.bar;
        }
    }

    /** Sets one part of the comments to a color. */
    interface CommentPart {
        void set(Comments comments, int color);
    }

    /** A part of the comments in the accent, then gone. */
    static Sketches.Drawer hideInComments(CommentPart part) {
        return (p, on) -> {
            Comments comments = new Comments(p);
            part.set(comments, on ? 0 : p.accent);
            comments(p, comments);
        };
    }

    /** The comments without the part, then with it in the accent. */
    static Sketches.Drawer showInComments(CommentPart part) {
        return (p, on) -> {
            Comments comments = new Comments(p);
            part.set(comments, on ? p.accent : 0);
            comments(p, comments);
        };
    }

    /** The comments sheet over a post as [comments] says. */
    static void comments(Phone p, Comments comments) {
        p.statusBar(false);
        float sheet = comments.full ? STATUS : STATUS + 40;
        if (!comments.full) {
            p.post(STATUS + 2);
            p.rect(0, sheet - 2, WIDTH, HEIGHT, 6, p.bar);
        }
        p.rect(0, sheet, WIDTH, HEIGHT, 6, p.screen);
        p.rect(36, sheet + 2, 48, sheet + 3.2f, 0.6f, p.line);
        p.text(6, sheet + 8, 20, p.line);
        if (comments.search != 0) p.tab(Phone.SEARCH, 76, sheet + 8, comments.search);
        float y = sheet + 14;
        if (comments.summary != 0) {
            p.outline(4, y, 80, y + 12, 3, 0.8f, comments.summary);
            p.text(8, y + 4, 36, comments.summary);
            p.text(8, y + 8, 56, p.line);
            y += 15;
        }
        float box = HEIGHT - NAVIGATION - 12;
        float listEnd = box;
        if (comments.emojiRow != 0) listEnd -= 8;
        if (comments.typing != 0) listEnd -= 7;
        int saved = p.clip(y, listEnd);
        for (float middle = y + 6; middle < listEnd + 10; middle += 26) comment(p, comments, middle);
        p.unclip(saved);
        if (comments.newPill != 0) p.rect(26, sheet + 15, 58, sheet + 21, 3, comments.newPill);
        float under = listEnd;
        if (comments.typing != 0) {
            p.circle(7, under + 3.5f, 2.4f, comments.typing);
            p.text(12, under + 3.5f, 26, comments.typing);
            under += 7;
        }
        if (comments.emojiRow != 0) {
            for (int emoji = 0; emoji < 7; emoji++) p.circle(8 + emoji * 11, under + 4, 2.6f, comments.emojiRow);
        }
        if (comments.box != 0) {
            p.rect(0, box, WIDTH, box + 12, 0, p.screen);
            if (comments.boxLine != 0) p.rect(0, box, WIDTH, box + 0.8f, 0, comments.boxLine);
            int field = comments.box == p.line ? p.block : comments.box;
            p.circle(8, box + 6, 3, field);
            float end = comments.gifButtons != 0 ? 62 : 80;
            p.rect(14, box + 2.5f, end, box + 9.5f, 3.5f, field);
            if (comments.gifButtons != 0) {
                p.rect(64, box + 3, 71, box + 9, 1.5f, comments.gifButtons);
                p.rect(73, box + 3, 80, box + 9, 1.5f, comments.gifButtons);
            }
        }
        p.navigationBar(false);
    }

    /** One comment centered on [middle]. */
    private static void comment(Phone p, Comments comments, float middle) {
        float radius = 3.4f * comments.photoSize;
        float bubbleLeft = 13;
        if (comments.photo != 0) {
            p.circle(3 + radius, middle, radius, comments.photo);
            if (comments.storyRing != 0) p.ring(3 + radius, middle, radius + 1.2f, 0.8f, comments.storyRing);
            bubbleLeft = 7 + radius * 2;
        }
        float bottom = middle + 1.5f + comments.lines * 3.4f;
        p.rect(bubbleLeft, middle - 4.5f, 64, bottom, 4, p.block);
        p.text(bubbleLeft + 3, middle - 1.6f, 16, p.line);
        if (comments.badge != 0) p.rect(bubbleLeft + 21, middle - 2.8f, bubbleLeft + 31, middle - 0.4f, 1.2f, comments.badge);
        for (int line = 0; line < comments.lines; line++) {
            p.text(bubbleLeft + 3, middle + 1.8f + line * 3.4f, line == comments.lines - 1 ? 26 : 40, p.line);
        }
        if (comments.folded) p.text(bubbleLeft + 31, middle + 1.8f + (comments.lines - 1) * 3.4f, 10, p.accent);
        if (comments.faces != 0) {
            int faces = comments.everyFace ? 3 : 1;
            for (int face = 0; face < faces; face++) p.circle(62 - face * 3, bottom, 2, comments.faces);
        }
        if (comments.count != 0) p.text(65, bottom, 4, comments.count);
        float words = bottom + 4;
        if (comments.like != 0) p.text(bubbleLeft + 3, words, 6, comments.like);
        if (comments.reply != 0) p.text(bubbleLeft + 13, words, 8, comments.reply);
        if (comments.downvote != 0) p.circle(bubbleLeft + 27, words, 1.6f, comments.downvote);
        if (comments.block != 0) {
            p.ring(bubbleLeft + 27, words, 2, 0.7f, comments.block);
            p.rect(bubbleLeft + 25.6f, words - 0.35f, bubbleLeft + 28.4f, words + 0.35f, 0.3f, comments.block);
        }
        if (comments.replies != 0) p.text(bubbleLeft + 3, words + 5, 20, comments.replies);
    }

    /** Small pictures beside comments, then large ones. */
    static void commentPictureSize(Phone p, boolean on) {
        Comments comments = new Comments(p);
        comments.photo = p.accent;
        comments.photoSize = on ? 1.5f : 0.7f;
        comments(p, comments);
    }

    /** Long comments folded where Facebook folds them, then after fewer lines. */
    static void foldComments(Phone p, boolean on) {
        Comments comments = new Comments(p);
        comments.lines = on ? 1 : 3;
        comments.folded = true;
        comments(p, comments);
    }

    /** The comments over half the screen, then the whole height. */
    static void commentsHeight(Phone p, boolean on) {
        Comments comments = new Comments(p);
        comments.full = on;
        comments.box = p.accent;
        comments(p, comments);
        p.rect(0, on ? STATUS : STATUS + 40, WIDTH, (on ? STATUS : STATUS + 40) + 1.2f, 0, p.accent);
    }

    /** A comment's top reaction only, then every reaction. */
    static void everyCommentReaction(Phone p, boolean on) {
        Comments comments = new Comments(p);
        comments.faces = p.accent;
        comments.everyFace = on;
        comments(p, comments);
    }

    /** The thumbs-down under each comment, then Block in its place. */
    static void commentBlockButton(Phone p, boolean on) {
        Comments comments = new Comments(p);
        comments.downvote = on ? 0 : p.accent;
        comments.block = on ? p.accent : 0;
        comments(p, comments);
    }

    /** Like, Reply and the comment box, then the comments to read alone. */
    static void viewOnlyComments(Phone p, boolean on) {
        Comments comments = new Comments(p);
        int color = on ? 0 : p.accent;
        comments.like = color;
        comments.reply = color;
        comments.box = color;
        comments.downvote = color;
        comments(p, comments);
    }

    /** The people who reacted, each with Add friend, then with Block. */
    static void reactorBlockButton(Phone p, boolean on) {
        p.statusBar(false);
        p.text(6, STATUS + 6, 24, p.line);
        for (float row = STATUS + 18; row < HEIGHT; row += 14) {
            p.circle(10, row, 4.5f, p.block);
            p.text(18, row, 26, p.line);
            if (on) {
                p.ring(72, row, 3.2f, 0.9f, p.accent);
                p.rect(69.8f, row - 0.45f, 74.2f, row + 0.45f, 0.4f, p.accent);
            } else {
                p.rect(58, row - 3, 80, row + 3, 2.5f, p.accent);
            }
        }
    }

    // Chats, the menu, search and Marketplace.

    /** Chats under the notes tray, then without the tray. */
    static void chatNotesTray(Phone p, boolean on) {
        p.statusBar(false);
        float top = STATUS + 4;
        p.searchBox(top);
        top += 11;
        if (!on) {
            for (int note = 0; note < 5; note++) {
                float center = 10 + note * 16;
                p.rect(center - 6, top, center + 6, top + 5, 2.5f, p.accent);
                p.circle(center, top + 11, 5, p.accent);
            }
            top += 20;
        }
        p.chats(top, HEIGHT);
    }

    /** Chats with the Meta AI button, then without it. */
    static void chatMetaAiButton(Phone p, boolean on) {
        p.statusBar(false);
        p.searchBox(STATUS + 4);
        p.chats(STATUS + 15, HEIGHT);
        if (!on) p.ring(72, HEIGHT - NAVIGATION - 12, 6, 2, p.accent);
    }

    /** A chat on the page's color, then on the color picked. */
    static void chatBackground(Phone p, boolean on) {
        p.statusBar(false);
        p.rect(0, STATUS, WIDTH, HEIGHT, 0, on ? p.soft : p.screen);
        p.circle(8, STATUS + 6, 3, p.block);
        p.text(14, STATUS + 6, 24, p.line);
        for (int message = 0; message < 6; message++) {
            float top = STATUS + 16 + message * 20;
            boolean mine = message % 2 == 1;
            if (mine) p.rect(36, top, 80, top + 12, 5, Phone.FACEBOOK_BLUE);
            else p.rect(4, top, 50, top + 12, 5, p.block);
        }
    }

    /** The menu as Facebook has it, then with one more tile. */
    static Sketches.Drawer menuTile(int place) {
        return (p, on) -> {
            p.statusBar(false);
            p.menu(STATUS + 2, HEIGHT);
            if (!on) return;
            float left = place % 2 == 0 ? 4 : 43;
            float upper = STATUS + 25 + (place / 2) * 14;
            p.rect(left, upper, left + 37, upper + 12, 3, p.accent);
            p.circle(left + 5, upper + 4, 1.8f, p.screen);
            p.text(left + 3, upper + 9, 18, p.screen);
        };
    }

    /** The menu, then with a row added under the tiles. */
    static Sketches.Drawer menuRow(int place) {
        return (p, on) -> {
            p.statusBar(false);
            p.menu(STATUS + 2, STATUS + 81);
            float top = STATUS + 84;
            for (int row = 0; row < 5; row++) {
                float middle = top + row * 11 + 5;
                boolean added = on && row == place;
                p.circle(9, middle, 2.6f, added ? p.accent : p.block);
                p.text(15, middle, 34, added ? p.accent : p.line);
            }
        };
    }

    /** The menu's tiles before See more: Facebook's few, then more. */
    static void menuTilesShown(Phone p, boolean on) {
        p.statusBar(false);
        int saved = p.clip(STATUS, HEIGHT);
        p.text(5, STATUS + 7, 18, p.line);
        int tiles = on ? 8 : 4;
        for (int tile = 0; tile < tiles; tile++) {
            float left = tile % 2 == 0 ? 4 : 43;
            float upper = STATUS + 14 + (tile / 2) * 14;
            p.rect(left, upper, left + 37, upper + 12, 3, tile >= 4 ? p.accent : p.block);
        }
        float more = STATUS + 16 + (tiles / 2) * 14;
        p.rect(4, more, 80, more + 7, 3, p.bar);
        p.unclip(saved);
    }

    /**
     * Search results under their tabs: one tab in the accent, then gone when [hiding], or not there, then
     * added in the accent.
     */
    static Sketches.Drawer searchTab(boolean hiding) {
        return (p, on) -> {
            p.statusBar(false);
            p.searchBox(STATUS + 2);
            boolean accented = hiding != on;
            int tabs = accented ? 5 : 4;
            for (int tab = 0; tab < tabs; tab++) {
                p.rect(3 + tab * 16, STATUS + 13, 17 + tab * 16, STATUS + 19, 3, tab == 2 && accented ? p.accent : p.block);
            }
            p.feed(STATUS + 23, HEIGHT);
        };
    }

    /** Search results, then with a date range button over them. */
    static void searchDateRange(Phone p, boolean on) {
        p.statusBar(false);
        p.searchBox(STATUS + 2);
        float top = STATUS + 13;
        if (on) {
            p.rect(4, top, 30, top + 6, 3, p.accent);
            top += 9;
        }
        p.feed(top, HEIGHT);
    }

    /** The search bar alone, then with Saved at its end. */
    static void searchSavedButton(Phone p, boolean on) {
        p.statusBar(false);
        float top = STATUS + 2;
        p.rect(4, top + 1, on ? 68 : WIDTH - 4, top + 8, 3.5f, p.block);
        if (on) p.rect(70, top + 1, 80, top + 8, 2, p.accent);
        p.feed(STATUS + 13, HEIGHT);
    }

    /** Marketplace's listings, then with the filters button over them. */
    static void marketplaceFilters(Phone p, boolean on) {
        p.statusBar(false);
        p.searchBox(STATUS + 2);
        float top = STATUS + 13;
        if (on) {
            p.rect(56, top, 80, top + 6, 3, p.accent);
            top += 9;
        }
        p.listings(top, HEIGHT);
    }

    /** Listings with their price and place, then with the date they went up. */
    static void listingDate(Phone p, boolean on) {
        p.statusBar(false);
        p.searchBox(STATUS + 2);
        p.listings(STATUS + 13, HEIGHT);
        if (!on) return;
        for (float row = STATUS + 13; row < HEIGHT; row += 44) {
            p.text(3, row + 31, 12, p.accent);
            p.text(44, row + 31, 12, p.accent);
        }
    }

    /** Marketplace's home with its listings, then with the listings gone. */
    static void marketplaceFeed(Phone p, boolean on) {
        p.statusBar(false);
        p.searchBox(STATUS + 2);
        for (int chip = 0; chip < 4; chip++) p.rect(4 + chip * 20, STATUS + 13, 21 + chip * 20, STATUS + 19, 3, p.block);
        if (on) return;
        int saved = p.clip(STATUS + 23, HEIGHT);
        for (float row = STATUS + 23; row < HEIGHT; row += 44) {
            p.rect(2, row, 41, row + 34, 2, p.accent);
            p.rect(43, row, 82, row + 34, 2, p.accent);
        }
        p.unclip(saved);
    }

    /** A listing's seller, then with View profile beside them. */
    static void sellerViewProfile(Phone p, boolean on) {
        listing(p, false);
        float row = 118;
        p.circle(9, row, 4.5f, p.block);
        p.text(17, row, 22, p.line);
        if (on) p.rect(54, row - 3.5f, 80, row + 3.5f, 2.5f, p.accent);
    }

    /** A listing with an empty band over its top row, then without the band. */
    static void listingGap(Phone p, boolean on) {
        listing(p, !on);
    }

    /** A listing's page: the photo, the title and price and its buttons, under a band when [gap]. */
    private static void listing(Phone p, boolean gap) {
        p.statusBar(false);
        float top = STATUS;
        if (gap) {
            p.rect(0, top, WIDTH, top + 12, 0, p.accent);
            top += 12;
        }
        p.circle(6, top + 5, 2, p.line);
        p.rect(0, top + 10, WIDTH, top + 70, 0, p.block);
        p.rect(4, top + 74, 50, top + 78, 2, p.line);
        p.text(4, top + 83, 16, p.line);
        p.rect(4, top + 88, 80, top + 95, 3, p.bar);
    }

    static void copyText(Phone p, boolean on) {
        photoBackground(p, true);
        p.rect(6, 104, WIDTH - 6, 149, 4, p.bar);
        p.text(12, 112, 38, p.line);
        p.text(12, 124, 28, p.line);
        if (on) {
            p.rect(10, 131, WIDTH - 10, 143, 3, p.accent);
            p.text(14, 137, 40, p.screen);
        }
    }

    static void photoBackground(Phone p, boolean on) {
        p.rect(0, 0, WIDTH, HEIGHT, 0, on ? 0xff000000 : p.accent);
        p.statusBar(true);
        p.rect(0, 54, WIDTH, 114, 0, p.block);
        p.circle(62, 70, 8, p.line);
        p.rect(0, 94, WIDTH, 114, 0, p.bar);
    }

    static void blockedListCount(Phone p, boolean on) {
        blockedListPictures(p, false);
        if (on) {
            p.rect(60, STATUS + 1, 80, STATUS + 11, 5, p.accent);
            p.text(65, STATUS + 6, 10, p.screen);
        }
    }

    /** The people you blocked with their pictures, then without them. */
    static void blockedListPictures(Phone p, boolean on) {
        p.statusBar(false);
        p.text(6, STATUS + 6, 26, p.line);
        for (float row = STATUS + 18; row < HEIGHT; row += 14) {
            if (!on) p.circle(10, row, 4.5f, p.accent);
            p.text(on ? 6 : 18, row, 26, p.line);
            p.rect(60, row - 3, 80, row + 3, 2.5f, p.bar);
        }
    }
}
