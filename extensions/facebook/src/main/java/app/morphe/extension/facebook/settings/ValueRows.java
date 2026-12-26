/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 *
 * Built on SysAdminDoc/hushfeed (GPL-3.0).
 */
package app.morphe.extension.facebook.settings;

import static app.morphe.extension.facebook.settings.HushfacebookPreferenceFragment.backgroundSummary;
import static app.morphe.extension.facebook.settings.HushfacebookPreferenceFragment.appIconSummary;
import static app.morphe.extension.facebook.settings.HushfacebookPreferenceFragment.burnInSummary;
import static app.morphe.extension.facebook.settings.HushfacebookPreferenceFragment.burnInWaitSummary;
import static app.morphe.extension.facebook.settings.HushfacebookPreferenceFragment.cleanReturnSummary;
import static app.morphe.extension.facebook.settings.HushfacebookPreferenceFragment.foldLinesSummary;
import static app.morphe.extension.facebook.settings.HushfacebookPreferenceFragment.videoBufferSummary;
import static app.morphe.extension.facebook.settings.HushfacebookPreferenceFragment.holdReactionSummary;
import static app.morphe.extension.facebook.settings.HushfacebookPreferenceFragment.reelDateStyleSummary;
import static app.morphe.extension.facebook.settings.HushfacebookPreferenceFragment.commentsHeightSummary;
import static app.morphe.extension.facebook.settings.HushfacebookPreferenceFragment.commentOrderSummary;
import static app.morphe.extension.facebook.settings.HushfacebookPreferenceFragment.downloadActionSummary;
import static app.morphe.extension.facebook.settings.HushfacebookPreferenceFragment.feedsSubtabSummary;
import static app.morphe.extension.facebook.settings.HushfacebookPreferenceFragment.fileNameSummary;
import static app.morphe.extension.facebook.settings.HushfacebookPreferenceFragment.fitAboveKeyboard;
import static app.morphe.extension.facebook.settings.HushfacebookPreferenceFragment.folderSummary;
import static app.morphe.extension.facebook.settings.HushfacebookPreferenceFragment.headerTextSummary;
import static app.morphe.extension.facebook.settings.HushfacebookPreferenceFragment.homeFeedSummary;
import static app.morphe.extension.facebook.settings.HushfacebookPreferenceFragment.lightBackgroundSummary;
import static app.morphe.extension.facebook.settings.HushfacebookPreferenceFragment.lockAfterSummary;
import static app.morphe.extension.facebook.settings.HushfacebookPreferenceFragment.pauseLengthSummary;
import static app.morphe.extension.facebook.settings.HushfacebookPreferenceFragment.photoNameSummary;
import static app.morphe.extension.facebook.settings.HushfacebookPreferenceFragment.groupOrderSummary;
import static app.morphe.extension.facebook.settings.HushfacebookPreferenceFragment.reelsOrderSummary;
import static app.morphe.extension.facebook.settings.HushfacebookPreferenceFragment.seenKeepSummary;
import static app.morphe.extension.facebook.settings.HushfacebookPreferenceFragment.playbackQualitySummary;
import static app.morphe.extension.facebook.settings.HushfacebookPreferenceFragment.qualitySummary;
import static app.morphe.extension.facebook.settings.HushfacebookPreferenceFragment.accentSummary;
import static app.morphe.extension.facebook.settings.HushfacebookPreferenceFragment.textSizeSummary;
import static app.morphe.extension.facebook.settings.HushfacebookPreferenceFragment.refreshRateSummary;
import static app.morphe.extension.facebook.settings.HushfacebookPreferenceFragment.reelsTextSizeSummary;
import static app.morphe.extension.facebook.settings.HushfacebookPreferenceFragment.newRowMarkSummary;
import static app.morphe.extension.facebook.settings.HushfacebookPreferenceFragment.headerFontSummary;
import static app.morphe.extension.facebook.settings.HushfacebookPreferenceFragment.postAgeSummary;
import static app.morphe.extension.facebook.settings.HushfacebookPreferenceFragment.quietHourLabel;
import static app.morphe.extension.facebook.settings.HushfacebookPreferenceFragment.saveStorageSummary;
import static app.morphe.extension.facebook.settings.HushfacebookPreferenceFragment.saveToSummary;
import static app.morphe.extension.facebook.settings.HushfacebookPreferenceFragment.sendAppSummary;
import static app.morphe.extension.facebook.settings.HushfacebookPreferenceFragment.showAllText;
import static app.morphe.extension.facebook.settings.HushfacebookPreferenceFragment.sourcesSummary;
import static app.morphe.extension.facebook.settings.HushfacebookPreferenceFragment.sourcesEditorLine;
import static app.morphe.extension.facebook.settings.HushfacebookPreferenceFragment.sourcesRefusal;
import static app.morphe.extension.facebook.settings.HushfacebookPreferenceFragment.startTabSummary;
import static app.morphe.extension.facebook.settings.HushfacebookPreferenceFragment.subfolderSummary;
import static app.morphe.extension.facebook.settings.HushfacebookPreferenceFragment.surfaceQualitySummary;
import static app.morphe.extension.facebook.settings.HushfacebookPreferenceFragment.watchedKeepSummary;
import static app.morphe.extension.facebook.settings.HushfacebookPreferenceFragment.ceilingSummary;
import static app.morphe.extension.facebook.settings.HushfacebookPreferenceFragment.packResult;
import static app.morphe.extension.facebook.settings.HushfacebookPreferenceFragment.wordsEditorLine;
import static app.morphe.extension.facebook.settings.HushfacebookPreferenceFragment.wordsPreviewLine;
import static app.morphe.extension.facebook.settings.HushfacebookPreferenceFragment.wordsRefusal;
import static app.morphe.extension.facebook.settings.HushfacebookPreferenceFragment.wordsSummary;

import android.app.AlertDialog;
import android.content.Context;
import android.content.DialogInterface;
import android.graphics.Rect;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.preference.EditTextPreference;
import android.preference.ListPreference;
import android.view.View;
import android.widget.Button;
import android.widget.EditText;
import android.widget.ScrollView;
import android.widget.TextView;

import androidx.annotation.Nullable;

import java.util.function.Consumer;
import java.util.function.Function;

import app.morphe.extension.facebook.misc.AppIconChoice;
import app.morphe.extension.facebook.comments.CommentOrder;
import app.morphe.extension.facebook.comments.CommentsHeight;
import app.morphe.extension.facebook.reels.BurnInMode;
import app.morphe.extension.facebook.reels.BurnInWait;
import app.morphe.extension.facebook.reels.CleanReturn;
import app.morphe.extension.facebook.reels.HoldReaction;
import app.morphe.extension.facebook.reels.ReelDateStyle;
import app.morphe.extension.facebook.reels.ReelsOrder;
import app.morphe.extension.facebook.download.DownloadQuality;
import app.morphe.extension.facebook.download.FileNameTemplate;
import app.morphe.extension.facebook.download.PostDetails;
import app.morphe.extension.facebook.download.SaveFolder;
import app.morphe.extension.facebook.download.SaveTo;
import app.morphe.extension.facebook.download.SendLink;
import app.morphe.extension.facebook.feed.FoldLines;
import app.morphe.extension.facebook.feed.GroupOrder;
import app.morphe.extension.facebook.feed.PostWords;
import app.morphe.extension.facebook.feed.PostAge;
import app.morphe.extension.facebook.feed.ReactionCeiling;
import app.morphe.extension.facebook.feed.TopicPacks;
import app.morphe.extension.facebook.feed.SeenPosts;
import app.morphe.extension.facebook.media.BufferSize;
import app.morphe.extension.facebook.media.PlaybackQuality;
import app.morphe.extension.facebook.media.RecentlyWatched;
import app.morphe.extension.facebook.media.SurfaceQuality;
import app.morphe.extension.facebook.misc.AppLock;
import app.morphe.extension.facebook.misc.OpeningPause;
import app.morphe.extension.facebook.misc.RefreshRate;
import app.morphe.extension.facebook.misc.ReelsTextSize;
import app.morphe.extension.facebook.misc.TextSize;
import app.morphe.extension.facebook.theme.AccentColor;
import app.morphe.extension.facebook.theme.AmoledBackground;
import app.morphe.extension.facebook.theme.AmoledLightBackground;
import app.morphe.extension.facebook.navigation.FeedsSubtab;
import app.morphe.extension.facebook.navigation.StartTab;
import app.morphe.extension.facebook.notifications.QuietHour;
import app.morphe.extension.facebook.settings.SettingsRows.RowSemantics;
import app.morphe.extension.shared.L10n;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.settings.BooleanSetting;
import app.morphe.extension.shared.settings.EnumSetting;
import app.morphe.extension.shared.settings.preference.AbstractPreferenceFragment;

/**
 * The rows that edit a value: the text rows, whose dialogs fit above the keyboard, and the lists,
 * each known by this class's name, as {@code ValueRows.FolderRow}. Each row's builder and summary
 * are the page's, such as {@link HushfacebookPreferenceFragment#qualityRow} and
 * {@link HushfacebookPreferenceFragment#qualitySummary}.
 */
@SuppressWarnings("deprecation")
final class ValueRows {
    private ValueRows() { }

    /**
     * A list row whose summary is shown as written. Android's ListPreference runs its summary
     * through String.format with the chosen entry, so a summary with a percent sign in it, like
     * the text size row's "130% of the size", threw as the row was drawn and closed Facebook.
     */
    abstract static class PlainSummaryList extends ListPreference {
        @Nullable
        private CharSequence summary;

        PlainSummaryList(Context context) {
            super(context);
        }

        @Override
        public void setSummary(@Nullable CharSequence summary) {
            this.summary = summary;
            super.setSummary(summary);
        }

        @Override
        public CharSequence getSummary() {
            return summary;
        }
    }

    /**
     * The save folder's row. Its summary follows its text, whoever sets it: the person, the shared
     * page syncing it from the setting, or an import.
     */
    static final class FolderRow extends EditTextPreference {
        FolderRow(Context context) {
            super(context);
        }

        @Override
        public void setText(String text) {
            super.setText(text);
            setSummary(folderSummary(SaveFolder.sanitize(text)));
        }

        @Override
        protected void onBindView(View view) {
            super.onBindView(view);
            showAllText(view);
            ScreenColors.row(view, this);
            view.setAccessibilityDelegate(new RowSemantics(this, Button.class));
        }

        /** Its edit dialog takes the screen's colours, as the other rows' dialogs do. */
        @Override
        protected void showDialog(Bundle state) {
            super.showDialog(state);
            if (getDialog() instanceof AlertDialog) ScreenColors.dialog((AlertDialog) getDialog());
            fitAboveKeyboard(getDialog());
        }
    }

    /**
     * The row of the subfolder videos ([video]) or photos go in. Its summary follows its text,
     * whoever sets it, and names the folder the kind's saves land in.
     */
    static final class SubfolderRow extends EditTextPreference {
        final boolean video;

