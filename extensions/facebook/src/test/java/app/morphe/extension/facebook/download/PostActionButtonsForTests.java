/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.extension.facebook.download;

import org.robolectric.RuntimeEnvironment;

import java.util.Arrays;
import java.util.List;

import app.morphe.extension.facebook.feed.PostRowTaps;
import app.morphe.extension.facebook.feed.PostSaveButton;

/**
 * The Post action buttons hooks, for a test outside this package: a row's type list and a video
 * post's row, handed over the way the patch hands them.
 */
public final class PostActionButtonsForTests {
    private PostActionButtonsForTests() {
    }

    /** Stands in for Facebook's SAVE button type. */
    static final String SAVE = "SAVE";

    /** True when a row of Like, Comment and Share gets Save. */
    public static boolean addsSave() {
        return PostSaveButton.types(Arrays.asList("LIKE", "COMMENT", "SHARE"), SAVE).contains(SAVE);
    }

    /**
     * True when a row with Facebook's own Save loses it (#541). With every switch on, hiding Save wins
     * over adding it, so this is the Save probe that runs then.
     */
    public static boolean hidesSave() {
        return !PostSaveButton.types(Arrays.asList("REACT", SAVE, "SHARE"), SAVE).contains(SAVE);
    }

    /** True when the row's count picker is told to write Save's count (#721). */
    public static boolean countsSaves() {
        return PostSaveButton.countsSaves("Save");
    }

    /** True when a row with Save added tries its counts with Save as an icon before it drops Share's count (#721). */
    public static boolean keepsCountsBeforeWords() {
        List<String> words = Arrays.asList("Like", "Comment", "Share", "Save");
        List<String> counts = Arrays.asList("12 likes", "3 comments", "5 shares", null);
        List<List<String>> facebook = Arrays.asList(Arrays.asList("12 likes", "3 comments", "5 shares", "Save"),
                Arrays.asList("12 likes", "3 comments", "Share", "Save"), words);
        return PostSaveButton.labelCandidates(facebook, words, counts, words).size() > facebook.size();
    }

    /** True when a row of Like (Facebook's REACT), Comment and Share loses Like. */
    public static boolean hidesLike() {
        return !PostSaveButton.types(Arrays.asList("REACT", "COMMENT", "SHARE"), SAVE).contains("REACT");
    }

    /** True when a row of Like, Share and the Stars and gifts button (Facebook's STARS) loses Stars (#483). */
    public static boolean hidesStars() {
        return !PostSaveButton.types(Arrays.asList("REACT", "SHARE", "STARS"), SAVE).contains("STARS");
    }

    /** True when the row under a post is drawn without its own tap (#540). */
    public static boolean leavesTheTapOff() {
        return PostRowTaps.ignoreRowTaps();
    }

    /** True when a video post's row gets a Download button, with Download any video in the build. */
    public static boolean addsDownload() {
        Boolean before = PostDownloadButton.videoInBuildForTests;
        PostDownloadButton.videoInBuildForTests = true;
        try {
            return PostDownloadButton.click(VideoMenuItemForTests.videoPost(), RuntimeEnvironment.getApplication(),
                    VideoMenuItemForTests.ATTACHMENTS, VideoMenuItemForTests.MEDIA,
                    VideoMenuItemForTests.ATTACHED_STORY, PhotoMenuItemForTests.SUBATTACHMENTS) != null;
        } finally {
            PostDownloadButton.videoInBuildForTests = before;
        }
    }
}
