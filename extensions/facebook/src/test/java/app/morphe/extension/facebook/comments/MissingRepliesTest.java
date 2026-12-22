/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.extension.facebook.comments;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import android.app.Activity;

import com.facebook.graphql.model.GraphQLComment;

import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.android.controller.ActivityController;
import org.robolectric.annotation.Config;
import org.robolectric.shadows.ShadowLooper;
import org.robolectric.shadows.ShadowToast;

import java.io.IOException;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.TimeUnit;

import app.morphe.extension.facebook.misc.SignedOutProfileForTests;
import app.morphe.extension.facebook.settings.Settings;
import app.morphe.extension.facebook.settings.SignedOutPageForTests;
import app.morphe.extension.shared.SettingsContextRule;
import app.morphe.extension.shared.diagnostics.HookStatus;
import app.morphe.extension.shared.settings.HushfacebookPause;
import app.morphe.extension.shared.settings.PauseForTests;

/**
 * Open missing replies on the web (D#336): a tap on View replies that Facebook answers with nothing
 * goes on to the comment on Facebook's website, signed out. An answer with replies, a thread nobody tapped,
 * a request still on its way or one that failed open nothing, and so does the switch off or a pause.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 30)
public class MissingRepliesTest {
    private static final String PATH = "node,feedback,replies,page";
    /** "comment:111_222" in Base64, as Facebook's ids are. */
    private static final String ID = "Y29tbWVudDoxMTFfMjIy";

    /** The loader's state and where its answer came from, by the names Facebook keeps. */
    public enum LoaderState { INITIAL_STATE, DOWNLOADING_STATE, IDLE_STATE, DOWNLOAD_ERROR }
    public enum Origin { UNSET, FROM_NETWORK, FROM_LOCAL_CACHE, FROM_LOCAL_STALE_CACHE }

    /** The feed props a section keeps its comment in. */
    static final class Props {
        final Object model;
        Props(Object model) {
            this.model = model;
        }
    }

    /** A comment's section, or its open thread's. */
    static final class Section {
        final Object props;
        final Object story = new Props("a story");
        final int depth = 1;
        Section(Object comment) {
            props = new Props(comment);
        }
    }

    public static final class Page {
        public final List<?> list;
        public final boolean hasNextPage;
        Page(List<?> list, boolean more) {
            this.list = list;
            hasNextPage = more;
        }
    }

    /** The answer and the models under it, each a call away; null where the server left one out. */
    public static final class Model {
        private final Object next;
        Model(Object next) {
            this.next = next;
        }
        public Object node() { return next; }
        public Object feedback() { return next; }
        public Object replies() { return next; }
        public Object page() { return next; }
    }

    /** What the loader hands over. */
    static final class Data {
        final Origin origin;
        final LoaderState state;
        final Object extra = new Object();
        final Object answer;
        final Throwable error;
        Data(LoaderState state, Origin origin, Object answer, Throwable error) {
            this.state = state;
            this.origin = origin;
            this.answer = answer;
            this.error = error;
        }
    }

    @Rule public final SettingsContextRule settingsContext = new SettingsContextRule();

    private static final String PAGE = "https://m.facebook.com/111?comment_id=222";

    private final GraphQLComment comment = comment(ID);
    private ActivityController<Activity> screen;

    @Before
    public void start() {
        HookStatus.clear();
        MissingReplies.forgetForTests();
        Settings.MISSING_REPLIES_ON_WEB.save(true);
        SignedOutProfileForTests.installWebView();
        ShadowToast.reset();
        screen = Robolectric.buildActivity(Activity.class).setup().visible();
        CommentSheetOptions.shown(screen.get());
    }

    @After
    public void restore() {
        PauseForTests.resume();
        Settings.MISSING_REPLIES_ON_WEB.resetToDefault();
        Settings.OPEN_REPLY_THREADS.resetToDefault();
        MissingReplies.forgetForTests();
        SignedOutProfileForTests.removeWebView();
        CommentSheetOptions.shown(null);
        screen.close();
    }

    private static GraphQLComment comment(String id) {
        GraphQLComment comment = new GraphQLComment("hello");
        comment.with("id", id);
        return comment;
    }

    private static Object answer(int replies, boolean more) {
        return new Model(new Model(new Model(new Model(
                new Page(Collections.nCopies(replies, "a reply"), more)))));
    }

    private void answered(LoaderState state, Origin origin, Object answer) {
        MissingReplies.threadAnswered(new Section(comment), new Data(state, origin, answer, null), PATH);
        ShadowLooper.idleMainLooper();
    }

    /** The address of the page that opened over the screen in front, closing it, or null when none did. */
    private String opened() {
        return SignedOutPageForTests.takeOpened(screen.get());
    }

    @Test
    public void aTapFacebookAnswersWithNothingOpensTheCommentOnTheWeb() {
        MissingReplies.threadTapped(new Section(comment));
        answered(LoaderState.INITIAL_STATE, Origin.UNSET, null);
        answered(LoaderState.IDLE_STATE, Origin.FROM_LOCAL_CACHE, answer(0, false));
        assertNull("opened before the server answered", opened());

        answered(LoaderState.IDLE_STATE, Origin.FROM_NETWORK, answer(0, false));
        assertEquals(PAGE, opened());
        assertEquals("Facebook sent no replies. Opened on the web.", ShadowToast.getTextOfLatestToast());

        answered(LoaderState.IDLE_STATE, Origin.FROM_NETWORK, answer(0, false));
        assertNull("the same answer laid out again opened it twice", opened());
        ShadowLooper.idleMainLooper(MissingReplies.REQUEST_WAIT_MS, TimeUnit.MILLISECONDS);
        assertNull("the wait after the tap opened it again", opened());
    }

    /** A comment sent without its token: the tap is the last anyone hears of it. */
    @Test
    public void aTapFacebookAsksNothingForOpensItToo() {
        MissingReplies.threadTapped(new Section(comment));
        ShadowLooper.idleMainLooper(MissingReplies.REQUEST_WAIT_MS - 1, TimeUnit.MILLISECONDS);
        assertNull(opened());
        ShadowLooper.idleMainLooper(1, TimeUnit.MILLISECONDS);
        assertEquals(PAGE, opened());
    }

    @Test
    public void repliesAWaitOrAFailureOpenNothing() {
        for (Data data : Arrays.asList(
                new Data(LoaderState.IDLE_STATE, Origin.FROM_NETWORK, answer(3, false), null),
                new Data(LoaderState.IDLE_STATE, Origin.FROM_NETWORK, answer(0, true), null),
                new Data(LoaderState.DOWNLOADING_STATE, Origin.UNSET, null, null),
                new Data(LoaderState.DOWNLOAD_ERROR, Origin.UNSET, null, new IOException("offline")))) {
            MissingReplies.threadTapped(new Section(comment));
            MissingReplies.threadAnswered(new Section(comment), data, PATH);
            ShadowLooper.idleMainLooper(MissingReplies.REQUEST_WAIT_MS, TimeUnit.MILLISECONDS);
            assertNull("opened on " + data.state, opened());
            MissingReplies.forgetForTests();
        }
    }

    /** An answer that stops short of its replies is as empty as one with an empty page. */
    @Test
    public void anAnswerCutShortCountsAsEmpty() {
        MissingReplies.threadTapped(new Section(comment));
        answered(LoaderState.IDLE_STATE, Origin.FROM_NETWORK, new Model(new Model(null)));
        assertEquals(PAGE, opened());
    }

    /** Without a profile of its own the page would load as the reader, and Facebook sends that back to the app. */
    @Test
    public void aWebViewWithoutProfilesIsNamedInstead() {
        SignedOutProfileForTests.installOldWebView();
        MissingReplies.threadTapped(new Section(comment));
        answered(LoaderState.IDLE_STATE, Origin.FROM_NETWORK, answer(0, false));
        assertNull(opened());
        assertEquals("No replies. Update Android System WebView.", ShadowToast.getTextOfLatestToast());
    }

    /** The reader has left Facebook's screens by the time the answer comes. */
    @Test
    public void withNoScreenInFrontNothingOpens() {
        CommentSheetOptions.shown(null);
        MissingReplies.threadTapped(new Section(comment));
        answered(LoaderState.IDLE_STATE, Origin.FROM_NETWORK, answer(0, false));
        assertNull(opened());
        assertNull(ShadowToast.getTextOfLatestToast());
    }

    @Test
    public void aThreadNobodyTappedOpensNothing() {
        answered(LoaderState.IDLE_STATE, Origin.FROM_NETWORK, answer(0, false));
        assertNull(opened());

        MissingReplies.threadTapped(new Section(comment("Y29tbWVudDoxMTFfMzMz")));
        answered(LoaderState.IDLE_STATE, Origin.FROM_NETWORK, answer(0, false));
        assertNull("another comment's empty thread opened the tapped one", opened());
    }

    /** Open every reply thread would take the row away, so a thread that came back empty starts closed. */
    @Test
    public void aThreadThatCameBackEmptyKeepsItsRow() {
        Settings.OPEN_REPLY_THREADS.save(true);
        MissingReplies.threadStarts(new Section(comment));
        assertTrue(CommentSheetOptions.openReplyThreads(false));

        answered(LoaderState.IDLE_STATE, Origin.FROM_NETWORK, answer(0, false));
        MissingReplies.threadStarts(new Section(comment));
        assertFalse("its View replies row was gone", CommentSheetOptions.openReplyThreads(false));
        assertTrue("another comment's thread stayed closed", CommentSheetOptions.openReplyThreads(false));

        Settings.MISSING_REPLIES_ON_WEB.save(false);
        MissingReplies.threadStarts(new Section(comment));
        assertTrue("off, it stayed closed", CommentSheetOptions.openReplyThreads(false));
    }

    @Test
    public void offOrPausedNothingOpens() {
        Settings.MISSING_REPLIES_ON_WEB.save(false);
        MissingReplies.threadTapped(new Section(comment));
        answered(LoaderState.IDLE_STATE, Origin.FROM_NETWORK, answer(0, false));
        assertNull(opened());

        Settings.MISSING_REPLIES_ON_WEB.save(true);
        PauseForTests.pause(HushfacebookPause.Reason.SWITCH);
        MissingReplies.threadTapped(new Section(comment));
        answered(LoaderState.IDLE_STATE, Origin.FROM_NETWORK, answer(0, false));
        ShadowLooper.idleMainLooper(MissingReplies.REQUEST_WAIT_MS, TimeUnit.MILLISECONDS);
        assertNull(opened());
    }

    @Test
    public void aCommentsPageIsItsOwnLinkOnTheMobileSite() {
        assertEquals("https://m.facebook.com/some.page/posts/5?comment_id=6",
                MissingReplies.page("https://www.facebook.com/some.page/posts/5?comment_id=6", ID));
        assertEquals("https://m.facebook.com/111?comment_id=222", MissingReplies.page("https://example.com/x", ID));
        assertEquals("https://m.facebook.com/111?comment_id=222", MissingReplies.page(null, "comment:111_222"));
        assertNull(MissingReplies.page(null, "12345"));
        assertNull(MissingReplies.page(null, "not base64 !"));
    }
}
