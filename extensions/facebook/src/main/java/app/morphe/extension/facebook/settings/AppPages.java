/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 *
 * Built on SysAdminDoc/hushfeed (GPL-3.0).
 */
package app.morphe.extension.facebook.settings;

import static app.morphe.extension.facebook.settings.HushfacebookPreferenceFragment.category;
import static app.morphe.extension.facebook.settings.HushfacebookPreferenceFragment.info;
import static app.morphe.extension.facebook.settings.HushfacebookPreferenceFragment.quietHourRow;
import static app.morphe.extension.facebook.settings.HushfacebookPreferenceFragment.lockAfterRow;
import static app.morphe.extension.facebook.settings.HushfacebookPreferenceFragment.toggle;

import android.app.AlertDialog;
import android.content.DialogInterface;
import android.content.Context;
import android.os.Build;
import android.preference.Preference;
import android.preference.PreferenceCategory;
import android.preference.PreferenceScreen;
import android.preference.SwitchPreference;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;

import app.morphe.extension.facebook.ads.MarketplaceSellers;
import app.morphe.extension.facebook.chats.MessengerHandoff;
import app.morphe.extension.facebook.chats.ShareToChats;
import app.morphe.extension.facebook.menu.MenuTiles;
import app.morphe.extension.facebook.misc.AppLock;
import app.morphe.extension.facebook.misc.ShareSheetItems;
import app.morphe.extension.facebook.notifications.MarkAllRead;
import app.morphe.extension.facebook.notifications.NotificationSound;
import app.morphe.extension.shared.L10n;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.settings.BooleanSetting;

/**
 * The category pages for the rest of Facebook: Chats, Menu, Search, Marketplace, Notifications
 * and Links. Each method adds its section to the page
 * {@link HushfacebookPreferenceFragment#initialize} builds, and leaves it out when the build has none of
 * its patches, but for the sections every build has.
 */
@SuppressWarnings("deprecation")
final class AppPages {
    private AppPages() {
    }

    /**
     * Whether this build carries Leave calls and chats to Messenger's hooks. A test that names the
     * families in its build counts them in with the Messenger icon.
     */
    static boolean handoffInBuild() {
        Set<PatchFamily> forced = PatchFamily.inBuildForTests;
        return forced != null ? forced.contains(PatchFamily.MESSENGER_ICON) : MessengerHandoff.inBuild();
    }

    /** Whether this build carries Open chats in Messenger's hook, counted in the same way for tests. */
    static boolean chatsInBuild() {
        Set<PatchFamily> forced = PatchFamily.inBuildForTests;
        return forced != null ? forced.contains(PatchFamily.MESSENGER_ICON) : MessengerHandoff.chatsInBuild();
    }

    /** Chats: the Get Messenger card, the chat list clean-up, the Messenger icon and leaving calls to Messenger. */
    static void chats(HushfacebookPreferenceFragment page, PreferenceScreen screen, Context context,
            Set<PatchFamily> build) {
        if (build.contains(PatchFamily.MESSENGER_CARD) || build.contains(PatchFamily.CHAT_LIST)
                || build.contains(PatchFamily.MESSENGER_ICON) || build.contains(PatchFamily.ORIGINAL_CHAT_MEDIA)
                || build.contains(PatchFamily.SHARE_TO_CHATS) || build.contains(PatchFamily.CHAT_BACKGROUND)) {
            PreferenceCategory chats = category(screen, L10n.t("Chats and Messenger"));
            if (build.contains(PatchFamily.MESSENGER_CARD)) {
                chats.addPreference(toggle(context, Settings.HIDE_GET_MESSENGER_CARD,
                        L10n.t("Hides the card at the top of Chats that asks you to get Messenger, once Messenger is installed. "
                                + "Without Messenger, the card stays.")));
            }
            if (build.contains(PatchFamily.CHAT_LIST)) {
                chats.addPreference(toggle(context, Settings.HIDE_CHAT_NOTES_TRAY,
                        L10n.t("Removes the row above your chats that shows friends' notes and who's active. Your own note tile may "
                                + "go too. Your chats stay.")));
                chats.addPreference(toggle(context, Settings.HIDE_CHAT_PROMOTIONS,
                        L10n.t("Hides the banners at the top of Chats, like the one asking you to turn on notifications.")));
                chats.addPreference(toggle(context, Settings.HIDE_CHAT_META_AI_BUTTON,
                        L10n.t("Removes the Meta AI button beside the search box in Chats, at the top of the list and on the "
                                + "search screen. The Muse button and chat go too. The search box stays, and so do your chats "
                                + "with Meta AI.")));
            }
            if (build.contains(PatchFamily.MESSENGER_ICON)) {
                chats.addPreference(toggle(context, Settings.OPEN_MESSENGER_APP,
                        L10n.t("Tapping the Messenger icon at the top of Facebook opens the Messenger app instead of Chats. Without "
                                + "Messenger, Chats opens as before.")));
            }
            // A build whose handoff anchors weren't all found keeps the icon without this switch.
            if (build.contains(PatchFamily.MESSENGER_ICON) && handoffInBuild()) {
                // The restart refreshes Facebook's MQTT call capability; the local drops also read it live.
                chats.addPreference(toggle(context, Settings.LEAVE_CALLS_AND_CHATS_TO_MESSENGER,
                        L10n.t("Facebook leaves calls and chat notifications to Messenger while Messenger is installed and "
                                + "enabled. Restart Facebook after changing this switch, or after installing, removing, enabling "
                                + "or disabling Messenger, so call routing updates. If you're signed out of Messenger, you'll "
                                + "miss calls and messages.")));
            }
            // A build without Facebook's chats gate keeps the icon without this switch (#392).
            if (build.contains(PatchFamily.MESSENGER_ICON) && chatsInBuild()) {
                chats.addPreference(toggle(context, Settings.OPEN_CHATS_IN_MESSENGER,
                        L10n.t("Opens chats in the Messenger app instead of inside Facebook, the Message button on a profile "
                                + "included, while Messenger is installed and enabled. Without Messenger, chats stay in "
                                + "Facebook. Restart Facebook after changing it.")));
            }
            if (build.contains(PatchFamily.ORIGINAL_CHAT_MEDIA)) {
                chats.addPreference(toggle(context, Settings.ORIGINAL_CHAT_MEDIA,
                        L10n.t("Sends photos and videos in Facebook chats at full quality. Photos lose location and camera details. "
                                + "Big files and videos with a location tag are still shrunk.")));
            }
            if (build.contains(PatchFamily.SHARE_TO_CHATS)) {
                // The share menu lists the share target only while it's turned on, so the switch
                // turns it on or off right away.
                SwitchPreference share = toggle(context, Settings.SHARE_TO_CHATS,
                        L10n.t("Adds Facebook chats to Android's share menu. A photo or video you share there is saved to "
                                + "your gallery and text is copied, then your chats open so you can pick one and send it."));
                share.setOnPreferenceChangeListener((preference, value) -> {
                    Settings.SHARE_TO_CHATS.save((Boolean) value);
                    ShareToChats.changed(context);
                    return true;
                });
                chats.addPreference(share);
            }
            if (build.contains(PatchFamily.CHAT_BACKGROUND)) {
                // Two color code rows, no switch: every chat's color, then the last chat's own (#573).
                chats.addPreference(page.chatColorRow(context, false));
                chats.addPreference(page.chatColorRow(context, true));
            }
        }
    }

