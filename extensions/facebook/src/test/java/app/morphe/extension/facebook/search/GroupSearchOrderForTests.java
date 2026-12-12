/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.extension.facebook.search;

import java.util.Arrays;
import java.util.List;

/** Sort group search results' probes for the settings tests, which live in another package. */
public final class GroupSearchOrderForTests {
    private GroupSearchOrderForTests() {
    }

    /** Whether a page whose smaller group comes first was put in member order. */
    public static boolean sortsAPage() {
        List<Object> page = Arrays.asList("small", "big");
        GroupSearchOrder.Reader reader = module -> "small".equals(module) ? "Public " + (char) 0xB7 + " 120 members"
                : "big".equals(module) ? "Public " + (char) 0xB7 + " 1.2K members" : null;
        return GroupSearchOrder.sortedBy(page, reader) != null;
    }
}