        SubfolderRow(Context context, boolean video) {
            super(context);
            this.video = video;
        }

        @Override
        public void setText(String text) {
            super.setText(text);
            showSummary();
        }

        /** Also redone when the save folder or Save to changes, since the path starts with those. */
        void showSummary() {
            setSummary(subfolderSummary(video, SaveFolder.cleanSubfolder(getText())));
        }

        @Override
        protected void onBindView(View view) {
            super.onBindView(view);
            showAllText(view);
            ScreenColors.row(view, this);
            view.setAccessibilityDelegate(new RowSemantics(this, Button.class));
        }

        /** Its edit dialog takes the screen's colours, as the other rows' dialogs do. */
        @Override
        protected void showDialog(Bundle state) {
            super.showDialog(state);
            if (getDialog() instanceof AlertDialog) ScreenColors.dialog((AlertDialog) getDialog());
            fitAboveKeyboard(getDialog());
        }
    }

    /**
     * A word list's row. Its summary follows its text, whoever sets it: the person, the shared page
     * syncing it from the setting, or an import. Its dialog says, as the list is typed, how full the
     * room the two lists share would be, and Save refuses a list that doesn't fit with the dialog
     * still open, so nothing typed is cut or lost (#58).
     */
    static final class WordsRow extends EditTextPreference {
        final boolean hides;
        /** Says why Save was refused. The page sets it, since its dialogs close with it. */
        @Nullable Consumer<String> refused;
        @Nullable private TextView count;
        /** The other list's share of the room, refreshed when the dialog opens and Save is pressed. */
        private int otherBytes;
        private boolean saveRefused;
        /**
         * Opens the list of topic packs, set by the page for the list that hides posts. The words a
         * pack adds go into the open dialog's text as ordinary lines, and nothing is saved until Save.
         */
        @Nullable Runnable choosePack;
        /**
         * Text to try the lists on, under the list. It's never saved, kept across a rotation or
         * logged, and judging it touches none of the feed's counts.
         */
        @Nullable private EditText sample;
        /** What the lists as typed, with the other list as saved, would make of a post saying [sample]. */
        @Nullable private TextView verdict;
        private final Handler previewTimer = new Handler(Looper.getMainLooper());
        private final Runnable preview = this::showPreview;

        WordsRow(Context context, boolean hides) {
            super(context);
            this.hides = hides;
            getEditText().addTextChangedListener(new android.text.TextWatcher() {
                @Override public void beforeTextChanged(CharSequence text, int start, int count, int after) { }
                @Override public void onTextChanged(CharSequence text, int start, int before, int after) {
                    if (count != null) count.setText(wordsEditorLine(PostWords.size(text.toString(), otherBytes)));
                    previewSoon();
                }
                @Override public void afterTextChanged(android.text.Editable text) { }
            });
        }

        /** Judges the sample once typing pauses, so a long list isn't folded again on every key. */
        private void previewSoon() {
            previewTimer.removeCallbacks(preview);
            if (verdict != null) previewTimer.postDelayed(preview, 250);
        }

        private void showPreview() {
            if (sample == null || verdict == null) return;
            String typed = getEditText().getText().toString();
            String other = (hides ? Settings.KEPT_WORDS : Settings.HIDDEN_WORDS).savedValue();
            String text = sample.getText().toString();
            // Saved values, not what a paused Facebook reads, so the preview shows what the lists do once unpaused.
            PostWords.PreviewResult result = PostWords.preview(text, hides ? typed : other, hides ? other : typed,
                    Settings.POST_WORDS_WHOLE_WORDS.savedValue());
            String said = wordsPreviewLine(result, text.trim().isEmpty());
            // The line is a live region, so TalkBack speaks every setText. The same verdict after a pause says nothing.
            if (!android.text.TextUtils.equals(verdict.getText(), said)) verdict.setText(said);
            // With the keyboard up, the scroll follows the caret and leaves the line under the field out of sight.
            if (sample.hasFocus()) {
                TextView line = verdict;
                line.post(() -> line.requestRectangleOnScreen(new Rect(0, 0, line.getWidth(), line.getHeight()), true));
            }
        }

        int otherListBytes() {
            return PostWords.encodedBytes(PostWords.clean((hides ? Settings.KEPT_WORDS : Settings.HIDDEN_WORDS).savedValue()));
        }

        void refuseSave(String why) {
            saveRefused = true;
            if (refused != null) refused.accept(why);
        }

        boolean refuseDuringImport() {
            if (!AbstractPreferenceFragment.settingImportInProgress) return false;
            saveRefused = true;
            Utils.showToastShort(L10n.t("Importing settings"));
            return true;
        }

        @Override
        public void setText(String text) {
            super.setText(text);
            setSummary(wordsSummary(text, hides));
        }

        @Override
        protected void onBindView(View view) {
            super.onBindView(view);
            showAllText(view);
            ScreenColors.row(view, this);
            view.setAccessibilityDelegate(new RowSemantics(this, Button.class));
        }

        /**
         * The explanation, then the whole list, in one scroll, as the file name's dialog has it. The
         * list grows with its lines rather than scrolling inside itself, so with the keyboard open
         * and the dialog shrunk above it, the first and last lines and the caret are all a scroll
         * away, and Save and Cancel stay below.
         */
        @Override protected View onCreateDialogView() {
            Context context = getContext();
            ScreenColors colors = ScreenColors.current();
            TextView help = new TextView(context);
            help.setId(android.R.id.message);
            help.setText(getDialogMessage());
            help.setTextSize(14);
            help.setTextColor(colors.summary);
            help.setPadding(0, 0, 0, Math.round(10 * context.getResources().getDisplayMetrics().density));
            count = new TextView(context);
            count.setTextSize(14);
            count.setTextColor(colors.summary);
            count.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
            View[] tryIt = sampleParts(context, colors);
            if (choosePack == null) return scrollingBody(context, help, count, getEditText(), tryIt[0], tryIt[1], tryIt[2]);
            Button packs = new Button(context);
            packs.setText(L10n.t("Add a topic pack"));
            packs.setAllCaps(false);
            packs.setTextSize(14);
            packs.setTextColor(colors.heading);
            ScreenColors.pressFeedback(packs, colors.heading, false);
            int touch = Math.round(48 * context.getResources().getDisplayMetrics().density);
            packs.setMinHeight(touch);
            packs.setMinimumHeight(touch);
            packs.setPadding(0, 0, 0, 0);
            packs.setGravity(android.view.Gravity.START | android.view.Gravity.CENTER_VERTICAL);
            packs.setOnClickListener(ignored -> choosePack.run());
            return scrollingBody(context, help, count, packs, getEditText(), tryIt[0], tryIt[1], tryIt[2]);
        }

        /** The sample's heading, its field and the line that says what the lists make of it. */
        private View[] sampleParts(Context context, ScreenColors colors) {
            float density = context.getResources().getDisplayMetrics().density;
            TextView heading = new TextView(context);
            heading.setText(L10n.t("Try the lists on some text"));
            heading.setTextSize(14);
            heading.setTextColor(colors.heading);
            heading.setPadding(0, Math.round(18 * density), 0, Math.round(6 * density));
            heading.setAccessibilityHeading(true);
            EditText field = new EditText(context);
            field.setHint(L10n.t("Text of a post"));
            field.setMinLines(2);
            field.setInputType(android.text.InputType.TYPE_CLASS_TEXT | android.text.InputType.TYPE_TEXT_FLAG_MULTI_LINE);
            field.setFilters(new android.text.InputFilter[]{new android.text.InputFilter.LengthFilter(PostWords.PREVIEW_MAX_CODE_POINTS * 2)});
            // Nothing typed here outlives the dialog, not even in the saved state a rotation keeps.
            field.setSaveEnabled(false);
            colors.paintField(field);
            field.addTextChangedListener(new android.text.TextWatcher() {
                @Override public void beforeTextChanged(CharSequence text, int start, int count, int after) { }
                @Override public void onTextChanged(CharSequence text, int start, int before, int after) {
                    previewSoon();
                }
                @Override public void afterTextChanged(android.text.Editable text) { }
            });
            TextView said = new TextView(context);
            said.setTextSize(14);
            said.setTextColor(colors.summary);
            said.setPadding(0, Math.round(6 * density), 0, 0);
            said.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
            sample = field;
            verdict = said;
            said.setText(wordsPreviewLine(null, true));
            return new View[]{heading, field, said};
        }

        /**
         * Adds [pack]'s words to the text in the open dialog, after what's there, and says what came
         * of it on the count line, above the count, until the next edit. A toast lost the end:
         * Android 12 and later cut one to two lines, and the S22 showed "Tap Save to keep the l…".
         * The list isn't saved: the words are lines in the editor until Save.
         */
        void addPack(TopicPacks.Pack pack) {
            String typed = getEditText().getText().toString();
            TopicPacks.Result result = TopicPacks.add(typed, pack, otherBytes);
            if (result.added > 0) {
                getEditText().setText(result.text);
                getEditText().setSelection(getEditText().getText().length());
            }
            String said = packResult(pack, result);
            if (count == null) {
                Utils.showToastLong(said);
                return;
            }
            count.setText(said + "\n" + wordsEditorLine(PostWords.size(getEditText().getText().toString(), otherBytes)));
        }

        @Override protected void onBindDialogView(View view) {
            // The input is already in the scroll, after its explanation.
            getEditText().setText(getText());
        }

        @Override protected void onDialogClosed(boolean positive) {
            super.onDialogClosed(positive);
            count = null;
            previewTimer.removeCallbacks(preview);
            sample = null;
            verdict = null;
        }

        /** Its edit dialog takes the screen's colours, as the folder's does. */
        @Override
        protected void showDialog(Bundle state) {
            // Before the dialog binds the list, which the count line measures against it.
            otherBytes = otherListBytes();
            super.showDialog(state);
            if (getDialog() instanceof AlertDialog) {
                AlertDialog dialog = (AlertDialog) getDialog();
                ScreenColors.dialog(dialog);
                dialog.getButton(DialogInterface.BUTTON_POSITIVE).setOnClickListener(button -> {
                    Handler main = new Handler(Looper.getMainLooper());
                    main.post(() -> {
                        if (refuseDuringImport()) return;
                        otherBytes = otherListBytes();
                        String typed = getEditText().getText().toString();
                        String why = wordsRefusal(PostWords.size(typed, otherBytes));
                        if (why != null) {
                            if (refused != null) refused.accept(why);
                            return;
                        }
                        // Validation and persistence share one turn. Only the close waits behind
                        // it, so an activity ending between them still keeps the requested Save.
                        saveRefused = false;
                        if (callChangeListener(typed)) setText(typed);
                        if (!saveRefused) main.post(dialog::dismiss);
                    });
                });
            }
            fitAboveKeyboard(getDialog());
        }
    }

    /**
     * The row of the list Hide posts from people, Pages and sites reads. Its summary follows its
     * text, whoever sets it, and its dialog shows the explanation and the whole list in one scroll,
     * as a word list's does.
     */
    static final class SourcesRow extends EditTextPreference {
        @Nullable private TextView count;