    /** Menu: the sections of Facebook's Menu that sell something. */
    static void menu(HushfacebookPreferenceFragment page, PreferenceScreen screen, Context context,
            Set<PatchFamily> build) {
        PreferenceCategory menu = category(screen, L10n.t("Menu"));
        SwitchPreference saved = toggle(context, Settings.SAVED_SHORTCUT, build.contains(PatchFamily.MENU_SETTINGS_ROW)
                ? L10n.t("Adds Saved to the menu you get by holding Facebook's icon, if there's room, and a Saved row in "
                        + "Settings and privacy. Existing shortcuts stay.")
                : L10n.t("Adds Saved to the menu you get by holding Facebook's icon, if there's room. Existing shortcuts stay."));
        saved.setOnPreferenceChangeListener((preference, value) -> {
            Settings.SAVED_SHORTCUT.save((Boolean) value);
            SavedShortcut.changed(context);
            return true;
        });
        menu.addPreference(saved);
        SwitchPreference watched = toggle(context, Settings.WATCH_HISTORY_SHORTCUT,
                build.contains(PatchFamily.MENU_SETTINGS_ROW)
                ? L10n.t("Adds Watch history, the videos and reels you've watched, to the menu you get by holding "
                        + "Facebook's icon, if there's room, and a Watch history row in Settings and privacy. Existing "
                        + "shortcuts stay.")
                : L10n.t("Adds Watch history, the videos and reels you've watched, to the menu you get by holding "
                        + "Facebook's icon, if there's room. Existing shortcuts stay."));
        watched.setOnPreferenceChangeListener((preference, value) -> {
            Settings.WATCH_HISTORY_SHORTCUT.save((Boolean) value);
            WatchHistoryShortcut.changed(context);
            return true;
        });
        menu.addPreference(watched);
        SwitchPreference likes = toggle(context, Settings.LIKES_SHORTCUT, build.contains(PatchFamily.MENU_SETTINGS_ROW)
                ? L10n.t("Adds Likes and reactions, the posts and comments you've liked or reacted to, to the menu you "
                        + "get by holding Facebook's icon, if there's room, and a Likes and reactions row in Settings "
                        + "and privacy. Existing shortcuts stay.")
                : L10n.t("Adds Likes and reactions, the posts and comments you've liked or reacted to, to the menu you "
                        + "get by holding Facebook's icon, if there's room. Existing shortcuts stay."));
        likes.setOnPreferenceChangeListener((preference, value) -> {
            Settings.LIKES_SHORTCUT.save((Boolean) value);
            LikesShortcut.changed(context);
            return true;
        });
        menu.addPreference(likes);
        SwitchPreference stories = toggle(context, Settings.STORIES_SHORTCUT, build.contains(PatchFamily.MENU_SETTINGS_ROW)
                ? L10n.t("Adds Stories, a page with nothing but stories, to the menu you get by holding Facebook's icon, "
                        + "if there's room, and a Stories row in Settings and privacy. Existing shortcuts stay.")
                : L10n.t("Adds Stories, a page with nothing but stories, to the menu you get by holding Facebook's icon, "
                        + "if there's room. Existing shortcuts stay."));
        stories.setOnPreferenceChangeListener((preference, value) -> {
            Settings.STORIES_SHORTCUT.save((Boolean) value);
            StoriesShortcut.changed(context);
            return true;
        });
        menu.addPreference(stories);
        // Beside the other Menu rows, though Resume long videos owns it, so a pause takes it too (#529).
        // The Menu asks for its rows each time it builds them, so no restart is needed.
        if (build.contains(PatchFamily.MENU_SETTINGS_ROW) && build.contains(PatchFamily.RESUME_LONG_VIDEOS)) {
            menu.addPreference(toggle(context, Settings.RECENTLY_WATCHED_MENU_ROW,
                    L10n.t("Adds a Recently watched row at the end of Settings and privacy in Facebook's Menu. It opens "
                            + "the list that Remember what you watch keeps.")));
        }
        // The settings entry's own, so every build has it, and a pause leaves it as it is (#146).
        // Three ways into the settings, each with a switch. The last one still on stays on and greyed out.
        boolean rowInBuild = build.contains(PatchFamily.MENU_SETTINGS_ROW);
        WaysIn ways = new WaysIn(rowInBuild);
        page.refreshWaysIn = ways::refresh;
        SwitchPreference settingsShortcut = toggle(context, Settings.SETTINGS_SHORTCUT,
                L10n.t("Puts Hushfacebook settings in the menu you get by holding Facebook's icon. Off, it leaves "
                        + "that menu."));
        settingsShortcut.setOnPreferenceChangeListener((preference, value) -> {
            Settings.SETTINGS_SHORTCUT.save((Boolean) value);
            SettingsEntry.shortcutSwitchChanged(context);
            ways.refresh();
            return true;
        });
        menu.addPreference(settingsShortcut);
        ways.add(Settings.SETTINGS_SHORTCUT, settingsShortcut);
        SwitchPreference logoPress = toggle(context, Settings.SETTINGS_LOGO_PRESS,
                L10n.t("A long press on the Facebook logo at the top of the home feed, or on the title at the top "
                        + "of another tab, opens these settings. Off, the long press goes back to Facebook."));
        logoPress.setOnPreferenceChangeListener((preference, value) -> {
            Settings.SETTINGS_LOGO_PRESS.save((Boolean) value);
            ways.refresh();
            return true;
        });
        menu.addPreference(logoPress);
        ways.add(Settings.SETTINGS_LOGO_PRESS, logoPress);
        if (rowInBuild) {
            // The Menu asks for its rows each time it builds them, so no restart is needed.
            SwitchPreference menuRow = toggle(context, Settings.SETTINGS_MENU_ROW,
                    L10n.t("Adds a Hushfacebook settings row at the end of Settings and privacy in Facebook's Menu. "
                            + "Off, the row leaves the Menu."));
            menuRow.setOnPreferenceChangeListener((preference, value) -> {
                Settings.SETTINGS_MENU_ROW.save((Boolean) value);
                ways.refresh();
                return true;
            });
            menu.addPreference(menuRow);
            ways.add(Settings.SETTINGS_MENU_ROW, menuRow);
        }
        ways.refresh();
        if (build.contains(PatchFamily.MENU_PROMOTIONS)) {
            menu.addPreference(toggle(context, Settings.HIDE_MENU_UPGRADES,
                    L10n.t("The Upgrades section and its offers leave Facebook's Menu. Settings, Help and support "
                            + "and the rest of the Menu stay.")));
            menu.addPreference(toggle(context, Settings.HIDE_MENU_ALSO_FROM_META,
                    L10n.t("The Also from Meta section leaves Facebook's Menu, with its links to Meta's other apps "
                            + "and its ads for Meta's devices. Your own shortcuts stay.")));
            menu.addPreference(toggle(context, Settings.HIDE_MENU_HELP,
                    L10n.t("The Help and support section leaves Facebook's Menu, header and all. Settings and privacy "
                            + "stays.")));
            menu.addPreference(toggle(context, Settings.HIDE_MENU_SHORTCUTS,
                    L10n.t("The Your shortcuts row leaves Facebook's Menu, with the groups and Pages Facebook keeps "
                            + "putting back in it. The Menu tiles under it stay.")));
            menu.addPreference(toggle(context, Settings.HIDE_MENU_CREATE_PAGE,
                    L10n.t("The Create Facebook Page row leaves the top of Facebook's Menu. Your profile above it "
                            + "stays.")));
            menu.addPreference(toggle(context, Settings.KEEP_MENU_SETTINGS_EXPANDED,
                    L10n.t("Settings and privacy in Facebook's Menu stays open, so its rows show without a tap.")));
            menu.addPreference(toggle(context, Settings.HIDE_MENU_MUSE,
                    L10n.t("The Muse card, Meta's ad for its AI agent app, leaves the top of Facebook's Menu.")));
            menu.addPreference(toggle(context, Settings.HIDE_MENU_META_AI,
                    L10n.t("The Meta AI shortcut leaves the Menu's list with Feeds, Marketplace, Reels and Groups, "
                            + "and the next shortcut moves up into its place.")));
            menu.addPreference(menuTilesRow(page, context));
            // The Menu asks for its count and order each time it builds its tiles, so no restart is needed.
            menu.addPreference(toggle(context, Settings.OPEN_MENU_SEE_MORE,
                    L10n.t("Facebook's Menu shows every tile, as if you'd tapped See more, and the See more row "
                            + "goes away.")));
            menu.addPreference(HushfacebookPreferenceFragment.menuTilesShownRow(context));
            menu.addPreference(MenuTileOrderRow.row(page, context));
        }
        if (build.contains(PatchFamily.GAME_ADS)) {
            menu.addPreference(toggle(context, Settings.BLOCK_GAME_ADS,
                    L10n.t("Games you play in Facebook show no ads. A game that asks for one is told there's none, so rewarded "
                            + "ads give no reward.")));
            menu.addPreference(toggle(context, Settings.ANSWER_REWARDED_GAME_ADS,
                    L10n.t("With Block Instant Games ads on, a game's rewarded ad counts as watched. No ad plays and the game "
                            + "still gives its reward.")));
        }
        if (build.contains(PatchFamily.META_UPSELLS)) {
            PreferenceCategory upsells = category(screen, L10n.t("Meta's other products"));
            upsells.addPreference(toggle(context, Settings.HIDE_EDITS_UPSELLS,
                    L10n.t("Hides the Edits button in the Reels composer and the Edits pill under videos. You can still make "
                            + "reels in Facebook.")));
            upsells.addPreference(toggle(context, Settings.HIDE_THREADS_CROSS_POSTING,
                    L10n.t("Facebook stops asking whether to share your post to Threads too. Posting to Facebook works as "
                            + "before.")));
            upsells.addPreference(toggle(context, Settings.HIDE_THREADS_SHARE_BUTTON,
                    L10n.t("Removes the Threads button when you share something. All other ways to share stay, in the same "
                            + "order.")));
            upsells.addPreference(toggle(context, Settings.HIDE_MUSE_SHARE_BUTTON,
                    L10n.t("Removes Muse, Meta's AI agent app, when you share something. All other ways to share stay, in "
                            + "the same order.")));
            upsells.addPreference(toggle(context, Settings.HIDE_META_VERIFIED_UPSELLS,
                    L10n.t("No Meta Verified offer after you post, and no Meta Verified label under the names on "
                            + "posts. Posting works as usual.")));
            upsells.addPreference(toggle(context, Settings.HIDE_AVATAR_UPSELLS,
                    L10n.t("Hides avatar sticker promotions in comments and elsewhere, and the prompt to make an avatar. "
                            + "Stickers still send.")));
            upsells.addPreference(toggle(context, Settings.HIDE_META_AI_IMAGINE,
                    L10n.t("Hides the Imagine me button on posts and the Imagine option when you write a post or create a "
                            + "story. Everything else works as before.")));
            upsells.addPreference(toggle(context, Settings.HIDE_META_AI_POST_BUTTONS,
                    L10n.t("Hides the other Meta AI buttons Facebook puts under posts. The post's next button shows instead, if "
                            + "it has one.")));
            upsells.addPreference(toggle(context, Settings.HIDE_FORUM_OFFER,
                    L10n.t("Closes Facebook's offer to install the Forum app when you go into a group, the way its close "
                            + "button would, and hides the Forum cards in the Groups tab and at the top of a group. "
                            + "Groups work as before.")));
            upsells.addPreference(toggle(context, Settings.HIDE_STORY_SUBSCRIPTION_OFFERS,
                    L10n.t("Holding a story opens Facebook's usual menu, without the Facebook Plus offer to unlock story "
                            + "previews. Stories work as before.")));
        }
    }

