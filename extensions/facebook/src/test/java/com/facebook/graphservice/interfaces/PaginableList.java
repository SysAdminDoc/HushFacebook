/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package com.facebook.graphservice.interfaces;

import java.util.List;

import app.morphe.extension.facebook.search.PreSearchSectionsPagingTest;

/**
 * A test stand-in for Facebook's PaginableList as 590 has it: a subclass of the Kotlin list class
 * the search section keeps, with the static withoutPaging that class lacks.
 */
public class PaginableList extends PreSearchSectionsPagingTest.Rewritten {
    private PaginableList(List<Object> rows) {
        super(false, rows.toArray());
    }

    public static PaginableList withoutPaging(List<Object> rows) {
        return new PaginableList(rows);
    }
}
