/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.extension.facebook.profile;

import android.util.SparseArray;

import androidx.annotation.Nullable;

import java.lang.reflect.Field;

/**
 * What the hooks on the Bloks node class's child getters keep in each node (#727, discussion #719).
 *
 * <p>Those getters run before every Bloks list the app lays out, a few hundred thousand times in a
 * short session, and the Menu and profile hooks there read each child's attributes. The patch gives
 * each node class {@link BloksNode}: its attributes without reflection, and an int where the hooks
 * keep their answers about the node, so a node is read once and every later list holding it costs a
 * field read. A node of a class the patch didn't reach (a newer build's, or a test's stand-in) is
 * read by reflection, and its answers kept in each hook's own map as before.
 *
 * <p>Two threads may learn about one node at once and one write may drop the other's bits. A dropped
 * bit only means that answer is worked out again.
 */
public final class BloksFacts {
    /** {@code MenuName} looked for your name in the node. */
    public static final int NAME_SEEN = 1;

    /** {@code MenuBloks} knows what the node holds at or below it, in the three bits from {@link #HOLDS_SHIFT}. */
    public static final int HOLDS_KNOWN = 1 << 1;
    public static final int HOLDS_SHIFT = 2;
    public static final int HOLDS_MASK = 7;

    /** {@code MenuBloks} knows whether the node is the badge by your name, and {@link #BADGE} says it is. */
    public static final int BADGE_KNOWN = 1 << 5;
    public static final int BADGE = 1 << 6;

    /** {@link ProfileNotes} knows what the node is, in the two bits from {@link #KIND_SHIFT}. */
    public static final int KIND_KNOWN = 1 << 7;
    public static final int KIND_SHIFT = 8;
    public static final int KIND_MASK = 3;

    /**
     * {@link ProfileButtons} found neither an action nor an impression event in the node, while its
     * list of known actions was at the generation one below the number in the bits from here up.
     */
    public static final int PLAIN_SHIFT = 16;

    /** The highest generation the bits from {@link #PLAIN_SHIFT} can hold. */
    public static final int MAX_GENERATION = 0x7FFE;

    private BloksFacts() {
    }

    /** What the hooks learned about [node], or 0 for anything that keeps nothing. */
    public static int of(@Nullable Object node) {
        return node instanceof BloksNode ? ((BloksNode) node).hushfacebookFacts() : 0;
    }

    /** Adds [bits] to what [node] keeps, when it keeps anything. */
    public static void add(@Nullable Object node, int bits) {
        if (!(node instanceof BloksNode)) return;
        BloksNode kept = (BloksNode) node;
        kept.hushfacebookSetFacts(kept.hushfacebookFacts() | bits);
    }

    /** Keeps in [node] that it named no action and no impression at [generation]. */
    public static void plainAt(@Nullable Object node, int generation) {
        if (!(node instanceof BloksNode) || generation < 0 || generation > MAX_GENERATION) return;
        BloksNode kept = (BloksNode) node;
        kept.hushfacebookSetFacts((kept.hushfacebookFacts() & ((1 << PLAIN_SHIFT) - 1)) | ((generation + 1) << PLAIN_SHIFT));
    }

    /** Whether [facts] say the node named no action and no impression at [generation]. */
    public static boolean plainAt(int facts, int generation) {
        return generation >= 0 && generation <= MAX_GENERATION && (facts >>> PLAIN_SHIFT) == generation + 1;
    }

    /** Whether [value] is a Bloks node: one the patch reached, or one whose class keeps a SparseArray. */
    public static boolean isNode(@Nullable Object value) {
        if (value instanceof BloksNode) return true;
        if (value == null || value instanceof String || value instanceof Number || value instanceof Boolean) return false;
        return ProfileNotes.attributes(value.getClass()) != null;
    }

    /**
     * [node]'s attributes: through {@link BloksNode} when the patch reached its class, by reflection
     * otherwise. Null for a value that isn't a node.
     */
    @Nullable
    public static SparseArray<?> attributesOf(@Nullable Object node) throws IllegalAccessException {
        if (node instanceof BloksNode) return ((BloksNode) node).hushfacebookAttributes();
        if (node == null || node instanceof String || node instanceof Number || node instanceof Boolean) return null;
        Field field = ProfileNotes.attributes(node.getClass());
        return field == null ? null : (SparseArray<?>) field.get(node);
    }
}
