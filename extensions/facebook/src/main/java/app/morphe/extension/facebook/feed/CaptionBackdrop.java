/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.extension.facebook.feed;

import android.content.res.Resources;
import android.graphics.BlurMaskFilter;
import android.graphics.Canvas;
import android.graphics.ColorFilter;
import android.graphics.Paint;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.icu.text.BreakIterator;
import android.text.Layout;
import android.text.NoCopySpan;
import android.text.SpannableString;
import android.text.Spanned;
import android.text.TextDirectionHeuristics;
import android.text.TextPaint;
import android.text.TextUtils;
import android.text.style.LineBackgroundSpan;
import android.text.style.ReplacementSpan;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewParent;
import android.view.ViewTreeObserver;
import android.widget.ScrollView;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import java.lang.ref.WeakReference;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.WeakHashMap;

import app.morphe.extension.facebook.navigation.TranslucentBars;
import app.morphe.extension.facebook.settings.FamilyNames;
import app.morphe.extension.facebook.settings.Settings;
import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.diagnostics.HookStatus;

/**
 * An open reel caption gets a dark rounded box behind its text, like subtitles, so a long caption
 * stays readable over a bright video (#419). A folded one gets the same box from its own switch
 * (#472), and so do the names in the stories row, on an open story and on a reel (#490).
 *
 * <p>The caption under a reel (FbShortsViewerDescriptionComponent) is a Litho text component whose
 * builder holds the caption's line limit. Facebook starts that limit at Integer.MAX_VALUE and sets a
 * few lines only while the caption is folded, so an open caption is one still at MAX_VALUE when it's
 * built, and a folded one is one with a limit of a line or more below that. Right before the build,
 * the patch hands the limit here and, given a drawable back, sets it as the component's background
 * through Litho's own style, with no padding, so the text keeps its place. The same style sets the
 * caption's alignSelf to FLEX_START when {@link #hugsText} agrees, so the caption, and its box with
 * it, is only as wide as its text instead of the reel (#490). Facebook sizes text from its widest
 * paragraph, hidden ones included, so a folded caption is marked with what it shows ({@link #foldedText})
 * and measured to that ({@link #desiredWidth}).
 *
 * <p>A name's text builder comes here right after it's handed the name. An open story's title comes
 * here right before it's laid out, and the box goes on the style it's laid out with: the style the
 * shown title wraps its name in, or the container a title's lines go into. A reel's name is drawn by
 * the post header that feed posts use too, so the reel's author component marks the header props it
 * makes ({@link #reelAuthor}), and the header says whose props it's building from ({@link #header})
 * before it asks for the box.
 *
 * <p>The same header draws a feed video's name over the video itself, in its "on media" look, and that
 * name can get the box from its own switch (#533). A feed post's name can also take a few lines where
 * Facebook cuts it to one ({@link #nameLines}).
 *
 * <p>When the header puts its name into a column with the line under it (the date, "AI content", a
 * song), the box goes on that column instead of the name, so it covers the date line too and no box edge
 * runs through it ({@link #nameBlock}, {@link #forNameBlock}).
 *
 * <p>Box darkness and Soft box edges set every box's look. With the switch for its kind off, paused,
 * before the settings are ready, or when anything here fails, the text keeps Facebook's look.
 */
public final class CaptionBackdrop {
    /** The member the report names once a caption's line limit has gone through here. */
    static final String BACKDROP = "reel caption backdrop";

    /** Counted each time an open caption gets the box. */
    static final String DIMMED = "open reel caption dimmed";

    /** Counted each time a folded caption gets the box (#472). */
    static final String FOLDED_DIMMED = "folded reel caption dimmed";

    /** The member the report names once a boxed caption has asked whether it may be as wide as its text (#490). */
    static final String HUGS = "reel caption box width";

    /** Counted each time a boxed caption is made as wide as its text, so the box ends where it does. */
    static final String HUGGED = "reel caption box fitted to its text";

    /** The member the report names once a boxed folded caption has been marked with what it shows (#490). */
    static final String FOLD = "folded reel caption width";

    /** Counted each time a boxed folded caption is marked with what it shows, for the text measure to find. */
    static final String FOLD_MARKED = "folded reel caption marked";

    /** The member the report names once Facebook's text measure has asked about a marked caption (#490). */
    static final String MEASURE = "folded reel caption measure";

    /** Counted each time a folded caption is measured to what it shows instead of its widest paragraph. */
    static final String FOLD_FITTED = "folded reel caption measured to what it shows";

    /** The member the report names once a story name has asked for its box (#490). */
    static final String STORY_NAME = "story name backdrop";

    /** Counted each time a story name gets the box. */
    static final String STORY_NAMED = "story name dimmed";

    /** The member the report names once a reel name has asked for its box (#490). */
    static final String REEL_NAME = "reel name backdrop";

    /** Counted each time a reel's name gets the box. */
    static final String REEL_NAMED = "reel name dimmed";

    /** Counted each time a name drawn over a feed video gets the box (#533). */
    static final String MEDIA_NAMED = "feed video name dimmed";

    /** The member the report names once a header's name and the line under it have asked for one box (#490). */
    static final String NAME_BLOCK = "post name block backdrop";

    /** The member the report names once a name has asked whether its box fits its widest line (#721). */
    static final String NAME_FIT = "boxed name width";

    /** The member the report names once Facebook's text measure has asked whether a text fits its widest line (#721). */
    static final String NAME_MEASURE = "boxed name measure";

    /** Counted each time a boxed name that wraps is measured to its widest line instead of all the room it had. */
    static final String NAME_FITTED = "boxed name fitted to its widest line";

    /** The member the report names once a full-screen video's date has asked for its box (#490). */
    static final String VIEWER_DATE = "full-screen video date backdrop";

    /** Counted each time the date under a full-screen video's caption gets the box. */
    static final String VIEWER_DATED = "full-screen video date dimmed";

    /** The member the report names once a group reel's name has asked for its box (#490). */
    static final String GROUP_NAME = "group reel name backdrop";

    /** Counted each time a group reel's name and the line under it get the box. */
    static final String GROUP_NAMED = "group reel name dimmed";

    /** The member the report names once a post header has read its name's line limit (#533). */
    static final String NAME_LINES = "post name lines";

    /** Counted each time a post's name gets room for more than Facebook's lines. */
    static final String NAME_WIDENED = "post name given more lines";

    /** Counted each time a reel's name gets room for more than Facebook's lines (#649). */
    static final String REEL_NAME_WIDENED = "reel name given more lines";

    /** The lines a post's name may take with Show full names on: room for a long name and what follows it. */
    static final int FULL_NAME_LINES = 4;

    /** The member the report names once a reel's author line has asked how many letters its name may show (#649). */
    static final String REEL_NAME_CHARS = "reel name letters";

    /** Counted each time a reel's name longer than Facebook's letter limit is left whole (#649). */
    static final String REEL_NAME_UNCUT = "reel name left whole";

    /** The letters a reel's name may show with Show full reel names on: more than any name has. */
    static final int FULL_NAME_CHARS = 10_000;

    /** What the header's look starts with when it's drawn over a photo or a video. */
    private static final String[] MEDIA_LOOKS = {"ON_MEDIA", "ON_OVERLAY"};

    /** Box darkness when its row is blank, in percent: close to the box behind video subtitles. */
    public static final int DEFAULT_DARKNESS = 70;
    public static final int MIN_DARKNESS = 10;
    public static final int MAX_DARKNESS = 100;

    /** About 70% black, the box at [DEFAULT_DARKNESS]. */
    static final int COLOR = 0xB3000000;

    /** The box's corner radius, in dp. */
    static final float CORNER_DP = 8f;

    /** How far a soft box fades out past its edge, in dp. */
    static final float SOFT_DP = 6f;

