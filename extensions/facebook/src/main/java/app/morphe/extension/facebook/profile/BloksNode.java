/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.extension.facebook.profile;

import android.util.SparseArray;

/**
 * What the patches add to each Bloks node class (#727, discussion #719): a way to its attributes
 * without reflection, and an int of its own where the hooks keep what they learned about it.
 *
 * <p>The node class's child getters run before every Bloks list in the app is laid out, a few hundred
 * thousand times in a short session, so the hooks there read each node once and keep the answer in
 * the node itself, never in a shared map. {@link BloksFacts} reads and writes it.
 */
public interface BloksNode {
    /** The SparseArray the node keeps its attributes in. */
    SparseArray<?> hushfacebookAttributes();

    /** What the hooks learned about this node, as {@link BloksFacts} bits. 0 until they learn something. */
    int hushfacebookFacts();

    /** Keeps [facts] in the node. */
    void hushfacebookSetFacts(int facts);
}
