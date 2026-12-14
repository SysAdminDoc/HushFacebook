/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package com.facebook.photos.mediafetcher.query.param;

import com.facebook.photos.mediafetcher.interfaces.QueryParam;

import java.util.List;

/** The kept param of a query for photos by their ids, what the viewer asks for when there's no token. */
public final class MultiIdQueryParam extends QueryParam {
    public final List<String> A00;

    public MultiIdQueryParam(List<String> ids) {
        A00 = ids;
    }
}
