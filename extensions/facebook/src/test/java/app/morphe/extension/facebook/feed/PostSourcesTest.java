/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.extension.facebook.feed;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

import com.facebook.graphql.model.GraphQLStory;
import com.facebook.graphql.modelutil.BaseModelWithTree;

import org.junit.After;
import org.junit.Rule;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import app.morphe.extension.facebook.settings.Settings;
import app.morphe.extension.shared.SettingsContextRule;
import app.morphe.extension.shared.diagnostics.FeedFilterCounters;
import app.morphe.extension.shared.diagnostics.HookStatus;
import app.morphe.extension.shared.settings.HushfacebookPause;
import app.morphe.extension.shared.settings.PauseForTests;

/** Hide posts from people, Pages and sites: the list, the read of a post, and the rule in the feed guard. */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 30)
public class PostSourcesTest {
    @Rule public final SettingsContextRule settingsContext = new SettingsContextRule();

    private final Map<Object, List<?>> authors = new HashMap<>();
    private final Map<Object, List<?>> links = new HashMap<>();
    private final StoryFlag.Accessor actors = authors::get;
    private final StoryFlag.Accessor attachments = links::get;

    @After
    public void restore() {
        PauseForTests.resume();
        Settings.HIDE_POSTS_FROM_SOURCES.resetToDefault();
        Settings.HIDDEN_SOURCES.resetToDefault();
        Settings.HIDE_PAGE_POSTS.resetToDefault();
        Settings.ONLY_FRIENDS_POSTS.resetToDefault();
        FeedFilterCounters.clear();
        HookStatus.clear();
    }

    private static BaseModelWithTree author(String id, String name) {
        return new BaseModelWithTree(0).with("id", id).with("name", name);
    }

    private static BaseModelWithTree link(String url) {
        return new BaseModelWithTree(0).with("url", url);
    }

    private GraphQLStory story(GraphQLStory shared, List<?> by, List<?> linking) {
        GraphQLStory story = new GraphQLStory(shared);
        authors.put(story, by);
        links.put(story, linking);
        return story;
    }

    private PostSources.Found read(Object unit) {
        return PostSources.read(unit, actors, attachments, story -> ((GraphQLStory) story).A04());
    }

    @Test
    public void eachLineIsAnIdASiteOrAName() {
        assertEquals(PostSources.Kind.ID, PostSources.rule("100044218155390", 1).kind);
        PostSources.Rule site = PostSources.rule("https://www.Example.com/news?x=1", 2);
        assertEquals(PostSources.Kind.SITE, site.kind);
        assertEquals("example.com", site.value);
        PostSources.Rule name = PostSources.rule("  Daily   Bugle ", 3);
        assertEquals(PostSources.Kind.NAME, name.kind);
        assertEquals("daily bugle", name.value);
        assertEquals("a name with a dot stays a name", PostSources.Kind.NAME, PostSources.rule("Dr. Ana Ruiz", 4).kind);
        assertEquals("two digits are a name", PostSources.Kind.NAME, PostSources.rule("42", 5).kind);
        assertNull(PostSources.rule("   ", 6));
        assertNull(PostSources.rule(String.join("", Collections.nCopies(PostSources.MAX_LENGTH + 1, "a")), 7));
    }

    @Test
    public void cleanKeepsOneRulePerLineInOrderAndSaysHowManyItLeftOut() {
        String typed = "example.com\n\n  Daily   Bugle \nEXAMPLE.com\nwww.example.com\n123456\n" + "x".repeat(101);
        assertEquals("example.com\nDaily Bugle\n123456", PostSources.clean(typed));
        assertEquals(3, PostSources.leftOut(typed));
        assertTrue(PostSources.isClean("example.com\nDaily Bugle"));
        assertFalse(PostSources.isClean("example.com\n\nDaily Bugle"));
        assertEquals(3, PostSources.count("example.com\nDaily Bugle\n123456"));
    }

    @Test
    public void theListStopsAtItsRuleCountAndItsRoom() {
        StringBuilder many = new StringBuilder();
        for (int i = 0; i < PostSources.MAX_RULES + 5; i++) many.append("site").append(i).append(".com\n");
        assertEquals(PostSources.MAX_RULES, PostSources.count(PostSources.clean(many.toString())));
        StringBuilder wide = new StringBuilder();
        for (int i = 0; i < PostSources.MAX_RULES; i++) wide.append("名".repeat(PostSources.MAX_LENGTH - 4)).append(i).append('\n');
        String clean = PostSources.clean(wide.toString());
        assertTrue(clean.getBytes(java.nio.charset.StandardCharsets.UTF_8).length <= PostSources.MAX_LIST_BYTES);
        assertTrue(PostSources.count(clean) < PostSources.MAX_RULES);
    }

    @Test
    public void aLinkCountsAsItsSiteEvenThroughFacebooksRedirect() {
        assertEquals("example.com", PostSources.host("https://www.example.com/a/b"));
        assertEquals("news.example.com", PostSources.host("http://news.example.com"));
        assertEquals("example.org", PostSources.host(
                "https://l.facebook.com/l.php?u=https%3A%2F%2Fwww.example.org%2Fstory&h=AT0"));
        assertEquals("l.facebook.com", PostSources.host("https://l.facebook.com/other"));
        assertNull(PostSources.host("not a link"));
        assertNull(PostSources.host(null));
    }

    @Test
    public void anAppLinkCountsAsTheSiteItOpens() {
        // The url 586 gave a friend's link to a YouTube short, its values shortened.
        String appLink = "fbrpc://facebook/nativethirdparty?app_id=350685531728&tap_behavior=app_fallback"
                + "&target_url=https%3A%2F%2Fyoutube.com%2Fshorts%2Fabc%3Fsi%3Dx%26fbclid%3Dy"
                + "&extra_applink_key=al_applink_data&has_app_link=1";
        assertEquals("youtube.com", PostSources.host(appLink));
        GraphQLStory post = story(null, Arrays.asList(author("560", "A Friend")), Arrays.asList(link(appLink)));
        assertEquals(2, PostSources.match(PostSources.rules("Daily Bugle\nyoutube.com"), read(post)));
        assertEquals("instagram.com",
                PostSources.host("fbrpc://facebook/nativethirdparty?target_url=https%3A%2F%2Fwww.instagram.com%2Fp%2Fx"));
    }