    /** Search. */
    static void search(HushfacebookPreferenceFragment page, PreferenceScreen screen, Context context,
            Set<PatchFamily> build) {
        if (build.contains(PatchFamily.META_AI_SEARCH) || build.contains(PatchFamily.SPONSORED_SEARCH)
                || build.contains(PatchFamily.SUGGESTED_POSTS) || build.contains(PatchFamily.SEARCH_HISTORY)
                || build.contains(PatchFamily.SEARCH_DATE_RANGE) || build.contains(PatchFamily.SEARCH_POSTS_TAB)
                || build.contains(PatchFamily.SEARCH_SAVED_BUTTON)
                || build.contains(PatchFamily.SEARCH_INSIDE_PROFILES)
                || build.contains(PatchFamily.GROUP_SEARCH_ORDER)) {
            PreferenceCategory search = category(screen, L10n.t("Search"));
            if (build.contains(PatchFamily.META_AI_SEARCH)) {
                search.addPreference(toggle(context, Settings.HIDE_META_AI_IN_SEARCH,
                        L10n.t("Search no longer shows Meta AI answers or Ask Meta AI prompts, or sends your search to Meta AI. "
                                + "Results for people, groups, pages and posts stay.")));
            }
            if (build.contains(PatchFamily.SPONSORED_SEARCH)) {
                search.addPreference(toggle(context, Settings.HIDE_SPONSORED_SEARCH_RESULTS,
                        L10n.t("Hides ads between your search results. The results you searched for stay.")));
            }
            if (build.contains(PatchFamily.SUGGESTED_POSTS)) {
                search.addPreference(toggle(context, Settings.HIDE_SEARCH_FOR_YOU,
                        L10n.t("Hides the For you searches Facebook suggests when you open search. Your recent searches "
                                + "and the suggestions as you type stay.")));
                search.addPreference(toggle(context, Settings.HIDE_SEARCH_PEOPLE_YOU_MAY_KNOW,
                        L10n.t("Hides the People you may know row Facebook shows when you open search. Your recent "
                                + "searches and the suggestions as you type stay.")));
                search.addPreference(toggle(context, Settings.HIDE_SEARCH_REELS,
                        L10n.t("Hides the reels Facebook suggests when you open search. Your recent searches, the "
                                + "suggestions as you type and reels in your search results stay.")));
            }
            if (build.contains(PatchFamily.SEARCH_HISTORY)) {
                search.addPreference(toggle(context, Settings.DONT_SAVE_SEARCH_HISTORY,
                        L10n.t("What you search for, and the pages and profiles you open from a search, aren't added to "
                                + "your Facebook search history. Searches already there stay until you delete them.")));
                search.addPreference(toggle(context, Settings.DONT_SAVE_PROFILE_VISITS,
                        L10n.t("Profiles and pages you open, like one you open to watch someone's story, aren't added to "
                                + "your Facebook search history. What you search for is still saved.")));
            }
            if (build.contains(PatchFamily.SEARCH_DATE_RANGE)) {
                search.addPreference(toggle(context, Settings.SEARCH_DATE_RANGE,
                        L10n.t("The Date posted filter in post search asks for a from and to date, in place of a list of "
                                + "years.")));
            }
            if (build.contains(PatchFamily.SEARCH_POSTS_TAB)) {
                search.addPreference(toggle(context, Settings.SEARCH_POSTS_TAB,
                        L10n.t("Puts Posts back in the row over search results, after Reels, so you can see only posts "
                                + "for what you searched.")));
                search.addPreference(toggle(context, Settings.SEARCH_VIDEOS_TAB,
                        L10n.t("Puts Videos in the row over search results, next to Posts, so you can see only videos "
                                + "for what you searched.")));
                search.addPreference(toggle(context, Settings.HIDE_META_AI_SEARCH_TAB,
                        L10n.t("Takes Meta AI out of the row over search results.")));
            }
            if (build.contains(PatchFamily.SEARCH_SAVED_BUTTON)) {
                search.addPreference(toggle(context, Settings.SEARCH_SAVED_BUTTON,
                        L10n.t("Puts a Saved button at the end of the search bar, so your saved posts and videos are one "
                                + "tap away. Restart Facebook to see the change.")));
            }
            if (build.contains(PatchFamily.SEARCH_INSIDE_PROFILES)) {
                search.addPreference(toggle(context, Settings.SEARCH_INSIDE_PROFILES,
                        L10n.t("The search button at the top of a profile or Page searches only that profile or "
                                + "Page, so you can find its older posts without scrolling.")));
            }
            if (build.contains(PatchFamily.GROUP_SEARCH_ORDER)) {
                search.addPreference(toggle(context, Settings.SORT_GROUP_SEARCH,
                        L10n.t("Search results put the groups with the most members first. Groups that load as you "
                                + "scroll go in order among the ones you haven't reached yet, and the ones you've already "
                                + "seen stay where they are. A group that shows no member count keeps its place.")));
            }
        }
    }

