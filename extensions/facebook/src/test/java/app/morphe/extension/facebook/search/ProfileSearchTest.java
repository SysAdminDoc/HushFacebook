/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.extension.facebook.search;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

import com.facebook.search.api.GraphSearchQuery;
import com.facebook.search.api.GraphSearchQueryProfileModifier;
import com.facebook.search.api.GraphSearchQueryTabModifier;
import com.facebook.timeline.api.RelationshipType;

import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import java.util.concurrent.atomic.AtomicReference;

import app.morphe.extension.facebook.settings.FamilyNames;
import app.morphe.extension.facebook.settings.Settings;
import app.morphe.extension.shared.SettingsContextRule;
import app.morphe.extension.shared.diagnostics.HookStatus;
import app.morphe.extension.shared.settings.HushfacebookPause;
import app.morphe.extension.shared.settings.PauseForTests;

/**
 * Search inside profiles and Pages (#622): with the switch on, the search button at the top of a
 * profile or Page opens Facebook's own search scoped to it, the query Facebook's server-sent
 * profile Search button builds. With the switch off or paused, someone acting as a Page, or a
 * profile Facebook hasn't named yet, the hook answers null and Facebook opens search across all of
 * Facebook as it does today.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 30)
public class ProfileSearchTest {
    @Rule public final SettingsContextRule settingsContext = new SettingsContextRule();

    private static final long VIEWER = 100004L;
    private static final String PAGE_ID = "61550000000001";

    /** Stands in for the base class of a profile screen's details, whose public field names Facebook keeps. */
    public abstract static class ProfileBase {
        public final Long impersonatedViewerId;
        public final String profileId;
        public final AtomicReference<String> sessionIdReference;
        public final long viewerId;

        ProfileBase(String profileId, long viewerId, Long impersonatedViewerId, String session) {
            this.profileId = profileId;
            this.viewerId = viewerId;
            this.impersonatedViewerId = impersonatedViewerId;
            this.sessionIdReference = new AtomicReference<>(session);
        }
    }

    /** The details ProfileFragment holds, a subclass of the base like 588's. */
    public static final class ProfileDetails extends ProfileBase {
        public final String entryPoint = "search";

        ProfileDetails(String profileId, long viewerId, Long impersonatedViewerId, String session) {
            super(profileId, viewerId, impersonatedViewerId, session);
        }
    }

    /** Stands in for the profile screen; the patch fills the extension's readers on a real build. */
    private static final Object FRAGMENT = new Object();

    @Before
    public void start() {
        HookStatus.clear();
    }

    @After
    public void restore() {
        PauseForTests.resume();
        Settings.SEARCH_INSIDE_PROFILES.resetToDefault();
        ProfileSearch.testProfile = null;
        ProfileSearch.testName = null;
        HookStatus.clear();
    }

    private static void showing(Object profile, String name) {
        ProfileSearch.testProfile = profile;
        ProfileSearch.testName = name;
    }

    /** A Page someone follows, seen by its follower. */
    private static ProfileDetails page() {
        return new ProfileDetails(PAGE_ID, VIEWER, null, "session-1");
    }

    /** For PausedHooksTest: with the switch on, a Page's search button opens a search of that Page. */
    public static boolean aProfileSearchStaysInside() {
        Object before = ProfileSearch.testProfile;
        String beforeName = ProfileSearch.testName;
        showing(page(), "Garden Club");
        try {
            return ProfileSearch.query(FRAGMENT) != null;
        } finally {
            ProfileSearch.testProfile = before;
            ProfileSearch.testName = beforeName;
        }
    }

    @Test
    public void startsOff() {
        assertFalse(Settings.SEARCH_INSIDE_PROFILES.defaultValue);
        assertFalse(Settings.SEARCH_INSIDE_PROFILES.rebootApp);
    }

    @Test
    public void withTheSwitchOffFacebookSearchesEverything() {
        showing(page(), "Garden Club");
        assertNull(ProfileSearch.query(FRAGMENT));
    }

    @Test
    public void aPageSearchesInsideThatPage() {
        Settings.SEARCH_INSIDE_PROFILES.save(true);
        showing(page(), "Garden Club");

        Object answer = ProfileSearch.query(FRAGMENT);

        assertTrue(answer instanceof GraphSearchQuery);
        GraphSearchQuery query = (GraphSearchQuery) answer;
        assertEquals(GraphSearchQuery.Scope.USER, query.A03);
        assertEquals(PAGE_ID, query.A05);
        assertEquals("Garden Club", query.A06);
        assertEquals("", query.A04);
        assertNull(query.A02);
        assertFalse(query.A08);

        GraphSearchQueryProfileModifier profile = (GraphSearchQueryProfileModifier) query.A01.get("PROFILE");
        assertNotNull("the query carries the profile it searches", profile);
        assertEquals(RelationshipType.UNKNOWN_RELATIONSHIP, profile.A00);
        assertEquals(PAGE_ID, profile.A04);
        assertEquals("Garden Club", profile.A05);
        assertEquals("session-1", profile.A08);
        assertFalse("not acting as the Page", profile.A09);
        assertFalse("not the viewer's own profile", profile.A0A);

        GraphSearchQueryTabModifier tab = (GraphSearchQueryTabModifier) query.A01.get("SCOPED_TAB");
        assertNotNull("the query opens on the scoped tab", tab);
        assertFalse(tab.A00);
        assertTrue(tab.A01);
        assertEquals(2, query.A01.size());
    }

    @Test
    public void yourOwnProfileSearchesYourPosts() {
        Settings.SEARCH_INSIDE_PROFILES.save(true);
        showing(new ProfileDetails(String.valueOf(VIEWER), VIEWER, null, null), "Pat Doe");

        GraphSearchQuery query = (GraphSearchQuery) ProfileSearch.query(FRAGMENT);

        assertNotNull(query);
        GraphSearchQueryProfileModifier profile = (GraphSearchQueryProfileModifier) query.A01.get("PROFILE");
        assertTrue(profile.A0A);
        assertEquals(RelationshipType.SELF, profile.A00);
        assertNull(profile.A08);
    }

    @Test
    public void actingAsAPageLeavesFacebooksButtonAlone() {
        Settings.SEARCH_INSIDE_PROFILES.save(true);
        showing(new ProfileDetails(PAGE_ID, VIEWER, Long.valueOf(PAGE_ID), "session-1"), "Garden Club");
        assertNull(ProfileSearch.query(FRAGMENT));
    }

    @Test
    public void aProfileWithNoNameYetSearchesEverything() {
        Settings.SEARCH_INSIDE_PROFILES.save(true);
        showing(page(), "");
        assertNull(ProfileSearch.query(FRAGMENT));
        showing(page(), null);
        assertNull(ProfileSearch.query(FRAGMENT));
    }

    @Test
    public void aScreenWithNoProfileYetSearchesEverything() {
        Settings.SEARCH_INSIDE_PROFILES.save(true);
        showing(null, "Garden Club");
        assertNull(ProfileSearch.query(FRAGMENT));
        showing(new ProfileDetails("", VIEWER, null, null), "Garden Club");
        assertNull(ProfileSearch.query(FRAGMENT));
        assertNull(ProfileSearch.query(null));
    }

    @Test
    public void pausedFacebookSearchesEverything() {
        Settings.SEARCH_INSIDE_PROFILES.save(true);
        PauseForTests.pause(HushfacebookPause.Reason.SWITCH);
        showing(page(), "Garden Club");
        assertNull(ProfileSearch.query(FRAGMENT));
    }

    @Test
    public void detailsFacebookChangedFallBackToItsOwnSearch() {
        Settings.SEARCH_INSIDE_PROFILES.save(true);
        showing(new Object(), "Garden Club");

        assertNull(ProfileSearch.query(FRAGMENT));
        assertFalse("the failure is in the diagnostic report",
                HookStatus.missing(FamilyNames.SEARCH_INSIDE_PROFILES).isEmpty());
    }

    @Test
    public void unpatchedReadersAnswerNothing() {
        assertNull(ProfileSearch.profileDetails(FRAGMENT));
        assertNull(ProfileSearch.profileName(FRAGMENT));
    }

    @Test
    public void theProbeSeesTheScopedSearch() {
        Settings.SEARCH_INSIDE_PROFILES.save(true);
        assertTrue(aProfileSearchStaysInside());
        assertNull(ProfileSearch.testProfile);
        assertSame(null, ProfileSearch.testName);
    }
}
