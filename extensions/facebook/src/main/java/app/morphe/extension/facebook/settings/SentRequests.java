/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.extension.facebook.settings;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.content.DialogInterface;
import android.content.SharedPreferences;
import android.graphics.Rect;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewTreeObserver;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.ListView;
import android.widget.TextView;
import android.widget.Toast;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.TimeZone;

import app.morphe.extension.facebook.profile.BulkDelete;
import app.morphe.extension.shared.L10n;
import app.morphe.extension.shared.Utils;

/** #746. One foreground Sent Requests page. Only Facebook's own visible cancel controls are used. */
final class SentRequests implements ViewTreeObserver.OnGlobalLayoutListener, ViewTreeObserver.OnWindowFocusChangeListener {
    private static SentRequests current;

    static boolean enabled() {
        return Utils.settingsReady() && Settings.CANCEL_SENT_REQUESTS.get();
    }

    static void resumed(Activity activity) {
        if (current != null) current.detach();
        if (!activity.getClass().getName().equals("com.facebook.katana.immersiveactivity.ImmersiveActivity")
                || !enabled()) return;
        ViewGroup root = activity.findViewById(android.R.id.content);
        if (root == null) return;
        current = new SentRequests(activity, root);
        root.getViewTreeObserver().addOnGlobalLayoutListener(current);
        root.getViewTreeObserver().addOnWindowFocusChangeListener(current);
        current.onGlobalLayout();
    }

    static void paused(Activity activity) {
        if (current != null && current.activity == activity) current.detach();
    }

    private final Activity activity;
    private final ViewGroup root;
    private final Handler timer = new Handler(Looper.getMainLooper());
    private final Runnable next = this::step;
    private final ArrayDeque<Request> selected = new ArrayDeque<>();
    private final BulkDelete.DayTally tally;
    private Button control;
    private AlertDialog review;
    private String reviewedRoute;

    private SentRequests(Activity activity, ViewGroup root) {
        this.activity = activity;
        this.root = root;
        SharedPreferences prefs = activity.getSharedPreferences("hushfacebook_sent_requests", Context.MODE_PRIVATE);
        tally = new BulkDelete.DayTally(new BulkDelete.DayTally.Store() {
            @Override public long day() { return prefs.getLong("day", 0); }
            @Override public int count() { return prefs.getInt("count", 0); }
            @Override public void save(long day, int count) {
                prefs.edit().putLong("day", day).putInt("count", count).apply();
            }
        }, TimeZone.getDefault());
    }

    private void detach() {
        current = null;
        root.getViewTreeObserver().removeOnGlobalLayoutListener(this);
        root.getViewTreeObserver().removeOnWindowFocusChangeListener(this);
        stop();
    }

    private void stop() {
        timer.removeCallbacks(next);
        selected.clear();
        reviewedRoute = null;
        if (review != null) review.dismiss();
        review = null;
        if (control != null) root.removeView(control);
        control = null;
    }

    @Override public void onWindowFocusChanged(boolean focused) {
        if (!focused && !selected.isEmpty()) stop();
    }