    /** Marketplace. The Free stuff shortcut is the settings entry's own, so every build has the section. */
    static void marketplace(HushfacebookPreferenceFragment page, PreferenceScreen screen, Context context,
            Set<PatchFamily> build) {
        PreferenceCategory marketplace = category(screen, L10n.t("Marketplace"));
        if (build.contains(PatchFamily.SPONSORED_MARKETPLACE)) {
            marketplace.addPreference(toggle(context, Settings.HIDE_SPONSORED_MARKETPLACE_LISTINGS,
                    L10n.t("Hides ads and boosted listings in Marketplace's feed and search results. Regular listings stay.")));
            marketplace.addPreference(toggle(context, Settings.MARKETPLACE_ADVANCED_SEARCH,
                    L10n.t("Lets you type rules into Marketplace search. Put a word in quotes, like \"word\", to keep "
                            + "only titles with it, put a minus in front, like -word, to hide titles with it, and add "
                            + "in:place to keep listings in that place.")));
            marketplace.addPreference(toggle(context, Settings.MARKETPLACE_FILTERS_BUTTON,
                    L10n.t("Adds an Adv. Filters button under Marketplace's Filters on search results. It opens lists of "
                            + "words to keep, words to hide and places, and writes the rules into the search for you."))
                    .needs(Settings.MARKETPLACE_ADVANCED_SEARCH));
            // Read as each search goes out, so a change shows on the next search (#805).
            marketplace.addPreference(toggle(context, Settings.REMEMBER_MARKETPLACE_FILTERS,
                    L10n.t("The price, sort order, condition, date listed and availability you pick in Marketplace's "
                            + "Filters stay on for your next search. Reset all there clears them.")));
            marketplace.addPreference(toggle(context, Settings.MARKETPLACE_LISTING_DATE,
                    L10n.t("A listing's page says how long ago it was listed and the date, under its price and next to its place. "
                            + "Facebook only shows it for new listings.")));
            // Read as each answer of the home feed starts, so a change shows the next time it loads (#643).
            marketplace.addPreference(toggle(context, Settings.HIDE_MARKETPLACE_FEED,
                    L10n.t("Marketplace opens without the feed of listings it picks for you, so you go straight to "
                            + "searching. Search results still show.")));
            // Read as each answer of the feed or a search starts, so a change shows the next time one loads (D#31).
            marketplace.addPreference(toggle(context, Settings.HIDE_SHIPPED_MARKETPLACE_LISTINGS,
                    L10n.t("Hides listings you can only have shipped, the ones with \"Ships for\" under the price, from "
                            + "Marketplace's feed and search results. A listing you can also pick up stays.")));
            // Read as each answer of the feed or a search starts, so a change shows the next time one loads (#699).
            marketplace.addPreference(toggle(context, Settings.HIDE_EBAY_MARKETPLACE_LISTINGS,
                    L10n.t("Hides the listings Facebook brings in from eBay from Marketplace's feed and search results. "
                            + "Listings people post on Facebook stay.")));
            // Read as each answer of the feed or a search starts, like the ones above.
            marketplace.addPreference(toggle(context, Settings.HIDE_MADE_UP_MARKETPLACE_PRICES,
                    L10n.t("Hides listings priced at numbers sellers put in when they won't say the price, like $1, $123, "
                            + "$1,234 or $1,111, from Marketplace's feed and search results. Free listings stay.")));
            marketplace.addPreference(toggle(context, Settings.HIDE_FREE_MARKETPLACE_LISTINGS,
                    L10n.t("Hides listings marked Free from Marketplace's feed and search results. They still show when you "
                            + "open Free stuff, search for something free or set the top price to zero.")));
            // The words are the feed's own lists, edited on the News feed page, so the switch shows
            // only in a build that has them.
            if (build.contains(PatchFamily.POST_WORDS)) {
                marketplace.addPreference(toggle(context, Settings.MARKETPLACE_WORDS,
                        L10n.t("Hides listings whose title has a word from your Words to hide list in News feed. Words that "
                                + "keep a post keep a listing too.")));
            }
            marketplace.addPreference(marketplaceSellersRow(page, context));
        }
        if (build.contains(PatchFamily.SELLER_VIEW_PROFILE)) {
            // Read as a seller's page opens, so a change shows on the next one.
            marketplace.addPreference(toggle(context, Settings.SHOW_SELLER_VIEW_PROFILE,
                    L10n.t("Adds a View profile button to every seller's Marketplace page, opening their Facebook profile. "
                            + "Facebook only shows it to some accounts.")));
        }
        if (build.contains(PatchFamily.LISTING_GAP)) {
            // Read each time a listing asks for its safe area, so a change shows on the next listing.
            marketplace.addPreference(toggle(context, Settings.REMOVE_LISTING_GAP,
                    L10n.t("Takes out the empty band some phones show above a listing's top row, like Pixels on "
                            + "Android 17.")));
        }
        SwitchPreference free = toggle(context, Settings.FREE_STUFF_SHORTCUT, build.contains(PatchFamily.MENU_SETTINGS_ROW)
                ? L10n.t("Adds Free stuff, Marketplace's free listings, to the menu you get by holding "
                        + "Facebook's icon, if there's room, and a Free stuff row in Settings and privacy. Existing "
                        + "shortcuts stay.")
                : L10n.t("Adds Free stuff, Marketplace's free listings, to the menu you get by holding "
                        + "Facebook's icon, if there's room. Existing shortcuts stay."));
        free.setOnPreferenceChangeListener((preference, value) -> {
            Settings.FREE_STUFF_SHORTCUT.save((Boolean) value);
            FreeStuffShortcut.changed(context);
            return true;
        });
        marketplace.addPreference(free);
    }