    /**
     * The room Facebook leaves under a full-screen video's date, in dp (#706). 589's date (LX/0egw;->render)
     * pads its column 8 dp at the bottom (LX/04rH;->A0X() as LX/02jL;->A0D's bottom padding) and lays its
     * text out trimmed to its letters' top and its baseline, so a box over the column had the letters on
     * its top edge and all its spare room under them: rows 1819 to 1866 on the S22, letters 1819 to 1850.
     */
    static final float DATE_PADDING_DP = 8f;

    /**
     * Where the middle of a date's letters sits down its trimmed line, as a share of that line (#706). On
     * the S22, "1 day ago" in a 48 px box at density 2.8125 (a 25.5 px line over 8 dp) runs from row 1819
     * to 1850, and both its lowercase body (1826 to 1843) and all its letters center on row 1835, 16 px down.
     */
    static final float DATE_INK_MIDDLE = 0.63f;

    private static final String FAMILY = FamilyNames.FULL_POST_TEXT;

    /**
     * Header props the reel's author component made while a switch that tells a reel's header apart
     * was on: Dark box behind reel names, Dark box behind feed video names, Show full names or Show
     * full reel names.
     */
    private static final Set<Object> REEL_AUTHORS = Collections.synchronizedSet(
            Collections.newSetFromMap(new WeakHashMap<>()));

    /** Whether the header building on this thread right now builds from a reel author's props. */
    private static final ThreadLocal<Boolean> REEL_HEADER = new ThreadLocal<>();

    /** Whether the header building on this thread right now draws a feed post's name over its photo or video. */
    private static final ThreadLocal<Boolean> MEDIA_HEADER = new ThreadLocal<>();

    /** Whether the header building on this thread right now puts its name into a column with the line under it. */
    private static final ThreadLocal<Boolean> NAME_BLOCK_STARTED = new ThreadLocal<>();

    /** The header looks already written to the log, so each shows once. */
    private static final Set<String> LOOKS_LOGGED = Collections.synchronizedSet(new HashSet<>());

    private static volatile boolean logged;
    private static volatile boolean loggedFolded;
    private static volatile boolean loggedHug;
    private static volatile boolean loggedFold;
    private static volatile boolean loggedMarked;
    private static volatile boolean loggedCopy;
    private static volatile boolean loggedLoose;

    /** Android's end ellipsis. */
    private static final String ELLIPSIS = String.valueOf((char) 0x2026);

    /** Whether a caption has been marked yet, so the text measure looks for a mark only once there can be one. */
    private static volatile boolean anyMarked;

    /** Whether a name has been marked to fit yet ({@link #fitName}), so the text measures look only once there can be one. */
    private static volatile boolean anyNameFitted;
    private static volatile boolean loggedNameFit;

    /** The box {@link #forCaption} made on this thread a moment ago for a folded caption, for {@link #foldedText} (#490). */
    private static final ThreadLocal<Drawable> FOLDED_BOX = new ThreadLocal<>();

    /** The most folded captions whose drawn width is kept: a few screens of reels. */
    static final int REACHES_KEPT = 64;

    /**
     * Each folded caption's {@link Reach}, by its line limit and what it says, the most recently used kept,
     * so a caption built again, which Facebook can lay out from a layout it kept, finds the one it had (#490).
     */
    private static final Map<String, Reach> REACHES = Collections.synchronizedMap(
            new LinkedHashMap<String, Reach>(16, 0.75f, true) {
                @Override
                protected boolean removeEldestEntry(Map.Entry<String, Reach> eldest) {
                    return size() > REACHES_KEPT;
                }
            });
    private static volatile boolean loggedReach;
    private static volatile boolean loggedScrollWindow;
    private static volatile boolean loggedStory;
    private static volatile boolean loggedReel;
    private static volatile boolean loggedMedia;
    private static volatile boolean loggedLines;
    private static volatile boolean loggedReelLines;
    private static volatile boolean loggedReelChars;
    private static volatile boolean loggedViewerDate;
    private static volatile boolean loggedDateLift;
    private static volatile boolean loggedGroup;

    private CaptionBackdrop() {
    }

    /**
     * Whether this build carries the hook. The patch answers true here once it's in; a Facebook build
     * missing one of its anchors leaves this false, so the settings page doesn't offer the switch.
     */
    public static boolean inBuild() {
        return false;
    }

    /** Whether this build boxes the names in the stories row and on an open story; the patch answers true. */
    public static boolean storyNamesInBuild() {
        return false;
    }

    /** Whether this build boxes a reel's name; the patch answers true. */
    public static boolean reelNamesInBuild() {
        return false;
    }

    /** Whether this build boxes a name drawn over a feed video (#533); the patch answers true. */
    public static boolean feedVideoNamesInBuild() {
        return false;
    }

    /** Whether this build lets a post's name take more lines (#533); the patch answers true. */
    public static boolean fullNamesInBuild() {
        return false;
    }

    /** Box darkness typed as [saved], held to 10 to 100 percent: 70 when it's blank or not a number. */
    public static int darknessPercent(@Nullable String saved) {
        return TranslucentBars.percent(saved, MIN_DARKNESS, MAX_DARKNESS, DEFAULT_DARKNESS);
    }

    /** Black at [percent] percent. */
    static int colorFor(int percent) {
        return Math.round(percent * 255f / 100f) << 24;
    }

    /** A box of its own each time, at the darkness and edges the rows set: Litho mounts a background per component. */
    private static Drawable box() {
        return box(false);
    }

    /**
     * {@link #box()}, or with [fits] one that can end where a folded caption's drawn text does once it
     * knows that caption's {@link Reach} (#490).
     */
    private static Drawable box(boolean fits) {
        float density = Resources.getSystem().getDisplayMetrics().density;
        int color = colorFor(darknessPercent(Settings.TEXT_BOX_DARKNESS.get()));
        if (Settings.SOFT_TEXT_BOXES.get()) return new SoftBox(color, CORNER_DP * density, SOFT_DP * density);
        GradientDrawable box = fits ? new FittedBox() : new GradientDrawable();
        box.setColor(color);
        box.setCornerRadius(CORNER_DP * density);
        return box;
    }

    /** {@link #box()} for a full-screen video's date, drawn {@link #dateLift} higher so the date sits in its middle (#706). */
    private static Drawable dateBox() {
        float density = Resources.getSystem().getDisplayMetrics().density;
        int color = colorFor(darknessPercent(Settings.TEXT_BOX_DARKNESS.get()));
        if (Settings.SOFT_TEXT_BOXES.get()) {
            SoftBox soft = new SoftBox(color, CORNER_DP * density, SOFT_DP * density);
            soft.date = true;
            return soft;
        }
        GradientDrawable box = new DateBox();
        box.setColor(color);
        box.setCornerRadius(CORNER_DP * density);
        return box;
    }

    /**
     * How far up a full-screen video's date box draws, in px, so the date's letters sit in its middle
     * (#706): half the box's height less where the letters' middle sits down the date's line, the box's
     * height less Facebook's {@link #DATE_PADDING_DP} under it. None on a box too short to hold that room.
     */
    static float dateLift(Rect bounds, float density) {
        float line = bounds.height() - DATE_PADDING_DP * density;
        if (line <= 0) return 0;
        return Math.max(0, bounds.height() / 2f - line * DATE_INK_MIDDLE);
    }

    /** {@link #dateLift(Rect, float)} at the screen's density, logged the first time it raises a box. */
    private static float dateLift(Rect bounds) {
        float lift = dateLift(bounds, Resources.getSystem().getDisplayMetrics().density);
        if (lift > 0 && !loggedDateLift) {
            loggedDateLift = true;
            int px = Math.round(lift);
            Logger.printDebug(() -> "Full post text: a full-screen video's date box draws " + px
                    + " px higher, so the date sits in its middle");
        }
        return lift;
    }

