/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.extension.facebook.misc;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertThrows;
import static org.robolectric.Shadows.shadowOf;

import android.app.Activity;
import android.app.Application;
import android.content.ActivityNotFoundException;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ActivityInfo;
import android.content.pm.ResolveInfo;
import android.net.Uri;
import android.view.ContextThemeWrapper;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;
import org.robolectric.shadows.ShadowActivity;

/** A screen that isn't on the phone is heard about, from Facebook's own activities too (#743). */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = {28, 34})
public class OpenScreenTest {
    private static final Intent PAGE = new Intent(Intent.ACTION_VIEW, Uri.parse("https://example.org/page"));

    private Application app;
    private Activity facebooks;

    @Before
    public void setUp() {
        app = RuntimeEnvironment.getApplication();
        facebooks = Robolectric.buildActivity(FacebooksScreen.class).setup().get();
        shadowOf(app).checkActivities(true);
    }

    @After
    public void tearDown() {
        shadowOf(app).checkActivities(false);
    }

    @Test
    public void aMissingScreenIsHeardAboutFromFacebooksActivities() {
        // Facebook's own start says nothing, which is why this class is here.
        facebooks.startActivity(PAGE);

        assertThrows(ActivityNotFoundException.class, () -> OpenScreen.start(facebooks, PAGE));
        // A row's or a dialog's context is a theme around the activity.
        Context themed = new ContextThemeWrapper(facebooks, android.R.style.Theme_Material);
        assertThrows(ActivityNotFoundException.class, () -> OpenScreen.start(themed, PAGE));
        assertThrows(ActivityNotFoundException.class,
                () -> OpenScreen.start(app, new Intent(PAGE).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)));
    }

    @Test
    public void aScreenThatIsThereOpensOnceAndAsksForNoAnswer() {
        ResolveInfo browser = new ResolveInfo();
        browser.activityInfo = new ActivityInfo();
        browser.activityInfo.packageName = "com.android.chrome";
        browser.activityInfo.name = "com.android.chrome.Main";
        shadowOf(app.getPackageManager()).addResolveInfoForIntent(PAGE, browser);

        OpenScreen.start(facebooks, PAGE);

        ShadowActivity.IntentForResult started = shadowOf(facebooks).getNextStartedActivityForResult();
        assertNotNull("nothing opened", started);
        assertEquals(PAGE.getData(), started.intent.getData());
        assertEquals("it asked for an answer nobody reads", -1, started.requestCode);
        assertEquals(null, shadowOf(facebooks).getNextStartedActivityForResult());
    }
}
