/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.extension.facebook.comments;

import android.content.Context;
import android.graphics.Paint;
import android.icu.lang.UCharacter;
import android.icu.lang.UProperty;
import android.icu.text.UnicodeSet;
import android.os.Build;
import android.text.Editable;
import android.text.Selection;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.ViewGroup;
import android.view.ViewParent;
import android.widget.BaseAdapter;
import android.widget.EditText;
import android.widget.GridView;
import android.widget.TextView;

import androidx.annotation.Nullable;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.function.IntPredicate;
import java.util.function.Predicate;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;

/**
 * The plain emoji grid that covers Facebook's stickers in the comment box's drawer (#624). A tap
 * types the emoji into the comment box at its cursor, the way a keyboard would, and nothing more:
 * the comment still waits for its Send button, so nothing here can post.
 *
 * <p>The grid holds every emoji the phone draws, the way Messenger's picker does: the symbols that
 * show as text unless asked, keycaps, flags, and the joined ones (professions, families, the rainbow
 * flag), not only the characters that show as emoji on their own, which left out hearts, flags and
 * every profession, so the grid read as a partial set.
 */
public final class PlainEmoji {
    /**
     * The blocks the grid shows first, in this order, as first and last code points: smileys and
     * people first. Emoji outside them come after, then keycaps, then flags.
     */
    static final int[][] BLOCKS = {
            {0x1F600, 0x1F64F}, // Emoticons
            {0x1F900, 0x1F9FF}, // Supplemental Symbols and Pictographs
            {0x1FA70, 0x1FAFF}, // Symbols and Pictographs Extended-A
            {0x1F300, 0x1F5FF}, // Miscellaneous Symbols and Pictographs
            {0x1F680, 0x1F6FF}, // Transport and Map Symbols
            {0x2300, 0x23FF},   // Miscellaneous Technical
            {0x2600, 0x26FF},   // Miscellaneous Symbols
            {0x2700, 0x27BF},   // Dingbats
            {0x2B00, 0x2BFF},   // Miscellaneous Symbols and Arrows
    };

    /** How wide each emoji's cell is, and how big it's drawn. */
    private static final int CELL_DP = 48;
    private static final int EMOJI_SP = 28;

    /** Facebook's own dark and light sheet colors, so the grid sits in the drawer like its stickers did. */
    private static final int DARK_BACKGROUND = 0xFF242526;
    private static final int LIGHT_BACKGROUND = 0xFFFFFFFF;

    @Nullable
    private static List<String> cached;

    private PlainEmoji() {
    }

    /**
     * Where an older Android's emoji are looked for: every block of {@link #BLOCKS} and the symbols,
     * arrows and enclosed letters around them.
     */
    static final int[][] RANGES = {
            {0x00A9, 0x33FF},
            {0x1F000, 0x1FAFF},
    };

    /** What joins the parts of a sequence, asks for the emoji look, and makes a digit a keycap. */
    static final int JOINER = 0x200D;
    static final int EMOJI_LOOK = 0xFE0F;
    static final int KEYCAP = 0x20E3;
    /** The first and last skin tone, which pick a person's color and never stand alone in the grid. */
    static final int FIRST_TONE = 0x1F3FB;
    static final int LAST_TONE = 0x1F3FF;
    /** The letters a country's flag is spelled with, two of them. */
    static final int FIRST_FLAG_LETTER = 0x1F1E6;
    static final int LAST_FLAG_LETTER = 0x1F1FF;
    /** The tags that spell England, Scotland and Wales after a black flag, and the one that ends them. */
    static final int BLACK_FLAG = 0x1F3F4;
    static final int FIRST_TAG = 0xE0020;
    static final int CANCEL_TAG = 0xE007F;
    static final String[] FLAG_REGIONS = {"gbeng", "gbsct", "gbwls"};
    /** The person, man and woman a profession or a pastime joins onto, and the signs that make one female or male. */
    static final int[] PEOPLE = {0x1F9D1, 0x1F468, 0x1F469};
    static final int[] GENDERS = {0x2640, 0x2642};
    /** The characters a keycap is made from. */
    static final String KEYCAP_BASES = "#*0123456789";

