/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package com.facebook.rendercore.text;

import android.content.Context;
import android.view.View;

/** The profile header's text view. Leave the canvas blank so tests see just the overlay. */
public final class RCTextView extends View {
    public CharSequence label;

    public RCTextView(Context context) {
        super(context);
    }

    public CharSequence getText() {
        return label;
    }
}