        SourcesRow(Context context) {
            super(context);
            getEditText().addTextChangedListener(new android.text.TextWatcher() {
                @Override public void beforeTextChanged(CharSequence text, int start, int count, int after) { }
                @Override public void onTextChanged(CharSequence text, int start, int before, int after) {
                    if (count != null) count.setText(sourcesEditorLine(text.toString()));
                }
                @Override public void afterTextChanged(android.text.Editable text) { }
            });
        }

        @Override
        public void setText(String text) {
            super.setText(text);
            setSummary(sourcesSummary(text));
        }

        @Override
        protected void onBindView(View view) {
            super.onBindView(view);
            showAllText(view);
            ScreenColors.row(view, this);
            view.setAccessibilityDelegate(new RowSemantics(this, Button.class));
        }

        @Override protected View onCreateDialogView() {
            Context context = getContext();
            ScreenColors colors = ScreenColors.current();
            TextView help = new TextView(context);
            help.setId(android.R.id.message);
            help.setText(getDialogMessage());
            help.setTextSize(14);
            help.setTextColor(colors.summary);
            help.setPadding(0, 0, 0, Math.round(10 * context.getResources().getDisplayMetrics().density));
            count = new TextView(context);
            count.setTextSize(14);
            count.setTextColor(colors.summary);
            count.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
            return scrollingBody(context, help, count, getEditText());
        }

        @Override protected void onBindDialogView(View view) {
            // The input is already in the scroll, after its explanation.
            getEditText().setText(getText());
        }

        @Override protected void onDialogClosed(boolean positive) {
            super.onDialogClosed(positive);
            count = null;
        }

        /** Its edit dialog takes the screen's colours, as the word lists' do. */
        @Override
        protected void showDialog(Bundle state) {
            super.showDialog(state);
            if (getDialog() instanceof AlertDialog) {
                AlertDialog dialog = (AlertDialog) getDialog();
                ScreenColors.dialog(dialog);
                dialog.getButton(DialogInterface.BUTTON_POSITIVE).setOnClickListener(button -> {
                    String why = sourcesRefusal(getEditText().getText().toString());
                    if (why != null) {
                        if (count != null) count.setText(why);
                        return;
                    }
                    Handler main = new Handler(Looper.getMainLooper());
                    main.post(() -> onClick(dialog, DialogInterface.BUTTON_POSITIVE));
                    main.post(dialog::dismiss);
                });
            }
            fitAboveKeyboard(getDialog());
        }
    }

    /**
     * An edit dialog's body as one scroll: [parts] top to bottom, each as wide as the dialog. With
     * the keyboard open the dialog shrinks above it ({@link HushfacebookPreferenceFragment#fitAboveKeyboard}),
     * and what no longer fits scrolls while Save and Cancel stay below.
     */
    static ScrollView scrollingBody(Context context, View... parts) {
        int pad = Math.round(20 * context.getResources().getDisplayMetrics().density);
        android.widget.LinearLayout content = new android.widget.LinearLayout(context);
        content.setOrientation(android.widget.LinearLayout.VERTICAL);
        content.setPadding(pad, pad / 2, pad, pad);
        for (View part : parts) {
            if (part.getParent() instanceof android.view.ViewGroup) ((android.view.ViewGroup) part.getParent()).removeView(part);
            content.addView(part, new android.widget.LinearLayout.LayoutParams(-1, -2));
        }
        ScrollView scroll = new ScrollView(context);
        scroll.addView(content);
        return scroll;
    }

    /**
     * The video or the photo file name's row. Its summary follows its text, whoever sets it: the
     * person, the shared page syncing it from the setting, or an import.
     */
    static final class FileNameRow extends EditTextPreference {
        /** Whether it names saved photos rather than videos. */
        final boolean photo;
        @Nullable private TextView preview;
        private java.util.Date previewDate;

        FileNameRow(Context context, boolean photo) {
            super(context);
            this.photo = photo;
            getEditText().addTextChangedListener(new android.text.TextWatcher() {
                @Override public void beforeTextChanged(CharSequence text, int start, int count, int after) { }
                @Override public void onTextChanged(CharSequence text, int start, int before, int count) {
                    if (preview != null) preview.setText(previewName(text.toString(), previewDate, FileNameRow.this.photo));
                }
                @Override public void afterTextChanged(android.text.Editable text) { }
            });
        }

        static String previewName(String text, java.util.Date when, boolean photo) {
            if (photo) {
                return FileNameTemplate.photoName(FileNameTemplate.sanitizePhoto(text), when, PostDetails.of("123456")) + ".jpg";
            }
            return FileNameTemplate.videoName(FileNameTemplate.sanitize(text), when, "123456") + ".mp4";
        }

        @Override protected View onCreateDialogView() {
            Context context = getContext();
            ScreenColors colors = ScreenColors.current();
            int pad = Math.round(20 * context.getResources().getDisplayMetrics().density);
            TextView label = new TextView(context);
            label.setText(L10n.t("Example without post details"));
            label.setTextSize(12);
            label.setTextColor(colors.summary);
            label.setPadding(0, pad, 0, pad / 4);
            previewDate = new java.util.Date();
            preview = new TextView(context);
            preview.setTextSize(14);
            preview.setTextColor(colors.title);
            preview.setText(previewName(getText(), previewDate, photo));
            TextView help = new TextView(context);
            help.setId(android.R.id.message);
            help.setText(getDialogMessage());
            help.setTextSize(14);
            help.setTextColor(colors.summary);
            help.setPadding(0, pad, 0, 0);
            return scrollingBody(context, getEditText(), label, preview, help);
        }

        @Override protected void onBindDialogView(View view) {
            // The input is already in the custom scroll container, before its explanatory text.
            getEditText().setText(getText());
        }

        @Override protected void onDialogClosed(boolean positive) {
            super.onDialogClosed(positive);
            preview = null;
        }

        @Override
        public void setText(String text) {
            super.setText(text);
            setSummary(photo ? photoNameSummary(FileNameTemplate.sanitizePhoto(text))
                    : fileNameSummary(FileNameTemplate.sanitize(text)));
        }

        @Override
        protected void onBindView(View view) {
            super.onBindView(view);
            showAllText(view);
            ScreenColors.row(view, this);
            view.setAccessibilityDelegate(new RowSemantics(this, Button.class));
        }

        /** Its edit dialog takes the screen's colours, as the folder's does. */
        @Override
        protected void showDialog(Bundle state) {
            super.showDialog(state);
            if (getDialog() instanceof AlertDialog) ScreenColors.dialog((AlertDialog) getDialog());
            fitAboveKeyboard(getDialog());
        }
    }

    /**
     * The download quality's row. Its summary follows its value, whoever sets it: the person, the
     * shared page syncing it from the setting, or an import.
     */
    static final class QualityRow extends PlainSummaryList {
        QualityRow(Context context) {
            super(context);
        }

        @Override
        public void setValue(String value) {
            super.setValue(value);
            showSummary();
        }

        void showSummary() {
            DownloadQuality quality = DownloadQuality.BEST;
            for (DownloadQuality candidate : DownloadQuality.values()) {
                if (candidate.name().equals(getValue())) quality = candidate;
            }
            setSummary(qualitySummary(quality));
        }

        @Override
        protected void onBindView(View view) {
            super.onBindView(view);
            showAllText(view);
            ScreenColors.row(view, this);
            view.setAccessibilityDelegate(new RowSemantics(this, Button.class));
        }

        /** Its list takes the screen's colours, as the other rows' dialogs do. */
        @Override
        protected void showDialog(Bundle state) {
            super.showDialog(state);
            if (getDialog() instanceof AlertDialog) ScreenColors.dialog((AlertDialog) getDialog());
        }
    }

    /**
     * The Save to row. Its summary follows its value, whoever sets it: the person, the shared page
     * syncing it from the setting, or an import.
     */
    static final class SaveToRow extends PlainSummaryList {
        SaveToRow(Context context) {
            super(context);
        }

        @Override
        public void setValue(String value) {
            super.setValue(value);
            showSummary();
        }

        void showSummary() {
            SaveTo to = SaveTo.MOVIES_AND_PICTURES;
            for (SaveTo candidate : SaveTo.values()) {
                if (candidate.name().equals(getValue())) to = candidate;
            }
            setSummary(saveToSummary(to));
        }

        @Override
        protected void onBindView(View view) {
            super.onBindView(view);
            showAllText(view);
            ScreenColors.row(view, this);
            view.setAccessibilityDelegate(new RowSemantics(this, Button.class));
        }

        /** Its list takes the screen's colours, as the other rows' dialogs do. */
        @Override
        protected void showDialog(Bundle state) {
            super.showDialog(state);
            if (getDialog() instanceof AlertDialog) ScreenColors.dialog((AlertDialog) getDialog());
        }
    }

    /**
     * The Save on row (#274): the phone's storage or an SD card. Its summary follows its value,
     * whoever sets it, and names the card the list showed for it.
     */
    static final class SaveStorageRow extends PlainSummaryList {
        SaveStorageRow(Context context) {
            super(context);
        }

        @Override
        public void setValue(String value) {
            super.setValue(value);
            showSummary();
        }

        void showSummary() {
            String value = getValue();
            int index = value == null ? -1 : findIndexOfValue(value);
            CharSequence[] entries = getEntries();
            String label = index < 0 || entries == null ? null : String.valueOf(entries[index]);
            setSummary(saveStorageSummary(value, label, entries != null && entries.length > 1));
        }

        @Override
        protected void onBindView(View view) {
            super.onBindView(view);
            showAllText(view);
            ScreenColors.row(view, this);
            view.setAccessibilityDelegate(new RowSemantics(this, Button.class));
        }

        /** Its list takes the screen's colours, as the other rows' dialogs do. */
        @Override
        protected void showDialog(Bundle state) {
            super.showDialog(state);
            if (getDialog() instanceof AlertDialog) ScreenColors.dialog((AlertDialog) getDialog());
        }
    }

    /**
     * The download action's row. Its summary follows its value, whoever sets it: the person or the
     * shared page syncing it from the setting.
     */
    static final class DownloadActionRow extends PlainSummaryList {
        DownloadActionRow(Context context) {
            super(context);
        }

        @Override
        public void setValue(String value) {
            super.setValue(value);
            showSummary();
        }

        void showSummary() {
            setSummary(downloadActionSummary(SendLink.Action.SEND.name().equals(getValue())
                    ? SendLink.Action.SEND : SendLink.Action.SAVE));
        }

        @Override
        protected void onBindView(View view) {
            super.onBindView(view);
            showAllText(view);
            ScreenColors.row(view, this);
            view.setAccessibilityDelegate(new RowSemantics(this, Button.class));
        }

        /** Its list takes the screen's colours, as the other rows' dialogs do. */
        @Override
        protected void showDialog(Bundle state) {
            super.showDialog(state);
            if (getDialog() instanceof AlertDialog) ScreenColors.dialog((AlertDialog) getDialog());
        }
    }