    @Test
    public void aRuleMatchesAnAuthorsIdOrNameOrALinksSiteAndItsSubdomains() {
        GraphQLStory post = story(null, Arrays.asList(author("100044218155390", "Daily Bugle")),
                Arrays.asList(link("https://news.example.com/x")));
        PostSources.Found found = read(post);
        assertEquals(PostSources.Outcome.READ, found.outcome);
        assertEquals(1, PostSources.match(PostSources.rules("100044218155390"), found));
        assertEquals(2, PostSources.match(PostSources.rules("other.com\ndaily BUGLE"), found));
        assertEquals(1, PostSources.match(PostSources.rules("example.com"), found));
        assertEquals("a site's name inside another doesn't match",
                0, PostSources.match(PostSources.rules("ample.com\nDaily"), found));
        assertEquals(0, PostSources.match(PostSources.rules("10004421815539"), found));
    }

    @Test
    public void aShareMatchesTheSharedPostsAuthorAndLinks() {
        GraphQLStory original = story(null, Arrays.asList(author("555", "Daily Bugle")),
                Arrays.asList(link("https://example.org/a")));
        GraphQLStory share = story(original, Arrays.asList(author("777", "A Friend")), Collections.emptyList());
        PostSources.Found found = read(share);
        assertEquals(1, PostSources.match(PostSources.rules("Daily Bugle"), found));
        assertEquals(1, PostSources.match(PostSources.rules("example.org"), found));
        assertEquals(1, PostSources.match(PostSources.rules("A Friend"), found));
    }

    @Test
    public void whatCantBeReadKeepsThePost() {
        assertEquals(PostSources.Outcome.NO_UNIT, read(null).outcome);
        assertEquals(PostSources.Outcome.NOT_A_STORY, read(new Object()).outcome);
        GraphQLStory post = new GraphQLStory();
        assertEquals("unpatched stubs", PostSources.Outcome.NO_ACCESSOR,
                PostSources.read(post, PostSources.ACTORS, PostSources.ATTACHMENTS, PostText.ATTACHED).outcome);
        StoryFlag.Accessor throwing = story -> {
            throw new IllegalStateException("renamed");
        };
        assertEquals(PostSources.Outcome.READ_FAILED, PostSources.read(post, throwing, attachments, s -> null).outcome);
        // A story with no authors or links reads cleanly as nothing to match.
        PostSources.Found empty = PostSources.read(post, s -> null, s -> null, s -> null);
        assertEquals(PostSources.Outcome.READ, empty.outcome);
        assertEquals(0, PostSources.match(PostSources.rules("example.com\nDaily Bugle"), empty));
    }

    @Test
    public void aFacebookLinkIsTheIdItCarriesAndOneWithoutIsLeftOut() {
        PostSources.Rule profile = PostSources.rule("https://www.facebook.com/profile.php?id=100044218155390", 1);
        assertEquals(PostSources.Kind.ID, profile.kind);
        assertEquals("100044218155390", profile.value);
        assertEquals("100044218155390",
                PostSources.rule("https://www.facebook.com/profile.php?id=100044218155390&sk=about", 2).value);
        assertEquals("100044218155390", PostSources.rule("facebook.com/people/Daily-Bugle/100044218155390/", 3).value);
        assertEquals("100044218155390", PostSources.rule("https://m.facebook.com/100044218155390", 4).value);
        assertNull("a username can't be matched", PostSources.rule("https://www.facebook.com/DailyBugle", 5));
        assertNull("a post's number isn't its author's",
                PostSources.rule("https://www.facebook.com/DailyBugle/posts/1234567890", 6));
        assertNull("an id with letters after it isn't one",
                PostSources.rule("https://www.facebook.com/profile.php?id=100044218155390x", 7));
        for (String own : new String[] {"facebook.com", "www.facebook.com", "https://web.facebook.com/", "fb.me/x",
                "https://fb.watch/abc", "https://l.facebook.com/l.php?u=x", "scontent.xx.fbcdn.net"}) {
            assertNull(own + " would take nearly every post", PostSources.rule(own, 8));
        }
        assertEquals("a site that only ends in the same letters isn't Facebook's",
                PostSources.Kind.SITE, PostSources.rule("notfacebook.com", 9).kind);
        assertEquals(1, PostSources.leftOut("https://www.facebook.com/DailyBugle\nexample.com"));
        assertEquals("the id and its link are one rule",
                1, PostSources.count("100044218155390\nhttps://www.facebook.com/profile.php?id=100044218155390"));

        GraphQLStory post = story(null, Arrays.asList(author("100044218155390", "Daily Bugle")),
                Arrays.asList(link("https://www.facebook.com/photo/?fbid=1"), link("https://www.facebook.com/DailyBugle")));
        assertEquals(1, PostSources.match(PostSources.rules("https://www.facebook.com/profile.php?id=100044218155390"),
                read(post)));
        assertEquals("a Facebook link never matches as a site", 0,
                PostSources.match(PostSources.rules("https://www.facebook.com/SomeoneElse"), read(post)));
    }

    @Test
    public void aBareLineWithADotIsASiteAndANameAtOnce() {
        PostSources.Rule bare = PostSources.rule("Mr.Beast", 1);
        assertEquals(PostSources.Kind.SITE, bare.kind);
        assertEquals("mr.beast", bare.name);
        assertNull("a link names a site only", PostSources.rule("https://booking.com/deals", 2).name);

        assertEquals(1, PostSources.match(PostSources.rules("Mr.Beast"),
                read(story(null, Arrays.asList(author("556", "Mr.Beast")), Collections.emptyList()))));
        GraphQLStory page = story(null, Arrays.asList(author("557", "Booking.com")),
                Arrays.asList(link("https://example.org/x")));
        assertEquals("the Page's own post with no link", 1, PostSources.match(PostSources.rules("Booking.com"), read(page)));
        assertEquals(0, PostSources.match(PostSources.rules("https://booking.com"), read(page)));
        GraphQLStory linking = story(null, Arrays.asList(author("558", "A Friend")),
                Arrays.asList(link("https://www.booking.com/hotel")));
        assertEquals(1, PostSources.match(PostSources.rules("Booking.com"), read(linking)));
    }

    @Test
    public void theListFitsItsRoomAsASettingsFileWritesIt() {
        StringBuilder typed = new StringBuilder();
        for (int i = 0; i < PostSources.MAX_RULES; i++) {
            StringBuilder line = new StringBuilder("https://s").append(i).append(".example.com");
            while (line.length() < PostSources.MAX_LENGTH) line.append("/x");
            typed.append(line, 0, PostSources.MAX_LENGTH).append('\n');
        }
        String clean = PostSources.clean(typed.toString());
        int bytes = PostWords.encodedBytes(clean);
        assertTrue(bytes + " bytes", bytes <= PostSources.MAX_LIST_BYTES);
        assertTrue("the room ran out before the count did", PostSources.count(clean) < PostSources.MAX_RULES);
        assertTrue(PostSources.isClean(clean));
    }

