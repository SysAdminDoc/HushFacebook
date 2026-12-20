/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.extension.facebook.profile;

import android.app.Activity;
import android.content.Context;
import android.view.View;

import androidx.annotation.Nullable;

import java.lang.ref.WeakReference;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.lang.reflect.Proxy;
import java.text.DateFormat;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;

import app.morphe.extension.facebook.download.PostDetails;
import app.morphe.extension.facebook.profile.BulkDelete.Item;
import app.morphe.extension.facebook.profile.BulkDelete.Kind;
import app.morphe.extension.facebook.settings.DeleteOwnPostsScreen;
import app.morphe.extension.facebook.stories.StorySeen;
import app.morphe.extension.shared.L10n;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.diagnostics.HookStatus;

/**
 * Only the story viewer and session that offered a menu action can use it. The original Delete row opens
 * Facebook's confirmation, including its crosspost choices. The extra row opens only our picker.
 * No confirmation button or mutation is kept. The viewer and its callbacks stay on the UI thread.
 */
public final class OwnArchivedStories implements View.OnAttachStateChangeListener {
    private static final String HOOK = "Archived story menu";
    private static volatile WeakReference<OwnArchivedStories> current = new WeakReference<>(null);

    private final Activity host;
    private final String account;
    private final Object session;
    private final Object viewer;
    private volatile boolean closed;
    private final Map<String, Entry> entries = new LinkedHashMap<>();

    private OwnArchivedStories(Snapshot story) {
        host = story.host;
        account = story.owner;
        session = story.session;
        viewer = story.viewer;
        host.getWindow().getDecorView().addOnAttachStateChangeListener(this);
    }

    @Override public void onViewAttachedToWindow(View view) { }

    @Override public void onViewDetachedFromWindow(View view) {
        closed = true;
        entries.clear();
        view.removeOnAttachStateChangeListener(this);
        if (current.get() == this) current.clear();
    }

    /** A story Fragment can leave without its host Activity being destroyed. */
    public static void viewerClosed(Object viewer) {
        OwnArchivedStories list = current.get();
        if (list == null || list.viewer != viewer) return;
        list.closed = true;
        Utils.runOnMainThreadNowOrLater(() -> {
            if (current.get() == list) clear();
        });
    }

    private boolean owns(@Nullable Snapshot story) {
        return !closed && story != null && story.host == host && story.viewer == viewer
                && story.session == session && account.equals(story.owner);
    }

    static void clear() {
        OwnArchivedStories list = current.get();
        if (list != null) list.onViewDetachedFromWindow(list.host.getWindow().getDecorView());
    }

    public static String title() {
        return L10n.t("Review archived stories");
    }

    /** Called just after Facebook adds its own Delete row. Null leaves the menu alone. */
    @Nullable
    public static Object offered(Object action, Object row) {
        try {
            if (!OwnPosts.switchedOn()) {
                clear();
                return null;
            }
            Context context = Utils.getContext();
            Object login = context == null ? null : OwnPosts.userSession(context);
            if (login == null) {
                clear();
                return null;
            }
            // Facebook's login and the viewer's session can each be replaced under the same ID.
            return offer(action, row, OwnPosts.viewer(), () -> login == OwnPosts.userSession(context)
                    ? inspect(action, null, null, null, null, null, null, null, null) : null);
        } catch (ReflectiveOperationException | RuntimeException failure) {
            HookStatus.threw(OwnPosts.FAMILY, HOOK, failure);
            return null;
        }
    }

    @Nullable
    static Object offer(Object action, Object row, @Nullable String account, Supplier<Object> read)
            throws ReflectiveOperationException {
        OwnArchivedStories list = current.get();
        if (list != null && (!list.account.equals(account) || !live(list.host) || !OwnPosts.switchedOn())) {
            clear();
            list = null;
        }
        if (!OwnPosts.switchedOn() || account == null) return null;
        Snapshot story = (Snapshot) read.get();
        if (story == null || !account.equals(story.owner)) return null;
        Class<?>[] interfaces = action.getClass().getInterfaces();
        if (interfaces.length != 1) return null;
        Method[] methods = interfaces[0].getDeclaredMethods();
        if (methods.length != 1) return null;
        Method click = methods[0];
        if (click.getReturnType() != void.class || click.getParameterTypes().length != 1
                || click.getParameterTypes()[0] != row.getClass() || Modifier.isStatic(click.getModifiers())) return null;
        click.setAccessible(true);
        if (list == null || !list.owns(story)) {
            clear();
            list = new OwnArchivedStories(story);
            current = new WeakReference<>(list);
        }
        Entry entry = new Entry(story, read, () -> click.invoke(action, row));
        Object picker = Proxy.newProxyInstance(action.getClass().getClassLoader(), interfaces, (proxy, method, args) -> {
            if (method.equals(click)) {
                open(entry);
                return null;
            }
            if ("equals".equals(method.getName())) return proxy == args[0];
            if ("hashCode".equals(method.getName())) return System.identityHashCode(proxy);
            return HOOK;
        });
        list.entries.put(story.item.id, entry);
        if (list.entries.size() > BulkDelete.DEFAULT_CAP) list.entries.remove(list.entries.keySet().iterator().next());
        HookStatus.bound(OwnPosts.FAMILY, HOOK);
        return picker;
    }

    private static void open(Entry entry) {
        try {
            OwnArchivedStories list = current.get();
            if (list == null || list.entries.get(entry.story.item.id) != entry) return;
            List<Item> stories = items(list.host);
            if (stories.isEmpty() || list.entries.get(entry.story.item.id) != entry) return;
            DeleteOwnPostsScreen.openArchive(list.host, stories);
        } catch (RuntimeException failure) {
            HookStatus.threw(OwnPosts.FAMILY, HOOK, failure);
        }
    }

