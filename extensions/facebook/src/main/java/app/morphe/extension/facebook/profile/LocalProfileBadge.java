/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.extension.facebook.profile;

import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.ColorFilter;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.graphics.drawable.Drawable;
import android.text.Spanned;
import android.text.style.ReplacementSpan;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewTreeObserver;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import java.lang.ref.WeakReference;

import app.morphe.extension.facebook.settings.FamilyNames;
import app.morphe.extension.facebook.settings.Settings;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.diagnostics.HookStatus;

/**
 * A blue check in the unused space beside your own profile name (#280). The overlay belongs to
 * the name's wrapper, so it scrolls and clips with the name. It has no hit target, and neither
 * the Bloks tree nor the text or accessibility labels change.
 */
public final class LocalProfileBadge extends Drawable implements View.OnAttachStateChangeListener,
        ViewTreeObserver.OnPreDrawListener {
    private static final String TEXT_VIEW = "com.facebook.rendercore.text.RCTextView";
    private static final char SPACE = 0xa0;

    private final WeakReference<Object> screen;
    private final View root;
    private final Paint ink = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path tick = new Path();
    @Nullable private View holder;

    private LocalProfileBadge(Object screen, View root) {
        this.screen = new WeakReference<>(screen);
        this.root = root;
        ink.setStrokeCap(Paint.Cap.ROUND);
        ink.setStrokeJoin(Paint.Join.ROUND);
        ink.setStrokeWidth(2.2f);
        tick.moveTo(5, 10);
        tick.lineTo(8.5f, 13.5f);
        tick.lineTo(15, 6.5f);
    }

    /** ProfileFragment.onViewCreated hands over the fragment and its own root view together. */
    public static void watch(@Nullable Object screen, @Nullable View root) {
        try {
            if (screen == null || root == null || !enabled()) return;
            LocalProfileBadge badge = new LocalProfileBadge(screen, root);
            root.addOnAttachStateChangeListener(badge);
            if (root.isAttachedToWindow()) badge.onViewAttachedToWindow(root);
        } catch (Throwable failure) {
            HookStatus.threw(FamilyNames.LOCAL_PROFILE_COUNTS, "profile badge", failure);
        }
    }

    private static boolean enabled() {
        return Utils.settingsReady() && Settings.LOCAL_PROFILE_BADGE.get();
    }

    @Override public void onViewAttachedToWindow(View view) {
        view.getViewTreeObserver().addOnPreDrawListener(this);
    }

    @Override public void onViewDetachedFromWindow(View view) {
        view.getViewTreeObserver().removeOnPreDrawListener(this);
        remove();
    }

    @Override public boolean onPreDraw() {
        try {
            View name = enabled() && root.isShown() ? findHeader(root, 16) : null;
            if (name == null || !LocalProfileCounts.ownProfileOnTop(screen.get())) {
                remove();
            } else {
                place(name);
            }
        } catch (Throwable failure) {
            remove();
            root.getViewTreeObserver().removeOnPreDrawListener(this);
            HookStatus.threw(FamilyNames.LOCAL_PROFILE_COUNTS, "profile name", failure);
        }
        return true;
    }

    /**
     * The top Bloks section has a centered, square picture crossing the bottom of the cover,
     * followed by a full-width name row. Only descend through wide sections. No feed author,
     * profile note over the picture or title at the top of the window qualifies.
     */
    @Nullable
    private View findHeader(View view, int depth) throws ReflectiveOperationException {
        if (!(view instanceof ViewGroup) || depth == 0 || view.getVisibility() != View.VISIBLE
                || view.getAlpha() == 0 || view.getWidth() < root.getWidth() * 0.8f
                || view.getHeight() < root.getWidth() / 3) return null;
        ViewGroup group = (ViewGroup) view;
        int width = group.getWidth();
        int children = group.getChildCount();
        if (children >= 3) {
            View cover = group.getChildAt(0);
            if (cover.getTop() == 0 && cover.getWidth() == width && cover.getHeight() >= width / 3) {
                int below = -1;
                for (int i = 1; i < children; i++) {
                    View child = group.getChildAt(i);
                    if (child.getVisibility() != View.VISIBLE) continue;
                    if (below >= 0 && child.getWidth() == width && child.getTop() >= below
                            && child.getTop() - below < width / 10) return findName(child, 6);
                    if (child.getWidth() == child.getHeight() && child.getWidth() >= width / 4
                            && child.getWidth() < width * 0.7f && child.getTop() < cover.getBottom()
                            && child.getBottom() > cover.getBottom()
                            && Math.abs(child.getLeft() + child.getRight() - width) <= 2) {
                        below = child.getBottom();
                    }
                }
            }
        }
        for (int i = 0; i < children; i++) {
            View name = findHeader(group.getChildAt(i), depth - 1);
            if (name != null) return name;
        }
        return null;
    }

    /** The clickable name ends in one nonbreaking space. A native badge takes a second span. */
    @Nullable
    private static View findName(View view, int depth) throws ReflectiveOperationException {
        if (depth == 0 || view.getVisibility() != View.VISIBLE || view.getAlpha() == 0) return null;
        if (TEXT_VIEW.equals(view.getClass().getName())) {
            CharSequence text = (CharSequence) view.getClass().getMethod("getText").invoke(view);
            if (text == null || text.length() < 2 || text.charAt(text.length() - 1) != SPACE
                    || text.charAt(text.length() - 2) == SPACE) return null;
            if (text instanceof Spanned && ((Spanned) text).getSpans(0, text.length(), ReplacementSpan.class).length != 0) {
                return null;
            }
            return view;
        }
        if (view instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) view;
            for (int i = 0; i < group.getChildCount(); i++) {
                View name = findName(group.getChildAt(i), depth - 1);
                if (name != null) return name;
            }
        }
        return null;
    }

    private void place(View name) {
        ViewGroup parent = (ViewGroup) name.getParent();
        int size = Math.round(name.getHeight() * 0.60f);
        int x = name.getLayoutDirection() == View.LAYOUT_DIRECTION_RTL ? name.getLeft() - size : name.getRight();
        int y = name.getTop() + (name.getHeight() - size) / 2;
        if (parent.getChildCount() != 1 || size <= 0 || x < 0 || x + size > parent.getWidth()
                || Math.abs(name.getLeft() + name.getRight() - parent.getWidth()) > 2) {
            remove();
            return;
        }
        if (holder != parent) {
            remove();
            holder = parent;
            holder.getOverlay().add(this);
            HookStatus.bound(FamilyNames.LOCAL_PROFILE_COUNTS, "profile badge");
        }
        setBounds(x, y, x + size, y + size);
    }

    private void remove() {
        if (holder != null) holder.getOverlay().remove(this);
        holder = null;
    }

    @Override public void draw(@NonNull Canvas canvas) {
        Rect bounds = getBounds();
        int saved = canvas.save();
        canvas.translate(bounds.left, bounds.top);
        canvas.scale(bounds.width() / 20f, bounds.height() / 20f);
        ink.setColor(0xff0866ff);
        ink.setStyle(Paint.Style.FILL);
        canvas.drawCircle(10, 10, 10, ink);
        ink.setColor(Color.WHITE);
        ink.setStyle(Paint.Style.STROKE);
        canvas.drawPath(tick, ink);
        canvas.restoreToCount(saved);
    }

    @Override public void setAlpha(int alpha) { }
    @Override public void setColorFilter(@Nullable ColorFilter filter) { }
    @Override public int getOpacity() { return PixelFormat.TRANSLUCENT; }
}
