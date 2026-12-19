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
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import app.morphe.extension.facebook.media.AudioDelay;
import app.morphe.extension.facebook.media.PostMenuSpeed;
import app.morphe.extension.facebook.media.SkipSilence;
import app.morphe.extension.facebook.misc.MenuOrder;
import app.morphe.extension.facebook.misc.PostMenuItems;
import app.morphe.extension.facebook.misc.WindowsAbove;
import app.morphe.extension.facebook.settings.FamilyNames;
import app.morphe.extension.facebook.settings.Settings;
import app.morphe.extension.shared.L10n;
import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.diagnostics.DiagnosticCategory;
import app.morphe.extension.shared.diagnostics.HookStatus;

/**
 * The Download to phone item that Download any video adds to the menu of a post holding a video,
 * in the feed and in Watch.
 *
 * <p>Facebook fills every post's menu through one call, and the patch calls {@link #add} right
 * after that call returns. The item goes below Facebook's own and none of them changes, its own
 * Download video included on the posts where it offers one. With the switch off, paused, or
 * before the settings are ready, the menu is Facebook's own. While links are sent instead of saved
 * ({@link SendLink}), the item is Send to app and hands over the video's facebook.com link. A post
 * holding several videos, as an album of them does, gets Save all videos, which saves them one
 * after another (#509). While Skip silent parts is on and a video has started, the same call adds that patch's row below
 * Facebook's ({@link SkipSilence}), so it shows only where Download any video is patched too, and
 * not while Post menu items keeps it out ({@link PostMenuItems#keepsOut}, #475).
 * Playback speed in the post menu adds its Playback speed row the same way ({@link PostMenuSpeed}).
 *
 * <p>Nothing here names a class or member that Facebook renames. The post and its attachment are
 * kept GraphQL model classes, and the patch finds their getters by the GraphQL field each one
 * reads and hands their names over. The media's own fields are read the way Facebook's code reads
 * them, by the hash of the field's GraphQL name.
 */
public final class VideoMenuItem {

    private VideoMenuItem() {}

    /** The source every event of the item carries in the diagnostic report. */
    static final String SOURCE = "VideoMenuItem";

    private static final String GRAPHQL_STORY = "com.facebook.graphql.model.GraphQLStory";
    private static final String GRAPHQL_STORY_ATTACHMENT = "com.facebook.graphql.model.GraphQLStoryAttachment";

    /**
     * The media's fields, by the hash Facebook's models use for a field name: the Java hash of
     * the GraphQL name, which doesn't move when Redex renames the code around it.
     */
    static final int ID = "id".hashCode();
    static final int PLAYABLE_URL = "playable_url".hashCode();
    static final int HD_PLAYABLE_URL = "hd_playable_url".hashCode();

    /** What GraphQL calls a video. A photo post's media is a Photo. */
    static final String VIDEO_TYPE = "Video";

    /** How many shared posts deep the video is looked for, as Facebook's own menu does. */
    private static final int MAX_SHARE_DEPTH = 4;

    /** The most videos one tap saves, as a tap saves at most {@link PhotoMenuItem#MAX_PHOTOS} photos. */
    static final int MAX_VIDEOS = 50;

    /** Audio delay has its own call so this row works even without Download any video patched. */
    public static void addAudioDelay(Menu menu, View anchor, Object item, int icon, String attachmentsGetter,
                                     String mediaGetter, String attachedStoryGetter, String subattachmentsGetter) {
        try {
            if (menu == null || anchor == null || AudioDelay.forReel(null) == null) return;
            for (Object media : videoMedia(item, attachmentsGetter, mediaGetter, attachedStoryGetter,
                    subattachmentsGetter, MAX_VIDEOS)) {
                String id = cachedString(media, ID);
                if (id == null || id.isEmpty()) continue;
                AudioDelay delay = AudioDelay.forReel(id);
                if (delay == null) continue;
                MenuItem row = menu.add(delay.title());
                if (row != null) row.setOnMenuItemClickListener(tapped -> {
                    delay.open(WindowsAbove.activityOf(anchor.getContext()));
                    return true;
                });
                return;
            }
        } catch (Throwable failure) {
            HookStatus.threw(FamilyNames.AUDIO_DELAY, "post menu", failure);
        }
    }