    /**
     * The send-to app's row. Its summary follows its text, whoever sets it: the person or the
     * shared page syncing it from the setting.
     */
    static final class SendAppRow extends EditTextPreference {
        SendAppRow(Context context) {
            super(context);
        }

        @Override
        public void setText(String text) {
            super.setText(text);
            setSummary(sendAppSummary(text));
        }

        @Override
        protected void onBindView(View view) {
            super.onBindView(view);
            showAllText(view);
            ScreenColors.row(view, this);
            view.setAccessibilityDelegate(new RowSemantics(this, Button.class));
        }

        /** Its edit dialog takes the screen's colours, as the folder's does. */
        @Override
        protected void showDialog(Bundle state) {
            super.showDialog(state);
            if (getDialog() instanceof AlertDialog) ScreenColors.dialog((AlertDialog) getDialog());
            fitAboveKeyboard(getDialog());
        }
    }

    /**
     * AMOLED's Background color row (#214), or its Light background color row. Its summary follows
     * its text, whoever sets it, and Save turns down a colour {@link AmoledBackground} (or
     * {@link AmoledLightBackground}) refuses with the dialog still open, so what was typed can be
     * fixed rather than typed again.
     */
    static final class BackgroundRow extends EditTextPreference {
        /** Says why Save was refused. The page sets it, since its dialogs close with it. */
        @Nullable Consumer<String> refused;

        /** Whether it's the Light background color row. */
        final boolean light;

        BackgroundRow(Context context) {
            this(context, false);
        }

        BackgroundRow(Context context, boolean light) {
            super(context);
            this.light = light;
        }

        @Override
        public void setText(String text) {
            super.setText(text);
            setSummary(light ? lightBackgroundSummary(text) : backgroundSummary(text));
        }

        @Override
        protected void onBindView(View view) {
            super.onBindView(view);
            showAllText(view);
            ScreenColors.row(view, this);
            view.setAccessibilityDelegate(new RowSemantics(this, Button.class));
        }

        /** Its edit dialog takes the screen's colours, as the folder's does. */
        @Override
        protected void showDialog(Bundle state) {
            super.showDialog(state);
            if (getDialog() instanceof AlertDialog) {
                AlertDialog dialog = (AlertDialog) getDialog();
                ScreenColors.dialog(dialog);
                dialog.getButton(DialogInterface.BUTTON_POSITIVE).setOnClickListener(button -> {
                    String typed = getEditText().getText().toString();
                    String why = light ? AmoledLightBackground.problem(typed) : AmoledBackground.problem(typed);
                    if (why != null) {
                        if (refused != null) refused.accept(why);
                        return;
                    }
                    // As Android's own button does: the click, then the close, each posted in turn.
                    Handler main = new Handler(Looper.getMainLooper());
                    main.post(() -> onClick(dialog, DialogInterface.BUTTON_POSITIVE));
                    main.post(dialog::dismiss);
                });
            }
            fitAboveKeyboard(getDialog());
        }
    }

    /**
     * A Badge and logo colors row (#263): a color code. Save turns down one
     * {@link app.morphe.extension.facebook.theme.MarkColors} refuses with the dialog still open, as
     * the Background color row does, and its summary follows the code.
     */
    static final class MarkColorRow extends EditTextPreference {
        /** Says why Save was refused. The page sets it, since its dialogs close with it. */
        @Nullable Consumer<String> refused;

        /** Whose row it is: the badges', the logo's or the selected tab's. */
        final app.morphe.extension.facebook.theme.MarkColors.Mark mark;

        MarkColorRow(Context context, app.morphe.extension.facebook.theme.MarkColors.Mark mark) {
            super(context);
            this.mark = mark;
        }

        @Override
        public void setText(String text) {
            super.setText(text);
            setSummary(HushfacebookPreferenceFragment.markColorSummary(mark, text));
        }

        @Override
        protected void onBindView(View view) {
            super.onBindView(view);
            showAllText(view);
            ScreenColors.row(view, this);
            view.setAccessibilityDelegate(new RowSemantics(this, Button.class));
        }

        /** Its edit dialog takes the screen's colours, as the Background color row's does. */
        @Override
        protected void showDialog(Bundle state) {
            super.showDialog(state);
            if (getDialog() instanceof AlertDialog) {
                AlertDialog dialog = (AlertDialog) getDialog();
                ScreenColors.dialog(dialog);
                dialog.getButton(DialogInterface.BUTTON_POSITIVE).setOnClickListener(button -> {
                    String why = app.morphe.extension.facebook.theme.MarkColors.problem(
                            getEditText().getText().toString());
                    if (why != null) {
                        if (refused != null) refused.accept(why);
                        return;
                    }
                    Handler main = new Handler(Looper.getMainLooper());
                    main.post(() -> onClick(dialog, DialogInterface.BUTTON_POSITIVE));
                    main.post(dialog::dismiss);
                });
            }
            fitAboveKeyboard(getDialog());
        }
    }

    /**
     * A Text and splash colors row (#721): a color code, set with red, green and blue sliders or
     * typed, in {@link TextColorEditor}. It keeps the code the way a Badge color row does, so the page
     * saves it and says a restart is owed in the same way, and its summary follows the code.
     */
    static final class TextColorRow extends EditTextPreference {
        /** Whose row it is. */
        final app.morphe.extension.facebook.theme.TextColors.Part part;

        /** Opens the slider editor. The page sets it; without one a tap opens the plain code field. */
        @Nullable Runnable editor;

        TextColorRow(Context context, app.morphe.extension.facebook.theme.TextColors.Part part) {
            super(context);
            this.part = part;
        }

        @Override
        public void setText(String text) {
            super.setText(text);
            setSummary(HushfacebookPreferenceFragment.textColorSummary(part, text));
        }

        /** Takes [code] as Save would from the dialog: the page's change listener first, then the row. */
        boolean take(String code) {
            if (!callChangeListener(code)) return false;
            setText(code);
            return true;
        }

        @Override
        protected void onClick() {
            if (editor != null) {
                editor.run();
                return;
            }
            super.onClick();
        }

        @Override
        protected void onBindView(View view) {
            super.onBindView(view);
            showAllText(view);
            ScreenColors.row(view, this);
            view.setAccessibilityDelegate(new RowSemantics(this, Button.class));
        }
    }

    /**
     * A Top bar color row (#671): a color code for Home's top bar, or with [second] the one it fades
     * into. Save turns down a code {@link app.morphe.extension.facebook.theme.MarkColors} refuses
     * with the dialog still open, as a Badge color row does. The first row's code changes what the
     * second one's summary says, so it brings that one up to date too.
     */
    static final class TopBarColorRow extends EditTextPreference {
        /** Says why Save was refused. The page sets it, since its dialogs close with it. */
        @Nullable Consumer<String> refused;

        /** Whether this is the second color's row. */
        final boolean second;

        /** The other row of the two, once the page has both. */
        @Nullable TopBarColorRow other;

        TopBarColorRow(Context context, boolean second) {
            super(context);
            this.second = second;
        }

        @Override
        public void setText(String text) {
            super.setText(text);
            describe();
            if (!second && other != null) other.describe();
        }

        /** Its summary, for its own code and the first color's. */
        void describe() {
            String first = second
                    ? (other != null ? other.getText() : Settings.TOP_BAR_COLOR.savedValue())
                    : getText();
            setSummary(HushfacebookPreferenceFragment.topBarColorSummary(second, getText(), first));
        }

        @Override
        protected void onBindView(View view) {
            super.onBindView(view);
            showAllText(view);
            ScreenColors.row(view, this);
            view.setAccessibilityDelegate(new RowSemantics(this, Button.class));
        }

        /** Its edit dialog takes the screen's colours, as the Background color row's does. */
        @Override
        protected void showDialog(Bundle state) {
            super.showDialog(state);
            if (getDialog() instanceof AlertDialog) {
                AlertDialog dialog = (AlertDialog) getDialog();
                ScreenColors.dialog(dialog);
                dialog.getButton(DialogInterface.BUTTON_POSITIVE).setOnClickListener(button -> {
                    String why = app.morphe.extension.facebook.theme.MarkColors.problem(
                            getEditText().getText().toString());
                    if (why != null) {
                        if (refused != null) refused.accept(why);
                        return;
                    }
                    Handler main = new Handler(Looper.getMainLooper());
                    main.post(() -> onClick(dialog, DialogInterface.BUTTON_POSITIVE));
                    main.post(dialog::dismiss);
                });
            }
            fitAboveKeyboard(getDialog());
        }
    }

    /**
     * A Chat background row (#573): the color behind the messages of every chat, or of the last
     * chat seen. Its summary follows its text, and Save keeps the dialog open over a code that
     * {@link app.morphe.extension.facebook.chats.ChatBackground} won't take.
     */
    static final class ChatColorRow extends EditTextPreference {
        /** Says why Save was refused. The page sets it, since its dialogs close with it. */
        @Nullable Consumer<String> refused;

        /** Whether this is the last chat's row rather than every chat's. */
        final boolean lastChat;

        /** The last chat as {key, name}, or null for every chat's row or when no chat has been seen. */
        @Nullable final String[] chat;

        ChatColorRow(Context context, boolean lastChat, @Nullable String[] chat) {
            super(context);
            this.lastChat = lastChat;
            this.chat = chat;
        }

        @Override
        public void setText(String text) {
            super.setText(text);
            setSummary(HushfacebookPreferenceFragment.chatColorSummary(lastChat, chat, text));
        }

        @Override
        protected void onBindView(View view) {
            super.onBindView(view);
            showAllText(view);
            ScreenColors.row(view, this);
            view.setAccessibilityDelegate(new RowSemantics(this, Button.class));
        }

        /** Its edit dialog takes the screen's colours, as the Background color row's does. */
        @Override
        protected void showDialog(Bundle state) {
            super.showDialog(state);
            if (getDialog() instanceof AlertDialog) {
                AlertDialog dialog = (AlertDialog) getDialog();
                ScreenColors.dialog(dialog);
                dialog.getButton(DialogInterface.BUTTON_POSITIVE).setOnClickListener(button -> {
                    String why = app.morphe.extension.facebook.chats.ChatBackground.problem(
                            getEditText().getText().toString());
                    if (why != null) {
                        if (refused != null) refused.accept(why);
                        return;
                    }
                    Handler main = new Handler(Looper.getMainLooper());
                    main.post(() -> onClick(dialog, DialogInterface.BUTTON_POSITIVE));
                    main.post(dialog::dismiss);
                });
            }
            fitAboveKeyboard(getDialog());
        }
    }

    /**
     * Home header text's row (#230), and the emoji's and the opening pause title's. Its summary
     * follows its text, whoever sets it, and says what the text shows.
     */
    static final class HeaderTextRow extends EditTextPreference {
        /** What the summary says for the text, the header's words or the emoji after the logo. */
        private final java.util.function.Function<String, String> summary;

