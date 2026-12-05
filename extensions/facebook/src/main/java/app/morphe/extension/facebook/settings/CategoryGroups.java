/*
 * Copyright 2026 HushGram contributors
 * https://github.com/SysAdminDoc/HushGram
 *
 * Modified for Hushfacebook (Facebook), 2026.
 */
package app.morphe.extension.facebook.settings;

import android.content.Context;
import android.preference.Preference;
import android.preference.PreferenceCategory;
import android.view.View;

import app.morphe.extension.shared.L10n;

/**
 * The five groups the sections fall into, in the order every Hush package's settings have them
 * (HushGram's CategoryGroups.java): Privacy first, then Content, Media and storage, Look and App.
 * The home page puts a group's name over its first section. A section keeps the place it was
 * declared in among its group's.
 */
final class CategoryGroups {
    static final int PRIVACY = 0;
    static final int CONTENT = 1;
    static final int MEDIA = 2;
    static final int LOOK = 3;
    static final int APP = 4;
    static final int COUNT = 5;
    static final String LABEL_KEY = "hushfacebook_category_group_";

    private CategoryGroups() { }

    static CharSequence title(int group) {
        switch (group) {
            case PRIVACY: return L10n.t("Privacy");
            case CONTENT: return L10n.t("Content");
            case MEDIA: return L10n.t("Media and storage");
            case LOOK: return L10n.t("Look");
            // Not Hushfacebook, which the page's header already says.
            default: return L10n.t("App");
        }
    }

    /** A group's name over its first section on the home page. */
    static Label label(Context context, int group) {
        Label label = new Label(context, group);
        label.setKey(LABEL_KEY + group);
        label.setTitle(title(group));
        return label;
    }

    /** A group's name: not a button, read as a heading, and not part of any card. */
    static final class Label extends Preference {
        final int group;

        Label(Context context, int group) {
            super(context);
            this.group = group;
            // A section title's look, without being a section.
            setLayoutResource(new PreferenceCategory(context).getLayoutResource());
            setPersistent(false);
            setSelectable(false);
        }

        @Override
        protected void onBindView(View view) {
            super.onBindView(view);
            view.setAccessibilityHeading(true);
            ScreenColors.current().paintGroupLabel(view);
        }
    }
}
