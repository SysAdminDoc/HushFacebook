/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.extension.facebook.download;

import android.app.Activity;
import android.app.Dialog;
import android.content.Context;
import android.content.ContextWrapper;
import android.content.res.ColorStateList;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Color;
import android.graphics.Outline;
import android.graphics.Rect;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.HapticFeedbackConstants;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.ViewGroup;
import android.view.ViewOutlineProvider;
import android.view.Window;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.ProgressBar;

import androidx.annotation.Nullable;

import java.io.File;
import java.lang.ref.WeakReference;
import java.lang.reflect.Field;
import java.lang.reflect.InvocationHandler;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.lang.reflect.Proxy;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.WeakHashMap;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import app.morphe.extension.facebook.settings.FamilyNames;
import app.morphe.extension.facebook.settings.Settings;
import app.morphe.extension.shared.L10n;
import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.diagnostics.HookStatus;

/**
 * Hold a profile picture to see it bigger (#796): in the list of people who reacted to a post, a
 * finger held still on a person's picture shows that picture big over a dark screen, and a tap or
 * Back closes it. A plain tap still opens the person's profile, unless Open the picture with a tap
 * is on too: then a tap that lifts before the platform's long press, on the picture itself, opens
 * it big the same way, and the row hears a cancel instead of the lift, so no profile opens. A tap on
 * the name or anywhere else on the row finds no picture under it and reaches Facebook whole.
 *
 * <p>Facebook asks for the list's pictures at 40 dp ({@code reactors_profile_image_size}), too small
 * to see anyone by, so while the switch is on {@link #imageSize} asks for a bigger size of the same
 * pictures, and the big copy is the one Facebook's own image loading already decoded for the row.
 * Only a picture with no decoded copy big enough is fetched again, from the address Facebook loaded
 * it from on Meta's media servers ({@link Downloader}, Meta's hosts only).
 *
 * <p>The list is drawn with Litho, whose touches never reach a view's long-click listener, so the
 * window the list shows in has its {@link Window.Callback} wrapped, as {@link FeedPhotoCopy} does for
 * the feed. {@link #listShown} hears each list as its view is made, finds its window (the list's own
 * dialog, a parent's, or the screen's) and wraps it once. A press counts only inside a list that's
 * still on screen, and only once it has been held past the platform's long press and a little more,
 * so a menu Facebook opens for the row itself takes the window first and the press is left to it.
 * The picture is the square drawable under the finger, and its address and decoded copy are found by
 * a short walk of the objects behind it. Nothing here logs an address.
 *
 * <p>Previous and Next at the top of the big picture go through everyone in the list, in its order
 * ({@link ReactorSlides}).
 */
public final class ReactorPictures {
    private static final String FAMILY = FamilyNames.COMMENT_SHEET_OPTIONS;

    static final String LIST_HOOK = "reaction list picture hold";
    static final String SIZE_HOOK = "reaction list picture size";
    /** Counted each time a held picture opens big. */
    static final String SHOWN = "Reaction list picture shown big";
    /** Counted each time Previous or Next brings up someone else's. */
    static final String STEPPED = "Reaction list pictures gone through";

    /** How many times bigger the list asks for its pictures, and the most it asks for. */
    static final int SCALE = 4;
    static final int MAX_SIZE = 720;
    /** A decoded copy at least this wide is big enough; a smaller one is fetched again. */
    static final int GOOD_ENOUGH = 360;

    /** How far a walk goes, and how many objects one press may look at. */
    private static final int MAX_DEPTH = 7;
    private static final int BUDGET = 30_000;

    /** A profile picture's crop on Meta's media servers, {@code t39.30808-1} or {@code t1.30497-1}. */
    private static final Pattern AVATAR = Pattern.compile("/t\\d+\\.\\d+-1/");
    private static final Pattern IMAGE_FILE = Pattern.compile("\\.(jpe?g|png|webp)(\\?|$)");
    /**
     * The size an address asks its picture in: {@code ctp=s480x480}, which Facebook sets itself to the
     * size it draws, or in {@code stp=cp0_dst-jpg_s240x240_tt6}, which is part of what's signed.
     */
    private static final Pattern DRAWN_SIZE = Pattern.compile("[?&]ctp=s(\\d{2,4})x\\d{2,4}");
    private static final Pattern SIGNED_SIZE = Pattern.compile("[?&]stp=[^&]*?(?<![a-z])s(\\d{2,4})x\\d{2,4}");

