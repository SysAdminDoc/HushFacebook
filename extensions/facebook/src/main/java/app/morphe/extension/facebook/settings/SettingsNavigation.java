/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.extension.facebook.settings;

import android.content.Context;
import android.database.DataSetObserver;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.preference.Preference;
import android.preference.PreferenceCategory;
import android.preference.PreferenceScreen;
import android.text.TextUtils;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewTreeObserver;
import android.view.accessibility.AccessibilityNodeInfo;
import android.widget.BaseAdapter;
import android.widget.ListAdapter;
import android.widget.ListView;
import android.widget.TextView;

import androidx.annotation.Nullable;
import android.widget.Button;
import android.widget.LinearLayout;
import android.preference.SwitchPreference;
import android.preference.TwoStatePreference;

import java.util.ArrayList;
import java.util.Iterator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

import app.morphe.extension.shared.L10n;
import app.morphe.extension.shared.settings.BaseSettings;
import app.morphe.extension.shared.settings.HushfacebookPause;
import app.morphe.extension.shared.settings.Setting;
import app.morphe.extension.shared.settings.preference.AbstractPreferenceFragment;
import app.morphe.extension.shared.settings.preference.ReopenSettingsAfterRestart;
import app.morphe.extension.shared.settings.preference.SettingsSearch;

/**
 * A view of the complete preference model. Filtering never removes preferences from their
 * screen, so imports, dependencies, persistence and restart notices reach collapsed sections.
 */
@SuppressWarnings("deprecation")
final class SettingsNavigation extends BaseAdapter {
    private static final String STATE = "hushfacebook_navigation";
    private static final String RESTART_STATE = "hushsettings://accordion";
    static final String SUPPORT = "support";
    /** Marks the Pause, Resume or Undo button placed under a status row's title, so a rebind replaces it. */
    private static final String STATUS_ACTION = "hushfacebook_status_action";
    /** The restart row's key. Like the other rows only this view draws, it stores nothing. */
    static final String RESTART = "action_restart_to_apply";
    static final String REPORT = "action_report_problem";
    /** The home page's own restart row, there whether or not a change waits. */
    static final String RESTART_NOW = "action_restart_now";
    private final HushfacebookPreferenceFragment page;
    private final SettingsDialog host;
    private final ListView list;
    private final PreferenceScreen screen;
    private final ListAdapter source;
    private final List<Section> sections = new ArrayList<>();
    private final List<Preference> visible = new ArrayList<>();
    /** Which rows the person hasn't seen yet, for the dot beside them. Null when it couldn't start. */
    @Nullable private final NewRowDots dots;
    private final Set<String> expanded = new LinkedHashSet<>();
    /** Where the list or category choice is kept: a way of looking, so no backup carries it. */
    static final String VIEW_STORE = "hushfacebook_settings_view";
    static final String LIST_VIEW = "list";
    /** Every section's rows on the one page under their headings, instead of a button per section. */
    private boolean listMode;
    /** Report, restart and project links expand in the same list as the settings. */
    private final Preference support;
    private final PreferenceCategory supportHeading;
    private final Preference supportProject;
    /** Over Report a problem and Restart Facebook, and over Support Hushfacebook, so help reads apart from donating. */
    private final SettingsRows.Subheading helpHeading;
    private final SettingsRows.Subheading projectHeading;
    private final Preference buildDetails;
    /** Just above Support: a new GitHub bug report with this install's versions filled in. */
    private final Preference report;
    /**
     * Between Report a problem and Support whenever no change waits for a restart: a tap restarts
     * Facebook and the screen comes back on the home page, for the times Facebook needs a fresh
     * start anyway (issue #155). While a change waits, {@link #restart} is the page's one restart row.
     */
    private final SettingsRows.Row restartNow;
    /**
     * Shown on every page while a change waits for a restart: a tap restarts Facebook and the
     * screen comes back on the same page ({@link ReopenSettingsAfterRestart}).
     */
    private final SettingsRows.Row restart;
    /** Keeps the shared fragment's restart toast off this screen, which shows the restart row instead. */
    private final AbstractPreferenceFragment.RestartFeedbackPresenter restartFeedback;
    /** The navigation state at the last rebuild, so live row updates keep the list's place. */
    private String rebuiltPage;
    private final Preference empty;
    /** The line a category or search page starts with while a pause applies to it. */
    private final Preference pageStatus;
    /** Whether that line is about Pause, and so carries Resume or Undo. */
    private boolean pageAction;
    private String route = "";
    private String query = "";
    /** The toggled header regains screen-reader focus after its children change. */
    private Preference refocus;
    private int homePosition;
    private int homeOffset;
    private String homeAnchor = "";
    private Preference pendingAnchor;
    private int pendingOffset;
    private int auditGeneration;
    /** The chips over the sections: All and the groups, or with a section open, every section. */
    private final CategoryStrip strip;
    /** Each group's name, over its first section while every group shows. */
    private final CategoryGroups.Label[] labels = new CategoryGroups.Label[CategoryGroups.COUNT];
    /** The group whose sections alone show, or -1 for every one. */
    private int shownGroup = -1;
    /** The sections as tiles in one row, in place of their rows, while that look is on. */
    private final CategoryGrid grid;

    /**
     * Row changes rebuild once, on the next main-thread turn. An import flips every changed switch in
     * one message, and a rebuild per switch re-ran search over every row each time: with a query open
     * that was enough for Facebook isn't responding.
     */
    private final Handler main = new Handler(Looper.getMainLooper());
    private boolean rebuildPosted;
    private final Runnable postedRebuild = this::rebuild;
    /** True once a restart change has rebuilt the list in this main-thread turn. */
    private boolean restartShownThisTurn;
    private final Runnable endOfRestartTurn = () -> restartShownThisTurn = false;
    private final DataSetObserver changes = new DataSetObserver() {
        @Override public void onChanged() { rebuildSoon(); }
        @Override public void onInvalidated() { rebuildSoon(); }
    };

