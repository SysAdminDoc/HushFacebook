/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.extension.facebook.download;

import android.content.Context;
import android.view.Menu;
import android.view.MenuItem;
import android.view.View;

import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

import app.morphe.extension.facebook.settings.FamilyNames;
import app.morphe.extension.facebook.settings.Settings;
import app.morphe.extension.shared.L10n;
import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.diagnostics.DiagnosticCategory;
import app.morphe.extension.shared.diagnostics.HookStatus;

/**
 * The Save photo item that Download any photo's second switch adds to the menu of a post holding
 * photos, through the same hook Download any video's item uses.
 *
 * <p>Facebook fills every post's menu through one call, and the patch calls {@link #add} right
 * after it. The item goes below Facebook's own rows and none of them changes. A post with one
 * photo gets Save photo, which saves it; a post whose attachment lists several (an album, as
 * Facebook draws a collage) gets Save all photos, which saves each of them one after another. An
 * album counting more photos than the feed sent with the post gets the rest from {@link AlbumPages},
 * which asks for them the way Facebook's own photo viewer does (#702). A shared post's photos are
 * the shared post's. The photos are read while the menu opens, when
 * Facebook's models are still live, and each saves at the biggest size the post carries. With
 * {@link Settings#POST_MENU_PHOTO_SEARCH} on, a post with one photo also gets Search photo
 * ({@link PhotoSearch}), with or without Save photo's own switch.
 *
 * <p>With Save any photo off, both of its menu switches off, paused, or before the settings are
 * ready, the menu is Facebook's own.
 * Nothing here names a class or member Facebook renames: the post and its attachments are kept
 * GraphQL models whose getters the patch finds by the field each one reads, and a photo's images
 * are read through the tree accessors Facebook keeps.
 */
public final class PhotoMenuItem {

    private PhotoMenuItem() {}

    /** The source every event of the item carries in the diagnostic report. */
    static final String SOURCE = "PhotoMenuItem";

    private static final String GRAPHQL_STORY = "com.facebook.graphql.model.GraphQLStory";
    private static final String GRAPHQL_STORY_ATTACHMENT = "com.facebook.graphql.model.GraphQLStoryAttachment";

    /** What GraphQL calls a photo. A video's media is a Video and gets Download any video's item. */
    static final String PHOTO_TYPE = "Photo";

    /** How many shared posts deep the photos are looked for, as the video item does. */
    private static final int MAX_SHARE_DEPTH = 4;

    /** The most photos one tap saves, so a huge album can't keep a save running for long. */
    static final int MAX_PHOTOS = 50;

    /**
     * An attachment's whole list of photos, which Facebook's builder copies with the attachment and
     * its collage tap reads: how many the album holds, and the ones sent with the post as nodes,
     * each holding its photo as media. The feed's own subattachments stop at the first photos of a
     * big album (#702).
     */
    static final int ALL_SUBATTACHMENTS = "all_subattachments".hashCode();
    static final int NODES = "nodes".hashCode();
    static final int COUNT = "count".hashCode();
    static final int MEDIA = "media".hashCode();

    /**
     * An album attachment's target is the album, and its media connection counts every photo the
     * album holds. That count is what Facebook's own collage takes its "+20" tile from (the feed
     * didn't send {@link #ALL_SUBATTACHMENTS} for the S22's 24-photo NASA post, 589, #702), and the
     * connection's edges, each holding a photo as its node, are read too in case they came along.
     */
    static final int TARGET = "target".hashCode();
    static final int EDGES = "edges".hashCode();
    static final int NODE = "node".hashCode();

    /**
     * One photo of the post: its biggest image, what the file name can say of it, and its id when
     * the save read it, which tells a photo an album's pages send again from a new one (#702).
     */
    static final class Photo {
        final String id;
        final String url;
        final String searchUrl;
        final PostDetails details;
        final boolean eligible;

        Photo(String url, PostDetails details) {
            this(null, url, details);
        }

        Photo(String id, String url, PostDetails details) {
            this(id, url, url, details, false);
        }