    /** The lists on screen, by their root view. */
    private static final Map<View, Boolean> LISTS = Collections.synchronizedMap(new WeakHashMap<>());
    private static final Map<Window, Boolean> WRAPPED = Collections.synchronizedMap(new WeakHashMap<>());

    private ReactorPictures() {
    }

    static boolean on() {
        return Utils.settingsReady() && Settings.HOLD_REACTOR_PICTURE.get();
    }

    /**
     * The hook on the size the reaction list asks its pictures in: a bigger size while the switch
     * is on, Facebook's own otherwise. A change shows on lists opened after it.
     */
    @Nullable
    public static Integer imageSize(@Nullable Integer size) {
        try {
            HookStatus.invoked(FAMILY);
            if (size == null || !on()) return size;
            int bigger = biggerSize(size);
            return bigger == size ? size : Integer.valueOf(bigger);
        } catch (Throwable failure) {
            HookStatus.threw(FAMILY, SIZE_HOOK, failure);
            return size;
        }
    }

    /** [size] times {@link #SCALE}, no more than {@link #MAX_SIZE}, and never smaller than [size]. */
    static int biggerSize(int size) {
        if (size <= 0) return size;
        return Math.max(size, (int) Math.min((long) size * SCALE, MAX_SIZE));
    }

    /** The hook first thing in the reaction list's onViewCreated: the list's fragment and its view. */
    public static void listShown(@Nullable Object fragment, @Nullable View view) {
        try {
            HookStatus.invoked(FAMILY);
            if (view == null || !on()) return;
            LISTS.put(view, Boolean.TRUE);
            WeakReference<Object> owner = new WeakReference<>(fragment);
            if (view.isAttachedToWindow()) {
                watch(owner.get(), view);
                return;
            }
            view.addOnAttachStateChangeListener(new View.OnAttachStateChangeListener() {
                @Override
                public void onViewAttachedToWindow(View attached) {
                    attached.removeOnAttachStateChangeListener(this);
                    watch(owner.get(), attached);
                }

                @Override
                public void onViewDetachedFromWindow(View detached) {
                }
            });
        } catch (Throwable failure) {
            HookStatus.threw(FAMILY, LIST_HOOK, failure);
        }
    }

    private static void watch(@Nullable Object fragment, View view) {
        try {
            Window window = windowOf(fragment, view);
            if (window == null) {
                Logger.printDebug(() -> "Reaction list pictures: the list's window wasn't found");
                return;
            }
            if (WRAPPED.containsKey(window)) return;
            Window.Callback inner = window.getCallback();
            if (inner == null) return;
            window.setCallback((Window.Callback) Proxy.newProxyInstance(ReactorPictures.class.getClassLoader(),
                    new Class<?>[]{Window.Callback.class}, new Press(window, inner)));
            WRAPPED.put(window, Boolean.TRUE);
            HookStatus.bound(FAMILY, LIST_HOOK);
        } catch (Throwable failure) {
            HookStatus.threw(FAMILY, LIST_HOOK, failure);
        }
    }

    /**
     * The window [view] shows in: the dialog of its fragment or of a fragment above it, or the
     * screen's own, whichever one's decor is the view's root. Null when none is.
     */
    @Nullable
    static Window windowOf(@Nullable Object fragment, View view) {
        View root = view.getRootView();
        Object at = fragment;
        for (int depth = 0; at != null && depth < 6; depth++) {
            Object dialog = call(at, "getDialog");
            if (dialog instanceof Dialog) {
                Window window = ((Dialog) dialog).getWindow();
                if (window != null && window.peekDecorView() == root) return window;
            }
            at = call(at, "getParentFragment");
        }
        Activity activity = activityOf(view.getContext());
        Window window = activity == null ? null : activity.getWindow();
        return window != null && window.peekDecorView() == root ? window : null;
    }

