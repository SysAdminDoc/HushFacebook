/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.extension.facebook.feed;

import androidx.annotation.Nullable;

import java.lang.reflect.Field;
import java.lang.reflect.InvocationTargetException;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;
import org.json.JSONTokener;

import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Iterator;
import java.util.List;

import app.morphe.extension.facebook.settings.FamilyNames;
import app.morphe.extension.shared.diagnostics.HookStatus;

/**
 * A feed post's own words: {@code message.text} on a GraphQLStory, and the same on the post a share
 * wraps ({@code attached_story}), read the way Facebook's own code reads them.
 *
 * <p>The message is the text the author typed, as the server sends it. Facebook's translation of a
 * post is another field, and the header lines Facebook writes in the reader's language ("shared a
 * memory") aren't in it, so a word matches the same post whatever language the phone is in.
 *
 * <p>The story's two accessors are Redex names that change every build, so the patch fills in a
 * stub for each. Everything after that goes through members Facebook keeps: the model's
 * {@code TreeJNI.mTypeTag}, to be sure it's a TextWithEntities, and
 * {@code BaseModelWithTree.getCachedString}, the reader GraphQLStory's own toString reads
 * "message.text" with. That reader checks the native tree is still there before it reads, so a
 * released model reads as no text rather than crashing.
 *
 * <p>What a post shares counts too (#255): each attachment's {@code title}, a link card's headline,
 * read with the same {@code getCachedString}, and its {@code description}, the line under it, a
 * TextWithEntities read through the kept {@code getCachedModel(int, Class, int)} the way
 * GraphQLStoryAttachment's own accessor reads it (584 {@code A02}, key {@code 0x993583fc}). The
 * attachments come from PostSources' accessor, which the same patch fills in. A build where it
 * isn't filled in reads the messages alone, as before.
 *
 * <p>On 584 a link card's bold headline is usually not that {@code title}: Facebook's own headline
 * reader takes the {@code link_title} of the attachment's first {@code action_links} entry, and its
 * other reader {@code title_with_entities}, and falls back on {@code title} only when those are
 * empty. So each of those is read too: {@code title_with_entities} through {@code getCachedModel}
 * like the description, and every action link's {@code link_title} through {@code getCachedString},
 * the list coming from a stub the patch fills with the attachment's accessor of it.
 *
 * <p>Some 584 cards have none of those (a Page's article shared into a group, a garden blog's
 * link): every one of the fields above reads null and the card draws from a serialized Bloks
 * layout under the attachment's {@code style_infos}, reached through an aliased field whose key
 * depends on the query. For an attachment whose {@code title} reads null, the words are taken from
 * that layout as the tree's own {@code toExpensiveHumanReadableDebugString} spells it out: the
 * {@code bloks_bundle_tree} JSON, and in it the text of every Text component (S22 2026-10-27).
 *
 * <p>Facebook picks that layout by the attachment's style, never by a missing title, so a card can
 * hold one line in its {@code title} and draw another. And a post with several links holds one
 * attachment with a card per link under it, each drawn from its own title, action link, description
 * or layout. The word filter reads both, the way the post shows them ({@link #readAll}). The other
 * rules that ask for a post's words read the post's own cards as before.
 *
 * <p>Nothing here keeps, logs or reports the text. What a read found is one of the shapes in
 * {@link Outcome}, and only the rule that asked sees the words.
 *
 * <p>Hide reposts asks the same accessor only whether a story wraps another ({@link #shareKind}),
 * and reads no text at all.
 */
public final class PostText {
    /** The GraphQL names. See the patch's PostTextAnchors.kt for how the keys were read. */
    static final String MESSAGE_FIELD = "message";
    static final String TEXT_TYPE = "TextWithEntities";
    static final String TEXT_FIELD = "text";
    static final String ATTACHED_STORY_FIELD = "attached_story";
    static final String TEXT_CLASS = "com.facebook.graphql.model.GraphQLTextWithEntities";

    /** An attachment's headline, a plain string, and the line under it, a TextWithEntities. */
    static final int LINK_TITLE_KEY = "title".hashCode();
    static final int LINK_DESCRIPTION_KEY = "description".hashCode();
    /** The headline as a TextWithEntities, and an action link's headline, a plain string. */
    static final int LINK_TITLE_TEXT_KEY = "title_with_entities".hashCode();
    static final int ACTION_LINK_TITLE_KEY = "link_title".hashCode();