        HeaderTextRow(Context context) {
            this(context, HushfacebookPreferenceFragment::headerTextSummary);
        }

        HeaderTextRow(Context context, java.util.function.Function<String, String> summary) {
            super(context);
            this.summary = summary;
        }

        @Override
        public void setText(String text) {
            super.setText(text);
            setSummary(summary.apply(text));
        }

        @Override
        protected void onBindView(View view) {
            super.onBindView(view);
            showAllText(view);
            ScreenColors.row(view, this);
            view.setAccessibilityDelegate(new RowSemantics(this, Button.class));
        }

        /** Its edit dialog takes the screen's colours, as the other rows' dialogs do. */
        @Override
        protected void showDialog(Bundle state) {
            super.showDialog(state);
            if (getDialog() instanceof AlertDialog) ScreenColors.dialog((AlertDialog) getDialog());
            fitAboveKeyboard(getDialog());
        }
    }

    /**
     * One of the Local profile counts rows (#280): digits for the friends, followers or following
     * count of your own profile. Its summary follows its text, whoever sets it.
     */
    static final class CountRow extends EditTextPreference {
        /** Which count the row keeps. */
        final app.morphe.extension.facebook.profile.LocalProfileCounts.Count count;

        CountRow(Context context, app.morphe.extension.facebook.profile.LocalProfileCounts.Count count) {
            super(context);
            this.count = count;
        }

        @Override
        public void setText(String text) {
            super.setText(text);
            setSummary(HushfacebookPreferenceFragment.countSummary(count, text));
        }

        @Override
        protected void onBindView(View view) {
            super.onBindView(view);
            showAllText(view);
            ScreenColors.row(view, this);
            view.setAccessibilityDelegate(new RowSemantics(this, Button.class));
        }

        /** Its edit dialog takes the screen's colors, as the other rows' dialogs do. */
        @Override
        protected void showDialog(Bundle state) {
            super.showDialog(state);
            if (getDialog() instanceof AlertDialog) ScreenColors.dialog((AlertDialog) getDialog());
            fitAboveKeyboard(getDialog());
        }
    }

    /** The Round stories tray's size row (#260). Its summary follows its text, whoever sets it. */
    static final class SizeRow extends EditTextPreference {
        SizeRow(Context context) {
            super(context);
        }

        @Override
        public void setText(String text) {
            super.setText(text);
            setSummary(HushfacebookPreferenceFragment.sizeSummary(text));
        }

        @Override
        protected void onBindView(View view) {
            super.onBindView(view);
            showAllText(view);
            ScreenColors.row(view, this);
            view.setAccessibilityDelegate(new RowSemantics(this, Button.class));
        }

        @Override
        protected void showDialog(Bundle state) {
            super.showDialog(state);
            if (getDialog() instanceof AlertDialog) ScreenColors.dialog((AlertDialog) getDialog());
            fitAboveKeyboard(getDialog());
        }
    }

    /** The In-app proxy row (#504). Its summary follows its text, whoever sets it. */
    static final class ProxyRow extends EditTextPreference {
        ProxyRow(Context context) {
            super(context);
        }

        @Override
        public void setText(String text) {
            super.setText(text);
            setSummary(HushfacebookPreferenceFragment.proxySummary(text));
        }

        @Override
        protected void onBindView(View view) {
            super.onBindView(view);
            showAllText(view);
            ScreenColors.row(view, this);
            view.setAccessibilityDelegate(new RowSemantics(this, Button.class));
        }

        @Override
        protected void showDialog(Bundle state) {
            super.showDialog(state);
            if (getDialog() instanceof AlertDialog) ScreenColors.dialog((AlertDialog) getDialog());
            fitAboveKeyboard(getDialog());
        }
    }

    /** What a percent row says for the digits typed there. */
    interface PercentSummary {
        String of(String text);
    }

    /**
     * A row that takes a percent, as Bar opacity, Tab bar width and Tab bar height do (#425). Its
     * summary follows its text, whoever sets it.
     */
    static final class PercentRow extends EditTextPreference {
        private final PercentSummary summary;

        PercentRow(Context context, PercentSummary summary) {
            super(context);
            this.summary = summary;
        }

        @Override
        public void setText(String text) {
            super.setText(text);
            setSummary(summary.of(text));
        }

        @Override
        protected void onBindView(View view) {
            super.onBindView(view);
            showAllText(view);
            ScreenColors.row(view, this);
            view.setAccessibilityDelegate(new RowSemantics(this, Button.class));
        }

        @Override
        protected void showDialog(Bundle state) {
            super.showDialog(state);
            if (getDialog() instanceof AlertDialog) ScreenColors.dialog((AlertDialog) getDialog());
            fitAboveKeyboard(getDialog());
        }
    }

    /**
     * The start tab's row. Its summary follows its value, whoever sets it: the person, the shared
     * page syncing it from the setting, or an import.
     */
    static final class StartTabRow extends PlainSummaryList {
        StartTabRow(Context context) {
            super(context);
        }

        @Override
        public void setValue(String value) {
            super.setValue(value);
            showSummary();
        }

        void showSummary() {
            StartTab tab = StartTab.MARKETPLACE;
            for (StartTab candidate : StartTab.values()) {
                if (candidate.name().equals(getValue())) tab = candidate;
            }
            setSummary(startTabSummary(tab));
        }

        @Override
        protected void onBindView(View view) {
            super.onBindView(view);
            showAllText(view);
            ScreenColors.row(view, this);
            view.setAccessibilityDelegate(new RowSemantics(this, Button.class));
        }

        /** Its list takes the screen's colours, as the other rows' dialogs do. */
        @Override
        protected void showDialog(Bundle state) {
            super.showDialog(state);
            if (getDialog() instanceof AlertDialog) ScreenColors.dialog((AlertDialog) getDialog());
        }
    }

    /**
     * The Feeds filter's row, under the start tab's. Its summary follows its value, whoever sets
     * it: the person, the shared page syncing it from the setting, or an import.
     */
    /** The language Translate posts translates to, with its name under the title. */
    static final class TranslateToRow extends PlainSummaryList {
        TranslateToRow(Context context) {
            super(context);
        }

        @Override
        public void setValue(String value) {
            super.setValue(value);
            showSummary();
        }

        void showSummary() {
            CharSequence chosen = getEntry();
            setSummary(chosen == null ? L10n.t("The phone's language") : chosen);
        }

        @Override
        protected void onBindView(View view) {
            super.onBindView(view);
            showAllText(view);
            ScreenColors.row(view, this);
            view.setAccessibilityDelegate(new RowSemantics(this, Button.class));
        }

        /** Its list takes the screen's colours, as the other rows' dialogs do. */
        @Override
        protected void showDialog(Bundle state) {
            super.showDialog(state);
            if (getDialog() instanceof AlertDialog) ScreenColors.dialog((AlertDialog) getDialog());
        }
    }

    /** Settings language (#582), with the picked language's name under the title. */
    static final class SettingsLanguageRow extends PlainSummaryList {
        SettingsLanguageRow(Context context) {
            super(context);
        }

        @Override
        public void setValue(String value) {
            super.setValue(value);
            showSummary();
        }

        void showSummary() {
            CharSequence chosen = getEntry();
            setSummary(chosen == null ? L10n.t("Same as Facebook") : chosen);
        }

        @Override
        protected void onBindView(View view) {
            super.onBindView(view);
            showAllText(view);
            ScreenColors.row(view, this);
            view.setAccessibilityDelegate(new RowSemantics(this, Button.class));
        }

        /** Its list takes the screen's colours, as the other rows' dialogs do. */
        @Override
        protected void showDialog(Bundle state) {
            super.showDialog(state);
            if (getDialog() instanceof AlertDialog) ScreenColors.dialog((AlertDialog) getDialog());
        }
    }

    static final class FeedsSubtabRow extends PlainSummaryList {
        FeedsSubtabRow(Context context) {
            super(context);
        }

        @Override
        public void setValue(String value) {
            super.setValue(value);
            showSummary();
        }

        void showSummary() {
            FeedsSubtab subtab = FeedsSubtab.ALL;
            for (FeedsSubtab candidate : FeedsSubtab.values()) {
                if (candidate.name().equals(getValue())) subtab = candidate;
            }
            setSummary(feedsSubtabSummary(subtab));
        }

        @Override
        protected void onBindView(View view) {
            super.onBindView(view);
            showAllText(view);
            ScreenColors.row(view, this);
            view.setAccessibilityDelegate(new RowSemantics(this, Button.class));
        }

        /** Its list takes the screen's colours, as the other rows' dialogs do. */
        @Override
        protected void showDialog(Bundle state) {
            super.showDialog(state);
            if (getDialog() instanceof AlertDialog) ScreenColors.dialog((AlertDialog) getDialog());
        }
    }

    /**
     * Home's feed row, under Following feed on Home. Its summary follows its value, whoever sets
     * it, and says so while the switch is off, as the seen posts time's does.
     */
    static final class HomeFeedRow extends PlainSummaryList {
        HomeFeedRow(Context context) {
            super(context);
        }

        @Override
        public void setValue(String value) {
            super.setValue(value);
            showSummary();
        }

        /** It's greyed out while Following feed on Home is off, and its summary then says so. */
        @Override
        public void setEnabled(boolean enabled) {
            super.setEnabled(enabled);
            showSummary();
        }

        void showSummary() {
            FeedsSubtab feed = FeedsSubtab.ALL;
            for (FeedsSubtab candidate : FeedsSubtab.values()) {
                if (candidate.name().equals(getValue())) feed = candidate;
            }
            String summary = homeFeedSummary(feed);
            if (!isEnabled()) {
                summary += " " + L10n.f("Turn on %1$s to use this.", L10n.isolate(SwitchLabels.title(Settings.FOLLOWING_FEED_HOME)));
            }
            setSummary(summary);
        }

        @Override
        protected void onBindView(View view) {
            super.onBindView(view);
            showAllText(view);
            ScreenColors.row(view, this);
            view.setAccessibilityDelegate(new RowSemantics(this, Button.class));
        }

        /** Its list takes the screen's colours, as the other rows' dialogs do. */
        @Override
        protected void showDialog(Bundle state) {
            super.showDialog(state);
            if (getDialog() instanceof AlertDialog) ScreenColors.dialog((AlertDialog) getDialog());
        }
    }

    /**
     * The comment order's row. Its summary follows its value, whoever sets it: the person, the
     * shared page syncing it from the setting, or an import.
     */
    static final class CommentOrderRow extends PlainSummaryList {
        CommentOrderRow(Context context) {
            super(context);
        }

        @Override
        public void setValue(String value) {
            super.setValue(value);
            showSummary();
        }

        void showSummary() {
            CommentOrder order = CommentOrder.FACEBOOK;
            for (CommentOrder candidate : CommentOrder.values()) {
                if (candidate.name().equals(getValue())) order = candidate;
            }
            setSummary(commentOrderSummary(order));
        }