    /** The row that puts Facebook's chime in the phone's notification sounds. */
    static final String SAVE_NOTIFICATION_SOUND = "action_save_notification_sound";

    /**
     * Notifications: the kinds of notification that can be blocked, what always comes through, and
     * Facebook's chime for a category Android set to None. The section is in every build, since the
     * chime needs no patch.
     */
    static void notifications(HushfacebookPreferenceFragment page, PreferenceScreen screen, Context context,
            Set<PatchFamily> build) {
        PreferenceCategory notifications = category(screen, L10n.t("Notifications"));
        if (build.contains(PatchFamily.PROMO_NOTIFICATIONS)) {
            notifications.addPreference(markAllReadRow(context));
            notifications.addPreference(toggle(context, Settings.BLOCK_TRENDING_VIDEO_NOTIFICATIONS,
                    L10n.t("Trending videos and the reels Facebook picked for you stop showing up in your "
                            + "notifications.")));
            notifications.addPreference(toggle(context, Settings.BLOCK_MEMORY_NOTIFICATIONS,
                    L10n.t("Facebook's \"On this day\" memories stop showing up in your notifications.")));
            notifications.addPreference(toggle(context, Settings.BLOCK_BIRTHDAY_NOTIFICATIONS,
                    L10n.t("No more reminders that it's a friend's birthday.")));
            notifications.addPreference(toggle(context, Settings.BLOCK_HIGHLIGHT_NOTIFICATIONS,
                    L10n.t("Digests of what's going on in groups, Pages and creators you follow stop. Comments, "
                            + "replies and mentions still come through.")));
            notifications.addPreference(toggle(context, Settings.BLOCK_PEOPLE_YOU_MAY_KNOW_NOTIFICATIONS,
                    L10n.t("Friend suggestions stop showing up in your notifications. Friend requests still come "
                            + "through.")));
            notifications.addPreference(toggle(context, Settings.BLOCK_NEARBY_NOTIFICATIONS,
                    L10n.t("Alerts about places near you and about the weather stop.")));
            notifications.addPreference(toggle(context, Settings.BLOCK_ACCOUNT_SETUP_NOTIFICATIONS,
                    L10n.t("Reminders to finish setting up a Facebook account stop. Login and security alerts "
                            + "still come through.")));
            notifications.addPreference(toggle(context, Settings.BLOCK_GROUP_ACTIVITY_NOTIFICATIONS,
                    L10n.t("Notifications about new activity in your groups stop. Comments, replies and mentions in "
                            + "groups still come through.")));
            notifications.addPreference(toggle(context, Settings.BLOCK_EVENT_NOTIFICATIONS,
                    L10n.t("Invites to events stop showing up in your notifications.")));
            notifications.addPreference(toggle(context, Settings.BLOCK_LIVE_VIDEO_NOTIFICATIONS,
                    L10n.t("Notifications that someone is live stop, including the ones you asked Facebook for.")));
            notifications.addPreference(toggle(context, Settings.BLOCK_REACTION_NOTIFICATIONS,
                    L10n.t("Likes and reactions to your posts and comments stop showing up in your notifications. "
                            + "Comments still come through.")));
            notifications.addPreference(toggle(context, Settings.NOTIFICATION_QUIET_HOURS,
                    L10n.t("The switches above block their kinds only between the two times below. The rest of the "
                            + "day those kinds come through.")));
            notifications.addPreference(quietHourRow(context, true));
            notifications.addPreference(quietHourRow(context, false));
            notifications.addPreference(info(context, L10n.t("What always comes through"),
                    L10n.t("Messages, friend requests, comments, mentions, calls, login alerts and any kind not listed above "
                            + "always arrive. Android's notification settings for Facebook can block more.")));
        }
        notifications.addPreference(notificationSoundRow(context));
    }

    /** The row that marks every notification read. */
    static final String MARK_ALL_READ = "action_mark_all_notifications_read";

    /**
     * A tap marks every notification read through the action the Notifications tab's three-dot menu
     * runs, which some accounts never get (Discussion #338), and a toast says how it went. It
     * comes with Block promotional notifications, whose patch fills that action in.
     */
    static Preference markAllReadRow(Context context) {
        SettingsRows.Row row = new SettingsRows.Row(context);
        row.setKey(MARK_ALL_READ);
        row.setPersistent(false);
        row.actsAtOnce = true;
        row.setTitle(L10n.t("Mark all notifications as read"));
        row.setSummary(L10n.t("Clears every unread dot in the Notifications tab at once, like Mark all as read in the "
                + "three-dot menu there, which some accounts don't have."));
        row.setOnPreferenceClickListener(p -> {
            Utils.showToastLong(markAllReadMessage(MarkAllRead.run(p.getContext())));
            return true;
        });
        return row;
    }

    static String markAllReadMessage(MarkAllRead.Outcome outcome) {
        switch (outcome) {
            case DONE:
                return L10n.t("All your notifications are marked as read.");
            case NO_SESSION:
                return L10n.t("Nothing marked. Visit Notifications and try again.");
            case NOT_IN_BUILD:
                return L10n.t("This build can't mark notifications as read.");
            default:
                return L10n.t("Couldn't mark them as read. Try again in a moment.");
        }
    }

