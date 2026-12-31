/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.extension.facebook.theme;

import android.view.ContextThemeWrapper;
import android.widget.TextView;

import org.robolectric.RuntimeEnvironment;

/** Fix dark text in dark mode's picker row, asked from tests in other packages. */
public final class PickerTextForTests {
    private PickerTextForTests() {
    }

    /** Whether a picker's dark row comes back light while Facebook says it's dark. */
    public static boolean turnsLight() {
        DarkMode.answer(true);
        TextView row = new TextView(new ContextThemeWrapper(RuntimeEnvironment.getApplication(),
                android.R.style.Theme_Material_Light_NoActionBar));
        row.setTag(row.getTextColors());
        PickerText.closedRow(row, null);
        return PickerText.isLight(row.getCurrentTextColor());
    }
}
