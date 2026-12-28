/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.extension.facebook.feed;

import android.graphics.drawable.Drawable;

import androidx.annotation.Nullable;

import app.morphe.extension.facebook.settings.FamilyNames;
import app.morphe.extension.facebook.settings.Settings;
import app.morphe.extension.shared.L10n;
import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.diagnostics.HookStatus;

import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.WeakHashMap;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Reactions to leave out of previews (#721): the reactions picked there aren't among the faces
 * Facebook stacks under a post, at the top of a post's comments and on a comment.
 *
 * <p>Facebook picks those faces in one place, the top reactions list it builds from a post's or a
 * comment's feedback. For each reaction in it, its loop turns the reaction's id into Facebook's
 * reaction type and adds that, skipping the type that stands for no reaction. {@link #leaveOut}
 * answers in that loop, and a yes has the patch hand the loop the no-reaction type, so Facebook skips
 * it the way it skips that one: the faces after it close up and nothing else changes, the counts and
 * the taps included.
 *
 * <p>When every reaction a list holds is left out, an empty list would read to Facebook as a post
 * with no reactions, and some rows then drop their count and their tap with the faces. So {@link
 * #fallback} gives the list back its first left-out reaction, and the face Facebook makes for it is
 * noted ({@link #face}) so the stack holding it draws nothing ({@link #blankPile}), its room and its
 * tap kept.
 *
 * <p>Off, paused, before the settings are ready, or when anything here fails, every reaction stays.
 */
public final class ReactionsLeftOut {
    /** What the setting holds for each reaction, and the id Facebook gives that reaction, in the order the list shows them. */
    static final String[][] CHOICES = {
            {"like", "1635855486666999"},
            {"love", "1678524932434102"},
            {"care", "613557422527858"},
            {"haha", "115940658764963"},
            {"wow", "478547315650144"},
            {"sad", "908563459236466"},
            {"angry", "444813342392137"},
    };

    /** Counted under the patch's name each time a reaction is left out of a list of faces. */
    static final String LEFT_OUT = "Reaction left out of a preview";

    /** Counted under the patch's name each time a stack of faces draws nothing, every face in it left out. */
    static final String BLANK = "Reaction preview left blank";

    private static final String FAMILY = FamilyNames.POST_PROMPTS;

    private static volatile boolean logged;

    /** The first reaction left out of the list this thread is building, for {@link #fallback}. */
    private static final ThreadLocal<Object> firstLeftOut = new ThreadLocal<>();

    /** The id of each face drawable Facebook made for a reaction, for {@link #blankPile}. */
    private static final Map<Drawable, String> faceIds = Collections.synchronizedMap(new WeakHashMap<>());

    /** Each stack's class and the field holding its faces, or none when it has no one list. */
    private static final Map<Class<?>, Field[]> faceFields = new ConcurrentHashMap<>();

    /** The setting as last read, and the ids it leaves out. */
    private static volatile String readFrom;
    private static volatile Set<String> leftOutIds = Collections.emptySet();

    private ReactionsLeftOut() {
    }

    /** Every reaction's code, in the order the list shows them. */
    public static List<String> choices() {
        List<String> codes = new ArrayList<>();
        for (String[] choice : CHOICES) codes.add(choice[0]);
        return codes;
    }

    /** The name the list gives [code], in the language Hushfacebook speaks. */
    public static String label(String code) {
        switch (code) {
            case "like":
                return L10n.t("Like");
            case "love":
                return L10n.t("Love");
            case "care":
                return L10n.t("Care");
            case "haha":
                return L10n.t("Haha");
            case "wow":
                return L10n.t("Wow");
            case "sad":
                return L10n.t("Sad");
            case "angry":
                return L10n.t("Angry");
            default:
                return code;
        }
    }

    /** The codes [stored] names that this build knows, in the list's order, each once. */
    public static List<String> codes(@Nullable String stored) {
        List<String> codes = new ArrayList<>();
        if (stored == null || stored.isEmpty()) return codes;
        Set<String> named = new LinkedHashSet<>();
        for (String part : stored.split(",")) named.add(part.trim());
        for (String[] choice : CHOICES) {
            if (named.contains(choice[0])) codes.add(choice[0]);
        }
        return codes;
    }

    /** The list [codes] makes, as the setting keeps it: the list's order, commas between, nothing it doesn't know. */
    public static String clean(@Nullable String stored) {
        return String.join(",", codes(stored));
    }

    /** Whether [stored] is already a list {@link #clean} gives back unchanged. */
    public static boolean isClean(@Nullable String stored) {
        return stored != null && stored.equals(clean(stored));
    }

    /** The ids the setting leaves out now: none while paused or before the settings are ready. */
    static Set<String> leftOutIds() {
        if (!Utils.settingsReady()) return Collections.emptySet();
        String stored = Settings.PREVIEW_LEFT_OUT_REACTIONS.get();
        if (stored == null || stored.isEmpty()) return Collections.emptySet();
        if (stored.equals(readFrom)) return leftOutIds;
        Set<String> ids = new LinkedHashSet<>();
        for (String code : codes(stored)) {
            for (String[] choice : CHOICES) {
                if (choice[0].equals(code)) ids.add(choice[1]);
            }
        }
        leftOutIds = Collections.unmodifiableSet(ids);
        readFrom = stored;
        return leftOutIds;
    }

    /**
     * The patch's call as the top reactions list starts, so a reaction a list on this thread left
     * out before it threw isn't given to this one.
     */
    public static void passStarts() {
        firstLeftOut.remove();
    }

    /**
     * The patch's call in the top reactions loop, handed Facebook's reaction type and its id. True
     * leaves it out: the patch then hands the loop the type for no reaction, which the loop skips.
     * The first one left out is kept for {@link #fallback}.
     */
    public static boolean leaveOut(@Nullable Object reaction, @Nullable String id) {
        try {
            HookStatus.invoked(FAMILY);
            if (reaction == null || id == null) return false;
            Set<String> ids = leftOutIds();
            if (ids.isEmpty() || !ids.contains(id)) return false;
            HookStatus.bound(FAMILY, "reactions left out");
            HookStatus.counted(FAMILY, LEFT_OUT);
            if (firstLeftOut.get() == null) firstLeftOut.set(reaction);
            if (!logged) {
                logged = true;
                Logger.printDebug(() -> "Post prompts: a reaction was left out of a reaction preview");
            }
            return true;
        } catch (Throwable failure) {
            HookStatus.threw(FAMILY, "reactions left out", failure);
            return false;
        }
    }

    /**
     * The patch's call as the top reactions list is returned, handed the list. When leaving reactions
     * out emptied it, the first one left out, which the patch puts back as the list's one item so the
     * row keeps its room, its count and its tap; that face draws nothing ({@link #blankPile}). Null
     * otherwise, and the list goes back as it is.
     */
    @Nullable
    public static Object fallback(@Nullable List<?> built) {
        Object first = firstLeftOut.get();
        firstLeftOut.remove();
        try {
            if (first == null || built == null || !built.isEmpty()) return null;
            return first;
        } catch (Throwable failure) {
            HookStatus.threw(FAMILY, "reactions left out", failure);
            return null;
        }
    }

    /**
     * The patch's call as Facebook makes a reaction's face, handed the face and the reaction's id.
     * Notes nothing while no reaction is left out, so the faces cost nothing then.
     */
    public static void face(@Nullable Drawable face, @Nullable String id) {
        try {
            if (face == null || id == null || leftOutIds().isEmpty()) return;
            for (String[] choice : CHOICES) {
                if (choice[1].equals(id)) {
                    faceIds.put(face, id);
                    return;
                }
            }
        } catch (Throwable failure) {
            HookStatus.threw(FAMILY, "reactions left out", failure);
        }
    }

    /**
     * Whether a stack of faces should draw nothing: every face it holds is one Facebook made for a
     * reaction left out. Only a list that leaving out emptied holds such faces ({@link #fallback}), so
     * the stack keeps its room and its tap. False for a stack with any other face, an empty one, or
     * when anything here fails.
     */
    public static boolean blankPile(@Nullable Drawable pile) {
        try {
            if (pile == null) return false;
            Set<String> ids = leftOutIds();
            if (ids.isEmpty()) return false;
            List<?> faces = facesOf(pile);
            if (faces == null || faces.isEmpty()) return false;
            for (Object face : faces) {
                if (!(face instanceof Drawable)) return false;
                String id = faceIds.get(face);
                if (id == null || !ids.contains(id)) return false;
            }
            HookStatus.counted(FAMILY, BLANK);
            return true;
        } catch (Throwable failure) {
            HookStatus.threw(FAMILY, "reactions left out", failure);
            return false;
        }
    }

    /** The one list of faces [pile] holds in a field of its own, or null when it has none or more than one. */
    @Nullable
    static List<?> facesOf(Drawable pile) throws IllegalAccessException {
        Class<?> type = pile.getClass();
        Field[] found = faceFields.get(type);
        if (found == null) {
            List<Field> lists = new ArrayList<>();
            for (Field field : type.getDeclaredFields()) {
                if (!Modifier.isStatic(field.getModifiers()) && List.class.isAssignableFrom(field.getType())) lists.add(field);
            }
            found = lists.size() == 1 ? new Field[]{lists.get(0)} : new Field[0];
            if (found.length == 1) found[0].setAccessible(true);
            faceFields.put(type, found);
        }
        if (found.length == 0) return null;
        Object faces = found[0].get(pile);
        return faces instanceof List ? (List<?>) faces : null;
    }
}