        private Photo(String id, String url, String searchUrl, PostDetails details, boolean eligible) {
            this.searchUrl = searchUrl;
            this.eligible = eligible;
            this.id = id;
            this.url = url;
            this.details = details;
        }
    }

    /**
     * The photos {@link #photosOf} found, how many more the post's albums count than it sent, and
     * whether every album it read said how many photos it holds. For the first attachment counting
     * more than it sent, the attachment itself, the post, and the id of the last photo it sent,
     * where {@link AlbumPages} starts fetching the rest.
     */
    static final class Album extends ArrayList<Photo> {
        int notSent;
        boolean countKnown = true;
        Object pagedFrom;
        Object story;
        String lastListedId;
    }

    /**
     * Adds the item to [menu] when the post Facebook filled it for holds photos.
     *
     * <p>[item] is what the menu was built for: the post, or one of its attachments.
     * [attachmentsGetter], [mediaGetter], [attachedStoryGetter] and [subattachmentsGetter] are the
     * real names of the post's attachment list, an attachment's media, the post a share wraps and
     * an attachment's own list of attachments. [icon] is the drawable Facebook's own Download row
     * uses in this build. Never throws: this runs inside Facebook's menu code.
     */
    public static void add(Menu menu, View anchor, Object item, int icon, String attachmentsGetter,
                           String mediaGetter, String attachedStoryGetter, String subattachmentsGetter) {
        try {
            boolean save = enabled();
            boolean search = PhotoSearch.enabled();
            if (!(save || search || PhotoSearch.lensEnabled()) || menu == null) return;
            HookStatus.invoked(FamilyNames.PHOTO_DOWNLOAD);

            List<Photo> photos = photosOf(item, attachmentsGetter, mediaGetter, attachedStoryGetter, subattachmentsGetter);
            if (photos.isEmpty()) return;

            Context context = anchor == null ? null : anchor.getContext();
            // A search takes one picture, so an album's menu doesn't get it. With Download first,
            // each row goes above the rows before it in Facebook's menu, so there Search photo goes
            // in first to land under Save photo.
            boolean searchable = search && photos.size() == 1;
            boolean searchFirst = searchable && Settings.POST_MENU_DOWNLOAD_FIRST.get() && !MenuTop.androids(menu);
            if (searchFirst) addSearch(menu, context, photos.get(0).searchUrl);
            if (save) {
                MenuItem entry = MenuTop.add(menu, photos.size() == 1 ? L10n.t("Save photo") : L10n.t("Save all photos"));
                if (entry != null) {
                    if (icon != 0) entry.setIcon(icon);
                    entry.setOnMenuItemClickListener(tapped -> {
                        tap(context, photos);
                        return true;
                    });
                }
            }
            if (searchable && !searchFirst) addSearch(menu, context, photos.get(0).searchUrl);
            if (photos.size() == 1 && photos.get(0).eligible && photos instanceof Album
                    && ((Album) photos).notSent == 0 && ((Album) photos).countKnown) {
                PhotoSearch.addPhoto(menu, context, photos.get(0).searchUrl);
            }
            HookStatus.bound(FamilyNames.PHOTO_DOWNLOAD, "post menu photo item");
        } catch (Throwable t) {
            HookStatus.threw(FamilyNames.PHOTO_DOWNLOAD, "post menu photo item", t);
            Logger.diagnosticError(DiagnosticCategory.DOWNLOADS, SOURCE,
                () -> "could not add Save photo to a post's menu", t);
        }
    }

    private static void addSearch(Menu menu, Context context, String url) {
        MenuItem entry = MenuTop.add(menu, L10n.t("Search photo"));
        if (entry == null) return;
        entry.setOnMenuItemClickListener(tapped -> {
            PhotoSearch.tap(context, url);
            return true;
        });
    }

    /** Both switches on, Hushfacebook running and its settings ready. */
    static boolean enabled() {
        return Utils.settingsReady() && Settings.DOWNLOAD_PHOTOS.get() && Settings.POST_MENU_PHOTO_SAVE.get();
    }