    @Override public void onGlobalLayout() {
        if (current != this) return;
        if (!enabled() || activity.isFinishing() || activity.isDestroyed()) {
            detach();
            return;
        }
        if (!selected.isEmpty() || review != null) return;
        if (visibleRequests(false).isEmpty()) {
            if (control != null) stop();
            return;
        }
        if (control != null) return;
        control = new Button(activity);
        control.setTag(Settings.CANCEL_SENT_REQUESTS.key);
        control.setText(L10n.t("Review sent requests"));
        control.setFilterTouchesWhenObscured(true);
        control.setOnClickListener(v -> {
            if (!selected.isEmpty()) stop();
            else if (current == this && review == null && enabled() && activity.hasWindowFocus()) showReview();
        });
        FrameLayout.LayoutParams params = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM | Gravity.END);
        int margin = Math.round(activity.getResources().getDisplayMetrics().density * 16);
        params.setMargins(margin, margin, margin, margin);
        root.addView(control, params);
    }

    private boolean atLimit() {
        if (tally.used(System.currentTimeMillis()) < BulkDelete.DEFAULT_CAP) return false;
        Toast.makeText(activity, L10n.t("Daily cancellation limit reached."), Toast.LENGTH_SHORT).show();
        return true;
    }

    private void showReview() {
        List<Request> choices = visibleRequests(true);
        if (choices.isEmpty()) {
            Toast.makeText(activity, L10n.t("The list changed. Review sent requests again."), Toast.LENGTH_SHORT).show();
            return;
        }
        if (atLimit()) return;
        reviewedRoute = activity.getIntent().getStringExtra("route_name");
        String[] names = new String[choices.size()];
        for (int i = 0; i < names.length; i++) names[i] = choices.get(i).name;
        AlertDialog dialog = new AlertDialog.Builder(activity)
                .setTitle(L10n.t("Review sent requests"))
                .setMultiChoiceItems(names, null, null)
                .setNeutralButton(L10n.t("Select all"), null)
                .setNegativeButton(L10n.t("Back"), null)
                .setPositiveButton(L10n.t("Cancel selected"), (d, which) -> {
                    if (d != review || current != this || !enabled()) return;
                    ListView list = review.getListView();
                    for (int i = 0; i < names.length; i++) {
                        if (list.isItemChecked(i)) selected.add(choices.get(i));
                    }
                    if (selected.isEmpty()) return;
                    control.setText(L10n.t("Stop"));
                    timer.postDelayed(next, BulkDelete.PACE_MS);
                }).create();
        review = dialog;
        dialog.setOnDismissListener(d -> {
            if (d == review) review = null;
        });
        dialog.show();
        dialog.getButton(DialogInterface.BUTTON_POSITIVE).setFilterTouchesWhenObscured(true);
        dialog.getButton(DialogInterface.BUTTON_NEUTRAL).setOnClickListener(v -> {
            for (int i = 0; i < names.length; i++) dialog.getListView().setItemChecked(i, true);
        });
    }

    /** A changed list means a fresh review. Never look for a replacement by name or position. */
    private void step() {
        if (current != this || selected.isEmpty() || !enabled() || !activity.hasWindowFocus()
                || activity.isFinishing() || activity.isDestroyed() || !visible(control) || atLimit()) {
            stop();
            return;
        }
        if (!java.util.Objects.equals(reviewedRoute, activity.getIntent().getStringExtra("route_name"))) {
            stop();
            return;
        }
        Request wanted = selected.peek();
        for (Request row : visibleRequests(true)) {
            if (wanted.action != row.action || wanted.label != row.label || !wanted.name.equals(row.name)
                    || !wanted.command.equals(row.command)) continue;
            selected.remove();
            // Space the starts of consecutive actions. Facebook's click handler can take
            // time, and a slow click must not shorten the interval after the next one.
            long nextAt = android.os.SystemClock.uptimeMillis() + BulkDelete.PACE_MS;
            boolean clicked = row.action.performClick();
            if (clicked) tally.add(System.currentTimeMillis());
            if (clicked && !selected.isEmpty()) timer.postAtTime(next, nextAt);
            else stop();
            return;
        }
        stop();
        Toast.makeText(activity, L10n.t("The list changed. Review sent requests again."), Toast.LENGTH_SHORT).show();
    }

    private static final class Request {
        final View action;
        final View label;
        final String name;
        final String command;

        Request(View action, View label, String name, String command) {
            this.action = action;
            this.label = label;
            this.name = name;
            this.command = command;
        }
    }

    private static boolean visible(View view) {
        if (view == null || !view.isShown() || !view.isAttachedToWindow()) return false;
        Rect rect = new Rect();
        if (!view.getGlobalVisibleRect(rect) || rect.width() < view.getWidth() || rect.height() < view.getHeight())
            return false;
        for (View node = view; node != null; node = node.getParent() instanceof View ? (View) node.getParent() : null)
            if (node.getAlpha() != 1f) return false;
        return true;
    }

    private static String text(View view) {
        CharSequence value = view instanceof TextView ? ((TextView) view).getText() : view.getContentDescription();
        return value == null ? "" : value.toString().trim();
    }

    private void labels(View view, List<View> result) {
        if (view == control || view.getVisibility() != View.VISIBLE || view.getAlpha() == 0f) return;
        if (!text(view).isEmpty()) result.add(view);
        if (view instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) view;
            for (int i = 0; i < group.getChildCount(); i++) labels(group.getChildAt(i), result);
        }
    }

    private List<Request> visibleRequests(boolean reviewing) {
        String route = activity.getIntent().getStringExtra("route_name");
        if (route != null && !route.equals("outgoing_friend_requests_list")
                && !route.equals("com.bloks.www.bloks.friending.outgoing_friend_requests_list_screen"))
            return Collections.emptyList();
        List<View> labels = new ArrayList<>();
        labels(root, labels);
        List<Request> rows = new ArrayList<>();
        Set<String> names = new HashSet<>();
        int headers = 0;
        for (View view : labels) {
            String command = text(view).toLowerCase(Locale.ROOT);
            switch (command) {
                case "sent requests":
                case "sent friend requests":
                    if (visible(view)) headers++;
                    break;
                case "incoming friend requests":
                case "friend requests":
                case "people you may know":
                case "confirm":
                case "delete":
                case "follow":
                case "message":
                case "add friend":
                    return Collections.emptyList();
                case "cancel":
                    if (route == null) return Collections.emptyList();
                    // Fall through only on Facebook's known outgoing list route.
                case "cancel friend request":
                case "cancel request":
                    if (!view.isEnabled() || !visible(view) || (reviewing && covered(view))) break;
                    Request row = request(view, command, reviewing);
                    if (row == null || !names.add(row.name.toLowerCase(Locale.ROOT))) return Collections.emptyList();
                    rows.add(row);
                    break;
            }
        }
        return headers == 1 ? rows : Collections.emptyList();
    }

    // Don't review or press a button obscured by our own floating control.
    private boolean covered(View view) {
        if (control == null || !control.isLaidOut()) return false;
        Rect bounds = new Rect();
        Rect overlay = new Rect();
        return view.getGlobalVisibleRect(bounds) && control.getGlobalVisibleRect(overlay)
                && Rect.intersects(bounds, overlay);
    }

    private Request request(View button, String command, boolean reviewing) {
        if (!button.isClickable() || !button.hasOnClickListeners()) return null;
        // The nearest group with text besides the action must give one unambiguous recipient.
        for (View parent = button; parent.getParent() instanceof ViewGroup; ) {
            parent = (ViewGroup) parent.getParent();
            if (parent == root) break;
            List<View> parts = new ArrayList<>();
            labels(parent, parts);
            if (parts.size() == 1) continue;
            if (parts.size() != 2) return null;
            View label = parts.get(0) == button ? parts.get(1) : parts.get(0);
            String name = text(label);
            if (!visible(label) || (reviewing && covered(label)) || name.equalsIgnoreCase("Sent requests") || name.equalsIgnoreCase("Sent friend requests")
                    || name.toLowerCase(Locale.ROOT).startsWith("cancel")) return null;
            return new Request(button, label, name, command);
        }
        return null;
    }
}
