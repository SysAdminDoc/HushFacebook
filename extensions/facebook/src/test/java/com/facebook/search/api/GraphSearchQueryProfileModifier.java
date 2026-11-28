/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package com.facebook.search.api;

import com.facebook.timeline.api.RelationshipType;

/** Stands in for the profile details a profile-scoped search carries, with 588's constructor. */
public final class GraphSearchQueryProfileModifier {
    public final RelationshipType A00;
    public final String A01;
    public final String A02;
    public final String A03;
    public final String A04;
    public final String A05;
    public final String A06;
    public final String A07;
    public final String A08;
    public final boolean A09;
    public final boolean A0A;
    public final boolean A0B;
    public final boolean A0C;

    public GraphSearchQueryProfileModifier(RelationshipType relationship, String title, String hint, String shortHint,
            String profileId, String name, String picture, String kind, String sessionId, boolean impersonated,
            boolean own, boolean noRecent, boolean last) {
        A00 = relationship;
        A01 = title;
        A02 = hint;
        A03 = shortHint;
        A04 = profileId;
        A05 = name;
        A06 = picture;
        A07 = kind;
        A08 = sessionId;
        A09 = impersonated;
        A0A = own;
        A0B = noRecent;
        A0C = last;
    }
}
