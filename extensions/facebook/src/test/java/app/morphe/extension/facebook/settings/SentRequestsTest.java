/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.extension.facebook.settings;

import app.morphe.extension.shared.diagnostics.HookStatus;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import android.app.AlertDialog;
import android.content.Context;
import android.content.DialogInterface;
import android.content.SharedPreferences;
import android.os.Looper;
import android.view.View;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.recyclerview.widget.RecyclerView;

import com.facebook.katana.immersiveactivity.ImmersiveActivity;
import com.facebook.litho.ComponentHost;

import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.Shadows;
import org.robolectric.android.controller.ActivityController;
import org.robolectric.annotation.Config;
import org.robolectric.shadows.ShadowAlertDialog;
import org.robolectric.shadows.ShadowLooper;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Calendar;
import java.util.List;
import java.util.concurrent.TimeUnit;

import app.morphe.extension.facebook.profile.BulkDelete;
import app.morphe.extension.shared.SettingsContextRule;
import app.morphe.extension.shared.settings.BooleanSetting;
import app.morphe.extension.shared.settings.HushfacebookPause;
import app.morphe.extension.shared.settings.PauseForTests;
import app.morphe.extension.shared.settings.Setting;

/** #746. The only click listeners in this screen write to a test list. */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 30)
public class SentRequestsTest {
    @Rule public final SettingsContextRule settingsContext = new SettingsContextRule();

    private static final String KEY = "hushfacebook_cancel_sent_requests";
    private final SettingsEntry.OpenWhenResumed watcher = new SettingsEntry.OpenWhenResumed();
    private final List<String> taps = new ArrayList<>();
    private ActivityController<ImmersiveActivity> window;
    private ImmersiveActivity activity;
    private LinearLayout page;
    private BooleanSetting enabled;

    @Before public void start() {
        Settings.BLOCKED_LIST_COUNT.get();
        enabled = (BooleanSetting) Setting.getSettingFromPath(KEY);
        assertNotNull("there is no sent request picker", enabled);
        assertFalse(enabled.get());
        enabled.save(true);
    }

    @After public void restore() {
        if (activity != null) watcher.onActivityPaused(activity);
        if (window != null) window.pause().stop().destroy();
        PauseForTests.resume();
        if (enabled != null) enabled.resetToDefault();
    }

    private void screen(String title) {
        window = Robolectric.buildActivity(ImmersiveActivity.class).setup();
        activity = window.get();
        activity.getIntent().putExtra("route_name", "outgoing_friend_requests_list");
        page = new LinearLayout(activity);
        page.setOrientation(LinearLayout.VERTICAL);
        TextView header = new TextView(activity);
        header.setText(title);
        page.addView(header);
        activity.setContentView(page);
    }

    private Button row(String name, String action) {
        LinearLayout row = new LinearLayout(activity);
        TextView label = new TextView(activity);
        label.setText(name);
        row.addView(label);
        Button button = new Button(activity);
        button.setText(action);
        button.setOnClickListener(v -> {
            taps.add(name);
            v.setEnabled(false);
        });
        row.addView(button);
        page.addView(row);
        return button;
    }

    private View show() {
        ShadowLooper.idleMainLooper();
        window.windowFocusChanged(true);
        watcher.onActivityResumed(activity);
        ShadowLooper.idleMainLooper();
        return activity.getWindow().getDecorView().findViewWithTag(KEY);
    }

    private AlertDialog review() {
        View open = show();
        assertNotNull(open);
        open.performClick();
        AlertDialog dialog = ShadowAlertDialog.getLatestAlertDialog();
        assertNotNull(dialog);
        assertTrue(dialog.isShowing());
        assertTrue(taps.isEmpty());
        return dialog;
    }

    private void startAll() {
        AlertDialog dialog = review();
        dialog.getButton(DialogInterface.BUTTON_NEUTRAL).performClick();
        assertTrue(taps.isEmpty());
        dialog.getButton(DialogInterface.BUTTON_POSITIVE).performClick();
        ShadowLooper.idleMainLooper();
        window.windowFocusChanged(true);
    }

    private void waitMs(long delay) {
        Shadows.shadowOf(Looper.getMainLooper()).idleFor(delay, TimeUnit.MILLISECONDS);
    }

