/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.extension.facebook.reels;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

import android.text.SpannableString;
import android.text.Spanned;
import android.text.style.StyleSpan;
import android.text.style.URLSpan;

import org.junit.After;
import org.junit.Rule;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import app.morphe.extension.facebook.settings.Settings;
import app.morphe.extension.shared.SettingsContextRule;
import app.morphe.extension.shared.diagnostics.HookStatus;
import app.morphe.extension.shared.settings.HushfacebookPause;
import app.morphe.extension.shared.settings.PauseForTests;

/**
 * Hide hashtags in reel captions (#594): the runs of hashtags go, with the spaces they leave, and the
 * words, spans and single hashtags of a sentence stay. Off, paused or before the settings are ready,
 * the caption is Facebook's own.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 30)
public class ReelHashtagsTest {
    @Rule public final SettingsContextRule settingsContext = new SettingsContextRule();

    @After
    public void restore() {
        PauseForTests.resume();
        Settings.HIDE_REEL_HASHTAGS.resetToDefault();
        HookStatus.clear();
    }

    private static String without(String caption) {
        return ReelHashtags.without(caption).toString();
    }

    @Test
    public void captionSeparatorsCanTouchTheFirstTagInARun() {
        assertEquals("Friday• next", without("Friday•#one #two next"));
        assertEquals("Friday  •… next", without("Friday  •…#one #two next"));
        for (String separator : new String[]{".", "...", ",", "•", "…"}) {
            String prefix = "Friday  " + separator;
            assertEquals(prefix + " next", without(prefix + "#one #two next"));
            assertEquals(prefix, without(prefix + "#one #two"));
            assertEquals(prefix + "#one next", without(prefix + "#one next"));
        }
        assertEquals("site.org/.#section", without("site.org/.#section"));
        assertEquals("part.#top", without("part.#top"));
    }

    @Test
    public void aRunCanStartWithAQuestionOrContainJoinedTags() {
        Settings.HIDE_REEL_HASHTAGS.save(true);
        for (String text : new String[]{"Which song?#quiz", "Which song? #play#quiz", "Which song?#play#quiz"}) {
            assertEquals("Which song?", ReelDeclutter.captionText(text).toString());
            assertEquals("Which song?", ReelDeclutter.captionLabel(text).toString());
        }
        assertEquals("Watch!", without("Watch!#now"));
        assertEquals("https://example.com/?#story", without("https://example.com/?#story"));
        assertEquals("site.org?#story", without("site.org?#story"));
        assertEquals("a#b#c", without("a#b#c"));
    }

    @Test
    public void aDecoratedRunCanSitInsideTextButNotInsideLinks() {
        assertEquals("Ready 💘 now", without("Ready #one 💘 #two now"));
        assertEquals("Ready 💘 now", without("Ready #one 💘 #two #three now"));
        assertEquals("24/7❤️", without("24/7❤️#music"));
        assertEquals("AC/DC🎵", without("AC/DC🎵#rock"));
        assertEquals("example.org/path/❤️#top", without("example.org/path/❤️#top"));
        assertEquals("/news/🎵#top", without("/news/🎵#top"));
        assertEquals("R&B/Soul❤️", without("R&B/Soul❤️#music"));
        assertEquals("2/2=1🎉", without("2/2=1🎉#math"));
        assertEquals("1/2=0.5🎉", without("1/2=0.5🎉#math"));
        assertEquals("1.5/3=0.5🎉", without("1.5/3=0.5🎉#math"));
        assertEquals("clip.3gp?q=1🎵#top", without("clip.3gp?q=1🎵#top"));
        assertEquals("my_file_.html?q=1❤️#top", without("my_file_.html?q=1❤️#top"));
        assertEquals("index.html❤️#top", without("index.html❤️#top"));
        assertEquals("docs/page?_q=1🎵#top", without("docs/page?_q=1🎵#top"));
        assertEquals("docs/index.html❤️#top", without("docs/index.html❤️#top"));
        assertEquals("docs/index.html?lang=en❤️#top", without("docs/index.html?lang=en❤️#top"));
        assertEquals("docs/page?q=1🎵#top", without("docs/page?q=1🎵#top"));
        String link = "See https://example.com/🎵#top 🎉";
        assertEquals(link, without(link));
        for (String icon : new String[] {"❤️", "1️⃣", "👩‍🌾", "🕊️"}) {
            String fragment = "https://example.com/" + icon + "#top";
            assertEquals(fragment, without(fragment));
        }
        assertEquals("See https://example.com/🎵#top", without("See https://example.com/🎵#top #ok"));
    }

    @Test
    public void aKeycapIsOneEmojiEvenWhenItStartsWithAHash() {
        for (String cap : new String[]{"1️⃣", "#️⃣", "*️⃣", "#⃣"}) {
            assertEquals("Vote " + cap, without("Vote #poll " + cap));
            assertEquals(cap, without(cap + "#poll"));
            assertEquals(cap, without("#poll" + cap));
        }
        assertEquals("Choice", without("Choice #1 #poll2"));
        assertEquals("A #1 choice", without("A #1 choice"));
    }

    @Test
    public void aTagTailCanBeDecoratedWithEmoji() {
        assertEquals("Birds. 💘 🐦", without("Birds.   #love 💘 #bird 🐦"));
        assertEquals("New 👍🏽", without("New #music 👍🏽"));
        assertEquals("A #bird 🐦 landed", without("A #bird 🐦 landed"));
        assertEquals("A #bird. See it", without("A #bird. See it"));
        assertEquals("👩‍🌾", without("#farm 👩‍🌾"));
    }

    /** The caption from the report: its block of tags at the end goes, and the line break before it. */
    @Test
    public void theTagsAtTheEndOfACaptionGo() {
        assertEquals("Money can't buy happiness?\nWell it can buy a 2027 Range Rover - Land Rover Edmonton.",
                without("Money can't buy happiness?\nWell it can buy a 2027 Range Rover - Land Rover Edmonton.\n"
                        + "#rangerover #luxurysuv #fyp"));
        assertEquals("Love this car", without("Love this car #fyp"));
        assertEquals("Love this car", without("Love this car  #fyp \n "));
        assertEquals("", without("#rangerover #fyp"));
    }

    /**
     * A later report's caption: chord names with a sharp inside a word stay, the tags at the end go, and
     * so do they in the reel's open description, the title above the caption.
     */
    @Test
    public void sharpsInsideChordNamesStay() {
        String caption = "hermosa progresion de acordes\nEmaj7 Edim7 D#m7 Ddim7 C#m7 F#7 Bmaj7 Cdim7\nPiano - acordes";
        assertEquals(caption, without(caption + "\n#piano #music #acordes #progresion"));
        assertEquals("Melody Sound\n\n" + caption, without("Melody Sound\n\n" + caption + "\n#piano #music #acordes #progresion"));
    }

    @Test
    public void aRunInsideALineGoesWithTheSpaceBeforeIt() {
        assertEquals("Great day at the beach", without("Great day #sun #fun at the beach"));
        assertEquals("Check this out", without("#ad #sponsored Check this out"));
        assertEquals("Hi\nBye", without("Hi\n#a #b\nBye"));
        assertEquals("Hi\nBye", without("Hi\n#solo\nBye"));
        assertEquals("Text\nMore", without("Text #a\n#b #c\nMore"));
    }

    @Test
    public void aSingleTagThatIsPartOfASentenceStays() {
        String sentence = "I love #cars so much";
        assertSame(sentence, ReelHashtags.without(sentence));
        assertSame("#Throwback to summer", ReelHashtags.without("#Throwback to summer"));
        assertEquals(0, ReelHashtags.runsLeftOff(sentence));
    }

    @Test
    public void onlyRealTagsCount() {
        for (String kept : new String[]{"C# and F# are languages", "Call #", "Price: 5#", "a#b c", "## heading"}) {
            assertSame(kept, ReelHashtags.without(kept), ReelHashtags.without(kept));
        }
        // Thai vowel signs and Hindi ones are marks, and they stay part of the tag.
        assertEquals("สวยมาก", without("สวยมาก #ไทย #เที่ยว"));
        assertEquals("नमस्ते", without("नमस्ते #भारत #यात्रा"));
        // A zero-width space between tags still makes them one run.
        assertEquals("Nice", without("Nice " + (char) 0x200B + "#a" + (char) 0x200B + "#b"));
    }

    /**
     * A caption seen on a reel in the Reels tab ends its last sentence with an emoji and the tag right
     * after it, no space between, and Facebook still links the tag. An emoji, with its variation selector
     * or skin tone, starts a tag the way a space does; a link's # and a sharp inside a word still don't.
     */
    @Test
    public void aTagRightAfterAnEmojiCounts() {
        String envelope = new String(Character.toChars(0x1F48C));
        String sentence = "Tubers available now for pre-order at shop.example.com " + envelope;
        assertEquals(sentence, without(sentence + "#dahliatubersale"));
        String heart = (char) 0x2763 + "" + (char) 0xFE0F;
        assertEquals("Love these " + heart, without("Love these " + heart + "#dahlias #garden"));
        String wave = new String(Character.toChars(0x1F44B)) + new String(Character.toChars(0x1F3FD));
        assertEquals("Hi " + wave, without("Hi " + wave + "#hello"));
        for (String kept : new String[]{"See example.com/#faq", "Go to page#top", "Play D#m7 then C#"}) {
            assertSame(kept, ReelHashtags.without(kept), ReelHashtags.without(kept));
        }
    }

    @Test
    public void spansOutsideTheTagsStayWhereTheyWere() {
        SpannableString caption = new SpannableString("Nice ride @Jo #a #b");
        caption.setSpan(new StyleSpan(1), 0, 4, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        caption.setSpan(new URLSpan("fb://profile/1"), 10, 13, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        caption.setSpan(new URLSpan("fb://hashtag/a"), 14, 16, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        CharSequence kept = ReelHashtags.without(caption);
        assertEquals("Nice ride @Jo", kept.toString());
        assertTrue("the caption lost its spans", kept instanceof Spanned);
        Spanned spans = (Spanned) kept;
        StyleSpan[] bold = spans.getSpans(0, kept.length(), StyleSpan.class);
        assertEquals(1, bold.length);
        assertEquals(0, spans.getSpanStart(bold[0]));
        assertEquals(4, spans.getSpanEnd(bold[0]));
        URLSpan[] links = spans.getSpans(0, kept.length(), URLSpan.class);
        assertEquals("only the mention keeps a link", 1, links.length);
        assertEquals("fb://profile/1", links[0].getURL());
        assertEquals(10, spans.getSpanStart(links[0]));
    }

    @Test
    public void theHookLeavesTheTagsOffOnlyWhileItsSwitchIsOn() {
        String caption = "Sunset drive #roadtrip #fyp";
        assertFalse(Settings.HIDE_REEL_HASHTAGS.defaultValue);
        assertSame("off, the caption changed", caption, ReelDeclutter.captionText(caption));

        Settings.HIDE_REEL_HASHTAGS.save(true);
        assertEquals("Sunset drive", ReelDeclutter.captionText(caption).toString());
        assertSame("a caption without tags was copied", "Just a drive", ReelDeclutter.captionText("Just a drive"));
        assertEquals(null, ReelDeclutter.captionText(null));
        assertEquals("", ReelDeclutter.captionText("").toString());

        PauseForTests.pause(HushfacebookPause.Reason.SWITCH);
        assertSame("paused, the caption changed", caption, ReelDeclutter.captionText(caption));
    }

    @Test
    public void collapsedCaptionDoesNotAnnounceTheLastTagBeforeTheMoreAction() {
        SpannableString label = new SpannableString("Another day.  #travel, more");
        URLSpan link = new URLSpan("https://example.org");
        StyleSpan action = new StyleSpan(android.graphics.Typeface.BOLD);
        label.setSpan(link, 0, 7, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        label.setSpan(action, label.length() - 4, label.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        assertSame(label, ReelDeclutter.captionLabel(label));

        Settings.HIDE_REEL_HASHTAGS.save(true);
        Spanned result = (Spanned) ReelDeclutter.captionLabel(label);
        assertEquals("Another day., more", result.toString());
        assertEquals(0, result.getSpanStart(link));
        assertEquals(result.length() - 4, result.getSpanStart(action));
        assertEquals(result.length(), result.getSpanEnd(action));
        assertEquals("more", ReelDeclutter.captionLabel("#video #travel, more").toString());
        assertEquals("See #Paris in spring, more", ReelDeclutter.captionLabel("See #Paris in spring #travel, more").toString());
        for (String text : new String[]{"See #Paris, more photos tomorrow", "https://example.org/#faq, more", "more"}) {
            assertSame(text, ReelDeclutter.captionLabel(text));
        }
        assertSame("only the accessibility label adds the action", label, ReelDeclutter.captionText(label));
        PauseForTests.pause(HushfacebookPause.Reason.SWITCH);
        assertSame(label, ReelDeclutter.captionLabel(label));
    }

    /**
     * The caption's label, the full caption Facebook hands screen readers and the large text viewer,
     * drops the same runs, so TalkBack doesn't read out tags the screen no longer shows (#594). It
     * counts nothing: the caption itself was already counted.
     */
    @Test
    public void theCaptionsLabelLeavesTheTagsOffWithTheCaption() {
        String label = "Sunset drive #roadtrip #fyp";
        assertSame("off, the label changed", label, ReelDeclutter.captionLabel(label));

        Settings.HIDE_REEL_HASHTAGS.save(true);
        HookStatus.clear();
        assertEquals("Sunset drive", ReelDeclutter.captionLabel(label).toString());
        assertEquals("Love this car", ReelDeclutter.captionLabel("Love this car  #fyp \n ").toString());
        assertSame("a label without tags was copied", "Just a drive", ReelDeclutter.captionLabel("Just a drive"));
        assertEquals(null, ReelDeclutter.captionLabel(null));
        assertEquals("", ReelDeclutter.captionLabel("").toString());

        PauseForTests.pause(HushfacebookPause.Reason.SWITCH);
        assertSame("paused, the label changed", label, ReelDeclutter.captionLabel(label));
    }
}