    @Test
    public void aLinkAStrictParserRefusesStillHasItsSite() {
        assertEquals("example.com", PostSources.host("https://example.com/a b|c{d}"));
        assertEquals("my_site.example.com", PostSources.host("https://my_site.example.com/x"));
        assertEquals("example.com", PostSources.host("https://user@www.example.com:8443/x"));
        assertEquals("example.org", PostSources.host("https://lm.facebook.com/l.php?h=AT0&u=https%3A%2F%2Fexample.org%2Fa#x"));
        assertEquals("a target that can't be decoded leaves the redirect's own host", "l.facebook.com",
                PostSources.host("https://l.facebook.com/l.php?u=https%3A%2F%2Fexample.org%2F%ZZ&h=AT0"));
        assertNull(PostSources.host("example.com/no-scheme"));
        assertNull(PostSources.host("https:///nothing"));
    }

    @Test
    public void aBackslashEndsALinksHostAsABrowserReadsIt() {
        assertEquals("spam.example", PostSources.host("https://spam.example\\@news.example/x"));
        assertEquals("spam.example", PostSources.host("https://spam.example\\path"));
    }

    @Test
    public void aSiteInAnotherScriptMatchesItsLinksEitherWay() {
        PostSources.Rule typed = PostSources.rule("bücher.de", 1);
        assertEquals(PostSources.Kind.SITE, typed.kind);
        assertEquals("xn--bcher-kva.de", typed.value);
        assertEquals("bücher.de", typed.name);
        assertEquals("xn--bcher-kva.de", PostSources.host("https://www.bücher.de/angebote"));
        assertEquals("xn--bcher-kva.de", PostSources.host("https://xn--bcher-kva.de/"));

        GraphQLStory unicode = story(null, Arrays.asList(author("560", "A Friend")),
                Arrays.asList(link("https://bücher.de/x")));
        GraphQLStory punycode = story(null, Arrays.asList(author("561", "A Friend")),
                Arrays.asList(link("https://shop.xn--bcher-kva.de/x")));
        assertEquals(1, PostSources.match(PostSources.rules("bücher.de"), read(unicode)));
        assertEquals(1, PostSources.match(PostSources.rules("bücher.de"), read(punycode)));
        assertEquals(1, PostSources.match(PostSources.rules("https://xn--bcher-kva.de"), read(unicode)));
    }

    @Test
    public void aFacebookLinkWithTrackingStillGivesItsId() {
        String link = "https://www.facebook.com/people/Some-Long-Page-Name/100044218155390/?mibextid=ZbWKwL"
                + "&rdid=AbCdEfGhIjKlMnOp&share_url=https%3A%2F%2Fwww.facebook.com%2Fshare%2F1A2b3C";
        assertTrue(link.length() > PostSources.MAX_LENGTH);
        assertEquals("100044218155390", PostSources.rule(link, 1).value);
        assertEquals(0, PostSources.leftOut(link));

        StringBuilder longSite = new StringBuilder("https://example.com/");
        while (longSite.length() <= PostSources.MAX_LENGTH) longSite.append('x');
        assertNull("only a link to Facebook may run long", PostSources.rule(longSite.toString(), 2));
        StringBuilder tooLong = new StringBuilder("https://www.facebook.com/profile.php?id=100044218155390&x=");
        while (tooLong.length() <= PostSources.MAX_FACEBOOK_LINK_LENGTH) tooLong.append('y');
        assertNull(PostSources.rule(tooLong.toString(), 3));
    }

    @Test
    public void aLinkToASiteAndTheSiteTypedBareAreTwoRules() {
        String typed = "https://booking.com\nBooking.com";
        assertEquals(2, PostSources.count(typed));
        assertEquals(0, PostSources.leftOut(typed));
        GraphQLStory page = story(null, Arrays.asList(author("557", "Booking.com")),
                Arrays.asList(link("https://example.org/x")));
        assertEquals("the bare line still names the Page", 2, PostSources.match(PostSources.rules(typed), read(page)));
        assertEquals("the same bare line twice is one rule", 1, PostSources.count("Booking.com\nbooking.com"));
    }

    @Test
    public void aShareWhoseOriginalCantBeReadStillMatchesItsOwnAuthor() {
        GraphQLStory original = story(null, Arrays.asList(author("555", "Daily Bugle")), Collections.emptyList());
        GraphQLStory share = story(original, Arrays.asList(author("777", "A Friend")), Collections.emptyList());
        StoryFlag.Accessor failsOnTheOriginal = story -> {
            if (story == original) throw new IllegalStateException("renamed");
            return authors.get(story);
        };
        PostSources.Found found = PostSources.read(share, failsOnTheOriginal, attachments,
                story -> ((GraphQLStory) story).A04());
        assertEquals(PostSources.Outcome.READ, found.outcome);
        assertEquals(1, PostSources.match(PostSources.rules("A Friend"), found));
        assertEquals(0, PostSources.match(PostSources.rules("Daily Bugle"), found));
        PostSources.Found noShare = PostSources.read(share, actors, attachments, story -> {
            throw new IllegalStateException("renamed");
        });
        assertEquals(1, PostSources.match(PostSources.rules("A Friend"), noShare));
    }