    /**
     * The hook, right before a reel caption's text component is built, handed its line limit and its
     * text. Answers the box for an open caption while Dark box behind open captions is on, and for a
     * folded one while Dark box behind folded captions is, otherwise null, which keeps Facebook's look.
     * A reel with no caption still builds an empty one, and a box behind it drew as a thin dark line
     * under the reel's name (#490), so a caption with nothing to show gets null too.
     */
    public static Drawable forCaption(int maxLines, @Nullable CharSequence text) {
        // Only the box made right here, for a folded caption, is left for foldedText to find.
        FOLDED_BOX.remove();
        try {
            HookStatus.bound(FAMILY, BACKDROP);
            boolean open = maxLines == Integer.MAX_VALUE;
            // A folded caption shows a few lines; a limit of none shows no text to put a box behind.
            boolean folded = !open && maxLines > 0;
            if (!(open || folded) || !shows(text) || !Utils.settingsReady()) return null;
            if (open ? !Settings.DIM_OPEN_REEL_CAPTIONS.get() : !Settings.DIM_FOLDED_REEL_CAPTIONS.get()) return null;
            HookStatus.invoked(FAMILY);
            if (open) {
                HookStatus.counted(FAMILY, DIMMED);
                if (!logged) {
                    logged = true;
                    Logger.printDebug(() -> "Full post text: an open reel caption got its dark box");
                }
            } else {
                HookStatus.counted(FAMILY, FOLDED_DIMMED);
                if (!loggedFolded) {
                    loggedFolded = true;
                    Logger.printDebug(() -> "Full post text: a folded reel caption got its dark box, "
                            + maxLines + " lines");
                }
                // Facebook cuts a folded caption's last line short of the caption's width to fit its
                // "more", so this box ends where the drawn text does once foldedText ties it to the text.
                Drawable box = box(true);
                FOLDED_BOX.set(box);
                return box;
            }
            // A long open caption scrolls in a window of its own, so its box is one that keeps its corners there (#706).
            return box(true);
        } catch (Throwable failure) {
            HookStatus.threw(FAMILY, BACKDROP, failure);
            return null;
        }
    }

    /**
     * The hook, right after a caption got its box from {@link #forCaption}: whether the caption may be
     * as wide as its text instead of the reel, so the box ends where the text does (#490). A caption
     * whose text runs the other way from the screen (Arabic on an English phone) stays as wide as the
     * reel, since a narrow one would move to the other side.
     */
    public static boolean hugsText(@Nullable CharSequence text) {
        try {
            HookStatus.bound(FAMILY, HUGS);
            if (text == null || text.length() == 0) return false;
            boolean rtlText = TextDirectionHeuristics.FIRSTSTRONG_LTR.isRtl(text, 0, text.length());
            if (rtlText != rtlScreen()) return false;
            HookStatus.counted(FAMILY, HUGGED);
            if (!loggedHug) {
                loggedHug = true;
                Logger.printDebug(() -> "Full post text: a boxed reel caption is as wide as its text");
            }
            return true;
        } catch (Throwable failure) {
            HookStatus.threw(FAMILY, HUGS, failure);
            return false;
        }
    }

    /**
     * The hook, in the box's helper right after a boxed caption is made as wide as its text: a folded
     * caption with more paragraphs than lines comes back as a copy marked with its line limit and the
     * "more" Facebook ends it with, so {@link #desiredWidth} can measure it to what it shows (#490).
     * Anything else comes back as it was.
     * <p>
     * [keepsLast] is Facebook's own switch for where it cuts the last line shown to fit the "more":
     * non-zero when the cut keeps the line's last character, 0 when it drops it, -1 when the patch
     * didn't find the switch.
     */
    public static CharSequence foldedText(@Nullable CharSequence text, int maxLines, @Nullable CharSequence more, int keepsLast) {
        // The box forCaption made a moment ago in this same helper for a folded caption, or null.
        Drawable box = FOLDED_BOX.get();
        FOLDED_BOX.remove();
        try {
            HookStatus.bound(FAMILY, FOLD);
            CharSequence marked = marked(text, maxLines, more, keepsLast);
            // A caption marked a moment ago is this helper's own copy, so it can take the span itself.
            return box == null ? marked : reaching(marked, maxLines, box, marked != text);
        } catch (Throwable failure) {
            HookStatus.threw(FAMILY, FOLD, failure);
            return text;
        }
    }

    /**
     * Ties a folded caption's [box] to the caption's {@link Reach}, and gives the caption the {@link TextEnd}
     * that tells the reach how wide Facebook draws it, on a copy unless it carries one already (#490). A
     * caption with a span that asks not to be copied comes back as it was, and its box stays its width.
     * [own] is a caption copied here a moment ago, which nothing else holds yet.
     */
    static CharSequence reaching(@Nullable CharSequence text, int maxLines, Drawable box, boolean own) {
        if (text == null || text.length() == 0) return text;
        String key = maxLines + "/" + text;
        Reach reach;
        synchronized (REACHES) {
            reach = REACHES.get(key);
            if (reach == null) {
                reach = new Reach();
                REACHES.put(key, reach);
            }
        }
        if (box instanceof SoftBox) ((SoftBox) box).reach = reach;
        else if (box instanceof FittedBox) ((FittedBox) box).reach = reach;
        if (!(text instanceof Spanned)) return withTextEnd(new SpannableString(text), reach);
        Spanned spanned = (Spanned) text;
        for (TextEnd end : spanned.getSpans(0, spanned.length(), TextEnd.class)) {
            if (end.reach == reach) return text;
        }
        if (spanned.getSpans(0, spanned.length(), NoCopySpan.class).length > 0) return text;
        return withTextEnd(own && text instanceof SpannableString ? (SpannableString) text : new SpannableString(text), reach);
    }

