/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.extension.facebook.stories;

import android.content.Context;
import android.content.SharedPreferences;

import androidx.annotation.Nullable;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import app.morphe.extension.facebook.settings.FamilyNames;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.diagnostics.HookStatus;

/**
 * Story priorities (#736). Only explicit picks live on disk, in a private file per signed-in account.
 * Recent names for the picker live in memory and never go into diagnostics or a settings export.
 */
public final class StoryPriorities {
    private static final int UNRANKED = 11;
    private static final Map<String, String> recent = new LinkedHashMap<>();
    private static String account;

    private final String viewer;
    private final SharedPreferences prefs;
    private final Map<String, ?> saved;

    StoryPriorities(Context context, String viewer) {
        this.viewer = viewer;
        prefs = context.getSharedPreferences("hushfacebook_story_priorities_" + viewer, Context.MODE_PRIVATE);
        saved = prefs.getAll();
    }

    private static int rank(@Nullable Object value) {
        if (!(value instanceof String)) return UNRANKED;
        String text = (String) value;
        if (text.startsWith("10\n")) return 10;
        if (text.length() < 2 || text.charAt(1) != '\n') return UNRANKED;
        int n = text.charAt(0) - '0';
        return n >= 1 && n <= 9 ? n : UNRANKED;
    }

    /** Sort only the slots occupied by other people's stories. Keep ties in Facebook's order. */
    @Nullable
    ArrayList<Object> order(List<?> tray, SuggestedStories.Buckets access) {
        List<Integer> slots = new ArrayList<>();
        List<Integer> ranks = new ArrayList<>();
        boolean ordered = true;
        for (int i = 0; i < tray.size(); i++) {
            Object bucket = tray.get(i);
            try {
                if (bucket == null || !access.isBucket(bucket)) continue;
                Object id = access.ownerId(bucket);
                if (!(id instanceof String) || ((String) id).isEmpty() || viewer.equals(id)) continue;
                Object type = access.type(bucket);
                if (!(type instanceof Enum)) continue;
                String kind = ((Enum<?>) type).name();
                if (kind.startsWith(SuggestedStories.ADD_TO_STORY_TYPE)
                        || kind.equals(SuggestedStories.PYMK_TYPE) || kind.equals(SuggestedStories.PYMK_PROFILE_FORWARD_TYPE)
                        || kind.equals(SuggestedStories.CONTACT_IMPORTER_TYPE) || kind.equals(SuggestedStories.FRIEND_REQUEST_TYPE)
                        || kind.equals(SuggestedStories.FEATURED_HIGHLIGHTS_TYPE) || kind.equals(SuggestedStories.HIGHLIGHTED_TYPE)) continue;
                Object name = access.ownerName(bucket);
                if (name instanceof String && !((String) name).trim().isEmpty()) {
                    remember((String) id, (String) name);
                }
                if (saved.isEmpty()) continue;
                int rank = rank(saved.get(id));
                if (!ranks.isEmpty() && rank < ranks.get(ranks.size() - 1)) ordered = false;
                slots.add(i);
                ranks.add(rank);
            } catch (RuntimeException failure) {
                HookStatus.threw(FamilyNames.SUGGESTED_STORIES, "story priority", failure);
            }
        }
        if (ordered) return null;
        List<Integer> picks = new ArrayList<>();
        for (int i = 0; i < slots.size(); i++) picks.add(i);
        picks.sort(Comparator.comparingInt(ranks::get));
        ArrayList<Object> result = new ArrayList<>(tray);
        for (int i = 0; i < slots.size(); i++) {
            result.set(slots.get(i), tray.get(slots.get(picks.get(i))));
        }
        return result;
    }

    private void remember(String id, String name) {
        synchronized (recent) {
            if (!viewer.equals(account)) {
                recent.clear();
                account = viewer;
            }
            recent.remove(id);
            recent.put(id, name);
            if (recent.size() > 256) recent.remove(recent.keySet().iterator().next());
        }
    }

    /** A saved person stays editable even on a day they haven't posted. */
    public final class Choice {
        private final String id;
        private final String name;
        public final String label;
        public final int number;

        private Choice(String id, String name, boolean duplicate) {
            this.id = id;
            this.name = name;
            this.label = duplicate ? name + " (…" + id.substring(Math.max(0, id.length() - 4)) + ")" : name;
            this.number = rank(saved.get(id));
        }

        public boolean ranked() {
            return number != UNRANKED;
        }

        public void save(int n) {
            if (n == 0) prefs.edit().remove(id).apply();
            else if (n > 0 && n < UNRANKED) prefs.edit().putString(id, n + "\n" + name).apply();
        }
    }

    public static List<Choice> choices() {
        String viewer = SuggestedStories.currentViewer();
        Context context = Utils.getContext();
        if (viewer == null || context == null) return Collections.emptyList();
        return new StoryPriorities(context, viewer).people();
    }

    List<Choice> people() {
        Map<String, String> names = new LinkedHashMap<>();
        for (Map.Entry<String, ?> entry : saved.entrySet()) {
            if (rank(entry.getValue()) == UNRANKED) continue;
            String text = (String) entry.getValue();
            names.put(entry.getKey(), text.substring(text.indexOf('\n') + 1));
        }
        synchronized (recent) {
            if (viewer.equals(account)) names.putAll(recent);
        }
        Map<String, Integer> counts = new HashMap<>();
        for (String name : names.values()) counts.merge(name, 1, Integer::sum);
        List<Choice> choices = new ArrayList<>();
        names.forEach((id, name) -> choices.add(new Choice(id, name, counts.get(name) > 1)));
        choices.sort(Comparator.comparingInt((Choice c) -> c.number)
                .thenComparing(c -> c.label, String.CASE_INSENSITIVE_ORDER));
        return choices;
    }
}