    /**
     * A Bloks-drawn card's layout, a JSON string under this field in the attachment's debug string.
     * In the layout a component is an object keyed by its type, one character, and a Text
     * component's string sits under {@code &} (584, S22 2026-10-27).
     */
    static final String BLOKS_TREE_FIELD = "\"bloks_bundle_tree\":";
    static final String BLOKS_TEXT_COMPONENT = String.valueOf((char) 0x341B);
    static final String BLOKS_TEXT = "&";
    /**
     * The cards of a post with several links, or an album's photos: attachments of their own under
     * the post's one attachment. GraphQLStoryAttachment's own getter asks {@code getCachedModelList}
     * for {@code subattachments} as StoryAttachment models (0x3e78a570, 0x1658856 on 589 and 591),
     * and Facebook's card builders read each card's words from what it answers.
     */
    static final String CARD_CLASS = "com.facebook.graphql.model.GraphQLStoryAttachment";
    static final int CARDS_KEY = "subattachments".hashCode();
    static final int CARD_TYPE_TAG = StoryFlag.typeTag("StoryAttachment");

    /** Deeper than any layout seen, so a malformed one can't run the walk away. */
    private static final int BLOKS_MAX_DEPTH = 96;

    /** A tree model is tagged with the first four bytes of its GraphQL type name's MD5. */
    static final int TEXT_TYPE_TAG = StoryFlag.typeTag(TEXT_TYPE);

    /** A tree model keys a field by its name's hash code. */
    static final int TEXT_KEY = TEXT_FIELD.hashCode();

    /**
     * An attachment's picture or video and Facebook's own description of it (#715). The kept
     * {@code GraphQLStoryAttachment} getter for the media asks for {@code media} as a Media
     * (0x62f6fe4, 0x3b563524 on 589 and 590), and Facebook's alt text reader (055z.A05 on 589,
     * 054A.A05 on 590) reads the media's {@code accessibility_caption} (0xea53d3f5).
     */
    static final String MEDIA_CLASS = "com.facebook.graphql.model.GraphQLMedia";
    static final int MEDIA_KEY = "media".hashCode();
    static final int MEDIA_TYPE_TAG = StoryFlag.typeTag("Media");
    static final int PICTURE_DESCRIPTION_KEY = "accessibility_caption".hashCode();

    /**
     * The quotes a picture's description may put around the words it read in the picture, each
     * opening one beside its closing one: straight, curly, guillemets both ways, German low-high
     * and CJK corner brackets.
     */
    private static final char[] OPENING_QUOTES = {'\'', '"', (char) 0x201C, (char) 0x2018, (char) 0x00AB,
            (char) 0x00BB, (char) 0x201E, (char) 0x201A, (char) 0x300C, (char) 0x300E};
    private static final char[] CLOSING_QUOTES = {'\'', '"', (char) 0x201D, (char) 0x2019, (char) 0x00BB,
            (char) 0x00AB, (char) 0x201C, (char) 0x2018, (char) 0x300D, (char) 0x300F};

    static final StoryFlag.Accessor MESSAGE = PostText::message;
    static final StoryFlag.Accessor ATTACHED = PostText::attachedStory;
    static final StoryFlag.Accessor ACTION_LINKS = PostText::actionLinks;

    /** The route the report counts each post on while Hide reposts is on. */
    static final String REPOST_ROUTE = "Reposts";
    /** A story that wraps another story: the kind the report counts it under, and why it was hidden. */
    static final String REPOST = "repost";
    /** What {@link #shareKind} found when the post stays. */
    static final String ORIGINAL = "original post";
    static final String RELEASED = "tree released";
    static final String SHARED_NOT_A_STORY = "ambiguous: shared post not a story";
    static final String SHARED_RELEASED = "shared post's tree released";

    /** What reading one feed unit found. Only {@link #TEXT} carries words. */
    enum Outcome {
        TEXT("text read"),
        NO_TEXT("no text"),
        NO_UNIT("no feed unit"),
        NOT_A_STORY("not a story"),
        NO_READER("reader missing"),
        NO_ACCESSOR("accessor not patched"),
        OTHER_TYPE("ambiguous: text of another type"),
        NOT_A_TREE("ambiguous: text not a tree model"),
        READ_FAILED("read failed");

