/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.util

import app.morphe.patcher.patch.PatchDefinition

// Keep these wrappers non-inline so an exception points at the calling patch's own file and line.
// The loader names an unnamed patch by its block when a function creates it. Those callers write
// execute { onResources { ... } } directly so the block's name still belongs to them.
//
// Every resource body ends with releaseResourceTable, so a resource table the patcher drops on a
// small heap can be collected rather than kept to the end of the run by ARSCLib's style footer.

/** Runs [block] on the resources of the APK being patched, as `resourcePatch { execute { } }` did. */
internal fun PatchDefinition.executeResources(block: () -> Unit) =
    execute { onResources(block) }

/** Runs [block] on the resources once every patch has run, as `resourcePatch { finalize { } }` did. */
internal fun PatchDefinition.finalizeResources(block: () -> Unit) =
    finalize { onResources(block) }

/** Runs [block] on the resources of the APK being patched, inside an execute or finalize the caller writes. */
internal inline fun onResources(block: () -> Unit) {
    block()
    releaseResourceTable()
}
