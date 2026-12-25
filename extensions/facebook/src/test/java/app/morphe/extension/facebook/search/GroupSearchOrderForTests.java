/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.extension.facebook.search;

import java.util.ArrayList;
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

    /** Whether a later page's bigger group went in ahead of a smaller one the list hadn't shown yet (#715). */
    public static boolean sortsAcrossPages() {
        GroupSearchOrder.Reader reader = module -> "small".equals(module) ? "Public " + (char) 0xB7 + " 120 members"
                : "big".equals(module) ? "Public " + (char) 0xB7 + " 1.2K members" : null;
        List<Object> rows = new ArrayList<>(Arrays.asList("shown", "small"));
        GroupSearchOrder.shown(rows, 0);
        rows.add("big");
        GroupSearchOrder.mergedBy(rows, reader);
        return "big".equals(rows.get(1));
    }
}
