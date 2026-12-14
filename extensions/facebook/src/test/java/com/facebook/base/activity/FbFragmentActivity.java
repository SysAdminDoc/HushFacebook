/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package com.facebook.base.activity;

import android.app.Activity;

import com.facebook.auth.usersession.FbUserSession;

/** The base of Facebook's screens, with the kept public {@code getFbUserSession()}. */
public class FbFragmentActivity extends Activity {
    public final FbUserSession session = new FbUserSession();

    public FbUserSession getFbUserSession() {
        return session;
    }
}