    /**
     * A tap copies Facebook's chime into the phone's notification sounds, off the main thread, and
     * a toast says how it went. Android's picker then lists it for a category that came up as
     * None, which no app can set back (#83).
     */
    static Preference notificationSoundRow(Context context) {
        SettingsRows.Row row = new SettingsRows.Row(context);
        row.setKey(SAVE_NOTIFICATION_SOUND);
        row.setPersistent(false);
        row.actsAtOnce = true;
        row.setTitle(L10n.t("Save Facebook's notification sound"));
        row.setSummary(L10n.t("Adds Facebook's chime to your phone's notification sounds, for categories set to None. Then pick it "
                + "in Android's notification settings for Facebook, under Sound."));
        Context app = context.getApplicationContext();
        row.setOnPreferenceClickListener(p -> {
            boolean accepted = Utils.runOnBackgroundThread(() ->
                    Utils.showToastLong(notificationSoundMessage(NotificationSound.save(app))));
            if (!accepted) Utils.showToastLong(notificationSoundMessage(NotificationSound.Outcome.FAILED));
            return true;
        });
        return row;
    }

    static String notificationSoundMessage(NotificationSound.Result result) {
        return notificationSoundMessage(result.outcome);
    }

    /**
     * What the row's toast says for each way a save can go. The file's name stays out: it ran the
     * toast past two lines, and Android's sound picker shows the sound by its title anyway.
     */
    static String notificationSoundMessage(NotificationSound.Outcome outcome) {
        switch (outcome) {
            case SAVED:
                return L10n.t("Saved to Notifications. Pick it under Sound.");
            case ALREADY_THERE:
                return L10n.t("It's already in your notification sounds.");
            case NO_SOUND:
                return L10n.t("This build has no notification sound to save.");
            default:
                return L10n.t("Couldn't save the sound. Try again.");
        }
    }

    /** Links, in every build. */
    static void links(HushfacebookPreferenceFragment page, PreferenceScreen screen, Context context,
            Set<PatchFamily> build) {
        // In every build: Android checks Facebook's links against Meta's signing key, which no
        // re-signed build has, whatever its patches.
        PreferenceCategory links = category(screen, L10n.t("Links and sharing"));
        if (build.contains(PatchFamily.EXTERNAL_BROWSER)) {
            links.addPreference(toggle(context, Settings.OPEN_LINKS_EXTERNALLY,
                    L10n.t("Open web links in your browser. Facebook's own pages stay in the app.")));
        }
        if (build.contains(PatchFamily.SANITIZE_SHARING_LINKS)) {
            links.addPreference(toggle(context, Settings.SANITIZE_SHARING_LINKS,
                    L10n.t("Removes tracking tags like mibextid from links you share or copy. A facebook.com/share/ link is "
                            + "unique to each share, so Facebook can still trace it.")));
            links.addPreference(toggle(context, Settings.SHARE_POST_OWN_LINK,
                    L10n.t("Copy link and the share sheet's other link shares give the post's own facebook.com address "
                            + "instead of a facebook.com/share/ link made for that one share.")));
        }
        if (build.contains(PatchFamily.SHARE_SHEET_ITEMS)) {
            links.addPreference(shareItemsRow(page, context));
            links.addPreference(toggle(context, Settings.HIDE_SHARE_GROUP_BUTTONS,
                    L10n.t("Takes away Send to group when you pick two or more people, and the share sheet's own ways to start "
                            + "a new group, so nothing you share makes a group chat by accident. Send separately stays.")));
            links.addPreference(toggle(context, Settings.HIDE_SHARE_PEOPLE_ROW,
                    L10n.t("Takes the row of profile pictures off the share sheet, the people Facebook suggests sending a post "
                            + "to. The search box and the other ways to share stay.")));
        }
        // Instagram links go to the Instagram picked here, or the one Android picks (#679).
        if (build.contains(PatchFamily.RESTORE_TRUST)) links.addPreference(InstagramAppRow.of(context));
        links.addPreference(page.supportedLinksRow(context));
        for (Preference holder : page.linkHolderRows(context)) links.addPreference(holder);
        links.addPreference(page.chooseLinksRow(context));
    }

    /** The row's key, for the settings search. No setting is behind it. */
    static final String MARKETPLACE_SELLERS_ROW = "action_marketplace_sellers";

    /** Sellers to hide' row: the sellers whose listings stay out of Marketplace, picked from a list of checkboxes. */
    static Preference marketplaceSellersRow(HushfacebookPreferenceFragment page, Context context) {
        SettingsRows.Row row = new SettingsRows.Row(context);
        row.setKey(MARKETPLACE_SELLERS_ROW);
        row.setTitle(L10n.t("Sellers to hide"));
        row.setPersistent(false);
        row.setSummary(marketplaceSellersSummary(MarketplaceSellers.hidden()));
        row.setOnPreferenceClickListener(p -> {
            showMarketplaceSellers(page, context, row);
            return true;
        });
        return row;
    }

    /** The most sellers the row's summary names. The rest are counted, since a hundred can be picked. */
    private static final int SELLERS_NAMED = 5;

    /** The row's summary: the picked sellers by name, or how to pick one. */
    static String marketplaceSellersSummary(List<MarketplaceSellers.Seller> hidden) {
        if (hidden.isEmpty()) {
            return L10n.t("Open someone's listing in Marketplace, then pick them here to keep their listings out of the "
                    + "feed and search results.");
        }
        List<String> names = new ArrayList<>();
        for (MarketplaceSellers.Seller seller : hidden) names.add(L10n.isolate(seller.name));
        if (names.size() > SELLERS_NAMED + 1) {
            int more = names.size() - SELLERS_NAMED;
            names = new ArrayList<>(names.subList(0, SELLERS_NAMED));
            names.add(L10n.f("%1$d more", more));
        }
        return L10n.f("Hidden: %s", L10n.join(names));
    }

    /**
     * The list: the picked sellers, ticked, then the sellers of the listings opened since Facebook
     * started. Save keeps the ticks, or keeps the list open with them when it can't, so Save can be
     * tried again. With nobody to pick, it says how to get someone here.
     */
    private static void showMarketplaceSellers(HushfacebookPreferenceFragment page, Context context, Preference row) {
        List<MarketplaceSellers.Seller> sellers = MarketplaceSellers.choices();
        if (sellers.isEmpty()) {
            Utils.showToastLong(L10n.t("Open a listing in Marketplace first."));
            return;
        }
        int picks = MarketplaceSellers.hidden().size();
        String[] names = new String[sellers.size()];
        boolean[] ticked = new boolean[sellers.size()];
        for (int i = 0; i < names.length; i++) {
            names[i] = sellers.get(i).name;
            ticked[i] = i < picks;
        }
        AlertDialog list = page.show(new AlertDialog.Builder(context)
                .setTitle(L10n.t("Sellers to hide"))
                .setMultiChoiceItems(names, ticked, (shown, which, isTicked) -> ticked[which] = isTicked)
                .setPositiveButton(L10n.t("Save"), null)
                .setNegativeButton(L10n.t("Cancel"), null));
        if (list == null) return;
        list.getButton(DialogInterface.BUTTON_POSITIVE).setOnClickListener(button -> {
            List<MarketplaceSellers.Seller> picked = new ArrayList<>();
            for (int i = 0; i < ticked.length; i++) {
                if (ticked[i]) picked.add(sellers.get(i));
            }
            MarketplaceSellers.Saved saved = MarketplaceSellers.hide(picked);
            if (saved == MarketplaceSellers.Saved.NO_ROOM) {
                Utils.showToastLong(L10n.t("This list is too long. Shorten it, then save again."));
                return;
            }
            if (saved == MarketplaceSellers.Saved.NOT_STORED) {
                Utils.showToastLong(L10n.t("Couldn't save the change. Try again."));
                return;
            }
            row.setSummary(marketplaceSellersSummary(MarketplaceSellers.hidden()));
            list.dismiss();
        });
    }

