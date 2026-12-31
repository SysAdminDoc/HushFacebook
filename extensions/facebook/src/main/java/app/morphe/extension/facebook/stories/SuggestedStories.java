/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.extension.facebook.stories;

import android.app.Activity;
import android.content.Context;

import androidx.annotation.Nullable;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import app.morphe.extension.facebook.settings.FamilyNames;
import app.morphe.extension.facebook.settings.Settings;
import app.morphe.extension.facebook.settings.SettingsStatus;
import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.diagnostics.FeedFilterCounters;
import app.morphe.extension.shared.diagnostics.HookStatus;
import app.morphe.extension.shared.settings.HushfacebookPause;

/**
 * What the Hide suggested stories patch does to the buckets of a Stories tray before Facebook
 * keeps them.
 *
 * <p>A tray holds one bucket per person or Page with a story. Every answer of the tray's fetch,
 * from the network or the cache, becomes one tray data object, and both of Facebook's trays, the
 * classic one and the unified one, draw from it. The hook goes first in that object's one
 * constructor and hands its bucket list to {@link #keptBuckets}. Home's tray comes inside the feed
 * instead, as does a single story shown in the feed, and Facebook's tray parser builds what those
 * draw, so a second hook goes first in that parser and hands it the same kind of list (#313, #317).
 *
 * <p>A bucket is a suggestion when Facebook marks it as one: its is_story_bucket_suggested flag is
 * true, or its first label is SUGGESTED. Those are the two things the tray's own card reads before
 * it writes "Suggested" under the name.
 *
 * <p>Some buckets aren't stories at all but cards: the tray's tile dispatcher picks a bucket's card
 * by its story_bucket_type, and draws a PYMK_STORY or PYMK_PROFILE_FORWARD_STORY bucket as a
 * "People you may know" card with an Add button, and a CONTACT_IMPORTER_STORY bucket as the "Find
 * friends from contacts" card. The type decides the card, so it's read first. The People you may
 * know cards go under that switch, which belongs to Hide suggested and promoted posts, so they
 * only go when that patch is in too. The contacts card has a switch of its own.
 *
 * <p>Two more switches, both off until you turn them on, go by who posted a story and whether you
 * watched it. A Page's bucket is one whose story_bucket_owner is a Page, or whose type is PAGE_STORY,
 * SHARED_PAGE_STORY or one of a profile-style Page's two (#313). A seen bucket is one whose is_bucket_seen_by_viewer flag is true, the
 * flag that greys the tray's ring, and which View stories anonymously sets on this phone for the
 * stories it watches (#317). The cards above aren't stories, and neither is the Add to story tile,
 * so none of them goes as seen. That flag comes from the servers, which never hear of a story
 * watched with View stories anonymously on, so a bucket whose flag is false also goes as seen when
 * it was watched to the end on this phone after its newest story was posted, by its id and
 * expiration_time ({@link StorySeen#trayWatchedHere}, #218), or when an earlier tray sent it as
 * watched with the same expiration_time, so no story came since (#340). Show only watched stories turns that
 * round: a story whose flag reads false and that wasn't watched here goes, and Hide seen stories
 * waits while it's on (#340). A bucket whose flag can't be read stays either way. While a story
 * viewer is open, a bucket a tray kept doesn't leave as seen, so the viewer keeps the one it's
 * playing, and it leaves the first tray after the viewer closes (#438). Hide stories you scrolled
 * past takes a story whose tile came into view on an earlier visit to Facebook, watched or not,
 * until its person posts another ({@link PassedStories}, #463).
 *
 * <p>Hide stories from people, off until you turn it on, goes the other way round from Hide stories
 * from Pages, for a tray of the Pages you follow (#616). A person's bucket is one whose
 * story_bucket_owner is a User and whose type is none of a Page's, an Add to story tile's or a
 * friend request's. Your own story stays: the owner's id is the signed-in account's, the test
 * Facebook's own bucket typing makes (#510). A bucket whose owner's id can't be read, or a tray
 * read when the account can't be told, keeps its people's stories. A suggested story isn't counted
 * as a person's, so Hide suggested stories still decides it.
 *
 * <p>Nothing else counts, so a friend's story, a Page you follow, your own story, a friend
 * request and anything that isn't a bucket or whose type isn't one of those stay.
 *
 * <p>The cards beside Create story that suggest a story to make aren't buckets. The server sends
 * them in a list of their own, which the tray's fetch can ask it to leave out, and
 * {@link #skipPromptCards} answers that question first.
 *
 * <p>The bucket interface, its accessors and Facebook's label helper are Redex names that change
 * every build, so the patch fills in the nine stubs below. It fails open: switch off, a pause,
 * settings that aren't ready, a bucket it can't read, a list it can't copy, or any failure in
 * here, and the tray keeps every bucket Facebook sent.
 */
public final class SuggestedStories {
    /** The diagnostic counter route: each tray list, each bucket's kind, and the buckets left out. */
    static final String ROUTE = "Stories tray buckets";

    /** The GraphQL flag and the label constant the tray's card reads, as the report names them. */
    static final String SUGGESTED_FLAG = "is_story_bucket_suggested";
    static final String SUGGESTED_LABEL = "SUGGESTED";

    /** The GraphQL field the tray's card dispatcher reads, and the types of it that are cards. */
    static final String BUCKET_TYPE_FIELD = "story_bucket_type";
    static final String PYMK_TYPE = "PYMK_STORY";
    static final String PYMK_PROFILE_FORWARD_TYPE = "PYMK_PROFILE_FORWARD_STORY";
    static final String CONTACT_IMPORTER_TYPE = "CONTACT_IMPORTER_STORY";

    /** The types a Page's stories come as, and the Add to story tile's, which never goes as seen. */
    static final String PAGE_TYPE = "PAGE_STORY";
    static final String SHARED_PAGE_TYPE = "SHARED_PAGE_STORY";
    /**
     * A profile-style Page is an additional profile ("Profile Plus" inside the app) whose owner reads
     * as a User, not a Page. The S22's tray on 2026-10-31 kept National Geographic's story with Hide
     * stories from Pages on: its one kept bucket was ADMINED_ADDITIONAL_PROFILE_STORY.
     * PROFESSIONAL_STORY is a person in professional mode, so it stays.
     */
    static final String ADDITIONAL_PROFILE_PAGE_TYPE = "ADMINED_ADDITIONAL_PROFILE_STORY";
    static final String PROFILE_PLUS_PAGE_TYPE = "PROFILE_PLUS_STORY";
    static final String ADD_TO_STORY_TYPE = "ADD_TO_STORY";

    /** A friend request's tile, which asks you to answer it and stays with Hide stories from people on (#616). */
    static final String FRIEND_REQUEST_TYPE = "FRIEND_REQUEST_STORY";

    /**
     * The types a tray tile comes as when it holds a person's saved highlights, the tiles named
     * Highlights, rather than a day of stories. Its expiration_time doesn't follow a story's day, and
     * one with none reads 0, so watched here goes by the bucket alone (#165).
     */
    static final String FEATURED_HIGHLIGHTS_TYPE = "FEATURED_HIGHLIGHTS_STORY";
    static final String HIGHLIGHTED_TYPE = "HIGHLIGHTED_STORY";

    /** The GraphQL fields of who posted a bucket and whether you've watched it, and a Page's and a person's type names. */
    static final String OWNER_FIELD = "story_bucket_owner";
    static final String SEEN_FIELD = "is_bucket_seen_by_viewer";
    static final String PAGE_OWNER = "Page";
    static final String USER_OWNER = "User";

