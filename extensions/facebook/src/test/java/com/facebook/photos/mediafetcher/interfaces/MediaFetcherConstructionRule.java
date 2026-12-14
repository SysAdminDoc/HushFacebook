/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package com.facebook.photos.mediafetcher.interfaces;

/**
 * Facebook's kept rule for the photos its viewer opens: the param to ask for and the query class
 * that asks, in two public final fields as on 589 and 590.
 */
public final class MediaFetcherConstructionRule {
    public final QueryParam A00;
    public final Class<?> A01;

    public MediaFetcherConstructionRule(QueryParam param, Class<?> query) {
        A00 = param;
        A01 = query;
    }
}