    /** Share sheet items' row: the items it keeps out, picked from a list of checkboxes. */
    static Preference shareItemsRow(HushfacebookPreferenceFragment page, Context context) {
        SettingsRows.Row row = new SettingsRows.Row(context);
        row.setKey(SHARE_ITEMS_ROW);
        row.setTitle(L10n.t("Share sheet items to hide"));
        row.setPersistent(false);
        row.setSummary(shareItemsSummary(ShareSheetItems.hidden()));
        row.setOnPreferenceClickListener(p -> {
            showShareItems(page, context, row);
            return true;
        });
        return row;
    }

    /** The row's key, for the settings search. No setting is behind it. */
    static final String SHARE_ITEMS_ROW = "action_share_sheet_items";

    /** The row's summary: the items kept out, by the names the list gives them, or none. */
    static String shareItemsSummary(Set<String> hidden) {
        if (hidden.isEmpty()) return L10n.t("None picked yet.");
        List<String> names = new ArrayList<>();
        for (String type : hidden) names.add(ShareSheetItems.label(type));
        return L10n.f("Hidden: %s", L10n.join(names));
    }

    /**
     * The list: every item it knows, ticked when it's kept out. Save keeps the ticks, or, when they
     * need more room than the setting has or the phone doesn't keep the write, keeps the list open
     * with its ticks, so Save can be tried again.
     */
    private static void showShareItems(HushfacebookPreferenceFragment page, Context context, Preference row) {
        List<String> types = ShareSheetItems.choices();
        Set<String> hidden = ShareSheetItems.hidden();
        String[] names = new String[types.size()];
        boolean[] ticked = new boolean[types.size()];
        for (int i = 0; i < names.length; i++) {
            names[i] = ShareSheetItems.label(types.get(i));
            ticked[i] = hidden.contains(types.get(i));
        }
        // Through the page, so it closes with the page's view and takes the screen's colors.
        AlertDialog list = page.show(new AlertDialog.Builder(context)
                .setTitle(L10n.t("Hide from the share sheet"))
                .setMultiChoiceItems(names, ticked, (shown, which, isTicked) -> ticked[which] = isTicked)
                .setPositiveButton(L10n.t("Save"), null)
                .setNegativeButton(L10n.t("Cancel"), null));
        if (list == null) return;
        list.getButton(DialogInterface.BUTTON_POSITIVE).setOnClickListener(button -> {
            List<String> picked = new ArrayList<>();
            for (int i = 0; i < ticked.length; i++) {
                if (ticked[i]) picked.add(types.get(i));
            }
            ShareSheetItems.Hidden saved = ShareSheetItems.hide(picked);
            if (saved == ShareSheetItems.Hidden.NO_ROOM) {
                Utils.showToastLong(L10n.t("This list is too long. Shorten it, then save again."));
                return;
            }
            if (saved == ShareSheetItems.Hidden.NOT_STORED) {
                Utils.showToastLong(L10n.t("Couldn't save the change. Try again."));
                return;
            }
            row.setSummary(shareItemsSummary(ShareSheetItems.hidden()));
            list.dismiss();
        });
    }

    /** Menu tiles' row: the tiles it keeps out of Facebook's Menu, picked from a list of checkboxes. */
    static Preference menuTilesRow(HushfacebookPreferenceFragment page, Context context) {
        SettingsRows.Row row = new SettingsRows.Row(context);
        row.setKey(MENU_TILES_ROW);
        row.setTitle(L10n.t("Menu tiles to hide"));
        row.setPersistent(false);
        row.setSummary(menuTilesSummary(MenuTiles.hidden()));
        row.setOnPreferenceClickListener(p -> {
            showMenuTiles(page, context, row);
            return true;
        });
        return row;
    }

    /** The row's key, for the settings search. No setting is behind it. */
    static final String MENU_TILES_ROW = "action_menu_tiles";

    /** The row's summary: the tiles kept out, by the names the list gives them, or none. */
    static String menuTilesSummary(Set<String> hidden) {
        if (hidden.isEmpty()) return L10n.t("None picked yet.");
        List<String> names = new ArrayList<>();
        for (String key : hidden) names.add(MenuTiles.label(key));
        return L10n.f("Hidden: %s", L10n.join(names));
    }

    /**
     * The list: every tile it knows, ticked when it's kept out. Save keeps the ticks, or, when they
     * need more room than the setting has or the phone doesn't keep the write, keeps the list open
     * with its ticks, so Save can be tried again.
     */
    private static void showMenuTiles(HushfacebookPreferenceFragment page, Context context, Preference row) {
        List<String> keys = MenuTiles.choices();
        Set<String> hidden = MenuTiles.hidden();
        String[] names = new String[keys.size()];
        boolean[] ticked = new boolean[keys.size()];
        for (int i = 0; i < names.length; i++) {
            names[i] = MenuTiles.label(keys.get(i));
            ticked[i] = hidden.contains(keys.get(i));
        }
        AlertDialog list = page.show(new AlertDialog.Builder(context)
                .setTitle(L10n.t("Hide from the Menu"))
                .setMultiChoiceItems(names, ticked, (shown, which, isTicked) -> ticked[which] = isTicked)
                .setPositiveButton(L10n.t("Save"), null)
                .setNegativeButton(L10n.t("Cancel"), null));
        if (list == null) return;
        list.getButton(DialogInterface.BUTTON_POSITIVE).setOnClickListener(button -> {
            List<String> picked = new ArrayList<>();
            for (int i = 0; i < ticked.length; i++) {
                if (ticked[i]) picked.add(keys.get(i));
            }
            MenuTiles.Hidden saved = MenuTiles.hide(picked);
            if (saved == MenuTiles.Hidden.NO_ROOM) {
                Utils.showToastLong(L10n.t("This list is too long. Shorten it, then save again."));
                return;
            }
            if (saved == MenuTiles.Hidden.NOT_STORED) {
                Utils.showToastLong(L10n.t("Couldn't save the change. Try again."));
                return;
            }
            row.setSummary(menuTilesSummary(MenuTiles.hidden()));
            list.dismiss();
        });
    }