        /** What the report counts this under: a shape, never content. */
        final String reason;

        Outcome(String reason) {
            this.reason = reason;
        }
    }

    /** What a read found, and the words when it found some: the post's own, then a shared post's. */
    static final class Read {
        final Outcome outcome;
        final List<String> texts;

        Read(Outcome outcome, List<String> texts) {
            this.outcome = outcome;
            this.texts = texts;
        }

        static Read of(Outcome outcome) {
            return new Read(outcome, Collections.emptyList());
        }
    }

    private PostText() {
    }

    /**
     * Injection point, filled in by the patch: the story's {@code message} model, or null when it
     * has none. The patch replaces this body with a call to GraphQLStory's accessor, whose name
     * changes every build. Only a GraphQLStory may be passed.
     */
    public static Object message(Object story) {
        return StoryFlag.NOT_PATCHED;
    }

    /**
     * Injection point, filled in by the patch: the post a share wraps ({@code attached_story}), or
     * null when the story wraps none. Only a GraphQLStory may be passed.
     */
    public static Object attachedStory(Object story) {
        return StoryFlag.NOT_PATCHED;
    }

    /**
     * Injection point, filled in by the patch: an attachment's {@code action_links} list, or null
     * when it has none. Only a GraphQLStoryAttachment may be passed.
     */
    public static Object actionLinks(Object attachment) {
        return StoryFlag.NOT_PATCHED;
    }

    /**
     * The words of a feed unit: its message's text and its attachments' headlines and descriptions,
     * then the same of the post it shares when it shares one. Never throws. A unit that isn't a
     * story, has no text, or has a part this can't read answers why, with no words, and the rule
     * keeps it: a word from the keep list could be in the part that wasn't read. An attachments
     * accessor that was never filled in reads no attachments, and the messages still count; an
     * action links accessor that was never filled in reads no action links.
     */
    static Read read(@Nullable Object feedUnit, StoryFlag.Accessor message, StoryFlag.Accessor attached,
            StoryFlag.Accessor links, StoryFlag.Accessor actionLinks) {
        return read(feedUnit, message, attached, links, actionLinks, false, false);
    }

    /**
     * {@link #read} for the word filter: with every card of a post that has several links, and the
     * lines a card draws from its layout even when it has a title too (#255).
     *
     * <p>When [pictures], it also adds the words each attachment's picture description quotes from
     * the picture (#715): Facebook describes a photo for screen readers, and one with writing
     * in it often reads "May be an image of text that says '...'". Only the quoted words count, so
     * what a photo shows (a dog, two people) never matches. Nothing new is fetched.
     */
    static Read readAll(@Nullable Object feedUnit, StoryFlag.Accessor message, StoryFlag.Accessor attached,
            StoryFlag.Accessor links, StoryFlag.Accessor actionLinks, boolean pictures) {
        return read(feedUnit, message, attached, links, actionLinks, pictures, true);
    }

    private static Read read(@Nullable Object feedUnit, StoryFlag.Accessor message, StoryFlag.Accessor attached,
            StoryFlag.Accessor links, StoryFlag.Accessor actionLinks, boolean pictures, boolean everyCard) {
        if (feedUnit == null) return Read.of(Outcome.NO_UNIT);
        Members found = members();
        report();
        if (!found.complete()) return Read.of(Outcome.NO_READER);
        if (!found.story.isInstance(feedUnit)) return Read.of(Outcome.NOT_A_STORY);

        List<String> texts = new ArrayList<>(4);
        Outcome own = messageText(feedUnit, message, found, texts);
        if (!readable(own)) return Read.of(own);
        Outcome ownLinks = linkText(feedUnit, links, actionLinks, pictures, everyCard, found, texts);
        if (!readable(ownLinks)) return Read.of(ownLinks);

        Object wrapped;
        try {
            wrapped = attached.model(feedUnit);
        } catch (Throwable failure) {
            HookStatus.threw(FamilyNames.POST_WORDS, "attached story accessor", failure);
            return Read.of(Outcome.READ_FAILED);
        }
        if (wrapped == StoryFlag.NOT_PATCHED) {
            HookStatus.missingMember(FamilyNames.POST_WORDS, "method", StoryFlag.STORY_CLASS,
                    "the " + ATTACHED_STORY_FIELD + " accessor");
            return Read.of(Outcome.NO_ACCESSOR);
        }
        if (wrapped != null && found.story.isInstance(wrapped)) {
            Outcome shared = messageText(wrapped, message, found, texts);
            if (!readable(shared)) return Read.of(shared);
            Outcome sharedLinks = linkText(wrapped, links, actionLinks, pictures, everyCard, found, texts);
            if (!readable(sharedLinks)) return Read.of(sharedLinks);
        }

        if (texts.isEmpty()) return Read.of(Outcome.NO_TEXT);
        return new Read(Outcome.TEXT, Collections.unmodifiableList(texts));
    }

