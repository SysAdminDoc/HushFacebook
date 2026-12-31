/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.extension.facebook.settings;

import android.app.Activity;
import android.app.AlertDialog;
import android.app.DatePickerDialog;
import android.content.ActivityNotFoundException;
import android.content.Context;
import android.content.DialogInterface;
import android.content.Intent;
import android.content.res.ColorStateList;
import android.preference.Preference;
import android.text.TextUtils;
import android.text.format.DateUtils;
import android.util.TypedValue;
import android.view.ContextThemeWrapper;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.BaseAdapter;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.PopupMenu;
import android.widget.TextView;

import androidx.annotation.Nullable;

import java.util.ArrayList;
import java.util.Calendar;
import java.util.EnumSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.function.BooleanSupplier;

import app.morphe.extension.facebook.profile.BulkDelete;
import app.morphe.extension.facebook.profile.BulkDelete.End;
import app.morphe.extension.facebook.profile.BulkDelete.Item;
import app.morphe.extension.facebook.profile.BulkDelete.Kind;
import app.morphe.extension.facebook.profile.BulkDelete.Progress;
import app.morphe.extension.facebook.profile.OldPostsCleanup;
import app.morphe.extension.facebook.profile.OwnArchivedStories;
import app.morphe.extension.facebook.profile.OwnPosts;
import app.morphe.extension.facebook.profile.PostAudience;
import app.morphe.extension.facebook.settings.RecentlyWatchedScreen.Host;
import app.morphe.extension.facebook.settings.SettingsRows.Row;
import app.morphe.extension.shared.L10n;
import app.morphe.extension.shared.Utils;

/**
 * Your posts to delete (#635): the posts of yours {@link OwnPosts} found on your own profile, with
 * the filters, the list you read, and the Delete button that starts a run.
 *
 * <p>Posts and Shared posts pick the kinds, From and To pick the dates, and Select all ticks every post the
 * filters show. The list is the check: Delete deletes exactly the ticked posts the filters show at
 * that moment, nothing else, 3 to 6 seconds apart ({@link BulkDelete}), and the line under the list
 * counts them off. Stop ends the run before its next delete, the day's limit ends it on its own, and
 * a toast says how it ended. No question is asked before anything is deleted: the list you just
 * read is the question. The button stays off on a build the patch couldn't fill.
 *
 * <p>Change who can see takes the same ticked posts, asks for Only me, Friends or Public, and runs
 * the same way on the same daily limit, through Facebook's own save for it ({@link PostAudience}).
 * A post that already has that audience, or whose group decides it, is left out.
 */
@SuppressWarnings("deprecation") // Framework preferences, as the rest of the screen.
public final class DeleteOwnPostsScreen {
    /** The row's key, for the settings search. No setting is behind it. */
    static final String ROW = "action_delete_own_posts";

    private DeleteOwnPostsScreen() {
    }

    static Preference row(HushfacebookPreferenceFragment page, Context context) {
        Row row = new Row(context);
        row.setKey(ROW);
        row.setTitle(L10n.t("Your posts to delete"));
        row.setSummary(L10n.t("Pick posts of yours by kind and date, read the list, then delete them or change who can see them."));
        row.setPersistent(false);
        row.setOnPreferenceClickListener(p -> {
            show(RecentlyWatchedScreen.over(page), context, OwnPosts.reviewList(), OwnPosts.canDelete());
            return true;
        });
        return row;
    }

    // ------------------------------------------------------------------ what the screen holds

    /** The posts found, the filters, and which posts are ticked. */
    static final class Picker {
        List<Item> found;
        boolean posts = true;
        boolean shares = true;
        /** Start of the From day, in seconds, or 0 for any date. */
        long fromSeconds;
        /** Start of the day after the To day, in seconds, or 0 for any date. */
        long untilSeconds;
        final Set<Item> ticked = new LinkedHashSet<>();
        boolean comments;
        boolean archive;
        /** Whether this build can change who sees a post. */
        boolean audience = OwnPosts.canChangeAudience();