    /**
     * Privacy, in every build for Lock Facebook: who can open Facebook on this phone, what Facebook
     * sends home in the background, and what it shows others while you write and read. The map of
     * where ads and tracking are blocked ends it.
     */
    static void privacy(HushfacebookPreferenceFragment page, PreferenceScreen screen, Context context,
            Set<PatchFamily> build) {
        PreferenceCategory privacy = category(screen, L10n.t("Privacy"));
        // The settings entry's own, so it's in every build. A phone without a screen lock has nothing to ask with.
        SwitchPreference lock = toggle(context, Settings.APP_LOCK,
                L10n.t("Facebook asks for your fingerprint, face or screen lock at startup and when you return after the "
                        + "time below. Your phone needs a screen lock."));
        lock.setOnPreferenceChangeListener((preference, value) -> {
            if (Boolean.TRUE.equals(value) && !AppLock.canLock(context)) {
                Utils.showToastLong(Build.VERSION.SDK_INT < Build.VERSION_CODES.Q
                        ? L10n.t("Lock Facebook needs Android 10 or newer.")
                        : L10n.t("Set a screen lock in your phone's settings first."));
                return false;
            }
            return true;
        });
        privacy.addPreference(lock);
        privacy.addPreference(lockAfterRow(context));
        // The settings entry's own too: it watches Facebook's screens from the application hook.
        privacy.addPreference(toggle(context, Settings.CLOSE_WHEN_LEFT,
                L10n.t("A few seconds after you leave Facebook, it closes all the way and leaves your recent apps, so it "
                        + "isn't running in the background. It waits for uploads and saves to finish first. Notifications "
                        + "may come late, or not until you open Facebook again.")));
        // The settings entry's own too: it watches for the Blocking page from the application hook.
        privacy.addPreference(toggle(context, Settings.HIDE_BLOCKED_LIST_PICTURES,
                L10n.t("People you've blocked show without their profile pictures on the Blocking page in Facebook's "
                        + "settings. Reopen the page if it's already open.")));
        privacy.addPreference(toggle(context, Settings.BLOCKED_LIST_COUNT,
                L10n.t("Count people as the Blocking page loads them. Scroll to the bottom for the full count.")));
        privacy.addPreference(toggle(context, Settings.CANCEL_SENT_REQUESTS,
                L10n.t("On Sent Requests, pick the friend requests to cancel. Facebook gets one cancellation every 3 seconds, up to 50 a day.")));
        // The settings entry's own too: each of Facebook's processes sets it as it starts (#504).
        privacy.addPreference(HushfacebookPreferenceFragment.proxyRow(context));
        if (build.contains(PatchFamily.ANALYTICS_UPLOADS)) {
            // XAnalytics resumes its uploader once, as Facebook starts.
            privacy.addPreference(toggle(context, Settings.HOLD_ANALYTICS_UPLOADS,
                    L10n.t("Stops Facebook sending usage statistics in the background and running its on-phone learning tasks. "
                            + "Restart Facebook to see the change.")));
            // Facebook cancels the work it scheduled the next time it asks, which a restart brings about.
            privacy.addPreference(toggle(context, Settings.HOLD_CAMERA_ROLL_PROCESSING,
                    L10n.t("Prevents the scans and uploads for Facebook's “Get creative ideas made for you by "
                            + "allowing camera roll cloud processing” setting. Also stops Facebook from reporting "
                            + "how many photos and videos you have. Restart Facebook to apply.")));
            // Facebook registers its motion listeners as it starts.
            privacy.addPreference(toggle(context, Settings.HOLD_MOTION_SENSORS,
                    L10n.t("Stops Facebook keeping the motion sensor busy the whole time it's open, for shake to report "
                            + "and the phone movement details it collects, so phone gestures like a flashlight shake "
                            + "keep working. Shake to report stops. Restart Facebook to see the change.")));
            // Asked as each upload takes its file, so the next photo has it.
            privacy.addPreference(toggle(context, Settings.REMOVE_PHOTO_METADATA,
                    L10n.t("Photos you upload go without their location, date, camera and other hidden details. A photo "
                            + "that can't be cleaned isn't sent. Videos keep theirs.")));
        }
        if (build.contains(PatchFamily.EXTERNAL_BROWSER)) {
            privacy.addPreference(toggle(context, Settings.HOLD_LINK_HISTORY,
                    L10n.t("Links that open in Facebook's own browser aren't recorded for your link history or sent to "
                            + "Facebook as pages you visited. Applies to the next link you open.")));
        }
        if (build.contains(PatchFamily.SCREENSHOT_DETECTION)) {
            privacy.addPreference(toggle(context, Settings.BLOCK_SCREENSHOT_DETECTION,
                    L10n.t("Facebook can't tell when you take a screenshot or record your screen, so it can't react.")));
        }
        if (build.contains(PatchFamily.LOCATION_PROMPTS)) {
            // Asked each time Facebook checks whether its location page may show, so a change counts from the next check.
            privacy.addPreference(toggle(context, Settings.SKIP_LOCATION_PROMPTS,
                    L10n.t("Facebook's page asking you to allow Location Services, the one with Skip and Continue, "
                            + "doesn't show. Location you turn on yourself still works.")));
        }
        if (build.contains(PatchFamily.SCREENSHOTS)) {
            privacy.addPreference(toggle(context, Settings.ALLOW_SCREENSHOTS,
                    L10n.t("Lets you take screenshots and screen recordings on pages where Facebook blocks them. Reopen a page "
                            + "that's already open.")));
        }
        if (build.contains(PatchFamily.TYPING_INDICATOR)) {
            privacy.addPreference(toggle(context, Settings.HIDE_CHAT_TYPING,
                    L10n.t("People you chat with in Facebook's own chats can't see when you're typing. Messages send as usual.")));
            privacy.addPreference(toggle(context, Settings.HIDE_COMMENT_TYPING,
                    L10n.t("People looking at a post don't see that you're writing a comment.")));
        }
        if (build.contains(PatchFamily.READ_RECEIPTS)) {
            privacy.addPreference(toggle(context, Settings.HIDE_READ_RECEIPTS,
                    L10n.t("People you chat with in Facebook's own chats can't see that you've read their messages. The chat "
                            + "can stay unread on this phone.")));
        }
        if (build.contains(PatchFamily.APPEAR_OFFLINE)) {
            // Facebook reports your status as it comes to the foreground or leaves it, so the switch lands then.
            privacy.addPreference(toggle(context, Settings.APPEAR_OFFLINE,
                    L10n.t("Your friends don't see you as active while you're using Facebook, and you still see "
                            + "who's active. Takes hold the next time Facebook goes to the background or comes back.")));
        }
        AdsMap.add(page, privacy, context, build);
    }

    /**
     * The three switches that open these settings. Whichever is the last one on stays on and is
     * greyed out under a line saying why, so there is always a way back in (#146).
     */
    private static final class WaysIn {
        private final boolean menuRowInBuild;
        private final java.util.Map<BooleanSetting, SwitchPreference> rows = new java.util.LinkedHashMap<>();
        private final java.util.Map<BooleanSetting, CharSequence> plain = new java.util.HashMap<>();

        WaysIn(boolean menuRowInBuild) {
            this.menuRowInBuild = menuRowInBuild;
        }

        void add(BooleanSetting setting, SwitchPreference row) {
            rows.put(setting, row);
            plain.put(setting, row.getSummary());
        }

        void refresh() {
            for (java.util.Map.Entry<BooleanSetting, SwitchPreference> entry : rows.entrySet()) {
                boolean last = SettingsEntry.isLastWayIn(entry.getKey(), menuRowInBuild);
                entry.getValue().setEnabled(!last);
                entry.getValue().setSummary(last
                        ? L10n.t("The last way into these settings stays on.")
                        : plain.get(entry.getKey()));
            }
        }
    }
}
