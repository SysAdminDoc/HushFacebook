/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package com.facebook.photos.mediafetcher.query;

import com.facebook.graphservice.tree.TreeJNI;

import java.util.List;

/** One page of a media set as the kept query reads it: its page info and its media (an ImmutableList in Facebook). */
public final class PageResult {
    public final TreeJNI A00;
    public final List<Object> A01;

    public PageResult(TreeJNI pageInfo, List<Object> media) {
        A00 = pageInfo;
        A01 = media;
    }
}