    public static List<Item> items(Activity host) {
        return items(host, OwnPosts.viewer());
    }

    static List<Item> items(Activity host, @Nullable String account) {
        OwnArchivedStories list = current.get();
        if (list == null) return Collections.emptyList();
        if (list.closed || !OwnPosts.switchedOn() || !list.account.equals(account) || !live(list.host)) {
            clear();
            return Collections.emptyList();
        }
        if (host != list.host) return Collections.emptyList();
        List<Item> items = new ArrayList<>();
        // The viewer can survive a fresh login for the same account. Check its original
        // callbacks before displaying the list as well as before opening a confirmation.
        java.util.Iterator<Entry> rows = list.entries.values().iterator();
        while (rows.hasNext()) {
            Entry entry = rows.next();
            try {
                Snapshot now = (Snapshot) entry.read.get();
                if (list.owns(now) && entry.story.sameCard(now)) {
                    items.add(entry.story.item);
                    continue;
                }
            } catch (RuntimeException failure) {
                HookStatus.threw(OwnPosts.FAMILY, HOOK, failure);
            }
            rows.remove();
        }
        return items;
    }

    static boolean review(Item item, @Nullable String account, @Nullable Activity host) throws ReflectiveOperationException {
        OwnArchivedStories list = current.get();
        if (list == null) return false;
        if (list.closed || list.host != host || !list.account.equals(account) || !live(host) || !OwnPosts.switchedOn()) {
            clear();
            return false;
        }
        Entry entry = list.entries.get(item.id);
        if (entry == null || entry.story.item != item) return false;
        list.entries.remove(item.id);
        Snapshot now = (Snapshot) entry.read.get();
        if (!list.owns(now) || !entry.story.sameCard(now)) return false;
        entry.confirm.open();
        return true;
    }

    private static boolean live(@Nullable Activity host) {
        return host != null && !host.isFinishing() && !host.isDestroyed()
                && host.getWindow().getDecorView().isAttachedToWindow();
    }

    private interface Confirmation {
        void open() throws ReflectiveOperationException;
    }

    private static final class Entry {
        final Snapshot story;
        final Supplier<Object> read;
        final Confirmation confirm;

        Entry(Snapshot story, Supplier<Object> read, Confirmation confirm) {
            this.story = story;
            this.read = read;
            this.confirm = confirm;
        }
    }

    private static final class Snapshot {
        final Activity host;
        final String owner;
        final Object session;
        final Object viewer;
        final Object bucket;
        final Object card;
        final Object model;
        final Item item;

        Snapshot(Activity host, String owner, Object session, Object viewer, Object bucket, Object card, Object model, Item item) {
            this.host = host;
            this.owner = owner;
            this.session = session;
            this.viewer = viewer;
            this.bucket = bucket;
            this.card = card;
            this.model = model;
            this.item = item;
        }

        boolean sameCard(Snapshot other) {
            return card == other.card && bucket == other.bucket && model == other.model
                    && item.id.equals(other.item.id) && item.postedSeconds == other.item.postedSeconds
                    && item.preview.equals(other.item.preview);
        }
    }

    /** The archive bucket has one list of cards. A different bucket or a stale card stays out. */
    private static boolean contains(Object bucket, Object card) throws IllegalAccessException {
        List<?> cards = null;
        for (Field field : bucket.getClass().getDeclaredFields()) {
            if (Modifier.isStatic(field.getModifiers()) || !List.class.isAssignableFrom(field.getType())) continue;
            if (cards != null) return false;
            field.setAccessible(true);
            cards = (List<?>) field.get(bucket);
            if (cards == null) return false;
        }
        if (cards != null) for (Object member : cards) if (member == card) return true;
        return false;
    }

    /** The action, its archive bucket and the current viewer must all agree on the account. */
    @Nullable
    public static Object snapshot(Object mode, Object session, Object bucket, Object card, Activity host,
                                  String owner, Object model, Object viewer) {
        if (!(mode instanceof Enum) || !"ARCHIVED".equals(((Enum<?>) mode).name()) || !live(host)
                || viewer == null || bucket == null || card == null || owner == null
                || !owner.equals(StorySeen.account(session))) return null;
        try {
            if (!contains(bucket, card) || !PostDetails.isLiveTree(model)) return null;
            String id = PostDetails.string(model, "id".hashCode());
            long seconds = PostDetails.createdSecondsOf(model);
            if (id == null || id.isEmpty() || seconds <= 0 || seconds > Long.MAX_VALUE / 1000L) return null;
            List<?> actors = PostDetails.trees(model, "actors".hashCode());
            if (actors != null && !actors.isEmpty() && !owner.equals(PostDetails.string(actors.get(0), "id".hashCode()))) {
                return null;
            }
            String words = OwnPosts.preview(PostDetails.string(PostDetails.tree(model, "message".hashCode()), "text".hashCode()));
            String time = DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.MEDIUM).format(new Date(seconds * 1000L));
            Item item = new Item(id, null, Kind.ARCHIVE, seconds, words.isEmpty() ? time : time + " · " + words);
            return new Snapshot(host, owner, session, viewer, bucket, card, model, item);
        } catch (ReflectiveOperationException | RuntimeException failure) {
            HookStatus.threw(OwnPosts.FAMILY, HOOK, failure);
            return null;
        }
    }

    /** Filled by the patch. The spare registers hold the original listener's fields. */
    @Nullable
    public static Object inspect(Object action, Object mode, Object session, Object bucket, Object card,
                                 Object window, Object owner, Object model, Object viewer) {
        return null;
    }
}