    /** The fields a bucket watched on this phone is looked up by: its id, and when it expires. */
    static final String ID_FIELD = "id";
    static final String EXPIRATION_FIELD = "expiration_time";

    /** What a bucket counts as. Only the first six can leave the tray, each behind its switch. */
    static final String SUGGESTED = "suggested";
    static final String LABELLED_SUGGESTED = "labelled suggested";
    static final String PEOPLE_YOU_MAY_KNOW = "people you may know";
    static final String CONTACT_IMPORT = "contact import card";
    static final String PAGE_STORY = "Page story";
    static final String PERSON_STORY = "person's story";
    static final String NOT_SUGGESTED = "not suggested";
    static final String NOT_A_BUCKET = "not a bucket";
    static final String NOT_PATCHED = "reader not patched";
    static final String READ_FAILED = "read failed";

    /** What a story that left the tray because you watched it is counted under. */
    static final String SEEN = "seen";

    /** What a story that left the tray because you haven't watched it yet is counted under (#340). */
    static final String UNWATCHED = "not watched yet";

    /** The user id Facebook gives a session with nobody signed in, which owns nothing. */
    private static final String NO_ACCOUNT = "0";

    /** Debug intake is bounded and never expands an enum constant into a person's bucket fields. */
    private static final int TYPE_DIAGNOSTIC_ITEMS = 256;
    private static final int TYPE_DIAGNOSTIC_NAMES = 16;
    private static final java.util.regex.Pattern TYPE_NAME = java.util.regex.Pattern.compile("[A-Z][A-Z0-9_]{0,95}");

    /** What {@link #suggested}, {@link #label} and {@link #bucketType} answer until the patch fills them in. */
    static final Object UNPATCHED = new Object();

    /**
     * Whether Hide suggested and promoted posts, which owns the People you may know switch, is in
     * this build, when a test says so instead of {@link SettingsStatus}.
     */
    @Nullable
    static volatile Boolean peopleYouMayKnowInBuildForTests;

    /**
     * How many story viewers are open, from the activity callbacks (#438). While one is, a bucket a
     * tray kept doesn't leave as seen: watching it marks it seen on this phone, its tray answers
     * again, and the viewer would lose the bucket it's playing and jump to the next one. Guarded by
     * {@link #trayIds}.
     */
    private static int viewersOpen;

    /** Ids of the buckets the trays kept with Hide seen stories on, oldest first, at most {@link #TRAY_IDS}. */
    private static final LinkedHashSet<String> trayIds = new LinkedHashSet<>();

    /** Ids kept only because a story viewer was open, which leave the first tray after it closes. Guarded by {@link #trayIds}. */
    private static final Set<String> heldIds = new HashSet<>();

    /** A tray holds a few dozen buckets, so this covers many trays without growing for the whole session. */
    private static final int TRAY_IDS = 512;

    /** The GraphQL field holding the name of a bucket's owner, which its tile in Home's row reads out (#666). */
    static final String NAME_FIELD = "name";

    /** How many owners' names {@link #tileNames} keeps, newest last. */
    private static final int TILE_NAMES = 256;

    /**
     * Whether you've watched each kept story, by its owner's name, for Gray out watched stories (#666).
     * Home's row draws a tile per bucket and names nothing else of it, so its tile finds its bucket
     * by the name its label reads out. Filled as each tray comes in, newest last. Guarded by itself.
     */
    private static final LinkedHashMap<String, TileNote> tileNames = new LinkedHashMap<String, TileNote>() {
        @Override
        protected boolean removeEldestEntry(Map.Entry<String, TileNote> eldest) {
            return size() > TILE_NAMES;
        }
    };

    /** What a tray said of one owner's story for Gray out watched stories: watched or not, and when it leaves. */
    private static final class TileNote {
        final boolean watched;

        /** The bucket's expiration_time in seconds, or null when it couldn't be read. */
        @Nullable
        final Long expires;

        TileNote(boolean watched, @Nullable Long expires) {
            this.watched = watched;
            this.expires = expires;
        }
    }

    /** A tray's buckets, read through the stubs the patch filled in or through a test's stand-in. */
    interface Buckets {
        boolean isBucket(Object item);

        /** The bucket's story_bucket_type, an enum constant or null, or {@link #UNPATCHED}. */
        @Nullable
        Object type(Object bucket);

        /** The bucket's flag as a Boolean, or {@link #UNPATCHED}. */
        @Nullable
        Object suggested(Object bucket);

        /** The bucket's first label, an enum constant or null, or {@link #UNPATCHED}. */
        @Nullable
        Object label(Object bucket);

        /** An ImmutableList of [kept], or null when there's nothing to make one with. */
        @Nullable
        Object copy(List<Object> kept);

        /** The bucket's is_bucket_seen_by_viewer flag as a Boolean, or {@link #UNPATCHED}. */
        @Nullable
        default Object seen(Object bucket) {
            return UNPATCHED;
        }

        /** The type name of the bucket's owner, "User" or "Page", null for none, or {@link #UNPATCHED}. */
        @Nullable
        default Object ownerType(Object bucket) {
            return UNPATCHED;
        }

        /** The bucket's id, null for none, or {@link #UNPATCHED}. */
        @Nullable
        default Object id(Object bucket) {
            return UNPATCHED;
        }

        /** The bucket's expiration_time in seconds since 1970 as a Long, or {@link #UNPATCHED}. */
        @Nullable
        default Object expires(Object bucket) {
            return UNPATCHED;
        }

        /** The id of the bucket's owner, null for none, or {@link #UNPATCHED}. */
        @Nullable
        default Object ownerId(Object bucket) {
            return UNPATCHED;
        }

        /** The name of the bucket's owner, null for none, or {@link #UNPATCHED}. */
        @Nullable
        default Object ownerName(Object bucket) {
            return UNPATCHED;
        }

        /** The signed-in account's user id, or null when it can't be told. */
        @Nullable
        default String viewerId() {
            return null;
        }
    }

    static final Buckets PATCHED = new Buckets() {
        @Override
        public boolean isBucket(Object item) {
            return SuggestedStories.isBucket(item);
        }

        @Nullable
        @Override
        public Object type(Object bucket) {
            return SuggestedStories.bucketType(bucket);
        }

        @Nullable
        @Override
        public Object suggested(Object bucket) {
            return SuggestedStories.suggested(bucket);
        }

        @Nullable
        @Override
        public Object label(Object bucket) {
            return SuggestedStories.label(bucket);
        }

        @Nullable
        @Override
        public Object copy(List<Object> kept) {
            return immutableCopy(kept);
        }

        @Nullable
        @Override
        public Object seen(Object bucket) {
            return SuggestedStories.seen(bucket);
        }

        @Nullable
        @Override
        public Object ownerType(Object bucket) {
            return SuggestedStories.ownerType(bucket);
        }

        @Nullable
        @Override
        public Object id(Object bucket) {
            return SuggestedStories.bucketId(bucket);
        }

        @Nullable
        @Override
        public Object expires(Object bucket) {
            return SuggestedStories.expires(bucket, 0L);
        }

        @Nullable
        @Override
        public Object ownerId(Object bucket) {
            return SuggestedStories.ownerId(bucket, 0);
        }

        @Nullable
        @Override
        public Object ownerName(Object bucket) {
            return SuggestedStories.ownerName(bucket, 0);
        }

        @Nullable
        @Override
        public String viewerId() {
            Context context = Utils.getContext();
            return context == null ? null : StorySeen.account(userSession(context));
        }
    };

