/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.extension.facebook.reels;

import androidx.annotation.Nullable;

import java.util.ArrayList;
import java.util.List;

import app.morphe.extension.facebook.download.PostDetails;
import app.morphe.extension.facebook.feed.GenAiReelFilter;
import app.morphe.extension.facebook.settings.FamilyNames;
import app.morphe.extension.facebook.settings.Settings;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.diagnostics.FeedFilterCounters;
import app.morphe.extension.shared.diagnostics.HookStatus;

/**
 * Hide photo posts in Reels (#267): Facebook mixes still photo posts into the Reels tab between the
 * videos, and text posts too (D#763: friends' posts and posts from groups). With the switch on, an
 * item whose story's attachments show a photo and no video comes off its page and its section, in
 * Clean up Reels' page and section filters ({@link FollowedReels}), and so does one whose story has
 * nothing attached at all, nor the post it shares ({@link #TEXT}). The
 * media are read off the story the way {@code StoryOverlayVideo} finds a story's video: each
 * attachment's {@code media}, by its GraphQL type name, the field cache first. An album's attachment
 * keeps its photos one level down, and a shared post keeps them on the post it shares, so those are
 * read too. A reel keeps its Video there (all 208 items of a 591 Reels tab on the S22 read as video,
 * none as no media, 2026-12-22), so a story with any video stays, one inside an album included, and
 * so does one whose media can't be read or isn't a photo, counted on {@link #ROUTE} under what the
 * read found, so a report shows what the cards between the videos were. Only a story whose
 * attachment list reads, and reads empty, counts as a text post: a story whose tree is gone with
 * nothing in its field cache says nothing about what it holds, and stays.
 */
public final class ReelPhotos {
    /** The route each item read is counted on, while the switch is on. */
    static final String ROUTE = "Hide photo posts in Reels";

    /** What a read found, for the report. */
    static final String PHOTO = "photo post";
    /** A post with nothing attached, its own words alone, on a colored background or not (D#763). */
    static final String TEXT = "text post";
    static final String VIDEO = "video";
    static final String NO_MEDIA = "no media";
    static final String OTHER = "other media ";

    /** The GraphQL type names of a story's attachment media. */
    static final String PHOTO_TYPE = "Photo";
    static final String VIDEO_TYPE = "Video";

    /**
     * What {@link Media#of} answers alone for a story whose attachments, and the shared post's, read
     * as none at all. No GraphQL type name has a space in it.
     */
    static final String NOTHING_ATTACHED = "nothing attached";

    /**
     * The type names of the media a story's attachments carry, in order, unreadable ones left out, or
     * {@link #NOTHING_ATTACHED} alone when it has no attachments to read.
     */
    interface Media {
        List<String> of(Object story);
    }

    private static final int ATTACHMENTS = "attachments".hashCode();
    private static final int MEDIA = "media".hashCode();
    private static final int ATTACHED_STORY = "attached_story".hashCode();
    /** An album's attachments: the ones it shows, and the whole list, whose {@code nodes} they are. */
    private static final int SUBATTACHMENTS = "subattachments".hashCode();
    private static final int ALL_SUBATTACHMENTS = "all_subattachments".hashCode();
    private static final int NODES = "nodes".hashCode();

    /**
     * The story's own attachments, the path Facebook's post renderer reads, or the shared post's when
     * the story itself shows no media.
     */
    static final Media PATCHED = story -> {
        List<String> types = new ArrayList<>();
        List<?> own = PostDetails.cachedTrees(story, ATTACHMENTS);
        addMediaOf(types, own, true);
        if (types.isEmpty()) {
            Object shared = PostDetails.cachedTree(story, ATTACHED_STORY);
            List<?> sharedAttachments = shared == null ? null : PostDetails.cachedTrees(shared, ATTACHMENTS);
            if (shared != null) addMediaOf(types, sharedAttachments, true);
            // Nothing attached: the list read and was empty, and a shared post's too.
            if (types.isEmpty() && own != null && own.isEmpty()
                    && (shared == null || sharedAttachments != null && sharedAttachments.isEmpty())) {
                types.add(NOTHING_ATTACHED);
            }
        }
        return types;
    };

    private ReelPhotos() {
    }

    /** Adds the type of each attachment's media to [types], an album's own attachments too when [albums]. */
    private static void addMediaOf(List<String> types, @Nullable List<?> attachments, boolean albums) {
        if (attachments == null) return;
        for (Object attachment : attachments) {
            if (attachment == null) continue;
            String type = typeName(PostDetails.cachedTree(attachment, MEDIA));
            if (type != null) types.add(type);
            if (!albums) continue;
            addMediaOf(types, PostDetails.cachedTrees(attachment, SUBATTACHMENTS), false);
            Object whole = PostDetails.cachedTree(attachment, ALL_SUBATTACHMENTS);
            if (whole != null) addMediaOf(types, PostDetails.cachedTrees(whole, NODES), false);
        }
    }

    /** The switch. Off, unreadable, or asked before the settings are ready, items stay. */
    static boolean switchedOn() {
        try {
            return Utils.settingsReady() && Settings.HIDE_REEL_PHOTO_POSTS.get();
        } catch (Throwable failure) {
            HookStatus.threw(FamilyNames.REEL_DECLUTTER, "photo posts switch read", failure);
            return false;
        }
    }

    /** Whether [kind] takes the item off. */
    static boolean hides(String kind) {
        return PHOTO.equals(kind) || TEXT.equals(kind);
    }

    /** Whether the item comes off its page, counted on {@link #ROUTE} under what the read found. */
    static boolean drops(@Nullable Object item, String modelClassName, Media media) {
        String kind = kindOf(item, modelClassName, media);
        FeedFilterCounters.sawList(ROUTE, 1);
        FeedFilterCounters.sawKind(ROUTE, kind);
        if (!hides(kind)) return false;
        FeedFilterCounters.removed(ROUTE, 1, kind);
        return true;
    }

    /** What one item counts as, by its story's attachment media. Never throws. */
    static String kindOf(@Nullable Object item, String modelClassName, Media media) {
        Object story;
        try {
            story = GenAiReelFilter.reelStory(item, modelClassName);
        } catch (Throwable failure) {
            HookStatus.threw(FamilyNames.REEL_DECLUTTER, "reel story reader", failure);
            return ReelLanguages.READ_FAILED;
        }
        if (story == null) return ReelLanguages.NO_STORY;
        List<String> types;
        try {
            types = media.of(story);
        } catch (Throwable failure) {
            HookStatus.threw(FamilyNames.REEL_DECLUTTER, "reel story media", failure);
            return ReelLanguages.READ_FAILED;
        }
        if (types == null || types.isEmpty()) return NO_MEDIA;
        if (types.contains(VIDEO_TYPE)) return VIDEO;
        if (types.contains(PHOTO_TYPE)) return PHOTO;
        if (types.size() == 1 && NOTHING_ATTACHED.equals(types.get(0))) return TEXT;
        return OTHER + types.get(0);
    }

    /** The model's GraphQL type name, asked only of a model whose native tree is still there. */
    @Nullable
    private static String typeName(@Nullable Object model) {
        if (model == null) return null;
        try {
            Object valid = model.getClass().getMethod("isValidGraphServicesJNIModel").invoke(model);
            if (!Boolean.TRUE.equals(valid)) return null;
            Object name = model.getClass().getMethod("getTypeName").invoke(model);
            return name instanceof String ? (String) name : null;
        } catch (Throwable unreadable) {
            return null;
        }
    }
}
