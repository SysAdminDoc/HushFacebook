/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package com.facebook.timeline.fragment;

import com.facebook.timeline.api.RelationshipType;

/**
 * Stands in for Facebook's profile and Page screen: its static relationship getter, which throws
 * when the profile's context isn't set up yet, as 588's A04 does.
 */
public final class ProfileFragment {
    private final RelationshipType relationship;

    public ProfileFragment(RelationshipType relationship) {
        this.relationship = relationship;
    }

    public static RelationshipType A04(ProfileFragment screen) {
        if (screen.relationship == null) throw new IllegalStateException("profileContext");
        return screen.relationship;
    }

    /** Has the getter's shape but isn't static, so it can't be the getter. */
    public RelationshipType A05(ProfileFragment screen) {
        return relationship;
    }
}