    /**
     * Whether a feed unit is a share: {@link #REPOST} for a GraphQLStory whose {@code attached_story}
     * accessor answers another GraphQLStory, with both trees still there. The accessor is typed, so
     * it answers only a model Facebook built as a Story. Anything else is what the read found, for
     * the report, and stays: a post that wraps none is {@link #ORIGINAL}. Neither post's message is
     * read, so a share with a caption and one without read the same. Never throws.
     */
    static String shareKind(@Nullable Object feedUnit, StoryFlag.Accessor attached) {
        if (feedUnit == null) return Outcome.NO_UNIT.reason;
        Class<?> story = members().story;
        report();
        if (story == null) return Outcome.NO_READER.reason;
        if (!story.isInstance(feedUnit)) return Outcome.NOT_A_STORY.reason;
        if (FeedFilter.released(feedUnit)) return RELEASED;

        Object wrapped;
        try {
            wrapped = attached.model(feedUnit);
        } catch (Throwable failure) {
            HookStatus.threw(FamilyNames.POST_WORDS, "attached story accessor", failure);
            return Outcome.READ_FAILED.reason;
        }
        if (wrapped == StoryFlag.NOT_PATCHED) {
            HookStatus.missingMember(FamilyNames.POST_WORDS, "method", StoryFlag.STORY_CLASS,
                    "the " + ATTACHED_STORY_FIELD + " accessor");
            return Outcome.NO_ACCESSOR.reason;
        }
        if (wrapped == null) return ORIGINAL;
        if (!story.isInstance(wrapped)) return SHARED_NOT_A_STORY;
        if (FeedFilter.released(wrapped)) return SHARED_RELEASED;
        return REPOST;
    }

    /**
     * The story a share wraps, or null when [feedUnit] isn't a story or wraps none, the wrapped one
     * isn't a story, either one's native tree is gone, or the stub wasn't filled in. Counts nothing:
     * the rule that asks counts what it reads of the wrapped story itself (#651).
     */
    @Nullable
    static Object wrappedStory(@Nullable Object feedUnit, StoryFlag.Accessor attached) {
        if (feedUnit == null) return null;
        Class<?> story = members().story;
        if (story == null || !story.isInstance(feedUnit) || FeedFilter.released(feedUnit)) return null;
        Object wrapped;
        try {
            wrapped = attached.model(feedUnit);
        } catch (Throwable failure) {
            HookStatus.threw(FamilyNames.POST_WORDS, "attached story accessor", failure);
            return null;
        }
        if (wrapped == null || wrapped == StoryFlag.NOT_PATCHED || !story.isInstance(wrapped)
                || FeedFilter.released(wrapped)) {
            return null;
        }
        return wrapped;
    }

    /** Whether a part read cleanly, with words or with none. */
    private static boolean readable(Outcome outcome) {
        return outcome == Outcome.TEXT || outcome == Outcome.NO_TEXT;
    }