    /** What [target]'s public no-argument [name] answers, or null when it has none or it throws. */
    @Nullable
    private static Object call(Object target, String name) {
        try {
            Method method = target.getClass().getMethod(name);
            return method.getParameterTypes().length == 0 ? method.invoke(target) : null;
        } catch (ReflectiveOperationException | RuntimeException absent) {
            return null;
        }
    }

    @Nullable
    private static Activity activityOf(@Nullable Context context) {
        for (int i = 0; context != null && i < 10; i++) {
            if (context instanceof Activity) return (Activity) context;
            if (!(context instanceof ContextWrapper)) return null;
            context = ((ContextWrapper) context).getBaseContext();
        }
        return null;
    }

    /** Passes every call on, timing a still finger on the way and keeping the rest of a press it took. */
    private static final class Press implements InvocationHandler {
        private final Window window;
        private final Window.Callback inner;
        private final Handler main = new Handler(Looper.getMainLooper());
        private final Runnable fire = this::fire;
        private float downX;
        private float downY;
        private long downTime;
        private boolean timing;
        private boolean keep;

        Press(Window window, Window.Callback inner) {
            this.window = window;
            this.inner = inner;
        }

        @Override
        public Object invoke(Object proxy, Method method, Object[] args) throws Throwable {
            if (method.getDeclaringClass() == Object.class) {
                switch (method.getName()) {
                    case "equals": return proxy == args[0];
                    case "hashCode": return System.identityHashCode(proxy);
                    case "toString": return "ReactorPictures(" + inner + ")";
                }
            }
            if (args != null && args.length == 1 && args[0] instanceof MotionEvent
                    && "dispatchTouchEvent".equals(method.getName())) {
                try {
                    if (touch((MotionEvent) args[0])) return true;
                } catch (Throwable failure) {
                    stop();
                    HookStatus.threw(FAMILY, LIST_HOOK, failure);
                }
            }
            try {
                return method.invoke(inner, args);
            } catch (InvocationTargetException failure) {
                throw failure.getCause() == null ? failure : failure.getCause();
            }
        }

        /** True to keep [event] from Facebook. */
        private boolean touch(MotionEvent event) {
            switch (event.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    stop();
                    keep = false;
                    if (!on() || listAt(window, (int) event.getRawX(), (int) event.getRawY()) == null) return false;
                    timing = true;
                    downX = event.getRawX();
                    downY = event.getRawY();
                    downTime = event.getDownTime();
                    // Later than the platform's long press, so a menu Facebook opens has taken the window by then.
                    main.postDelayed(fire, ViewConfiguration.getLongPressTimeout() * 3L / 2 + 150);
                    return false;
                case MotionEvent.ACTION_MOVE:
                    if (keep) return true;
                    int slop = ViewConfiguration.get(window.getContext()).getScaledTouchSlop();
                    if (Math.abs(event.getRawX() - downX) > slop || Math.abs(event.getRawY() - downY) > slop) stop();
                    return false;
                case MotionEvent.ACTION_UP:
                    // Still timing means the finger never left the spot and the hold hasn't fired.
                    // A hold that ends just before it does counts too: Facebook has no menu on these
                    // rows, so it took one of 0.7 seconds for a tap and opened the profile (#796).
                    boolean lifted = timing && (tapOpens()
                            || !isTap(downTime, event.getEventTime(), ViewConfiguration.getLongPressTimeout()));
                    stop();
                    boolean held = keep;
                    keep = false;
                    return held || (lifted && opened());
                case MotionEvent.ACTION_CANCEL:
                    stop();
                    boolean kept = keep;
                    keep = false;
                    return kept;
                default:
                    stop();
                    return keep;
            }
        }

        private void stop() {
            timing = false;
            main.removeCallbacks(fire);
        }

        private void fire() {
            if (!timing) return;
            timing = false;
            try {
                if (open()) keep = true;
            } catch (Throwable failure) {
                HookStatus.threw(FAMILY, LIST_HOOK, failure);
            }
        }