    /**
     * A tap on the item: the saves, or a message saying they didn't start. The report says why in
     * either case, never with an address or a file name. Answers the thread running the saves, or
     * null when none started.
     */
    static Thread tap(Context context, List<Photo> photos) {
        try {
            // A menu can stay open while a switch goes off. The tap then does nothing, quietly.
            if (!enabled()) {
                Logger.diagnosticInfo(DiagnosticCategory.DOWNLOADS, SOURCE,
                    () -> "Save photo tapped after its switch went off");
                return null;
            }
            return save(context, photos, "on a post's menu");
        } catch (Throwable t) {
            // It runs inside Facebook's click dispatch, on the thread that draws the app.
            HookStatus.threw(FamilyNames.PHOTO_DOWNLOAD, "post menu photo tap", t);
            Logger.diagnosticError(DiagnosticCategory.DOWNLOADS, SOURCE, () -> "the Save photo tap failed", t);
            return null;
        }
    }

    /**
     * Saves [photos], or says they didn't start. [where] names the tap in the report, and the
     * caller asks its own switches first. Answers the thread running the saves, or null when none
     * started.
     */
    static Thread save(Context context, List<Photo> photos, String where) {
        try {
            Context application = context == null ? Utils.getContext() : context.getApplicationContext();
            int notSent = photos instanceof Album ? ((Album) photos).notSent : 0;
            boolean countUnknown = photos instanceof Album && !((Album) photos).countKnown;
            Logger.diagnosticInfo(DiagnosticCategory.DOWNLOADS, SOURCE,
                () -> "Save photo tapped " + where + ", " + photos.size() + " photo(s)"
                    + (notSent > 0 ? ", " + notSent + " more counted but not sent with the post" : ""));
            if (MediaDownload.busy(application)) return null;
            if (notSent > 0) {
                // Fetch the rest the way Facebook's viewer does, and save them all (#702).
                Thread all = AlbumPages.saveAll(application, context, (Album) photos);
                if (all != null) return all;
            }
            List<String> urls = new ArrayList<>();
            List<PostDetails> details = new ArrayList<>();
            for (Photo photo : photos) {
                urls.add(photo.url);
                details.add(photo.details);
            }
            Thread saves = MediaDownload.savePhotos(application, urls, details);
            if (saves == null) {
                Feedback.show(application, L10n.t(application, "Couldn't save the photos. Try again in a moment."), true);
            } else if (notSent > 0) {
                // Say it rather than finish quietly short (#702).
                Feedback.show(application, L10n.f(application,
                    "Saving %1$d photos. Open the album for the other %2$d.",
                    photos.size(), notSent), true);
            } else if (countUnknown && photos.size() > 1) {
                // Facebook didn't say how many the album holds, so say how many this save takes.
                Feedback.show(application, L10n.f(application,
                    "Saving the %1$d photos Facebook sent with the post.", photos.size()), true);
            } else if (photos.size() > 1 && !MediaDownload.quietSaves()) {
                // The photos save as one batch with no toast of their own, so its start is said here (#702).
                Feedback.show(application, L10n.f(application, "Saving %1$d photos...", photos.size()), false);
            }
            return saves;
        } catch (Throwable t) {
            // It runs inside Facebook's click dispatch, on the thread that draws the app.
            HookStatus.threw(FamilyNames.PHOTO_DOWNLOAD, "post menu photo tap", t);
            Logger.diagnosticError(DiagnosticCategory.DOWNLOADS, SOURCE, () -> "the Save photo tap failed", t);
            return null;
        }
    }

    /**
     * The photos of [item], in the order the post shows them, at most {@link #MAX_PHOTOS}: for each
     * attachment of the post, its own attachments' photos when it lists some, or else its own
     * media when that's a photo. An album whose whole list, or whose target's media edges, sent more
     * photos than the feed's list gets every one of them, and one that counts more photos than were
     * sent (in its whole list or, as Facebook's collage counts, its target's media) says how many in
     * {@link Album#notSent}, or that it can't tell in {@link Album#countKnown} (#702). A post sharing another post is followed to the shared one first,
     * as Facebook's own menu finds a post's media. An attachment's menu reads that attachment only.
     * Media that isn't a photo, and a photo with no image address, are left out.
     */
    static List<Photo> photosOf(Object item, String attachmentsGetter, String mediaGetter,
                                String attachedStoryGetter, String subattachmentsGetter) {
        return photosOf(item, attachmentsGetter, mediaGetter, attachedStoryGetter, subattachmentsGetter, MAX_PHOTOS, true);
    }