    /**
     * Adds the text of [story]'s message to [texts] and answers {@link Outcome#TEXT}, or answers
     * why there's none to add.
     */
    private static Outcome messageText(Object story, StoryFlag.Accessor accessor, Members found, List<String> texts) {
        Object model;
        try {
            model = accessor.model(story);
        } catch (Throwable failure) {
            HookStatus.threw(FamilyNames.POST_WORDS, "message accessor", failure);
            return Outcome.READ_FAILED;
        }
        if (model == StoryFlag.NOT_PATCHED) {
            HookStatus.missingMember(FamilyNames.POST_WORDS, "method", StoryFlag.STORY_CLASS,
                    "the " + MESSAGE_FIELD + " accessor");
            return Outcome.NO_ACCESSOR;
        }
        if (model == null) return Outcome.NO_TEXT;
        if (!found.treeModel.isInstance(model)) return Outcome.NOT_A_TREE;
        try {
            if (found.typeTag.getInt(model) != TEXT_TYPE_TAG) return Outcome.OTHER_TYPE;
            Object value = found.cachedString.invoke(model, TEXT_KEY);
            if (value != null && !(value instanceof String)) return Outcome.READ_FAILED;
            String text = (String) value;
            if (text == null || text.trim().isEmpty()) return Outcome.NO_TEXT;
            texts.add(text);
            return Outcome.TEXT;
        } catch (InvocationTargetException failure) {
            HookStatus.threw(FamilyNames.POST_WORDS, "text reader", failure.getCause());
            return Outcome.READ_FAILED;
        } catch (ReflectiveOperationException | RuntimeException failure) {
            HookStatus.threw(FamilyNames.POST_WORDS, "text reader", failure);
            return Outcome.READ_FAILED;
        }
    }

    /**
     * Adds the headlines and description of each of [story]'s attachments to [texts], skipping one
     * already there (a share often carries the card of the post it wraps). Answers
     * {@link Outcome#TEXT} or {@link Outcome#NO_TEXT}, or {@link Outcome#READ_FAILED} when a read
     * threw. An accessor the patch never filled in, or a build without the description's members,
     * reads less and still answers cleanly, so the words read before #255 judge the post as they did.
     *
     * <p>When [everyCard], each attachment's layout is read whether or not it has a title, and so is
     * each card under it. The attachment's layout string spells out its cards' layouts too, so a
     * card is asked for its own only when the attachment's tree is gone and couldn't answer.
     */
    private static Outcome linkText(Object story, StoryFlag.Accessor accessor, StoryFlag.Accessor actionLinks,
            boolean pictures, boolean everyCard, Members found, List<String> texts) {
        Object list;
        try {
            list = accessor.model(story);
        } catch (Throwable failure) {
            HookStatus.threw(FamilyNames.POST_WORDS, "link accessor", failure);
            return Outcome.READ_FAILED;
        }
        if (list == StoryFlag.NOT_PATCHED || !(list instanceof Iterable)) return Outcome.NO_TEXT;
        boolean any = false;
        try {
            for (Object attachment : (Iterable<?>) list) {
                if (!found.treeModel.isInstance(attachment)) continue;
                Object title = found.cachedString.invoke(attachment, LINK_TITLE_KEY);
                boolean layout = everyCard || title == null || title.toString().trim().isEmpty();
                any |= cardText(attachment, layout, actionLinks, pictures, found, texts);
                if (!everyCard || found.cachedModelList == null || found.card == null) continue;
                Object cards = found.cachedModelList.invoke(attachment, CARDS_KEY, found.card, CARD_TYPE_TAG);
                if (!(cards instanceof Iterable)) continue;
                boolean cardLayouts = FeedFilter.released(attachment);
                for (Object card : (Iterable<?>) cards) {
                    if (!found.treeModel.isInstance(card)) continue;
                    any |= cardText(card, cardLayouts, actionLinks, pictures, found, texts);
                }
            }
        } catch (InvocationTargetException failure) {
            HookStatus.threw(FamilyNames.POST_WORDS, "link text reader", failure.getCause());
            return Outcome.READ_FAILED;
        } catch (ReflectiveOperationException | RuntimeException failure) {
            HookStatus.threw(FamilyNames.POST_WORDS, "link text reader", failure);
            return Outcome.READ_FAILED;
        }
        return any ? Outcome.TEXT : Outcome.NO_TEXT;
    }

