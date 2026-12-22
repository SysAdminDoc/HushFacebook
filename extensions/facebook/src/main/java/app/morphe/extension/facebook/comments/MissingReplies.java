/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.extension.facebook.comments;

import android.app.Activity;
import android.content.ActivityNotFoundException;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.os.SystemClock;
import android.util.Base64;

import androidx.annotation.Nullable;

import java.lang.ref.WeakReference;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import app.morphe.extension.facebook.settings.FamilyNames;
import app.morphe.extension.facebook.settings.Settings;
import app.morphe.extension.shared.L10n;
import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.diagnostics.HookStatus;

/**
 * Reply threads Facebook counts and then sends no replies for (D#336).
 *
 * <p>A tap on View replies asks the server for a page of replies with two values, the comment's
 * feedback id and an expansion token the server made with the comment. Neither says anything about
 * order or filtering, so there's nothing to ask differently. When the answer's list is empty, or the
 * comment came with no token at all, Facebook draws nothing where the row was. 591 has a line for
 * exactly that, "comment_replies_unavailable", drawn when a network answer has no replies and no
 * more pages though the comment's count is above zero, but only for accounts in its test.
 *
 * <p>So this reads what came back, names it in the debug log and counts it for the report. With
 * Open missing replies on the web on, a tap that comes up empty goes on to the same comment on
 * Facebook's own web page, in the web view Facebook keeps for its own pages, where the reader is
 * signed in already. Nothing opens without a tap on View replies.
 */
public final class MissingReplies {
    /** Counted when a thread was asked for and its last answer held no replies and no more pages. */
    static final String CAME_EMPTY = "Reply thread came back with no replies";

    /** Counted when a tap on View replies led to no request, for a comment sent without its token. */
    static final String NOT_ASKED = "Reply thread never asked for";

    /** Counted when Facebook's request for a thread failed. */
    static final String FAILED = "Reply thread request failed";

    /** Counted each time a tap that came up empty goes on to the web page. */
    static final String OPENED = "Missing replies opened on the web";

    /** The members the report names once each hook has run. */
    static final String TAPS = "View replies taps";
    static final String ANSWERS = "reply thread answers";

    /** How long after a tap a request has to show up before there was none. */
    static final long REQUEST_WAIT_MS = 4_000;

    /** How long after a tap its answer still belongs to it. */
    static final long TAP_LASTS_MS = 60_000;

    /** How long a thread that came back empty is taken to stay that way. */
    static final long EMPTY_LASTS_MS = 10 * 60_000;

    /** Facebook's web view for its own pages, a route 589 and 591 both carry. */
    static final String WEB_ROUTE = "fb://faceweb/f?href=";
    static final String URI_HANDLER = "com.facebook.katana.IntentUriHandler";
    private static final String WEB_HOST = "m.facebook.com";

    private static final int ID_KEY = "id".hashCode();
    private static final int URL_KEY = "url".hashCode();

    private static final String FAMILY = FamilyNames.COMMENT_SHEET_OPTIONS;
    private static final int EMPTY_KEPT = 64;

    /** The comment whose View replies was tapped last. */
    private static final class Tap {
        final String id;
        @Nullable final String page;
        final long at;
        boolean asked;

        Tap(String id, @Nullable String page, long at) {
            this.id = id;
            this.page = page;
            this.at = at;
        }
    }

    @Nullable private static Tap tapped;

    /** The comments whose thread came back empty, and when, oldest first. */
    private static final Map<String, Long> empty = new LinkedHashMap<String, Long>() {
        @Override protected boolean removeEldestEntry(Map.Entry<String, Long> eldest) {
            return size() > EMPTY_KEPT;
        }
    };

    /** The section whose state is being set up on this thread. */
    private static final ThreadLocal<WeakReference<Object>> starting = new ThreadLocal<>();

    private MissingReplies() {
    }