    SettingsNavigation(HushfacebookPreferenceFragment page, SettingsDialog host, Bundle saved) {
        this.page = page;
        this.host = host;
        screen = page.getPreferenceScreen();
        list = page.getView().findViewById(android.R.id.list);
        source = screen.getRootAdapter();
        Context context = screen.getContext();
        // A device walk checks every category page on its own, so while its audit folder exists the
        // screen opens by category without touching the saved list-view choice.
        listMode = AuditMode.folder(context) == null
                && context.getSharedPreferences(VIEW_STORE, Context.MODE_PRIVATE).getBoolean(LIST_VIEW, false);
        // Stable English route IDs survive a locale change; the displayed names are localized.
        // Grouped, so each group's sections sit together under its name and its chip (CategoryGroups).
        section(CategoryGroups.FEED, "News feed", L10n.t("News feed"), L10n.t("Ads, suggestions and word filters"),
                SettingsIcons.FEED);
        // Renamed sections keep their first names as route IDs, and as words search still finds them by.
        section(CategoryGroups.FEED, "Comments", L10n.t("Comments and writing"), L10n.t("Sorting, replies and reactions"),
                SettingsIcons.COMMENTS, L10n.t("Writing"));
        section(CategoryGroups.FEED, "Search", L10n.t("Search"), L10n.t("Search history and result filters"),
                SettingsIcons.SEARCH);
        section(CategoryGroups.FEED, "Marketplace", L10n.t("Marketplace"), L10n.t("Ad listings and search rules"),
                SettingsIcons.MARKETPLACE);
        section(CategoryGroups.FEED, "Meta's other products", L10n.t("Meta's other products"),
                L10n.t("Meta AI buttons and app promotions"), SettingsIcons.BLOCK);
        section(CategoryGroups.VIDEOS, "Stories", L10n.t("Stories"), L10n.t("Saving, playback and anonymous viewing"),
                SettingsIcons.STORIES);
        section(CategoryGroups.VIDEOS, "Reels and Watch", L10n.t("Reels and Watch"), L10n.t("Cleaner reels and video controls"),
                SettingsIcons.REELS);
        section(CategoryGroups.VIDEOS, "Playback", L10n.t("Video and audio"), L10n.t("Autoplay, quality and sound"),
                SettingsIcons.PLAYBACK, L10n.t("Playback"));
        section(CategoryGroups.VIDEOS, "Downloads", L10n.t("Downloads"), L10n.t("Quality, format and file names"),
                SettingsIcons.DOWNLOADS);
        section(CategoryGroups.PEOPLE, "Chats", L10n.t("Chats and Messenger"), L10n.t("Messenger and a cleaner Chats list"),
                SettingsIcons.CHATS, L10n.t("Chats"));
        section(CategoryGroups.PEOPLE, "Notifications", L10n.t("Notifications"), L10n.t("Kinds to block and quiet hours"),
                SettingsIcons.NOTIFICATIONS);
        section(CategoryGroups.PEOPLE, "Links", L10n.t("Links and sharing"), L10n.t("Where links open and the share sheet"),
                SettingsIcons.LINKS, L10n.t("Links"));
        section(CategoryGroups.LOOK, "Opening Facebook", L10n.t("Opening Facebook"), L10n.t("Your start tab and launch settings"),
                SettingsIcons.OPENING);
        section(CategoryGroups.LOOK, "Tabs and navigation", L10n.t("Tabs and navigation"),
                L10n.t("Tab bar, top bar, hidden tabs and dots"), SettingsIcons.PHONE);
        section(CategoryGroups.LOOK, "Menu", L10n.t("Menu"), L10n.t("Menu rows and game ads"), SettingsIcons.MENU);
        section(CategoryGroups.LOOK, "Appearance", L10n.t("Appearance"), L10n.t("How Facebook and this screen look"),
                SettingsIcons.APPEARANCE);
        section(CategoryGroups.HUSHFACEBOOK, "Privacy", L10n.t("Privacy"), L10n.t("Read receipts and Facebook's tracking"),
                SettingsIcons.TELEMETRY);
        section(CategoryGroups.HUSHFACEBOOK, "Updates", L10n.t("Updates"), L10n.t("Update prompts and new releases"),
                SettingsIcons.UPDATES);
        section(CategoryGroups.HUSHFACEBOOK, "Set when you patched", L10n.t("Built-in changes"),
                L10n.t("What the patches you picked always do"), SettingsIcons.PATCHED, L10n.t("Set when you patched"));
        section(CategoryGroups.HUSHFACEBOOK, "Pause, backup and diagnostics", L10n.t("Pause, backup and diagnostics"),
                L10n.t("Settings backups and bug reports"), SettingsIcons.TOOLS);
        section(CategoryGroups.HUSHFACEBOOK, "About", L10n.t("About"), L10n.t("Version number and licenses"),
                SettingsIcons.ABOUT);
        for (int group = 0; group < CategoryGroups.COUNT; group++) labels[group] = CategoryGroups.label(context, group);
        strip = new CategoryStrip(context, this::navigate, this::pickGroup);
        grid = new CategoryGrid(context, this::openFromGrid);
        List<PreferenceCategory> pages = new ArrayList<>();
        for (Section section : sections) pages.add(section.category);
        dots = NewRowDots.create(context, pages);
        guideIcon(Settings.HIDE_FEED_REELS, SettingsIcons.FEED);
        guideIcon(Settings.TAP_TO_PLAY, SettingsIcons.PLAYBACK);
        guideIcon(Settings.HIDE_REELS_TAB, SettingsIcons.REELS);
        guideIcon(Settings.MARKETPLACE_ONLY, SettingsIcons.MARKETPLACE);
        giveIcons();
        // Its own mark, so it isn't read as a second About.
        support = link(context, L10n.t("Support"), L10n.t("Reports, restart and app information"), SettingsIcons.HELP);
        support.setKey(SUPPORT);
        support.setOnPreferenceClickListener(ignored -> { toggle(SUPPORT); return true; });
        supportHeading = new SettingsRows.Heading(context);
        supportHeading.setTitle(support.getTitle());
        helpHeading = new SettingsRows.Subheading(context);
        helpHeading.setTitle(L10n.t("Help and restart"));
        projectHeading = new SettingsRows.Subheading(context);
        projectHeading.setTitle(L10n.t("Support the project"));
        supportProject = link(context, L10n.t("Support Hushfacebook"), null, SettingsIcons.OPENING);
        supportProject.setKey(HushfacebookPages.SUPPORT);
        supportProject.setOnPreferenceClickListener(row -> { HushfacebookPages.openSupport(row.getContext()); return true; });
        buildDetails = new SettingsRows.Row(context);
        buildDetails.setSummary(HushfacebookPreferenceFragment.overviewBuildDetails());
        buildDetails.setSelectable(false);
        buildDetails.setPersistent(false);
        report = link(context, L10n.t("Report a problem"),
                L10n.t("Opens a GitHub report with your versions and settings filled in. Add what happened."), SettingsIcons.BUG);
        report.setKey(REPORT);
        report.setOnPreferenceClickListener(row -> { ReportProblemForm.open(row.getContext(), screen); return true; });
        restartNow = new SettingsRows.Row(context);
        restartNow.setKey(RESTART_NOW);
        restartNow.setPersistent(false);
        restartNow.actsAtOnce = true;
        restartNow.setTitle(L10n.t("Restart Facebook"));
        restartNow.setSummary(L10n.t("Facebook closes and reopens on this page."));
        restartNow.setIcon(SettingsIcons.icon(context, SettingsIcons.UPDATES, palette().heading));
        restartNow.setOnPreferenceClickListener(row -> {
            ReopenSettingsAfterRestart.restartInto(row.getContext(), restartTarget());
            return true;
        });
        restart = new SettingsRows.Row(context);
        restart.setKey(RESTART);
        restart.setPersistent(false);
        // A tap restarts at once, so the row goes without a chevron.
        restart.actsAtOnce = true;
        restart.setSummary(L10n.t("Facebook closes and reopens on this page."));
        restart.setIcon(SettingsIcons.icon(context, SettingsIcons.UPDATES, palette().heading));
        restart.setOnPreferenceClickListener(row -> {
            ReopenSettingsAfterRestart.restartInto(row.getContext(), restartTarget());
            return true;
        });
        // The row appears as the switch flips. A screen reader hears the saved message as well,
        // since the row can land above the part of the list in view.
        restartFeedback = (shown, message) -> list.announceForAccessibility(message);
        AbstractPreferenceFragment.setRestartFeedbackPresenter(restartFeedback);
        empty = new SettingsRows.Row(context);
        empty.setTitle(L10n.t("No matching settings"));
        empty.setSummary(L10n.t("Try a different word or clear the search."));
        empty.setIcon(SettingsIcons.icon(context, SettingsIcons.SEARCH, palette().heading));
        empty.setSelectable(false);
        empty.setPersistent(false);
        pageStatus = new SettingsRows.Row(context);
        pageStatus.setSelectable(false);
        pageStatus.setPersistent(false);
        Bundle state = saved == null ? null : saved.getBundle(STATE);
        if (state == null) state = restartState(host.startPage());
        if (state != null) {
            route = state.getString("route", "");
            query = state.getString("query", "");
            homePosition = state.getInt("homePosition");
            homeOffset = state.getInt("homeOffset");
            homeAnchor = state.getString("homeAnchor", "");
            ArrayList<String> opened = state.getStringArrayList("expanded");
            if (opened != null) {
                for (String id : opened) if (header(id) != null) expanded.add(id);
            } else if (header(route) != null) {
                // Saved state and restart markers from the earlier category screens still open the target.
                expanded.add(route);
            }
            if (header(route) == null) route = "";
            int group = state.getInt("group", -1);
            shownGroup = group >= 0 && group < CategoryGroups.COUNT ? group : -1;
            for (String id : expanded) showGroupOf(id);
        } else {
            // Nothing saved: the page the screen was asked to open on, such as the one a restart
            // from the restart row left.
            route = host.startPage();
            if (header(route) != null) expanded.add(route);
            else route = "";
        }
        source.registerDataSetObserver(changes);
        list.setAdapter(this);
        list.setOnItemClickListener((parent, view, position, id) -> {
            Preference item = getItem(position);
            int original = originalPosition(item);
            if (original >= 0) {
                // PreferenceScreen indexes its OWN adapter, not the adapter on the ListView.
                screen.onItemClick(parent, view, original, source.getItemId(original));
            } else if (item.getOnPreferenceClickListener() != null) {
                item.getOnPreferenceClickListener().onPreferenceClick(item);
            }
        });
        HeaderColumn column = column();
        if (column != null) column.listMoved = this::showPinnedStrip;
        attachPinnedStrip();
        rebuild();
        showPage();
        if (state != null) restoreAnchor(state.getString("anchor", ""), state.getInt("position"), state.getInt("offset"));
        else if (header(route) != null) jumpTo(visible.indexOf(anchorOf(route)));
    }

