/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package com.facebook.photos.mediafetcher.query;

import com.facebook.common.callercontext.CallerContext;
import com.facebook.graphql.executor.GraphQLResult;
import com.facebook.photos.mediafetcher.interfaces.QueryParam;

/**
 * The kept base of Facebook's paginated media queries: a public builder of the request for the page
 * after a cursor, (String, int), and a public reader of the answer into a PageResult. Both answer
 * the same types in every subclass, as they do on 589 and 590, so reflection sees one of each.
 */
public abstract class PaginatedMediaQuery {
    public final CallerContext A00;
    public final QueryParam param;

    public PaginatedMediaQuery(CallerContext callerContext, QueryParam param) {
        A00 = callerContext;
        this.param = param;
    }

    public abstract Object A01(String after, int first);

    public abstract PageResult A02(GraphQLResult result);
}
