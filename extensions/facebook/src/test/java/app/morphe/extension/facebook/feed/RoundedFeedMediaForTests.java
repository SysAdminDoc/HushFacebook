/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.extension.facebook.feed;

import android.content.Context;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;

import com.facebook.litho.ComponentHost;
import com.facebook.litho.LithoView;

import org.robolectric.RuntimeEnvironment;

/**
 * Feed rows shaped like the S22's view trees of device pass 25 (#690), for the Rounded feed photos
 * and videos tests here and in the settings package. Each view is laid out as it's added, parent
 * first, with the bounds the dumps show on a 1080 px screen.
 */
public final class RoundedFeedMediaForTests {
    private RoundedFeedMediaForTests() {
    }

    /** One post in the feed's list: the row, its column and the parts the tests look at. */
    public static final class Post {
        public ViewGroup list;
        public LithoView row;
        public ComponentHost column;
        public ComponentHost header;
        public ComponentHost avatar;
        public ComponentHost text;
        public ComponentHost frame;
        public ComponentHost photo;
        public View player;
        public ComponentHost buttons;
        public ComponentHost like;
    }

    static Context context() {
        return RuntimeEnvironment.getApplication();
    }

    static <T extends View> T add(ViewGroup parent, T child, int left, int top, int right, int bottom) {
        if (parent != null) parent.addView(child);
        child.layout(left, top, right, bottom);
        return child;
    }

    static ComponentHost host(ViewGroup parent, int left, int top, int right, int bottom) {
        return add(parent, new ComponentHost(context()), left, top, right, bottom);
    }

    static ComponentHost clickableHost(ViewGroup parent, int left, int top, int right, int bottom) {
        ComponentHost host = host(parent, left, top, right, bottom);
        host.setClickable(true);
        return host;
    }

    /** The feed's list, android:id/list, as tall as the S22's. */
    static ViewGroup list(int id) {
        FrameLayout list = add(null, new FrameLayout(context()), 0, 0, 1080, 2241);
        list.setId(id);
        return list;
    }

    /** A post's row down to its column, with the header and the text above where the media goes. */
    static Post column(ViewGroup list, int rowHeight) {
        Post post = new Post();
        post.list = list;
        post.row = add(list, new LithoView(context()), 0, 85, 1080, 85 + rowHeight);
        ComponentHost first = host(post.row, 0, 0, 1080, rowHeight);
        ComponentHost second = host(first, 0, 0, 1080, rowHeight);
        post.column = host(second, 0, 0, 1080, rowHeight - 6);
        post.header = clickableHost(post.column, 0, 0, 1080, 181);
        post.avatar = clickableHost(post.header, 34, 34, 147, 147);
        post.text = host(post.column, 34, 181, 1046, 304);
        clickableHost(post.text, -34, -10, 1046, 134);
        return post;
    }

    /** The button row at [top] of the column. */
    static void buttons(Post post, int top) {
        post.buttons = host(post.column, 34, top, 1046, top + 124);
        ComponentHost inner = host(post.buttons, -34, 0, 1046, 124);
        post.like = clickableHost(inner, 0, 0, 183, 124);
        post.like.setLongClickable(true);
    }

    /** A photo post in a list with [listId]: one clickable host with no child views in the media frame. */
    public static Post photoPost(int listId) {
        Post post = column(list(listId), 1220);
        post.frame = host(post.column, 0, 304, 1080, 1090);
        post.photo = clickableHost(post.frame, 0, 0, 1080, 785);
        post.photo.setLongClickable(true);
        buttons(post, 1090);
        return post;
    }

    /** A photo post in the feed's list. */
    public static Post photoPost() {
        return photoPost(android.R.id.list);
    }

