/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.extension.facebook.search;

import androidx.annotation.Nullable;

import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.concurrent.atomic.AtomicReference;

import app.morphe.extension.facebook.settings.FamilyNames;
import app.morphe.extension.facebook.settings.Settings;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.diagnostics.HookStatus;

/**
 * Search inside profiles and Pages (#622): the search button at the top of a profile or Page
 * searches that profile or Page instead of all of Facebook.
 *
 * <p>That button asks the profile screen which search to open, and the screen always answers
 * Facebook's empty query, so search across everything opens. Facebook already has a search scoped
 * to one profile, which the Search button its server adds to some profiles opens: a query of the
 * USER scope with the profile's id and name, a PROFILE modifier with the profile's details and a
 * SCOPED_TAB modifier. The patch has the screen ask {@link #query} first, and with the switch on
 * this answers that same query for the profile on screen, so Facebook opens its own profile
 * search, typeahead and results included.
 *
 * <p>The query is built by reflection on the class names Facebook keeps (GraphSearchQuery, its two
 * modifiers and RelationshipType), in the argument order 588 uses, which the patch checks the
 * shapes of. The profile's details come from {@link #profileDetails}, whose kept public fields hold
 * the profile's id, the viewer's id, the Page the viewer acts as and the search session, and its
 * name from {@link #profileName}. The patch fills both readers in.
 *
 * <p>Null keeps Facebook's own answer: the switch off, Hushfacebook paused, a screen with no
 * profile or name yet, or someone acting as a Page, whose title bar Facebook sends elsewhere
 * anyway. The switch is read on each tap, so it needs no restart. Nothing here throws into
 * Facebook.
 */
public final class ProfileSearch {
    static final String HOOK = "Profile search button";

    /** Counted under the patch's name each time a profile's search opens scoped to it. */
    static final String SCOPED = "profile searches opened";

    static final String QUERY_CLASS = "com.facebook.search.api.GraphSearchQuery";
    static final String PROFILE_MODIFIER_CLASS = "com.facebook.search.api.GraphSearchQueryProfileModifier";
    static final String TAB_MODIFIER_CLASS = "com.facebook.search.api.GraphSearchQueryTabModifier";

    /** The keys the query keeps its modifiers under, and the scope a profile search has. */
    static final String PROFILE = "PROFILE";
    static final String SCOPED_TAB = "SCOPED_TAB";
    static final String USER = "USER";

    private static final String FAMILY = FamilyNames.SEARCH_INSIDE_PROFILES;

    /** The profile details and name tests hand the hook in place of the patch's readers; null in the app. */
    @Nullable
    static Object testProfile;
    @Nullable
    static String testName;

    /** The constructors and factory a scoped query is built with, found once. */
    @Nullable
    private static volatile Shapes shapes;

    private ProfileSearch() {
    }

    /**
     * Called first thing in the profile screen's {@code getGraphSearchQuery()}. Answers the scoped
     * query for the profile on screen, or null for Facebook's own answer.
     */
    @Nullable
    public static Object query(@Nullable Object fragment) {
        try {
            HookStatus.invoked(FAMILY);
            if (fragment == null || !Utils.settingsReady() || !Settings.SEARCH_INSIDE_PROFILES.get()) return null;
            Object details = testProfile != null ? testProfile : profileDetails(fragment);
            String name = testName != null ? testName : profileName(fragment);
            Object scoped = scoped(details, name);
            if (scoped != null) {
                HookStatus.bound(FAMILY, HOOK);
                HookStatus.counted(FAMILY, SCOPED);
            }
            return scoped;
        } catch (Throwable failure) {
            HookStatus.threw(FAMILY, HOOK, failure);
            return null;
        }
    }

