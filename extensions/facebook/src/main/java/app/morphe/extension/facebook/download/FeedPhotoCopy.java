/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.extension.facebook.download;

import android.app.Activity;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Rect;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.HapticFeedbackConstants;
import android.view.MotionEvent;
import android.view.SurfaceView;
import android.view.TextureView;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.ViewGroup;
import android.view.Window;
import android.widget.FrameLayout;
import android.widget.PopupWindow;
import android.widget.TextView;

import androidx.annotation.Nullable;

import java.io.File;
import java.io.FileOutputStream;
import java.io.OutputStream;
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
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import app.morphe.extension.facebook.reels.PostLongPress;
import app.morphe.extension.facebook.settings.FamilyNames;
import app.morphe.extension.facebook.settings.Settings;
import app.morphe.extension.shared.L10n;
import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.diagnostics.DiagnosticCategory;
import app.morphe.extension.shared.diagnostics.HookStatus;

/**
 * Long press to copy feed photos, Download any photo's fifth switch: a finger held still on a photo
 * in the feed, where Facebook does nothing with a long press, opens a small Copy photo menu, and a
 * tap on it puts the photo on the clipboard as an image to paste into a chat or another app.
 *
 * <p>Facebook draws the feed with Litho, which routes touches through its own gesture system, so a
 * view's long-click listener never hears the press. Each screen's {@link Window.Callback} is wrapped
 * instead (as {@code BurnInGuard} does), which sees every touch before Facebook does and passes it
 * on. Once the finger has been held still past the long-press time, and later than that so a menu
 * Facebook opens itself has already taken the window, the photo under the finger is looked up. The
 * rest of the press is then kept from Facebook, so lifting the finger doesn't also open the post.
 *
 * <p>The photo's signed address on Meta's media servers sits in the objects behind its view (Litho's
 * mount data and Fresco's image request), so a bounded walk of the object graph from the view finds
 * it without any name Redex renames. The walk stops at other views, contexts and handlers, and stays
 * shallow, since deeper it reaches Fresco's shared cache and other posts' photos. Of the addresses it
 * finds, the shallowest is the view's own photo, and the biggest size of that photo is taken. A
 * photo with no address in reach is copied from the picture Facebook already decoded for the screen.
 * A press on a playing video, a reel or anything smaller than a photo copies nothing, and so does
 * one on a post's text, which Facebook's own long press copies, or one that Hold a feed photo to
 * react or Long press opens comments already took ({@link PostLongPress#tookPress}).
 *
 * <p>The copy is fetched the way Search photo fetches ({@link PhotoSearch#fetch}) and served from
 * the same unexported provider ({@link PhotoSearchFiles}): the clipboard grants a read to the app
 * the photo is pasted into, and to no other. With either switch off or Hushfacebook paused every
 * touch goes straight through.
 */
public final class FeedPhotoCopy {
    private static final String FAMILY = FamilyNames.PHOTO_DOWNLOAD;

    /** The source every event carries in the diagnostic report. */
    static final String SOURCE = "FeedPhotoCopy";
    private static final String HOOK = "feed photo long press";
    /** Counted for each press that found a photo to offer. */
    static final String HELD = "feed photo held";

    /** How far the walk goes from the photo's view. Deeper reaches other posts' photos. */
    private static final int MAX_DEPTH = 9;
    /** The most objects one walk looks at, to keep the main thread quick. */
    private static final int BUDGET = 40_000;
    /** A decoded picture smaller than this on either side is an icon, not the photo. */
    private static final int MIN_BITMAP = 160;

    private static final Map<Window, Boolean> WRAPPED = Collections.synchronizedMap(new WeakHashMap<>());

    private FeedPhotoCopy() {
    }

    /** Both switches on, Hushfacebook running and its settings ready. */
    static boolean enabled() {
        return Utils.settingsReady() && Settings.DOWNLOAD_PHOTOS.get() && Settings.COPY_FEED_PHOTOS.get();
    }

    /** The Facebook screen last brought to the front, wrapped when the switch comes on while it shows. */
    private static WeakReference<Activity> front = new WeakReference<>(null);

    /** A Facebook screen came to the front: wraps its window's callback once, to see its touches. */
    public static void activityResumed(Activity activity) {
        front = new WeakReference<>(activity);
        watch(activity);
    }

    /**
     * Either switch changed. The settings close back onto a screen that doesn't resume, so the screen
     * in front is wrapped now, and the switch works without leaving it first.
     */
    public static void settingsChanged() {
        Utils.runOnMainThread(() -> {
            Activity activity = front.get();
            if (activity != null && !activity.isFinishing()) watch(activity);
        });
    }