    /** The hook, as a tap on View replies is about to open the thread of the comment [section] draws. */
    public static void threadTapped(@Nullable Object section) {
        try {
            HookStatus.invoked(FAMILY);
            HookStatus.bound(FAMILY, TAPS);
            if (section == null || !Utils.settingsReady() || !reads()) return;
            Object comment = commentIn(section);
            String id = string(comment, ID_KEY);
            if (id == null) {
                Logger.printDebug(() -> "Reply thread: tapped, but its comment couldn't be read");
                return;
            }
            Tap tap = new Tap(id, page(string(comment, URL_KEY), id), SystemClock.elapsedRealtime());
            synchronized (empty) {
                tapped = tap;
            }
            Utils.runOnMainThreadDelayed(() -> noRequest(tap), REQUEST_WAIT_MS);
        } catch (Throwable failure) {
            HookStatus.threw(FAMILY, TAPS, failure);
        }
    }

    /**
     * The hook, first thing where a reply thread's section takes what its loader has: [data] holds
     * the loader's state and its answer, and [path] names the calls from the answer down to its page
     * of replies, separated by commas, as Facebook's own code makes them.
     */
    public static void threadAnswered(@Nullable Object section, @Nullable Object data, String path) {
        try {
            HookStatus.invoked(FAMILY);
            HookStatus.bound(FAMILY, ANSWERS);
            if (section == null || data == null || !Utils.settingsReady() || !reads()) return;
            Answer answer = Answer.of(data, path.split(","));
            Logger.printDebug(() -> "Reply thread: " + answer.words);
            String id = string(commentIn(section), ID_KEY);
            if (id == null) return;
            Tap tap;
            boolean again = false;
            synchronized (empty) {
                tap = tapped != null && tapped.id.equals(id)
                        && SystemClock.elapsedRealtime() - tapped.at < TAP_LASTS_MS ? tapped : null;
                if (tap != null) tap.asked = true;
                switch (answer.kind) {
                    case WAITING:
                        return;
                    case EMPTY:
                        again = empty.remove(id) != null;
                        empty.put(id, SystemClock.elapsedRealtime());
                        break;
                    default:
                        empty.remove(id);
                }
                tapped = tap == null ? tapped : null;
            }
            if (answer.kind == Kind.FAILED) HookStatus.counted(FAMILY, FAILED);
            if (answer.kind != Kind.EMPTY) return;
            // Facebook hands the same answer over again each time it lays the thread out.
            if (!again) HookStatus.counted(FAMILY, CAME_EMPTY);
            if (tap != null) openOnWeb(tap);
        } catch (Throwable failure) {
            HookStatus.threw(FAMILY, ANSWERS, failure);
        }
    }

    /** The hook, first thing as a comment's state is set up, before {@link CommentSheetOptions#openReplyThreads}. */
    public static void threadStarts(@Nullable Object section) {
        starting.set(section == null ? null : new WeakReference<>(section));
    }

    /**
     * Whether the thread being set up on this thread is one that came back empty a moment ago. Open
     * every reply thread leaves it closed then, so View replies is there for a tap to the web page.
     * Always false with Open missing replies on the web off.
     */
    static boolean startsEmpty() {
        WeakReference<Object> section = starting.get();
        starting.remove();
        if (section == null || !Settings.MISSING_REPLIES_ON_WEB.get()) return false;
        synchronized (empty) {
            if (empty.isEmpty()) return false;
        }
        String id = string(commentIn(section.get()), ID_KEY);
        if (id == null) return false;
        synchronized (empty) {
            Long since = empty.get(id);
            return since != null && SystemClock.elapsedRealtime() - since < EMPTY_LASTS_MS;
        }
    }

    /** Whether anything here is of use: the switch, or a debug log to write the reason to. */
    private static boolean reads() {
        return Settings.MISSING_REPLIES_ON_WEB.get() || Settings.DEBUG.get();
    }

    /** {@link #REQUEST_WAIT_MS} after a tap: with no word from a loader, Facebook had nothing to ask with. */
    private static void noRequest(Tap tap) {
        try {
            synchronized (empty) {
                if (tapped != tap || tap.asked) return;
                tapped = null;
                empty.remove(tap.id);
                empty.put(tap.id, SystemClock.elapsedRealtime());
            }
            HookStatus.counted(FAMILY, NOT_ASKED);
            Logger.printDebug(() -> "Reply thread: tapped, and Facebook asked for nothing. "
                    + "The comment came without what a request for its replies needs");
            openOnWeb(tap);
        } catch (Throwable failure) {
            HookStatus.threw(FAMILY, TAPS, failure);
        }
    }

