/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.extension.facebook.comments;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;
import static org.robolectric.Shadows.shadowOf;

import android.app.Activity;
import android.app.Application;
import android.content.Context;
import android.icu.lang.UCharacter;
import android.icu.lang.UProperty;
import android.os.Looper;
import android.os.SystemClock;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.GridView;
import android.widget.LinearLayout;

import java.time.Duration;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.function.Predicate;

import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;

import app.morphe.extension.facebook.settings.FamilyNames;
import app.morphe.extension.facebook.settings.PatchFamily;
import app.morphe.extension.facebook.settings.Settings;
import app.morphe.extension.shared.SettingsContextRule;
import app.morphe.extension.shared.diagnostics.HookStatus;
import app.morphe.extension.shared.settings.BooleanSetting;
import app.morphe.extension.shared.settings.HushfacebookPause;
import app.morphe.extension.shared.settings.PauseForTests;

/**
 * Plain emoji in comments and Hide stickers in comments (#624): which comment box buttons stay,
 * whether the drawer keeps its stickers' page, and the emoji grid laid over that page, which only
 * ever types into the comment box. Off, paused, or before the settings are ready, Facebook's
 * answers stand.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 30)
public class CommentEmojiTest {
    private static final int GRINNING = 0x1F600;
    private static final int THUMBS_UP = 0x1F44D;
    private static final int UMBRELLA = 0x2602;
    private static final int RED_HEART = 0x2764;
    private static final int EMOJI_LOOK = 0xFE0F;
    private static final int KEYCAP = 0x20E3;
    private static final int JOINER = 0x200D;
    private static final int LETTER_A = 0x1F1E6;
    private static final int LETTER_C = 0x1F1E8;
    private static final int LETTER_S = 0x1F1F8;
    private static final int LETTER_U = 0x1F1FA;
    private static final int PERSON = 0x1F9D1;
    private static final int WOMAN = 0x1F469;
    private static final int STAFF_OF_AESCULAPIUS = 0x2695;
    private static final int SHEAF_OF_RICE = 0x1F33E;
    private static final int RUNNER = 0x1F3C3;
    private static final int FEMALE_SIGN = 0x2640;
    private static final int WHITE_FLAG = 0x1F3F3;

    @Rule public final SettingsContextRule settingsContext = new SettingsContextRule();

    @Before
    public void start() {
        HookStatus.clear();
    }

    @After
    public void restore() {
        PauseForTests.resume();
        Settings.PLAIN_COMMENT_EMOJI.resetToDefault();
        Settings.HIDE_COMMENT_STICKERS.resetToDefault();
        Settings.HIDE_COMMENT_GIF_STICKER_BUTTONS.resetToDefault();
        CommentSheetOptions.drawerOpensFrom(null);
        HookStatus.clear();
    }

    private static String emoji(int... codePoints) {
        return new String(codePoints, 0, codePoints.length);
    }

    private static String statusLine() {
        for (String line : HookStatus.report()) {
            if (line.startsWith(FamilyNames.COMMENT_SHEET_OPTIONS + ":")) return line;
        }
        return null;
    }

    @Test
    public void bothStartOffAndTravelWithTheCommentFamily() {
        for (BooleanSetting setting : new BooleanSetting[] {Settings.PLAIN_COMMENT_EMOJI, Settings.HIDE_COMMENT_STICKERS}) {
            assertFalse(setting.key + " doesn't start off", setting.get());
            assertFalse(setting.key + " asks for a restart, but each hook reads it again", setting.rebootApp);
            assertTrue("Pause and the report don't know " + setting.key,
                    PatchFamily.COMMENT_SHEET_OPTIONS.switches.contains(setting));
        }
    }

    @Test
    public void hideStickersHoldsTheStickerAndAvatarButtonsUnlessPlainEmojiNeedsTheStickerOne() {
        assertFalse("off, the avatar button was held", CommentSheetOptions.holdsButton(CommentSheetOptions.AVATAR_BUTTON));
        assertFalse("off, the sticker button was held", CommentSheetOptions.holdsButton(CommentSheetOptions.STICKER_BUTTON));

        Settings.HIDE_COMMENT_STICKERS.save(true);
        assertTrue("the sticker button stayed", CommentSheetOptions.holdsButton(CommentSheetOptions.STICKER_BUTTON));
        assertTrue("the avatar button stayed", CommentSheetOptions.holdsButton(CommentSheetOptions.AVATAR_BUTTON));
        assertFalse("Hide stickers held the GIF button", CommentSheetOptions.holdsButton(CommentSheetOptions.GIF_BUTTON));

        Settings.PLAIN_COMMENT_EMOJI.save(true);
        assertFalse("the sticker button left though it opens the plain emoji",
                CommentSheetOptions.holdsButton(CommentSheetOptions.STICKER_BUTTON));
        assertTrue("Plain emoji brought the avatar button back", CommentSheetOptions.holdsButton(CommentSheetOptions.AVATAR_BUTTON));

        Settings.HIDE_COMMENT_STICKERS.save(false);
        Settings.HIDE_COMMENT_GIF_STICKER_BUTTONS.save(true);
        assertTrue("Hide GIF and sticker buttons let the sticker button through",
                CommentSheetOptions.holdsButton(CommentSheetOptions.STICKER_BUTTON));
        assertFalse("Hide GIF and sticker buttons took the avatar button too",
                CommentSheetOptions.holdsButton(CommentSheetOptions.AVATAR_BUTTON));
        assertEquals(FamilyNames.COMMENT_SHEET_OPTIONS + ": invoked 9, 1 found, 0 missing. Counted: "
                + CommentSheetOptions.BUTTON_HIDDEN + " 4", statusLine());
    }

    @Test
    public void theDrawerLosesItsStickersPageOnlyWhileHideStickersIsOnAndPlainEmojiOff() {
        assertTrue("off, Facebook's yes was turned down", CommentSheetOptions.keepsStickerPage(1));
        assertFalse("off, Facebook's no was turned around", CommentSheetOptions.keepsStickerPage(0));

        Settings.HIDE_COMMENT_STICKERS.save(true);
        assertFalse("the stickers' page stayed", CommentSheetOptions.keepsStickerPage(1));
        assertFalse("a no became a yes", CommentSheetOptions.keepsStickerPage(0));

        Settings.PLAIN_COMMENT_EMOJI.save(true);
        assertTrue("the page the plain emoji go over was left out", CommentSheetOptions.keepsStickerPage(1));
        assertFalse("Plain emoji added a page Facebook left out", CommentSheetOptions.keepsStickerPage(0));
        assertEquals(FamilyNames.COMMENT_SHEET_OPTIONS + ": invoked 6, 1 found, 0 missing. Counted: "
                + CommentSheetOptions.STICKER_PAGE_DROPPED + " 1", statusLine());
    }

    @Test
    public void thePlainEmojiGoOverTheStickersPageOnlyWhileTheSwitchIsOn() {
        Application context = RuntimeEnvironment.getApplication();
        FrameLayout page = new FrameLayout(context);
        page.addView(new View(context));
        CommentSheetOptions.plainEmojiPage(page);
        assertEquals("off, the page got something", 1, page.getChildCount());

        Settings.PLAIN_COMMENT_EMOJI.save(true);
        CommentSheetOptions.plainEmojiPage(null);
        CommentSheetOptions.plainEmojiPage(new View(context));
        CommentSheetOptions.plainEmojiPage(page);
        assertEquals("the grid wasn't laid over the page", 2, page.getChildCount());
        View grid = page.getChildAt(1);
        assertTrue("what went over the page isn't the grid", grid instanceof GridView);
        assertEquals("the grid doesn't fill the page", FrameLayout.LayoutParams.MATCH_PARENT, grid.getLayoutParams().width);
        assertEquals("the grid doesn't fill the page", FrameLayout.LayoutParams.MATCH_PARENT, grid.getLayoutParams().height);
        assertTrue("the stickers under the grid can still be touched", grid.isClickable());
        String line = statusLine();
        assertTrue("the grid wasn't counted: " + line, line.endsWith(CommentSheetOptions.EMOJI_PAGE_SHOWN + " 1"));

        for (HushfacebookPause.Reason reason : new HushfacebookPause.Reason[] {
                HushfacebookPause.Reason.SWITCH, HushfacebookPause.Reason.CRASH_LOOP,
                HushfacebookPause.Reason.MARKER_FILE}) {
            PauseForTests.pause(reason);
            FrameLayout paused = new FrameLayout(context);
            CommentSheetOptions.plainEmojiPage(paused);
            assertEquals("a Hushfacebook paused by " + reason + " covered the stickers", 0, paused.getChildCount());
            Settings.HIDE_COMMENT_STICKERS.save(true);
            assertTrue("a Hushfacebook paused by " + reason + " left the stickers' page out",
                    CommentSheetOptions.keepsStickerPage(1));
            assertFalse("a Hushfacebook paused by " + reason + " held the avatar button",
                    CommentSheetOptions.holdsButton(CommentSheetOptions.AVATAR_BUTTON));
            Settings.HIDE_COMMENT_STICKERS.save(false);
            PauseForTests.resume();
        }
        SettingsContextRule.withoutContext(() -> {
            FrameLayout early = new FrameLayout(context);
            CommentSheetOptions.plainEmojiPage(early);
            assertEquals("the stickers were covered before the settings were ready", 0, early.getChildCount());
            assertTrue("the stickers' page was left out before the settings were ready",
                    CommentSheetOptions.keepsStickerPage(1));
        });
    }

    @Test
    public void aTapOnAnEmojiTypesIntoTheBoxTheDrawerOpenedFromAndNothingElse() {
        Application context = RuntimeEnvironment.getApplication();
        LinearLayout composer = new LinearLayout(context);
        composer.addView(new View(context));
        EditText box = new EditText(context);
        composer.addView(box);
        box.setText("ab");
        box.setSelection(1);
        CommentSheetOptions.drawerOpensFrom(composer);
        assertSame("the drawer's comment box wasn't kept", composer, CommentSheetOptions.lastDrawerBox());
        assertSame("the comment box's text field wasn't found", box, PlainEmoji.textBox(composer));
        assertNull("a text field was found in a plain view", PlainEmoji.textBox(new View(context)));
        assertNull("a text field was found in nothing", PlainEmoji.textBox(null));

        List<String> emoji = Arrays.asList(emoji(GRINNING), emoji(THUMBS_UP));
        GridView grid = PlainEmoji.grid(context, emoji, () -> PlainEmoji.textBox(CommentSheetOptions.lastDrawerBox()));
        assertEquals("the grid doesn't hold the emoji", 2, grid.getAdapter().getCount());
        grid.performItemClick(null, 1, 1);
        assertEquals("the emoji wasn't typed at the cursor", "a" + emoji(THUMBS_UP) + "b", box.getText().toString());
        assertEquals("the cursor didn't move past the emoji", 1 + emoji(THUMBS_UP).length(), box.getSelectionStart());

        box.setSelection(0, box.getText().length());
        PlainEmoji.type(box, emoji(GRINNING));
        assertEquals("the selection wasn't replaced", emoji(GRINNING), box.getText().toString());

        CommentSheetOptions.drawerOpensFrom(null);
        grid.performItemClick(null, 0, 0);
        assertEquals("a tap with no comment box typed somewhere", emoji(GRINNING), box.getText().toString());
    }

    /** A drawer that, like Facebook's, takes every drag it's allowed to: its sheet and its pages. */
    private static final class Drawer extends FrameLayout {
        int taken;

        Drawer(Context context) {
            super(context);
        }

        @Override
        public boolean onInterceptTouchEvent(MotionEvent event) {
            if (event.getActionMasked() != MotionEvent.ACTION_MOVE) return false;
            taken++;
            return true;
        }
    }

    /** A finger from one point to another in [drawer], in ten moves, then up. */
    private static void drag(Drawer drawer, float fromX, float fromY, float toX, float toY) {
        long down = SystemClock.uptimeMillis();
        drawer.dispatchTouchEvent(MotionEvent.obtain(down, down, MotionEvent.ACTION_DOWN, fromX, fromY, 0));
        for (int step = 1; step <= 10; step++) {
            float x = fromX + (toX - fromX) * step / 10f;
            float y = fromY + (toY - fromY) * step / 10f;
            drawer.dispatchTouchEvent(MotionEvent.obtain(down, down + step * 16L, MotionEvent.ACTION_MOVE, x, y, 0));
        }
        drawer.dispatchTouchEvent(MotionEvent.obtain(down, down + 200, MotionEvent.ACTION_UP, toX, toY, 0));
    }

    @Test
    public void theGridKeepsItsDragsUpAndDownFromTheDrawerAndLeavesItTheRest() {
        Activity screen = Robolectric.buildActivity(Activity.class).setup().get();
        Drawer drawer = new Drawer(screen);
        GridView grid = PlainEmoji.grid(screen, Collections.nCopies(200, "a"), () -> null);
        drawer.addView(grid, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT));
        screen.setContentView(drawer, new ViewGroup.LayoutParams(300, 300));
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(50));
        assertTrue("the grid has nothing to scroll to", grid.canScrollVertically(1));
        assertFalse("the grid doesn't start at its top", grid.canScrollVertically(-1));

        drag(drawer, 150, 50, 150, 250);
        assertTrue("a pull down at the grid's top didn't reach the drawer's sheet", drawer.taken > 0);

        drawer.taken = 0;
        drag(drawer, 250, 150, 50, 150);
        assertTrue("a sideways swipe didn't reach the drawer's pages", drawer.taken > 0);

        drawer.taken = 0;
        drag(drawer, 150, 250, 150, 50);
        assertEquals("the drawer took a drag the grid scrolls", 0, drawer.taken);
    }

    private static List<String> built(Predicate<String> drawable) {
        return PlainEmoji.built(codePoint -> UCharacter.hasBinaryProperty(codePoint, UProperty.EMOJI_PRESENTATION),
                codePoint -> UCharacter.hasBinaryProperty(codePoint, UProperty.EMOJI), drawable);
    }

    /** What every grid holds and how it's ordered, whichever list it came from. */
    private static void assertFullSet(List<String> all) {
        assertEquals("smileys don't come first", emoji(GRINNING), all.get(0));
        assertTrue("the thumbs up is missing", all.contains(emoji(THUMBS_UP)));
        assertTrue("an emoji appears twice", all.size() == all.stream().distinct().count());
        for (String each : all) {
            assertFalse("a skin tone came in: " + each, each.codePoints().anyMatch(c -> c >= 0x1F3FB && c <= 0x1F3FF));
        }
        assertFalse("a symbol came in without its emoji look", all.contains(emoji(UMBRELLA)));
        assertTrue("the umbrella shown as an emoji is missing", all.contains(emoji(UMBRELLA, EMOJI_LOOK)));
        assertTrue("the red heart is missing", all.contains(emoji(RED_HEART, EMOJI_LOOK)));
        assertTrue("the keycap 1 is missing", all.contains(emoji('1', EMOJI_LOOK, KEYCAP)));
        assertTrue("a country's flag is missing", all.contains(emoji(LETTER_U, LETTER_S)));
        String healthWorker = emoji(PERSON, JOINER, STAFF_OF_AESCULAPIUS, EMOJI_LOOK);
        assertTrue("a profession is missing", all.contains(healthWorker));
        assertTrue("the profession doesn't follow its person",
                all.indexOf(healthWorker) > all.indexOf(emoji(PERSON)) && all.indexOf(healthWorker) < all.indexOf(emoji(PERSON + 1)));
        assertTrue("a woman running is missing", all.contains(emoji(RUNNER, JOINER, FEMALE_SIGN, EMOJI_LOOK)));
        int lastKeycap = all.indexOf(emoji('9', EMOJI_LOOK, KEYCAP));
        int firstFlag = all.indexOf(emoji(LETTER_A, LETTER_C));
        assertTrue("keycaps don't come after the symbols", lastKeycap > all.indexOf(emoji(RED_HEART, EMOJI_LOOK)));
        assertTrue("flags don't come after the keycaps", firstFlag > lastKeycap);
        assertTrue("the flags aren't last", PlainEmoji.kind(all.get(all.size() - 1)) == PlainEmoji.kind(emoji(LETTER_U, LETTER_S)));
    }

    @Test
    public void anOlderAndroidsGridTakesEveryEmojiItsCharactersMakeAndThePhoneDraws() {
        List<String> all = PlainEmoji.emoji(built(text -> true), text -> true);
        assertFullSet(all);
        assertTrue("too few emoji for a picker: " + all.size(), all.size() > 1800);

        List<String> drawn = PlainEmoji.emoji(built(text -> true), text -> !text.equals(emoji(THUMBS_UP)));
        assertFalse("an emoji the phone can't draw came in", drawn.contains(emoji(THUMBS_UP)));
        assertEquals(all.size() - 1, drawn.size());

        String womanFarmer = emoji(WOMAN, JOINER, SHEAF_OF_RICE);
        assertTrue("a joined emoji was left out though the phone draws it",
                PlainEmoji.emoji(built(text -> true), text -> true).contains(womanFarmer));
        assertFalse("a joined emoji was tried on a single the phone can't draw",
                built(text -> !text.equals(emoji(SHEAF_OF_RICE))).contains(womanFarmer));
        assertNull("Android 11 listed its own emoji, which it can't", PlainEmoji.recommended());
    }

    @Test
    @Config(sdk = 34)
    public void anAndroidThatListsItsEmojiGivesTheGridEveryRecommendedOne() {
        Iterable<String> recommended = PlainEmoji.recommended();
        assertTrue("Android 14 didn't list its emoji", recommended != null);
        List<String> all = PlainEmoji.emoji(recommended, text -> true);
        assertFullSet(all);
        assertTrue("too few emoji for a picker: " + all.size(), all.size() > 1800);
        assertTrue("a family is missing", all.contains(emoji(0x1F468, JOINER, WOMAN, JOINER, 0x1F467)));
        String rainbowFlag = emoji(WHITE_FLAG, EMOJI_LOOK, JOINER, 0x1F308);
        int rainbow = all.indexOf(rainbowFlag);
        assertTrue("the rainbow flag is missing", rainbow >= 0);
        assertTrue("the rainbow flag doesn't follow the white flag",
                rainbow > all.indexOf(emoji(WHITE_FLAG, EMOJI_LOOK)) && rainbow < all.indexOf(emoji(WHITE_FLAG + 1)));
        assertTrue("England's flag isn't with the flags",
                PlainEmoji.kind(emoji(0x1F3F4, 0xE0067, 0xE0062, 0xE0065, 0xE006E, 0xE0067, 0xE007F))
                        == PlainEmoji.kind(emoji(LETTER_U, LETTER_S)));
    }
}