    /**
     * Adds the item to [menu] when the post Facebook filled it for holds a video.
     *
     * <p>[item] is what the menu was built for: the post, or one of its attachments.
     * [attachmentsGetter], [mediaGetter], [attachedStoryGetter] and [subattachmentsGetter] are the
     * real names of the post's attachment list, an attachment's media, the post a share wraps and
     * an attachment's own list of attachments. [icon] is the drawable Facebook's own Download video
     * row uses in this build. Never throws: this runs inside Facebook's menu code, and false is
     * always Facebook's own menu.
     */
    public static void add(Menu menu, View anchor, Object item, int icon, String attachmentsGetter,
                           String mediaGetter, String attachedStoryGetter, String subattachmentsGetter) {
        try {
            if (!Utils.settingsReady()) return;
            boolean download = Settings.DOWNLOAD_VIDEOS.get();
            boolean handOff = Settings.OPEN_IN_ANOTHER_APP.get();
            boolean saving = download || handOff;
            boolean silence = SkipSilence.offersRow();
            boolean speed = PostMenuSpeed.offersRow();
            boolean lens = PhotoSearch.lensEnabled();
            if (!saving && !silence && !speed && !lens) return;
            if (menu == null) return;
            if (saving) HookStatus.invoked(FamilyNames.VIDEO_DOWNLOAD);

            List<Video> videos = videosOf(item, attachmentsGetter, mediaGetter, attachedStoryGetter, subattachmentsGetter);
            if (videos.isEmpty()) return;

            // The rows that act on one video act on the post's first, the one its menu always meant.
            Video video = videos.get(0);
            boolean several = videos.size() > 1;
            Context context = anchor == null ? null : anchor.getContext();
            if (lens) {
                for (Video candidate : videos) {
                    if (candidate.eligible && PhotoSearch.addVideo(menu, context, candidate.id)) break;
                }
            }
            if (download) {
                String title = SendLink.sending() ? L10n.t("Send to app")
                    : several ? L10n.t("Save all videos") : L10n.t("Download to phone");
                MenuItem entry = MenuTop.add(menu, title);
                if (entry != null) {
                    if (icon != 0) entry.setIcon(icon);
                    entry.setOnMenuItemClickListener(tapped -> {
                        if (several) tapAll(context, videos, Collections.emptyList());
                        else tap(context, video);
                        return true;
                    });
                }
            }
            if (handOff) {
                MenuItem entry = MenuTop.add(menu, L10n.t("Open in another app"));
                if (entry != null) {
                    entry.setOnMenuItemClickListener(tapped -> {
                        OpenInAnotherApp.open(context, video);
                        return true;
                    });
                }
            }
            if (saving) HookStatus.bound(FamilyNames.VIDEO_DOWNLOAD, "video menu item");
            String quiet = silence ? SkipSilence.rowFor(video.id) : null;
            if (quiet != null && !PostMenuItems.keepsOut(PostMenuItems.SKIP_SILENT_PARTS)) {
                MenuItem entry = menu.add(SkipSilence.rowTitle(quiet));
                MenuOrder.ownRow(entry, PostMenuItems.SKIP_SILENT_PARTS);
                if (entry != null) {
                    entry.setOnMenuItemClickListener(tapped -> {
                        SkipSilence.flip(context, quiet);
                        return true;
                    });
                }
            }
            if (speed) {
                MenuItem entry = menu.add(PostMenuSpeed.rowTitle());
                PostMenuSpeed.remember(entry);
                if (entry != null) {
                    entry.setOnMenuItemClickListener(tapped -> {
                        PostMenuSpeed.open(context, video.id);
                        return true;
                    });
                }
            }
        } catch (Throwable t) {
            HookStatus.threw(FamilyNames.VIDEO_DOWNLOAD, "video menu", t);
            Logger.diagnosticError(DiagnosticCategory.DOWNLOADS, SOURCE,
                () -> "could not add Download to phone to a post's menu", t);
        }
    }

