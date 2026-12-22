/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.extension.facebook.updates;

/** Puts Stop update prompts in the build for the tests of other packages. */
public final class UpdatePromptsForTests {
    private UpdatePromptsForTests() {
    }

    /** Whether the patch counts as in this build. Null goes back to what the build says. */
    public static void inBuild(Boolean inBuild) {
        UpdatePrompts.inBuildForTests = inBuild;
    }
}