        void archive() {
            comments = false;
            archive = true;
            ticked.clear();
        }

        boolean needsReview() {
            return archive || comments;
        }

        /** A post run and an individual Facebook confirmation never share a selection. */
        void comments(boolean on) {
            if (archive) return;
            comments = on;
            ticked.clear();
        }

        Picker(List<Item> found) {
            this.found = new ArrayList<>(found);
        }

        BulkDelete.Filter filter() {
            Set<Kind> kinds = EnumSet.noneOf(Kind.class);
            if (archive) return new BulkDelete.Filter(EnumSet.of(Kind.ARCHIVE), fromSeconds, untilSeconds);
            if (comments) kinds.add(Kind.COMMENT);
            if (!comments && posts) kinds.add(Kind.POST);
            if (!comments && shares) kinds.add(Kind.SHARE);
            return new BulkDelete.Filter(kinds, fromSeconds, untilSeconds);
        }

        /** What the list shows now. */
        List<Item> shown() {
            return filter().pick(found);
        }

        /** What Delete would take now: the ticked posts the list shows, in its order. */
        List<Item> reviewed() {
            List<Item> reviewed = new ArrayList<>();
            for (Item item : shown()) {
                if (ticked.contains(item)) reviewed.add(item);
            }
            return reviewed;
        }

        boolean isTicked(Item item) {
            return ticked.contains(item);
        }

        void tick(Item item, boolean on) {
            if (on) ticked.add(item);
            else ticked.remove(item);
        }

        /** Ticks every post the list shows, or unticks them all. */
        void selectAll(boolean on) {
            ticked.clear();
            if (on) ticked.addAll(shown());
        }

        boolean allShownTicked() {
            List<Item> shown = shown();
            return !shown.isEmpty() && reviewed().size() == shown.size();
        }

        /** A fresh list of found posts; ticks stay on the posts still in it. */
        void replace(List<Item> found) {
            this.found = new ArrayList<>(found);
            ticked.retainAll(new LinkedHashSet<>(found));
        }
    }

    /** The line over the filters: how many posts were found, or that this build can't delete. */
    static String foundLine(int found, boolean canDelete) {
        if (!canDelete) return L10n.t("This build can't delete posts from here.");
        return L10n.f("%1$d found. Scroll your own profile to find more.", found);
    }

    /** The line under the list: how many are ticked, or where a run is. */
    static String statusLine(@Nullable Progress progress, int selected) {
        if (progress == null) return L10n.f("%1$d selected", selected);
        return L10n.f("Deleted %1$d of %2$d, %3$d failed", progress.deleted, progress.total, progress.failed);
    }

    /** {@link #statusLine} while a run changes who sees each post. */
    static String changingLine(Progress progress) {
        return L10n.f("Changed %1$d of %2$d, %3$d failed", progress.deleted, progress.total, progress.failed);
    }

    /** {@link #endToast} for a run that changed who sees each post. */
    static String changedToast(Progress progress, End end) {
        switch (end) {
            case STOPPED:
                return L10n.f("Stopped. Posts changed: %1$d", progress.deleted);
            case CAP:
                return L10n.f("Daily limit reached. Posts changed: %1$d", progress.deleted);
            default:
                return L10n.f("Posts changed: %1$d", progress.deleted);
        }
    }

    /** The toast at a run's end, the list's or Delete old posts on a schedule's. */
    public static String endToast(Progress progress, End end) {
        switch (end) {
            case STOPPED:
                return L10n.f("Stopped. Posts deleted: %1$d", progress.deleted);
            case CAP:
                return L10n.f("Daily limit reached. Posts deleted: %1$d", progress.deleted);
            default:
                return L10n.f("Posts deleted: %1$d", progress.deleted);
        }
    }

    /** A row's first line: the post's words, or a stand-in for a post with none. */
    static String firstLine(Item item) {
        if (!item.preview.isEmpty()) return item.preview;
        return item.kind == Kind.SHARE ? L10n.t("A shared post with no words") : L10n.t("A post with no words");
    }