    /** Facebook's profile-scoped query for [details] named [name], or null when it has no profile to scope to. */
    @Nullable
    static Object scoped(@Nullable Object details, @Nullable String name) throws ReflectiveOperationException {
        if (details == null || name == null || name.isEmpty()) return null;
        Class<?> kind = details.getClass();
        Object profileId = kind.getField("profileId").get(details);
        if (!(profileId instanceof String) || ((String) profileId).isEmpty()) return null;
        // Acting as a Page: Facebook's title bar doesn't search there, so leave it be.
        if (kind.getField("impersonatedViewerId").get(details) != null) return null;
        long viewer = kind.getField("viewerId").getLong(details);
        boolean own = profileId.equals(Long.toString(viewer));
        Object session = kind.getField("sessionIdReference").get(details);
        Object sessionId = session instanceof AtomicReference ? ((AtomicReference<?>) session).get() : null;

        Shapes found = shapes();
        Object tab = found.tab.newInstance(false, true);
        Object profile = found.profile.newInstance(found.relationship(own ? "SELF" : "UNKNOWN_RELATIONSHIP"),
                null, null, null, profileId, name, null, null, sessionId instanceof String ? sessionId : null,
                false, own, false, false);
        Object modifiers = found.modifiers.invoke(null, PROFILE, profile, SCOPED_TAB, tab);
        return found.query.newInstance(null, found.user, modifiers, "", profileId, name, false);
    }

    private static Shapes shapes() throws ReflectiveOperationException {
        Shapes found = shapes;
        if (found == null) {
            found = new Shapes(ProfileSearch.class.getClassLoader());
            shapes = found;
        }
        return found;
    }

    /** What a scoped query is built with, by Facebook's kept class names and 588's shapes. */
    private static final class Shapes {
        final Constructor<?> query;
        final Constructor<?> profile;
        final Constructor<?> tab;
        final Method modifiers;
        final Object user;
        final Class<?> relationshipType;

        Shapes(@Nullable ClassLoader loader) throws ReflectiveOperationException {
            Class<?> queryClass = Class.forName(QUERY_CLASS, true, loader);
            Constructor<?> scoped = null;
            for (Constructor<?> candidate : queryClass.getConstructors()) {
                Class<?>[] types = candidate.getParameterTypes();
                if (types.length == 7 && Enum.class.isAssignableFrom(types[1]) && types[3] == String.class && types[4] == String.class
                        && types[5] == String.class && types[6] == boolean.class && !types[0].isPrimitive()) {
                    if (scoped != null) throw new NoSuchMethodException(QUERY_CLASS + " has two scoped constructors");
                    scoped = candidate;
                }
            }
            if (scoped == null) throw new NoSuchMethodException(QUERY_CLASS + " has no scoped constructor");
            query = scoped;
            Class<?>[] queryTypes = scoped.getParameterTypes();
            modifiers = queryTypes[2].getMethod("of", Object.class, Object.class, Object.class, Object.class);
            user = enumConstant(queryTypes[1], USER);

            Class<?> profileClass = Class.forName(PROFILE_MODIFIER_CLASS, true, loader);
            Constructor<?> details = null;
            for (Constructor<?> candidate : profileClass.getConstructors()) {
                Class<?>[] types = candidate.getParameterTypes();
                if (types.length == 13 && Enum.class.isAssignableFrom(types[0]) && types[4] == String.class
                        && types[9] == boolean.class) {
                    details = candidate;
                }
            }
            if (details == null) throw new NoSuchMethodException(PROFILE_MODIFIER_CLASS + " has no profile constructor");
            profile = details;
            relationshipType = details.getParameterTypes()[0];
            tab = Class.forName(TAB_MODIFIER_CLASS, true, loader).getConstructor(boolean.class, boolean.class);
        }

        Object relationship(String name) throws ReflectiveOperationException {
            return enumConstant(relationshipType, name);
        }
    }

    /** [kind]'s constant called [name], read from its static fields, since Redex can drop an enum's values(). */
    private static Object enumConstant(Class<?> kind, String name) throws ReflectiveOperationException {
        for (Field field : kind.getDeclaredFields()) {
            if (!Modifier.isStatic(field.getModifiers()) || field.getType() != kind) continue;
            field.setAccessible(true);
            Object constant = field.get(null);
            if (constant instanceof Enum && ((Enum<?>) constant).name().equals(name)) return constant;
        }
        throw new NoSuchFieldException(kind.getName() + " has no " + name);
    }

    /** The profile screen's details. The patch fills this in with a read of the screen's field; unpatched it answers null. */
    @Nullable
    public static Object profileDetails(Object fragment) {
        return null;
    }

    /** The name of the profile on screen. The patch fills this in with a read of the screen's field; unpatched it answers null. */
    @Nullable
    public static String profileName(Object fragment) {
        return null;
    }
}