    @Test
    public void aGroupOnTheListHidesItsPostsAndSharesOfThem() {
        // #550: Home kept showing posts from a group the reporter was in but had unfollowed. A
        // post's author is whoever wrote it, so the group itself goes on the list, by name or id.
        Map<Object, Object> groups = new HashMap<>();
        StoryFlag.Accessor postedIn = groups::get;
        StoryFlag.Accessor wrapped = story -> ((GraphQLStory) story).A04();
        BaseModelWithTree group = typed(GroupPosts.GROUP_TYPE).with("id", "1234567890")
                .with("name", "POCO Phone Users Philippines");
        GraphQLStory post = story(null, Arrays.asList(author("4242", "Anonymous participant")), Collections.emptyList());
        groups.put(post, group);

        PostSources.Found found = PostSources.read(post, actors, attachments, wrapped, postedIn);
        assertEquals(1, PostSources.match(PostSources.rules("poco phone users   PHILIPPINES"), found));
        assertEquals(1, PostSources.match(PostSources.rules("1234567890"), found));
        assertEquals("a link to the group", 1,
                PostSources.match(PostSources.rules("https://www.facebook.com/groups/1234567890/"), found));
        assertEquals("a link to one of its posts", 1,
                PostSources.match(PostSources.rules("https://m.facebook.com/groups/1234567890/posts/555/"), found));
        assertNull("a group's username can't be matched", PostSources.rule("https://www.facebook.com/groups/pocophoneph", 1));
        assertEquals("the author still counts", 1, PostSources.match(PostSources.rules("Anonymous participant"), found));
        assertEquals("a read that looks at no group", 0, PostSources.match(PostSources.rules("1234567890"),
                PostSources.read(post, actors, attachments, wrapped)));

        GraphQLStory share = story(post, Arrays.asList(author("777", "A Friend")), Collections.emptyList());
        assertEquals("a friend's share of the group's post", 1, PostSources.match(PostSources.rules("1234567890"),
                PostSources.read(share, actors, attachments, wrapped, postedIn)));

        GraphQLStory onAPage = story(null, Arrays.asList(author("4243", "A Friend")), Collections.emptyList());
        groups.put(onAPage, typed(PostSources.PAGE).with("id", "1234567890").with("name", "POCO Phone Users Philippines"));
        assertEquals("a post to a profile that isn't a group", 0, PostSources.match(PostSources.rules("1234567890"),
                PostSources.read(onAPage, actors, attachments, wrapped, postedIn)));

        PostSources.Found throwing = PostSources.read(post, actors, attachments, wrapped, story -> {
            throw new IllegalStateException("renamed");
        });
        assertEquals("a group that can't be read leaves the authors", PostSources.Outcome.READ, throwing.outcome);
        assertEquals(1, PostSources.match(PostSources.rules("Anonymous participant"), throwing));
        assertEquals(0, PostSources.match(PostSources.rules("1234567890"), throwing));

        Settings.HIDE_POSTS_FROM_SOURCES.save(true);
        Settings.HIDDEN_SOURCES.save("other.com\nPOCO Phone Users Philippines");
        assertEquals(FeedFilter.SOURCES_REASON + " 2",
                FeedFilter.sourcesReason(post, actors, attachments, wrapped, postedIn));
    }

    @Test
    public void aGroupFeedReadsTheListWithTheGroupOnlyWhenAsked() {
        // #715: in a group's own feed every post is in that group, so the group isn't matched there;
        // on the Groups tab it is.
        Map<Object, Object> groups = new HashMap<>();
        StoryFlag.Accessor postedIn = groups::get;
        StoryFlag.Accessor wrapped = story -> ((GraphQLStory) story).A04();
        BaseModelWithTree group = typed(GroupPosts.GROUP_TYPE).with("id", "1234567890").with("name", "Cooks Corner");
        GraphQLStory byAPage = story(null, Arrays.asList(author("4242", "Daily Bugle")), Collections.emptyList());
        GraphQLStory linking = story(null, Arrays.asList(author("4243", "A Member")),
                Arrays.asList(link("https://news.other.com/story?id=1")));
        GraphQLStory sharing = story(linking, Arrays.asList(author("4244", "Another Member")), Collections.emptyList());
        GraphQLStory plain = story(null, Arrays.asList(author("4245", "A Member")), Collections.emptyList());
        for (GraphQLStory story : Arrays.asList(byAPage, linking, sharing, plain)) groups.put(story, group);
        String stored = "other.com\nDaily Bugle\nCooks Corner";

        assertEquals(FeedFilter.NO_SOURCES,
                PostSources.sourcesKind(byAPage, actors, attachments, wrapped, PostSources.NO_GROUP, ""));
        assertEquals(FeedFilter.SOURCES_REASON + " 2",
                PostSources.sourcesKind(byAPage, actors, attachments, wrapped, PostSources.NO_GROUP, stored));
        assertEquals("a link's site, subdomain too", FeedFilter.SOURCES_REASON + " 1",
                PostSources.sourcesKind(linking, actors, attachments, wrapped, PostSources.NO_GROUP, stored));
        assertEquals("a share of a listed site's link", FeedFilter.SOURCES_REASON + " 1",
                PostSources.sourcesKind(sharing, actors, attachments, wrapped, PostSources.NO_GROUP, stored));
        assertEquals("the group itself doesn't count in its own feed", FeedFilter.NO_SOURCE_MATCH,
                PostSources.sourcesKind(plain, actors, attachments, wrapped, PostSources.NO_GROUP, stored));
        assertEquals("on the Groups tab it does", FeedFilter.SOURCES_REASON + " 3",
                PostSources.sourcesKind(plain, actors, attachments, wrapped, postedIn, stored));
        assertEquals(PostSources.Outcome.NOT_A_STORY.reason,
                PostSources.sourcesKind(new Object(), actors, attachments, wrapped, PostSources.NO_GROUP, stored));
        assertEquals(PostSources.Outcome.NO_UNIT.reason,
                PostSources.sourcesKind(null, actors, attachments, wrapped, PostSources.NO_GROUP, stored));

        assertTrue(PostSources.listed(FeedFilter.SOURCES_REASON + " 3"));
        assertFalse(PostSources.listed(FeedFilter.NO_SOURCE_MATCH));
        assertFalse(PostSources.listed(FeedFilter.NO_SOURCES));
        assertFalse(PostSources.listed(null));
    }

    /** A Page author whose follow status reads [follow]. */
    private static BaseModelWithTree page(String follow) {
        return typed(PostSources.PAGE).with(PostSources.FOLLOW_FIELD, follow);
    }

    private GraphQLStory memberShares(GraphQLStory shared) {
        return story(shared, Arrays.asList(person("CAN_REQUEST")), Collections.emptyList());
    }