        /**
         * The finger lifted, from a hold or from a tap with Open the picture with a tap on: true when
         * it was on a picture, which then opens big while the row hears a cancel instead of the lift,
         * so it opens no profile. On the name or anywhere else on the row, it's left to Facebook whole.
         */
        private boolean opened() {
            try {
                return open();
            } catch (Throwable failure) {
                HookStatus.threw(FAMILY, LIST_HOOK, failure);
                return false;
            }
        }

        /**
         * Shows the picture under the finger's first spot big, after cancelling the press for
         * Facebook, when the list is still on screen with its window in front. False when there's
         * no picture there.
         */
        private boolean open() {
            View decor = window.peekDecorView();
            if (!on() || decor == null || !decor.isAttachedToWindow() || !decor.hasWindowFocus()) return false;
            int x = (int) downX;
            int y = (int) downY;
            View list = listAt(window, x, y);
            if (list == null) return false;
            Picture picture = pictureAt(list, x, y);
            if (picture == null) return false;
            MotionEvent cancel = MotionEvent.obtain(downTime, SystemClock.uptimeMillis(),
                    MotionEvent.ACTION_CANCEL, downX, downY, 0);
            try {
                inner.dispatchTouchEvent(cancel);
            } finally {
                cancel.recycle();
            }
            new Viewer(decor, ReactorSlides.around(list, x, y)).open(picture);
            HookStatus.counted(FAMILY, SHOWN);
            return true;
        }
    }

    /** Whether a plain tap on a picture opens it too, with the hold's switch and its own on. */
    static boolean tapOpens() {
        return on() && Settings.TAP_REACTOR_PICTURE.get();
    }

    /**
     * Whether a finger that went down at [downTime] and lifted at [upTime], without moving, was a
     * tap: it lifted before [longPress], when Facebook's own long press would have begun.
     */
    static boolean isTap(long downTime, long upTime, long longPress) {
        long held = upTime - downTime;
        return held >= 0 && held < longPress;
    }

    /** The reaction list on screen in [window] that holds the screen point ([x], [y]), or null. */
    @Nullable
    static View listAt(Window window, int x, int y) {
        View decor = window.peekDecorView();
        if (decor == null) return null;
        List<View> lists;
        synchronized (LISTS) {
            lists = new ArrayList<>(LISTS.keySet());
        }
        for (View list : lists) {
            if (list != null && list.isAttachedToWindow() && list.isShown() && list.getRootView() == decor
                    && screenRect(list).contains(x, y)) {
                return list;
            }
        }
        return null;
    }

    // --- finding the picture ---------------------------------------------------------------------

    /** A held picture: the address Facebook loaded it from, and the copy it decoded, either may be missing. */
    static final class Picture {
        @Nullable String url;
        @Nullable Bitmap bitmap;

        boolean empty() {
            return url == null && bitmap == null;
        }
    }

    /** The profile picture under ([x], [y]) in [list], as {@link #lookAt} finds it, or null when it has neither. */
    @Nullable
    static Picture pictureAt(View list, int x, int y) {
        Picture picture = lookAt(list, x, y);
        return picture == null || picture.empty() ? null : picture;
    }

    /**
     * The profile picture under ([x], [y]) in [list]: the shallowest square drawable, between 24 and
     * 160 dp, whose bounds in the view drawing it hold the point, with the picture's address or its
     * decoded copy behind it, or neither while the row is still loading it. Null on a name, a button
     * or anything else.
     */
    @Nullable
    static Picture lookAt(View list, int x, int y) {
        Picture loading = null;
        List<View> stack = new ArrayList<>();
        collectAt(list, x, y, stack);
        Collections.reverse(stack);
        float density = list.getResources().getDisplayMetrics().density;
        int min = Math.round(24 * density);
        int max = Math.round(160 * density);
        int[] left = {BUDGET};
        int tried = 0;
        for (View view : stack) {
            if (++tried > 5 || left[0] <= 0) break;
            int[] at = new int[2];
            view.getLocationOnScreen(at);
            Drawable drawable = squareAt(view, x - at[0], y - at[1], min, max, left);
            if (drawable == null) continue;
            Picture picture = pictureOf(drawable, left);
            if (!picture.empty()) return picture;
            loading = picture;
        }
        return loading;
    }

