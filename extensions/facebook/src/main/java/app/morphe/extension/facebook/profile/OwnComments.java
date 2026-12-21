/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.extension.facebook.profile;

import android.app.Activity;
import android.content.Context;
import android.content.ContextWrapper;
import android.view.View;

import androidx.annotation.Nullable;

import java.lang.ref.WeakReference;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import app.morphe.extension.facebook.download.PostDetails;
import app.morphe.extension.facebook.profile.BulkDelete.Item;
import app.morphe.extension.facebook.profile.BulkDelete.Kind;
import app.morphe.extension.facebook.stories.StorySeen;
import app.morphe.extension.shared.diagnostics.HookStatus;

/**
 * Facebook's held-comment menu offers DELETE and REMOVE separately. Only DELETE opens the author's
 * confirmation. Keep that exact action on its window while the model, session and author agree.
 * Never call the mutation or the confirmation's positive button. All access is on the UI thread.
 */
public final class OwnComments implements View.OnAttachStateChangeListener {
    private static final String HOOK = "Held comment Delete";
    private static final String SESSION = "com.facebook.auth.usersession.FbUserSession";
    private static final String COMMENT = "com.facebook.graphql.model.GraphQLComment";
    private static final int ID = "id".hashCode();
    private static final int AUTHOR = "author".hashCode();
    private static final int BODY = "body".hashCode();
    private static final int TEXT = "text".hashCode();
    private static WeakReference<OwnComments> current = new WeakReference<>(null);

    // The window owns these callbacks, which can themselves reference the activity.
    private final Activity host;
    private final String viewer;
    private final Map<String, Entry> entries = new LinkedHashMap<>();

    private OwnComments(Activity host, String viewer) {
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
        OwnComments list = current.get();
        if (list != null) list.onViewDetachedFromWindow(list.host.getWindow().getDecorView());
    }

    /** Observe the option before Facebook adds it. Keep the menu and its original action intact. */
    public static void offered(Object kind, String title, Object options, Object action) {
        try {
            if (!delete(kind) || !OwnPosts.switchedOn()) return;
            HookStatus.bound(OwnPosts.FAMILY, HOOK);
            capture(kind, action, OwnPosts.viewer());
        } catch (ReflectiveOperationException | RuntimeException failure) {
            HookStatus.threw(OwnPosts.FAMILY, HOOK, failure);
        }
    }

    private static boolean delete(Object kind) {
        return kind instanceof Enum && "DELETE".equals(((Enum<?>) kind).name());
    }

    @Nullable
    static Item capture(Object kind, Object action, @Nullable String viewer) throws ReflectiveOperationException {
        if (!delete(kind) || action == null || viewer == null || !OwnPosts.switchedOn()) return null;
        return remember(action, viewer);
    }

    /** The older sheet offers Delete separately from Remove, with a different confirmation callback. */
    public static void offeredSheet(Object sheet) {
        try {
            if (OwnPosts.switchedOn()) inspectSheet(sheet, null, null, null, null, null, null);
        } catch (RuntimeException failure) {
            HookStatus.threw(OwnPosts.FAMILY, HOOK, failure);
        }
    }

    /** Filled from Facebook's Delete row. The spare arguments hold its prompt inputs. */
    public static void inspectSheet(Object sheet, Object context, Object logging, Object session,
                                    Object wrapper, Object listener, Object helper) {
    }

    /** Filled with the native prompt call, never the dialog button's handler. */
    public static boolean openSheet(Object helper, Object context, Object logging,
                                    Object session, Object wrapper, Object listener) {
        return false;
    }

    private static final class Sheet {
        // The reader below checks the same three captured objects as the newer menu.
        final Object context;
        final Object session;
        final Object wrapper;
        final java.util.function.BooleanSupplier prompt;

        Sheet(Object helper, Context context, Object logging, Object session, Object wrapper, Object listener) {
            this.context = context;
            this.session = session;
            this.wrapper = wrapper;
            this.prompt = () -> openSheet(helper, context, logging, session, wrapper, listener);
        }
    }

    @Nullable
    public static Item rememberSheet(Object helper, Context context, Object logging, Object session, Object wrapper,
                                     Object listener, @Nullable String viewer) {
        if (viewer == null || !OwnPosts.switchedOn() || helper == null || logging == null || listener == null) return null;
        try {
            return remember(new Sheet(helper, context, logging, session, wrapper, listener), viewer);
        } catch (ReflectiveOperationException failure) {
            HookStatus.threw(OwnPosts.FAMILY, HOOK, failure);
            return null;
        }
    }