    @Test
    public void aGroupShareOfAPageYouDontFollowIsTheOnlyOneTaken() {
        // #715: a member shares a Page's post into the group; the shared post's own authors say
        // whether you follow that Page.
        StoryFlag.Accessor wrapped = story -> ((GraphQLStory) story).A04();
        List<?> none = Collections.emptyList();
        GraphQLStory unfollowed = story(null, Arrays.asList(page("CAN_SUBSCRIBE")), none);
        GraphQLStory typedAsAPerson = story(null, Arrays.asList(person("CANNOT_REQUEST", "NEUTER", "CAN_SUBSCRIBE")), none);
        GraphQLStory followed = story(null, Arrays.asList(page("IS_SUBSCRIBED")), none);
        GraphQLStory oneFollowed = story(null, Arrays.asList(page("CAN_SUBSCRIBE"), page("IS_SUBSCRIBED")), none);
        GraphQLStory unread = story(null, Arrays.asList(typed(PostSources.PAGE)), none);
        GraphQLStory aPersons = story(null, Arrays.asList(person("CAN_REQUEST")), none);
        GraphQLStory released = story(null, Arrays.asList(page("CAN_SUBSCRIBE")), none);
        released.released();
        GraphQLStory nobody = story(null, none, none);

        assertEquals(PostSources.UNFOLLOWED_PAGE_SHARE, PostSources.pageShareKind(memberShares(unfollowed), actors, wrapped));
        assertEquals("a Page Facebook types as a person", PostSources.UNFOLLOWED_PAGE_SHARE,
                PostSources.pageShareKind(memberShares(typedAsAPerson), actors, wrapped));
        assertEquals(PostSources.FOLLOWED_PAGE_SHARE, PostSources.pageShareKind(memberShares(followed), actors, wrapped));
        assertEquals(PostSources.FOLLOWED_PAGE_SHARE, PostSources.pageShareKind(memberShares(oneFollowed), actors, wrapped));
        assertEquals(PostSources.FOLLOW_UNKNOWN, PostSources.pageShareKind(memberShares(unread), actors, wrapped));
        assertEquals(PostSources.NOT_A_PAGE_SHARE, PostSources.pageShareKind(memberShares(aPersons), actors, wrapped));
        assertEquals("a released share isn't asked", PostSources.NOT_A_SHARE,
                PostSources.pageShareKind(memberShares(released), actors, wrapped));
        assertEquals(PostSources.NO_AUTHORS, PostSources.pageShareKind(memberShares(nobody), actors, wrapped));
        assertEquals("the Page's own post isn't a share", PostSources.NOT_A_SHARE,
                PostSources.pageShareKind(unfollowed, actors, wrapped));
        assertEquals(PostSources.Outcome.NOT_A_STORY.reason, PostSources.pageShareKind(new Object(), actors, wrapped));
        assertEquals(PostSources.Outcome.NO_UNIT.reason, PostSources.pageShareKind(null, actors, wrapped));
        assertEquals(PostSources.Outcome.NO_ACCESSOR.reason,
                PostSources.pageShareKind(memberShares(unfollowed), PostSources.ACTORS, wrapped));
        assertEquals(PostSources.Outcome.NO_ACCESSOR.reason,
                PostSources.pageShareKind(memberShares(unfollowed), actors, PostText.ATTACHED));
        assertEquals(PostSources.Outcome.READ_FAILED.reason, PostSources.pageShareKind(memberShares(unfollowed),
                actors, story -> {
                    throw new IllegalStateException("renamed");
                }));

        assertTrue(PostSources.unfollowedPageShare(PostSources.UNFOLLOWED_PAGE_SHARE));
        assertFalse(PostSources.unfollowedPageShare(PostSources.FOLLOW_UNKNOWN));
        assertFalse(PostSources.unfollowedPageShare(null));
    }

    @Test
    public void aBuildWithoutTheGroupStubsStillReadsTheAuthors() {
        GraphQLStory post = story(null, Arrays.asList(author("4242", "Daily Bugle")), Collections.emptyList());
        assertSame(StoryFlag.NOT_PATCHED, PostSources.postedIn(post));
        PostSources.Found found = PostSources.read(post, actors, attachments, s -> null, PostSources.GROUP);
        assertEquals(PostSources.Outcome.READ, found.outcome);
        assertEquals(1, PostSources.match(PostSources.rules("daily bugle"), found));
    }

    @Test
    public void theFeedReadsAListOnceUntilItChanges() {
        List<PostSources.Rule> first = PostSources.cachedRules("example.com\nDaily Bugle");
        assertEquals(2, first.size());
        assertSame(first, PostSources.cachedRules("example.com\nDaily Bugle"));
        assertEquals(1, PostSources.cachedRules("other.com").size());
        assertTrue(PostSources.cachedRules(null).isEmpty());
    }

    @Test
    public void theFeedGuardHidesAMatchOnlyWithTheSwitchOnAndAListAndNoPause() {
        GraphQLStory post = story(null, Arrays.asList(author("555", "Daily Bugle")), Collections.emptyList());
        assertFalse("the switch starts off", Settings.HIDE_POSTS_FROM_SOURCES.get());
        assertNull(FeedFilter.sourcesReason(post, actors, attachments, s -> null));

        Settings.HIDE_POSTS_FROM_SOURCES.save(true);
        assertNull("an empty list hides nothing", FeedFilter.sourcesReason(post, actors, attachments, s -> null));
        Settings.HIDDEN_SOURCES.save("other.com\nDaily Bugle");
        assertEquals(FeedFilter.SOURCES_REASON + " 2", FeedFilter.sourcesReason(post, actors, attachments, s -> null));

        PauseForTests.pause(HushfacebookPause.Reason.SWITCH);
        assertNull(FeedFilter.sourcesReason(post, actors, attachments, s -> null));
    }

    /** An author that answers [type] from {@code getTypeName()}, as a Page or a person does. */
    private static BaseModelWithTree typed(String type) {
        return new BaseModelWithTree(type) {
        };
    }

    @Test
    public void aPostIsAPagesOnlyWhenEveryOneOfItsOwnAuthorsIsAPage() {
        GraphQLStory page = story(null, Arrays.asList(typed("Page")), Collections.emptyList());
        GraphQLStory twoPages = story(null, Arrays.asList(typed("Page"), typed("Page")), Collections.emptyList());
        GraphQLStory withAFriend = story(null, Arrays.asList(typed("Page"), typed("User")), Collections.emptyList());
        GraphQLStory friend = story(null, Arrays.asList(typed("User")), Collections.emptyList());
        GraphQLStory friendSharesAPage = story(page, Arrays.asList(typed("User")), Collections.emptyList());
        GraphQLStory unread = story(null, Arrays.asList(typed("Page"), typed(null)), Collections.emptyList());
        GraphQLStory released = story(null, Arrays.asList(typed("Page").released()), Collections.emptyList());
        GraphQLStory nobody = story(null, Collections.emptyList(), Collections.emptyList());

        assertEquals(PostSources.PAGE, PostSources.authorKind(page, actors));
        assertEquals(PostSources.PAGE, PostSources.authorKind(twoPages, actors));
        assertEquals("User", PostSources.authorKind(withAFriend, actors));
        assertEquals("User", PostSources.authorKind(friend, actors));
        assertEquals("a share is its sharer's", "User", PostSources.authorKind(friendSharesAPage, actors));
        assertEquals(PostSources.UNKNOWN_AUTHOR, PostSources.authorKind(unread, actors));
        assertEquals("a released author isn't asked", PostSources.UNKNOWN_AUTHOR, PostSources.authorKind(released, actors));
        assertEquals(PostSources.NO_AUTHORS, PostSources.authorKind(nobody, actors));
        assertEquals(PostSources.Outcome.NOT_A_STORY.reason, PostSources.authorKind(new Object(), actors));
        assertEquals(PostSources.Outcome.NO_UNIT.reason, PostSources.authorKind(null, actors));
        assertEquals(PostSources.Outcome.NO_ACCESSOR.reason, PostSources.authorKind(page, PostSources.ACTORS));
        assertEquals(PostSources.Outcome.READ_FAILED.reason, PostSources.authorKind(page, story -> {
            throw new IllegalStateException("renamed");
        }));
    }