    /** Every visible view holding a screen point, the last drawn last. */
    static void collectAt(View view, int x, int y, List<View> out) {
        if (view.getVisibility() != View.VISIBLE || view.getAlpha() <= 0f || !screenRect(view).contains(x, y)) return;
        out.add(view);
        if (view instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) view;
            for (int i = 0; i < group.getChildCount(); i++) collectAt(group.getChildAt(i), x, y, out);
        }
    }

    private static Rect screenRect(View view) {
        int[] at = new int[2];
        view.getLocationOnScreen(at);
        return new Rect(at[0], at[1], at[0] + view.getWidth(), at[1] + view.getHeight());
    }

    /** The shallowest drawable behind [view] that holds its point ([x], [y]) and is a square of [min] to [max]. */
    @Nullable
    static Drawable squareAt(View view, int x, int y, int min, int max, int[] left) {
        Drawable[] found = {null};
        walk(view, left, (object, depth) -> {
            if (found[0] != null || !(object instanceof Drawable)) return;
            Rect bounds = ((Drawable) object).getBounds();
            if (isSquareAt(bounds.left, bounds.top, bounds.right, bounds.bottom, x, y, min, max)) found[0] = (Drawable) object;
        });
        return found[0];
    }

    /** Whether the box from ([left], [top]) to ([right], [bottom]) holds ([x], [y]) and is a square of [min] to [max]. */
    static boolean isSquareAt(int left, int top, int right, int bottom, int x, int y, int min, int max) {
        int width = right - left;
        int height = bottom - top;
        if (width < min || height < min || width > max || height > max) return false;
        if (Math.abs(width - height) * 5 > Math.max(width, height)) return false;
        return x >= left && x < right && y >= top && y < bottom;
    }

    /** The address and the biggest decoded copy behind [drawable], either or both missing where it doesn't hold them. */
    private static Picture pictureOf(Drawable drawable, int[] left) {
        Picture picture = new Picture();
        List<String> addresses = new ArrayList<>();
        walk(drawable, left, (object, depth) -> {
            if (object instanceof CharSequence || object instanceof Uri) {
                String text = object.toString();
                if (isAvatarUrl(text) && !addresses.contains(text)) addresses.add(text);
            } else if (object instanceof Bitmap) {
                Bitmap bitmap = (Bitmap) object;
                if (!bitmap.isRecycled() && bitmap.getWidth() >= 32 && bitmap.getHeight() >= 32
                        && (picture.bitmap == null || pixels(bitmap) > pixels(picture.bitmap))) {
                    picture.bitmap = bitmap;
                }
            }
        });
        picture.url = biggest(addresses);
        return picture;
    }

    /**
     * The address of the picture drawn: the first of [addresses], nearest the drawable, or a bigger
     * size of that same picture where there's one among the rest, never another picture's. Facebook
     * draws a row that wasn't on the list's first screen from a copy cut down to its own size, and
     * the address the list asked for is a step further in.
     */
    @Nullable
    static String biggest(List<String> addresses) {
        String best = null;
        for (String each : addresses) {
            if (best == null || (fileOf(each).equals(fileOf(best)) && sizeOf(each) > sizeOf(best))) best = each;
        }
        return best;
    }

    /** The picture's own file in [url], the same for each of its sizes. */
    private static String fileOf(String url) {
        int end = url.indexOf('?');
        String path = end < 0 ? url : url.substring(0, end);
        return path.substring(path.lastIndexOf('/') + 1);
    }

    /** How big [url] asks for its picture, 0 where it doesn't say. */
    static int sizeOf(@Nullable String url) {
        if (url == null) return 0;
        Matcher size = DRAWN_SIZE.matcher(url);
        if (size.find() || (size = SIGNED_SIZE.matcher(url)).find()) return Integer.parseInt(size.group(1));
        return 0;
    }

    /** Whether [url] can bring a better copy than [shown], which is small. Some pictures come no bigger than that. */
    static boolean worthFetching(Bitmap shown, String url) {
        int across = Math.max(shown.getWidth(), shown.getHeight());
        int asked = sizeOf(url);
        return across < GOOD_ENOUGH && (asked == 0 || asked > across);
    }

    private static String sizeText(@Nullable Bitmap bitmap) {
        return bitmap == null ? "none" : bitmap.getWidth() + "x" + bitmap.getHeight();
    }

    private static long pixels(Bitmap bitmap) {
        return (long) bitmap.getWidth() * bitmap.getHeight();
    }

    /** A signed profile picture address on Meta's media servers. */
    static boolean isAvatarUrl(@Nullable String text) {
        if (text == null || text.length() >= 4096 || !text.startsWith("https://") || text.indexOf(' ') >= 0
                || !text.contains("/v/") || !text.contains("oh=") || !AVATAR.matcher(text).find()
                || !IMAGE_FILE.matcher(text).find()) {
            return false;
        }
        String host = Uri.parse(text).getHost();
        return host != null && (host.equals("fbcdn.net") || host.endsWith(".fbcdn.net"));
    }

    private interface Visitor {
        void visit(Object object, int depth);
    }

    private static final Map<Class<?>, Field[]> FIELDS = Collections.synchronizedMap(new WeakHashMap<>());

    private static Field[] fields(Class<?> type) {
        Field[] cached = FIELDS.get(type);
        if (cached != null) return cached;
        List<Field> out = new ArrayList<>();
        for (Class<?> at = type; at != null && at != Object.class; at = at.getSuperclass()) {
            Field[] declared;
            try {
                declared = at.getDeclaredFields();
            } catch (Throwable unreadable) {
                continue;
            }
            for (Field field : declared) {
                try {
                    if (field.getType().isPrimitive() || Modifier.isStatic(field.getModifiers())) continue;
                    field.setAccessible(true);
                    out.add(field);
                } catch (Throwable ignored) {
                    // A field the runtime won't open leads nowhere the walk needs.
                }
            }
        }
        Field[] found = out.toArray(new Field[0]);
        FIELDS.put(type, found);
        return found;
    }

    /** What only leads away from the picture: other views and the app's plumbing. */
    private static boolean leaf(Object object, Object root) {
        if (object == root) return false;
        return object instanceof View || object instanceof Context || object instanceof Class || object instanceof Thread
                || object instanceof ClassLoader || object instanceof Number || object instanceof Boolean
                || object instanceof Bitmap || object instanceof Uri || object instanceof Enum || object instanceof CharSequence
                || object instanceof android.view.ViewParent || object instanceof android.view.ViewTreeObserver
                || object instanceof Handler || object instanceof Looper || object instanceof android.content.res.Resources;
    }

    /** Breadth first through the objects under [root], each visited once, while [left] lasts. */
    private static void walk(Object root, int[] left, Visitor visitor) {
        IdentityHashMap<Object, Boolean> seen = new IdentityHashMap<>();
        ArrayDeque<Object> queue = new ArrayDeque<>();
        ArrayDeque<Integer> depths = new ArrayDeque<>();
        queue.add(root);
        depths.add(0);
        seen.put(root, Boolean.TRUE);
        while (!queue.isEmpty() && left[0] > 0) {
            left[0]--;
            Object object = queue.poll();
            int depth = depths.poll();
            visitor.visit(object, depth);
            if (depth >= MAX_DEPTH || leaf(object, root)) continue;
            Class<?> type = object.getClass();
            if (type.isArray()) {
                if (type.getComponentType().isPrimitive()) continue;
                Object[] items = (Object[]) object;
                for (int i = 0; i < items.length && i < 200; i++) {
                    Object next = items[i];
                    if (next != null && seen.put(next, Boolean.TRUE) == null) {
                        queue.add(next);
                        depths.add(depth + 1);
                    }
                }
                continue;
            }
            for (Field field : fields(type)) {
                try {
                    Object next = field.get(object);
                    if (next != null && seen.put(next, Boolean.TRUE) == null) {
                        queue.add(next);
                        depths.add(depth + 1);
                    }
                } catch (Throwable ignored) {
                    // An unreadable field is skipped like a leaf.
                }
            }
        }
    }

    // --- the big picture -------------------------------------------------------------------------

    /** Numbers each fetched copy's file, so two on their way at once don't share one. */
    private static final AtomicInteger FETCHES = new AtomicInteger();

    /**
     * One picture big over a dark screen above the list's window, with Previous and Next at the top
     * while the list has anyone that way. A tap anywhere else or Back closes it.
     */
    private static final class Viewer implements ReactorSlides.Found {
        private final View decor;
        private final Context context;
        @Nullable private final ReactorSlides slides;
        private final Dialog dialog;
        private final ImageView image;
        private final ProgressBar spinner;
        private final Button previous;
        private final Button next;
        private final int side;
        /** Goes up with each picture placed, so one fetched for the last person isn't put over the next. */
        private int turn;
        /** Whose picture is up, and the best copy of it so far. */
        private Picture showing = new Picture();
        @Nullable private Bitmap best;
        /** Which way the step under way goes. */
        private boolean down;

        Viewer(View decor, @Nullable ReactorSlides slides) {
            this.decor = decor;
            this.slides = slides;
            context = decor.getContext();
            float density = context.getResources().getDisplayMetrics().density;
            dialog = new Dialog(context);
            side = Math.round(Math.min(decor.getWidth(), decor.getHeight()) * 0.86f);
            FrameLayout frame = new FrameLayout(context);
            frame.setBackgroundColor(0xE6000000);
            image = new ImageView(context);
            image.setScaleType(ImageView.ScaleType.FIT_CENTER);
            float radius = 16 * density;
            image.setOutlineProvider(new ViewOutlineProvider() {
                @Override
                public void getOutline(View view, Outline outline) {
                    outline.setRoundRect(0, 0, view.getWidth(), view.getHeight(), radius);
                }
            });
            image.setClipToOutline(true);
            frame.addView(image, new FrameLayout.LayoutParams(side, side, Gravity.CENTER));
            spinner = new ProgressBar(context);
            spinner.setIndeterminate(true);
            frame.addView(spinner, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER));
            FrameLayout bar = new FrameLayout(context);
            previous = button(L10n.t("Previous"), density, false);
            next = button(L10n.t("Next"), density, true);
            bar.addView(previous, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.TOP | Gravity.START));
            bar.addView(next, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.TOP | Gravity.END));
            int edge = Math.round(12 * density);
            bar.setPadding(edge, edge, edge, edge);
            // The dialog runs under the status bar and any cutout, and its buttons don't.
            bar.setOnApplyWindowInsetsListener((view, insets) -> {
                view.setPadding(edge + insets.getSystemWindowInsetLeft(), edge + insets.getSystemWindowInsetTop(),
                        edge + insets.getSystemWindowInsetRight(), edge);
                return insets;
            });
            frame.addView(bar, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.TOP));
            boolean anyone = slides != null && (slides.more(false) || slides.more(true));
            bar.setVisibility(anyone ? View.VISIBLE : View.GONE);
            frame.setOnClickListener(v -> dialog.dismiss());
            dialog.setContentView(frame);
            dialog.setCanceledOnTouchOutside(true);
            if (slides != null) dialog.setOnDismissListener(closed -> slides.stop());
            Window window = dialog.getWindow();
            if (window != null) {
                window.setBackgroundDrawable(new ColorDrawable(0));
                window.setLayout(WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.MATCH_PARENT);
                window.setWindowAnimations(android.R.style.Animation_Dialog);
            }
        }

        private Button button(String label, float density, boolean goesDown) {
            Button button = new Button(context);
            button.setText(label);
            button.setAllCaps(false);
            button.setTextColor(Color.WHITE);
            button.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16);
            button.setMinHeight(Math.round(48 * density));
            button.setPadding(Math.round(20 * density), 0, Math.round(20 * density), 0);
            button.setStateListAnimator(null);
            GradientDrawable pill = new GradientDrawable();
            pill.setColor(0x33FFFFFF);
            pill.setCornerRadius(24 * density);
            button.setBackground(new RippleDrawable(ColorStateList.valueOf(0x55FFFFFF), pill, null));
            button.setOnClickListener(v -> {
                down = goesDown;
                slides.step(goesDown, this);
            });
            return button;
        }

        void open(Picture picture) {
            place(picture);
            able(previous, slides != null && slides.more(false));
            able(next, slides != null && slides.more(true));
            decor.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS);
            dialog.show();
        }

        private static void able(Button button, boolean able) {
            button.setEnabled(able);
            button.setAlpha(able ? 1f : 0.35f);
        }

        private void place(Picture picture) {
            int mine = ++turn;
            // Fresco may recycle its copy once the row scrolls away, so the dialog keeps its own.
            Bitmap shown = picture.bitmap == null || picture.bitmap.isRecycled() ? null
                    : picture.bitmap.copy(Bitmap.Config.ARGB_8888, false);
            showing = picture;
            best = shown;
            image.setImageBitmap(shown);
            boolean refetch = picture.url != null && (shown == null || worthFetching(shown, picture.url));
            spinner.setVisibility(refetch && shown == null ? View.VISIBLE : View.GONE);
            // Sizes only: an address says whose picture it is.
            Logger.printDebug(() -> "Reaction list pictures: the row's copy is " + sizeText(shown) + ", its address "
                    + (picture.url == null ? "wasn't found" : "asks for " + sizeOf(picture.url)));
            if (!refetch) return;
            fetch(context.getApplicationContext(), picture.url, side, fetched -> {
                if (mine != turn) return;
                spinner.setVisibility(View.GONE);
                Logger.printDebug(() -> "Reaction list pictures: the copy fetched is " + sizeText(fetched));
                if (fetched == null) return;
                best = fetched;
                image.setImageBitmap(fetched);
            });
        }

        @Override
        public void waiting() {
            turn++;
            image.setImageBitmap(null);
            spinner.setVisibility(View.VISIBLE);
        }

        @Override
        public void person(@Nullable Picture picture) {
            place(picture == null ? new Picture() : picture);
            able(previous, slides.more(false));
            able(next, slides.more(true));
            HookStatus.counted(FAMILY, STEPPED);
        }

        @Override
        public void nobody() {
            // The one shown before comes back.
            if (best == null) {
                place(showing);
            } else {
                image.setImageBitmap(best);
                spinner.setVisibility(View.GONE);
            }
            able(down ? next : previous, false);
        }
    }

    /** Fetches [url] on a thread of its own and hands the picture, or null, to [done] on the main thread. */
    private static void fetch(Context application, String url, int side, Consumer<Bitmap> done) {
        String name = "picture-" + FETCHES.incrementAndGet();
        new Thread(() -> {
            Bitmap fetched = null;
            File folder = new File(application.getCacheDir(), "hushfacebook-reactor-picture");
            File file = new File(folder, name);
            try {
                if ((folder.mkdirs() || folder.isDirectory()) && MediaUrlPolicy.shapeRefusal(url) == null) {
                    Downloader.Result result = Downloader.fetch(url, Downloader.Kind.IMAGE, file,
                            MediaDownload.policyFor(application), 8L * 1024L * 1024L, Downloader.SILENT);
                    if (result.ok()) fetched = decode(file, side);
                    else Logger.printDebug(() -> "Reaction list pictures: the bigger copy wasn't fetched: " + result.reason);
                }
            } catch (Throwable failure) {
                Logger.printDebug(() -> "Reaction list pictures: the bigger copy wasn't fetched: " + failure);
            } finally {
                //noinspection ResultOfMethodCallIgnored
                file.delete();
            }
            Bitmap result = fetched;
            Utils.runOnMainThread(() -> done.accept(result));
        }, "Hushfacebook reaction picture").start();
    }

    /** [file] decoded at no more than twice [side] across, or null when it isn't a picture. */
    @Nullable
    private static Bitmap decode(File file, int side) {
        BitmapFactory.Options bounds = new BitmapFactory.Options();
        bounds.inJustDecodeBounds = true;
        BitmapFactory.decodeFile(file.getPath(), bounds);
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null;
        BitmapFactory.Options options = new BitmapFactory.Options();
        options.inSampleSize = 1;
        while (Math.max(bounds.outWidth, bounds.outHeight) / (options.inSampleSize * 2) >= side * 2) options.inSampleSize *= 2;
        return BitmapFactory.decodeFile(file.getPath(), options);
    }
}
