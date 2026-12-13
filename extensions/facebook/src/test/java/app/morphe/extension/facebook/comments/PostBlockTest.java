/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.extension.facebook.comments;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import android.content.Context;
import android.os.Looper;
import android.view.Menu;
import android.view.MenuItem;
import android.view.View;
import android.widget.PopupMenu;

import com.facebook.auth.usersession.FbUserSession;
import com.facebook.graphql.model.GraphQLStory;
import com.facebook.graphservice.tree.TreeJNI;

import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.Shadows;
import org.robolectric.annotation.Config;
import org.robolectric.shadows.ShadowToast;

import java.util.Arrays;

import app.morphe.extension.facebook.settings.FamilyNames;
import app.morphe.extension.facebook.settings.Settings;
import app.morphe.extension.shared.SettingsContextRule;
import app.morphe.extension.shared.diagnostics.HookStatus;
import app.morphe.extension.shared.settings.HushfacebookPause;
import app.morphe.extension.shared.settings.PauseForTests;

/**
 * Block in a post's menu (#714): off, paused or unpatched the menu is Facebook's own; on, a post one
 * person posted gets Block and their name, and a tap hands their id and name to Facebook's profile
 * Block helper the way Block button on comments does, so Facebook's own dialog asks before anything
 * is blocked. Attachments, Pages, posts with several authors and the user's own posts get no row.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 30)
public class PostBlockTest {
    private static final String VIEWER = "100004321";

    @Rule public final SettingsContextRule settingsContext = new SettingsContextRule();

    private Context context;
    private View anchor;
    private Object session;

    @Before
    public void start() {
        HookStatus.clear();
        CommentBlockTest.Helper.calls = 0;
        CommentBlockTest.Helper.profile = null;
        context = RuntimeEnvironment.getApplication();
        anchor = new View(context);
        session = new CommentBlockTest.ParcelSession(VIEWER);
        PostBlock.sessions = forContext -> session;
    }

    @After
    public void restore() {
        PauseForTests.resume();
        PostBlock.sessions = PostBlock::userSession;
        Settings.POST_MENU_BLOCK.resetToDefault();
        HookStatus.clear();
    }

    private static TreeJNI actor(String type, String id, String name) {
        TreeJNI actor = new TreeJNI(type);
        if (id != null) actor.with("id", id);
        if (name != null) actor.with("name", name);
        return actor;
    }

    private static GraphQLStory postBy(TreeJNI... actors) {
        GraphQLStory story = new GraphQLStory();
        story.with("actors", Arrays.asList(actors));
        return story;
    }

    private Menu menu() {
        return new PopupMenu(context, anchor).getMenu();
    }

    private Menu filled(Object item) {
        Menu menu = menu();
        PostBlock.add(menu, anchor, item, CommentBlockTest.Helper.class, CommentBlockTest.Profile.class,
                CommentBlockTest.Source.class);
        return menu;
    }

    private static String statusLine() {
        for (String line : HookStatus.report()) {
            if (line.startsWith(FamilyNames.COMMENT_SHEET_OPTIONS + ":")) return line;
        }
        return "";
    }

    @Test
    public void offTheMenuIsFacebooks() {
        assertFalse(Settings.POST_MENU_BLOCK.get());
        assertEquals(0, filled(postBy(actor("User", "1234567890", "Sam Rivers"))).size());
    }

    @Test
    public void onAPostByOnePersonGetsBlockWithTheirName() {
        Settings.POST_MENU_BLOCK.save(true);
        Menu menu = filled(postBy(actor("User", "1234567890", "Sam Rivers")));
        assertEquals(1, menu.size());
        MenuItem row = menu.getItem(0);
        assertEquals("Block Sam Rivers", row.getTitle().toString());
        assertEquals("nothing is blocked by adding the row", 0, CommentBlockTest.Helper.calls);
        // The status line counts what the hook found; it doesn't name it.
        assertTrue(statusLine(), statusLine().contains(", 1 found, 0 missing"));
    }

    @Test
    public void theTapOpensFacebooksBlockHelperForThePoster() {
        Settings.POST_MENU_BLOCK.save(true);
        Menu menu = filled(postBy(actor("User", "1234567890", "Sam Rivers")));
        menu.performIdentifierAction(menu.getItem(0).getItemId(), 0);
        assertEquals(1, CommentBlockTest.Helper.calls);
        assertEquals(CommentBlockTest.Source.PROFILE, CommentBlockTest.Helper.source);
        assertEquals(1234567890L, CommentBlockTest.Helper.second);
        assertEquals(Long.parseLong(VIEWER), CommentBlockTest.Helper.first);
        assertTrue("the session is the screen's", CommentBlockTest.Helper.session == session);
        assertEquals("Sam Rivers", CommentBlockTest.Helper.profile.getName());
        assertFalse("an ordinary profile gets Facebook's own dialog", CommentBlockTest.Helper.profile.CIY());
        assertTrue(statusLine().contains(PostBlock.BLOCK_OPENED + " 1"));
    }

    @Test
    public void onlyAPostOnePersonPostedGetsTheRow() {
        Settings.POST_MENU_BLOCK.save(true);
        assertEquals("a Page", 0, filled(postBy(actor("Page", "1234567890", "Corner Bakery"))).size());
        assertEquals("two authors", 0, filled(postBy(actor("User", "11", "Sam"), actor("User", "22", "Ana"))).size());
        assertEquals("no author", 0, filled(postBy()).size());
        assertEquals("an id that isn't a number", 0, filled(postBy(actor("User", "pfbid0abc", "Sam"))).size());
        assertEquals("no id", 0, filled(postBy(actor("User", null, "Sam"))).size());
        assertEquals("an attachment", 0, filled(new TreeJNI()).size());
        assertEquals("nothing", 0, filled(null).size());
        TreeJNI released = actor("User", "1234567890", "Sam").releasedTree();
        assertEquals("a released author", 0, filled(postBy(released)).size());
    }

    @Test
    public void theUsersOwnPostGetsNoRow() {
        Settings.POST_MENU_BLOCK.save(true);
        assertEquals(0, filled(postBy(actor("User", VIEWER, "Me"))).size());
    }

    @Test
    public void withoutASessionThereIsNoRow() {
        Settings.POST_MENU_BLOCK.save(true);
        PostBlock.sessions = forContext -> null;
        assertEquals(0, filled(postBy(actor("User", "1234567890", "Sam"))).size());
        PostBlock.sessions = forContext -> new FbUserSession();
        assertEquals("a session naming no user", 0, filled(postBy(actor("User", "1234567890", "Sam"))).size());
        PostBlock.sessions = PostBlock::userSession;
        assertNull("unpatched, the stub answers no session", PostBlock.userSession(context));
        assertEquals(0, filled(postBy(actor("User", "1234567890", "Sam"))).size());
    }

    @Test
    public void aPosterWithNoNameIsThisPerson() {
        Settings.POST_MENU_BLOCK.save(true);
        Menu menu = filled(postBy(actor("User", "1234567890", " ")));
        assertEquals("Block this person", menu.getItem(0).getTitle().toString());
    }

    @Test
    public void aTapAfterTheSwitchWentOffDoesNothing() {
        Settings.POST_MENU_BLOCK.save(true);
        Menu menu = filled(postBy(actor("User", "1234567890", "Sam")));
        Settings.POST_MENU_BLOCK.save(false);
        menu.performIdentifierAction(menu.getItem(0).getItemId(), 0);
        Shadows.shadowOf(Looper.getMainLooper()).idle();
        assertEquals(0, CommentBlockTest.Helper.calls);
        assertNull(ShadowToast.getLatestToast());
    }

    @Test
    public void aHelperThatIsntThereSaysSo() {
        Settings.POST_MENU_BLOCK.save(true);
        CommentBlock.Author poster = PostBlock.poster(postBy(actor("User", "1234567890", "Sam")), context);
        assertNotNull(poster);
        assertFalse(PostBlock.tap(context, poster, Object.class, CommentBlockTest.Profile.class,
                CommentBlockTest.Source.class));
        Shadows.shadowOf(Looper.getMainLooper()).idle();
        assertEquals("Couldn't open Block for this person.", ShadowToast.getTextOfLatestToast());
    }

    @Test
    public void pausedTheMenuIsFacebooks() {
        Settings.POST_MENU_BLOCK.save(true);
        for (HushfacebookPause.Reason reason : new HushfacebookPause.Reason[] {
                HushfacebookPause.Reason.SWITCH, HushfacebookPause.Reason.CRASH_LOOP}) {
            PauseForTests.pause(reason);
            assertEquals("paused by " + reason, 0, filled(postBy(actor("User", "1234567890", "Sam"))).size());
            PauseForTests.resume();
        }
        assertEquals("running again", 1, filled(postBy(actor("User", "1234567890", "Sam"))).size());
        assertTrue("the paused-hooks probe sees the row", PostBlockForTests.addsARow());
    }
}