        @Override
        protected void onBindView(View view) {
            super.onBindView(view);
            showAllText(view);
            ScreenColors.row(view, this);
            view.setAccessibilityDelegate(new RowSemantics(this, Button.class));
        }

        /** Its list takes the screen's colours, as the other rows' dialogs do. */
        @Override
        protected void showDialog(Bundle state) {
            super.showDialog(state);
            if (getDialog() instanceof AlertDialog) ScreenColors.dialog((AlertDialog) getDialog());
        }
    }

    /** The Reels order row, built like the comment order's: its summary follows its value. */
    static final class ReelsOrderRow extends PlainSummaryList {
        ReelsOrderRow(Context context) {
            super(context);
        }

        @Override
        public void setValue(String value) {
            super.setValue(value);
            showSummary();
        }

        void showSummary() {
            ReelsOrder order = ReelsOrder.NEWEST;
            for (ReelsOrder candidate : ReelsOrder.values()) {
                if (candidate.name().equals(getValue())) order = candidate;
            }
            setSummary(reelsOrderSummary(order));
        }

        @Override
        protected void onBindView(View view) {
            super.onBindView(view);
            showAllText(view);
            ScreenColors.row(view, this);
            view.setAccessibilityDelegate(new RowSemantics(this, Button.class));
        }

        @Override
        protected void showDialog(Bundle state) {
            super.showDialog(state);
            if (getDialog() instanceof AlertDialog) ScreenColors.dialog((AlertDialog) getDialog());
        }
    }

    /** The group order row, built like the comment order's: its summary follows its value. */
    static final class GroupOrderRow extends PlainSummaryList {
        GroupOrderRow(Context context) {
            super(context);
        }

        @Override
        public void setValue(String value) {
            super.setValue(value);
            showSummary();
        }

        void showSummary() {
            GroupOrder order = GroupOrder.FACEBOOK;
            for (GroupOrder candidate : GroupOrder.values()) {
                if (candidate.name().equals(getValue())) order = candidate;
            }
            setSummary(groupOrderSummary(order));
        }

        @Override
        protected void onBindView(View view) {
            super.onBindView(view);
            showAllText(view);
            ScreenColors.row(view, this);
            view.setAccessibilityDelegate(new RowSemantics(this, Button.class));
        }

        @Override
        protected void showDialog(Bundle state) {
            super.showDialog(state);
            if (getDialog() instanceof AlertDialog) ScreenColors.dialog((AlertDialog) getDialog());
        }
    }

    /**
     * The app lock's time away row. Its summary follows its value, whoever sets it: the person, the
     * shared page syncing it from the setting, or an import.
     */
    static final class LockAfterRow extends PlainSummaryList {
        LockAfterRow(Context context) {
            super(context);
        }

        @Override
        public void setValue(String value) {
            super.setValue(value);
            showSummary();
        }

        void showSummary() {
            AppLock.After after = AppLock.After.ONE_MINUTE;
            for (AppLock.After candidate : AppLock.After.values()) {
                if (candidate.name().equals(getValue())) after = candidate;
            }
            String summary = lockAfterSummary(after);
            if (!isEnabled()) {
                summary += " " + L10n.f("Turn on %1$s to use this.", L10n.isolate(SwitchLabels.title(Settings.APP_LOCK)));
            }
            setSummary(summary);
        }

        /** It's greyed out while Lock Facebook is off, and its summary then says so. */
        @Override
        public void setEnabled(boolean enabled) {
            super.setEnabled(enabled);
            showSummary();
        }

        @Override
        protected void onBindView(View view) {
            super.onBindView(view);
            showAllText(view);
            ScreenColors.row(view, this);
            view.setAccessibilityDelegate(new RowSemantics(this, Button.class));
        }

        /** Its list takes the screen's colours, as the other rows' dialogs do. */
        @Override
        protected void showDialog(Bundle state) {
            super.showDialog(state);
            if (getDialog() instanceof AlertDialog) ScreenColors.dialog((AlertDialog) getDialog());
        }
    }

    /**
     * The seen posts row: how long a post you've scrolled past stays hidden. Its summary follows its
     * value, whoever sets it: the person, the shared page syncing it from the setting, or an import.
     */
    static final class SeenKeepRow extends PlainSummaryList {
        SeenKeepRow(Context context) {
            super(context);
        }

        @Override
        public void setValue(String value) {
            super.setValue(value);
            showSummary();
        }

        /** It's greyed out while Hide seen posts is off, and its summary then says so. */
        @Override
        public void setEnabled(boolean enabled) {
            super.setEnabled(enabled);
            showSummary();
        }

        void showSummary() {
            SeenPosts.Keep keep = SeenPosts.Keep.SEVEN_DAYS;
            for (SeenPosts.Keep candidate : SeenPosts.Keep.values()) {
                if (candidate.name().equals(getValue())) keep = candidate;
            }
            String summary = seenKeepSummary(keep);
            if (!isEnabled()) {
                summary += " " + L10n.f("Turn on %1$s to use this.", L10n.isolate(SwitchLabels.title(Settings.HIDE_SEEN_POSTS)));
            }
            setSummary(summary);
        }

        @Override
        protected void onBindView(View view) {
            super.onBindView(view);
            showAllText(view);
            ScreenColors.row(view, this);
            view.setAccessibilityDelegate(new RowSemantics(this, Button.class));
        }

        /** Its list takes the screen's colours, as the other rows' dialogs do. */
        @Override
        protected void showDialog(Bundle state) {
            super.showDialog(state);
            if (getDialog() instanceof AlertDialog) ScreenColors.dialog((AlertDialog) getDialog());
        }
    }

    /**
     * The opening pause length row. Its summary follows its value, whoever sets it: the person,
     * the shared page syncing it from the setting, or an import.
     */
    static final class PauseLengthRow extends PlainSummaryList {
        PauseLengthRow(Context context) {
            super(context);
        }

        @Override
        public void setValue(String value) {
            super.setValue(value);
            showSummary();
        }

        /** It's greyed out while Opening pause is off, and its summary then says so. */
        @Override
        public void setEnabled(boolean enabled) {
            super.setEnabled(enabled);
            showSummary();
        }

        void showSummary() {
            OpeningPause.Length length = OpeningPause.Length.FIVE_SECONDS;
            for (OpeningPause.Length candidate : OpeningPause.Length.values()) {
                if (candidate.name().equals(getValue())) length = candidate;
            }
            String summary = pauseLengthSummary(length);
            if (!isEnabled()) {
                summary += " " + L10n.f("Turn on %1$s to use this.", L10n.isolate(SwitchLabels.title(Settings.OPENING_PAUSE)));
            }
            setSummary(summary);
        }

        @Override
        protected void onBindView(View view) {
            super.onBindView(view);
            showAllText(view);
            ScreenColors.row(view, this);
            view.setAccessibilityDelegate(new RowSemantics(this, Button.class));
        }

        /** Its list takes the screen's colours, as the other rows' dialogs do. */
        @Override
        protected void showDialog(Bundle state) {
            super.showDialog(state);
            if (getDialog() instanceof AlertDialog) ScreenColors.dialog((AlertDialog) getDialog());
        }
    }

    /**
     * A list row under a switch: Take breaks' use time or break length, or Show Reels in gray's Turn
     * gray over. Its summary follows its value, whoever sets it: the person, the shared page
     * syncing it from the setting, or an import.
     */
    static final class BreakRow extends PlainSummaryList {
        private final Function<String, String> summaryOf;
        private final BooleanSetting[] parents;

        BreakRow(Context context, Function<String, String> summaryOf) {
            this(context, summaryOf, Settings.TAKE_BREAKS);
        }

        BreakRow(Context context, Function<String, String> summaryOf, BooleanSetting... parents) {
            super(context);
            this.summaryOf = summaryOf;
            this.parents = parents;
        }

        @Override
        public void setValue(String value) {
            super.setValue(value);
            showSummary();
        }

        /** It's greyed out while its switch is off, and its summary then says so. */
        @Override
        public void setEnabled(boolean enabled) {
            super.setEnabled(enabled);
            showSummary();
        }

        void showSummary() {
            // The list's constructor can set a value before this row has its summary.
            if (summaryOf == null) return;
            String summary = summaryOf.apply(getValue());
            if (!isEnabled()) {
                summary += " " + L10n.f("Turn on %1$s to use this.",
                        L10n.isolate(SwitchLabels.title(SettingsRows.firstOff(parents))));
            }
            setSummary(summary);
        }

        @Override
        protected void onBindView(View view) {
            super.onBindView(view);
            showAllText(view);
            ScreenColors.row(view, this);
            view.setAccessibilityDelegate(new RowSemantics(this, Button.class));
        }

        /** Its list takes the screen's colours, as the other rows' dialogs do. */
        @Override
        protected void showDialog(Bundle state) {
            super.showDialog(state);
            if (getDialog() instanceof AlertDialog) ScreenColors.dialog((AlertDialog) getDialog());
        }
    }

    /**
     * The Recently watched keep row: how long an entry stays on the list. Its summary follows its
     * value, whoever sets it: the person, the shared page syncing it from the setting, or an import.
     * It stays usable with recording off, since what's listed still ages.
     */
    static final class WatchedKeepRow extends PlainSummaryList {
        WatchedKeepRow(Context context) {
            super(context);
        }

        @Override
        public void setValue(String value) {
            super.setValue(value);
            showSummary();
        }

        void showSummary() {
            RecentlyWatched.Keep keep = RecentlyWatched.Keep.THIRTY_DAYS;
            for (RecentlyWatched.Keep candidate : RecentlyWatched.Keep.values()) {
                if (candidate.name().equals(getValue())) keep = candidate;
            }
            setSummary(watchedKeepSummary(keep));
        }

        @Override
        protected void onBindView(View view) {
            super.onBindView(view);
            showAllText(view);
            ScreenColors.row(view, this);
            view.setAccessibilityDelegate(new RowSemantics(this, Button.class));
        }

        /** Its list takes the screen's colours, as the other rows' dialogs do. */
        @Override
        protected void showDialog(Bundle state) {
            super.showDialog(state);
            if (getDialog() instanceof AlertDialog) ScreenColors.dialog((AlertDialog) getDialog());
        }
    }

    /**
     * The Burn-in guard row (#288). Its summary follows its value, whoever sets it: the person or an
     * import.
     */
    static final class BurnInGuardRow extends PlainSummaryList {
        BurnInGuardRow(Context context) {
            super(context);
        }

        @Override
        public void setValue(String value) {
            super.setValue(value);
            showSummary();
        }

        void showSummary() {
            BurnInMode mode = BurnInMode.OFF;
            for (BurnInMode candidate : BurnInMode.values()) {
                if (candidate.name().equals(getValue())) mode = candidate;
            }
            setSummary(burnInSummary(mode));
        }

        @Override
        protected void onBindView(View view) {
            super.onBindView(view);
            showAllText(view);
            ScreenColors.row(view, this);
            view.setAccessibilityDelegate(new RowSemantics(this, Button.class));
        }