    /**
     * A tap on the item: the save, or a message saying it didn't start. The report says why in
     * either case, and never with an address or a file name.
     */
    static void tap(Context context, Video video) {
        try {
            // A menu can stay open while the switch goes off. The tap then does nothing, quietly.
            if (!Utils.settingsReady() || !Settings.DOWNLOAD_VIDEOS.get()) {
                Logger.diagnosticInfo(DiagnosticCategory.DOWNLOADS, SOURCE,
                    () -> "Download to phone tapped after its switch went off");
                return;
            }
            Context application = context == null ? Utils.getContext() : context.getApplicationContext();
            if (SendLink.sending()) {
                Logger.diagnosticInfo(DiagnosticCategory.DOWNLOADS, SOURCE, () -> "Send to app tapped");
                String link = SendLink.videoLink(video.id);
                if (link != null) {
                    SendLink.send(application, link);
                    return;
                }
                Logger.diagnosticError(DiagnosticCategory.DOWNLOADS, SOURCE,
                    () -> "the video names no id, so it has no link", null);
                Feedback.show(application, L10n.t(application, "Couldn't find this video's link"), true);
                return;
            }
            Logger.diagnosticInfo(DiagnosticCategory.DOWNLOADS, SOURCE, () -> "Download to phone tapped");
            if (MediaDownload.busy(application)) return;
            // With Ask before downloading on, only Continue starts the save (#511).
            if (AskBeforeDownload.askForVideo(context, () -> save(application, video))) return;
            // With Choose quality on each save on, the list asks first and its pick starts the save (#448).
            if (QualityChooser.ask(context, () -> save(application, video))) return;
            save(application, video);
        } catch (Throwable t) {
            // It runs inside Facebook's click dispatch, on the thread that draws the app.
            HookStatus.threw(FamilyNames.VIDEO_DOWNLOAD, "video menu tap", t);
            Logger.diagnosticError(DiagnosticCategory.DOWNLOADS, SOURCE, () -> "the Download to phone tap failed", t);
        }
    }

    /** The save of [video], or a message saying it didn't start. Answers whether it started. */
    private static boolean save(Context application, Video video) {
        if (MediaDownload.saveFeedVideo(application, video.details, video.hd, video.sd)) return true;
        Feedback.show(application,
            L10n.t(application, "Couldn't save it. Play it a moment and try again."), true);
        return false;
    }

    /**
     * A tap that saves several things of one post: [videos], and [photos] when the tap came from
     * the button under the post, which saves all of it (#509). One question and one quality pick
     * cover the lot. While links are sent instead, the videos' links go over together.
     */
    static void tapAll(Context context, List<Video> videos, List<PhotoMenuItem.Photo> photos) {
        try {
            if (!Utils.settingsReady() || !Settings.DOWNLOAD_VIDEOS.get()) {
                Logger.diagnosticInfo(DiagnosticCategory.DOWNLOADS, SOURCE,
                    () -> "Save all videos tapped after its switch went off");
                return;
            }
            Context application = context == null ? Utils.getContext() : context.getApplicationContext();
            if (SendLink.sending()) {
                sendAll(application, videos);
                return;
            }
            Logger.diagnosticInfo(DiagnosticCategory.DOWNLOADS, SOURCE,
                () -> "Save all tapped, " + videos.size() + " video(s) and " + photos.size() + " photo(s)");
            if (MediaDownload.busy(application)) return;
            QualityChooser.Save save = () -> saveAll(application, videos, photos);
            if (AskBeforeDownload.askForVideo(context, save::start)) return;
            if (QualityChooser.ask(context, save)) return;
            save.start();
        } catch (Throwable t) {
            // It runs inside Facebook's click dispatch, on the thread that draws the app.
            HookStatus.threw(FamilyNames.VIDEO_DOWNLOAD, "video menu tap", t);
            Logger.diagnosticError(DiagnosticCategory.DOWNLOADS, SOURCE, () -> "the Save all videos tap failed", t);
        }
    }