    /** Which kinds leave the tray, read once for each tray. */
    static final class Switches {
        /** Before the settings are ready, or when they can't be read: every bucket stays. */
        static final Switches NONE = new Switches(false, false, false, false, false, false, false, false);

        final boolean suggested;
        /** Whether the People you may know switch is in this build at all. */
        final boolean peopleYouMayKnowInBuild;
        final boolean peopleYouMayKnow;
        final boolean contactImport;
        final boolean pageStories;
        /** Hide stories from people (#616). */
        final boolean peopleStories;
        /** Hide seen stories, which waits while Show only watched stories is on. */
        final boolean seenStories;
        /** Show only watched stories (#340). */
        final boolean onlyWatched;
        /** Hide stories you scrolled past (#463). */
        final boolean passedStories;
        /** Move seen stories to the end (#489). */
        final boolean seenLast;

        Switches(boolean suggested, boolean peopleYouMayKnowInBuild, boolean peopleYouMayKnow, boolean contactImport,
                boolean pageStories, boolean seenStories, boolean onlyWatched) {
            this(suggested, peopleYouMayKnowInBuild, peopleYouMayKnow, contactImport, pageStories, seenStories,
                    onlyWatched, false);
        }

        Switches(boolean suggested, boolean peopleYouMayKnowInBuild, boolean peopleYouMayKnow, boolean contactImport,
                boolean pageStories, boolean seenStories, boolean onlyWatched, boolean passedStories) {
            this(suggested, peopleYouMayKnowInBuild, peopleYouMayKnow, contactImport, pageStories, seenStories,
                    onlyWatched, passedStories, false);
        }

        Switches(boolean suggested, boolean peopleYouMayKnowInBuild, boolean peopleYouMayKnow, boolean contactImport,
                boolean pageStories, boolean seenStories, boolean onlyWatched, boolean passedStories,
                boolean seenLast) {
            this(suggested, peopleYouMayKnowInBuild, peopleYouMayKnow, contactImport, pageStories, seenStories,
                    onlyWatched, passedStories, seenLast, false);
        }

        Switches(boolean suggested, boolean peopleYouMayKnowInBuild, boolean peopleYouMayKnow, boolean contactImport,
                boolean pageStories, boolean seenStories, boolean onlyWatched, boolean passedStories,
                boolean seenLast, boolean peopleStories) {
            this.suggested = suggested;
            this.peopleYouMayKnowInBuild = peopleYouMayKnowInBuild;
            this.peopleYouMayKnow = peopleYouMayKnowInBuild && peopleYouMayKnow;
            this.contactImport = contactImport;
            this.pageStories = pageStories;
            this.peopleStories = peopleStories;
            this.seenStories = seenStories && !onlyWatched;
            this.onlyWatched = onlyWatched;
            this.passedStories = passedStories;
            // Hide seen stories takes them out, and Show only watched stories keeps nothing else to pass.
            this.seenLast = seenLast && !this.seenStories && !onlyWatched;
        }

        /** Whether a bucket of this kind leaves the tray. */
        boolean leaves(String kind) {
            if (SUGGESTED.equals(kind) || LABELLED_SUGGESTED.equals(kind)) return suggested;
            if (PEOPLE_YOU_MAY_KNOW.equals(kind)) return peopleYouMayKnow;
            if (CONTACT_IMPORT.equals(kind)) return contactImport;
            if (PAGE_STORY.equals(kind)) return pageStories;
            if (PERSON_STORY.equals(kind)) return peopleStories;
            return false;
        }

        /** Whether a bucket of this kind leaves once you've watched it: a story, whoever posted it. */
        boolean leavesSeen(String kind) {
            return seenStories && story(kind);
        }

        /** Whether a bucket of this kind leaves while you haven't watched it, with Show only watched stories on. */
        boolean leavesUnwatched(String kind) {
            return onlyWatched && story(kind);
        }

        /** Whether a bucket of this kind leaves once its tile came into view on an earlier visit (#463). */
        boolean leavesPassed(String kind) {
            return passedStories && story(kind);
        }

        /** Whether a bucket of this kind moves to the end of the tray once you've watched it (#489). */
        boolean movesSeen(String kind) {
            return seenLast && story(kind);
        }

        /**
         * Whether a bucket leaving as seen or scrolled past, or moving to the end, stays where it is while
         * a story viewer is open (#438, #489).
         */
        boolean holdsForViewer() {
            return seenStories || passedStories || seenLast;
        }

        private static boolean story(String kind) {
            return SUGGESTED.equals(kind) || LABELLED_SUGGESTED.equals(kind) || PAGE_STORY.equals(kind)
                    || PERSON_STORY.equals(kind) || NOT_SUGGESTED.equals(kind);
        }

        /**
         * " (off: suggested, contact import card)", naming the switches this build has that are off, or "";
         * " (switches not read)" when they weren't, so the line doesn't call them off.
         */
        String offNote() {
            if (this == NONE) return " (switches not read)";
            List<String> off = new ArrayList<>();
            if (!suggested) off.add(SUGGESTED);
            if (peopleYouMayKnowInBuild && !peopleYouMayKnow) off.add(PEOPLE_YOU_MAY_KNOW);
            if (!contactImport) off.add(CONTACT_IMPORT);
            return off.isEmpty() ? "" : " (off: " + String.join(", ", off) + ")";
        }
    }

    private SuggestedStories() {
    }

    /**
     * Injection point, first in the constructor of the tray data and first in the tray parser that
     * Home's tray and a story shown in the feed go through (#313, #317). Answers the list it was handed,
     * or an ImmutableList of the same buckets in the same order without the ones whose switch is
     * on, which takes the list's place. With Move seen stories to the end on, the watched ones follow
     * the rest in the order they came (#489). Never throws.
     *
     * @param buckets the tray's bucket list, an ImmutableList.
     */
    @Nullable
    public static Object keptBuckets(@Nullable List<?> buckets) {
        return keptBuckets(buckets, PATCHED);
    }