    private static void watch(Activity activity) {
        try {
            if (!enabled()) return;
            Window window = activity.getWindow();
            if (window == null || WRAPPED.containsKey(window)) return;
            Window.Callback inner = window.getCallback();
            if (inner == null) return;
            window.setCallback((Window.Callback) Proxy.newProxyInstance(FeedPhotoCopy.class.getClassLoader(),
                    new Class<?>[]{Window.Callback.class}, new Press(window, inner)));
            WRAPPED.put(window, Boolean.TRUE);
            HookStatus.bound(FAMILY, HOOK);
        } catch (Throwable t) {
            HookStatus.threw(FAMILY, HOOK, t);
        }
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
        /** The finger is down and still, with no second one: a long press may come. */
        private boolean timing;
        /** Copy photo is open for this press, so the rest of it stays from Facebook. */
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
                    case "toString": return "FeedPhotoCopy(" + inner + ")";
                }
            }
            if (args != null && args.length == 1 && args[0] instanceof MotionEvent
                    && "dispatchTouchEvent".equals(method.getName())) {
                try {
                    if (touch((MotionEvent) args[0])) return true;
                } catch (Throwable t) {
                    stop();
                    HookStatus.threw(FAMILY, HOOK, t);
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
                    if (!enabled()) return false;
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
                case MotionEvent.ACTION_CANCEL:
                    stop();
                    boolean kept = keep;
                    keep = false;
                    return kept;
                default:
                    // A second finger is a pinch or a zoom, never a long press.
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
                View decor = window.getDecorView();
                // Facebook's own menu, a dialog or a call took the window mid-press.
                if (!enabled() || !decor.isAttachedToWindow() || !decor.hasWindowFocus()) return;
                // Hold a feed photo to react or Long press opens comments already took this press.
                if (PostLongPress.tookPress()) {
                    Logger.printDebug(() -> "Feed photo copy: the press opened reactions or comments, so it's left alone");
                    return;
                }
                int x = (int) downX;
                int y = (int) downY;
                long started = SystemClock.uptimeMillis();
                Photo photo = photoAt(decor, x, y);
                Logger.printDebug(() -> "Feed photo copy: " + (photo == null ? "no photo, " + passedOver
                        : photo.url != null ? "found its address" : "found only its picture on screen")
                        + ", " + (SystemClock.uptimeMillis() - started) + " ms");
                if (photo == null) return;
                HookStatus.counted(FAMILY, HELD);
                MotionEvent cancel = MotionEvent.obtain(downTime, SystemClock.uptimeMillis(),
                        MotionEvent.ACTION_CANCEL, downX, downY, 0);
                try {
                    inner.dispatchTouchEvent(cancel);
                } finally {
                    cancel.recycle();
                }
                keep = true;
                showMenu(decor, x, y, photo);
            } catch (Throwable t) {
                HookStatus.threw(FAMILY, HOOK, t);
            }
        }
    }

    // --- finding the photo -----------------------------------------------------------------------

    /** A photo under the finger: its biggest address, and the picture on screen when there's no address. */
    static final class Photo {
        @Nullable String url;
        @Nullable Bitmap bitmap;
    }

    /** Why the last {@link #photoAt} found no photo, for the debug log. */
    @Nullable static String passedOver;

    /**
     * The photo under ([x], [y]) in [decor]'s window, or null. What draws on top there has to be
     * photo-sized, so a press on Like, a caption or a mute button never counts, and nothing under
     * the finger may be a video surface. Text drawn on top is the post's text, which Facebook's own
     * long press copies. All the views tried share one {@link #BUDGET} of objects.
     */
    @Nullable
    static Photo photoAt(View decor, int x, int y) {
        passedOver = null;
        List<View> stack = new ArrayList<>();
        collectAt(decor, x, y, stack);
        Collections.reverse(stack);
        float minWidth = decor.getWidth() * 0.25f;
        float minHeight = decor.getHeight() * 0.08f;
        View top = null;
        for (View v : stack) {
            if (v instanceof TextureView || v instanceof SurfaceView) return pass("a video surface is under the finger");
            if (top == null && draws(v)) top = v;
        }
        if (top == null || top.getWidth() < minWidth || top.getHeight() < minHeight) return pass("nothing photo-sized on top");
        if (PostLongPress.drawsOwnText(top)) return pass("text on top");
        int[] left = {BUDGET};
        int tried = 0;
        for (View v : stack) {
            if (v == decor || !draws(v) || v.getWidth() < minWidth || v.getHeight() < minHeight) continue;
            // A feed photo's host is a few views deep at most.
            if (++tried > 6 || left[0] <= 0) break;
            Photo photo = photoOf(v, left);
            if (photo != null) return photo;
        }
        return pass("no photo address or picture behind " + tried + " views");
    }

    @Nullable
    private static Photo pass(String why) {
        passedOver = why;
        return null;
    }

    /** Every visible view holding a screen point, the last drawn last. */
    private static void collectAt(View v, int x, int y, List<View> out) {
        if (v.getVisibility() != View.VISIBLE || v.getAlpha() <= 0f || !screenRect(v).contains(x, y)) return;
        out.add(v);
        if (v instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) v;
            for (int i = 0; i < group.getChildCount(); i++) collectAt(group.getChildAt(i), x, y, out);
        }
    }

    private static Rect screenRect(View v) {
        int[] at = new int[2];
        v.getLocationOnScreen(at);
        return new Rect(at[0], at[1], at[0] + v.getWidth(), at[1] + v.getHeight());
    }

    /** False for a bare container, which paints nothing of its own. */
    private static boolean draws(View v) {
        return !(v instanceof ViewGroup) || !v.willNotDraw() || v.getBackground() != null;
    }

    /** The photo behind [view], or null when its objects hold none. */
    @Nullable
    static Photo photoOf(View view) {
        return photoOf(view, new int[]{BUDGET});
    }

    /** The same, looking at no more than [left] objects, and taking what it looked at off [left]. */
    @Nullable
    private static Photo photoOf(View view, int[] left) {
        List<String> urls = new ArrayList<>();
        List<Integer> depths = new ArrayList<>();
        Bitmap[] biggest = {null};
        walk(view, left, (o, depth) -> {
            String s = o instanceof CharSequence || o instanceof Uri ? o.toString() : null;
            if (s != null && isPhotoUrl(s) && !urls.contains(s)) {
                urls.add(s);
                depths.add(depth);
            } else if (o instanceof Bitmap) {
                Bitmap b = (Bitmap) o;
                if (!b.isRecycled() && b.getWidth() >= MIN_BITMAP && b.getHeight() >= MIN_BITMAP
                        && (biggest[0] == null || pixels(b) > pixels(biggest[0]))) biggest[0] = b;
            }
        });
        if (urls.isEmpty() && biggest[0] == null) return null;
        Photo photo = new Photo();
        photo.bitmap = biggest[0];
        photo.url = biggestOfShallowest(urls, depths);
        return photo;
    }

    /** Of [urls], the biggest size of the photo found nearest the view. */
    @Nullable
    static String biggestOfShallowest(List<String> urls, List<Integer> depths) {
        if (urls.isEmpty()) return null;
        int nearest = 0;
        for (int i = 1; i < urls.size(); i++) if (depths.get(i) < depths.get(nearest)) nearest = i;
        String id = mediaId(urls.get(nearest));
        String best = null;
        for (String u : urls) {
            if (mediaId(u).equals(id) && (best == null || pixels(u) > pixels(best))) best = u;
        }
        return best;
    }

    private interface Visitor {
        void visit(Object o, int depth);
    }

    private static final Map<Class<?>, Field[]> FIELDS = new ConcurrentHashMap<>();

    private static Field[] fields(Class<?> type) {
        Field[] cached = FIELDS.get(type);
        if (cached != null) return cached;
        List<Field> out = new ArrayList<>();
        for (Class<?> k = type; k != null && k != Object.class; k = k.getSuperclass()) {
            Field[] declared;
            try {
                declared = k.getDeclaredFields();
            } catch (Throwable unreadable) {
                // A class whose fields name a class the app doesn't ship has nothing the walk can read.
                continue;
            }
            for (Field f : declared) {
                try {
                    // getType() loads the field's class, which can be missing too.
                    if (f.getType().isPrimitive() || Modifier.isStatic(f.getModifiers())) continue;
                    f.setAccessible(true);
                    out.add(f);
                } catch (Throwable ignored) {
                    // A field the runtime won't open leads nowhere the walk needs.
                }
            }
        }
        Field[] found = out.toArray(new Field[0]);
        FIELDS.put(type, found);
        return found;
    }

    /** What only leads away from the view's own photo: other views and the app's plumbing. */
    private static boolean leaf(Object o, Object root) {
        if (o == root) return false;
        return o instanceof View || o instanceof Context || o instanceof Class || o instanceof Thread
                || o instanceof ClassLoader || o instanceof Number || o instanceof Boolean || o instanceof Bitmap
                || o instanceof Uri || o instanceof Enum || o instanceof CharSequence
                || o instanceof android.view.ViewParent || o instanceof android.view.ViewTreeObserver
                || o instanceof Handler || o instanceof Looper || o instanceof android.content.res.Resources;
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
            Object o = queue.poll();
            int depth = depths.poll();
            visitor.visit(o, depth);
            if (depth >= MAX_DEPTH || leaf(o, root)) continue;
            Class<?> type = o.getClass();
            if (type.isArray()) {
                if (type.getComponentType().isPrimitive()) continue;
                Object[] items = (Object[]) o;
                for (int i = 0; i < items.length && i < 500; i++) {
                    Object next = items[i];
                    if (next != null && seen.put(next, Boolean.TRUE) == null) {
                        queue.add(next);
                        depths.add(depth + 1);
                    }
                }
                continue;
            }
            for (Field f : fields(type)) {
                try {
                    Object next = f.get(o);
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

    // --- photo addresses -------------------------------------------------------------------------

    /** A profile picture's crop ({@code t39.30808-1}, {@code t1.30497-1}) is never the post's photo. */
    private static final Pattern AVATAR = Pattern.compile("/t\\d+\\.\\d+-1/");
    private static final Pattern IMAGE_FILE = Pattern.compile("\\.(jpe?g|png|webp|gif|heic|avif)(\\?|$)");
    /** The box the address scales the photo into: {@code ctp=s540x540}, {@code p240x240}, {@code q75_s1080x1080}. */
    private static final Pattern BOX = Pattern.compile("[?&]ctp=(?:[a-z0-9]*_)?[a-z]*(\\d+)x(\\d+)");
    /** The photo's own size, {@code cstp=mx613x408}. */
    private static final Pattern ORIGINAL = Pattern.compile("[?&]cstp=mx(\\d+)x(\\d+)");

    /** A signed photo address on Meta's media servers. An unsigned one is only Fresco's cache key. */
    static boolean isPhotoUrl(String s) {
        if (!(s.length() < 4096 && s.startsWith("https://") && s.contains("fbcdn.net/") && s.contains("/v/")
                && s.contains("oh=") && s.indexOf(' ') < 0 && IMAGE_FILE.matcher(s).find() && !AVATAR.matcher(s).find())) {
            return false;
        }
        // Only the host itself counts: fbcdn.net written in a path or query of another host doesn't.
        String host = Uri.parse(s).getHost();
        return host != null && (host.equals("fbcdn.net") || host.endsWith(".fbcdn.net"));
    }

    /** The file name every size of one photo shares. */
    static String mediaId(String url) {
        String path = Uri.parse(url).getLastPathSegment();
        if (path == null) return url;
        int dot = path.lastIndexOf('.');
        return dot > 0 ? path.substring(0, dot) : path;
    }

    @Nullable
    private static long[] size(Pattern pattern, String url) {
        Matcher m = pattern.matcher(url);
        return m.find() ? new long[]{Long.parseLong(m.group(1)), Long.parseLong(m.group(2))} : null;
    }

    /** The pixels [url] serves: the photo fitted into the address's box, never scaled up. */
    static long pixels(String url) {
        long[] box = size(BOX, url);
        long[] original = size(ORIGINAL, url);
        if (box == null) return original != null ? original[0] * original[1] : Long.MAX_VALUE / 2;
        if (original == null) return box[0] * box[1];
        double scale = Math.min(1.0, Math.min((double) box[0] / original[0], (double) box[1] / original[1]));
        return Math.round(original[0] * scale) * Math.round(original[1] * scale);
    }

    private static long pixels(Bitmap b) {
        return (long) b.getWidth() * b.getHeight();
    }

    // --- the menu and the copy -------------------------------------------------------------------

    private static void showMenu(View decor, int x, int y, Photo photo) {
        Context context = decor.getContext();
        boolean dark = Utils.isDarkModeEnabled();
        TextView item = new TextView(context);
        item.setText(L10n.t(context, "Copy photo"));
        item.setTextColor(dark ? 0xFFE4E6EB : 0xFF050505);
        item.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f);
        item.setGravity(Gravity.CENTER_VERTICAL);
        item.setMinHeight(dp(context, 52));
        item.setPadding(dp(context, 22), 0, dp(context, 22), 0);
        GradientDrawable background = new GradientDrawable();
        background.setColor(dark ? 0xFF3A3B3C : 0xFFFFFFFF);
        background.setCornerRadius(dp(context, 16));
        item.setBackground(background);
        item.setElevation(dp(context, 8));
        FrameLayout frame = new FrameLayout(context);
        int pad = dp(context, 10);
        frame.setPadding(pad, pad, pad, pad);
        frame.addView(item);
        frame.measure(View.MeasureSpec.UNSPECIFIED, View.MeasureSpec.UNSPECIFIED);
        int width = frame.getMeasuredWidth();
        int height = frame.getMeasuredHeight();
        PopupWindow menu = new PopupWindow(frame, width, height, true);
        menu.setBackgroundDrawable(new ColorDrawable(0));
        menu.setOutsideTouchable(true);
        menu.setAnimationStyle(android.R.style.Animation_Dialog);
        // The picture belongs to Fresco, which may recycle it once it scrolls away.
        Bitmap snapshot = photo.bitmap == null || photo.bitmap.isRecycled() ? null
                : photo.bitmap.copy(Bitmap.Config.ARGB_8888, false);
        item.setOnClickListener(v -> {
            menu.dismiss();
            copy(context.getApplicationContext(), photo.url, snapshot);
        });
        int left = Math.max(0, Math.min(x - width / 2, decor.getWidth() - width));
        int top = y - height - dp(context, 40);
        if (top < dp(context, 48)) top = y + dp(context, 40);
        decor.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS);
        menu.showAtLocation(decor, Gravity.NO_GRAVITY, left, top);
    }

    /** Fetches the photo on a thread of its own and puts it on the clipboard, or says why it couldn't. */
    static void copy(Context application, @Nullable String url, @Nullable Bitmap onScreen) {
        new Thread(() -> {
            PhotoSearch.Fetched photo = null;
            if (url != null && MediaUrlPolicy.shapeRefusal(url) == null) photo = PhotoSearch.fetch(application, url);
            if (photo == null && onScreen != null) photo = writeJpeg(application, onScreen);
            PhotoSearch.Fetched copied = photo;
            Utils.runOnMainThread(() -> {
                if (copied == null) {
                    Feedback.show(application, L10n.t(application, "Couldn't get this photo. Try again in a moment."), true);
                    return;
                }
                try {
                    ClipboardManager clipboard = (ClipboardManager) application.getSystemService(Context.CLIPBOARD_SERVICE);
                    clipboard.setPrimaryClip(ClipData.newUri(application.getContentResolver(),
                            L10n.t(application, "Copy photo"), PhotoSearch.uri(application, copied.number)));
                    Logger.diagnosticInfo(DiagnosticCategory.DOWNLOADS, SOURCE, () -> "copied a photo, " + copied.mime);
                    // Android 13 and newer show their own note when something is copied.
                    if (Build.VERSION.SDK_INT < 33) Feedback.show(application, L10n.t(application, "Copied"), false);
                } catch (Throwable t) {
                    Logger.diagnosticError(DiagnosticCategory.DOWNLOADS, SOURCE, () -> "the clipboard took no photo", t);
                    Feedback.show(application, L10n.t(application, "Couldn't get this photo. Try again in a moment."), true);
                }
            });
        }, "Hushfacebook photo copy").start();
    }

    /** The picture on screen as a JPEG in Search photo's folder, for a photo with no address in reach. */
    @Nullable
    private static PhotoSearch.Fetched writeJpeg(Context application, Bitmap bitmap) {
        try {
            File folder = PhotoSearch.folder(application);
            if (folder == null) return null;
            // As a fetch does, the photos earlier copies and searches left go first.
            PhotoSearch.clear(folder);
            long number = PhotoSearch.NEXT.incrementAndGet();
            File file = PhotoSearch.file(application, number);
            if (file == null) return null;
            try (OutputStream out = new FileOutputStream(file)) {
                if (!bitmap.compress(Bitmap.CompressFormat.JPEG, 95, out)) return null;
            }
            return new PhotoSearch.Fetched(number, "image/jpeg");
        } catch (Throwable t) {
            Logger.diagnosticError(DiagnosticCategory.DOWNLOADS, SOURCE, () -> "the photo on screen wasn't written", t);
            return null;
        }
    }

    private static int dp(Context context, int value) {
        return Math.round(value * context.getResources().getDisplayMetrics().density);
    }
}