    private static void sendAll(Context application, List<Video> videos) {
        List<String> links = new ArrayList<>();
        for (Video video : videos) {
            String link = SendLink.videoLink(video.id);
            if (link != null) links.add(link);
        }
        Logger.diagnosticInfo(DiagnosticCategory.DOWNLOADS, SOURCE, () -> "Send to app tapped, " + links.size() + " link(s)");
        if (links.isEmpty()) {
            Logger.diagnosticError(DiagnosticCategory.DOWNLOADS, SOURCE, () -> "no video of the post names an id", null);
            Feedback.show(application, L10n.t(application, "Couldn't find this video's link"), true);
            return;
        }
        SendLink.send(application, String.join("\n", links));
    }

    private static boolean saveAll(Context application, List<Video> videos, List<PhotoMenuItem.Photo> photos) {
        if (MediaDownload.savePost(application, photos, videos) != null) return true;
        Feedback.show(application,
            L10n.t(application, "Couldn't save it. Play it a moment and try again."), true);
        return false;
    }

    /**
     * The videos of [item], in the order the post shows them, at most {@link #MAX_VIDEOS}: for each
     * attachment of the post, the videos among its own attachments, or else its own media when
     * that's one (#509). A post sharing another post is followed to the shared one first, the way
     * Facebook's own menu finds a post's media, and an attachment's menu reads that attachment only.
     * A video the post lists twice counts once.
     */
    static List<Video> videosOf(Object item, String attachmentsGetter, String mediaGetter,
                                String attachedStoryGetter, String subattachmentsGetter) {
        Object story = postOf(item, attachedStoryGetter);
        List<Video> videos = new ArrayList<>();
        for (Object media : videoMedia(item, attachmentsGetter, mediaGetter, attachedStoryGetter,
                subattachmentsGetter, MAX_VIDEOS)) {
            videos.add(Video.of(media, story));
        }
        return videos;
    }

    /**
     * Whether [item] holds a video {@link #videosOf} would find, read without what the file name
     * needs, for a check that runs each time a post's row is built.
     */
    static boolean holdsVideo(Object item, String attachmentsGetter, String mediaGetter,
                              String attachedStoryGetter, String subattachmentsGetter) {
        return !videoMedia(item, attachmentsGetter, mediaGetter, attachedStoryGetter, subattachmentsGetter, 1).isEmpty();
    }

    private static List<Object> videoMedia(Object item, String attachmentsGetter, String mediaGetter,
                                           String attachedStoryGetter, String subattachmentsGetter, int max) {
        if (item == null) return Collections.emptyList();
        List<Object> attachments = new ArrayList<>();
        if (isA(item, GRAPHQL_STORY_ATTACHMENT)) {
            attachments.add(item);
        } else {
            Object story = postOf(item, attachedStoryGetter);
            if (story == null) return Collections.emptyList();
            Object list = call(story, attachmentsGetter);
            if (list instanceof List) attachments.addAll((List<?>) list);
        }

        List<Object> found = new ArrayList<>();
        Set<String> ids = new HashSet<>();
        for (Object attachment : attachments) {
            if (attachment == null) continue;
            int before = found.size();
            Object subattachments = call(attachment, subattachmentsGetter);
            if (subattachments instanceof List) {
                for (Object sub : (List<?>) subattachments) {
                    if (sub != null) addVideo(found, ids, call(sub, mediaGetter), max);
                }
            }
            // An album's own media is often its cover, so it only counts when the list held no video.
            if (found.size() == before) addVideo(found, ids, call(attachment, mediaGetter), max);
        }
        return found;
    }

    private static void addVideo(List<Object> found, Set<String> ids, Object media, int max) {
        if (found.size() >= max || !holdsVideo(media)) return;
        String id = cachedString(media, ID);
        if (id == null || ids.add(id)) found.add(media);
    }

