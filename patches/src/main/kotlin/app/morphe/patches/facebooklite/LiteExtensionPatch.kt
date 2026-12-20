/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.patches.facebooklite

import app.morphe.patcher.patch.patch

/** Merge Lite's extension once, whichever of its patches were selected. */
internal val liteExtensionPatch = patch {
    extendWith("extensions/facebooklite.mpe")
}