    private static void openOnWeb(Tap tap) {
        if (!Utils.settingsReady() || !Settings.MISSING_REPLIES_ON_WEB.get()) return;
        if (tap.page == null) {
            Logger.printDebug(() -> "Reply thread: no web address for its comment");
            return;
        }
        Utils.runOnMainThread(() -> {
            if (!open(tap.page)) return;
            HookStatus.counted(FAMILY, OPENED);
            Utils.showToastShort(L10n.t("Facebook sent no replies. Opened on the web."));
        });
    }

    /** Opens [page] in Facebook's web view for its own pages. False when Facebook's link handler didn't take it. */
    static boolean open(String page) {
        Activity screen = CommentSheetOptions.screenInFront();
        Context from = screen != null ? screen : Utils.getContext();
        if (from == null) return false;
        Intent route = new Intent(Intent.ACTION_VIEW, Uri.parse(WEB_ROUTE + Uri.encode(page)))
                .setClassName(from.getPackageName(), URI_HANDLER);
        if (screen == null) route.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        try {
            from.startActivity(route);
            return true;
        } catch (ActivityNotFoundException | SecurityException refused) {
            Logger.printInfo(() -> "Open missing replies on the web: Facebook's link handler didn't take its own web view");
            return false;
        }
    }

    /**
     * The web page of a comment: its own link when that's on facebook.com, else one made from its
     * [id], which is "comment:POST_COMMENT" in Base64. Null when neither reads. Always on the
     * mobile site, the one Facebook's web view draws.
     */
    @Nullable
    static String page(@Nullable String url, String id) {
        if (url != null) {
            Uri link = Uri.parse(url);
            String host = link.getHost();
            if (host != null && (host.equalsIgnoreCase("facebook.com") || host.toLowerCase(java.util.Locale.ROOT).endsWith(".facebook.com"))) {
                return link.buildUpon().scheme("https").encodedAuthority(WEB_HOST).build().toString();
            }
        }
        String[] ids = ids(id);
        return ids == null ? null : "https://" + WEB_HOST + "/" + ids[0] + "?comment_id=" + ids[1];
    }

    /** The post's and the comment's number in a comment's [id], or null when it isn't made of two. */
    @Nullable
    private static String[] ids(String id) {
        String plain = id;
        if (!id.startsWith("comment:")) {
            try {
                plain = new String(Base64.decode(id, Base64.DEFAULT), StandardCharsets.UTF_8);
            } catch (IllegalArgumentException notBase64) {
                return null;
            }
        }
        if (!plain.matches("comment:\\d+_\\d+")) return null;
        return plain.substring("comment:".length()).split("_");
    }

    /**
     * The GraphQLComment [section] draws: the value of one of its fields, or of a field of one of
     * those, since Facebook keeps it in the feed props a section is handed. Null when there's none.
     */
    @Nullable
    static Object commentIn(@Nullable Object section) {
        Class<?> comment = CommentText.members().comment;
        if (section == null || comment == null) return null;
        Object[] held = values(section);
        for (Object value : held) {
            if (comment.isInstance(value)) return value;
        }
        for (Object value : held) {
            if (value == null || value.getClass().getName().startsWith("java.")
                    || value.getClass().getName().startsWith("android.")) continue;
            for (Object inner : values(value)) {
                if (comment.isInstance(inner)) return inner;
            }
        }
        return null;
    }

    /** What the instance fields [holder]'s own class declares hold, primitives left out. */
    private static Object[] values(Object holder) {
        Field[] fields = holder.getClass().getDeclaredFields();
        Object[] values = new Object[fields.length];
        for (int i = 0; i < fields.length; i++) {
            if (fields[i].getType().isPrimitive() || Modifier.isStatic(fields[i].getModifiers())) continue;
            try {
                fields[i].setAccessible(true);
                values[i] = fields[i].get(holder);
            } catch (IllegalAccessException | RuntimeException hidden) {
                // Read as holding nothing.
            }
        }
        return values;
    }