    /** {@link #keptBuckets(List)} with the bucket reads passed in, so a test can stand in for the stubs. */
    @Nullable
    static Object keptBuckets(@Nullable List<?> buckets, Buckets access) {
        try {
            HookStatus.invoked(FamilyNames.SUGGESTED_STORIES);
            if (buckets == null) return null;
            FeedFilterCounters.sawList(ROUTE, buckets.size());
            if (buckets.isEmpty()) return buckets;

            Switches switches = switches();
            List<String> kinds = new ArrayList<>(buckets.size());
            List<String> left = new ArrayList<>();
            ArrayList<Object> kept = null;
            ArrayList<Object> last = null;
            int held = 0;
            boolean gray = grayWatched();
            int grayNamed = 0;
            int grayWatched = 0;
            String viewer = null;
            boolean viewerRead = false;
            for (int index = 0; index < buckets.size(); index++) {
                Object bucket = buckets.get(index);
                String kind = kindOf(bucket, access, switches.pageStories, switches.peopleStories);
                if (PERSON_STORY.equals(kind)) {
                    if (!viewerRead) {
                        viewer = viewerId(access);
                        viewerRead = true;
                    }
                    if (viewer == null) {
                        HookStatus.missingMember(FamilyNames.SUGGESTED_STORIES, "method", "signed-in session", "user id");
                    }
                    // Your own story, and one that can't be told from yours, is a story like any other (#616).
                    if (!someoneElses(bucket, access, viewer)) kind = NOT_SUGGESTED;
                }
                kinds.add(kind);
                FeedFilterCounters.sawKind(ROUTE, kind);
                String leaving = switches.leaves(kind) ? kind
                        : switches.leavesSeen(kind) && watched(bucket, access) ? SEEN
                        : switches.leavesUnwatched(kind) && unwatched(bucket, access) ? UNWATCHED
                        : switches.leavesPassed(kind) && passed(bucket, access) ? PassedStories.PASSED : null;
                boolean toEnd = leaving == null && switches.movesSeen(kind) && watched(bucket, access);
                if (toEnd || yourStoryStays(leaving)) {
                    if (!viewerRead) {
                        viewer = viewerId(access);
                        viewerRead = true;
                    }
                    if (yours(bucket, access, viewer)) {
                        leaving = null;
                        toEnd = false;
                    }
                }
                if (switches.holdsForViewer()
                        && (leaving == null || SEEN.equals(leaving) || PassedStories.PASSED.equals(leaving))
                        && keptForViewer(bucket, access, leaving != null || toEnd)) {
                    leaving = null;
                    toEnd = false;
                    held++;
                }
                if (gray && leaving == null && Switches.story(kind)) {
                    Boolean noted = noteTile(bucket, access);
                    if (noted != null) {
                        grayNamed++;
                        if (noted) grayWatched++;
                    }
                }
                if (leaving != null || toEnd) {
                    if (kept == null) {
                        kept = new ArrayList<>(buckets.size());
                        kept.addAll(buckets.subList(0, index));
                    }
                    if (leaving != null) {
                        left.add(leaving);
                    } else {
                        if (last == null) last = new ArrayList<>();
                        last.add(bucket);
                    }
                } else if (kept != null) {
                    kept.add(bucket);
                }
            }

            // Sort each group separately so priorities never pull a watched story ahead of a fresh one
            // with Move seen stories to the end on. Both calls exclude the viewer's own story and cards.
            if (switches != Switches.NONE && !HushfacebookPause.isPaused()) {
                if (!viewerRead) viewer = viewerId(access);
                Context context = Utils.getContext();
                if (signedIn(viewer) && context != null) {
                    try {
                        StoryPriorities priorities = new StoryPriorities(context, viewer);
                        ArrayList<Object> ordered = priorities.order(kept == null ? buckets : kept, access);
                        if (ordered != null) kept = ordered;
                        if (last != null) {
                            ordered = priorities.order(last, access);
                            if (ordered != null) last = ordered;
                        }
                    } catch (RuntimeException failure) {
                        HookStatus.threw(FamilyNames.SUGGESTED_STORIES, "reading story priorities", failure);
                    }
                } else {
                    StoryPriorities.forgetOrder();
                }
            } else {
                StoryPriorities.forgetOrder();
            }

            int moved = 0;
            if (last != null) {
                kept.addAll(last);
                // Watched ones that already came last leave Facebook's list as it was.
                if (left.isEmpty() && sameOrder(kept, buckets)) {
                    kept = null;
                } else {
                    moved = last.size();
                }
            }

            Object answer = buckets;
            if (kept != null) {
                Object copy = access.copy(kept);
                if (copy == null) {
                    HookStatus.missingMember(FamilyNames.SUGGESTED_STORIES, "method", "ImmutableList", "copyOf(Collection)");
                    left.clear();
                    moved = 0;
                } else {
                    answer = copy;
                    for (String kind : left) FeedFilterCounters.removed(ROUTE, 1, kind);
                }
            }

            // What a tray held, as kinds and how many of each, never whose stories they are.
            final int shown = buckets.size() - left.size();
            StoriesTrayPaging.sawTray(shown, left.size());
            final String off = switches.offNote();
            final String notes = (moved == 0 ? "" : ". " + moved + " seen moved to the end")
                    + (held == 0 ? "" : ". " + held + " seen kept while a story plays")
                    + (gray ? ". Gray out watched stories: " + grayNamed + " named, " + grayWatched + " watched" : "")
                    + (moved == 0 && held == 0 && !gray ? "" : ".");
            Logger.printDebug(() -> "Stories tray: " + buckets.size() + " buckets, " + shown + " kept. Kinds: "
                    + summary(kinds) + off + notes);
            // Observe the actual delivery, including a refused copy. Diagnostics must not undo a filter.
            final Object delivered = answer;
            try {
                Logger.printDebug(() -> keptTypeEvidence(delivered, access));
            } catch (Throwable ignored) {
                // A diagnostic failure leaves the already selected delivery intact.
            }
            return answer;
        } catch (Throwable failure) {
            HookStatus.threw(FamilyNames.SUGGESTED_STORIES, "tray bucket filter", failure);
            Logger.printException(() -> "Hide suggested stories: could not read the tray's buckets", failure);
            return buckets;
        }
    }

    /**
     * Notes whether you've watched a kept story under its owner's name, for its tile in Home's row
     * (#666), and answers that, or null when the name can't be read. Never throws.
     */
    @Nullable
    private static Boolean noteTile(Object bucket, Buckets access) {
        Object name;
        try {
            name = access.ownerName(bucket);
        } catch (Throwable failure) {
            HookStatus.threw(FamilyNames.SUGGESTED_STORIES, "bucket owner name", failure);
            return null;
        }
        if (name == UNPATCHED) {
            HookStatus.missingMember(FamilyNames.SUGGESTED_STORIES, "method", "tray bucket", OWNER_FIELD + "." + NAME_FIELD);
            return null;
        }
        if (!(name instanceof String) || ((String) name).trim().length() < 2) return null;
        HookStatus.bound(FamilyNames.SUGGESTED_STORIES, "tray bucket#" + OWNER_FIELD + "." + NAME_FIELD);
        String key = ((String) name).trim();
        boolean watched = watched(bucket, access);
        Long expires = leavesAt(bucket, access);
        TileNote note;
        synchronized (tileNames) {
            TileNote before = tileNames.get(key);
            // The story viewer and a single story shown in the feed bring a tray of that bucket alone,
            // which can read a Page's watched story unwatched. A watched story stays watched until a
            // newer one comes, one that leaves later, or while the tray can't say when it leaves.
            boolean keep = !watched && before != null && before.watched && !newer(expires, before.expires);
            note = keep ? before : new TileNote(watched, expires);
            // Newest last, so a full map lets go of the names of trays long gone first.
            tileNames.remove(key);
            tileNames.put(key, note);
        }
        return note.watched;
    }

    /**
     * Whether a story leaving at [copy] is newer than one noted leaving at [noted]: later, or not
     * known to be older because the note doesn't say when it leaves.
     */
    private static boolean newer(@Nullable Long copy, @Nullable Long noted) {
        return noted == null || (copy != null && copy > noted);
    }

    /** A bucket's expiration_time in seconds, or null when it can't be read. Never throws. */
    @Nullable
    private static Long leavesAt(Object bucket, Buckets access) {
        try {
            Object expires = access.expires(bucket);
            return expires instanceof Long ? (Long) expires : null;
        } catch (Throwable failure) {
            HookStatus.threw(FamilyNames.SUGGESTED_STORIES, "bucket id and expiration", failure);
            return null;
        }
    }