        /** Its list takes the screen's colours, as the other rows' dialogs do. */
        @Override
        protected void showDialog(Bundle state) {
            super.showDialog(state);
            if (getDialog() instanceof AlertDialog) ScreenColors.dialog((AlertDialog) getDialog());
        }
    }

    /** The App icon row (#467). Its summary follows its value, whoever sets it. */
    static final class AppIconRow extends PlainSummaryList {
        AppIconRow(Context context) {
            super(context);
        }

        @Override
        public void setValue(String value) {
            super.setValue(value);
            showSummary();
        }

        void showSummary() {
            AppIconChoice choice = AppIconChoice.AS_PATCHED;
            for (AppIconChoice candidate : AppIconChoice.values()) {
                if (candidate.name().equals(getValue())) choice = candidate;
            }
            setSummary(appIconSummary(choice));
        }

        @Override
        protected void onBindView(View view) {
            super.onBindView(view);
            showAllText(view);
            ScreenColors.row(view, this);
            view.setAccessibilityDelegate(new RowSemantics(this, Button.class));
        }

        /** Its list takes the screen's colours, as the other rows' dialogs do. */
        @Override
        protected void showDialog(Bundle state) {
            super.showDialog(state);
            if (getDialog() instanceof AlertDialog) ScreenColors.dialog((AlertDialog) getDialog());
        }
    }

    /**
     * The Dim after row, Burn-in guard's wait (#288). Its summary follows its value, whoever sets it:
     * the person or an import.
     */
    static final class BurnInWaitRow extends PlainSummaryList {
        BurnInWaitRow(Context context) {
            super(context);
        }

        @Override
        public void setValue(String value) {
            super.setValue(value);
            showSummary();
        }

        void showSummary() {
            BurnInWait wait = BurnInWait.FIVE_SECONDS;
            for (BurnInWait candidate : BurnInWait.values()) {
                if (candidate.name().equals(getValue())) wait = candidate;
            }
            setSummary(burnInWaitSummary(wait));
        }

        @Override
        protected void onBindView(View view) {
            super.onBindView(view);
            showAllText(view);
            ScreenColors.row(view, this);
            view.setAccessibilityDelegate(new RowSemantics(this, Button.class));
        }

        /** Its list takes the screen's colours, as the other rows' dialogs do. */
        @Override
        protected void showDialog(Bundle state) {
            super.showDialog(state);
            if (getDialog() instanceof AlertDialog) ScreenColors.dialog((AlertDialog) getDialog());
        }
    }

    /**
     * The Back to Clean mode row (#519). Its summary follows its value, whoever sets it: the person
     * or an import.
     */
    static final class CleanReturnRow extends PlainSummaryList {
        CleanReturnRow(Context context) {
            super(context);
        }

        @Override
        public void setValue(String value) {
            super.setValue(value);
            showSummary();
        }

        void showSummary() {
            CleanReturn choice = CleanReturn.OFF;
            for (CleanReturn candidate : CleanReturn.values()) {
                if (candidate.name().equals(getValue())) choice = candidate;
            }
            setSummary(cleanReturnSummary(choice));
        }

        @Override
        protected void onBindView(View view) {
            super.onBindView(view);
            showAllText(view);
            ScreenColors.row(view, this);
            view.setAccessibilityDelegate(new RowSemantics(this, Button.class));
        }

        /** Its list takes the screen's colours, as the other rows' dialogs do. */
        @Override
        protected void showDialog(Bundle state) {
            super.showDialog(state);
            if (getDialog() instanceof AlertDialog) ScreenColors.dialog((AlertDialog) getDialog());
        }
    }

    /**
     * Fold long posts, Fold long comments (#497) or Fold reel captions (#506). Its summary follows
     * its value, as Reaction's does.
     */
    static final class FoldLinesRow extends PlainSummaryList {
        private final EnumSetting<FoldLines> setting;

        FoldLinesRow(Context context, EnumSetting<FoldLines> setting) {
            super(context);
            this.setting = setting;
        }

        @Override
        public void setValue(String value) {
            super.setValue(value);
            showSummary();
        }

        void showSummary() {
            FoldLines lines = FoldLines.FACEBOOK;
            for (FoldLines candidate : FoldLines.values()) {
                if (candidate.name().equals(getValue())) lines = candidate;
            }
            setSummary(foldLinesSummary(lines, setting));
        }

        @Override
        protected void onBindView(View view) {
            super.onBindView(view);
            showAllText(view);
            ScreenColors.row(view, this);
            view.setAccessibilityDelegate(new RowSemantics(this, Button.class));
        }

        /** Its list takes the screen's colours, as the other rows' dialogs do. */
        @Override
        protected void showDialog(Bundle state) {
            super.showDialog(state);
            if (getDialog() instanceof AlertDialog) ScreenColors.dialog((AlertDialog) getDialog());
        }
    }

    /** Video buffer (#526). Its summary follows its value, as Fold long posts' does. */
    static final class VideoBufferRow extends PlainSummaryList {
        VideoBufferRow(Context context) {
            super(context);
        }

        @Override
        public void setValue(String value) {
            super.setValue(value);
            showSummary();
        }

        void showSummary() {
            BufferSize size = BufferSize.FACEBOOK;
            for (BufferSize candidate : BufferSize.values()) {
                if (candidate.name().equals(getValue())) size = candidate;
            }
            setSummary(videoBufferSummary(size));
        }

        @Override
        protected void onBindView(View view) {
            super.onBindView(view);
            showAllText(view);
            ScreenColors.row(view, this);
            view.setAccessibilityDelegate(new RowSemantics(this, Button.class));
        }

        /** Its list takes the screen's colours, as the other rows' dialogs do. */
        @Override
        protected void showDialog(Bundle state) {
            super.showDialog(state);
            if (getDialog() instanceof AlertDialog) ScreenColors.dialog((AlertDialog) getDialog());
        }
    }

    /** Hold to react's Reaction (#454). Its summary follows its value, as Dim after's does. */
    static final class HoldReactionRow extends PlainSummaryList {
        HoldReactionRow(Context context) {
            super(context);
        }

        @Override
        public void setValue(String value) {
            super.setValue(value);
            showSummary();
        }

        void showSummary() {
            HoldReaction reaction = HoldReaction.PICK;
            for (HoldReaction candidate : HoldReaction.values()) {
                if (candidate.name().equals(getValue())) reaction = candidate;
            }
            setSummary(holdReactionSummary(reaction));
        }

        @Override
        protected void onBindView(View view) {
            super.onBindView(view);
            showAllText(view);
            ScreenColors.row(view, this);
            view.setAccessibilityDelegate(new RowSemantics(this, Button.class));
        }

        /** Its list takes the screen's colours, as the other rows' dialogs do. */
        @Override
        protected void showDialog(Bundle state) {
            super.showDialog(state);
            if (getDialog() instanceof AlertDialog) ScreenColors.dialog((AlertDialog) getDialog());
        }
    }

    /** Show the post date as (#357). Its summary follows its value, as Dim after's does. */
    static final class ReelDateStyleRow extends PlainSummaryList {
        ReelDateStyleRow(Context context) {
            super(context);
        }

        @Override
        public void setValue(String value) {
            super.setValue(value);
            showSummary();
        }

        void showSummary() {
            ReelDateStyle style = ReelDateStyle.AGO;
            for (ReelDateStyle candidate : ReelDateStyle.values()) {
                if (candidate.name().equals(getValue())) style = candidate;
            }
            setSummary(reelDateStyleSummary(style));
        }

        @Override
        protected void onBindView(View view) {
            super.onBindView(view);
            showAllText(view);
            ScreenColors.row(view, this);
            view.setAccessibilityDelegate(new RowSemantics(this, Button.class));
        }

        /** Its list takes the screen's colours, as the other rows' dialogs do. */
        @Override
        protected void showDialog(Bundle state) {
            super.showDialog(state);
            if (getDialog() instanceof AlertDialog) ScreenColors.dialog((AlertDialog) getDialog());
        }
    }

    /** Open comments at (#179). Its summary follows its value, as Show the post date as does. */
    static final class CommentsHeightRow extends PlainSummaryList {
        CommentsHeightRow(Context context) {
            super(context);
        }

        @Override
        public void setValue(String value) {
            super.setValue(value);
            showSummary();
        }

        void showSummary() {
            CommentsHeight height = CommentsHeight.FACEBOOK;
            for (CommentsHeight candidate : CommentsHeight.values()) {
                if (candidate.name().equals(getValue())) height = candidate;
            }
            setSummary(commentsHeightSummary(height));
        }

        @Override
        protected void onBindView(View view) {
            super.onBindView(view);
            showAllText(view);
            ScreenColors.row(view, this);
            view.setAccessibilityDelegate(new RowSemantics(this, Button.class));
        }

        /** Its list takes the screen's colours, as the other rows' dialogs do. */
        @Override
        protected void showDialog(Bundle state) {
            super.showDialog(state);
            if (getDialog() instanceof AlertDialog) ScreenColors.dialog((AlertDialog) getDialog());
        }
    }

    /**
     * The Mark new settings row (#16). Its summary follows its value, whoever sets it: the person or
     * an import.
     */
    static final class NewRowMarkRow extends PlainSummaryList {
        NewRowMarkRow(Context context) {
            super(context);
        }

        @Override
        public void setValue(String value) {
            super.setValue(value);
            showSummary();
        }

        void showSummary() {
            NewRowMark mark = NewRowMark.ONE_VISIT;
            for (NewRowMark candidate : NewRowMark.values()) {
                if (candidate.name().equals(getValue())) mark = candidate;
            }
            setSummary(newRowMarkSummary(mark));
        }

        @Override
        protected void onBindView(View view) {
            super.onBindView(view);
            showAllText(view);
            ScreenColors.row(view, this);
            view.setAccessibilityDelegate(new RowSemantics(this, Button.class));
        }

        /** Its list takes the screen's colours, as the other rows' dialogs do. */
        @Override
        protected void showDialog(Bundle state) {
            super.showDialog(state);
            if (getDialog() instanceof AlertDialog) ScreenColors.dialog((AlertDialog) getDialog());
        }
    }

    /**
     * The Header text font row (#532). Its summary follows its value, whoever sets it: the person or
     * an import.
     */
    static final class HeaderFontRow extends PlainSummaryList {
        HeaderFontRow(Context context) {
            super(context);
        }

        @Override
        public void setValue(String value) {
            super.setValue(value);
            showSummary();
        }

        void showSummary() {
            HeaderFont font = HeaderFont.BOLD;
            for (HeaderFont candidate : HeaderFont.values()) {
                if (candidate.name().equals(getValue())) font = candidate;
            }
            setSummary(headerFontSummary(font));
        }

        @Override
        protected void onBindView(View view) {
            super.onBindView(view);
            showAllText(view);
            ScreenColors.row(view, this);
            view.setAccessibilityDelegate(new RowSemantics(this, Button.class));
        }

