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
import android.graphics.drawable.Drawable;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewTreeObserver;
import android.view.accessibility.AccessibilityNodeInfo;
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

import app.morphe.extension.facebook.comments.CommentSearch;
import app.morphe.extension.facebook.profile.BulkDelete;
import app.morphe.extension.shared.L10n;
import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.ToastText;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.diagnostics.HookStatus;

/** #746. One foreground Sent Requests page. Only Facebook's own visible cancel controls are used. */
final class SentRequests implements ViewTreeObserver.OnGlobalLayoutListener, ViewTreeObserver.OnWindowFocusChangeListener {
    private static final String HOST = "com.facebook.litho.ComponentHost";
    private static final String LIST = "androidx.recyclerview.widget.RecyclerView";
    /** The most lines one visit logs about what the page held. */
    private static final int NOTES = 12;
    /** The words the report's SCREEN FORMS SEEN gives the page's two forms of row (#772). */
    static final String FORM_PLAIN = "plain rows";
    static final String FORM_DRAWN = "drawn rows";
    /** The words it gives a visit to the page that listed no requests from start to end. */
    static final String FORM_EMPTY = "none listed";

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
    private String noted = "";
    private int notes;
    /** Whether this visit's last look found the titled page holding no row and no Cancel at all. */
    private boolean empty;
    /** Whether any look on this visit found a request. */
    private boolean listed;
    /** The list rows the last look at drawn rows found shown. */
    private int shownCells;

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
        // A page still loading looks empty too, so it counts as empty only once the visit ends that way.
        if (empty && !listed) HookStatus.screenForm(FamilyNames.SCREEN_SENT_REQUESTS, FORM_EMPTY);
        current = null;
        root.getViewTreeObserver().removeOnGlobalLayoutListener(this);
        root.getViewTreeObserver().removeOnWindowFocusChangeListener(this);
        stop();
    }

    private void stop() {
        timer.removeCallbacks(next);
        for (Request request : selected) request.unwatch();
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
        ToastText.show(activity, L10n.t("Daily cancellation limit reached."), Toast.LENGTH_SHORT);
        return true;
    }

    private void showReview() {
        List<Request> choices = visibleRequests(true);
        if (choices.isEmpty()) {
            ToastText.show(activity, L10n.t("The list changed. Review sent requests again."), Toast.LENGTH_SHORT);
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
        for (Request request : choices) request.watch();
        review = dialog;
        dialog.setOnDismissListener(d -> {
            for (Request request : choices) if (!selected.contains(request)) request.unwatch();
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
        if (wanted.changed || wanted.cell == null
                && (wanted.tag != wanted.action.getTag() || wanted.labelTag != wanted.label.getTag())) {
            stop();
            return;
        }
        for (Request row : visibleRequests(true)) {
            // Facebook swaps the views inside a row as it draws it again, so a drawn row goes by its place in the list.
            boolean same = wanted.cell == null ? wanted.action == row.action && wanted.label == row.label
                    : wanted.cell == row.cell;
            if (!same || !wanted.name.equals(row.name) || !wanted.command.equals(row.command)) continue;
            selected.remove().unwatch();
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
        ToastText.show(activity, L10n.t("The list changed. Review sent requests again."), Toast.LENGTH_SHORT);
    }

    // A recycled row can even be rebound to another recipient with exactly the same name.
    private static final class Request implements TextWatcher, View.OnAttachStateChangeListener {
        final Object tag;
        final Object labelTag;
        boolean changed;

        void watch() {
            if (cell != null) {
                cell.addOnAttachStateChangeListener(this);
                return;
            }
            action.addOnAttachStateChangeListener(this);
            label.addOnAttachStateChangeListener(this);
            if (action instanceof TextView) ((TextView) action).addTextChangedListener(this);
            if (label instanceof TextView) ((TextView) label).addTextChangedListener(this);
        }

        void unwatch() {
            if (cell != null) {
                cell.removeOnAttachStateChangeListener(this);
                return;
            }
            action.removeOnAttachStateChangeListener(this);
            label.removeOnAttachStateChangeListener(this);
            if (action instanceof TextView) ((TextView) action).removeTextChangedListener(this);
            if (label instanceof TextView) ((TextView) label).removeTextChangedListener(this);
        }

        @Override public void onViewDetachedFromWindow(View v) { changed = true; }
        @Override public void onViewAttachedToWindow(View v) { }
        @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) { changed = true; }
        @Override public void onTextChanged(CharSequence s, int start, int before, int count) { }
        @Override public void afterTextChanged(Editable s) { }

        final View action;
        final View label;
        final String name;
        final String command;
        /** The list's own view for this row when Facebook draws the row itself, or null for a row of plain views. */
        final View cell;

        Request(View action, View label, String name, String command, View cell) {
            this.cell = cell;
            tag = action.getTag();
            labelTag = label.getTag();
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
        List<Request> rows = plainRequests(route, reviewing);
        shownCells = 0;
        List<Request> found = rows.isEmpty() ? drawnRequests(reviewing) : rows;
        listed |= !found.isEmpty();
        // An empty page has no form to read, which detach says once the visit ends empty.
        empty = found.isEmpty() && shownCells == 0 && titled(root) && !cancelShown();
        if (!empty) HookStatus.screenForm(FamilyNames.SCREEN_SENT_REQUESTS,
                !rows.isEmpty() ? FORM_PLAIN : !found.isEmpty() ? FORM_DRAWN : null);
        return found;
    }

    /** Whether any text on the page starts with Cancel, a row's or not. */
    private boolean cancelShown() {
        List<View> labels = new ArrayList<>();
        labels(root, labels);
        for (View label : labels) {
            if (text(label).toLowerCase(Locale.ROOT).startsWith("cancel")) return true;
        }
        return false;
    }

    /**
     * The rows as 591 shows them (#772): a list whose rows Facebook draws itself, with no TextView
     * or Button in them. A row counts when the page's title is Sent requests, the row holds one
     * Cancel button of its own and a name above or beside it. Anything else in the list is passed over.
     */
    private List<Request> drawnRequests(boolean reviewing) {
        if (!titled(root)) return Collections.emptyList();
        List<ViewGroup> lists = new ArrayList<>();
        lists(root, lists);
        List<Request> rows = new ArrayList<>();
        Set<String> names = new HashSet<>();
        Set<String> refused = new java.util.TreeSet<>();
        for (ViewGroup list : lists) {
            for (int i = 0; i < list.getChildCount(); i++) {
                View cell = list.getChildAt(i);
                if (!cell.isShown()) continue;
                shownCells++;
                List<Drawn> parts = new ArrayList<>();
                drawn(cell, parts);
                for (Drawn part : parts) {
                    // An incoming request's button: this isn't the outgoing list.
                    if (part.text.equalsIgnoreCase("Confirm")) return Collections.emptyList();
                }
                Object row = drawnRequest(cell, parts, reviewing);
                if (!(row instanceof Request)) {
                    refused.add((String) row);
                    continue;
                }
                // Two people with one name can't be told apart in the review.
                if (!names.add(((Request) row).name.toLowerCase(Locale.ROOT))) return Collections.emptyList();
                rows.add((Request) row);
            }
        }
        note((reviewing ? "review: " : "page: ") + lists.size() + " lists, " + shownCells + " rows shown, " + rows.size()
                + " sent requests" + (refused.isEmpty() ? "" : ", passed over: " + String.join("; ", refused)));
        return rows;
    }

    /** What the page held, never a name, so a report says why the button didn't show. */
    private void note(String line) {
        if (line.equals(noted) || notes >= NOTES) return;
        noted = line;
        notes++;
        Logger.printDebug(() -> "Review sent requests: " + line);
    }

    private static final class Drawn {
        final View view;
        final String text;

        Drawn(View view, String text) {
            this.view = view;
            this.text = text;
        }
    }

    /** The request [cell] shows, or why it isn't one, as a String for the log. */
    private Object drawnRequest(View cell, List<Drawn> parts, boolean reviewing) {
        View action = null;
        String command = null;
        for (Drawn part : parts) {
            String text = part.text.toLowerCase(Locale.ROOT);
            if (!text.equals("cancel") && !text.startsWith("cancel request") && !text.startsWith("cancel friend request")) continue;
            View button = part.view;
            while (button != cell && !(button.isClickable() && button.hasOnClickListeners())
                    && button.getParent() instanceof View) button = (View) button.getParent();
            if (button == cell || !button.isClickable()) return "a Cancel that takes no taps";
            if (action != null && action != button) return "more than one Cancel";
            action = button;
            command = text;
        }
        if (action == null) return "no Cancel";
        Drawn label = null;
        int top = 0;
        Rect place = new Rect();
        for (Drawn part : parts) {
            if (within(part.view, action) || !part.view.getGlobalVisibleRect(place)) continue;
            // The name is the row's first line. Mutual friends and dates come under it.
            if (label != null && place.top >= top) continue;
            label = part;
            top = place.top;
        }
        if (label == null) return "no name";
        String name = label.text.split("\n", 2)[0].trim();
        if (name.isEmpty() || name.equalsIgnoreCase("Search") || name.toLowerCase(Locale.ROOT).startsWith("cancel")) return "no name";
        if (!action.isEnabled()) return "a Cancel switched off";
        if (!visible(action) || !visible(label.view)) return "a row partly off the screen";
        if (reviewing && (covered(action) || covered(label.view))) return "a row with something over it";
        return new Request(action, label.view, name, command, cell);
    }

    private static boolean within(View view, View holder) {
        for (View node = view; node != null; node = node.getParent() instanceof View ? (View) node.getParent() : null)
            if (node == holder) return true;
        return false;
    }

    /** Whether a shown title in [view] says this is the sent list. */
    private static boolean titled(View view) {
        if (view.getVisibility() != View.VISIBLE) return false;
        if (view instanceof TextView) {
            String text = text(view);
            return (text.equalsIgnoreCase("Sent requests") || text.equalsIgnoreCase("Sent friend requests")) && visible(view);
        }
        if (!(view instanceof ViewGroup)) return false;
        for (int i = 0; i < ((ViewGroup) view).getChildCount(); i++) if (titled(((ViewGroup) view).getChildAt(i))) return true;
        return false;
    }

    private static boolean named(View view, String name) {
        for (Class<?> type = view.getClass(); type != null && type != View.class; type = type.getSuperclass())
            if (type.getName().equals(name)) return true;
        return false;
    }

    private static void lists(View view, List<ViewGroup> result) {
        if (view.getVisibility() != View.VISIBLE || !(view instanceof ViewGroup)) return;
        ViewGroup group = (ViewGroup) view;
        if (named(view, LIST)) {
            result.add(group);
            return;
        }
        for (int i = 0; i < group.getChildCount(); i++) lists(group.getChildAt(i), result);
    }

    /** Every piece of text Facebook draws in [view], with the view that draws it. */
    private static void drawn(View view, List<Drawn> result) {
        if (view.getVisibility() != View.VISIBLE || view.getAlpha() == 0f) return;
        CharSequence own = CommentSearch.ownText(view);
        if (own == null && named(view, HOST)) own = told(view);
        if (own != null && own.toString().trim().length() > 0) result.add(new Drawn(view, own.toString().trim()));
        if (!(view instanceof ViewGroup)) return;
        for (int i = 0; i < ((ViewGroup) view).getChildCount(); i++) drawn(((ViewGroup) view).getChildAt(i), result);
    }

    /** The text a host that lists none tells accessibility, or null. Its description is left out: a whole row has one. */
    private static CharSequence told(View view) {
        AccessibilityNodeInfo info = null;
        try {
            info = view.createAccessibilityNodeInfo();
            return info == null ? null : info.getText();
        } catch (RuntimeException unreadable) {
            return null;
        } finally {
            if (info != null && Build.VERSION.SDK_INT < 33) info.recycle();
        }
    }

    private List<Request> plainRequests(String route, boolean reviewing) {
        List<View> labels = new ArrayList<>();
        labels(root, labels);
        List<Request> rows = new ArrayList<>();
        Set<String> names = new HashSet<>();
        int headers = 0;
        View header = null;
        for (View view : labels) {
            String command = text(view).toLowerCase(Locale.ROOT);
            switch (command) {
                case "sent requests":
                case "sent friend requests":
                    if (visible(view)) { headers++; header = view; }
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
        if (headers != 1) return Collections.emptyList();
        // A lone "Cancel" can dismiss an inline dialog or search. Require a repeated
        // list of matching request rows directly under the outgoing page's heading at review.
        // An earlier cancellation may leave just one of those exact reviewed views enabled.
        for (Request row : rows) {
            if (!row.command.equals("cancel")) continue;
            for (Request other : rows) {
                if (!other.command.equals(row.command) || other.action.getClass() != row.action.getClass()
                        || other.label.getClass() != row.label.getClass()) return Collections.emptyList();
            }
            if ((selected.isEmpty() && rows.size() < 2) || row.action.getParent() != row.label.getParent()
                    || row.label.getParent().getParent() != header.getParent()
                    || row.name.equalsIgnoreCase("Search")) return Collections.emptyList();
        }
        return rows;
    }

    // Visible rectangles don't exclude siblings drawn over the recipient or the action.
    private boolean covered(View view) {
        Rect bounds = new Rect();
        if (!view.getGlobalVisibleRect(bounds)) return true;
        for (View child = view; child.getParent() instanceof ViewGroup; ) {
            ViewGroup parent = (ViewGroup) child.getParent();
            int index = parent.indexOfChild(child);
            for (int i = 0; i < parent.getChildCount(); i++) {
                View other = parent.getChildAt(i);
                // The review button itself sits over the last row, and its taps go straight to the row's button.
                if (other == child || other == control
                        || other.getZ() < child.getZ() || other.getZ() == child.getZ() && i < index) continue;
                if (draws(other, bounds)) return true;
            }
            child = parent;
        }
        return false;
    }

    /** Whether [view] draws over [bounds]. The empty layer Facebook keeps over this page on 591 draws nothing. */
    private static boolean draws(View view, Rect bounds) {
        Rect place = new Rect();
        if (!view.isShown() || view.getAlpha() == 0f || !view.getGlobalVisibleRect(place)
                || !Rect.intersects(bounds, place)) return false;
        Drawable back = view.getBackground();
        if (back != null && back.getAlpha() != 0) return true;
        if (!(view instanceof ViewGroup)) return view.getClass() != View.class;
        if (!view.willNotDraw()) return true;
        for (int i = 0; i < ((ViewGroup) view).getChildCount(); i++)
            if (draws(((ViewGroup) view).getChildAt(i), bounds)) return true;
        return false;
    }

    private Request request(View button, String command, boolean reviewing) {
        if (!(button instanceof TextView) || button instanceof android.widget.EditText
                || !button.isClickable() || !button.hasOnClickListeners()) return null;
        // The nearest group with text besides the action must give one unambiguous recipient.
        for (View parent = button; parent.getParent() instanceof ViewGroup; ) {
            parent = (ViewGroup) parent.getParent();
            if (parent == root) break;
            List<View> parts = new ArrayList<>();
            labels(parent, parts);
            if (parts.size() == 1) continue;
            if (parts.size() != 2) return null;
            View label = parts.get(0) == button ? parts.get(1) : parts.get(0);
            // Only text changes can be watched across review and dispatch.
            if (!(label instanceof TextView) || label instanceof android.widget.EditText) return null;
            String name = text(label);
            if (!visible(label) || (reviewing && covered(label)) || name.equalsIgnoreCase("Sent requests") || name.equalsIgnoreCase("Sent friend requests")
                    || name.toLowerCase(Locale.ROOT).startsWith("cancel")) return null;
            return new Request(button, label, name, command, null);
        }
        return null;
    }
}