    private static SpannableString withTextEnd(SpannableString text, Reach reach) {
        for (TextEnd earlier : text.getSpans(0, text.length(), TextEnd.class)) text.removeSpan(earlier);
        text.setSpan(new TextEnd(reach), 0, text.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        return text;
    }

    /** What {@link #foldedText} makes of a folded caption without its box: marked with what it shows, or as it was. */
    private static CharSequence marked(@Nullable CharSequence text, int maxLines, @Nullable CharSequence more, int keepsLast) {
        if (text == null || text instanceof FoldedCaption || more == null || more.length() == 0) return text;
        if (maxLines < 1 || maxLines == Integer.MAX_VALUE || !hidesParagraphs(text, maxLines)) return text;
        // A copy leaves out spans that ask not to be copied, so a caption carrying one keeps Facebook's width.
        if (text instanceof Spanned && ((Spanned) text).getSpans(0, text.length(), NoCopySpan.class).length > 0) {
            return text;
        }
        int keeps = keepsLast < 0 ? -1 : keepsLast == 0 ? 0 : 1;
        FoldedCaption folded = new FoldedCaption(text, maxLines, more, keeps);
        anyMarked = true;
        HookStatus.counted(FAMILY, FOLD_MARKED);
        if (!loggedMarked) {
            loggedMarked = true;
            String cut = keeps < 0 ? "not known" : keeps == 0 ? "drops" : "keeps";
            Logger.printDebug(() -> "Full post text: a boxed folded reel caption is marked with its "
                    + maxLines + " lines to measure; Facebook's cut for its more " + cut + " the last character");
        }
        return folded;
    }

    /** Whether [text] has more paragraphs than [lines]: something after its [lines]th line break. */
    static boolean hidesParagraphs(CharSequence text, int lines) {
        int breaks = 0;
        for (int at = 0; at < text.length() - 1; at++) {
            if (text.charAt(at) == '\n' && ++breaks >= lines) return true;
        }
        return false;
    }

    /**
     * The hook in Facebook's text layout build, in place of {@link Layout#getDesiredWidth(CharSequence,
     * TextPaint)}, which gives a text its widest paragraph's width. Same answer for every text but a
     * caption {@link #foldedText} marked, which gets the width of what it shows: its first paragraphs and
     * the "more" after the last of them. A hidden paragraph wider than those made a folded caption, and
     * the box fitted to it, run to the reel's edge past a short first line. A first line with its "more"
     * wider than every paragraph had no room for the "more", so Facebook cut the line to fit it, "#P...
     * more" for "#Prayer" (#490). Facebook's layout still stops at the reel's width.
     * <p>
     * The caption is found by its {@link Fold} mark, which also comes along on a copy: 588's text
     * component runs a caption through Facebook's text processor before laying it out, and what that
     * hands back is a new text with the caption's spans, not the marked caption itself.
     */
    public static float desiredWidth(CharSequence text, TextPaint paint) {
        float widest = Layout.getDesiredWidth(text, paint);
        if (!anyMarked || !(text instanceof Spanned)) return widest;
        try {
            Fold fold = foldOf((Spanned) text);
            if (fold == null) return widest;
            HookStatus.bound(FAMILY, MEASURE);
            if (!(text instanceof FoldedCaption) && !loggedCopy) {
                loggedCopy = true;
                String kind = text.getClass().getName();
                Logger.printDebug(() -> "Full post text: Facebook measures a copy of a folded reel caption, a " + kind);
            }
            float shown = fold.shownWidth(text, paint);
            // Measuring a paragraph alone can differ from measuring it in the whole text by a hair.
            if (Math.abs(shown - widest) < 0.5f) return widest;
            HookStatus.counted(FAMILY, FOLD_FITTED);
            if (!loggedFold) {
                loggedFold = true;
                Logger.printDebug(() -> "Full post text: a boxed folded reel caption is as wide as what it shows");
            }
            return shown;
        } catch (Throwable failure) {
            HookStatus.threw(FAMILY, MEASURE, failure);
            return widest;
        }
    }

    /**
     * A folded caption's text with its line limit and the "more" Facebook ends it with (#490). A copy of
     * the caption, spans and all, so it draws, reads and taps the same, marked over its whole text with
     * its {@link Fold}. It's equal only to another one folded the same way, so a layout Facebook keeps
     * for the plain caption never stands in for it.
     */
    static final class FoldedCaption extends SpannableString {
        final int lines;
        final CharSequence more;
        final int keepsLast;

        FoldedCaption(CharSequence source, int lines, CharSequence more, int keepsLast) {
            super(source);
            this.lines = lines;
            this.more = more;
            this.keepsLast = keepsLast;
            // A caption copied from one marked before carries that mark; this one goes by its own.
            for (Fold earlier : getSpans(0, length(), Fold.class)) removeSpan(earlier);
            setSpan(new Fold(lines, more, keepsLast), 0, length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        }

        @Override
        public boolean equals(Object other) {
            if (!(other instanceof FoldedCaption)) return false;
            FoldedCaption folded = (FoldedCaption) other;
            return lines == folded.lines && keepsLast == folded.keepsLast && TextUtils.equals(more, folded.more)
                    && super.equals(other);
        }

        @Override
        public int hashCode() {
            return super.hashCode() * 31 + lines;
        }
    }

    /** The {@link Fold} [text] is marked with, or null. */
    @Nullable
    static Fold foldOf(Spanned text) {
        Fold[] folds = text.getSpans(0, text.length(), Fold.class);
        return folds.length == 0 ? null : folds[0];
    }

    /**
     * The mark over a {@link FoldedCaption}'s whole text: its line limit and the "more" Facebook ends it
     * with (#490). A span, so it comes along on a copy Facebook makes of the caption with its spans. Two
     * marks folding the same way are equal, so they leave the caption's own equality as it was.
     */
    static final class Fold {
        final int lines;
        final CharSequence more;
        /** Whether Facebook's cut for the "more" keeps the last shown line's last character: 1, 0, or -1 for not known. */
        final int keepsLast;

        Fold(int lines, CharSequence more, int keepsLast) {
            this.lines = lines;
            this.more = more;
            this.keepsLast = keepsLast;
        }

        /**
         * The widest of [text]'s first [lines] paragraphs, the last of them with the "more" Facebook cuts
         * it for: as wide as a folded caption gets when no paragraph it shows wraps. One that wraps is
         * wider than the reel, which leaves the caption as wide as the reel too.
         */
        float shownWidth(CharSequence text, TextPaint paint) {
            float earlier = 0;
            float last = 0;
            int start = 0;
            int lastStart = 0;
            int lastEnd = 0;
            for (int line = 0; line < lines && start < text.length(); line++) {
                int end = TextUtils.indexOf(text, '\n', start);
                if (end < 0) end = text.length();
                earlier = Math.max(earlier, last);
                last = Layout.getDesiredWidth(text, start, end, paint);
                lastStart = start;
                lastEnd = end;
                start = end + 1;
            }
            float moreWidth = Layout.getDesiredWidth(more, paint);
            float cut = cutWidth(text, lastStart, lastEnd, paint, moreWidth);
            if (cut < 0) {
                // Room for the whole line, its "more" and a space, measured both ways Facebook measures it.
                float whole = Math.max(last, paint.measureText(text, lastStart, lastEnd));
                cut = whole + moreWidth + paint.measureText(" ");
                if (keepsLast >= 0 && !loggedLoose) {
                    loggedLoose = true;
                    Logger.printDebug(() -> "Full post text: a folded reel caption's last line was measured with room to spare");
                }
            }
            return Math.max(earlier, cut);
        }

        /**
         * How wide a folded caption needs to be for Facebook's cut of its last shown paragraph, [start,
         * end), to keep what it keeps at the reel's full width, with the "more" after it on the same line.
         * -1 when that can't be worked out, and the caller leaves room to spare.
         * <p>
         * 588's text component cuts that line at the character nearest to the caption's width less the
         * "more", by the line's plain characters, then one character sooner unless Facebook's switch for
         * it is on, and puts the "more" after the cut (LX/02vm;->truncateText). Measured for the whole line
         * and its "more", the caption was one character and a space wider than what it shows, since the
         * cut dropped the line's last character anyway, "house... more" for "house?" on the S22 (#490).
         * This width is the least that still keeps the cut where it is at the reel's width.
         */
        float cutWidth(CharSequence text, int start, int end, TextPaint paint, float moreWidth) {
            if (keepsLast < 0 || start >= end || end >= text.length() || text.charAt(end) != '\n') return -1;
            if (TextDirectionHeuristics.FIRSTSTRONG_LTR.isRtl(text, start, end - start)) return -1;
            // A picture in the line moves the cut to its own start, which this doesn't work out.
            if (text instanceof Spanned && ((Spanned) text).getSpans(start, end, ReplacementSpan.class).length > 0) return -1;
            String plain = text.toString();
            // Facebook's line runs through its line break.
            int lineEnd = end + 1;
            float through = paint.getRunAdvance(plain, start, lineEnd, start, lineEnd, false, lineEnd);
            // The nearest place at the reel's width, far past the line: before the line break where the
            // font gives it no width, as a phone's does, so the cut drops the last character there too.
            int far = paint.getOffsetForAdvance(plain, start, lineEnd, start, lineEnd, false, through + 1000f);
            if (far < end || far > lineEnd) return -1;
            BreakIterator characters = BreakIterator.getCharacterInstance();
            characters.setText(plain);
            int previous = characters.preceding(far);
            if (previous < start) return -1;
            float reach = paint.getRunAdvance(plain, start, lineEnd, start, lineEnd, false, far);
            float before = paint.getRunAdvance(plain, start, lineEnd, start, lineEnd, false, previous);
            // Past halfway into the character before it, the nearest place is that one too.
            float advance = (before + reach) / 2 + 0.5f;
            if (paint.getOffsetForAdvance(plain, start, lineEnd, start, lineEnd, false, advance) != far) return -1;
            int cut = far;
            if (keepsLast == 0) {
                cut = far - 1;
                if (Character.isLowSurrogate(plain.charAt(cut))) cut = characters.preceding(cut);
                if (cut < start) return -1;
            }
            // Android's own end ellipsis on the last line keeps the cut before the line break.
            cut = Math.min(cut, end);
            float shown = Layout.getDesiredWidth(text, start, cut, paint) + moreWidth;
            // That ellipsis mustn't cut the line any sooner.
            float ellipsized = Layout.getDesiredWidth(text, start, end, paint) + paint.measureText(ELLIPSIS);
            return Math.max(advance + moreWidth, Math.max(shown, ellipsized));
        }

        @Override
        public boolean equals(Object other) {
            return other instanceof Fold && lines == ((Fold) other).lines && keepsLast == ((Fold) other).keepsLast
                    && TextUtils.equals(more, ((Fold) other).more);
        }

        @Override
        public int hashCode() {
            return (lines * 31 + more.toString().hashCode()) * 3 + keepsLast + 1;
        }
    }

    /** Whether the app lays its screens out right to left, from its language. */
    static boolean rtlScreen() {
        return TextUtils.getLayoutDirectionFromLocale(Locale.getDefault()) == View.LAYOUT_DIRECTION_RTL;
    }

    /** Whether [text] has a character that draws: not null, and more than spaces, line breaks and zero-width marks. */
    static boolean shows(@Nullable CharSequence text) {
        if (text == null) return false;
        for (int at = 0; at < text.length(); ) {
            int c = Character.codePointAt(text, at);
            if (!Character.isWhitespace(c) && !Character.isSpaceChar(c) && Character.getType(c) != Character.FORMAT) return true;
            at += Character.charCount(c);
        }
        return false;
    }

    /**
     * The hook, right after a name in the stories row goes into its text builder, and right before an
     * open story's title goes into its container. Answers the box while Dark box behind story names is
     * on, otherwise null.
     */
    public static Drawable forStoryName() {
        try {
            HookStatus.bound(FAMILY, STORY_NAME);
            if (!Utils.settingsReady() || !Settings.DIM_STORY_NAMES.get()) return null;
            HookStatus.invoked(FAMILY);
            HookStatus.counted(FAMILY, STORY_NAMED);
            if (!loggedStory) {
                loggedStory = true;
                Logger.printDebug(() -> "Full post text: a story name got its dark box");
            }
            return box();
        } catch (Throwable failure) {
            HookStatus.threw(FAMILY, STORY_NAME, failure);
            return null;
        }
    }

    /**
     * The hook, right after the reel's author component makes its post header's props. Marks them
     * while a switch that treats a reel's header apart is on, so the header knows it's drawing a
     * reel's name: Dark box behind reel names boxes it, Show full reel names lets it wrap, and the
     * other two leave it as Facebook drew it.
     */
    public static void reelAuthor(@Nullable Object props) {
        try {
            if (props != null && Utils.settingsReady() && (Settings.DIM_REEL_NAMES.get()
                    || Settings.DIM_FEED_VIDEO_NAMES.get() || Settings.SHOW_FULL_NAMES.get()
                    || Settings.SHOW_FULL_REEL_NAMES.get())) {
                REEL_AUTHORS.add(props);
            }
        } catch (Throwable failure) {
            HookStatus.threw(FAMILY, REEL_NAME, failure);
        }
    }

    /**
     * The hook, as the post header starts building its name from [props]: a feed post's or a reel's.
     * [look] is how the header is drawn (an enum such as DEFAULT or ON_MEDIA), or null when the build
     * doesn't hand it over.
     */
    public static void header(@Nullable Object props, @Nullable Object look) {
        try {
            boolean reel = props != null && !REEL_AUTHORS.isEmpty() && REEL_AUTHORS.contains(props);
            REEL_HEADER.set(reel);
            MEDIA_HEADER.set(!reel && onMedia(look));
        } catch (Throwable failure) {
            REEL_HEADER.set(false);
            MEDIA_HEADER.set(false);
            HookStatus.threw(FAMILY, REEL_NAME, failure);
        }
    }

    /** Whether the header's [look] draws it over a photo or a video. Each look is logged the first time it's seen. */
    static boolean onMedia(@Nullable Object look) {
        if (!(look instanceof Enum)) return false;
        String name = ((Enum<?>) look).name();
        if (LOOKS_LOGGED.size() < 16 && LOOKS_LOGGED.add(name)) {
            Logger.printDebug(() -> "Full post text: a post header drawn in its " + name + " look");
        }
        for (String media : MEDIA_LOOKS) {
            if (name.startsWith(media)) return true;
        }
        return false;
    }

    /**
     * The hook, right after the post header reads how many lines its name may take (#533). With Show
     * full names on, a feed post's name cut to fewer than {@link #FULL_NAME_LINES} lines gets that many,
     * so a long one wraps onto the next line; a name that fits still takes one. A reel's name gets the
     * same with Show full reel names on instead (#649). Every name with its switch off, paused or
     * before the settings are ready keeps Facebook's limit.
     */
    public static int nameLines(int lines) {
        try {
            HookStatus.bound(FAMILY, NAME_LINES);
            if (lines < 1 || lines >= FULL_NAME_LINES) return lines;
            boolean reel = Boolean.TRUE.equals(REEL_HEADER.get());
            if (!Utils.settingsReady() || !(reel ? Settings.SHOW_FULL_REEL_NAMES : Settings.SHOW_FULL_NAMES).get()) {
                return lines;
            }
            HookStatus.invoked(FAMILY);
            HookStatus.counted(FAMILY, reel ? REEL_NAME_WIDENED : NAME_WIDENED);
            if (reel ? !loggedReelLines : !loggedLines) {
                if (reel) loggedReelLines = true;
                else loggedLines = true;
                Logger.printDebug(() -> "Full post text: a " + (reel ? "reel" : "post") + "'s name may take "
                        + FULL_NAME_LINES + " lines instead of " + lines);
            }
            return FULL_NAME_LINES;
        } catch (Throwable failure) {
            HookStatus.threw(FAMILY, NAME_LINES, failure);
            return lines;
        }
    }

    /**
     * The hook, right before a reel's author line cuts its name to a number of letters and ends it in
     * "..." (#649): 16 with two badges after the name, 20 otherwise. With Show full reel names on the name
     * keeps all its letters and wraps onto the lines {@link #nameLines} gives it. Off, paused or before
     * the settings are ready, Facebook's count stays.
     */
    public static int reelNameChars(@Nullable String name, int chars) {
        try {
            HookStatus.bound(FAMILY, REEL_NAME_CHARS);
            if (chars < 1 || chars >= FULL_NAME_CHARS) return chars;
            if (!Utils.settingsReady() || !Settings.SHOW_FULL_REEL_NAMES.get()) return chars;
            if (name != null && name.length() > chars) {
                HookStatus.invoked(FAMILY);
                HookStatus.counted(FAMILY, REEL_NAME_UNCUT);
                if (!loggedReelChars) {
                    loggedReelChars = true;
                    Logger.printDebug(() -> "Full post text: a reel's name keeps its " + name.length()
                            + " letters instead of " + chars);
                }
            }
            return FULL_NAME_CHARS;
        } catch (Throwable failure) {
            HookStatus.threw(FAMILY, REEL_NAME_CHARS, failure);
            return chars;
        }
    }

    /**
     * The hook, right after the post header hands its text builder the name. Answers the box while
     * Dark box behind reel names is on and the header builds from a reel author's props, or while Dark
     * box behind feed video names is on and a feed post's header is drawn over its video; otherwise
     * null. A name going into a column with the line under it gets null: the column takes the box
     * ({@link #forNameBlock}).
     */
    public static Drawable forReelName() {
        try {
            HookStatus.bound(FAMILY, REEL_NAME);
            if (Boolean.TRUE.equals(NAME_BLOCK_STARTED.get())) return null;
            return nameBox();
        } catch (Throwable failure) {
            HookStatus.threw(FAMILY, REEL_NAME, failure);
            return null;
        }
    }

    /**
     * The hook, as a post header makes the list for the column that holds its name and the line under it
     * (the date, "AI content", a song). The name built next leaves its box to that column (#490).
     */
    public static void nameBlock() {
        NAME_BLOCK_STARTED.set(true);
    }

    /**
     * The hook, right before the post header makes the column holding its name and the line under it.
     * Answers the box the name alone would have got ({@link #forReelName}), so one box covers the name
     * and its date line, with no edge running through the date (#490). Null when no column was started
     * on this thread, or when the name's switch is off.
     */
    public static Drawable forNameBlock() {
        try {
            HookStatus.bound(FAMILY, NAME_BLOCK);
            boolean started = Boolean.TRUE.equals(NAME_BLOCK_STARTED.get());
            NAME_BLOCK_STARTED.set(false);
            return started ? nameBox() : null;
        } catch (Throwable failure) {
            NAME_BLOCK_STARTED.set(false);
            HookStatus.threw(FAMILY, NAME_BLOCK, failure);
            return null;
        }
    }

    /**
     * Whether the name the header on this thread builds gets the box, alone or in the column with the line
     * under it: a reel's with Dark box behind reel names on, a feed post's drawn over its video with Dark
     * box behind feed video names on. Counts nothing.
     */
    private static boolean namesBoxed() {
        boolean reel = Boolean.TRUE.equals(REEL_HEADER.get());
        if (!reel && !Boolean.TRUE.equals(MEDIA_HEADER.get())) return false;
        if (!Utils.settingsReady()) return false;
        return reel ? Settings.DIM_REEL_NAMES.get() : Settings.DIM_FEED_VIDEO_NAMES.get();
    }

    /**
     * The hook, right after the post header hands its text builder the name, beside {@link #forReelName}:
     * a name that gets the box comes back as a {@link FittedName}, so Facebook's text measure makes it as
     * wide as its widest line ({@link #minimallyWide}). Facebook gives a name that wraps all the room it
     * had, and the box ran past the name's last word to the edge of that room (#721, a two-line name over
     * a feed video on 591). Anything else comes back as it was.
     */
    public static CharSequence fitName(@Nullable CharSequence name) {
        try {
            HookStatus.bound(FAMILY, NAME_FIT);
            if (name == null || name.length() == 0 || name instanceof FittedName || !namesBoxed()) return name;
            // A copy leaves out spans that ask not to be copied, so a name carrying one keeps Facebook's width.
            if (name instanceof Spanned && ((Spanned) name).getSpans(0, name.length(), NoCopySpan.class).length > 0) {
                return name;
            }
            anyNameFitted = true;
            return new FittedName(name);
        } catch (Throwable failure) {
            HookStatus.threw(FAMILY, NAME_FIT, failure);
            return name;
        }
    }

    /**
     * The hook at the start of both of Facebook's text width measures (Litho's text component and the
     * primitive text): whether the text laid out in [layout] is made as wide as its widest line. [asked] is
     * what Facebook asked for; a {@link FittedName} also says yes (#721). Facebook's measure does the rest:
     * a text on one line keeps its width, and one that wraps is as wide as its widest line.
     */
    public static boolean minimallyWide(@Nullable Layout layout, boolean asked) {
        if (asked || !anyNameFitted || layout == null) return asked;
        try {
            if (!fitted(layout.getText())) return false;
            HookStatus.bound(FAMILY, NAME_MEASURE);
            if (layout.getLineCount() > 1) {
                HookStatus.counted(FAMILY, NAME_FITTED);
                if (!loggedNameFit) {
                    loggedNameFit = true;
                    Logger.printDebug(() -> "Full post text: a boxed name that wraps is as wide as its widest line");
                }
            }
            return true;
        } catch (Throwable failure) {
            HookStatus.threw(FAMILY, NAME_MEASURE, failure);
            return asked;
        }
    }

    /**
     * The hook beside {@link #minimallyWide}: how much narrower the widest line must be than the room the
     * text had before the measure takes it. 0 for a {@link FittedName}, so the box ends at its widest line
     * even when that's only a little short of the room; [asked], Facebook's own, for anything else.
     */
    public static int minimalThreshold(@Nullable Layout layout, int asked) {
        if (!anyNameFitted || layout == null) return asked;
        try {
            return fitted(layout.getText()) ? 0 : asked;
        } catch (Throwable failure) {
            HookStatus.threw(FAMILY, NAME_MEASURE, failure);
            return asked;
        }
    }

    /** Whether [text] is a name {@link #fitName} marked, or a copy of one with its spans. */
    static boolean fitted(@Nullable CharSequence text) {
        if (text instanceof FittedName) return true;
        return text instanceof Spanned && ((Spanned) text).getSpans(0, text.length(), NameFit.class).length > 0;
    }

    /**
     * A boxed name's text (#721): a copy of the name, spans and all, so it draws, reads and taps the same,
     * marked over its whole text with a {@link NameFit}. It's equal only to another fitted name, so a
     * layout Facebook keeps for the plain name never stands in for it.
     */
    static final class FittedName extends SpannableString {
        FittedName(CharSequence source) {
            super(source);
            for (NameFit earlier : getSpans(0, length(), NameFit.class)) removeSpan(earlier);
            setSpan(NameFit.MARK, 0, length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        }

        @Override
        public boolean equals(Object other) {
            return other instanceof FittedName && super.equals(other);
        }

        @Override
        public int hashCode() {
            return super.hashCode() * 31 + 7;
        }
    }

    /** The mark over a {@link FittedName}: a span, so it comes along on a copy Facebook makes of the name with its spans. */
    static final class NameFit {
        static final NameFit MARK = new NameFit();

        private NameFit() {
        }
    }

    /**
     * The hook, right before the details of a video open in the full-screen player (a feed video, a Page's
     * reel) take the post's date, the line under the caption (#490). Answers the box while Dark box behind
     * open captions or Dark box behind folded captions is on, so the date gets the box the caption above it
     * has, otherwise null, which keeps Facebook's look. The date goes into its own Litho style, so the box
     * covers it alone and never doubles up on the caption's. That style spans Facebook's room under the
     * date too, so the box draws higher by {@link #dateLift} to keep the date in its middle (#706).
     */
    public static Drawable forViewerDate() {
        try {
            HookStatus.bound(FAMILY, VIEWER_DATE);
            if (!Utils.settingsReady()) return null;
            if (!Settings.DIM_OPEN_REEL_CAPTIONS.get() && !Settings.DIM_FOLDED_REEL_CAPTIONS.get()) return null;
            HookStatus.invoked(FAMILY);
            HookStatus.counted(FAMILY, VIEWER_DATED);
            if (!loggedViewerDate) {
                loggedViewerDate = true;
                Logger.printDebug(() -> "Full post text: a full-screen video's date got its dark box");
            }
            return dateBox();
        } catch (Throwable failure) {
            HookStatus.threw(FAMILY, VIEWER_DATE, failure);
            return null;
        }
    }

    /**
     * The hook, right before a group reel's author line makes the column holding the group's name and the
     * line under it (who posted it, when). Answers the box while Dark box behind reel names is on, otherwise
     * null. A group reel draws that line with a component of its own, never through the post header the
     * other reels' names go through, so {@link #forReelName} never sees it (#490).
     */
    public static Drawable forGroupName() {
        try {
            HookStatus.bound(FAMILY, GROUP_NAME);
            if (!Utils.settingsReady() || !Settings.DIM_REEL_NAMES.get()) return null;
            HookStatus.invoked(FAMILY);
            HookStatus.counted(FAMILY, GROUP_NAMED);
            if (!loggedGroup) {
                loggedGroup = true;
                Logger.printDebug(() -> "Full post text: a group reel's name got its dark box");
            }
            return box();
        } catch (Throwable failure) {
            HookStatus.threw(FAMILY, GROUP_NAME, failure);
            return null;
        }
    }

    /** The box for the name the header on this thread builds, or null: see {@link #forReelName}. */
    private static Drawable nameBox() {
        if (!namesBoxed()) return null;
        boolean reel = Boolean.TRUE.equals(REEL_HEADER.get());
        HookStatus.invoked(FAMILY);
        if (reel) {
            HookStatus.counted(FAMILY, REEL_NAMED);
            if (!loggedReel) {
                loggedReel = true;
                Logger.printDebug(() -> "Full post text: a reel's name got its dark box");
            }
        } else {
            HookStatus.counted(FAMILY, MEDIA_NAMED);
            if (!loggedMedia) {
                loggedMedia = true;
                Logger.printDebug(() -> "Full post text: a name over a feed video got its dark box");
            }
        }
        return box();
    }

    /**
     * How wide a boxed folded caption draws: its widest line as Facebook drew it, the "more" included,
     * or -1 before it has drawn and for a caption with a line that runs right to left (#490). One for
     * each caption, shared by every box made for it. It also keeps how wide the layout those lines
     * were drawn in is, which is the caption's width less its padding.
     */
    static final class Reach {
        private float[] lines = new float[4];
        private int count;
        private WeakReference<CharSequence> drawnText = new WeakReference<>(null);
        private boolean rightToLeft;
        private volatile float width = -1;
        private volatile int room = -1;
        private WeakReference<Drawable> box = new WeakReference<>(null);
        private volatile float drawnWith = -1;
        private volatile int drawnRoom = -1;

        float width() {
            return width;
        }

        /** How wide the layout the caption's lines were drawn in is, or -1 before it has drawn. */
        int room() {
            return room;
        }

        /** A box for this caption drew, ending where [width] and [room] said. */
        void drew(Drawable drawn, float width, int room) {
            if (box.get() != drawn) box = new WeakReference<>(drawn);
            drawnWith = width;
            drawnRoom = room;
        }

        /**
         * One line of the caption as Facebook draws it, [start, end) of [text], number [lineNumber], in a
         * layout [layoutWidth] wide. A box that drew before this width was known is drawn again.
         */
        synchronized void line(CharSequence text, int start, int end, int lineNumber, Paint paint, int layoutWidth) {
            if (lineNumber < 0 || start < 0 || start > end || end > text.length()) return;
            room = layoutWidth > 0 ? layoutWidth : -1;
            if (lineNumber == 0 && drawnText.get() != text) {
                // A new layout: what the last one drew no longer counts.
                drawnText = new WeakReference<>(text);
                count = 0;
                rightToLeft = false;
            }
            int last = end;
            while (last > start && Character.isWhitespace(text.charAt(last - 1))) last--;
            float drawn = 0;
            if (last > start) {
                if (TextDirectionHeuristics.FIRSTSTRONG_LTR.isRtl(text, start, last - start)) rightToLeft = true;
                drawn = paint instanceof TextPaint ? Layout.getDesiredWidth(text, start, last, (TextPaint) paint)
                        : paint.measureText(text, start, last);
            }
            if (lineNumber >= lines.length) lines = Arrays.copyOf(lines, lineNumber + 4);
            for (int skipped = count; skipped < lineNumber; skipped++) lines[skipped] = 0;
            lines[lineNumber] = drawn;
            count = Math.max(count, lineNumber + 1);
            float widest = 0;
            for (int at = 0; at < count; at++) widest = Math.max(widest, lines[at]);
            float now = rightToLeft || widest <= 0 ? -1 : widest;
            if (Math.abs(now - width) > 0.5f) width = now;
            Drawable shown = box.get();
            if (shown != null && (Math.abs(width - drawnWith) > 0.5f || room != drawnRoom)) shown.invalidateSelf();
        }
    }

    /**
     * The span over a boxed folded caption that sees it drawn: Android hands it each line Facebook draws,
     * the "more" included, and it tells the caption's {@link Reach} how wide they are (#490). It draws
     * nothing. Two over one caption's {@link Reach} are equal, so they leave the caption's equality as it was.
     */
    static final class TextEnd implements LineBackgroundSpan {
        final Reach reach;

        TextEnd(Reach reach) {
            this.reach = reach;
        }

        @Override
        public void drawBackground(@NonNull Canvas canvas, @NonNull Paint paint, int left, int right, int top,
                int baseline, int bottom, @NonNull CharSequence text, int start, int end, int lineNumber) {
            try {
                reach.line(text, start, end, lineNumber, paint, right - left);
            } catch (Throwable failure) {
                HookStatus.threw(FAMILY, FOLD, failure);
            }
        }

        @Override
        public boolean equals(Object other) {
            return other instanceof TextEnd && ((TextEnd) other).reach == reach;
        }

        @Override
        public int hashCode() {
            return System.identityHashCode(reach);
        }
    }

    /**
     * Where a folded caption's box ends: its padding past the end of the widest line Facebook drew in
     * it, or the caption's own edge before that's known, when the box is laid out right to left, or when
     * the text is as wide as the caption (#490). Facebook cuts a folded caption's last line a character
     * short of the caption's width to fit its "more", and the box ran up to a character and a half past
     * the "more" on the S22.
     * <p>
     * The box is the caption's background, so it covers the caption's padding too, and the text starts
     * that far in from its left edge (10 px each side on the S22). Ending the box at its left edge plus
     * the text's width left the "more"'s last letter out by that much, so the box gives up only the part
     * of the layout the text leaves empty: what the box is wider than the layout is its padding, and the
     * same padding stays past the "more".
     */
    static int fittedRight(Drawable box, @Nullable Reach reach, Rect bounds) {
        if (reach == null) return bounds.right;
        float width = reach.width();
        int room = reach.room();
        reach.drew(box, width, room);
        if (width <= 0 || box.getLayoutDirection() != View.LAYOUT_DIRECTION_LTR) return bounds.right;
        int padding = room > 0 ? Math.max(0, bounds.width() - room) : 0;
        int right = Math.min(bounds.right, bounds.left + padding + (int) Math.ceil(width));
        if (right < bounds.right && !loggedReach) {
            loggedReach = true;
            int spare = bounds.right - right;
            Logger.printDebug(() -> "Full post text: a folded reel caption's box ends where its text does, "
                    + spare + " px short of the caption's edge");
        }
        return right;
    }

    /**
     * The window a ScrollView holding [host] shows, in [host]'s own coordinates, or null when none holds
     * it. A long open caption scrolls in one of its own (S22 [34,1528][900,2010]), which cut its box off
     * square where the caption ran past it (#706). Only a ScrollView counts, never the Reels pager,
     * whose edges a box only crosses on its way out.
     */
    @Nullable
    static Rect scrollWindow(@Nullable View host) {
        if (host == null) return null;
        ViewParent parent = host.getParent();
        while (parent instanceof View) {
            View view = (View) parent;
            // androidx's NestedScrollView names itself a ScrollView too.
            CharSequence kind = view.getAccessibilityClassName();
            if (view instanceof ScrollView || (kind != null && "android.widget.ScrollView".contentEquals(kind))) {
                int[] at = new int[2];
                int[] window = new int[2];
                host.getLocationInWindow(at);
                view.getLocationInWindow(window);
                boolean clipsPadding = view instanceof ViewGroup && ((ViewGroup) view).getClipToPadding();
                return windowIn(at, window, view.getWidth(), view.getHeight(), clipsPadding ? new Rect(view.getPaddingLeft(),
                        view.getPaddingTop(), view.getPaddingRight(), view.getPaddingBottom()) : new Rect());
            }
            parent = view.getParent();
        }
        return null;
    }

    /**
     * A scroller's window in its child's coordinates: the scroller at [window] in the screen's window,
     * [width] by [height] less its [padding], seen from a child at [at].
     */
    static Rect windowIn(int[] at, int[] window, int width, int height, Rect padding) {
        int left = window[0] - at[0];
        int top = window[1] - at[1];
        return new Rect(left + padding.left, top + padding.top, left + width - padding.right, top + height - padding.bottom);
    }

    /**
     * Where a box with [bounds] draws: the part [window] shows, so its corners stay round where a
     * ScrollView cuts it (#706), or all of [bounds] with no window or none of it in sight.
     */
    static void shownPart(Rect bounds, @Nullable Rect window, RectF out) {
        out.set(bounds);
        if (window == null) return;
        if (!out.intersect(window.left, window.top, window.right, window.bottom)) out.set(bounds);
    }

    /** The view a drawable draws into, through any drawable wrapping it, or null. */
    @Nullable
    static View hostOf(Drawable box) {
        Drawable.Callback callback = box.getCallback();
        for (int depth = 0; callback instanceof Drawable && depth < 4; depth++) callback = ((Drawable) callback).getCallback();
        return callback instanceof View ? (View) callback : null;
    }

    /**
     * Redraws a box as the ScrollView holding it scrolls, so its round corners follow the window's edge;
     * a scroll moves the caption without drawing it again. Lets go once the box leaves its view.
     */
    static final class ScrollWatch implements ViewTreeObserver.OnScrollChangedListener {
        private final WeakReference<Drawable> box;
        private final WeakReference<View> host;
        private final ViewTreeObserver observer;
        private final Rect last = new Rect();

        ScrollWatch(Drawable box, View host, Rect window) {
            this.box = new WeakReference<>(box);
            this.host = new WeakReference<>(host);
            this.observer = host.getViewTreeObserver();
            last.set(window);
        }

        /** Starts watching [host]'s scrolls for [box], once per box and view. */
        @Nullable
        static ScrollWatch start(@Nullable ScrollWatch watch, Drawable box, View host, Rect window) {
            if (watch != null && watch.host.get() == host && watch.observer.isAlive()) return watch;
            if (watch != null) watch.stop();
            ScrollWatch started = new ScrollWatch(box, host, window);
            if (!started.observer.isAlive()) return null;
            started.observer.addOnScrollChangedListener(started);
            return started;
        }

        void stop() {
            if (observer.isAlive()) observer.removeOnScrollChangedListener(this);
        }

        @Override
        public void onScrollChanged() {
            try {
                Drawable drawable = box.get();
                View view = host.get();
                if (drawable == null || view == null || hostOf(drawable) != view || !view.isAttachedToWindow()) {
                    stop();
                    return;
                }
                Rect window = scrollWindow(view);
                if (window == null) {
                    stop();
                    drawable.invalidateSelf();
                    return;
                }
                if (window.equals(last)) return;
                last.set(window);
                drawable.invalidateSelf();
            } catch (Throwable failure) {
                stop();
            }
        }
    }

    /** The window a box's view scrolls it in, watched for scrolls, or null when it has none. */
    @Nullable
    private static Rect watchedWindow(Drawable box, @Nullable ScrollWatch[] watch) {
        View host = hostOf(box);
        Rect window = scrollWindow(host);
        if (window != null && watch != null) watch[0] = ScrollWatch.start(watch[0], box, host, window);
        if (window != null && !loggedScrollWindow) {
            loggedScrollWindow = true;
            Logger.printDebug(() -> "Full post text: a scrolling caption's box keeps its round corners at its window's edge");
        }
        return window;
    }

    /** The flat box behind a folded caption, which ends where the drawn text does ({@link #fittedRight}). */
    static final class FittedBox extends GradientDrawable {
        volatile Reach reach;
        private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF rect = new RectF();
        private final ScrollWatch[] watch = new ScrollWatch[1];

        @Override
        public void draw(@NonNull Canvas canvas) {
            Rect bounds = getBounds();
            int right = fittedRight(this, reach, bounds);
            Rect window = watchedWindow(this, watch);
            shownPart(bounds, window, rect);
            boolean whole = rect.left == bounds.left && rect.top == bounds.top && rect.right == bounds.right && rect.bottom == bounds.bottom;
            if (right >= bounds.right && whole) {
                super.draw(canvas);
                return;
            }
            // Drawn here at the narrower width: new bounds on the drawable itself would redraw it again and again.
            int color = getColor() == null ? 0 : getColor().getDefaultColor();
            fill.setColor(color);
            fill.setAlpha(Math.round((color >>> 24) * getAlpha() / 255f));
            fill.setColorFilter(getColorFilter());
            rect.right = Math.min(rect.right, right);
            float corner = getCornerRadius();
            canvas.drawRoundRect(rect, corner, corner, fill);
        }
    }

    /**
     * The flat box behind a full-screen video's date, drawn {@link #dateLift} higher than its bounds, into
     * the room Facebook leaves above the date, so the date sits in its middle (#706).
     */
    static final class DateBox extends GradientDrawable {
        @Override
        public void draw(@NonNull Canvas canvas) {
            int saved = canvas.save();
            canvas.translate(0, -dateLift(getBounds()));
            super.draw(canvas);
            canvas.restoreToCount(saved);
        }
    }

    /**
     * Soft box edges: the box stays whole under the text and fades out past its edge, so it has no
     * hard line. It carries no padding, so the text keeps its place.
     */
    static final class SoftBox extends Drawable {
        final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        final float corner;
        final float blur;
        private final int alpha;
        private final RectF rect = new RectF();
        /** A folded caption's, for its box to end where its text does (#490); null for every other box. */
        volatile Reach reach;
        /** A full-screen video's date's, drawn {@link #dateLift} higher so the date sits in its middle (#706). */
        boolean date;
        private final ScrollWatch[] watch = new ScrollWatch[1];

        SoftBox(int color, float corner, float blur) {
            this.corner = corner;
            this.blur = blur;
            alpha = color >>> 24;
            paint.setColor(color);
            // SOLID keeps the inside as it is and blurs only outward.
            paint.setMaskFilter(new BlurMaskFilter(blur, BlurMaskFilter.Blur.SOLID));
        }

        @Override
        public void draw(@NonNull Canvas canvas) {
            Rect bounds = getBounds();
            int right = fittedRight(this, reach, bounds);
            shownPart(bounds, watchedWindow(this, watch), rect);
            // Where a window cuts the box, its fade starts inside the window, where it shows.
            if (rect.top > bounds.top) rect.top += blur;
            if (rect.bottom < bounds.bottom) rect.bottom -= blur;
            rect.right = Math.min(rect.right, right);
            if (date) rect.offset(0, -dateLift(bounds));
            canvas.drawRoundRect(rect, corner, corner, paint);
        }

        @Override
        public void setAlpha(int fade) {
            paint.setAlpha(Math.round(alpha * fade / 255f));
            invalidateSelf();
        }

        @Override
        public void setColorFilter(@Nullable ColorFilter filter) {
            paint.setColorFilter(filter);
            invalidateSelf();
        }

        @Override
        public int getOpacity() {
            return PixelFormat.TRANSLUCENT;
        }
    }
}