    /**
     * Puts the chips' copy over the top of the list, in place of an earlier screen's. It stays
     * hidden until the strip itself scrolls off.
     */
    private void attachPinnedStrip() {
        if (!(list.getParent() instanceof android.widget.FrameLayout)) return;
        android.widget.FrameLayout hold = (android.widget.FrameLayout) list.getParent();
        for (int i = hold.getChildCount() - 1; i >= 0; i--) {
            if (CategoryStrip.PINNED_TAG.equals(hold.getChildAt(i).getTag())) hold.removeViewAt(i);
        }
        View pinned = strip.pinned(hold.getContext());
        hold.addView(pinned, new android.widget.FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT, android.view.Gravity.TOP));
    }

    /**
     * Shows the chips' copy over the top of the list while the strip itself has scrolled off it, so
     * the other sections stay a tap away down a long one. Invisible rather than gone, so a scroll
     * doesn't lay the page out again.
     */
    private void showPinnedStrip() {
        View pinned = strip.pinnedIfMade();
        if (pinned == null) return;
        int at = list.getAdapter() == this ? visible.indexOf(strip) : -1;
        int first = list.getFirstVisiblePosition();
        View row = at < first ? null : list.getChildAt(at - first);
        boolean off = at >= 0 && (at < first || row != null && row.getTop() < list.getPaddingTop());
        boolean shown = pinned.getVisibility() == View.VISIBLE;
        // It takes over where the strip was scrolled sideways to.
        if (off && !shown && row != null) pinned.setScrollX(row.getScrollX());
        if (off != shown) pinned.setVisibility(off ? View.VISIBLE : View.INVISIBLE);
    }

    /**
     * A group's chip was tapped: the home page shows that group's sections alone, or every one for
     * -1. The strip stays where it was, or, picked from the copy deep down the list, goes to the top.
     */
    private void pickGroup(int group) {
        if (shownGroup == group || listMode || !query.isEmpty()) return;
        View pinned = strip.pinnedIfMade();
        boolean fromPinned = pinned != null && pinned.getVisibility() == View.VISIBLE;
        int at = visible.indexOf(strip);
        View row = at < 0 ? null : list.getChildAt(at - list.getFirstVisiblePosition());
        int top = fromPinned || row == null ? 0 : row.getTop();
        shownGroup = group;
        rebuild();
        showAt(visible.indexOf(strip), top);
    }

    /** A jump to [id] outside the group showing shows its group instead, so it's on the page. */
    private void showGroupOf(String id) {
        if (shownGroup < 0) return;
        for (Section section : sections) if (section.id.equals(id) && section.group != shownGroup) shownGroup = section.group;
    }

    /** Scrolls [position] to the top, under the chips' copy where that would cover it. */
    private void jumpTo(int position) {
        int at = visible.indexOf(strip);
        View pinned = strip.pinnedIfMade();
        if (at < 0 || position <= at || pinned == null || pinned.getParent() == null) {
            showAt(position, 0);
            return;
        }
        int height = pinned.getHeight();
        if (height == 0) {
            int width = list.getWidth() > 0 ? list.getWidth() : list.getResources().getDisplayMetrics().widthPixels;
            pinned.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
                    View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED));
            height = pinned.getMeasuredHeight();
        }
        showAt(position, height);
    }

    boolean listMode() {
        return listMode;
    }

    /**
     * Shows every section's rows on the one page under their headings ([list]), or a button per
     * section that opens it, and keeps the choice for the next time the screen opens. The list
     * goes back to its top, under the toggle that was tapped.
     */
    void showAsList(boolean list) {
        if (listMode == list) return;
        listMode = list;
        screen.getContext().getSharedPreferences(VIEW_STORE, Context.MODE_PRIVATE).edit().putBoolean(LIST_VIEW, list).apply();
        refocus = null;
        rebuild();
        showPage();
        showAt(0, 0);
    }

    /**
     * The row a jump to section [id] scrolls to: its button, or its heading in the list view and
     * under the tiles, where the sections have no button.
     */
    @Nullable
    private Preference anchorOf(String id) {
        if (!listMode && (SUPPORT.equals(id) || !tiles())) return header(id);
        if (SUPPORT.equals(id)) return supportHeading;
        for (Section section : sections) if (section.id.equals(id)) return section.category;
        return null;
    }

    /** Whether the home page shows its sections as tiles: the look is on, outside the list view and search. */
    private boolean tiles() {
        return !listMode && query.isEmpty() && CategoryGrid.wanted();
    }

    /**
     * A tile was tapped: its section opens under the tiles, folding any other, and the list moves
     * to its heading. A tap on the open section's tile folds it, and the tiles stay where they were.
     */
    private void openFromGrid(String id) {
        if (!tiles() || header(id) == null) return;
        boolean open = !expanded.contains(id);
        int at = visible.indexOf(grid);
        View bound = at < 0 ? null : list.getChildAt(at - list.getFirstVisiblePosition());
        int top = bound == null ? 0 : bound.getTop();
        if (open) openAlone(id);
        else {
            for (Section section : sections) if (section.id.equals(id)) acknowledge(section);
            expanded.remove(id);
        }
        route = id;
        refocus = null;
        rebuild();
        showPage();
        if (open) jumpTo(visible.indexOf(anchorOf(id)));
        else showAt(visible.indexOf(grid), top);
    }

    private void section(int group, String id, String title, String detail, String icon) {
        section(group, id, title, detail, icon, null);
    }

    /**
     * A section of [group], found by the title its category was given, so a renamed category needs
     * its title changed here too. [alias] is the name it had before, which search still answers to.
     */
    private void section(int group, String id, String title, String detail, String icon, @Nullable String alias) {
        for (Preference candidate : page.sections()) {
            if (!title.contentEquals(candidate.getTitle())) continue;
            Preference link = link(screen.getContext(), title, detail, icon);
            link.setKey("section_" + id);
            link.setOnPreferenceClickListener(ignored -> { toggle(id); return true; });
            sections.add(new Section(group, id, (PreferenceCategory) candidate, link, icon, alias));
            return;
        }
    }

    private static Preference link(Context context, String title, String summary, String icon) {
        Preference row = new SettingsRows.Row(context);
        row.setTitle(title);
        row.setSummary(summary);
        row.setIcon(SettingsIcons.icon(context, icon, palette().heading));
        row.setPersistent(false);
        return row;
    }

    private void guideIcon(Setting<?> setting, String icon) {
        Preference row = screen.findPreference("action_show_" + setting.key);
        if (row != null) row.setIcon(SettingsIcons.icon(screen.getContext(), icon, palette().heading));
    }

    private Section selected() {
        for (Section section : sections) if (section.id.equals(route)) return section;
        return null;
    }

    private CharSequence title() {
        if (SUPPORT.equals(route)) return support.getTitle();
        Section section = selected();
        return section == null ? "Hushfacebook" : section.category.getTitle();
    }

    private void showPage() {
        host.showPage("Hushfacebook", true, query);
        host.showViewToggle(listMode);
        String shownRoute = route;
        int generation = ++auditGeneration;
        if (!query.isEmpty()) return;
        list.getViewTreeObserver().addOnPreDrawListener(new ViewTreeObserver.OnPreDrawListener() {
            @Override public boolean onPreDraw() {
                list.getViewTreeObserver().removeOnPreDrawListener(this);
                if (generation != auditGeneration || !query.isEmpty() || !shownRoute.equals(route)
                        || host.getDialog() == null || !host.getDialog().isShowing()
                        || !list.isAttachedToWindow() || list.getAdapter() != SettingsNavigation.this
                        || list.getChildCount() == 0 || list.isLayoutRequested()) return true;
                Preference target = anchorOf(route);
                int index = visible.indexOf(target);
                if (target != null && (index < list.getFirstVisiblePosition() || index > list.getLastVisiblePosition()))
                    return true;
                AuditMode.pageShown(list.getContext(), route, title(), new ArrayList<>(expanded), sectionRows(route));
                return true;
            }
        });
    }

    /**
     * Closing settings acknowledges open sections, and in the list view every section, since it
     * showed them all. Search alone never marks a section seen.
     */
    private void leftPage() {
        for (Section section : sections) if (listMode || expanded.contains(section.id)) acknowledge(section);
    }

    private void acknowledge(Section section) {
        if (dots == null) return;
        try {
            dots.left(section.category);
        } catch (RuntimeException ignored) {
            // The dot stays a visit longer.
        }
    }

    /** Whether [item] gets the dot: a new row, or a home page row for a section with one. */
    private boolean fresh(Preference item) {
        if (dots == null || !query.isEmpty()) return false;
        try {
            for (Section section : sections) if (item == section.link)
                return !expanded.contains(section.id) && dots.anyNew(section.category);
            return dots.isNew(item);
        } catch (RuntimeException failed) {
            return false;
        }
    }

    void navigate(String destination) {
        refocus = null;
        query = "";
        route = header(destination) == null ? "" : destination;
        if (route.isEmpty()) {
            leftPage();
            expanded.clear();
        } else {
            openAlone(route);
            showGroupOf(route);
        }
        rebuild();
        showPage();
        if (route.isEmpty()) showAt(0, 0);
        else jumpTo(visible.indexOf(anchorOf(route)));
    }

    /**
     * Opens [id] and folds every other open section (#368), so the list never grows into several
     * sections at once. A folded section's new rows count as seen, as when it's folded by hand.
     */
    private void openAlone(String id) {
        for (Iterator<String> open = expanded.iterator(); open.hasNext(); ) {
            String other = open.next();
            if (other.equals(id)) continue;
            for (Section section : sections) if (section.id.equals(other)) acknowledge(section);
            open.remove();
        }
        expanded.add(id);
    }

    boolean isExpanded(String id) {
        return expanded.contains(id);
    }

    @Nullable
    private Preference header(String id) {
        if (SUPPORT.equals(id)) return support;
        for (Section section : sections) if (section.id.equals(id)) return section.link;
        return null;
    }

    @Nullable
    private String headerId(Preference item) {
        if (item == support) return SUPPORT;
        for (Section section : sections) if (section.link == item) return section.id;
        return null;
    }

    /** The route id of [category]'s section, which stays the same when its title is renamed. */
    @Nullable
    String sectionId(Preference category) {
        for (Section section : sections) if (section.category == category) return section.id;
        return null;
    }

    private int sectionRows(String id) {
        if (!listMode && !expanded.contains(id)) return 0;
        if (SUPPORT.equals(id)) {
            int count = 0;
            for (Preference row : new Preference[]{report, restartNow, supportProject})
                if (visible.contains(row)) count++;
            return count;
        }
        for (Section section : sections) if (section.id.equals(id)) {
            int count = 0;
            for (int i = 0; i < section.category.getPreferenceCount(); i++)
                if (visible.contains(section.category.getPreference(i))) count++;
            return count;
        }
        return 0;
    }

    private void toggle(String id) {
        setExpanded(id, !expanded.contains(id));
    }

    private void setExpanded(String id, boolean open) {
        Preference header = header(id);
        if (header == null || expanded.contains(id) == open) return;
        int before = visible.indexOf(header);
        View bound = list.getChildAt(before - list.getFirstVisiblePosition());
        int top = bound == null ? 0 : bound.getTop();
        int position = list.getFirstVisiblePosition();
        String anchor = position < visible.size() ? rowToken(getItem(position)) : "";
        View first = list.getChildAt(0);
        int offset = first == null ? 0 : first.getTop();
        if (open) openAlone(id);
        else {
            for (Section section : sections) if (section.id.equals(id)) acknowledge(section);
            expanded.remove(id);
        }
        route = id;
        query = "";
        refocus = header;
        rebuild();
        // Under the tiles a section has no button to take the focus back.
        if (!visible.contains(header)) refocus = null;
        showPage();
        if (bound != null) {
            // Keep the tapped header in place, revealing at least one child near the bottom edge.
            // Until the top has scrolled away the list runs past the bottom of the screen by what's
            // left of it, so a header down there takes the top up first, as far as the child needs.
            HeaderColumn column = column();
            if (open && column != null) {
                int hidden = column.hiddenBelow();
                int lift = Math.min(hidden, Math.max(0, top + bound.getHeight() + dp(72) - (list.getHeight() - hidden)));
                column.setOffset(column.getScrollY() + lift);
            }
            int reveal = Math.max(0, list.getHeight() - bound.getHeight() - dp(72));
            showAt(visible.indexOf(header), open ? Math.min(top, reveal) : top);
        } else {
            // A section folded under the tiles, by Back, leaves the tiles in view.
            int fallback = visible.indexOf(header);
            restoreAnchor(anchor, fallback >= 0 ? fallback : visible.indexOf(grid), offset);
        }
    }

    /** The column the list sits in, whose top scrolls away over it, or null outside the settings screen. */
    @Nullable
    private HeaderColumn column() {
        for (android.view.ViewParent parent = list.getParent(); parent != null; parent = parent.getParent()) {
            if (parent instanceof HeaderColumn) return (HeaderColumn) parent;
        }
        return null;
    }

    boolean open(Preference preference) {
        for (Section section : sections) {
            if (preference != section.category && preference.getParent() != section.category) continue;
            navigate(section.id);
            // A link to one setting reveals its row within the expanded section.
            int row = visible.indexOf(preference);
            if (row > 0) jumpTo(row);
            return true;
        }
        return false;
    }

    void search(String text) {
        if (query.equals(text)) return;
        auditGeneration++;
        refocus = null;
        if (query.isEmpty()) rememberIndex();
        query = text;
        rebuild();
        if (query.isEmpty()) restoreAnchor(homeAnchor, homePosition, homeOffset);
        else showAt(0, 0);
    }

    /**
     * Back clears a search first, then folds the open section with its header kept in place (#604),
     * so it takes a Back with every section folded to leave the settings. The list view shows every
     * section open at once, and Back leaves from there.
     */
    boolean back() {
        if (!query.isEmpty()) {
            search("");
            showPage();
            return true;
        }
        if (listMode) return false;
        boolean folded = false;
        for (String id : new ArrayList<>(expanded)) {
            Preference header = header(id);
            if (header == null) {
                expanded.remove(id);
                continue;
            }
            // A Back that folds only a section the list doesn't show would seem to do nothing. Under
            // the tiles a section shows by its heading.
            if (visible.contains(header) || visible.contains(anchorOf(id))) folded = true;
            setExpanded(id, false);
        }
        return folded;
    }

    private void showAt(int position, int offset) {
        if (getCount() == 0) return;
        position = Math.max(0, Math.min(position, getCount() - 1));
        pendingAnchor = getItem(position);
        pendingOffset = offset;
        // A header resize otherwise syncs the old visible children back over this
        // selection in touch mode. Rebind when revealing a section; normal preference updates
        // still keep their current views and scroll position through notifyDataSetChanged.
        list.setAdapter(this);
        // Outside touch mode, selection skips read-only status rows and headings. Offset the
        // next selectable row by their full heights so the requested row still starts the page.
        // No status becomes actionable, and no later animation moves the person's place.
        int selectable = position;
        int top = offset;
        if (!list.isInTouchMode()) {
            int width = list.getWidth();
            if (width == 0) width = list.getResources().getDisplayMetrics().widthPixels;
            int widthSpec = View.MeasureSpec.makeMeasureSpec(
                    width - list.getPaddingLeft() - list.getPaddingRight(), View.MeasureSpec.EXACTLY);
            while (selectable >= 0 && selectable < getCount() && !isEnabled(selectable)) {
                View row = getView(selectable++, null, list);
                row.measure(widthSpec, View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED));
                top += row.getMeasuredHeight() + list.getDividerHeight();
            }
        }
        list.setSelectionFromTop(selectable < getCount() ? selectable : position,
                selectable < getCount() ? top : offset);
    }

    private void rememberIndex() {
        View first = list.getChildAt(0);
        int offset = first == null ? 0 : first.getTop();
        if (query.isEmpty()) {
            homePosition = list.getFirstVisiblePosition();
            homeOffset = offset;
            homeAnchor = homePosition < getCount() ? rowToken(getItem(homePosition)) : "";
        }
    }

    void save(Bundle out) {
        out.putBundle(STATE, currentState());
    }

    private Bundle currentState() {
        rememberIndex();
        Bundle state = new Bundle();
        state.putString("route", route);
        state.putString("query", query);
        state.putInt("homePosition", homePosition);
        state.putInt("homeOffset", homeOffset);
        state.putString("homeAnchor", homeAnchor);
        state.putStringArrayList("expanded", new ArrayList<>(expanded));
        state.putInt("group", shownGroup);
        state.putInt("position", list.getFirstVisiblePosition());
        state.putString("anchor", list.getFirstVisiblePosition() < getCount()
                ? rowToken(getItem(list.getFirstVisiblePosition())) : "");
        View first = list.getChildAt(0);
        state.putInt("offset", first == null ? 0 : first.getTop());
        return state;
    }

    private String rowToken(Preference item) {
        String id = headerId(item);
        if (id != null) return "section:" + id;
        for (Section section : sections) if (item == section.category) return "heading:" + section.id;
        if (item == supportHeading) return "heading:" + SUPPORT;
        if (item == buildDetails) return "build";
        if (item == screen.getPreference(0)) return "status";
        // An inline heading has no key, so its section and title find it again.
        if (item instanceof SettingsRows.Subheading && item.getParent() != null) {
            return "sub:" + sectionId(item.getParent()) + ":" + item.getTitle();
        }
        return item.hasKey() ? "key:" + item.getKey() : "";
    }

    private void restoreAnchor(String anchor, int fallback, int offset) {
        if (anchor != null && !anchor.isEmpty()) {
            for (int i = 0; i < getCount(); i++) if (anchor.equals(rowToken(getItem(i)))) {
                showAt(i, offset);
                return;
            }
        }
        showAt(fallback, offset);
    }

    /** Reuse the existing expiring, one-shot restart marker for UI state only. */
    private String restartTarget() {
        Bundle state = currentState();
        Uri.Builder uri = Uri.parse(RESTART_STATE).buildUpon();
        for (String id : expanded) uri.appendQueryParameter("open", id);
        for (String key : new String[]{"route", "query", "anchor", "homeAnchor"})
            uri.appendQueryParameter(key, state.getString(key, ""));
        for (String key : new String[]{"position", "offset", "homePosition", "homeOffset", "group"})
            uri.appendQueryParameter(key, Integer.toString(state.getInt(key)));
        return uri.build().toString();
    }

    @Nullable
    private Bundle restartState(String value) {
        if (value == null || !value.startsWith(RESTART_STATE + "?")) return null;
        Bundle state = new Bundle();
        if (value.length() > 32768) return state;
        Uri uri = Uri.parse(value);
        if (!"hushsettings".equals(uri.getScheme()) || !"accordion".equals(uri.getAuthority())) return state;
        state.putStringArrayList("expanded", new ArrayList<>(uri.getQueryParameters("open")));
        for (String key : new String[]{"route", "query", "anchor", "homeAnchor"}) {
            String text = uri.getQueryParameter(key);
            state.putString(key, text == null ? "" : text);
        }
        for (String key : new String[]{"position", "offset", "homePosition", "homeOffset"}) {
            try {
                int number = Integer.parseInt(uri.getQueryParameter(key));
                state.putInt(key, Math.max(-10000, Math.min(10000, number)));
            } catch (NumberFormatException malformed) {
                // A malformed or older UI marker opens safely at the top; saved settings are separate.
                state.putInt(key, 0);
            }
        }
        // A marker from before the groups, or a malformed one, shows every group.
        try {
            state.putInt("group", Integer.parseInt(uri.getQueryParameter("group")));
        } catch (NumberFormatException malformed) {
            state.putInt("group", -1);
        }
        return state;
    }

    void close() {
        auditGeneration++;
        leftPage();
        source.unregisterDataSetObserver(changes);
        main.removeCallbacks(postedRebuild);
        rebuildPosted = false;
        main.removeCallbacks(endOfRestartTurn);
        restartShownThisTurn = false;
        AbstractPreferenceFragment.clearRestartFeedbackPresenter(restartFeedback);
        HeaderColumn column = column();
        if (column != null) column.listMoved = null;
    }

    /**
     * A change that waits for a restart was made or taken back: the restart row comes, goes or
     * counts again. The first change in a main-thread turn shows at once. An import notes every
     * restart-gated setting it changes in one turn, and a rebuild apiece re-ran search over every
     * row each time (about 110 ms a setting on an S22), so the rest of that turn's changes share
     * one rebuild on the next turn.
     */
    void restartChanged() {
        if (restartShownThisTurn) {
            rebuildSoon();
            return;
        }
        restartShownThisTurn = true;
        main.post(endOfRestartTurn);
        rebuild();
    }

    private void rebuildSoon() {
        if (rebuildPosted) return;
        rebuildPosted = true;
        main.post(postedRebuild);
    }

    private void rebuild() {
        if (rebuildPosted) {
            main.removeCallbacks(postedRebuild);
            rebuildPosted = false;
        }
        View first = list.getChildAt(0);
        Preference anchor = first != null && first.getTag() instanceof Preference
                ? (Preference) first.getTag() : pendingAnchor;
        int position = visible.indexOf(anchor);
        int offset = first == null ? pendingOffset : first.getTop();
        giveIcons();
        visible.clear();
        List<String> terms = SettingsSearch.terms(query);
        // Export and Import settings (#608), then Switches that are on (#353), sit above the
        // sections, on the main list and in search.
        Preference[] backup = {
                screen.findPreference(SettingsBackupPreference.keyFor(SettingsBackupPreference.EXPORT)),
                screen.findPreference(SettingsBackupPreference.keyFor(SettingsBackupPreference.IMPORT)),
        };
        Preference favorites = screen.findPreference(FavoriteSwitchesScreen.ROW);
        if (!terms.isEmpty()) {
            // Each typed word with the settings' words it stands for, "navbar" with Tab bar (SearchWords).
            String[][] needs = SearchWords.needs(terms);
            for (Preference row : backup) {
                if (row != null && SearchWords.holdsAll(needs, row.getTitle(), row.getSummary())) visible.add(row);
            }
            if (favorites != null && SearchWords.holdsAll(needs, favorites.getTitle(), favorites.getSummary()))
                visible.add(favorites);
            for (Section section : sections) {
                boolean headingAdded = false;
                CharSequence subheading = null;
                for (int i = 0; i < section.category.getPreferenceCount(); i++) {
                    Preference row = section.category.getPreference(i);
                    // A subheading names the rows under it, so "video quality" finds them, but isn't a result.
                    if (row instanceof SettingsRows.Subheading) {
                        subheading = row.getTitle();
                        continue;
                    }
                    if (!SearchWords.holdsAll(needs, section.category.getTitle(), section.alias, subheading,
                            row.getTitle(), row.getSummary(), TextUtils.join(" ", SettingsRows.aliases(row)))) continue;
                    if (!headingAdded) visible.add(section.category);
                    headingAdded = true;
                    visible.add(row);
                }
            }
            boolean supportAdded = false;
            for (Preference row : new Preference[]{report, restartNow, supportProject}) {
                if (row == restartNow && ReopenSettingsAfterRestart.changesWaiting(screen.getContext()) > 0) continue;
                if (!SearchWords.holdsAll(needs, support.getTitle(), row.getTitle(), row.getSummary())) continue;
                if (!supportAdded) visible.add(supportHeading);
                supportAdded = true;
                visible.add(row);
            }
            host.showResults(visible.size() - headings());
            if (visible.isEmpty()) visible.add(empty);
            else addPageStatus();
        } else {
            if (HushfacebookPause.isPaused() || HushfacebookPause.pausesNextStart(screen.getContext()))
                visible.add(screen.getPreference(0));
            // Only after an update that turned switches off, until it's opened: its own line under the card.
            Preference startsOff = screen.findPreference(StartsOffNote.KEY);
            if (startsOff != null) visible.add(startsOff);
            // Only in a build that lacks Restore screens on a re-signed install: its own line under the card.
            Preference restore = screen.findPreference(HushfacebookPreferenceFragment.MISSING_RESTORE_TRUST);
            if (restore != null) visible.add(restore);
            // Only while Facebook's images are coarser than the screen (#365): its own line under the card.
            Preference soft = screen.findPreference(HushfacebookPreferenceFragment.SOFT_ICONS);
            if (soft != null) visible.add(soft);
            // Only in a build that lacks another default patch: the card's own line under it.
            Preference missing = screen.findPreference(HushfacebookPreferenceFragment.MISSING_DEFAULTS);
            if (missing != null) visible.add(missing);
            for (Preference row : backup) if (row != null) visible.add(row);
            if (favorites != null) visible.add(favorites);
            boolean tiles = tiles();
            if (!listMode) {
                visible.add(strip);
                showChips(tiles);
            }
            if (tiles) showTiles();
            else showSectionRows();
            // Support closes the last group, so a group of its own leaves it off.
            boolean supportShown = listMode || shownGroup < 0 || shownGroup == CategoryGroups.HUSHFACEBOOK;
            if (supportShown) visible.add(listMode ? supportHeading : support);
            if (supportShown && (listMode || expanded.contains(SUPPORT))) {
                visible.add(helpHeading);
                visible.add(report);
                if (ReopenSettingsAfterRestart.changesWaiting(screen.getContext()) <= 0) visible.add(restartNow);
                visible.add(projectHeading);
                visible.add(supportProject);
            }
            visible.add(buildDetails);
        }
        addRestart();
        bindAction(host.pauseAction, HushfacebookPause.isPaused(), HushfacebookPause.pausesNextStart(screen.getContext()));
        host.pauseAction.setVisibility(query.isEmpty() ? View.VISIBLE : View.GONE);
        if (terms.isEmpty()) host.showResults(-1);
        notifyDataSetChanged();
        keepPlace(anchor, position, offset);
    }

    /** Each section of the group showing as its button, with an open one's rows under it, or in the list view every section's rows. */
    private void showSectionRows() {
        int lastGroup = -1;
        for (Section section : sections) {
            // The list view names each section over its rows, as search does, with no button to open.
            if (listMode && section.category.getPreferenceCount() == 0) continue;
            if (!listMode && shownGroup >= 0 && section.group != shownGroup) continue;
            // Every group showing: each one's name over its first section.
            if (!listMode && shownGroup < 0 && section.group != lastGroup) visible.add(labels[section.group]);
            lastGroup = section.group;
            visible.add(listMode ? section.category : section.link);
            if (listMode || expanded.contains(section.id)) {
                for (int i = 0; i < section.category.getPreferenceCount(); i++) visible.add(section.category.getPreference(i));
            }
        }
    }

    /**
     * The sections of the group showing as tiles in one row, and under them the open section's
     * heading and rows. The tiles stand in for the sections' buttons and the groups' names.
     */
    private void showTiles() {
        List<CategoryGrid.Tile> tiles = new ArrayList<>();
        for (Section section : sections) {
            if (shownGroup >= 0 && section.group != shownGroup) continue;
            tiles.add(new CategoryGrid.Tile(section.id, section.category.getTitle(), section.link.getSummary(),
                    section.icon, expanded.contains(section.id), fresh(section.link)));
        }
        grid.show(tiles);
        visible.add(grid);
        for (Section section : sections) {
            if (!expanded.contains(section.id) || shownGroup >= 0 && section.group != shownGroup) continue;
            visible.add(section.category);
            for (int i = 0; i < section.category.getPreferenceCount(); i++) visible.add(section.category.getPreference(i));
        }
    }

    /**
     * The strip's chips: with a section open, every section to swap to, and otherwise All and the
     * groups. Over [tiles], which offer every section already, always All and the groups.
     */
    private void showChips(boolean tiles) {
        Section open = null;
        for (Section section : sections) {
            if (!expanded.contains(section.id)) continue;
            open = section;
            break;
        }
        if (open == null || tiles) {
            List<Integer> groups = new ArrayList<>();
            for (int group = 0; group < CategoryGroups.COUNT; group++) groups.add(group);
            strip.showGroups(groups, shownGroup);
            return;
        }
        List<CategoryStrip.Chip> chips = new ArrayList<>();
        for (Section section : sections) {
            chips.add(new CategoryStrip.Chip(section.id, section.category.getTitle(), section.icon, fresh(section.link)));
        }
        strip.show(chips, open.id);
    }

    /**
     * The restart row, on whatever page is showing, while a change waits for a restart: under the
     * home page's status card or a page's pause line, and otherwise first. Its title counts the
     * changes a restart applies.
     */
    private void addRestart() {
        Context context = screen.getContext();
        int count = ReopenSettingsAfterRestart.changesWaiting(context);
        if (count <= 0) return;
        restart.setTitle(L10n.quantity(context, count, "Restart Facebook to apply this change",
                "Restart Facebook to apply %1$d changes", count));
        boolean underStatus = !visible.isEmpty()
                && (visible.get(0) == pageStatus || visible.get(0) == screen.getPreference(0));
        visible.add(underStatus ? 1 : 0, restart);
    }

    /** Keep the same control in view when notices or live download rows change above it. */
    private void keepPlace(Preference anchor, int position, int offset) {
        String pageWas = rebuiltPage;
        rebuiltPage = route + '\n' + query;
        if (!rebuiltPage.equals(pageWas) || anchor == null || position < 0) return;
        int next = visible.indexOf(anchor);
        // At the very top, allow a new notice to appear. A scrolled list retains its item and offset.
        if (next >= 0 && next != position && (position > 0 || offset < 0)) showAt(next, offset);
    }

    private int headings() {
        int count = 0;
        for (Preference item : visible) if (item instanceof PreferenceCategory) count++;
        return count;
    }

    /**
     * Starts a category or search page with a short line while Hushfacebook is paused or a pause
     * or its end waits for a restart, when the page shows a switch Pause reaches. On a paused start
     * the switches keep showing what was saved, which read as active without it. Nothing here
     * changes a saved choice. A restart owed for anything else is the restart row's to say.
     */
    private void addPageStatus() {
        Context context = screen.getContext();
        boolean paused = HushfacebookPause.isPaused();
        boolean nextPaused = HushfacebookPause.pausesNextStart(context);
        pageAction = (paused || nextPaused) && showsPausable();
        if (!pageAction) return;
        pageStatus.setTitle(paused ? L10n.t("Hushfacebook is paused") : L10n.t("Hushfacebook is on"));
        // Worded like the Pause switch: Debug logging, Lock Facebook and what was set when patching stay in.
        pageStatus.setSummary(paused == nextPaused
                ? L10n.t("Until you resume, every switch but Debug logging and Lock Facebook acts as if it "
                + "were off. Changes made when you patched stay in.")
                : paused ? L10n.t("Hushfacebook turns back on when Facebook restarts.")
                : L10n.t("Hushfacebook pauses when Facebook restarts."));
        pageStatus.setIcon(SettingsIcons.icon(context, paused ? SettingsIcons.PAUSE : SettingsIcons.PATCHED,
                paused ? palette().summary : palette().heading));
        visible.add(0, pageStatus);
    }

    /** Whether the page shows a setting Pause answers for, or the Pause switch itself. */
    private boolean showsPausable() {
        for (Preference row : visible) {
            Setting<?> setting = row.hasKey() ? Setting.getSettingFromPath(row.getKey()) : null;
            if (setting != null && (!setting.isKeptWhenPaused() || setting == BaseSettings.PAUSED)) return true;
        }
        return false;
    }

    private int originalPosition(Preference item) {
        for (int i = 0; i < source.getCount(); i++) if (source.getItem(i) == item) return i;
        return -1;
    }

    @Override public int getCount() { return visible.size(); }
    @Override public Preference getItem(int position) { return visible.get(position); }
    @Override public long getItemId(int position) { return System.identityHashCode(getItem(position)); }
    @Override public boolean hasStableIds() { return true; }
    @Override public boolean areAllItemsEnabled() { return false; }
    @Override public boolean isEnabled(int position) { return getItem(position).isEnabled() && getItem(position).isSelectable(); }
    // Preference creates several incompatible layouts. Never recycle one kind into another.
    @Override public int getItemViewType(int position) { return IGNORE_ITEM_VIEW_TYPE; }

    @Override public View getView(int position, View recycled, ViewGroup parent) {
        Preference item = getItem(position);
        View row = item.getView(null, parent);
        row.setTag(item);
        if (item == buildDetails) {
            row.setBackgroundColor(palette().background);
            row.setPaddingRelative(dp(16), dp(10), dp(16), dp(10));
            row.setMinimumHeight(0);
            TextView detail = row.findViewById(android.R.id.summary);
            detail.setTag(SettingsDialog.BUILD_DETAILS);
            detail.setTextSize(11);
            detail.setText(buildDetails.getSummary().toString().replace('\n', ' '));
            return row;
        }
        if (item == refocus) {
            refocus = null;
            // Posted from the new row, it runs after this layout has put the row in the window.
            row.post(() -> row.performAccessibilityAction(AccessibilityNodeInfo.ACTION_ACCESSIBILITY_FOCUS, null));
        }
        // A subheading is drawn on the page like a section title, over the cards it names. A group's
        // name, the chips and the tiles draw themselves, and each tile paints its own new-row dot.
        if (item == grid) return row;
        if (!(item instanceof SettingsRows.Subheading) && !(item instanceof PreferenceCategory)
                && item != strip && !(item instanceof CategoryGroups.Label)) {
            Object group = group(item);
            boolean first = position == 0 || group(getItem(position - 1)) != group;
            boolean last = position + 1 == getCount() || group(getItem(position + 1)) != group;
            palette().paintSurface(row, item, first, last, overview(item));
        }
        if (item == restart) palette().paintRestartBar(row);
        String sectionId = headerId(item);
        if (sectionId != null) bindHeader(row, item, sectionId);
        NewRowDots.paint(row, fresh(item), palette().accent);
        // The red "!" and last line on a switch Meta can see, painted on the row only, so search
        // still reads the switch's own summary.
        MetaSees.paint(row, item, palette());
        // A switch's description behind its "i", when that look is on. A search shows it, so a row
        // found by a word of it shows that word, and so does a greyed-out switch, whose line says why.
        if (item instanceof TwoStatePreference) {
            DescriptionInfo.bind(row, query.isEmpty() && item.isEnabled() ? item.getSummary() : null, page::show);
        }
        if (item == screen.getPreference(0)) {
            TextView title = row.findViewById(android.R.id.title);
            if (title != null) title.setTypeface(android.graphics.Typeface.create("sans-serif-medium", 0));
        }
        if (item == screen.getPreference(0)) bindStatus(row);
        if (item == pageStatus && pageAction) {
            bindAction(row, HushfacebookPause.isPaused(), HushfacebookPause.pausesNextStart(screen.getContext()));
        }
        if (item == screen.getPreference(0)) styleBuildDetails(row);
        return row;
    }

    private void bindHeader(View row, Preference item, String id) {
        boolean open = expanded.contains(id);
        row.setAccessibilityHeading(true);
        // Below Android 11 TalkBack offers Expand or Collapse instead.
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) row.setStateDescription(L10n.t(open ? "Expanded" : "Collapsed"));
        View arrow = row.findViewWithTag(ScreenColors.CHEVRON);
        if (arrow != null) {
            boolean rtl = L10n.rightToLeft(row.getContext());
            arrow.setRotation((open ? -90 : 90) * (rtl ? -1 : 1));
        }
        TextView title = row.findViewById(android.R.id.title);
        if (title != null && open) title.setTextColor(palette().heading);
        row.setAccessibilityDelegate(new SettingsRows.RowSemantics(item, Button.class) {
            @Override public void onInitializeAccessibilityNodeInfo(View host, AccessibilityNodeInfo info) {
                super.onInitializeAccessibilityNodeInfo(host, info);
                boolean shown = expanded.contains(id);
                info.setHeading(true);
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) info.setStateDescription(L10n.t(shown ? "Expanded" : "Collapsed"));
                info.addAction(shown ? AccessibilityNodeInfo.AccessibilityAction.ACTION_COLLAPSE
                        : AccessibilityNodeInfo.AccessibilityAction.ACTION_EXPAND);
            }

            @Override public boolean performAccessibilityAction(View host, int action, Bundle arguments) {
                if (action == AccessibilityNodeInfo.ACTION_EXPAND || action == AccessibilityNodeInfo.ACTION_COLLAPSE) {
                    setExpanded(id, action == AccessibilityNodeInfo.ACTION_EXPAND);
                    return true;
                }
                return super.performAccessibilityAction(host, action, arguments);
            }
        });
    }

    /** Keep provenance visible without giving it the weight of the current running state. */
    private void styleBuildDetails(View row) {
        TextView summary = row.findViewById(android.R.id.summary);
        if (summary == null) return;
        String value = summary.getText().toString();
        String detail = HushfacebookPreferenceFragment.overviewBuildDetails();
        int start = value.indexOf(detail);
        if (start < 0) return;
        summary.setText(value.substring(0, start).trim());
    }

    private void bindStatus(View row) {
        boolean nextPaused = HushfacebookPause.pausesNextStart(screen.getContext());
        boolean paused = HushfacebookPause.isPaused();
        // A pause waiting on a restart keeps the title "Hushfacebook is on"; its line says the rest.
        TextView summary = row.findViewById(android.R.id.summary);
        String build = "\n" + HushfacebookPreferenceFragment.overviewBuildDetails();
        if (!paused && !nextPaused && ReleaseCheck.statusLine() == null) {
            summary.setText(L10n.t("Your controls are active.") + build);
        } else if (paused && nextPaused && HushfacebookPause.reason() == HushfacebookPause.Reason.SWITCH
                && !markerLeft()) {
            // A marker Resume couldn't remove keeps the card's own line, which says what to do.
            summary.setText(L10n.t("Tap Resume, then restart Facebook.") + build);
        }
        bindAction(row, paused, nextPaused);
    }

    /**
     * Pause, Resume or Undo in [row], whichever changes the next start. The list keeps its place,
     * so the page the button is on stays where it was.
     */
    private void bindAction(View row, boolean paused, boolean nextPaused) {
        ViewGroup frame = row.findViewById(android.R.id.widget_frame);
        if (frame != null) frame.removeAllViews();
        Button action = row instanceof Button ? (Button) row : new Button(screen.getContext());
        action.setText(paused != nextPaused ? L10n.t("Undo") : nextPaused ? L10n.t("Resume") : L10n.t("Pause"));
        action.setAllCaps(false);
        action.setTextSize(14);
        action.setTextColor(palette().heading);
        palette().outlineAction(action);
        action.setMinWidth(dp(48));
        action.setMinHeight(dp(48));
        action.setMinimumWidth(dp(48));
        action.setMinimumHeight(dp(48));
        action.setOnClickListener(ignored -> {
            if (nextPaused) {
                page.resumeFromOverview();
            } else {
                Preference pause = page.findPreference(BaseSettings.PAUSED.key);
                if (pause instanceof SwitchPreference) ((SwitchPreference) pause).setChecked(!nextPaused);
            }
            rebuild();
        });
        if (row == action) return;
        // From one and a half times the text size, a button beside the text leaves the name too
        // little room and it breaks inside the word. Keep the action before long recovery advice.
        TextView summary = row.findViewById(android.R.id.summary);
        if (screen.getContext().getResources().getConfiguration().fontScale >= 1.5f
                && summary != null && summary.getParent() instanceof android.widget.RelativeLayout) {
            android.widget.RelativeLayout.LayoutParams place = new android.widget.RelativeLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            place.addRule(android.widget.RelativeLayout.BELOW, android.R.id.title);
            place.addRule(android.widget.RelativeLayout.ALIGN_PARENT_START);
            ViewGroup column = (ViewGroup) summary.getParent();
            View earlier = column.findViewWithTag(STATUS_ACTION);
            if (earlier != null) column.removeView(earlier);
            action.setTag(STATUS_ACTION);
            action.setId(View.generateViewId());
            column.addView(action, place);
            android.widget.RelativeLayout.LayoutParams detail = (android.widget.RelativeLayout.LayoutParams) summary.getLayoutParams();
            detail.addRule(android.widget.RelativeLayout.BELOW, action.getId());
            summary.setLayoutParams(detail);
            frame.setVisibility(View.GONE);
            return;
        }
        frame.addView(action, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        frame.setVisibility(View.VISIBLE);
    }

    private boolean markerLeft() {
        return HushfacebookPause.presentMarker(screen.getContext()) != null;
    }

    private int dp(int value) { return Math.round(value * screen.getContext().getResources().getDisplayMetrics().density); }

    Object group(Preference item) {
        if (item == screen.getPreference(0) || item == restart || item == buildDetails) return item;
        if (item == strip || item == grid || item instanceof CategoryGroups.Label) return item;
        if (headerId(item) != null || item instanceof SettingsRows.Subheading) return item;
        if (item == report || item == restartNow || item == supportProject) return support;
        // A section's rows share one card, which a subheading inside it closes and opens again.
        if (item.getParent() != null) return item.getParent();
        return sections;
    }

    /**
     * Whether [item] is drawn edge to edge as a row of the page itself (a section's button, the
     * status card, a notice) rather than in a section's inset card. Support's own rows belong to
     * no section and still sit in its card.
     */
    private boolean overview(Preference item) {
        return !(item.getParent() instanceof PreferenceCategory)
                && item != report && item != restartNow && item != supportProject;
    }

    /**
     * Gives every row of every section the icon it leads with: its own, one its key's words call
     * for, or its section's. Rows a page adds later get theirs at the next rebuild.
     */
    private void giveIcons() {
        Context context = screen.getContext();
        for (Section section : sections) {
            for (int i = 0; i < section.category.getPreferenceCount(); i++) {
                Preference row = section.category.getPreference(i);
                if (row instanceof SettingsRows.Subheading || row instanceof PreferenceCategory || row.getIcon() != null) continue;
                row.setIcon(SettingsIcons.icon(context, SettingsIcons.forKey(row.getKey(), section.icon), palette().heading));
            }
        }
    }

    private static ScreenColors palette() { return ScreenColors.current(); }

    private static final class Section {
        /** Its CategoryGroups group. */
        final int group;
        final String id;
        final PreferenceCategory category;
        final Preference link;
        /** The section's icon, which a row of it with none of its own and no telling word leads with. */
        final String icon;
        /** The section's earlier name, which search still finds it by, or null. */
        @Nullable final CharSequence alias;
        Section(int group, String id, PreferenceCategory category, Preference link, String icon, @Nullable CharSequence alias) {
            this.group = group;
            this.id = id;
            this.category = category;
            this.link = link;
            this.icon = icon;
            this.alias = alias;
        }
    }
}