    @Test public void reviewOnlyCancelsChosenVisibleRequests() {
        screen("Sent requests");
        row("Alpha", "Cancel request");
        row("Beta", "Cancel request");
        row("Invisible", "Cancel request").setVisibility(View.GONE);
        AlertDialog dialog = review();
        assertEquals(2, dialog.getListView().getCount());
        dialog.getListView().setItemChecked(1, true);
        dialog.getButton(DialogInterface.BUTTON_POSITIVE).performClick();
        ShadowLooper.idleMainLooper();
        window.windowFocusChanged(true);
        waitMs(2 * BulkDelete.PACE_MS);
        assertEquals(Arrays.asList("Beta"), taps);
    }

    @Test public void selectAllIsPacedAndStopCancelsTheNextTap() {
        screen("Sent friend requests");
        row("Alpha", "Cancel");
        row("Beta", "Cancel");
        startAll();
        waitMs(BulkDelete.PACE_MS - 1);
        assertTrue(taps.isEmpty());
        waitMs(1);
        assertEquals(Arrays.asList("Alpha"), taps);
        activity.getWindow().getDecorView().findViewWithTag(KEY).performClick();
        waitMs(BulkDelete.PACE_MS);
        assertEquals(Arrays.asList("Alpha"), taps);
    }

    @Test public void recycledRowsAreNeverFollowedByPosition() {
        screen("Sent requests");
        row("Alpha", "Cancel request");
        Button next = row("Beta", "Cancel request");
        startAll();
        waitMs(BulkDelete.PACE_MS);
        ((TextView) ((LinearLayout) next.getParent()).getChildAt(0)).setText("Gamma");
        waitMs(2 * BulkDelete.PACE_MS);
        assertEquals(Arrays.asList("Alpha"), taps);
    }

    @Test public void changingTheActionStopsBeforeAnyClick() {
        screen("Sent requests");
        Button first = row("Alpha", "Cancel request");
        row("Beta", "Cancel request");
        startAll();
        first.setText("Add friend");
        waitMs(3 * BulkDelete.PACE_MS);
        assertTrue(taps.isEmpty());
    }

    @Test public void leavingTheScreenStopsTheRun() {
        screen("Sent requests");
        row("Alpha", "Cancel request");
        startAll();
        watcher.onActivityPaused(activity);
        waitMs(2 * BulkDelete.PACE_MS);
        assertTrue(taps.isEmpty());
    }

    @Test public void pausingTheAppStopsTheRun() {
        screen("Sent requests");
        row("Alpha", "Cancel request");
        startAll();
        PauseForTests.pause(HushfacebookPause.Reason.SWITCH);
        waitMs(2 * BulkDelete.PACE_MS);
        assertTrue(taps.isEmpty());
    }

    @Test public void suggestionsBesideAnOutgoingRequestAreNotAnOutgoingList() {
        screen("Sent requests");
        row("Alpha", "Cancel request");
        row("Beta", "Add friend");
        assertNull(show());
    }

    @Test public void anIncomingPageOffersNoPicker() {
        screen("Friend requests");
        row("Alpha", "Cancel request");
        row("Beta", "Confirm");
        assertNull(show());
    }

    @Test public void duplicateNamesAreAmbiguous() {
        screen("Sent requests");
        row("Alpha", "Cancel request");
        row("Alpha", "Cancel request");
        assertNull(show());
    }

    @Test public void sentListCancellationsRequireSelectionAndPositiveReview() {
        screen("Sent requests");
        row("Alpha", "Cancel request");
        AlertDialog dialog = review();
        dialog.getButton(DialogInterface.BUTTON_NEUTRAL).performClick();
        dialog.getButton(DialogInterface.BUTTON_NEGATIVE).performClick();
        waitMs(2 * BulkDelete.PACE_MS);
        assertTrue(taps.isEmpty());
    }

    @Test public void aStaleReviewCannotCancelOnAnotherRoute() {
        screen("Sent requests");
        row("Alpha", "Cancel request");
        AlertDialog dialog = review();
        dialog.getButton(DialogInterface.BUTTON_NEUTRAL).performClick();
        activity.getIntent().putExtra("route_name", "incoming_friend_requests_list");
        dialog.getButton(DialogInterface.BUTTON_POSITIVE).performClick();
        ShadowLooper.idleMainLooper();
        window.windowFocusChanged(true);
        waitMs(2 * BulkDelete.PACE_MS);
        assertTrue(taps.isEmpty());
    }

