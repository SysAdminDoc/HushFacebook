/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.extension.facebook.comments;

import android.content.Context;
import android.graphics.Paint;
import android.icu.lang.UCharacter;
import android.icu.lang.UProperty;
import android.text.Editable;
import android.text.Selection;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.BaseAdapter;
import android.widget.EditText;
import android.widget.GridView;
import android.widget.TextView;

import androidx.annotation.Nullable;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.function.IntPredicate;
import java.util.function.Predicate;

import app.morphe.extension.shared.Utils;

/**
 * The plain emoji grid that covers Facebook's stickers in the comment box's drawer (#624). A tap
 * types the emoji into the comment box at its cursor, the way a keyboard would, and nothing more:
 * the comment still waits for its Send button, so nothing here can post.
 */
public final class PlainEmoji {
    /**
     * The blocks the grid draws from, as first and last code points, smileys and people first. Only
     * the code points that show as emoji by default are taken from each.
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
     * Every emoji of {@link #BLOCKS} in order that {@code shownAsEmoji} says shows as an emoji on its own and
     * {@code drawable} says the phone can draw. Skin tone swatches never stand alone, so they're left out.
     */
    static List<String> emoji(IntPredicate shownAsEmoji, Predicate<String> drawable) {
        List<String> found = new ArrayList<>();
        for (int[] block : BLOCKS) {
            for (int codePoint = block[0]; codePoint <= block[1]; codePoint++) {
                if (codePoint >= 0x1F3FB && codePoint <= 0x1F3FF) continue;
                if (!shownAsEmoji.test(codePoint)) continue;
                String emoji = new String(Character.toChars(codePoint));
                if (drawable.test(emoji)) found.add(emoji);
            }
        }
        return Collections.unmodifiableList(found);
    }

    /** The emoji this phone draws, worked out once. */
    static synchronized List<String> emoji() {
        if (cached == null) {
            Paint paint = new Paint();
            cached = emoji(codePoint -> UCharacter.hasBinaryProperty(codePoint, UProperty.EMOJI_PRESENTATION),
                    paint::hasGlyph);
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

    /** Where the grid's taps go: the comment box the drawer opened from, looked up at each tap. */
    interface Composer {
        @Nullable
        EditText box();
    }
}
