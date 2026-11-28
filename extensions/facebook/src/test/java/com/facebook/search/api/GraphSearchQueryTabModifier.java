/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package com.facebook.search.api;

/** Stands in for the tab a scoped search opens on, with 588's two-flag constructor. */
public final class GraphSearchQueryTabModifier {
    public final boolean A00;
    public final boolean A01;

    public GraphSearchQueryTabModifier(boolean first, boolean second) {
        A00 = first;
        A01 = second;
    }
}