    @Test public void dayLimitAppliesEvenWhenMoreWereSelected() {
        screen("Sent requests");
        row("Alpha", "Cancel request");
        row("Beta", "Cancel request");
        Calendar now = Calendar.getInstance();
        long day = now.get(Calendar.YEAR) * 10_000L
                + (now.get(Calendar.MONTH) + 1) * 100L + now.get(Calendar.DAY_OF_MONTH);
        SharedPreferences tally = activity.getSharedPreferences("hushfacebook_sent_requests", 0);
        tally.edit().putLong("day", day).putInt("count", BulkDelete.DEFAULT_CAP - 1).apply();
        try {
            startAll();
            waitMs(3 * BulkDelete.PACE_MS);
            assertEquals(Arrays.asList("Alpha"), taps);
            assertEquals(BulkDelete.DEFAULT_CAP, tally.getInt("count", 0));
        } finally {
            tally.edit().clear().apply();
        }
    }

    @Test public void everyVisibleSelectedRequestHasItsOwnDelay() {
        screen("Sent requests");
        row("Alpha", "Cancel request");
        row("Beta", "Cancel request");
        startAll();
        waitMs(2 * BulkDelete.PACE_MS - 1);
        assertEquals(Arrays.asList("Alpha"), taps);
        waitMs(1);
        assertEquals(Arrays.asList("Alpha", "Beta"), taps);
    }

    @Test public void aReboundNamesakeNeedsAFreshReview() {
        screen("Sent requests");
        Button button = row("Alpha", "Cancel request");
        startAll();
        TextView name = (TextView) ((LinearLayout) button.getParent()).getChildAt(0);
        name.setText("Alpha");
        button.setOnClickListener(v -> taps.add("Another Alpha"));
        waitMs(BulkDelete.PACE_MS);
        assertTrue(taps.isEmpty());
    }

    @Test public void aCoveredRecipientCannotBeCanceled() {
        screen("Sent requests");
        row("Alpha", "Cancel request");
        startAll();
        View cover = new View(activity);
        cover.setBackgroundColor(android.graphics.Color.BLACK);
        activity.addContentView(cover, new android.widget.FrameLayout.LayoutParams(-1, 350));
        waitMs(BulkDelete.PACE_MS);
        assertTrue(taps.isEmpty());
    }

    @Test public void theLastReviewedCancelStillRunsWhenTheFirstButtonDisablesItself() {
        screen("Sent friend requests");
        row("Alpha", "Cancel");
        row("Beta", "Cancel");
        startAll();
        waitMs(BulkDelete.PACE_MS);
        assertEquals(Arrays.asList("Alpha"), taps);
        waitMs(BulkDelete.PACE_MS);
        assertEquals(Arrays.asList("Alpha", "Beta"), taps);
    }

    @Test public void aDescriptionAloneCannotEstablishAStableRecipient() {
        screen("Sent requests");
        Button button = row("Alpha", "Cancel request");
        LinearLayout parent = (LinearLayout) button.getParent();
        parent.removeViewAt(0);
        View picture = new View(activity);
        picture.setContentDescription("Alpha");
        parent.addView(picture, 0, new LinearLayout.LayoutParams(72, 32));
        assertNull(show());
    }

    @Test public void aSearchPanelsCancelButtonIsNotASentRequest() {
        screen("Sent requests");
        row("Search", "Cancel");
        assertNull(show());
    }

    /** A Litho host: it draws its text itself and lists it, with no TextView inside. */
    public static final class DrawnHost extends ComponentHost {
        List<Object> texts = new ArrayList<>();

        public DrawnHost(Context context) {
            super(context);
        }

        public List<Object> getTextContent() {
            return texts;
        }
    }

    private DrawnHost host(FrameLayout parent, int left, int top, int width, int height, Object... texts) {
        DrawnHost host = new DrawnHost(activity);
        host.texts.addAll(Arrays.asList(texts));
        FrameLayout.LayoutParams place = new FrameLayout.LayoutParams(width, height);
        place.leftMargin = left;
        place.topMargin = top;
        parent.addView(host, place);
        return host;
    }