    /**
     * For Gray out watched stories (#666): whether you've watched the story a tile in Home's row reads
     * out as [label], such as "Open Kate's story, unseen story", by the longest name a tray noted that
     * the label holds, so Kate Smith's tile isn't taken for Kate's. Null when it holds none. Never throws.
     */
    @Nullable
    public static Boolean watchedTile(@Nullable CharSequence label) {
        if (label == null || label.length() == 0) return null;
        try {
            String text = label.toString();
            String best = null;
            Boolean answer = null;
            synchronized (tileNames) {
                for (Map.Entry<String, TileNote> entry : tileNames.entrySet()) {
                    String name = entry.getKey();
                    if ((best == null || name.length() > best.length()) && text.contains(name)) {
                        best = name;
                        answer = entry.getValue().watched;
                    }
                }
            }
            return answer;
        } catch (Throwable failure) {
            HookStatus.threw(FamilyNames.SUGGESTED_STORIES, "tray tile name", failure);
            return null;
        }
    }

    /** Whether Gray out watched stories is on. Off, unreadable, or asked before the settings are ready, it isn't. */
    static boolean grayWatched() {
        try {
            return Utils.settingsReady() && Settings.GRAY_WATCHED_STORIES.get();
        } catch (Throwable failure) {
            HookStatus.threw(FamilyNames.SUGGESTED_STORIES, "switch read", failure);
            return false;
        }
    }

    /** For tests: forgets the names noted for Gray out watched stories. */
    static void forgetTileNamesForTests() {
        synchronized (tileNames) {
            tileNames.clear();
        }
    }

    /**
     * Whether your own story is spared this reason for leaving. These switches are about what other
     * people post, so Your story keeps its place whether you've watched it or not (#510). A suggestion
     * or a card leaves as before.
     */
    private static boolean yourStoryStays(@Nullable String leaving) {
        return SEEN.equals(leaving) || UNWATCHED.equals(leaving) || PassedStories.PASSED.equals(leaving)
                || PAGE_STORY.equals(leaving);
    }

    /** The signed-in account's id, or null, so no story counts as yours and the switches work as before. */
    @Nullable
    private static String viewerId(Buckets access) {
        try {
            return access.viewerId();
        } catch (Throwable failure) {
            Logger.printDebug(() -> "Stories tray: could not read the signed-in account: " + failure);
            return null;
        }
    }

    /**
     * Whether [viewer] owns [bucket], the test Facebook's own bucket typing makes: the owner's id equals
     * the session's user id, which is never "0".
     */
    private static boolean yours(Object bucket, Buckets access, @Nullable String viewer) {
        if (!signedIn(viewer)) return false;
        try {
            return viewer.equals(access.ownerId(bucket));
        } catch (Throwable failure) {
            Logger.printDebug(() -> "Stories tray: could not read a bucket's owner: " + failure);
            return false;
        }
    }

    /**
     * Whether [bucket] is surely someone else's than [viewer]'s: its owner's id reads, and isn't the
     * signed-in account's. With no account to compare, or an owner it can't read, it could be yours,
     * so it isn't (#616).
     */
    private static boolean someoneElses(Object bucket, Buckets access, @Nullable String viewer) {
        if (!signedIn(viewer)) return false;
        try {
            Object owner = access.ownerId(bucket);
            return owner instanceof String && !((String) owner).isEmpty() && !viewer.equals(owner);
        } catch (Throwable failure) {
            Logger.printDebug(() -> "Stories tray: could not read a bucket's owner: " + failure);
            return false;
        }
    }

    @Nullable
    static String currentViewer() {
        String viewer = viewerId(PATCHED);
        return signedIn(viewer) ? viewer : null;
    }

    /** Whether [viewer] is an account's id: not null, empty or the id Facebook gives nobody. */
    private static boolean signedIn(@Nullable String viewer) {
        return viewer != null && !viewer.isEmpty() && !NO_ACCOUNT.equals(viewer);
    }

    /** Whether two lists hold the very same buckets in the same order. */
    private static boolean sameOrder(List<?> mine, List<?> theirs) {
        if (mine.size() != theirs.size()) return false;
        for (int index = 0; index < mine.size(); index++) {
            if (mine.get(index) != theirs.get(index)) return false;
        }
        return true;
    }

    /**
     * Notes what a tray did with a bucket for the story viewer (#438) and answers whether a bucket
     * leaving as seen stays: one a tray kept stays while a viewer is open, and leaves the first tray
     * after it closes. A bucket already seen when the viewer opened still leaves. Only Hide seen
     * stories asks, and a bucket whose id can't be read goes by its flags. Never throws.
     */
    private static boolean keptForViewer(Object bucket, Buckets access, boolean leavingSeen) {
        Object id;
        try {
            id = access.id(bucket);
        } catch (Throwable failure) {
            HookStatus.threw(FamilyNames.SUGGESTED_STORIES, "bucket id and expiration", failure);
            return false;
        }
        if (!(id instanceof String)) return false;
        synchronized (trayIds) {
            if (leavingSeen) {
                if (viewersOpen > 0 && trayIds.contains(id)) {
                    heldIds.add((String) id);
                    return true;
                }
                trayIds.remove(id);
                return false;
            }
            trayIds.remove(id);
            trayIds.add((String) id);
            if (trayIds.size() > TRAY_IDS) {
                Iterator<String> oldest = trayIds.iterator();
                oldest.next();
                oldest.remove();
            }
            return false;
        }
    }

    /** From the activity callbacks: a story viewer opened. Never throws. */
    public static void activityCreated(Activity activity) {
        try {
            if (!StorySeenButton.isViewer(activity)) return;
            synchronized (trayIds) {
                viewersOpen++;
            }
        } catch (Throwable failure) {
            HookStatus.threw(FamilyNames.SUGGESTED_STORIES, "story viewer opened", failure);
        }
    }

    /**
     * From the activity callbacks: a story viewer closed. Once none is open, the buckets kept only
     * for one leave the next tray. A viewer rebuilt for a rotation keeps them. Never throws.
     */
    public static void activityDestroyed(Activity activity) {
        try {
            if (!StorySeenButton.isViewer(activity)) return;
            synchronized (trayIds) {
                if (viewersOpen > 0) viewersOpen--;
                if (viewersOpen > 0 || activity.isChangingConfigurations()) return;
                trayIds.removeAll(heldIds);
                heldIds.clear();
            }
        } catch (Throwable failure) {
            HookStatus.threw(FamilyNames.SUGGESTED_STORIES, "story viewer closed", failure);
        }
    }

    /** Facebook's own fetch cause distinguishes a deliberate Home refresh from background loads. */
    public static void feedRequested(@Nullable Object cause) {
        if (!(cause instanceof Enum)) return;
        switch (((Enum<?>) cause).name()) {
            case "PULL_TO_REFRESH":
            case "TAB_CLICK":
            case "BADGED_TAB_CLICK":
            case "BACK_BUTTON_MANUAL":
                // The person asked for these, so the row goes back to its start with them (#764).
                StoriesRowPlace.refreshAsked();
                StoryPriorities.forgetOrder();
                FeedStories.refreshed();
                break;
            case "INITIALIZATION":
                StoryPriorities.forgetOrder();
                FeedStories.refreshed();
                break;
        }
    }

    /** From the activity callbacks: one of Facebook's screens started, for {@link PassedStories} (#463). */
    public static void activityStarted(Activity activity) {
        PassedStories.activityStarted(activity);
    }