    /** Where each kind sorts: a block of {@link #BLOCKS} by its place, the rest after them, then keycaps, then flags. */
    private static final int OTHER = BLOCKS.length;
    private static final int KEYCAPS = OTHER + 1;
    private static final int FLAGS = OTHER + 2;

    /**
     * Every emoji in {@code candidates} the phone can draw ({@code drawable}), in the grid's order, each once. Smileys
     * and people come first, block by block as {@link #BLOCKS} lists them, each sequence right after the emoji it
     * starts with (a profession after the person, a rainbow flag after the white flag), then the other symbols, then
     * keycaps, then flags. Anything with a skin tone is left out: the grid shows each person once, in the default
     * yellow, the way Messenger's does before a tone is picked.
     */
    static List<String> emoji(Iterable<String> candidates, Predicate<String> drawable) {
        Set<String> seen = new HashSet<>();
        List<String> found = new ArrayList<>();
        for (String emoji : candidates) {
            if (emoji == null || emoji.isEmpty() || hasTone(emoji) || !seen.add(emoji)) continue;
            if (drawable.test(emoji)) found.add(emoji);
        }
        found.sort(Comparator.comparingInt(PlainEmoji::kind)
                .thenComparingInt(emoji -> emoji.codePointAt(0))
                .thenComparingInt(String::length)
                .thenComparing(Comparator.naturalOrder()));
        return Collections.unmodifiableList(found);
    }

    /** Where {@code emoji} sorts, by its first code point: see {@link #emoji(Iterable, Predicate)}. */
    static int kind(String emoji) {
        int first = emoji.codePointAt(0);
        if (first >= FIRST_FLAG_LETTER && first <= LAST_FLAG_LETTER) return FLAGS;
        if (emoji.indexOf(KEYCAP) >= 0) return KEYCAPS;
        if (first == BLACK_FLAG && emoji.length() > 2 && emoji.codePointAt(2) >= FIRST_TAG) return FLAGS;
        for (int index = 0; index < BLOCKS.length; index++) {
            if (first >= BLOCKS[index][0] && first <= BLOCKS[index][1]) return index;
        }
        return OTHER;
    }

    private static boolean hasTone(String emoji) {
        for (int index = 0; index < emoji.length(); ) {
            int codePoint = emoji.codePointAt(index);
            if (codePoint >= FIRST_TONE && codePoint <= LAST_TONE) return true;
            index += Character.charCount(codePoint);
        }
        return false;
    }

