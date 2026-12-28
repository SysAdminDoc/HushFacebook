/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.extension.facebook.profile;

/**
 * What the patch adds to each Bloks node class that also carries native templates (#778): the
 * node's template type, the number Facebook picks a template's component or action by.
 */
public interface TemplateNode {
    /** The node's template type. */
    int hushfacebookTemplateType();
}
