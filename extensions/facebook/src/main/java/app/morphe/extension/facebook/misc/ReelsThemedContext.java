/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.extension.facebook.misc;

import android.content.Context;
import android.content.res.Resources;
import android.view.ContextThemeWrapper;

/**
 * The Reels tab's context when Facebook makes it without its themed context holder (#721), in
 * place of the plain ContextThemeWrapper Facebook makes there while one of its flags skips the
 * holder. Same base context and theme. Its resources come from {@link ReelsTextSize#resources}, as
 * the holder's do, so Text size on the Reels tab reaches the tab either way.
 */
public final class ReelsThemedContext extends ContextThemeWrapper {
    public ReelsThemedContext(Context base, int themeResId) {
        super(base, themeResId);
    }

    @Override
    public Resources getResources() {
        return ReelsTextSize.resources(this, super.getResources());
    }
}
