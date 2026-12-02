package com.facebook.litho;

import android.content.Context;
import android.widget.FrameLayout;

/** Stands in for Litho's host view, whose name Redex keeps. */
public class ComponentHost extends FrameLayout {
    /** Its mount items, when a test gives it some, as 588's keeps them in A0O. */
    public Object A0O;

    public ComponentHost(Context context) {
        super(context);
    }
}