    @Test
    public void hidePostsFromPagesTakesAPagesPostAndCountsEveryKind() {
        GraphQLStory page = story(null, Arrays.asList(typed("Page")), Collections.emptyList());
        GraphQLStory friend = story(null, Arrays.asList(typed("User")), Collections.emptyList());
        GraphQLStory share = story(page, Arrays.asList(typed("User")), Collections.emptyList());

        assertEquals(PostSources.PAGE, FeedFilter.pagesReason(page, actors, null));
        assertNull(FeedFilter.pagesReason(friend, actors, null));
        assertNull("a friend's share of a Page's post stays", FeedFilter.pagesReason(share, actors, null));
        assertEquals(FeedFilter.PAGES_ROUTE + ": 3 lists, 3 items, 1 removed. Last reason: Page. "
                + "Removed: Page 1. Kinds: User 2, Page 1", line(FeedFilter.PAGES_ROUTE));
    }

    enum Category { ORGANIC }

    /** The news feed guard with Hide posts by words in or left out, reading no text. */
    private static boolean guard(Object unit, boolean wordsPatched) {
        return FeedFilter.hideEdge(Category.ORGANIC, unit, true, true, story -> null, false, GenAiLabel.PATCHED, false,
                ShowcaseType.PATCHED, wordsPatched, story -> null, story -> null);
    }

    @Test
    public void theFeedGuardAsksAboutPagesOnlyWithTheSwitchOnAndNoPause() {
        GraphQLStory page = story(null, Arrays.asList(typed("Page")), Collections.emptyList());
        assertFalse("the switch starts off", Settings.HIDE_PAGE_POSTS.defaultValue);
        assertFalse(guard(page, true));
        assertNull("nothing read with the switch off", line(FeedFilter.PAGES_ROUTE));

        Settings.HIDE_PAGE_POSTS.save(true);
        assertFalse(guard(page, false));
        assertNull("nothing read without Hide posts by words", line(FeedFilter.PAGES_ROUTE));

        PauseForTests.pause(HushfacebookPause.Reason.SWITCH);
        assertFalse(guard(page, true));
        assertNull("nothing read while paused", line(FeedFilter.PAGES_ROUTE));

        PauseForTests.resume();
        assertFalse("a build whose authors stub isn't filled keeps the post", guard(page, true));
        assertEquals(FeedFilter.PAGES_ROUTE + ": 1 lists, 1 items, 0 removed. Kinds: "
                + PostSources.Outcome.NO_ACCESSOR.reason + " 1", line(FeedFilter.PAGES_ROUTE));
    }

    /** A person author whose friendship status reads [status], as the feed's tree holds it. */
    private static BaseModelWithTree person(String status) {
        return typed(PostSources.PERSON).with(PostSources.FRIENDSHIP_FIELD, status);
    }

    @Test
    public void aPostIsAFriendsWhenOneOfItsOwnAuthorsIsAFriend() {
        GraphQLStory friendsPost = story(null, Arrays.asList(person("ARE_FRIENDS")), Collections.emptyList());
        GraphQLStory strangersPost = story(null, Arrays.asList(person("CAN_REQUEST")), Collections.emptyList());
        GraphQLStory asked = story(null, Arrays.asList(person("OUTGOING_REQUEST")), Collections.emptyList());
        GraphQLStory asking = story(null, Arrays.asList(person("INCOMING_REQUEST")), Collections.emptyList());
        GraphQLStory page = story(null, Arrays.asList(typed("Page")), Collections.emptyList());
        GraphQLStory pageWithAFriend = story(null, Arrays.asList(typed("Page"), person("ARE_FRIENDS")),
                Collections.emptyList());
        GraphQLStory own = story(null, Arrays.asList(person("CANNOT_REQUEST")), Collections.emptyList());
        GraphQLStory noStatus = story(null, Arrays.asList(typed(PostSources.PERSON)), Collections.emptyList());
        GraphQLStory friendSharesAStranger = story(strangersPost, Arrays.asList(person("ARE_FRIENDS")),
                Collections.emptyList());
        GraphQLStory strangerSharesAFriend = story(friendsPost, Arrays.asList(person("CAN_REQUEST")),
                Collections.emptyList());
        GraphQLStory unread = story(null, Arrays.asList(typed(null)), Collections.emptyList());
        GraphQLStory released = story(null, Arrays.asList(person("CAN_REQUEST").released()), Collections.emptyList());
        GraphQLStory nobody = story(null, Collections.emptyList(), Collections.emptyList());

        assertEquals(PostSources.FRIEND + "ARE_FRIENDS", PostSources.friendKind(friendsPost, actors));
        assertEquals(PostSources.NOT_A_FRIEND + "CAN_REQUEST", PostSources.friendKind(strangersPost, actors));
        assertEquals(PostSources.NOT_A_FRIEND + "OUTGOING_REQUEST", PostSources.friendKind(asked, actors));
        assertEquals(PostSources.NOT_A_FRIEND + "INCOMING_REQUEST", PostSources.friendKind(asking, actors));
        assertEquals(PostSources.NOT_A_FRIEND + "Page", PostSources.friendKind(page, actors));
        assertEquals(PostSources.FRIEND + "ARE_FRIENDS", PostSources.friendKind(pageWithAFriend, actors));
        assertEquals("your own posts stay", PostSources.FRIEND + "CANNOT_REQUEST", PostSources.friendKind(own, actors));
        assertEquals("a status that reads nothing keeps the post",
                PostSources.FRIEND + PostSources.NO_FRIENDSHIP, PostSources.friendKind(noStatus, actors));
        assertEquals("a share is its sharer's", PostSources.FRIEND + "ARE_FRIENDS",
                PostSources.friendKind(friendSharesAStranger, actors));
        assertEquals(PostSources.NOT_A_FRIEND + "CAN_REQUEST", PostSources.friendKind(strangerSharesAFriend, actors));
        assertEquals(PostSources.UNKNOWN_AUTHOR, PostSources.friendKind(unread, actors));
        assertEquals("a released author isn't asked", PostSources.UNKNOWN_AUTHOR, PostSources.friendKind(released, actors));
        assertEquals(PostSources.NO_AUTHORS, PostSources.friendKind(nobody, actors));
        assertEquals(PostSources.Outcome.NOT_A_STORY.reason, PostSources.friendKind(new Object(), actors));
        assertEquals(PostSources.Outcome.NO_UNIT.reason, PostSources.friendKind(null, actors));
        assertEquals(PostSources.Outcome.NO_ACCESSOR.reason, PostSources.friendKind(page, PostSources.ACTORS));
        assertEquals(PostSources.Outcome.READ_FAILED.reason, PostSources.friendKind(page, story -> {
            throw new IllegalStateException("renamed");
        }));

        assertTrue(PostSources.notAFriend(PostSources.friendKind(page, actors)));
        assertFalse(PostSources.notAFriend(PostSources.friendKind(friendsPost, actors)));
        assertFalse("an author it can't read keeps the post", PostSources.notAFriend(PostSources.UNKNOWN_AUTHOR));
        assertFalse(PostSources.notAFriend(PostSources.Outcome.NO_ACCESSOR.reason));
        assertFalse(PostSources.notAFriend(null));
    }