    /** From the activity callbacks: one of Facebook's screens stopped, for {@link PassedStories} (#463). */
    public static void activityStopped(Activity activity) {
        PassedStories.activityStopped(activity);
    }

    /** Forgets the open viewers and the kept ids, as a fresh start of the app would. */
    static void resetViewersForTests() {
        synchronized (trayIds) {
            viewersOpen = 0;
            trayIds.clear();
            heldIds.clear();
        }
    }

    /**
     * Names/counts of kept types other than STORY and the cards already counted by friendly kind.
     * Other types can still hold friends' stories. This identifies no music prompt and makes no new
     * removal decision. No labels, owner fields, IDs, enum toString(), exception values or class names
     * are read or logged.
     * Built lazily by Logger only with Debug on. Missing or omitted evidence is explicit.
     */
    private static String keptTypeEvidence(Object delivered, Buckets access) {
        String prefix = "Stories tray kept unclassified types: ";
        try {
            if (!(delivered instanceof List)) return prefix + "unavailable. Complete false.";
            List<?> items = (List<?>) delivered;
            int size = items.size();
            int visited = Math.min(size, TYPE_DIAGNOSTIC_ITEMS);
            int unknown = 0;
            int omitted = size - visited;
            Map<String, Integer> names = new LinkedHashMap<>();
            for (int index = 0; index < visited; index++) {
                try {
                    Object item = items.get(index);
                    if (item == null || !access.isBucket(item)) { unknown++; continue; }
                    Object type = access.type(item);
                    if (!(type instanceof Enum)) { unknown++; continue; }
                    String name = ((Enum<?>) type).name();
                    if (!TYPE_NAME.matcher(name).matches()) { unknown++; continue; }
                    if ("STORY".equals(name) || PYMK_TYPE.equals(name)
                            || PYMK_PROFILE_FORWARD_TYPE.equals(name) || CONTACT_IMPORTER_TYPE.equals(name)) continue;
                    Integer count = names.get(name);
                    if (count != null) names.put(name, count + 1);
                    else if (names.size() < TYPE_DIAGNOSTIC_NAMES) names.put(name, 1);
                    else omitted++;
                } catch (Throwable ignored) {
                    unknown++; // The reader's exception can contain private fields, so keep only the count.
                }
            }
            StringBuilder summary = new StringBuilder(prefix);
            for (Map.Entry<String, Integer> entry : names.entrySet()) {
                if (summary.length() > prefix.length()) summary.append(", ");
                summary.append(entry.getKey()).append(' ').append(entry.getValue());
            }
            if (names.isEmpty()) summary.append("none");
            return summary.append(". Complete ").append(unknown == 0 && omitted == 0)
                    .append(", unknown ").append(unknown).append(", omitted ").append(omitted).append('.').toString();
        } catch (Throwable ignored) {
            return prefix + "unavailable. Complete false.";
        }
    }

    /**
     * What one item of the list counts as. A story counts as a Page's only when [pages] asks, and
     * one Facebook doesn't suggest as a person's only when [people] does, so the owner is read only
     * with one of those switches on. Whether a person's story is yours is the caller's to tell.
     * Never throws.
     */
    static String kindOf(@Nullable Object item, Buckets access, boolean pages, boolean people) {
        try {
            if (item == null || !access.isBucket(item)) return NOT_A_BUCKET;
        } catch (Throwable failure) {
            HookStatus.threw(FamilyNames.SUGGESTED_STORIES, "bucket check", failure);
            return READ_FAILED;
        }
        // The type picks the card the tray draws, so a card is a card whatever its flags say.
        String card = cardKind(item, access);
        if (card != null) return card;
        // A Page's story goes with that switch on whether or not Facebook suggests it.
        if (pages && pageStory(item, access)) return PAGE_STORY;

        Object flag;
        try {
            flag = access.suggested(item);
        } catch (Throwable failure) {
            HookStatus.threw(FamilyNames.SUGGESTED_STORIES, "bucket flag", failure);
            return READ_FAILED;
        }
        if (flag == UNPATCHED) {
            HookStatus.missingMember(FamilyNames.SUGGESTED_STORIES, "method", "tray bucket", SUGGESTED_FLAG);
            return NOT_PATCHED;
        }
        if (!(flag instanceof Boolean)) return READ_FAILED;
        HookStatus.bound(FamilyNames.SUGGESTED_STORIES, "tray bucket#" + SUGGESTED_FLAG);
        if ((Boolean) flag) return SUGGESTED;

        Object label;
        try {
            label = access.label(item);
        } catch (Throwable failure) {
            HookStatus.threw(FamilyNames.SUGGESTED_STORIES, "bucket label", failure);
            return READ_FAILED;
        }
        if (label == UNPATCHED) {
            HookStatus.missingMember(FamilyNames.SUGGESTED_STORIES, "method", "tray bucket", "first label");
            return NOT_PATCHED;
        }
        if (label != null) {
            if (!(label instanceof Enum)) return READ_FAILED;
            HookStatus.bound(FamilyNames.SUGGESTED_STORIES, "tray bucket#first label");
            if (SUGGESTED_LABEL.equals(((Enum<?>) label).name())) return LABELLED_SUGGESTED;
        }
        return people && personStory(item, access) ? PERSON_STORY : NOT_SUGGESTED;
    }

    /**
     * Whether a bucket holds a person's stories (#616): its owner is a User, and its type is none of a
     * Page's, an Add to story tile's or a friend request's. An owner it can't read says no. Never
     * throws.
     */
    static boolean personStory(Object bucket, Buckets access) {
        try {
            Object type = access.type(bucket);
            if (type instanceof Enum) {
                String name = ((Enum<?>) type).name();
                if (pageType(name) || name.startsWith(ADD_TO_STORY_TYPE) || FRIEND_REQUEST_TYPE.equals(name)) return false;
            }
        } catch (Throwable ignored) {
            // cardKind already reported this read, and the owner still answers.
        }
        return USER_OWNER.equals(ownerTypeName(bucket, access));
    }

    /**
     * Whether a bucket holds a Page's stories: its type is one a Page's stories come as, or its
     * owner is a Page. Never throws.
     */
    static boolean pageStory(Object bucket, Buckets access) {
        try {
            Object type = access.type(bucket);
            if (type instanceof Enum && pageType(((Enum<?>) type).name())) return true;
        } catch (Throwable ignored) {
            // cardKind already reported this read, and the owner still answers.
        }
        return PAGE_OWNER.equals(ownerTypeName(bucket, access));
    }

    /** Whether a story_bucket_type is one a Page's stories come as, a profile-style Page's two included. */
    private static boolean pageType(String name) {
        return PAGE_TYPE.equals(name) || SHARED_PAGE_TYPE.equals(name)
                || ADDITIONAL_PROFILE_PAGE_TYPE.equals(name) || PROFILE_PLUS_PAGE_TYPE.equals(name);
    }

    /** The type name of a bucket's owner, or null when it has none or it can't be read. Never throws. */
    @Nullable
    private static String ownerTypeName(Object bucket, Buckets access) {
        Object owner;
        try {
            owner = access.ownerType(bucket);
        } catch (Throwable failure) {
            HookStatus.threw(FamilyNames.SUGGESTED_STORIES, "bucket owner", failure);
            return null;
        }
        if (owner == UNPATCHED) {
            HookStatus.missingMember(FamilyNames.SUGGESTED_STORIES, "method", "tray bucket", OWNER_FIELD);
            return null;
        }
        if (!(owner instanceof String)) return null;
        HookStatus.bound(FamilyNames.SUGGESTED_STORIES, "tray bucket#" + OWNER_FIELD);
        return (String) owner;
    }