    /**
     * Adds what one card shows to [texts]: its headline from each place one can sit, its layout's
     * lines when [layout], the words in its picture when [pictures], and its description.
     */
    private static boolean cardText(Object card, boolean layout, StoryFlag.Accessor actionLinks, boolean pictures,
            Members found, List<String> texts) throws ReflectiveOperationException {
        boolean any = add(texts, found.cachedString.invoke(card, LINK_TITLE_KEY));
        if (layout) any |= bloksText(texts, found, card);
        Object links = actionLinks.model(card);
        if (links != StoryFlag.NOT_PATCHED && links instanceof Iterable) {
            for (Object link : (Iterable<?>) links) {
                if (found.treeModel.isInstance(link)) {
                    any |= add(texts, found.cachedString.invoke(link, ACTION_LINK_TITLE_KEY));
                }
            }
        }
        if (pictures) any |= pictureText(texts, found, card);
        if (found.cachedModel == null || found.text == null) return any;
        any |= addText(texts, found, found.cachedModel.invoke(card, LINK_TITLE_TEXT_KEY, found.text, TEXT_TYPE_TAG));
        any |= addText(texts, found, found.cachedModel.invoke(card, LINK_DESCRIPTION_KEY, found.text, TEXT_TYPE_TAG));
        return any;
    }

    /**
     * Adds the words [attachment]'s picture description quotes from the picture to [texts] (#715),
     * when the build has the media members and the description quotes any.
     */
    private static boolean pictureText(List<String> texts, Members found, Object attachment)
            throws ReflectiveOperationException {
        if (found.cachedModel == null || found.media == null) return false;
        Object media = found.cachedModel.invoke(attachment, MEDIA_KEY, found.media, MEDIA_TYPE_TAG);
        if (!found.media.isInstance(media)) return false;
        Object description = found.cachedString.invoke(media, PICTURE_DESCRIPTION_KEY);
        return description instanceof String && add(texts, pictureWords((String) description));
    }

    /**
     * The words a picture's description quotes from the picture: what sits between the quote that
     * ends it (a full stop after it allowed) and the first matching quote that opens a word, so an
     * apostrophe inside a word isn't taken for one. Null when it quotes nothing, as a description of
     * what a photo shows ("May be an image of 2 people and a dog") doesn't.
     */
    @Nullable
    static String pictureWords(@Nullable String description) {
        if (description == null) return null;
        String trimmed = description.trim();
        if (trimmed.endsWith(".")) trimmed = trimmed.substring(0, trimmed.length() - 1).trim();
        if (trimmed.length() < 3) return null;
        char closing = trimmed.charAt(trimmed.length() - 1);
        int end = trimmed.length() - 1;
        for (int at = 0; at < end - 1; at++) {
            char opening = trimmed.charAt(at);
            if (!pairs(opening, closing)) continue;
            if (at > 0 && Character.isLetterOrDigit(trimmed.charAt(at - 1))) continue;
            String words = trimmed.substring(at + 1, end).trim();
            return words.isEmpty() ? null : words;
        }
        return null;
    }

    private static boolean pairs(char opening, char closing) {
        for (int index = 0; index < OPENING_QUOTES.length; index++) {
            if (OPENING_QUOTES[index] == opening && CLOSING_QUOTES[index] == closing) return true;
        }
        return false;
    }

    /** Adds the words of [model] to [texts] when it's a TextWithEntities with words that aren't there yet. */
    private static boolean addText(List<String> texts, Members found, @Nullable Object model)
            throws ReflectiveOperationException {
        return found.text.isInstance(model) && add(texts, found.cachedString.invoke(model, TEXT_KEY));
    }

    /**
     * Adds the words of [attachment]'s Bloks layout to [texts], when the build has the debug string
     * reader and the attachment's tree is still there: that reader goes to native code, where a
     * released tree crashes past any try block.
     */
    private static boolean bloksText(List<String> texts, Members found, Object attachment)
            throws ReflectiveOperationException {
        if (found.debugString == null || FeedFilter.released(attachment)) return false;
        Object debug = found.debugString.invoke(attachment);
        if (!(debug instanceof String)) return false;
        boolean any = false;
        for (String text : bloksTexts((String) debug)) any |= add(texts, text);
        return any;
    }

    /**
     * The strings of every Text component in each Bloks layout [debug] holds, in layout order. A
     * layout that doesn't parse adds nothing, so its card reads as it did before. Never throws.
     */
    static List<String> bloksTexts(String debug) {
        List<String> found = new ArrayList<>(4);
        int at = debug.indexOf(BLOKS_TREE_FIELD);
        while (at >= 0) {
            int from = at + BLOKS_TREE_FIELD.length();
            try {
                Object layout = new JSONTokener(debug.substring(from)).nextValue();
                if (layout instanceof String) collect(new JSONTokener((String) layout).nextValue(), null, found, 0);
            } catch (JSONException | RuntimeException unreadable) {
                // Not a layout this reads.
            }
            at = debug.indexOf(BLOKS_TREE_FIELD, from);
        }
        return found;
    }

