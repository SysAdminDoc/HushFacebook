/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package com.facebook.photos.mediafetcher.query.param;

import com.facebook.photos.mediafetcher.interfaces.QueryParam;

/**
 * The kept param of a media set query: the set's token and the kind of media, both final, and
 * {@code find_and_after}, the photo the viewer opens on, the one String Facebook's gallery sets later.
 */
public final class MediaTypeQueryParam extends QueryParam {
    public String A00;
    public final String A01;
    public final String A02;

    public MediaTypeQueryParam(String token, String type) {
        A01 = token;
        A02 = type;
    }
}