    /** A person author with [status], [gender] and follow status [follow], as 586's Home trees hold them. */
    private static BaseModelWithTree person(String status, String gender, String follow) {
        return person(status).with(PostSources.GENDER_FIELD, gender).with(PostSources.FOLLOW_FIELD, follow);
    }

    @Test
    public void aPageThatFacebookTypesAsAPersonIsAPageForBothSwitches() {
        // What sponsored and followed Page posts read on the S22 with 586 (#262).
        GraphQLStory ad = story(null, Arrays.asList(person("CANNOT_REQUEST", "NEUTER", "CAN_SUBSCRIBE")),
                Collections.emptyList());
        GraphQLStory followed = story(null, Arrays.asList(person("CANNOT_REQUEST", "UNKNOWN", "IS_SUBSCRIBED")),
                Collections.emptyList());
        GraphQLStory withAFriend = story(null, Arrays.asList(person("CANNOT_REQUEST", "NEUTER", "CAN_SUBSCRIBE"),
                person("ARE_FRIENDS", "FEMALE", "IS_SUBSCRIBED")), Collections.emptyList());
        GraphQLStory own = story(null, Arrays.asList(person("CANNOT_REQUEST", "FEMALE", "CANNOT_SUBSCRIBE")),
                Collections.emptyList());
        GraphQLStory noRequests = story(null, Arrays.asList(person("CANNOT_REQUEST", "MALE", "CAN_SUBSCRIBE")),
                Collections.emptyList());
        GraphQLStory neutralStranger = story(null, Arrays.asList(person("CAN_REQUEST", "NEUTER", "CAN_SUBSCRIBE")),
                Collections.emptyList());
        GraphQLStory neutralFriend = story(null, Arrays.asList(person("ARE_FRIENDS", "NEUTER", "IS_SUBSCRIBED")),
                Collections.emptyList());
        GraphQLStory unfollowable = story(null, Arrays.asList(person("CANNOT_REQUEST", "NEUTER", "CANNOT_SUBSCRIBE")),
                Collections.emptyList());
        GraphQLStory noFollowStatus = story(null, Arrays.asList(person("CANNOT_REQUEST").with(PostSources.GENDER_FIELD,
                "NEUTER")), Collections.emptyList());
        GraphQLStory released = story(null, Arrays.asList(person("CANNOT_REQUEST", "NEUTER", "CAN_SUBSCRIBE").released()),
                Collections.emptyList());

        assertEquals(PostSources.PAGE, PostSources.authorKind(ad, actors));
        assertEquals(PostSources.PAGE, PostSources.authorKind(followed, actors));
        assertEquals(PostSources.NOT_A_FRIEND + "Page", PostSources.friendKind(ad, actors));
        assertEquals(PostSources.NOT_A_FRIEND + "Page", PostSources.friendKind(followed, actors));
        assertEquals(PostSources.PAGE, FeedFilter.pagesReason(ad, actors, null));
        assertEquals(PostSources.NOT_A_FRIEND + "Page", FeedFilter.friendsReason(ad, actors));

        assertEquals("User", PostSources.authorKind(withAFriend, actors));
        assertEquals(PostSources.FRIEND + "ARE_FRIENDS", PostSources.friendKind(withAFriend, actors));
        assertEquals("your own posts stay", PostSources.FRIEND + "CANNOT_REQUEST", PostSources.friendKind(own, actors));
        assertEquals("User", PostSources.authorKind(own, actors));
        assertEquals("a person who takes no requests stays a person", "User", PostSources.authorKind(noRequests, actors));
        assertEquals(PostSources.FRIEND + "CANNOT_REQUEST", PostSources.friendKind(noRequests, actors));
        assertEquals("User", PostSources.authorKind(neutralStranger, actors));
        assertEquals(PostSources.NOT_A_FRIEND + "CAN_REQUEST", PostSources.friendKind(neutralStranger, actors));
        assertEquals("User", PostSources.authorKind(neutralFriend, actors));
        assertEquals(PostSources.FRIEND + "ARE_FRIENDS", PostSources.friendKind(neutralFriend, actors));
        assertEquals("an author you can't follow isn't a Page", "User", PostSources.authorKind(unfollowable, actors));
        assertEquals("a follow status that reads nothing keeps the post", "User",
                PostSources.authorKind(noFollowStatus, actors));
        assertEquals("a released author isn't asked", PostSources.UNKNOWN_AUTHOR, PostSources.authorKind(released, actors));
    }

    /** A group's join state, as the group rule reads it. */
    private enum JoinState { MEMBER }

    @Test
    public void aPagesPostInAGroupStaysUnderHidePostsFromPages() {
        // Six group posts on the S22 with 586 had authors that read as Pages (#262).
        GraphQLStory inAGroup = story(null, Arrays.asList(person("CANNOT_REQUEST", "NEUTER", "CAN_SUBSCRIBE")),
                Collections.emptyList());
        GraphQLStory onItsOwn = story(null, Arrays.asList(person("CANNOT_REQUEST", "NEUTER", "CAN_SUBSCRIBE")),
                Collections.emptyList());
        GraphQLStory typedPageInAGroup = story(null, Arrays.asList(typed("Page")), Collections.emptyList());
        BaseModelWithTree group = FeedGuardForTests.group();
        GroupPosts.Readers groups = new GroupPosts.Readers(
                story -> story == inAGroup || story == typedPageInAGroup ? group : null, story -> null,
                target -> target == group ? JoinState.MEMBER : null, story -> null, GroupPosts.SHAPE_PATCHED);

        assertNull(FeedFilter.pagesReason(inAGroup, actors, groups));
        assertNull(FeedFilter.pagesReason(typedPageInAGroup, actors, groups));
        assertEquals(PostSources.PAGE, FeedFilter.pagesReason(onItsOwn, actors, groups));
        assertEquals("a build without the group rule goes by the authors alone", PostSources.PAGE,
                FeedFilter.pagesReason(inAGroup, actors, null));
        assertEquals(FeedFilter.PAGES_ROUTE + ": 4 lists, 4 items, 2 removed. Last reason: Page. "
                + "Removed: Page 2. Kinds: Page 2, Page in a group 2", line(FeedFilter.PAGES_ROUTE));
    }