    private static void collect(@Nullable Object node, @Nullable String type, List<String> found, int depth) {
        if (depth > BLOKS_MAX_DEPTH) return;
        if (node instanceof JSONObject) {
            JSONObject object = (JSONObject) node;
            if (BLOKS_TEXT_COMPONENT.equals(type)) {
                Object text = object.opt(BLOKS_TEXT);
                if (text instanceof String && wordy((String) text)) found.add((String) text);
            }
            Iterator<String> keys = object.keys();
            while (keys.hasNext()) {
                String key = keys.next();
                collect(object.opt(key), key, found, depth + 1);
            }
        } else if (node instanceof JSONArray) {
            JSONArray array = (JSONArray) node;
            for (int i = 0; i < array.length(); i++) collect(array.opt(i), null, found, depth + 1);
        }
    }

    /** Whether [text] has a letter or a digit, so a lone ellipsis isn't counted as words. */
    private static boolean wordy(String text) {
        for (int i = 0; i < text.length(); ) {
            int point = text.codePointAt(i);
            if (Character.isLetterOrDigit(point)) return true;
            i += Character.charCount(point);
        }
        return false;
    }

    /** Adds [value] to [texts] when it's a string with words that isn't there yet. */
    private static boolean add(List<String> texts, @Nullable Object value) {
        if (!(value instanceof String)) return false;
        String text = (String) value;
        if (text.trim().isEmpty() || texts.contains(text)) return false;
        texts.add(text);
        return true;
    }

    /** Which Hook status row the members were last reported into. */
    private static volatile long reportedGeneration = -1;

    /**
     * The members, reported into the patch's Hook status row once per row: again after a
     * diagnostic clear, which empties the row it was written into.
     */
    static void report() {
        long generation = HookStatus.generation();
        if (reportedGeneration == generation) return;
        reportedGeneration = generation;
        members().reportInto(FamilyNames.POST_WORDS);
    }

    /**
     * The kept members the text is read through, looked up once. A member this build doesn't have
     * is null, and the rule then keeps every post while the report names what's missing.
     */
    static final class Members {
        @Nullable final Class<?> story;
        @Nullable final Class<?> treeModel;
        @Nullable final Method cachedString;
        @Nullable final Field typeTag;
        /** Only an attachment's description needs these two, so neither is part of {@link #complete}. */
        @Nullable final Class<?> text;
        @Nullable final Method cachedModel;
        /** Only a Bloks-drawn card needs it, so it isn't part of {@link #complete} either. */
        @Nullable final Method debugString;
        /** Only a picture's description needs it (#715), so it isn't part of {@link #complete} either. */
        @Nullable final Class<?> media;
        /** Only the cards of a post with several links need these two, so neither is part of {@link #complete}. */
        @Nullable final Class<?> card;
        @Nullable final Method cachedModelList;

        Members(@Nullable Class<?> story, @Nullable Class<?> treeModel, @Nullable Method cachedString,
                @Nullable Field typeTag, @Nullable Class<?> text, @Nullable Method cachedModel) {
            this(story, treeModel, cachedString, typeTag, text, cachedModel, null, null, null, null);
        }

        Members(@Nullable Class<?> story, @Nullable Class<?> treeModel, @Nullable Method cachedString,
                @Nullable Field typeTag, @Nullable Class<?> text, @Nullable Method cachedModel,
                @Nullable Method debugString, @Nullable Class<?> media, @Nullable Class<?> card,
                @Nullable Method cachedModelList) {
            this.media = media;
            this.card = card;
            this.cachedModelList = cachedModelList;
            this.story = story;
            this.treeModel = treeModel;
            this.cachedString = cachedString;
            this.typeTag = typeTag;
            this.text = text;
            this.cachedModel = cachedModel;
            this.debugString = debugString;
        }

        boolean complete() {
            return story != null && treeModel != null && cachedString != null && typeTag != null;
        }

