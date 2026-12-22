/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.extension.facebook.misc;

import android.app.Activity;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.os.Bundle;

/**
 * An activity that starts screens the way Facebook's do. FbFragmentActivity hands every
 * {@code startActivity} to its delegate (589 LX/06dZ;, 591 LX/06Up;), whose
 * {@code startActivityForResult} catches Android's "no such screen", reports it to Meta and returns.
 */
public class FacebooksScreen extends Activity {
    @Override
    public void startActivityForResult(Intent intent, int requestCode, Bundle options) {
        try {
            super.startActivityForResult(intent, requestCode, options);
        } catch (ActivityNotFoundException kept) {
            // Facebook's own catch, which nothing after it hears about.
        }
    }
}