    /**
     * Whether you've watched a bucket's stories, by its is_bucket_seen_by_viewer flag, or when that's
     * false, by {@link #watchedHere}. The Add to story tile is never watched, and a flag it can't read
     * says no. Never throws.
     */
    static boolean watched(Object bucket, Buckets access) {
        return Boolean.TRUE.equals(watchedOrNot(bucket, access));
    }

    /**
     * Whether you haven't watched a bucket's stories yet, for Show only watched stories (#340): its
     * flag reads false and it wasn't watched here. The Add to story tile and a bucket whose flag
     * can't be read aren't, so they stay. Never throws.
     */
    static boolean unwatched(Object bucket, Buckets access) {
        return Boolean.FALSE.equals(watchedOrNot(bucket, access));
    }

    /**
     * Whether a story's tile came into view on an earlier visit, with no story posted since (#463),
     * noting the bucket's id and expiration_time for a tile that comes into view later. The Add to
     * story tile and a bucket whose id or time can't be read stay. Never throws.
     */
    static boolean passed(Object bucket, Buckets access) {
        return passed(bucket, access, true);
    }

    /** {@link #passed} for the feed guard: the same answer, leaving the tray's tiles their own times. */
    static boolean passedInFeed(Object bucket, Buckets access) {
        return passed(bucket, access, false);
    }

    private static boolean passed(Object bucket, Buckets access, boolean tray) {
        Object id;
        Object expires;
        try {
            Object type = access.type(bucket);
            if (type instanceof Enum && ((Enum<?>) type).name().startsWith(ADD_TO_STORY_TYPE)) return false;
            id = access.id(bucket);
            expires = access.expires(bucket);
        } catch (Throwable failure) {
            HookStatus.threw(FamilyNames.SUGGESTED_STORIES, "bucket id and expiration", failure);
            return false;
        }
        if (id == UNPATCHED || expires == UNPATCHED) {
            HookStatus.missingMember(FamilyNames.SUGGESTED_STORIES, "method", "tray bucket",
                    id == UNPATCHED ? ID_FIELD : EXPIRATION_FIELD);
            return false;
        }
        if (!(id instanceof String) || !(expires instanceof Long)) return false;
        HookStatus.bound(FamilyNames.SUGGESTED_STORIES, "tray bucket#" + EXPIRATION_FIELD);
        return tray ? PassedStories.listed((String) id, (Long) expires)
                : PassedStories.listedInFeed((String) id, (Long) expires);
    }

    /** {@link #watched}'s answer, or null for the Add to story tile and a flag it can't read. */
    @Nullable
    private static Boolean watchedOrNot(Object bucket, Buckets access) {
        try {
            Object type = access.type(bucket);
            if (type instanceof Enum && ((Enum<?>) type).name().startsWith(ADD_TO_STORY_TYPE)) return null;
        } catch (Throwable ignored) {
            // cardKind already reported this read, and the flag still answers.
        }
        Object seen;
        try {
            seen = access.seen(bucket);
        } catch (Throwable failure) {
            HookStatus.threw(FamilyNames.SUGGESTED_STORIES, "bucket seen flag", failure);
            return null;
        }
        if (seen == UNPATCHED) {
            HookStatus.missingMember(FamilyNames.SUGGESTED_STORIES, "method", "tray bucket", SEEN_FIELD);
            return null;
        }
        if (!(seen instanceof Boolean)) return null;
        HookStatus.bound(FamilyNames.SUGGESTED_STORIES, "tray bucket#" + SEEN_FIELD);
        if (!(Boolean) seen) return watchedHere(bucket, access);
        sentWatched(bucket, access);
        return true;
    }

    /**
     * A bucket sent as watched, by its id and expiration_time, kept with View stories anonymously
     * on so the next tray that sends it unwatched still reads it as watched (#340). A stub the patch
     * couldn't fill is reported by {@link #watchedHere} once something is kept. Never throws.
     */
    private static void sentWatched(Object bucket, Buckets access) {
        if (!StorySeen.holdsViewsBack()) return;
        try {
            Object id = access.id(bucket);
            if (id instanceof String && highlights(bucket, access)) {
                StorySeen.trayHighlightsReadWatched((String) id);
                return;
            }
            Object expires = access.expires(bucket);
            if (id instanceof String && expires instanceof Long) StorySeen.trayReadWatched((String) id, (Long) expires);
        } catch (Throwable failure) {
            HookStatus.threw(FamilyNames.SUGGESTED_STORIES, "bucket id and expiration", failure);
        }
    }

    /**
     * Whether a bucket the servers send as unwatched was watched to the end on this phone with View
     * stories anonymously on, which keeps them from hearing of it, so its flag stays false after
     * every refresh and restart (#218). Its id and expiration_time are read only when something is
     * kept to look them up in. A Highlights tile goes by its id alone (#165). Never throws.
     */
    static boolean watchedHere(Object bucket, Buckets access) {
        if (!StorySeen.keepsTrayWatched()) return false;
        boolean highlights = highlights(bucket, access);
        Object id;
        Object expires;
        try {
            id = access.id(bucket);
            expires = highlights ? null : access.expires(bucket);
        } catch (Throwable failure) {
            HookStatus.threw(FamilyNames.SUGGESTED_STORIES, "bucket id and expiration", failure);
            return false;
        }
        if (id == UNPATCHED || expires == UNPATCHED) {
            HookStatus.missingMember(FamilyNames.SUGGESTED_STORIES, "method", "tray bucket",
                    id == UNPATCHED ? ID_FIELD : EXPIRATION_FIELD);
            return false;
        }
        if (!(id instanceof String)) return false;
        if (highlights) return StorySeen.trayHighlightsWatchedHere((String) id);
        if (!(expires instanceof Long)) return false;
        HookStatus.bound(FamilyNames.SUGGESTED_STORIES, "tray bucket#" + EXPIRATION_FIELD);
        return StorySeen.trayWatchedHere((String) id, (Long) expires);
    }

    /** Whether a bucket is a Highlights tile, by its story_bucket_type. Never throws. */
    static boolean highlights(Object bucket, Buckets access) {
        try {
            Object type = access.type(bucket);
            if (!(type instanceof Enum)) return false;
            String name = ((Enum<?>) type).name();
            return FEATURED_HIGHLIGHTS_TYPE.equals(name) || HIGHLIGHTED_TYPE.equals(name);
        } catch (Throwable ignored) {
            return false; // cardKind already reported this read.
        }
    }

    /**
     * The card a bucket's type makes it, {@link #PEOPLE_YOU_MAY_KNOW} or {@link #CONTACT_IMPORT},
     * or null for a story and for a type it can't read, which then goes by its flags. Never throws.
     */
    @Nullable
    static String cardKind(Object bucket, Buckets access) {
        Object type;
        try {
            type = access.type(bucket);
        } catch (Throwable failure) {
            HookStatus.threw(FamilyNames.SUGGESTED_STORIES, "bucket type", failure);
            return null;
        }
        if (type == UNPATCHED) {
            HookStatus.missingMember(FamilyNames.SUGGESTED_STORIES, "method", "tray bucket", BUCKET_TYPE_FIELD);
            return null;
        }
        if (!(type instanceof Enum)) return null;
        HookStatus.bound(FamilyNames.SUGGESTED_STORIES, "tray bucket#" + BUCKET_TYPE_FIELD);
        String name = ((Enum<?>) type).name();
        if (PYMK_TYPE.equals(name) || PYMK_PROFILE_FORWARD_TYPE.equals(name)) return PEOPLE_YOU_MAY_KNOW;
        if (CONTACT_IMPORTER_TYPE.equals(name)) return CONTACT_IMPORT;
        return null;
    }