    /**
     * Whether [item] holds a photo {@link #photosOf} would find, read without what the file name
     * needs, for a check that runs each time a post's row is built.
     */
    static boolean holdsPhoto(Object item, String attachmentsGetter, String mediaGetter,
                              String attachedStoryGetter, String subattachmentsGetter) {
        return !photosOf(item, attachmentsGetter, mediaGetter, attachedStoryGetter, subattachmentsGetter, 1, false).isEmpty();
    }

    private static List<Photo> photosOf(Object item, String attachmentsGetter, String mediaGetter,
                                        String attachedStoryGetter, String subattachmentsGetter, int max, boolean details) {
        if (item == null) return Collections.emptyList();
        List<Object> attachments = new ArrayList<>();
        Object story = null;
        if (isA(item, GRAPHQL_STORY_ATTACHMENT)) {
            attachments.add(item);
        } else {
            story = postOf(item, attachedStoryGetter);
            if (story == null) return Collections.emptyList();
            Object list = call(story, attachmentsGetter);
            if (list instanceof List) attachments.addAll((List<?>) list);
        }

        Album photos = new Album();
        for (Object attachment : attachments) {
            if (attachment == null) continue;
            Object listed = call(attachment, subattachmentsGetter);
            List<?> subattachments = listed instanceof List ? (List<?>) listed : Collections.emptyList();
            // Only a save reads the whole list: the row check runs as each post is drawn.
            // The feed copies a big album's attachment, so its fields can sit only in the copy's cache.
            Object all = details ? PostDetails.cachedTree(attachment, ALL_SUBATTACHMENTS) : null;
            List<?> nodes = all == null ? null : PostDetails.cachedTrees(all, NODES);
            // Only an album reads its target: a one-photo post's target is that photo.
            Object albumMedia = details && (!subattachments.isEmpty() || nodes != null)
                ? PostDetails.cachedTree(PostDetails.cachedTree(attachment, TARGET), MEDIA) : null;
            List<?> edges = albumMedia == null ? null : PostDetails.cachedTrees(albumMedia, EDGES);
            int listedCount = subattachments.size();
            int nodeCount = nodes == null ? 0 : nodes.size();
            int edgeCount = edges == null ? 0 : edges.size();
            int sent = Math.max(listedCount, Math.max(nodeCount, edgeCount));
            int before = photos.size();
            if (nodeCount > listedCount && nodeCount >= edgeCount) {
                for (Object node : nodes) {
                    if (node != null) addPhoto(photos, PostDetails.cachedTree(node, MEDIA), story, max, details);
                }
            } else if (edgeCount > listedCount) {
                for (Object edge : edges) {
                    if (edge != null) addPhoto(photos, PostDetails.cachedTree(edge, NODE), story, max, details);
                }
            } else if (!subattachments.isEmpty()) {
                for (Object sub : subattachments) {
                    if (sub != null) addPhoto(photos, call(sub, mediaGetter), story, max, details);
                }
            } else {
                addPhoto(photos, call(attachment, mediaGetter), story, max, details);
            }
            long wholeCount = all == null ? -1 : PostDetails.cachedCount(all, COUNT);
            long albumCount = albumMedia == null ? -1 : PostDetails.cachedCount(albumMedia, COUNT);
            long counted = Math.max(wholeCount, albumCount);
            if (counted > sent) {
                photos.notSent += (int) Math.min(counted - sent, MAX_PHOTOS);
                if (photos.pagedFrom == null) {
                    photos.pagedFrom = attachment;
                    photos.story = story;
                    photos.lastListedId = photos.size() > before ? photos.get(photos.size() - 1).id : null;
                }
            }
            if (counted < 0 && sent > 1) photos.countKnown = false;
            if (details) {
                final boolean live = PostDetails.isLiveTree(attachment);
                final boolean whole = all != null;
                final int nodesSeen = nodes == null ? -1 : nodeCount;
                final int edgesSeen = edges == null ? -1 : edgeCount;
                Logger.diagnosticDebug(DiagnosticCategory.DOWNLOADS, SOURCE, () -> "album attachment: "
                    + (live ? "live" : "copied") + ", whole list " + (whole ? "found" : "missing") + ", "
                    + listedCount + " listed, " + nodesSeen + " nodes, count " + wholeCount
                    + ", album media " + (albumMedia != null ? "found" : "missing") + ", "
                    + edgesSeen + " edges, album count " + albumCount);
            }
            if (photos.size() >= max) break;
        }
        return photos;
    }

