/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.extension.facebook.profile;

import android.app.Activity;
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
import app.morphe.extension.shared.diagnostics.HookStatus;

/**
 * Only the window showing an archived story owns its menu action. The original Delete row opens
 * Facebook's confirmation, including its crosspost choices. The extra row opens only our picker.
 * No confirmation button or mutation is kept. The viewer and its callbacks stay on the UI thread.
 */
public final class OwnArchivedStories implements View.OnAttachStateChangeListener {
    private static final String HOOK = "Archived story menu";
    private static WeakReference<OwnArchivedStories> current = new WeakReference<>(null);

    private final Activity host;
    private final String viewer;
    private final Map<String, Entry> entries = new LinkedHashMap<>();

    private OwnArchivedStories(Activity host, String viewer) {
        this.host = host;
        this.viewer = viewer;
        host.getWindow().getDecorView().addOnAttachStateChangeListener(this);
    }

    @Override public void onViewAttachedToWindow(View view) { }

    @Override public void onViewDetachedFromWindow(View view) {
        entries.clear();
        view.removeOnAttachStateChangeListener(this);
        if (current.get() == this) current.clear();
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
            return offer(action, row, OwnPosts.viewer(), () -> inspect(action, null, null, null, null, null, null, null));
        } catch (ReflectiveOperationException | RuntimeException failure) {
            HookStatus.threw(OwnPosts.FAMILY, HOOK, failure);
            return null;
        }
    }

    @Nullable
    static Object offer(Object action, Object row, @Nullable String viewer, Supplier<Object> read)
            throws ReflectiveOperationException {
        OwnArchivedStories list = current.get();
        if (list != null && (!list.viewer.equals(viewer) || !live(list.host) || !OwnPosts.switchedOn())) {
            clear();
            list = null;
        }
        if (!OwnPosts.switchedOn() || viewer == null) return null;
        Snapshot story = (Snapshot) read.get();
        if (story == null || !viewer.equals(story.owner)) return null;
        Class<?>[] interfaces = action.getClass().getInterfaces();
        if (interfaces.length != 1) return null;
        Method[] methods = interfaces[0].getDeclaredMethods();
        if (methods.length != 1) return null;
        Method click = methods[0];
        if (click.getReturnType() != void.class || click.getParameterTypes().length != 1
                || click.getParameterTypes()[0] != row.getClass() || Modifier.isStatic(click.getModifiers())) return null;
        click.setAccessible(true);
        if (list == null || list.host != story.host) {
            clear();
            list = new OwnArchivedStories(story.host, viewer);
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
            if (!stories.isEmpty()) DeleteOwnPostsScreen.openArchive(list.host, stories);
        } catch (RuntimeException failure) {
            HookStatus.threw(OwnPosts.FAMILY, HOOK, failure);
        }
    }

    public static List<Item> items(Activity host) {
        return items(host, OwnPosts.viewer());
    }

    static List<Item> items(Activity host, @Nullable String viewer) {
        OwnArchivedStories list = current.get();
        if (list == null) return Collections.emptyList();
        if (!OwnPosts.switchedOn() || !list.viewer.equals(viewer) || !live(list.host)) {
            clear();
            return Collections.emptyList();
        }
        if (host != list.host) return Collections.emptyList();
        List<Item> items = new ArrayList<>();
        for (Entry entry : list.entries.values()) items.add(entry.story.item);
        return items;
    }

    static boolean review(Item item, @Nullable String viewer, @Nullable Activity host) throws ReflectiveOperationException {
        OwnArchivedStories list = current.get();
        if (list == null) return false;
        if (list.host != host || !list.viewer.equals(viewer) || !live(host) || !OwnPosts.switchedOn()) {
            clear();
            return false;
        }
        Entry entry = list.entries.get(item.id);
        if (entry == null || entry.story.item != item) return false;
        list.entries.remove(item.id);
        Snapshot now = (Snapshot) entry.read.get();
        if (now == null || now.host != host || !now.owner.equals(viewer)
                || now.card != entry.story.card || now.bucket != entry.story.bucket || now.model != entry.story.model
                || !item.id.equals(now.item.id) || item.postedSeconds != now.item.postedSeconds
                || !item.preview.equals(now.item.preview)) return false;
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
        final Object bucket;
        final Object card;
        final Object model;
        final Item item;

        Snapshot(Activity host, String owner, Object bucket, Object card, Object model, Item item) {
            this.host = host;
            this.owner = owner;
            this.bucket = bucket;
            this.card = card;
            this.model = model;
            this.item = item;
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
                                  String owner, Object model) {
        if (!(mode instanceof Enum) || !"ARCHIVED".equals(((Enum<?>) mode).name()) || !live(host)
                || bucket == null || card == null || owner == null || !owner.equals(StorySeen.account(session))) return null;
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
            return new Snapshot(host, owner, bucket, card, model, item);
        } catch (ReflectiveOperationException | RuntimeException failure) {
            HookStatus.threw(OwnPosts.FAMILY, HOOK, failure);
            return null;
        }
    }

    /** Filled by the patch. The spare registers hold the original listener's fields. */
    @Nullable
    public static Object inspect(Object action, Object mode, Object session, Object bucket, Object card,
                                 Object window, Object owner, Object model) {
        return null;
    }
}