    /**
     * Injection point, filled in by the patch: whether an item is a tray bucket. The patch replaces
     * this body with an instance-of the bucket interface, whose name changes every build.
     */
    public static boolean isBucket(Object item) {
        return false;
    }

    /**
     * Injection point, filled in by the patch: the bucket's story_bucket_type, a constant of
     * Facebook's bucket type enum or null. The patch replaces this body with a call of the
     * interface's accessor, the one the tray's card dispatcher calls. Only an item {@link #isBucket}
     * took may be passed.
     */
    public static Object bucketType(Object bucket) {
        return UNPATCHED;
    }

    /**
     * Injection point, filled in by the patch: the bucket's is_story_bucket_suggested flag, as a
     * Boolean. The patch replaces this body with a call of the interface's accessor. Only an item
     * {@link #isBucket} took may be passed.
     */
    public static Object suggested(Object bucket) {
        return UNPATCHED;
    }

    /**
     * Injection point, filled in by the patch: the bucket's first label, a constant of Facebook's
     * label enum or null. The patch replaces this body with a call of Facebook's own label helper.
     * Only an item {@link #isBucket} took may be passed.
     */
    public static Object label(Object bucket) {
        return UNPATCHED;
    }

    /**
     * Injection point, filled in by the patch: an ImmutableList of [kept], through
     * ImmutableList.copyOf, so the tray data keeps the type it stores. Null until then.
     */
    public static Object immutableCopy(List<?> kept) {
        return null;
    }

    /**
     * Injection point, filled in by the patch: the bucket's is_bucket_seen_by_viewer flag, as a
     * Boolean. The patch replaces this body with a call of the interface's accessor, the one its tree
     * class answers with that field. Only an item {@link #isBucket} took may be passed.
     */
    public static Object seen(Object bucket) {
        return UNPATCHED;
    }

    /**
     * Injection point, filled in by the patch: the type name of the bucket's story_bucket_owner,
     * such as "User" or "Page", or null when it has none. The patch replaces this body with the
     * interface's owner accessor and the owner's getTypeName(). Only an item {@link #isBucket} took
     * may be passed.
     */
    public static Object ownerType(Object bucket) {
        return UNPATCHED;
    }

    /**
     * Injection point, filled in by the patch: the bucket's id, through the interface's getId().
     * Only an item {@link #isBucket} took may be passed.
     */
    public static Object bucketId(Object bucket) {
        return UNPATCHED;
    }

    /**
     * Injection point, filled in by the patch: the bucket's expiration_time, in seconds since 1970,
     * as a Long. The patch replaces this body with a call of the interface's accessor, the one its
     * tree class answers with that field. That long takes a register pair, and {@code spare} is
     * there so the filled body can use its pair: compiled, this stub keeps no register of its own.
     * Only an item {@link #isBucket} took may be passed.
     */
    public static Object expires(Object bucket, long spare) {
        return UNPATCHED;
    }

    /**
     * Injection point, filled in by the patch: the id of the bucket's story_bucket_owner, or null when
     * it has none. The patch replaces this body with the interface's owner accessor and a read of the
     * owner tree's id field, whose key goes in {@code spare}. Only an item {@link #isBucket} took may
     * be passed.
     */
    public static Object ownerId(Object bucket, int spare) {
        return UNPATCHED;
    }

    /**
     * Injection point, filled in by the patch: the name of the bucket's story_bucket_owner, or null
     * when it has none, read like {@link #ownerId}: the owner tree's name field, whose key goes in
     * {@code spare}. Only an item {@link #isBucket} took may be passed.
     */
    public static Object ownerName(Object bucket, int spare) {
        return UNPATCHED;
    }

    /**
     * Injection point, filled in by the patch: Facebook's lookup of the signed-in FbUserSession for a
     * Context. Null until then, and on a build without one.
     */
    @Nullable
    public static Object userSession(Context context) {
        return null;
    }

    /** "not suggested 9, suggested 3", in the order each kind first came. */
    static String summary(List<String> kinds) {
        Map<String, Integer> counts = new LinkedHashMap<>();
        for (String kind : kinds) {
            Integer seen = counts.get(kind);
            counts.put(kind, seen == null ? 1 : seen + 1);
        }
        StringBuilder line = new StringBuilder();
        for (Map.Entry<String, Integer> entry : counts.entrySet()) {
            if (line.length() > 0) line.append(", ");
            line.append(entry.getKey()).append(' ').append(entry.getValue());
        }
        return line.toString();
    }

    /**
     * Injection point, right before each tray fetch sets skip_srtt_item_list, the query variable
     * asking the server to leave out the cards beside Create story: "Share music you love", a text
     * story, ready-made stories and the camera (issue #21). Facebook asks that for the Video tab's
     * tray. With Hide story prompts on, every tray asks it.
     *
     * @param facebook what Facebook was about to send
     * @return true when the switch is on, otherwise {@code facebook}. Never throws: switched off, a
     * pause, settings that aren't ready or any failure in here, and Facebook's own value goes.
     */
    public static boolean skipPromptCards(boolean facebook) {
        try {
            HookStatus.invoked(FamilyNames.SUGGESTED_STORIES);
            if (facebook || !Utils.settingsReady() || !Settings.HIDE_STORY_PROMPTS.get()) return facebook;
            Logger.printDebug(() -> "Stories tray: the fetch asks the server to leave out the story prompt cards");
            return true;
        } catch (Throwable failure) {
            HookStatus.threw(FamilyNames.SUGGESTED_STORIES, "story prompt switch", failure);
            return facebook;
        }
    }

    /** Whether the People you may know switch is in this build: its patch is. */
    static boolean peopleYouMayKnowInBuild() {
        Boolean forced = peopleYouMayKnowInBuildForTests;
        return forced != null ? forced : SettingsStatus.suggestedPosts();
    }

    /** The switches. Off, unreadable, or asked before the settings are ready, the tray stays whole. */
    private static Switches switches() {
        try {
            if (!Utils.settingsReady()) return Switches.NONE;
            return new Switches(Settings.HIDE_SUGGESTED_STORIES.get(), peopleYouMayKnowInBuild(),
                    Settings.HIDE_PEOPLE_YOU_MAY_KNOW.get(), Settings.HIDE_CONTACT_IMPORT_CARD.get(),
                    Settings.HIDE_PAGE_STORIES.get(), Settings.HIDE_SEEN_STORIES.get(),
                    Settings.SHOW_ONLY_WATCHED_STORIES.get(), Settings.HIDE_PASSED_STORIES.get(),
                    Settings.SEEN_STORIES_LAST.get(), Settings.HIDE_PEOPLE_STORIES.get());
        } catch (Throwable failure) {
            HookStatus.threw(FamilyNames.SUGGESTED_STORIES, "switch read", failure);
            return Switches.NONE;
        }
    }
}