    /** Facebook's gender enum, as GraphQLActor reads it through getCachedEnum. */
    private enum Gender { UNSET_OR_UNRECOGNIZED_ENUM_VALUE, FEMALE, MALE, NEUTER, UNKNOWN }

    @Test
    public void readingAPagesPersonFieldsLeavesFacebooksOwnReadsOfThemWorking() {
        BaseModelWithTree page = person("CANNOT_REQUEST", "NEUTER", "CAN_SUBSCRIBE");
        assertEquals(PostSources.PAGE, PostSources.authorKind(story(null, Arrays.asList(page), Collections.emptyList()),
                actors));
        assertEquals("Facebook's own enum read after ours", Gender.NEUTER,
                page.getCachedEnum(PostSources.GENDER_KEY, Gender.class, Gender.UNSET_OR_UNRECOGNIZED_ENUM_VALUE));
    }

    /** Facebook's friendship status enum, as GraphQLActor reads it through getCachedEnum. */
    private enum FriendshipStatus { UNSET_OR_UNRECOGNIZED_ENUM_VALUE, ARE_FRIENDS, CAN_REQUEST }

    @Test
    public void readingAFriendshipLeavesFacebooksOwnReadOfItWorking() {
        BaseModelWithTree stranger = person("CAN_REQUEST");
        GraphQLStory strangersPost = story(null, Arrays.asList(stranger), Collections.emptyList());
        assertEquals(PostSources.NOT_A_FRIEND + "CAN_REQUEST", PostSources.friendKind(strangersPost, actors));
        assertEquals("Facebook's own enum read after ours (#406 crash)", FriendshipStatus.CAN_REQUEST,
                stranger.getCachedEnum(PostSources.FRIENDSHIP_KEY, FriendshipStatus.class,
                        FriendshipStatus.UNSET_OR_UNRECOGNIZED_ENUM_VALUE));

        BaseModelWithTree friend = person("ARE_FRIENDS");
        assertEquals(FriendshipStatus.ARE_FRIENDS, friend.getCachedEnum(PostSources.FRIENDSHIP_KEY,
                FriendshipStatus.class, FriendshipStatus.UNSET_OR_UNRECOGNIZED_ENUM_VALUE));
        assertEquals("ours after Facebook's still reads the status", PostSources.FRIEND + "ARE_FRIENDS",
                PostSources.friendKind(story(null, Arrays.asList(friend), Collections.emptyList()), actors));
    }

    @Test
    public void onlyFriendsPostsTakesEveryPostThatIsntAFriendsAndCountsEveryKind() {
        GraphQLStory friendsPost = story(null, Arrays.asList(person("ARE_FRIENDS")), Collections.emptyList());
        GraphQLStory page = story(null, Arrays.asList(typed("Page")), Collections.emptyList());
        GraphQLStory strangersPost = story(null, Arrays.asList(person("CAN_REQUEST")), Collections.emptyList());

        assertNull(FeedFilter.friendsReason(friendsPost, actors));
        assertEquals(PostSources.NOT_A_FRIEND + "Page", FeedFilter.friendsReason(page, actors));
        assertEquals(PostSources.NOT_A_FRIEND + "CAN_REQUEST", FeedFilter.friendsReason(strangersPost, actors));
        assertEquals(FeedFilter.FRIENDS_ROUTE + ": 3 lists, 3 items, 2 removed. Last reason: not a friend: CAN_REQUEST. "
                + "Removed: not a friend: CAN_REQUEST 1, not a friend: Page 1. "
                + "Kinds: friend: ARE_FRIENDS 1, not a friend: CAN_REQUEST 1, not a friend: Page 1",
                line(FeedFilter.FRIENDS_ROUTE));
    }

    @Test
    public void onlyFriendsPostsTurnsOnTheSwitchesThatTakeTheRestWithoutSavingThem() {
        assertFalse("off until picked", Settings.ONLY_FRIENDS_POSTS.defaultValue);
        List<app.morphe.extension.shared.settings.BooleanSetting> implied = Arrays.asList(
                Settings.HIDE_SPONSORED_POSTS, Settings.HIDE_SUGGESTED_POSTS, Settings.HIDE_PEOPLE_YOU_MAY_KNOW,
                Settings.HIDE_SUGGESTED_GROUPS, Settings.HIDE_GROUP_POSTS, Settings.HIDE_PAGE_POSTS,
                Settings.HIDE_FEED_REELS);
        for (app.morphe.extension.shared.settings.BooleanSetting setting : implied) {
            setting.save(false);
            assertFalse(setting.key, FeedFilter.withFriendsOnly(setting));
        }
        Settings.ONLY_FRIENDS_POSTS.save(true);
        for (app.morphe.extension.shared.settings.BooleanSetting setting : implied) {
            assertTrue(setting.key, FeedFilter.withFriendsOnly(setting));
            assertFalse("nothing saved: " + setting.key, setting.get());
            setting.resetToDefault();
        }
    }

    @Test
    public void theFeedGuardAsksAboutFriendsOnlyWithTheSwitchOnAndNoPause() {
        GraphQLStory page = story(null, Arrays.asList(typed("Page")), Collections.emptyList());
        assertFalse(guard(page, true));
        assertNull("nothing read with the switch off", line(FeedFilter.FRIENDS_ROUTE));

        Settings.ONLY_FRIENDS_POSTS.save(true);
        assertFalse(guard(page, false));
        assertNull("nothing read without Hide posts by words", line(FeedFilter.FRIENDS_ROUTE));

        PauseForTests.pause(HushfacebookPause.Reason.SWITCH);
        assertFalse(guard(page, true));
        assertNull("nothing read while paused", line(FeedFilter.FRIENDS_ROUTE));

        PauseForTests.resume();
        assertFalse("a build whose authors stub isn't filled keeps the post", guard(page, true));
        assertEquals(FeedFilter.FRIENDS_ROUTE + ": 1 lists, 1 items, 0 removed. Kinds: "
                + PostSources.Outcome.NO_ACCESSOR.reason + " 1", line(FeedFilter.FRIENDS_ROUTE));
        assertEquals("Pages are asked about too, with their own switch off",
                FeedFilter.PAGES_ROUTE + ": 1 lists, 1 items, 0 removed. Kinds: "
                + PostSources.Outcome.NO_ACCESSOR.reason + " 1", line(FeedFilter.PAGES_ROUTE));
    }

    /** The line a route wrote, or null when nothing counted on it. */
    private static String line(String route) {
        for (String reported : FeedFilterCounters.report()) {
            if (reported.startsWith(route + ": ")) return reported;
        }
        return null;
    }
}
