/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package com.facebook.photos.mediafetcher.query;

import com.facebook.graphql.model.GraphQLStoryAttachment;
import com.facebook.photos.mediafetcher.interfaces.MediaFetcherConstructionRule;
import com.facebook.photos.mediafetcher.query.param.MediaTypeQueryParam;
import com.facebook.photos.mediafetcher.query.param.MultiIdQueryParam;

import java.util.Collections;

/**
 * Facebook's kept rule helper as 589 and 590 have it: an attachment with a
 * {@code media_reference_token} is paged by SetTokenMediaQuery, for photos only unless [all], and
 * any other by NodesMediaQuery over its photos' ids.
 */
public final class MediaFetcherConstructionRuleHelper {
    private MediaFetcherConstructionRuleHelper() {
    }

    /** How many times the rule was asked, and whether the last ask wanted every kind of media. */
    public static int asked;
    public static boolean askedForAll;

    public static MediaFetcherConstructionRule A00(GraphQLStoryAttachment attachment, boolean all) {
        asked++;
        askedForAll = all;
        String token = attachment.getCachedString("media_reference_token".hashCode());
        if (token != null) {
            return new MediaFetcherConstructionRule(new MediaTypeQueryParam(token, all ? "ALL" : "PHOTO"), SetTokenMediaQuery.class);
        }
        return new MediaFetcherConstructionRule(new MultiIdQueryParam(Collections.emptyList()), NodesMediaQuery.class);
    }
}
