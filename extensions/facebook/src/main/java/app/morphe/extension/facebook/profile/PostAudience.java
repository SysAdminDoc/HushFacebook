/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.extension.facebook.profile;

import androidx.annotation.Nullable;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import app.morphe.extension.facebook.profile.BulkDelete.Item;
import app.morphe.extension.facebook.profile.BulkDelete.Kind;
import app.morphe.extension.shared.L10n;

/**
 * Who the list of your posts can show a post to (#635): the three audiences that need no list of
 * people. Each knows what Facebook's save calls it and the icon Facebook gives a post that has it,
 * which is how a post in the list says who sees it now.
 */
public enum PostAudience {
    ONLY_ME("SELF", "only_me"),
    FRIENDS("FRIENDS", "friends"),
    PUBLIC("EVERYONE", "everyone");

    /**
     * What Facebook's icon says when the place a post is in decides who sees it, a group or an
     * event, so there's nothing to change.
     */
    private static final Set<String> DECIDED_ELSEWHERE =
            new HashSet<>(Arrays.asList("group", "event", "school_group", "facebook"));

    /** The audience's name in Facebook's save. */
    public final String saved;
    /** The name of the icon Facebook gives it. */
    public final String icon;

    PostAudience(String saved, String icon) {
        this.saved = saved;
        this.icon = icon;
    }

    /** What the list calls it. */
    public String title() {
        switch (this) {
            case ONLY_ME:
                return L10n.t("Only me");
            case FRIENDS:
                return L10n.t("Friends");
            default:
                return L10n.t("Public");
        }
    }

    /** The audience Facebook's [icon] stands for, or null for a list of people, a group or no icon. */
    @Nullable
    public static PostAudience of(@Nullable String icon) {
        for (PostAudience audience : values()) {
            if (audience.icon.equals(icon)) return audience;
        }
        return null;
    }

    /** The posts and shares among [items] this would change: not the ones that have it, nor a group's. */
    public List<Item> changes(List<Item> items) {
        List<Item> changes = new ArrayList<>();
        for (Item item : items) {
            if (item.kind != Kind.POST && item.kind != Kind.SHARE) continue;
            if (icon.equals(item.audience) || DECIDED_ELSEWHERE.contains(item.audience)) continue;
            changes.add(item);
        }
        return changes;
    }
}