    /**
     * Every emoji Unicode recommends, sequences included, from the phone's own Unicode data: Android 13 and newer
     * list them. Null on an older Android, whose data can't, or when the list can't be read.
     */
    @Nullable
    static Iterable<String> recommended() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return null;
        try {
            return new UnicodeSet("[:RGI_Emoji:]");
        } catch (RuntimeException unreadable) {
            Logger.printInfo(() -> "Plain emoji: the phone's emoji list can't be read, so the grid is built from its "
                    + "characters: " + unreadable.getClass().getSimpleName());
            return null;
        }
    }

    /**
     * The emoji an older Android's data can still find, for {@link #emoji(Iterable, Predicate)} to sort: every
     * character that shows as an emoji, the ones that show as text by default with the emoji look asked for, the
     * keycaps, every two-letter flag and the three British ones, then each profession and pastime joined onto a
     * person, a man or a woman, and each person or gesture made female or male. Only the joined ones the phone
     * draws as one emoji ({@code drawable}) are tried further, so a font without one leaves it out.
     */
    static List<String> built(IntPredicate shownAsEmoji, IntPredicate isEmoji, Predicate<String> drawable) {
        List<String> singles = new ArrayList<>();
        for (int[] range : RANGES) {
            for (int codePoint = range[0]; codePoint <= range[1]; codePoint++) {
                if (!standsAlone(codePoint)) continue;
                if (shownAsEmoji.test(codePoint)) {
                    singles.add(text(codePoint));
                } else if (isEmoji.test(codePoint)) {
                    singles.add(text(codePoint, EMOJI_LOOK));
                }
            }
        }
        List<String> all = new ArrayList<>(singles);
        for (int index = 0; index < KEYCAP_BASES.length(); index++) {
            all.add(text(KEYCAP_BASES.charAt(index), EMOJI_LOOK, KEYCAP));
        }
        for (int first = FIRST_FLAG_LETTER; first <= LAST_FLAG_LETTER; first++) {
            for (int second = FIRST_FLAG_LETTER; second <= LAST_FLAG_LETTER; second++) all.add(text(first, second));
        }
        for (String region : FLAG_REGIONS) {
            StringBuilder flag = new StringBuilder().appendCodePoint(BLACK_FLAG);
            for (int index = 0; index < region.length(); index++) flag.appendCodePoint(0xE0000 + region.charAt(index));
            all.add(flag.appendCodePoint(CANCEL_TAG).toString());
        }
        List<String> drawn = new ArrayList<>();
        for (String single : singles) if (drawable.test(single)) drawn.add(single);
        for (int person : PEOPLE) {
            for (String single : drawn) all.add(text(person) + text(JOINER) + single);
        }
        for (int gender : GENDERS) {
            for (String single : drawn) all.add(single + text(JOINER, gender, EMOJI_LOOK));
        }
        return all;
    }

    /** Whether {@code codePoint} can be a cell of its own: no part of a sequence, no plain digit or letter. */
    private static boolean standsAlone(int codePoint) {
        if (codePoint >= FIRST_TONE && codePoint <= LAST_TONE) return false;
        if (codePoint >= FIRST_FLAG_LETTER && codePoint <= LAST_FLAG_LETTER) return false;
        return codePoint != JOINER && codePoint != EMOJI_LOOK && codePoint != KEYCAP;
    }

    private static String text(int... codePoints) {
        return new String(codePoints, 0, codePoints.length);
    }

    /** The emoji this phone draws, worked out once. */
    static synchronized List<String> emoji() {
        if (cached == null) {
            Paint paint = new Paint();
            Iterable<String> candidates = recommended();
            if (candidates == null) {
                candidates = built(codePoint -> UCharacter.hasBinaryProperty(codePoint, UProperty.EMOJI_PRESENTATION),
                        codePoint -> UCharacter.hasBinaryProperty(codePoint, UProperty.EMOJI), paint::hasGlyph);
            }
            cached = emoji(candidates, paint::hasGlyph);
            int count = cached.size();
            Logger.printDebug(() -> "Plain emoji: " + count + " emoji the phone draws");
        }
        return cached;
    }

    /**
     * Types {@code emoji} into {@code box} in place of what's selected, or at the cursor, and puts the cursor
     * after it. A box with no cursor gets it at the end. Nothing else happens: no send, no post.
     */
    static void type(EditText box, String emoji) {
        Editable text = box.getText();
        if (text == null) return;
        int start = Selection.getSelectionStart(text);
        int end = Selection.getSelectionEnd(text);
        if (start < 0 || end < 0) {
            start = text.length();
            end = start;
        }
        int from = Math.min(start, end);
        int to = Math.max(start, end);
        text.replace(from, to, emoji);
        box.setSelection(from + emoji.length());
    }

    /** The first EditText in {@code view}, itself included, or null. */
    @Nullable
    static EditText textBox(@Nullable View view) {
        if (view instanceof EditText) return (EditText) view;
        if (!(view instanceof ViewGroup)) return null;
        ViewGroup group = (ViewGroup) view;
        for (int i = 0; i < group.getChildCount(); i++) {
            EditText found = textBox(group.getChildAt(i));
            if (found != null) return found;
        }
        return null;
    }

    /**
     * A grid of the phone's emoji for the sticker page, filling it and taking every touch, so the
     * stickers under it can't be reached. A tap types the emoji into the box {@code composer} answers.
     */
    static View grid(Context context, Composer composer) {
        return grid(context, emoji(), composer);
    }

    /** The grid of {@code emoji}, as {@link #grid(Context, Composer)} lays it out. */
    static GridView grid(Context context, List<String> emoji, Composer composer) {
        GridView grid = new GridView(context);
        grid.setTag(PlainEmoji.class.getName());
        int cell = Math.round(TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, CELL_DP,
                context.getResources().getDisplayMetrics()));
        grid.setColumnWidth(cell);
        grid.setNumColumns(GridView.AUTO_FIT);
        grid.setStretchMode(GridView.STRETCH_COLUMN_WIDTH);
        grid.setGravity(Gravity.CENTER);
        boolean dark = Utils.isDarkModeEnabled();
        grid.setBackgroundColor(dark ? DARK_BACKGROUND : LIGHT_BACKGROUND);
        grid.setClickable(true);
        grid.setNestedScrollingEnabled(true);
        grid.setOnTouchListener(new HoldsDrags(ViewConfiguration.get(context).getScaledTouchSlop()));
        grid.setAdapter(new BaseAdapter() {
            @Override
            public int getCount() {
                return emoji.size();
            }

            @Override
            public Object getItem(int position) {
                return emoji.get(position);
            }

            @Override
            public long getItemId(int position) {
                return position;
            }

            @Override
            public View getView(int position, @Nullable View reused, ViewGroup parent) {
                TextView cellView = reused instanceof TextView ? (TextView) reused : new TextView(parent.getContext());
                cellView.setGravity(Gravity.CENTER);
                cellView.setTextSize(TypedValue.COMPLEX_UNIT_SP, EMOJI_SP);
                cellView.setMinHeight(cell);
                cellView.setText(emoji.get(position));
                return cellView;
            }
        });
        grid.setOnItemClickListener((parent, view, position, id) -> {
            EditText box = composer.box();
            if (box != null) type(box, emoji.get(position));
        });
        return grid;
    }

    /**
     * Keeps the grid's own drags from the drawer around it (#624). The drawer drags as a sheet and
     * pages sideways, and it took every drag up or down before the grid saw one, so the grid stayed
     * stuck on its first rows. From the touch down the grid asks the views around it to leave the
     * gesture alone. Once the finger has moved, a sideways move (the drawer's pages) or a pull past
     * the end the grid can scroll to (the drawer's sheet) goes back to them, and the rest stays
     * with the grid. A gesture it hands back, the grid sits out until the next touch: the list
     * would otherwise start its own scroll on the next move and take the gesture back from the
     * drawer, and a lift there would land on an emoji as a tap.
     */
    static final class HoldsDrags implements View.OnTouchListener {
        private final int slop;
        private float downX;
        private float downY;
        private boolean decided;
        private boolean handedBack;

        HoldsDrags(int slop) {
            this.slop = slop;
        }

        @Override
        public boolean onTouch(View grid, MotionEvent event) {
            ViewParent parent = grid.getParent();
            if (parent == null) return false;
            switch (event.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    downX = event.getX();
                    downY = event.getY();
                    decided = false;
                    handedBack = false;
                    parent.requestDisallowInterceptTouchEvent(true);
                    break;
                case MotionEvent.ACTION_MOVE:
                    if (handedBack) return true;
                    if (decided) break;
                    float dx = event.getX() - downX;
                    float dy = event.getY() - downY;
                    if (Math.abs(dx) <= slop && Math.abs(dy) <= slop) break;
                    decided = true;
                    // A finger moving up scrolls the grid down.
                    if (Math.abs(dx) > Math.abs(dy) || !grid.canScrollVertically(dy < 0 ? 1 : -1)) {
                        handedBack = true;
                        parent.requestDisallowInterceptTouchEvent(false);
                        // The list forgets the touch down it was tracking, so no tap or hold fires.
                        MotionEvent cancel = MotionEvent.obtain(event);
                        cancel.setAction(MotionEvent.ACTION_CANCEL);
                        grid.onTouchEvent(cancel);
                        cancel.recycle();
                        return true;
                    }
                    break;
                case MotionEvent.ACTION_UP:
                case MotionEvent.ACTION_CANCEL:
                    parent.requestDisallowInterceptTouchEvent(false);
                    if (handedBack) {
                        handedBack = false;
                        return true;
                    }
                    break;
                default:
                    if (handedBack) return true;
                    break;
            }
            return false;
        }
    }

    /** Where the grid's taps go: the comment box the drawer opened from, looked up at each tap. */
    interface Composer {
        @Nullable
        EditText box();
    }
}
