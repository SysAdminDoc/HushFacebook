/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package com.facebook.photos.mediafetcher.query;

import com.facebook.auth.usersession.FbUserSession;
import com.facebook.common.callercontext.CallerContext;
import com.facebook.graphql.executor.GraphQLResult;
import com.facebook.graphservice.tree.TreeJNI;
import com.facebook.photos.mediafetcher.query.param.MediaTypeQueryParam;

import java.util.ArrayList;
import java.util.List;

/**
 * The kept media set query. Its builder answers the variables Facebook's MediaFetchFromMediaSetToken
 * sets (node_id, after, first_count, find_and_after, query_media_type) for the session it was made
 * for, and its reader takes a GraphQLResult whose data is a tree holding {@code page_info} and a
 * {@code media} list, which stands in for Facebook's nested connection.
 */
public final class SetTokenMediaQuery extends PaginatedMediaQuery {
    public final FbUserSession A02;

    public SetTokenMediaQuery(FbUserSession session, CallerContext callerContext, MediaTypeQueryParam param) {
        super(callerContext, param);
        if (param == null) throw new NullPointerException("param");
        A02 = session;
    }

    /** What the builder hands Facebook's client. */
    public static final class Request {
        public final String nodeId;
        public final String after;
        public final int first;
        public final String findAndAfter;
        public final String mediaType;
        public final FbUserSession session;

        Request(String nodeId, String after, int first, String findAndAfter, String mediaType, FbUserSession session) {
            this.nodeId = nodeId;
            this.after = after;
            this.first = first;
            this.findAndAfter = findAndAfter;
            this.mediaType = mediaType;
            this.session = session;
        }
    }

    @Override
    public Object A01(String after, int first) {
        MediaTypeQueryParam asked = (MediaTypeQueryParam) param;
        return new Request(asked.A01, after, first, asked.A00, asked.A02, A02);
    }

    @Override
    public PageResult A02(GraphQLResult result) {
        TreeJNI data = (TreeJNI) result.A03;
        List<Object> media = new ArrayList<>();
        List<? extends TreeJNI> each = data.getTreeList("media".hashCode());
        if (each != null) media.addAll(each);
        return new PageResult(data.getTree("page_info".hashCode()), media);
    }
}