    @Nullable
    private static String string(@Nullable Object model, int key) {
        Method cachedString = CommentText.members().cachedString;
        if (model == null || cachedString == null) return null;
        try {
            Object value = cachedString.invoke(model, key);
            return value instanceof String && !((String) value).isEmpty() ? (String) value : null;
        } catch (ReflectiveOperationException | RuntimeException unread) {
            return null;
        }
    }

    enum Kind {
        /** A request is on its way, or what came was only the phone's own copy. */
        WAITING,
        /** The answer holds replies, or says there are more pages of them. */
        REPLIES,
        /** The server's own answer, with nothing in it. */
        EMPTY,
        FAILED
    }

    /** What a thread's loader had, and how the debug log puts it. */
    static final class Answer {
        final Kind kind;
        final String words;

        private Answer(Kind kind, String words) {
            this.kind = kind;
            this.words = words;
        }

        /**
         * Reads [data]: the loader's state is its enum with an IDLE_STATE, where the answer came from
         * its enum with a FROM_NETWORK, and the answer the field [path]'s first call can be made on.
         */
        static Answer of(Object data, String[] path) throws ReflectiveOperationException {
            String state = null;
            String origin = null;
            Throwable error = null;
            Object answer = null;
            for (Object value : values(data)) {
                if (value instanceof Enum) {
                    if (has((Enum<?>) value, "IDLE_STATE")) state = ((Enum<?>) value).name();
                    if (has((Enum<?>) value, "FROM_NETWORK")) origin = ((Enum<?>) value).name();
                } else if (value instanceof Throwable) {
                    error = (Throwable) value;
                } else if (value != null && call(value, path[0]) != null) {
                    answer = value;
                }
            }
            String from = origin == null ? "" : " (" + origin + ")";
            if (error != null || "DOWNLOAD_ERROR".equals(state)) {
                return new Answer(Kind.FAILED, "the request failed"
                        + (error == null ? "" : " with " + error.getClass().getSimpleName()));
            }
            if (!"IDLE_STATE".equals(state)) return new Answer(Kind.WAITING, "asked for" + from);
            // An answer off the phone's own store is followed by the server's.
            Kind none = origin == null || origin.equals("FROM_NETWORK") ? Kind.EMPTY : Kind.WAITING;
            if (answer == null) return new Answer(none, "Facebook's answer held nothing" + from);
            Object at = answer;
            for (int step = 0; step < path.length; step++) {
                Method next = call(at, path[step]);
                Object value = next == null ? null : next.invoke(at);
                if (value == null) {
                    int missing = step + 1;
                    return new Answer(none, "Facebook's answer stopped at step " + missing + " of " + path.length
                            + ", before its replies" + from);
                }
                at = value;
            }
            Object list = at.getClass().getField("list").get(at);
            int replies = list instanceof List ? ((List<?>) list).size() : 0;
            boolean more = at.getClass().getField("hasNextPage").getBoolean(at);
            return new Answer(replies > 0 || more ? Kind.REPLIES : none, "Facebook's answer had " + replies
                    + (replies == 1 ? " reply" : " replies") + (more ? " and more pages" : " and no more pages") + from);
        }

        private static boolean has(Enum<?> value, String name) {
            for (Object constant : value.getDeclaringClass().getEnumConstants()) {
                if (((Enum<?>) constant).name().equals(name)) return true;
            }
            return false;
        }

        @Nullable
        private static Method call(Object holder, String name) {
            try {
                Method method = holder.getClass().getMethod(name);
                method.setAccessible(true);
                return method;
            } catch (NoSuchMethodException | RuntimeException missing) {
                return null;
            }
        }
    }

    /** Forgets every tap and empty thread, for a test's start. */
    static void forgetForTests() {
        synchronized (empty) {
            tapped = null;
            empty.clear();
        }
        starting.remove();
    }
}