        /** Its list takes the screen's colours, as the other rows' dialogs do. */
        @Override
        protected void showDialog(Bundle state) {
            super.showDialog(state);
            if (getDialog() instanceof AlertDialog) ScreenColors.dialog((AlertDialog) getDialog());
        }
    }

    /**
     * The text size row. Its summary follows its value, whoever sets it: the person, the shared
     * page syncing it from the setting, or an import.
     */
    static final class TextSizeRow extends PlainSummaryList {
        TextSizeRow(Context context) {
            super(context);
        }

        @Override
        public void setValue(String value) {
            super.setValue(value);
            showSummary();
        }

        void showSummary() {
            TextSize.Scale scale = TextSize.Scale.P100;
            for (TextSize.Scale candidate : TextSize.Scale.values()) {
                if (candidate.name().equals(getValue())) scale = candidate;
            }
            setSummary(textSizeSummary(scale));
        }

        @Override
        protected void onBindView(View view) {
            super.onBindView(view);
            showAllText(view);
            ScreenColors.row(view, this);
            view.setAccessibilityDelegate(new RowSemantics(this, Button.class));
        }

        /** Its list takes the screen's colours, as the other rows' dialogs do. */
        @Override
        protected void showDialog(Bundle state) {
            super.showDialog(state);
            if (getDialog() instanceof AlertDialog) ScreenColors.dialog((AlertDialog) getDialog());
        }
    }

    /**
     * The refresh rate row (#480). Its summary follows its value, whoever sets it: the person, the
     * shared page syncing it from the setting, or an import.
     */
    static final class ReelsTextSizeRow extends PlainSummaryList {
        ReelsTextSizeRow(Context context) {
            super(context);
        }

        @Override
        public void setValue(String value) {
            super.setValue(value);
            showSummary();
        }

        void showSummary() {
            ReelsTextSize.Size size = ReelsTextSize.Size.SAME;
            for (ReelsTextSize.Size candidate : ReelsTextSize.Size.values()) {
                if (candidate.name().equals(getValue())) size = candidate;
            }
            setSummary(reelsTextSizeSummary(size));
        }

        @Override
        protected void onBindView(View view) {
            super.onBindView(view);
            showAllText(view);
            ScreenColors.row(view, this);
            view.setAccessibilityDelegate(new RowSemantics(this, Button.class));
        }

        /** Its list takes the screen's colours, as the other rows' dialogs do. */
        @Override
        protected void showDialog(Bundle state) {
            super.showDialog(state);
            if (getDialog() instanceof AlertDialog) ScreenColors.dialog((AlertDialog) getDialog());
        }
    }

    /**
     * The Reels tab's text size row (#649). Its summary follows its value, whoever sets it: the
     * person, the shared page syncing it from the setting, or an import.
     */
    static final class RefreshRateRow extends PlainSummaryList {
        RefreshRateRow(Context context) {
            super(context);
        }

        @Override
        public void setValue(String value) {
            super.setValue(value);
            showSummary();
        }

        void showSummary() {
            RefreshRate.Rate rate = RefreshRate.Rate.FACEBOOK;
            for (RefreshRate.Rate candidate : RefreshRate.Rate.values()) {
                if (candidate.name().equals(getValue())) rate = candidate;
            }
            setSummary(refreshRateSummary(rate));
        }

        @Override
        protected void onBindView(View view) {
            super.onBindView(view);
            showAllText(view);
            ScreenColors.row(view, this);
            view.setAccessibilityDelegate(new RowSemantics(this, Button.class));
        }

        /** Its list takes the screen's colours, as the other rows' dialogs do. */
        @Override
        protected void showDialog(Bundle state) {
            super.showDialog(state);
            if (getDialog() instanceof AlertDialog) ScreenColors.dialog((AlertDialog) getDialog());
        }
    }

    /**
     * The reaction ceiling row. Its summary follows its value, whoever sets it: the person, the
     * shared page syncing it from the setting, or an import.
     */
    static final class ReactionCeilingRow extends PlainSummaryList {
        ReactionCeilingRow(Context context) {
            super(context);
        }

        @Override
        public void setValue(String value) {
            super.setValue(value);
            showSummary();
        }

        void showSummary() {
            ReactionCeiling ceiling = ReactionCeiling.OFF;
            for (ReactionCeiling candidate : ReactionCeiling.values()) {
                if (candidate.name().equals(getValue())) ceiling = candidate;
            }
            setSummary(ceilingSummary(ceiling));
        }

        @Override
        protected void onBindView(View view) {
            super.onBindView(view);
            showAllText(view);
            ScreenColors.row(view, this);
            view.setAccessibilityDelegate(new RowSemantics(this, Button.class));
        }

        /** Its list takes the screen's colours, as the other rows' dialogs do. */
        @Override
        protected void showDialog(Bundle state) {
            super.showDialog(state);
            if (getDialog() instanceof AlertDialog) ScreenColors.dialog((AlertDialog) getDialog());
        }
    }

    /**
     * The Hide posts older than row (#627). Its summary follows its value, whoever sets it: the
     * person, the shared page syncing it from the setting, or an import.
     */
    static final class PostAgeRow extends PlainSummaryList {
        PostAgeRow(Context context) {
            super(context);
        }

        @Override
        public void setValue(String value) {
            super.setValue(value);
            showSummary();
        }

        void showSummary() {
            PostAge age = PostAge.OFF;
            for (PostAge candidate : PostAge.values()) {
                if (candidate.name().equals(getValue())) age = candidate;
            }
            setSummary(postAgeSummary(age));
        }

        @Override
        protected void onBindView(View view) {
            super.onBindView(view);
            showAllText(view);
            ScreenColors.row(view, this);
            view.setAccessibilityDelegate(new RowSemantics(this, Button.class));
        }

        /** Its list takes the screen's colours, as the other rows' dialogs do. */
        @Override
        protected void showDialog(Bundle state) {
            super.showDialog(state);
            if (getDialog() instanceof AlertDialog) ScreenColors.dialog((AlertDialog) getDialog());
        }
    }

    /**
     * The accent color row. Its summary follows its value, whoever sets it: the person, the shared
     * page syncing it from the setting, or an import.
     */
    static final class AccentRow extends PlainSummaryList {
        /** Whether the Material You theme is in the build, so the pick takes the wallpaper accent's place (#272). */
        private final boolean materialYou;

        AccentRow(Context context, boolean materialYou) {
            super(context);
            this.materialYou = materialYou;
        }

        /** Opens the Custom color editor when Custom is picked (#355). Null where there is no page to show it on. */
        @Nullable
        Runnable customEditor;

        @Override
        protected void onDialogClosed(boolean positiveResult) {
            super.onDialogClosed(positiveResult);
            if (positiveResult && customEditor != null
                    && AccentColor.Preset.CUSTOM.name().equals(getValue())) {
                customEditor.run();
            }
        }

        @Override
        public void setValue(String value) {
            super.setValue(value);
            showSummary();
        }

        void showSummary() {
            AccentColor.Preset accent = AccentColor.Preset.FACEBOOK;
            for (AccentColor.Preset candidate : AccentColor.Preset.values()) {
                if (candidate.name().equals(getValue())) accent = candidate;
            }
            setSummary(accentSummary(accent, materialYou));
        }

        @Override
        protected void onBindView(View view) {
            super.onBindView(view);
            showAllText(view);
            ScreenColors.row(view, this);
            view.setAccessibilityDelegate(new RowSemantics(this, Button.class));
        }

        /** Its list takes the screen's colours, as the other rows' dialogs do. */
        @Override
        protected void showDialog(Bundle state) {
            super.showDialog(state);
            if (getDialog() instanceof AlertDialog) ScreenColors.dialog((AlertDialog) getDialog());
        }
    }

    /**
     * The playback quality's row. Its summary follows its value, whoever sets it: the person, the
     * shared page syncing it from the setting, or an import.
     */
    static final class PlaybackQualityRow extends PlainSummaryList {
        PlaybackQualityRow(Context context) {
            super(context);
        }

        @Override
        public void setValue(String value) {
            super.setValue(value);
            showSummary();
        }

        void showSummary() {
            PlaybackQuality quality = PlaybackQuality.AUTO;
            for (PlaybackQuality candidate : PlaybackQuality.values()) {
                if (candidate.name().equals(getValue())) quality = candidate;
            }
            setSummary(playbackQualitySummary(quality));
        }

        @Override
        protected void onBindView(View view) {
            super.onBindView(view);
            showAllText(view);
            ScreenColors.row(view, this);
            view.setAccessibilityDelegate(new RowSemantics(this, Button.class));
        }

        /** Its list takes the screen's colours, as the other rows' dialogs do. */
        @Override
        protected void showDialog(Bundle state) {
            super.showDialog(state);
            if (getDialog() instanceof AlertDialog) ScreenColors.dialog((AlertDialog) getDialog());
        }
    }

    /**
     * The Reels ([reels]) or Stories quality's row. Its summary follows its value, whoever sets it,
     * as the playback quality's does.
     */
    static final class SurfaceQualityRow extends PlainSummaryList {
        final boolean reels;

        SurfaceQualityRow(Context context, boolean reels) {
            super(context);
            this.reels = reels;
        }

        @Override
        public void setValue(String value) {
            super.setValue(value);
            showSummary();
        }

        void showSummary() {
            SurfaceQuality choice = SurfaceQuality.SAME;
            for (SurfaceQuality candidate : SurfaceQuality.values()) {
                if (candidate.name().equals(getValue())) choice = candidate;
            }
            setSummary(surfaceQualitySummary(choice, reels));
        }

        @Override
        protected void onBindView(View view) {
            super.onBindView(view);
            showAllText(view);
            ScreenColors.row(view, this);
            view.setAccessibilityDelegate(new RowSemantics(this, Button.class));
        }

        /** Its list takes the screen's colours, as the other rows' dialogs do. */
        @Override
        protected void showDialog(Bundle state) {
            super.showDialog(state);
            if (getDialog() instanceof AlertDialog) ScreenColors.dialog((AlertDialog) getDialog());
        }
    }

    /**
     * The row for the hour quiet hours start or end. Its summary follows its value, whoever sets it,
     * as the playback quality's does.
     */
    static final class QuietHourRow extends PlainSummaryList {
        QuietHourRow(Context context) {
            super(context);
        }

        @Override
        public void setValue(String value) {
            super.setValue(value);
            showSummary();
        }

        void showSummary() {
            for (QuietHour candidate : QuietHour.values()) {
                if (candidate.name().equals(getValue())) setSummary(quietHourLabel(candidate));
            }
        }

        @Override
        protected void onBindView(View view) {
            super.onBindView(view);
            showAllText(view);
            ScreenColors.row(view, this);
            view.setAccessibilityDelegate(new RowSemantics(this, Button.class));
        }

        /** Its list takes the screen's colours, as the other rows' dialogs do. */
        @Override
        protected void showDialog(Bundle state) {
            super.showDialog(state);
            if (getDialog() instanceof AlertDialog) ScreenColors.dialog((AlertDialog) getDialog());
        }
    }
}