    /** #772: 591's rows, drawn by Litho in a list, under a layer of Facebook's that shows nothing. */
    @Test public void rowsFacebookDrawsItselfAreReviewedAndCanceled() {
        screen("Sent requests");
        activity.getIntent().removeExtra("route_name");
        RecyclerView list = new RecyclerView(activity, true);
        page.addView(list, new LinearLayout.LayoutParams(-1, 300));
        int top = 0;
        for (String name : new String[] {"Alpha", "Beta"}) {
            DrawnHost row = host(list, 0, top, 300, 80);
            top += 80;
            row.setContentDescription("View " + name + "'s profile");
            row.setOnClickListener(v -> taps.add("opened " + name));
            host(row, 60, 5, 120, 20, name);
            host(row, 60, 30, 120, 20, "3 mutual friends");
            DrawnHost cancel = host(row, 200, 10, 90, 40, "Cancel");
            cancel.setOnClickListener(v -> {
                taps.add(name);
                cancel.texts = Arrays.asList("Add friend");
            });
        }
        activity.addContentView(new FrameLayout(activity), new FrameLayout.LayoutParams(-1, -1));
        startAll();
        waitMs(2 * BulkDelete.PACE_MS);
        assertEquals(Arrays.asList("Alpha", "Beta"), taps);
    }

    @Test public void unknownCancelButtonsDoNotQualify() {
        screen("Sent requests");
        activity.getIntent().removeExtra("route_name");
        row("Alpha", "Cancel");
        assertNull(show());
    }

    /** #772: the form of Sent requests this account got, in the words the report uses. */
    @Test public void theReportSaysWhichFormOfSentRequestsThisAccountGot() {
        HookStatus.forgetScreenForms();
        try {
            screen("Sent requests");
            row("Alpha", "Cancel request");
            assertNotNull(show());
            assertEquals("plain rows", HookStatus.screenForms(FamilyNames.SCREEN_SENT_REQUESTS));
        } finally {
            HookStatus.forgetScreenForms();
        }
    }

    /** Pass 9: a visit to a page with no requests says so once it ends that way, and one that loads rows doesn't. */
    @Test public void aVisitThatListsNoRequestsSaysNoneListed() {
        HookStatus.forgetScreenForms();
        try {
            screen("Sent requests");
            TextView none = new TextView(activity);
            none.setText("No sent requests");
            page.addView(none);
            Button suggestions = new Button(activity);
            suggestions.setText("See friend suggestions");
            suggestions.setOnClickListener(v -> taps.add("suggestions"));
            page.addView(suggestions);
            assertNull(show());
            assertEquals("a page still loading looks the same", "", HookStatus.screenForms(FamilyNames.SCREEN_SENT_REQUESTS));
            watcher.onActivityPaused(activity);
            assertEquals("none listed", HookStatus.screenForms(FamilyNames.SCREEN_SENT_REQUESTS));
            window.pause().stop().destroy();

            HookStatus.forgetScreenForms();
            screen("Sent requests");
            assertNull(show());
            row("Alpha", "Cancel request");
            ShadowLooper.idleMainLooper();
            activity.findViewById(android.R.id.content).getViewTreeObserver().dispatchOnGlobalLayout();
            assertNotNull(activity.getWindow().getDecorView().findViewWithTag(KEY));
            watcher.onActivityPaused(activity);
            assertEquals("plain rows", HookStatus.screenForms(FamilyNames.SCREEN_SENT_REQUESTS));
            assertTrue(taps.isEmpty());
        } finally {
            HookStatus.forgetScreenForms();
        }
    }

    @Test public void drawnRowsAndRowsNotRecognizedHaveTheirWords() {
        HookStatus.forgetScreenForms();
        try {
            screen("Sent requests");
            activity.getIntent().removeExtra("route_name");
            row("Alpha", "Cancel");
            assertNull(show());
            assertEquals("unknown", HookStatus.screenForms(FamilyNames.SCREEN_SENT_REQUESTS));
            watcher.onActivityPaused(activity);
            window.pause().stop().destroy();
            screen("Sent requests");
            activity.getIntent().removeExtra("route_name");
            RecyclerView list = new RecyclerView(activity, true);
            page.addView(list, new LinearLayout.LayoutParams(-1, 300));
            DrawnHost row = host(list, 0, 0, 300, 80);
            row.setContentDescription("View Alpha's profile");
            row.setOnClickListener(v -> taps.add("opened Alpha"));
            host(row, 60, 5, 120, 20, "Alpha");
            host(row, 60, 30, 120, 20, "3 mutual friends");
            DrawnHost cancel = host(row, 200, 10, 90, 40, "Cancel");
            cancel.setOnClickListener(v -> taps.add("Alpha"));
            activity.addContentView(new FrameLayout(activity), new FrameLayout.LayoutParams(-1, -1));
            assertNotNull(show());
            assertEquals("drawn rows", HookStatus.screenForms(FamilyNames.SCREEN_SENT_REQUESTS));
        } finally {
            HookStatus.forgetScreenForms();
        }
    }
}