    // ------------------------------------------------------------------ the dialog

    /** The list over [host], built from [found]. Delete stays off unless [canDelete]. */
    @Nullable
    static AlertDialog show(Host host, Context context, List<Item> found, boolean canDelete) {
        return show(host, context, new Picker(found), canDelete);
    }

    /** The archive's More menu owns this list. A new viewer gets a fresh selection. */
    public static void openArchive(Activity viewer, List<Item> stories) {
        ScreenColors colors = ScreenColors.forScreen(viewer);
        if (colors == null) colors = ScreenColors.black();
        Picker picker = new Picker(stories);
        picker.archive();
        show(RecentlyWatchedScreen.over(viewer, colors), new ContextThemeWrapper(viewer, colors.theme()),
                picker, OwnPosts.canDelete());
    }

    @Nullable
    static AlertDialog show(Host host, Context context, Picker picker, boolean canDelete) {
        ScreenColors palette = host.palette();
        Listing listing = new Listing(context, palette, picker);
        BulkDelete.Run[] running = new BulkDelete.Run[1];
        boolean[] approved = {false};
        BooleanSupplier owner = OwnPosts.reviewOwner();
        Runnable stopRun = () -> {
            approved[0] = false;
            BulkDelete.Run run = running[0];
            if (run != null && run.running()) run.stop();
        };

        LinearLayout content = new LinearLayout(context);
        content.setOrientation(LinearLayout.VERTICAL);
        TextView foundLine = text(context, canDelete ? palette.summary : palette.error, 13);
        content.addView(foundLine, wide());

        LinearLayout mode = new LinearLayout(context);
        mode.setPaddingRelative(dp(context, 20), 0, dp(context, 20), 0);
        Button switchKind = new Button(context);
        Button archive = new Button(context);
        archive.setText(L10n.t("Story archive"));
        for (Button button : new Button[]{switchKind, archive}) {
            button.setAllCaps(false);
            mode.addView(button, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        }
        if (picker.archive) mode.setVisibility(View.GONE);
        content.addView(mode, wide());

        LinearLayout kinds = new LinearLayout(context);
        kinds.setOrientation(LinearLayout.HORIZONTAL);
        kinds.setPaddingRelative(dp(context, 20), 0, dp(context, 20), 0);
        CheckBox posts = checkBox(context, palette, L10n.t("Posts"), true);
        CheckBox shares = checkBox(context, palette, L10n.t("Shared posts"), true);
        kinds.addView(posts);
        kinds.addView(shares);
        content.addView(kinds, wide());

        LinearLayout dates = new LinearLayout(context);
        dates.setOrientation(LinearLayout.HORIZONTAL);
        dates.setGravity(Gravity.CENTER_VERTICAL);
        dates.setPaddingRelative(dp(context, 24), 0, dp(context, 20), 0);
        Button from = new Button(context);
        Button to = new Button(context);
        dates.addView(label(context, palette, L10n.t("From")));
        dates.addView(from);
        dates.addView(label(context, palette, L10n.t("To")));
        dates.addView(to);
        content.addView(dates, wide());

        CheckBox all = checkBox(context, palette, L10n.t("Select all"), false);
        all.setPaddingRelative(dp(context, 8), 0, 0, 0);
        LinearLayout allRow = new LinearLayout(context);
        allRow.setPaddingRelative(dp(context, 20), 0, dp(context, 20), 0);
        allRow.addView(all);
        content.addView(allRow, wide());

        ListView list = new ListView(context);
        list.setDivider(null);
        list.setAdapter(listing);
        content.addView(list, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
        TextView empty = text(context, palette.summary, 14);
        empty.setText(emptyMessage());
        content.addView(empty, wide());
        list.setEmptyView(empty);

        Button audience = new Button(context);
        audience.setAllCaps(false);
        LinearLayout audienceRow = new LinearLayout(context);
        audienceRow.setPaddingRelative(dp(context, 20), 0, dp(context, 20), 0);
        audienceRow.addView(audience, wide());
        content.addView(audienceRow, wide());

        TextView status = text(context, palette.title, 14);
        content.addView(status, wide());

        AlertDialog dialog = host.show(new AlertDialog.Builder(context)
                .setTitle(L10n.t("Your posts to delete"))
                .setView(content)
                .setNeutralButton(L10n.t("Stop"), null)
                .setPositiveButton(L10n.f("Delete %1$d", 0), null)
                .setNegativeButton(L10n.t("Close"), null));
        if (dialog == null) return null;
        Button delete = dialog.getButton(DialogInterface.BUTTON_POSITIVE);
        Button stop = dialog.getButton(DialogInterface.BUTTON_NEUTRAL);

        Runnable refresh = () -> {
            boolean busy = running[0] != null;
            List<Item> reviewed = picker.reviewed();
            int selected = reviewed.size();
            boolean comments = picker.comments;
            boolean review = picker.needsReview();
            String yourComments = L10n.t("Your comments");
            dialog.setTitle(picker.archive ? OwnArchivedStories.title() : comments ? yourComments : L10n.t("Your posts to delete"));
            switchKind.setText(comments ? L10n.t("Posts") : yourComments);
            switchKind.setEnabled(!busy);
            archive.setEnabled(!busy && canDelete && owner.getAsBoolean());
            kinds.setVisibility(review ? View.GONE : View.VISIBLE);
            int postsFound = 0;
            for (Item item : picker.found) if (!item.kind.needsReview()) postsFound++;
            foundLine.setText(picker.archive ? L10n.t("Open each archived story's menu to add it here. Confirm each deletion in Facebook.")
                    : comments ? L10n.t("Hold your own comments to add them here when Facebook offers Delete. Confirm each one in Facebook.")
                    : foundLine(postsFound, canDelete));
            empty.setText(review ? statusLine(null, 0) : emptyMessage());
            if (!busy) {
                String line = statusLine(null, selected);
                if (review && selected > 0) line += " · " + L10n.isolate(firstLine(reviewed.get(0)));
                status.setText(line);
            }
            if (delete != null) {
                delete.setText(review ? L10n.t("Review next") : L10n.f("Delete %1$d", selected));
                delete.setEnabled(canDelete && !busy && selected > 0);
            }
            audienceRow.setVisibility(picker.audience && !review ? View.VISIBLE : View.GONE);
            audience.setText(L10n.f("Change who can see %1$d", selected));
            audience.setEnabled(canDelete && !busy && selected > 0);
            if (stop != null) {
                stop.setEnabled(busy);
                stop.setVisibility(busy ? View.VISIBLE : View.GONE);
            }
            posts.setEnabled(!busy);
            shares.setEnabled(!busy);
            from.setEnabled(!busy);
            to.setEnabled(!busy);
            all.setEnabled(!busy && !picker.shown().isEmpty());
            all.setOnCheckedChangeListener(null);
            all.setChecked(picker.allShownTicked());
            all.setOnCheckedChangeListener((box, on) -> {
                picker.selectAll(on);
                listing.notifyDataSetChanged();
                listing.changed.run();
            });
            from.setText(dateText(context, picker.fromSeconds, false));
            to.setText(dateText(context, picker.untilSeconds, true));
            if (listing.locked != busy) {
                listing.locked = busy;
                listing.notifyDataSetChanged();
            }
        };
        listing.changed = refresh;
        switchKind.setOnClickListener(button -> {
            if (running[0] != null) return;
            picker.comments(!picker.comments);
            listing.notifyDataSetChanged();
            refresh.run();
        });
        archive.setOnClickListener(button -> {
            Activity activity = host.activity();
            if (activity == null || activity.isFinishing() || activity.isDestroyed() || running[0] != null
                    || !dialog.isShowing() || !content.isAttachedToWindow() || !content.hasWindowFocus()
                    || !owner.getAsBoolean()) return;
            try {
                activity.startActivity(archiveRoute(activity));
                dialog.dismiss();
                host.opened();
            } catch (ActivityNotFoundException | SecurityException refused) {
                Utils.showToastShort(L10n.t("Couldn't open the story archive."));
            }
        });
        posts.setOnCheckedChangeListener((box, on) -> {
            picker.posts = on;
            listing.notifyDataSetChanged();
            refresh.run();
        });
        shares.setOnCheckedChangeListener((box, on) -> {
            picker.shares = on;
            listing.notifyDataSetChanged();
            refresh.run();
        });
        from.setOnClickListener(button -> pickDay(context, picker.fromSeconds, false, seconds -> {
            picker.fromSeconds = seconds;
            listing.notifyDataSetChanged();
            refresh.run();
        }));
        to.setOnClickListener(button -> pickDay(context, picker.untilSeconds, true, seconds -> {
            picker.untilSeconds = seconds;
            listing.notifyDataSetChanged();
            refresh.run();
        }));
        if (stop != null) {
            stop.setOnClickListener(button -> stopRun.run());
        }
        // Deletes [items], or changes who sees them to [seenBy].
        Start start = (items, seenBy) -> {
            if (!canDelete || items.isEmpty() || running[0] != null) return;
            approved[0] = true;
            BooleanSupplier allowed = () -> approved[0] && dialog.isShowing() && content.isAttachedToWindow()
                    && content.hasWindowFocus() && owner.getAsBoolean();
            BulkDelete.Run run = new BulkDelete.Run(items,
                    seenBy == null ? OwnPosts.deleter(allowed, host.activity()) : OwnPosts.changer(seenBy, allowed),
                    OwnPosts.clock(), OwnPosts.tally(),
                    BulkDelete.cap(Settings.DELETE_POSTS_A_DAY.get()), new BulkDelete.Listener() {
                @Override
                public void progress(Progress progress) {
                    Utils.runOnMainThread(() -> {
                        // A list no longer on screen ends its run here too, before the next post.
                        if (!dialog.isShowing() || !content.isAttachedToWindow()) stopRun.run();
                        status.setText(seenBy == null ? statusLine(progress, 0) : changingLine(progress));
                    });
                }

                @Override
                public void finished(Progress progress, End end) {
                    Utils.runOnMainThread(() -> {
                        running[0] = null;
                        picker.replace(picker.archive ? OwnArchivedStories.items(host.activity()) : OwnPosts.reviewList());
                        listing.notifyDataSetChanged();
                        refresh.run();
                        if (picker.needsReview()) {
                            if (end == End.CAP) Utils.showToastShort(L10n.t("Daily limit reached."));
                            return;
                        }
                        status.setText(seenBy == null ? statusLine(progress, 0) : changingLine(progress));
                        Utils.showToastLong(seenBy == null ? endToast(progress, end) : changedToast(progress, end));
                    });
                }
            });
            running[0] = run;
            refresh.run();
            Progress none = new Progress(items.size(), 0, 0, 0);
            if (!picker.needsReview()) status.setText(seenBy == null ? statusLine(none, 0) : changingLine(none));
            // A scheduled run of old posts ends first, so the two never pace side by side (#635).
            OldPostsCleanup.byHand(run);
            run.start();
        };
        if (delete != null) delete.setOnClickListener(button -> start.run(picker.reviewed(), null));
        audience.setOnClickListener(button -> {
            if (running[0] == null) audienceMenu(context, audience, picker, start).show();
        });
        content.getViewTreeObserver().addOnWindowFocusChangeListener(focused -> {
            if (!focused) stopRun.run();
        });
        // A run goes on only while its list shows: closing the list stops it before its next delete.
        // The list's window leaving covers Close, the settings page closing it, and the activity
        // going without a word (rotation, finish), which never calls a dismiss listener. The
        // page keeps its own dismiss listener on the dialog.
        if (dialog.getWindow() != null) {
            dialog.getWindow().getDecorView().addOnAttachStateChangeListener(new View.OnAttachStateChangeListener() {
                @Override
                public void onViewAttachedToWindow(View view) {
                }

                @Override
                public void onViewDetachedFromWindow(View view) {
                    stopRun.run();
                }
            });
        }
        refresh.run();
        return dialog;
    }

    /** Starts a run over the posts it's handed: a delete, or a change to the audience it's handed. */
    interface Start {
        void run(List<Item> items, @Nullable PostAudience to);
    }

    /** Who to show the ticked posts to, each with how many of them that would change. */
    static PopupMenu audienceMenu(Context context, View anchor, Picker picker, Start start) {
        PopupMenu menu = new PopupMenu(context, anchor);
        List<Item> reviewed = picker.reviewed();
        for (PostAudience to : PostAudience.values()) {
            List<Item> changes = to.changes(reviewed);
            menu.getMenu().add(to.title() + " · " + changes.size())
                    .setEnabled(!changes.isEmpty())
                    .setOnMenuItemClickListener(item -> {
                        start.run(changes, to);
                        return true;
                    });
        }
        return menu;
    }

    static String emptyMessage() {
        return L10n.t("Nothing yet. With Delete your posts in bulk on, scroll your own profile, and each post of yours it shows joins this list.");
    }

    /** Without an owner override this Facebook screen uses its own current user session. */
    static Intent archiveRoute(Activity activity) {
        return new Intent().setClassName(activity.getPackageName(), "com.facebook.audience.stories.archive.StoriesArchiveActivity")
                .putExtra("archive_type", "USER_STORY_ARCHIVE")
                .putExtra("archive_entry_point", "stories_surface");
    }

    /** A date button's text: the day, or Any date. [until] days are stored as the start of the next day. */
    static String dateText(Context context, long seconds, boolean until) {
        if (seconds <= 0L) return L10n.t("Any date");
        long millis = seconds * 1000L - (until ? DateUtils.DAY_IN_MILLIS / 2 : 0L);
        return DateUtils.formatDateTime(context, millis,
                DateUtils.FORMAT_SHOW_DATE | DateUtils.FORMAT_SHOW_YEAR | DateUtils.FORMAT_ABBREV_MONTH);
    }

    /** Where a picked day goes, in seconds, 0 for Any date. */
    interface DayPicked {
        void picked(long seconds);
    }

    /** Asks for a day. From keeps the day's start; To keeps the next day's start, so the whole day counts. */
    private static void pickDay(Context context, long current, boolean until, DayPicked picked) {
        Calendar day = Calendar.getInstance();
        if (current > 0L) day.setTimeInMillis(current * 1000L - (until ? DateUtils.DAY_IN_MILLIS / 2 : 0L));
        DatePickerDialog dialog = new DatePickerDialog(context, (view, year, month, dayOfMonth) ->
                picked.picked(dayStart(year, month, dayOfMonth, until ? 1 : 0)),
                day.get(Calendar.YEAR), day.get(Calendar.MONTH), day.get(Calendar.DAY_OF_MONTH));
        dialog.setButton(DialogInterface.BUTTON_NEUTRAL, L10n.t("Any date"), (shown, which) -> picked.picked(0L));
        dialog.show();
    }

    /** The start of [year]-[month]-[day] plus [plusDays], on this phone's clock, in seconds. */
    static long dayStart(int year, int month, int day, int plusDays) {
        Calendar start = Calendar.getInstance();
        start.clear();
        start.set(year, month, day, 0, 0, 0);
        start.add(Calendar.DAY_OF_MONTH, plusDays);
        return start.getTimeInMillis() / 1000L;
    }

    // ------------------------------------------------------------------ the list

    static final class Listing extends BaseAdapter {
        private final Context context;
        private final ScreenColors palette;
        private final Picker picker;
        /** Run after a tick changes. */
        Runnable changed = () -> { };
        /** While a run goes, the ticks can't change. */
        boolean locked;

        Listing(Context context, ScreenColors palette, Picker picker) {
            this.context = context;
            this.palette = palette;
            this.picker = picker;
        }

        @Override
        public int getCount() {
            return picker.shown().size();
        }

        @Override
        public Item getItem(int position) {
            return picker.shown().get(position);
        }

        @Override
        public long getItemId(int position) {
            return position;
        }

        @Override
        public View getView(int position, @Nullable View reused, ViewGroup parent) {
            LinearLayout row = reused instanceof LinearLayout ? (LinearLayout) reused : newRow();
            Item item = getItem(position);
            CheckBox box = (CheckBox) row.getChildAt(0);
            LinearLayout text = (LinearLayout) row.getChildAt(1);
            ((TextView) text.getChildAt(0)).setText(L10n.isolate(firstLine(item)));
            ((TextView) text.getChildAt(1)).setText(secondLine(context, item));
            box.setOnCheckedChangeListener(null);
            box.setChecked(picker.isTicked(item));
            box.setEnabled(!locked);
            box.setOnCheckedChangeListener((view, on) -> {
                if (locked) return;
                picker.tick(item, on);
                changed.run();
            });
            return row;
        }

        /** A row: the tick, then the words and when it was posted. */
        private LinearLayout newRow() {
            LinearLayout row = new LinearLayout(context);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setMinimumHeight(dp(context, 56));
            row.setPaddingRelative(dp(context, 16), dp(context, 6), dp(context, 20), dp(context, 6));
            CheckBox box = checkBox(context, palette, "", false);
            // Not focusable, or the list stops handing taps on the row to its click listener.
            box.setFocusable(false);
            row.addView(box);
            LinearLayout text = new LinearLayout(context);
            text.setOrientation(LinearLayout.VERTICAL);
            row.addView(text, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            TextView title = new TextView(context);
            title.setTextColor(palette.title);
            title.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);
            title.setMaxLines(2);
            title.setEllipsize(TextUtils.TruncateAt.END);
            text.addView(title);
            TextView detail = new TextView(context);
            detail.setTextColor(palette.summary);
            detail.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
            text.addView(detail);
            return row;
        }
    }

    /** A row's second line: Post or Shared post, the day it was posted and who can see it, when it said. */
    static String secondLine(Context context, Item item) {
        if (item.kind == Kind.ARCHIVE) return L10n.t("Story archive");
        String kind = item.kind == Kind.COMMENT ? L10n.t("Your comments")
                : item.kind == Kind.SHARE ? L10n.t("Shared post") : L10n.t("Post");
        String line = item.postedSeconds <= 0L ? kind : kind + " · " + DateUtils.formatDateTime(context, item.postedSeconds * 1000L,
                DateUtils.FORMAT_SHOW_DATE | DateUtils.FORMAT_SHOW_YEAR | DateUtils.FORMAT_ABBREV_MONTH);
        PostAudience audience = PostAudience.of(item.audience);
        return audience == null ? line : line + " · " + audience.title();
    }

    private static CheckBox checkBox(Context context, ScreenColors palette, String label, boolean checked) {
        CheckBox box = new CheckBox(context);
        box.setText(label);
        box.setTextColor(palette.title);
        box.setChecked(checked);
        box.setButtonTintList(ColorStateList.valueOf(palette.accent));
        return box;
    }

    private static TextView label(Context context, ScreenColors palette, String text) {
        TextView label = text(context, palette.summary, 14);
        label.setPaddingRelative(0, 0, dp(context, 4), 0);
        label.setText(text);
        return label;
    }

    private static TextView text(Context context, int color, int sp) {
        TextView view = new TextView(context);
        view.setTextColor(color);
        view.setTextSize(TypedValue.COMPLEX_UNIT_SP, sp);
        view.setPaddingRelative(dp(context, 24), dp(context, 6), dp(context, 24), dp(context, 6));
        return view;
    }

    private static LinearLayout.LayoutParams wide() {
        return new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
    }

    private static int dp(Context context, int value) {
        return Math.round(TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, value,
                context.getResources().getDisplayMetrics()));
    }
}