    /**
     * The post [item] is, followed through the posts it shares to the one that holds the media,
     * or {@code null} when it's no post. That post's actors and creation time name the file, so a
     * shared video is named after whoever posted it and when, not after the share.
     */
    static Object postOf(Object item, String attachedStoryGetter) {
        if (item == null || !isA(item, GRAPHQL_STORY)) return null;

        Object story = item;
        for (int depth = 0; depth < MAX_SHARE_DEPTH; depth++) {
            Object shared = call(story, attachedStoryGetter);
            if (shared == null) break;
            story = shared;
        }
        return story;
    }

    /**
     * What the item needs of one video: its id, the two single files, whether it says it's one,
     * and what the file name can say of the post.
     */
    static final class Video {
        final String id;
        final String hd;
        final String sd;
        final boolean typed;
        final PostDetails details;
        final boolean eligible;

        Video(String id, String hd, String sd, boolean typed, PostDetails details) {
            this(id, hd, sd, typed, details, false);
        }

        private Video(String id, String hd, String sd, boolean typed, PostDetails details, boolean eligible) {
            this.eligible = eligible;
            this.id = id;
            this.hd = hd;
            this.sd = sd;
            this.typed = typed;
            this.details = details;
        }

        /**
         * The video [media] holds, of the post [story] (or null for an attachment's menu). The
         * poster is the video's owner, and then the post's first actor; the post day is the post's
         * creation time, and then the video's creation story's.
         */
        static Video of(Object media, Object story) {
            String id = cachedString(media, ID);
            return new Video(id, cachedString(media, HD_PLAYABLE_URL), cachedString(media, PLAYABLE_URL),
                VIDEO_TYPE.equals(typeName(media)), PostDetails.read(id, media, story),
                PhotoSearch.lensEnabled() && !PhotoSearch.restricted(story) && !PhotoSearch.restricted(media));
        }

        /**
         * The video the photo and video viewer is showing. The viewer's [media] is a tree model
         * and not a post's media, so its fields come through the tree's own string reader.
         */
        static Video ofTree(Object media, Object story) {
            String id = PostDetails.string(media, ID);
            return new Video(id, PostDetails.string(media, HD_PLAYABLE_URL), PostDetails.string(media, PLAYABLE_URL),
                true, PostDetails.read(id, media, story));
        }

        /**
         * Whether the post gets the item: its media says it's a video, or there's something to
         * save. A photo post answers neither and keeps Facebook's own menu.
         */
        boolean offered() {
            return offers(typed, hd, sd, id);
        }
    }

    /** Whether [media] is a video the item is offered for, read without what the file name needs. */
    private static boolean holdsVideo(Object media) {
        return media != null && offers(VIDEO_TYPE.equals(typeName(media)), cachedString(media, HD_PLAYABLE_URL),
            cachedString(media, PLAYABLE_URL), cachedString(media, ID));
    }

    private static boolean offers(boolean typed, String hd, String sd, String id) {
        return typed || RenditionPicker.isHttpUrl(hd) || RenditionPicker.isHttpUrl(sd) || PlayerSources.byId(id) != null;
    }

    // ---------------------------------------------------------------- reflection

    private static boolean isA(Object value, String className) {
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
            HookStatus.missingMember(FamilyNames.VIDEO_DOWNLOAD, "method", host.getClass().getName(), name);
            return null;
        }
        try {
            return method.invoke(host);
        } catch (Throwable t) {
            return null;
        }
    }

    /**
     * A string field of a GraphQL model, by the hash of its name, the way Facebook's code reads
     * one. The model checks its own native tree before reading it.
     */
    private static String cachedString(Object model, int field) {
        if (model == null) return null;
        try {
            Object value = model.getClass().getMethod("getCachedString", int.class).invoke(model, field);
            return value instanceof String ? (String) value : null;
        } catch (Throwable t) {
            return null;
        }
    }

    /**
     * The model's GraphQL type name, asked only of a model whose native tree is still there,
     * since the name is read from it.
     */
    static String typeName(Object model) {
        if (model == null) return null;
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
