/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.extension.facebook.feed;

import java.util.Arrays;
import java.util.List;
import java.util.function.Predicate;

/** A covered post for tests outside this package, read through a stand-in for Facebook's warning model. */
public final class SensitiveCoversForTests {
    /** Facebook's enums as its dex names them: 591's LX/09YF; (the kind) and LX/0VDH; (what a button does). */
    enum Kind { UNSET_OR_UNRECOGNIZED_ENUM_VALUE, FULL_COVER, GEOBLOCK, LIGHTWEIGHT, POST_COVER }

    enum Action { UNSET_OR_UNRECOGNIZED_ENUM_VALUE, OPEN_COMMUNITY_STANDARDS, OPEN_LINK, SHOW_CONTENT }

    static final class Button {
        final Action action;
        final String trigger;
        final String element;

        Button(Action action, String trigger, String element) {
            this.action = action;
            this.trigger = trigger;
            this.element = element;
        }
    }

    /** The warning, and the object holding it, which is what Facebook's check hands over. */
    static final class Warning {
        String category = "GRAPHIC";
        Kind kind = Kind.POST_COVER;
        List<Button> buttons = Arrays.asList(LEARN_MORE);
        boolean unreadable;
    }

    /** The report's one button: it starts Facebook's own steps and shows nothing by itself. */
    static final Button LEARN_MORE = new Button(Action.UNSET_OR_UNRECOGNIZED_ENUM_VALUE, "cix_learn_more", "warning_screen");
    static final Button SEE_VIDEO = new Button(Action.SHOW_CONTENT, null, null);
    static final Button STANDARDS = new Button(Action.OPEN_COMMUNITY_STANDARDS, null, null);

    static final SensitiveCovers.Model MODEL = new SensitiveCovers.Model() {
        /** Facebook's check on a media model, patched: it asks the extension when it finds a warning. */
        @Override
        public boolean covered(Object media) {
            return media instanceof Warning && SensitiveCovers.stays(media) != 0;
        }

        @Override
        public Object warning(Object holder) {
            Warning warning = (Warning) holder;
            if (warning.unreadable) throw new IllegalStateException("not this build's model");
            return warning;
        }

        @Override
        public String category(Object warning) {
            return ((Warning) warning).category;
        }

        @Override
        public Object kind(Object warning) {
            return ((Warning) warning).kind;
        }

        @Override
        public Object buttons(Object warning) {
            return ((Warning) warning).buttons;
        }

        @Override
        public Object action(Object button) {
            return ((Button) button).action;
        }

        @Override
        public String trigger(Object button) {
            return ((Button) button).trigger;
        }

        @Override
        public String element(Object button) {
            return ((Button) button).element;
        }
    };

    private SensitiveCoversForTests() {
    }

    /** Whether a graphic post with a Learn more button shows without its cover. */
    public static boolean uncoversAPost() {
        return onAGraphicPost(warning -> SensitiveCovers.stays(warning) == 0);
    }

    /** Whether the older flags on that post are left out too. */
    public static boolean ignoresItsFlags() {
        return onAGraphicPost(warning -> SensitiveCovers.mediaSkips(warning) != 0);
    }

    private static boolean onAGraphicPost(Predicate<Warning> asked) {
        SensitiveCovers.readForTests(MODEL);
        try {
            return asked.test(new Warning());
        } finally {
            SensitiveCovers.readForTests(null);
        }
    }
}
