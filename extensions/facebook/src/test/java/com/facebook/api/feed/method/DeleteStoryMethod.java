/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package com.facebook.api.feed.method;

import android.os.Parcel;

/**
 * A test stand-in for Facebook's kept story delete method. Its Params come out of a Parcel the way
 * Facebook 589's and 590's do: the legacy API post id, the story id, then the delete mode's name,
 * LOCAL_ONLY or LOCAL_AND_SERVER, anything else refused.
 */
public final class DeleteStoryMethod {
    private DeleteStoryMethod() {
    }

    public static final class Params {
        public final String legacyApiPostId;
        public final String storyId;
        public final String deleteMode;

        public Params(Parcel parcel) {
            legacyApiPostId = parcel.readString();
            storyId = parcel.readString();
            String mode = parcel.readString();
            if (mode != null && !mode.equals("LOCAL_ONLY") && !mode.equals("LOCAL_AND_SERVER")) {
                throw new IllegalArgumentException(mode);
            }
            deleteMode = mode;
        }
    }
}
