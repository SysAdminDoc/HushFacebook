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

import android.app.Application;
import android.icu.lang.UCharacter;
import android.icu.lang.UProperty;
import android.view.View;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.GridView;
import android.widget.LinearLayout;

import java.util.Arrays;
import java.util.List;

import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.runner.RunWith;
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
    private static final int MEDIUM_SKIN_TONE = 0x1F3FD;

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

    private static String emoji(int codePoint) {
        return new String(Character.toChars(codePoint));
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

    @Test
    public void theGridTakesTheEmojiThatShowAsEmojiAndThePhoneDraws() {
        List<String> all = PlainEmoji.emoji(
                codePoint -> UCharacter.hasBinaryProperty(codePoint, UProperty.EMOJI_PRESENTATION), text -> true);
        assertEquals("smileys don't come first", emoji(GRINNING), all.get(0));
        assertTrue("the thumbs up is missing", all.contains(emoji(THUMBS_UP)));
        assertFalse("a skin tone swatch stands alone", all.contains(emoji(MEDIUM_SKIN_TONE)));
        assertFalse("a symbol shown as text came in", all.contains(emoji(0x2602)));
        assertTrue("an emoji appears twice", all.size() == all.stream().distinct().count());
        assertTrue("too few emoji for a picker: " + all.size(), all.size() > 900);

        List<String> drawn = PlainEmoji.emoji(
                codePoint -> UCharacter.hasBinaryProperty(codePoint, UProperty.EMOJI_PRESENTATION),
                text -> !text.equals(emoji(THUMBS_UP)));
        assertFalse("an emoji the phone can't draw came in", drawn.contains(emoji(THUMBS_UP)));
        assertEquals(all.size() - 1, drawn.size());
    }
}