    /** A video post: Facebook's player under six hosts in the media frame. */
    public static Post videoPost() {
        Post post = column(list(android.R.id.list), 1943);
        post.frame = host(post.column, 0, 247, 1080, 1813);
        ViewGroup level = post.frame;
        for (int i = 0; i < 5; i++) level = host(level, 0, 0, 1080, 1566 - (i == 0 ? 0 : 1));
        ComponentHost holder = clickableHost(level, 0, 0, 1080, 1565);
        FrameLayout player = add(holder, new FrameLayout(context()), 0, 0, 1080, 1565);
        player.setClickable(true);
        add(player, new View(context()), 0, 0, 1080, 1920);
        post.player = player;
        host(holder, 0, 0, 1080, 1565);
        buttons(post, 1813);
        return post;
    }

    /** An album: two hosts side by side in the media frame. */
    public static Post albumPost() {
        Post post = column(list(android.R.id.list), 1515);
        post.frame = host(post.column, 0, 304, 1080, 1385);
        post.photo = host(post.frame, 0, 0, 536, 533);
        host(post.frame, 544, 0, 1080, 533);
        buttons(post, 1385);
        return post;
    }

    /** A colored background post: the text is one clickable host as wide as the column, with nothing inside. */
    public static Post backgroundPost() {
        Post post = column(list(android.R.id.list), 739);
        post.frame = clickableHost(post.column, 0, 181, 1080, 609);
        buttons(post, 609);
        return post;
    }

    /**
     * A text post on a full-size colored background (D#777): one clickable host as wide as the
     * column and about as tall, with nothing inside, that opens the post full screen.
     */
    public static Post fullBackgroundPost() {
        Post post = column(list(android.R.id.list), 1335);
        post.frame = clickableHost(post.column, 0, 181, 1080, 1205);
        buttons(post, 1205);
        return post;
    }

    /** A post with a strip under its text as wide as the column: a prompt, never media. */
    public static Post stripPost() {
        Post post = column(list(android.R.id.list), 739);
        post.frame = host(post.column, 0, 304, 1080, 428);
        host(post.frame, 34, 20, 600, 104);
        buttons(post, 428);
        return post;
    }

    /**
     * A row of reels in the feed: a list of its own inside the row, each reel a LithoView whose
     * player sits under three hosts. Answers the host right above the player.
     */
    public static ComponentHost reelInARow() {
        ViewGroup list = list(android.R.id.list);
        LithoView row = add(list, new LithoView(context()), 0, -1293, 1080, 85);
        ComponentHost first = host(row, 0, 0, 1080, 1372);
        ComponentHost second = host(first, 0, 0, 1080, 1372);
        FrameLayout pager = add(second, new FrameLayout(context()), 0, 125, 1080, 1338);
        FrameLayout reels = add(pager, new FrameLayout(context()), 0, 0, 1080, 1213);
        LithoView reel = add(reels, new LithoView(context()), 34, 0, 717, 1213);
        ComponentHost tap = clickableHost(reel, 0, 0, 683, 1213);
        ComponentHost inner = host(tap, 0, 0, 683, 1213);
        ComponentHost holder = host(inner, 0, 0, 683, 1213);
        add(holder, new FrameLayout(context()), 0, 0, 683, 1213);
        return holder;
    }

    /** Hands every host of [view]'s tree to the hook the way each one's dispatchDraw does. */
    public static void drawAll(View view) {
        if (!(view instanceof ViewGroup)) return;
        ViewGroup group = (ViewGroup) view;
        // A LithoView draws through the same dispatchDraw, as every Litho host does.
        if (view instanceof ComponentHost || view instanceof LithoView) RoundedFeedMedia.frame(group);
        for (int i = 0; i < group.getChildCount(); i++) drawAll(group.getChildAt(i));
    }

    /** Whether [view] has the rounded outline. */
    public static boolean rounded(View view) {
        return view.getClipToOutline() && view.getOutlineProvider() == RoundedFeedMedia.CORNERS;
    }

    /** The hook with its switch on, for the settings tests: true when it rounded a photo's frame. */
    public static boolean roundsAFrame() {
        Post post = photoPost();
        RoundedFeedMedia.frame(post.frame);
        return rounded(post.frame);
    }
}
