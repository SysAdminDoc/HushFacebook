/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package org.chromium.support_lib_boundary;

import java.lang.reflect.InvocationHandler;

/** The calls Hushfacebook makes of the interface Facebook 589 to 591 carry under this name. */
public interface WebViewProviderBoundaryInterface {
    InvocationHandler getProfile();

    void setProfile(String name);
}