        static Members lookUp(ClassLoader loader) {
            Class<?> story = classOrNull(StoryFlag.STORY_CLASS, loader);
            Class<?> treeModel = classOrNull(StoryFlag.TREE_MODEL_CLASS, loader);
            Class<?> tree = classOrNull(StoryFlag.TREE_CLASS, loader);
            Method cachedString = null;
            Method cachedModel = null;
            Field typeTag = null;
            Method debugString = null;
            Method cachedModelList = null;
            try {
                if (treeModel != null) {
                    Method method = treeModel.getMethod("getCachedString", int.class);
                    if (method.getReturnType() == String.class) cachedString = method;
                }
            } catch (NoSuchMethodException | RuntimeException missing) {
                // Named in the report.
            }
            try {
                if (treeModel != null) {
                    Method method = treeModel.getMethod("getCachedModel", int.class, Class.class, int.class);
                    if (treeModel.isAssignableFrom(method.getReturnType())) cachedModel = method;
                }
            } catch (NoSuchMethodException | RuntimeException missing) {
                // Named in the report.
            }
            try {
                if (treeModel != null) {
                    Method method = treeModel.getMethod("getCachedModelList", int.class, Class.class, int.class);
                    if (Iterable.class.isAssignableFrom(method.getReturnType())) cachedModelList = method;
                }
            } catch (NoSuchMethodException | RuntimeException missing) {
                // Named in the report.
            }
            try {
                if (tree != null) {
                    Field field = tree.getField("mTypeTag");
                    if (field.getType() == int.class) typeTag = field;
                }
            } catch (NoSuchFieldException | RuntimeException missing) {
                // Named in the report.
            }
            try {
                if (tree != null) {
                    Method method = tree.getMethod("toExpensiveHumanReadableDebugString");
                    if (method.getReturnType() == String.class) debugString = method;
                }
            } catch (NoSuchMethodException | RuntimeException missing) {
                // Named in the report.
            }
            return new Members(story, treeModel, cachedString, typeTag, classOrNull(TEXT_CLASS, loader), cachedModel,
                    debugString, classOrNull(MEDIA_CLASS, loader), classOrNull(CARD_CLASS, loader), cachedModelList);
        }

        /**
         * What was found and what wasn't, into one family's Hook status row. The description's two
         * members and the cards' two show only when one is missing: the words still work without them.
         */
        void reportInto(String family) {
            if (story != null) HookStatus.bound(family, "GraphQLStory");
            else HookStatus.missingMember(family, "class", "com.facebook.graphql.model", "GraphQLStory");
            if (cachedString != null) HookStatus.bound(family, "BaseModelWithTree#getCachedString");
            else HookStatus.missingMember(family, "method", StoryFlag.TREE_MODEL_CLASS, "getCachedString(int)");
            if (typeTag != null) HookStatus.bound(family, "TreeJNI#mTypeTag");
            else HookStatus.missingMember(family, "field", StoryFlag.TREE_CLASS, "mTypeTag");
            if (text == null) HookStatus.missingMember(family, "class", "com.facebook.graphql.model", "GraphQLTextWithEntities");
            if (cachedModel == null) {
                HookStatus.missingMember(family, "method", StoryFlag.TREE_MODEL_CLASS, "getCachedModel(int, Class, int)");
            }
            if (debugString == null) {
                HookStatus.missingMember(family, "method", StoryFlag.TREE_CLASS, "toExpensiveHumanReadableDebugString()");
            }
            if (card == null) HookStatus.missingMember(family, "class", "com.facebook.graphql.model", "GraphQLStoryAttachment");
            if (cachedModelList == null) {
                HookStatus.missingMember(family, "method", StoryFlag.TREE_MODEL_CLASS, "getCachedModelList(int, Class, int)");
            }
        }

        @Nullable
        private static Class<?> classOrNull(String name, ClassLoader loader) {
            try {
                return Class.forName(name, false, loader);
            } catch (Throwable missing) {
                return null;
            }
        }
    }

    /** Looked up on first use. A test sets it to stand in for a build missing a member. */
    static volatile Members cachedMembers;

    static Members members() {
        Members found = cachedMembers;
        if (found == null) {
            found = Members.lookUp(PostText.class.getClassLoader());
            cachedMembers = found;
        }
        return found;
    }
}
