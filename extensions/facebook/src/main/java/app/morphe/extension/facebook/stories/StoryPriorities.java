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
import app.morphe.extension.facebook.settings.Settings;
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

    // The same parser also gets partial pages and single-story feed units. Remember only ids and
    // arrival order, so a short answer never removes the places of the other visible tiles (#715).
    private static final Map<String, Integer> arrivals = new LinkedHashMap<>(64, 0.75f, true);
    private static String trayViewer;
    private static int sequence;

    static synchronized void forgetOrder() {
        arrivals.clear();
        trayViewer = null;
        sequence = 0;
    }

    private static synchronized List<Integer> positions(String viewer, List<String> owners) {
        if (!viewer.equals(trayViewer)) {
            forgetOrder();
            trayViewer = viewer;
        }
        List<Integer> result = new ArrayList<>(owners.size());
        for (String owner : owners) {
            Integer place = arrivals.get(owner);
            if (place == null) {
                place = sequence++;
                arrivals.put(owner, place);
            }
            result.add(place);
        }
        // Trim after touching every current owner, so a large prepend cannot evict
        // the first visible people while we're still looking up their positions.
        int limit = Math.max(2048, owners.size());
        while (arrivals.size() > limit) arrivals.remove(arrivals.keySet().iterator().next());
        return result;
    }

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

    /** Sort only other people's slots. An explicit priority always wins over arrival order. */
    @Nullable
    ArrayList<Object> order(List<?> tray, SuggestedStories.Buckets access) {
        List<Integer> slots = new ArrayList<>();
        List<Integer> ranks = new ArrayList<>();
        boolean stable = Settings.KEEP_STORY_ORDER.get();
        if (!stable) forgetOrder();
        List<String> owners = new ArrayList<>();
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
                if (!stable && saved.isEmpty()) continue;
                slots.add(i);
                ranks.add(rank(saved.get(id)));
                if (stable) owners.add((String) id);
            } catch (RuntimeException failure) {
                HookStatus.threw(FamilyNames.SUGGESTED_STORIES, "story priority", failure);
            }
        }
        // A single story between posts shares this parser. It is not the Home tray
        // and must not decide who goes first after a manual refresh.
        if (slots.size() < 2) return null;
        Comparator<Integer> order = Comparator.comparingInt(ranks::get);
        if (stable) order = order.thenComparingInt(positions(viewer, owners)::get);
        int at = 1;
        while (at < slots.size() && order.compare(at - 1, at) <= 0) at++;
        if (at >= slots.size()) return null;
        List<Integer> picks = new ArrayList<>();
        for (int i = 0; i < slots.size(); i++) picks.add(i);
        picks.sort(order);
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