    private static void addPhoto(List<Photo> photos, Object media, Object story, int max, boolean details) {
        if (photos.size() >= max) return;
        Photo photo = photoOf(media, story, details);
        if (photo != null) photos.add(photo);
    }

    /**
     * [media] as a photo of [story] to save, with its id and what the file name needs, or null when
     * it isn't a photo or has no image address. {@link AlbumPages} reads each photo of an album's
     * pages this way.
     */
    static Photo photoOf(Object media, Object story) {
        return photoOf(media, story, true);
    }

    private static Photo photoOf(Object media, Object story, boolean details) {
        if (media == null || !PHOTO_TYPE.equals(typeName(media))) return null;
        // Only saves need the viewer's larger copy. Row checks and searches use the post's own image.
        String url = details ? PhotoSave.saveAddress(media) : PhotoSave.largest(media);
        if (url == null) return null;
        if (!details) return new Photo(url, null);
        String id = PostDetails.string(media, PostDetails.ID);
        boolean eligible = PhotoSearch.lensEnabled() && !PhotoSearch.restricted(story) && PhotoSearch.permitted(media);
        String searchUrl = eligible || PhotoSearch.enabled() ? PhotoSave.largest(media) : null;
        return new Photo(id, url, searchUrl, PostDetails.read(id, media, story), eligible);
    }

    /** The post [item] is, followed through the posts it shares, or null when it's no post. */
    private static Object postOf(Object item, String attachedStoryGetter) {
        if (!isA(item, GRAPHQL_STORY)) return null;
        Object story = item;
        for (int depth = 0; depth < MAX_SHARE_DEPTH; depth++) {
            Object shared = call(story, attachedStoryGetter);
            if (shared == null) break;
            story = shared;
        }
        return story;
    }

    // ---------------------------------------------------------------- reflection

    private static boolean isA(Object value, String className) {
        if (value == null) return false;
        for (Class<?> type = value.getClass(); type != null; type = type.getSuperclass()) {
            if (type.getName().equals(className)) return true;
        }
        return false;
    }

    /**
     * The answer of the public getter [name] of [host]. A getter that isn't there is a build that
     * moved it, which Hook status reports; any other failure is only a post without that part.
     */
    private static Object call(Object host, String name) {
        if (host == null || name == null) return null;
        Method method;
        try {
            method = host.getClass().getMethod(name);
        } catch (NoSuchMethodException moved) {
            HookStatus.missingMember(FamilyNames.PHOTO_DOWNLOAD, "method", host.getClass().getName(), name);
            return null;
        }
        try {
            return method.invoke(host);
        } catch (Throwable t) {
            return null;
        }
    }

    /** The model's GraphQL type name, asked only of a model whose native tree is still there. */
    private static String typeName(Object model) {
        try {
            Object valid = model.getClass().getMethod("isValidGraphServicesJNIModel").invoke(model);
            if (!Boolean.TRUE.equals(valid)) return null;
            Object name = model.getClass().getMethod("getTypeName").invoke(model);
            return name instanceof String ? (String) name : null;
        } catch (Throwable t) {
            return null;
        }
    }
}