    @Nullable
    private static Item remember(Object action, String viewer) throws ReflectiveOperationException {
        Entry entry = read(action, viewer);
        if (entry == null) return null;
        OwnComments list = current.get();
        if (list == null || list.host != entry.host || !list.viewer.equals(viewer)) {
            clear();
            list = new OwnComments(entry.host, viewer);
            current = new WeakReference<>(list);
        }
        list.entries.put(entry.item.id, entry);
        if (list.entries.size() > BulkDelete.DEFAULT_CAP) list.entries.remove(list.entries.keySet().iterator().next());
        return entry.item;
    }

    static void appendTo(List<Item> items, @Nullable String viewer) {
        OwnComments list = current.get();
        if (list == null) return;
        if (!list.viewer.equals(viewer) || !live(list.host)) {
            clear();
            return;
        }
        for (Entry entry : list.entries.values()) items.add(entry.item);
    }

    /** Consume only the reviewed callback. Facebook asks for the final decision. */
    static boolean review(Item item, String viewer, Activity host) throws ReflectiveOperationException {
        OwnComments list = current.get();
        if (list == null || list.host != host || !list.viewer.equals(viewer) || !live(host)
                || !OwnPosts.switchedOn()) return false;
        Entry selected = list.entries.get(item.id);
        if (selected == null || selected.item != item) return false;
        list.entries.remove(item.id);
        Entry now = read(selected.action, viewer);
        if (now == null || now.host != host || now.model != selected.model || !now.item.id.equals(item.id)
                || now.item.postedSeconds != item.postedSeconds || !now.item.preview.equals(item.preview)) return false;
        if (selected.action instanceof Sheet) {
            Sheet sheet = (Sheet) selected.action;
            return sheet.prompt.getAsBoolean();
        }
        Method invoke = selected.action.getClass().getMethod("invoke");
        invoke.setAccessible(true);
        invoke.invoke(selected.action);
        return true;
    }

    private static boolean live(Activity host) {
        return host != null && !host.isFinishing() && !host.isDestroyed()
                && host.getWindow().getDecorView().isAttachedToWindow();
    }

    private static final class Entry {
        final Activity host;
        final Object action;
        final Object model;
        final Item item;

        Entry(Activity host, Object action, Object model, Item item) {
            this.host = host;
            this.action = action;
            this.model = model;
            this.item = item;
        }
    }

    /** The callback captures the session, the context and one wrapper with the GraphQLComment. */
    @Nullable
    private static Entry read(Object action, String viewer) throws ReflectiveOperationException {
        Class<?> session = Class.forName(SESSION, false, action.getClass().getClassLoader());
        Class<?> comment = Class.forName(COMMENT, false, action.getClass().getClassLoader());
        Object model = null;
        Context context = null;
        boolean ownSession = false;
        for (Field field : action.getClass().getDeclaredFields()) {
            if (field.getType() != Object.class || Modifier.isStatic(field.getModifiers())) continue;
            field.setAccessible(true);
            Object value = field.get(action);
            if (value instanceof Context) {
                if (context != null) return null;
                context = (Context) value;
            } else if (session.isInstance(value)) {
                if (ownSession || !viewer.equals(StorySeen.account(value))) return null;
                ownSession = true;
            } else if (value != null) {
                for (Field inner : value.getClass().getDeclaredFields()) {
                    if (inner.getType() != Object.class || Modifier.isStatic(inner.getModifiers())) continue;
                    inner.setAccessible(true);
                    Object child = inner.get(value);
                    if (!comment.isInstance(child)) continue;
                    if (model != null) return null;
                    model = child;
                }
            }
        }
        for (int depth = 0; depth < 8 && context instanceof ContextWrapper && !(context instanceof Activity); depth++) {
            context = ((ContextWrapper) context).getBaseContext();
        }
        if (!(context instanceof Activity) || !live((Activity) context) || !ownSession || !PostDetails.isLiveTree(model)) return null;
        Object author = PostDetails.tree(model, AUTHOR);
        if (!PostDetails.isLiveTree(author) || !viewer.equals(PostDetails.string(author, ID))) return null;
        String id = PostDetails.string(model, ID);
        Object body = PostDetails.tree(model, BODY);
        if (id == null || id.isEmpty() || !PostDetails.isLiveTree(body)) return null;
        String text = OwnPosts.preview(PostDetails.string(body, TEXT));
        if (text.isEmpty()) return null;
        Item item = new Item(id, null, Kind.COMMENT, PostDetails.createdSecondsOf(model), text);
        return new Entry((Activity) context, action, model, item);
    }
}
