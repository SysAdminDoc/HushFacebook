/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.extension.facebook.misc;

import android.content.Context;
import android.content.SharedPreferences;

import org.robolectric.RuntimeEnvironment;

import java.util.function.Supplier;

import app.morphe.extension.facebook.stories.StorySeenForTests;

/** Signs Facebook accounts in and out for tests of the lists each account keeps. */
public final class ViewerAccountForTests {
    /** Two accounts. A real id is as long. */
    public static final String FIRST = "100000000000001";
    public static final String SECOND = "100000000000002";

    private static volatile Supplier<Object> facebook = () -> null;
    private static int looks;

    private ViewerAccountForTests() {
    }

    /** A build with Facebook's lookup, on a phone where no account was ever seen, and nobody known yet. */
    public static void install() {
        ViewerAccount.restartForTests();
        accounts().edit().clear().commit();
        looks = 0;
        facebook = () -> null;
        ViewerAccount.lookupForTests = context -> {
            looks++;
            return facebook.get();
        };
    }

    /** What Facebook's lookup does from here on. Nothing asks it again yet. */
    static void facebookAnswers(Supplier<Object> answer) {
        facebook = answer;
    }

    /** The account with the id [user] is signed in, and the screens that come and go with that have. */
    public static void signIn(String user) {
        Object session = new StorySeenForTests.Session(user);
        facebook = () -> session;
        ViewerAccount.screenChanged();
    }

    /** Nobody is signed in, which Facebook answers with a session of its own. */
    public static void signOut() {
        signIn("0");
    }

    /** Facebook's process ends and starts again, with nobody known until it says who's signed in. */
    public static void restart() {
        facebook = () -> null;
        ViewerAccount.restartForTests();
    }

    /** The ending of the signed-in account's file names, or null when nobody is known. */
    public static String ending() {
        return ViewerAccount.current();
    }

    /** How many times Facebook was asked. */
    static int looks() {
        return looks;
    }

    static SharedPreferences accounts() {
        return RuntimeEnvironment.getApplication().getSharedPreferences(ViewerAccount.FILE, Context.MODE_PRIVATE);
    }

    /** Back to a build without the lookup, as every other test has it. */
    public static void forget() {
        ViewerAccount.lookupForTests = null;
        facebook = () -> null;
        ViewerAccount.restartForTests();
        accounts().edit().clear().commit();
    }
}
