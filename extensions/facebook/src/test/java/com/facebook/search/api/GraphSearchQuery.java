/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package com.facebook.search.api;

import java.util.HashMap;

/**
 * Stands in for Facebook's search query, under the class name Facebook keeps. Its constructors
 * have 588's shapes: the seven-argument one Facebook builds a scoped search with, and a
 * nine-argument one the hook must not take.
 */
public final class GraphSearchQuery {
    /** Facebook's empty query, which opens search across all of Facebook. */
    public static final GraphSearchQuery A09 = new GraphSearchQuery(null, null, Modifiers.of(), "", null, null, false);

    public final Funnel A02;
    public final Scope A03;
    public final Modifiers A01;
    public final String A04;
    public final String A05;
    public final String A06;
    public final boolean A08;

    public GraphSearchQuery(Funnel funnel, Scope scope, Modifiers modifiers, String query, String id, String name,
            boolean flag) {
        A02 = funnel;
        A03 = scope;
        A01 = modifiers;
        A04 = query;
        A05 = id;
        A06 = name;
        A08 = flag;
    }

    public GraphSearchQuery(Funnel funnel, Scope scope, Object builder, Modifiers modifiers, String query, String id,
            String name, String extra, boolean flag) {
        throw new AssertionError("the nine-argument constructor was taken");
    }

    /** Stands in for the obfuscated type of the constructor's first argument. */
    public static final class Funnel {
    }

    /** Stands in for Facebook's search scope enum, whose constant names it keeps. */
    public enum Scope {
        GROUP, USER, PAGE
    }

    /** Stands in for Guava's ImmutableMap, with the static factories Facebook's copy keeps. */
    public static final class Modifiers extends HashMap<Object, Object> {
        public static Modifiers of() {
            return new Modifiers();
        }

        public static Modifiers of(Object k1, Object v1) {
            Modifiers map = new Modifiers();
            map.put(k1, v1);
            return map;
        }

        public static Modifiers of(Object k1, Object v1, Object k2, Object v2) {
            Modifiers map = of(k1, v1);
            map.put(k2, v2);
            return map;
        }
    }
}
