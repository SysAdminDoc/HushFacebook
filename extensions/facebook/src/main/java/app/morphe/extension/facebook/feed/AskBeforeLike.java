/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.extension.facebook.feed;

import android.app.Activity;
import android.app.AlertDialog;
import android.app.Dialog;
import android.content.Context;
import android.content.ContextWrapper;
import android.view.MotionEvent;
import android.view.View;

import androidx.annotation.Nullable;

import java.lang.ref.WeakReference;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import app.morphe.extension.facebook.chats.MessengerHandoff;
import app.morphe.extension.facebook.reels.PostTextSelect;
import app.morphe.extension.facebook.settings.FamilyNames;
import app.morphe.extension.facebook.settings.Settings;
import app.morphe.extension.shared.L10n;
import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.diagnostics.HookStatus;
import app.morphe.extension.shared.settings.BooleanSetting;

/**
 * Asks "Like or unlike this post?" before a tap on Like goes through (#437, #443), "Follow or
 * unfollow this account?" before a tap on Follow (#477), and "React to this story?" before a tap on
 * a story's reaction (#502). The hook sits first in each of Facebook's Like handlers: the feed
 * footer's four, the Reels sidebar's Like and a comment's two (the comment list's and the one drawn
 * inline under a feed post). It sits first in four Follow handlers too: a reel's author row, a
 * collaborator reel's author row, the Follow link beside a poster's name and a post attachment's
 * Follow button. And in the story viewer's two reaction handlers: the reaction bar's, which the
 * reply bar, its long press, the suggested footer and a swipe up all send through, and the single
 * reaction button's. It hands over the handler's own descriptor and arguments, and while the switch
 * for that kind is on, the handler returns without liking, following or reacting and a question goes
 * up. Continue runs the same handler again with the same arguments, which this time passes, so the
 * like, follow or reaction is Facebook's own. Cancel, Back or a tap outside leaves it untouched.
 *
 * <p>A story keeps playing under a plain dialog, so the story question pauses it the way Facebook
 * pauses a story for its own dialogs, under their reason, and lets it play again as the question
 * goes. The patch fills in the three stubs that reach the story viewer's pauser.
 *
 * <p>The buttons at the top of a profile or Page all go through one handler (#564). There, Follow
 * and a Page's Like ask, and Add friend asks only while a request can go out, which a fourth stub
 * the patch fills reads the way Facebook does. Every other button there goes through untouched.
 *
 * <p>One question is up at a time; a tap that comes while it's showing over the same screen is held
 * without a second one. Off, paused, before the settings are ready, with no screen to ask on, or
 * when anything here fails, the tap is Facebook's own.
 */
public final class AskBeforeLike {
    /** The feed footer built as a litho component. */
    public static final int POST_FOOTER = 0;
    /** The feed footer built from UFI plugins. */
    public static final int POST_PLUGIN = 1;
    /** The Like in a reel's sidebar. */
    public static final int REEL = 2;
    /** The Like under a comment. */
    public static final int COMMENT = 3;
    /** The UFI plugin footer's like sender, reached from its touch and click handlers. */
    public static final int POST_TOUCH = 4;
    /**
     * The litho feed footer's click lambda, which calls {@link #POST_FOOTER}'s handler and then
     * paints the button liked, so holding the handler alone left the button showing a like.
     */
    public static final int POST_CLICK = 5;
    /** The Like in the comment actions drawn inline under a feed post, a span that hands over the tapped view. */
    public static final int COMMENT_INLINE = 6;
    /** The Follow on a reel's author row, which takes the tapped view. */
    public static final int REEL_FOLLOW = 7;
    /**
     * The Follow on a collaborator reel's author row, written into its component's event dispatcher,
     * which takes the event handler and the click event holding the view.
     */
    public static final int REEL_COLLAB_FOLLOW = 8;
    /** The Follow link beside a poster's name, a span that hands over the tapped view. */
    public static final int POST_FOLLOW = 9;
    /** The Follow button on a post's attachment, a click listener's onClick. */
    public static final int POST_ATTACHMENT_FOLLOW = 10;
    /**
     * The story viewer's reaction bar handler, which the reply bar, its long press, the suggested
     * footer, a swipe up and the single reaction button all send a reaction through.
     */
    public static final int STORY_REACTION = 11;
    /** The single reaction button's own click, a merged lambda's arm that sends the reaction straight away. */
    public static final int STORY_SINGLE_REACTION = 12;
    /**
     * A reaction picked on the sheet a held comment opens (#443), a merged lambda's arm that keeps
     * the screen in a field of its own.
     */
    public static final int COMMENT_REACTION = 13;
    /**
     * A tap on a button at the top of a profile or Page (#564): one static handler takes them all,
     * with the action's type as its first string. Only Add friend, Follow and a Page's Like ask.
     */
    public static final int PROFILE_ACTION = 14;

    private static final String[] KINDS = {"post footer like", "post plugin footer like", "reel like", "comment like",
            "post footer touch like", "post footer click like", "inline comment like", "reel follow", "collaborator reel follow",
            "post header follow", "post attachment follow", "story reaction", "story single reaction", "comment reaction",
            "profile action"};
    /** The profile header's types that ask: Add friend, Follow (Subscribe in some languages) and a Page's Like. */
    static final String FRIEND = "FRIEND";
    static final String FOLLOWING_STATUS = "FOLLOWING_STATUS";
    static final String LIKE = "LIKE";
    /** The friendship status under which FRIEND sends a request rather than opening a sheet. */
    static final String CAN_REQUEST = "CAN_REQUEST";
    private static final int CONTEXT_DEPTH = 10;
    static final String ASKED = "asked before a like";
    static final String ASKED_FOLLOW = "asked before a follow";
    static final String ASKED_STORY = "asked before a story reaction";
    static final String HELD = "held a tap while asking";

    /** What {@link #storyPauserOf} answers before the patch fills it, for tests: itself when handed it. */
    @Nullable
    static Object pauserForTests;
    /** Pauses less resumes, counted by the stubs before the patch fills them, for tests. */
    static int pausedForTests;
    /** The action {@link #friendshipOf} answers {@link #friendshipForTests} for before the patch fills it, for tests. */
    @Nullable
    static Object friendForTests;
    @Nullable
    static String friendshipForTests;

    /** Each handler the hooks name, found once. */
    private static final Map<String, Method> HANDLERS = new ConcurrentHashMap<>();

    /** True while Continue runs a handler again, so its hook lets it through. Main thread only. */
    private static boolean replaying;

    @Nullable
    private static WeakReference<Dialog> open;

    private AskBeforeLike() {
    }

    /**
     * First thing in a Like handler of [kind], named by its [descriptor] (Lowner;->name(params)ret)
     * and called with [call]: the instance first, null for a static, then each argument. True holds
     * the tap back while the question is up; false lets Facebook like as it always does. Never
     * throws.
     */
    public static boolean hold(int kind, String descriptor, Object[] call) {
        try {
            HookStatus.invoked(FamilyNames.ASK_BEFORE_LIKE);
            if (replaying || !Utils.settingsReady()) return false;
            // Message is independent of the confirmation switch. Some profile taps skip the chats gate (#614).
            if (kind == PROFILE_ACTION && Settings.OPEN_CHATS_IN_MESSENGER.get()
                    && "MESSAGE".equals(profileType(descriptor, call))) {
                return openProfileChat(call);
            }
            BooleanSetting setting = settingOf(kind);
            if (setting == null || !setting.get()) return false;
            String type = kind == PROFILE_ACTION ? profileAsk(descriptor, call) : null;
            if (kind == PROFILE_ACTION && type == null) return false;
            Context screen = screenOf(call);
            Dialog up = open == null ? null : open.get();
            if (showingOver(up, screen)) {
                HookStatus.counted(FamilyNames.ASK_BEFORE_LIKE, HELD);
                return true;
            }
            Dialog question = ask(screen, kind, type, descriptor, call);
            if (question == null) {
                Logger.printDebug(() -> "Ask before a like: no screen to ask on, the " + KINDS[kind] + " goes through");
                return false;
            }
            open = new WeakReference<>(question);
            HookStatus.counted(FamilyNames.ASK_BEFORE_LIKE, story(kind) ? ASKED_STORY : follows(kind) ? ASKED_FOLLOW : ASKED);
            Logger.printDebug(() -> "Ask before a like: asked before a " + KINDS[kind]);
            return true;
        } catch (Throwable failure) {
            HookStatus.threw(FamilyNames.ASK_BEFORE_LIKE, "ask before a like", failure);
            return false;
        }
    }

    @Nullable
    private static BooleanSetting settingOf(int kind) {
        switch (kind) {
            case POST_FOOTER:
            case POST_PLUGIN:
            case POST_TOUCH:
            case POST_CLICK:
                return Settings.ASK_BEFORE_LIKING_POSTS;
            case REEL:
                return Settings.ASK_BEFORE_LIKING_REELS;
            case COMMENT:
            case COMMENT_INLINE:
            case COMMENT_REACTION:
                return Settings.ASK_BEFORE_LIKING_COMMENTS;
            case REEL_FOLLOW:
            case REEL_COLLAB_FOLLOW:
                return Settings.ASK_BEFORE_FOLLOWING_REELS;
            case POST_FOLLOW:
            case POST_ATTACHMENT_FOLLOW:
                return Settings.ASK_BEFORE_FOLLOWING_POSTS;
            case STORY_REACTION:
            case STORY_SINGLE_REACTION:
                return Settings.ASK_BEFORE_REACTING_TO_STORIES;
            case PROFILE_ACTION:
                return Settings.ASK_BEFORE_FOLLOWING_PROFILES;
            default:
                return null;
        }
    }

    /** Whether [kind] is a Follow handler's, the profile header's included. */
    static boolean follows(int kind) {
        return (kind >= REEL_FOLLOW && kind <= POST_ATTACHMENT_FOLLOW) || kind == PROFILE_ACTION;
    }

    /** Only the first String parameter names the action. Other strings can mention Message too. */
    @Nullable
    private static Object profileType(String descriptor, Object[] call) throws ReflectiveOperationException {
        Class<?>[] parameters = handler(descriptor).getParameterTypes();
        for (int index = 0; index < parameters.length && index + 1 < call.length; index++) {
            if (parameters[index] == String.class) return call[index + 1];
        }
        return null;
    }

    /** The third argument is the profile details on 589. Never guess a recipient from a thread key. */
    private static boolean openProfileChat(Object[] call) throws IllegalAccessException {
        if (call.length < 4 || !(call[1] instanceof View) || call[3] == null) return false;
        Object id;
        try {
            id = call[3].getClass().getField("profileId").get(call[3]);
        } catch (NoSuchFieldException missing) {
            return false;
        }
        if (!(id instanceof String) || !((String) id).matches("[1-9][0-9]{3,18}")) return false;
        return MessengerHandoff.openProfileChat(((View) call[1]).getContext(), (String) id);
    }

    @Nullable
    static String profileAsk(String descriptor, Object[] call) throws ReflectiveOperationException {
        Object type = profileType(descriptor, call);
        if (FOLLOWING_STATUS.equals(type) || LIKE.equals(type)) return (String) type;
        if (FRIEND.equals(type) && CAN_REQUEST.equals(friendship(call))) return FRIEND;
        return null;
    }

    /** The friendship status the first value of [call] that {@link #friendshipOf} reads one from has, else null. */
    @Nullable
    private static String friendship(Object[] call) {
        for (Object value : call) {
            String status = value == null ? null : friendshipOf(value);
            if (status != null) return status;
        }
        return null;
    }

    /**
     * Filled in by the patch: the name of the friendship status [action] reads, the way the profile
     * header's FRIEND arm reads it, when [action] is the header's action, else null. Answers
     * {@link #friendshipForTests} for {@link #friendForTests} until filled.
     */
    @Nullable
    public static String friendshipOf(Object action) {
        return action == friendForTests ? friendshipForTests : null;
    }

    /** Whether [kind] is a story reaction handler's. */
    static boolean story(int kind) {
        return kind == STORY_REACTION || kind == STORY_SINGLE_REACTION;
    }

    private static String questionOf(Context context, int kind, @Nullable String type) {
        if (FRIEND.equals(type)) return L10n.t(context, "Send a friend request?");
        if (LIKE.equals(type)) return L10n.t(context, "Like or unlike this Page?");
        if (story(kind)) return L10n.t(context, "React to this story?");
        if (kind == COMMENT_REACTION) return L10n.t(context, "React to this comment?");
        if (follows(kind)) return L10n.t(context, "Follow or unfollow this account?");
        if (kind == REEL) return L10n.t(context, "Like or unlike this reel?");
        if (kind == COMMENT || kind == COMMENT_INLINE) return L10n.t(context, "Like or unlike this comment?");
        return L10n.t(context, "Like or unlike this post?");
    }

    /**
     * The screen the tap came from: the context of the first view in [call], else its first
     * context, else the first screen one of its values keeps in a field (the plugin footer's sender
     * takes no view, only a component context holding one, and the click lambda and the
     * collaborator reel's dispatcher take a click event holding the view), else the first one an
     * app object in such a field keeps (a reel's comment sheet sender keeps its screen in Litho's
     * component context, #443).
     */
    @Nullable
    static Context screenOf(Object[] call) throws IllegalAccessException {
        for (Object value : call) {
            if (value instanceof View) return ((View) value).getContext();
        }
        for (Object value : call) {
            if (value instanceof Context) return (Context) value;
        }
        for (Object value : call) {
            Context kept = screenKeptIn(value);
            if (kept != null) return kept;
        }
        for (Object value : call) {
            for (Object inner : appObjectsIn(value)) {
                Context kept = screenKeptIn(inner);
                if (kept != null) return kept;
            }
        }
        return null;
    }

    /** The objects [value] keeps in instance fields typed as one of the app's own classes. */
    private static List<Object> appObjectsIn(@Nullable Object value) throws IllegalAccessException {
        List<Object> found = new ArrayList<>();
        if (value == null) return found;
        for (Class<?> type = value.getClass(); type != null && type != Object.class; type = type.getSuperclass()) {
            for (Field field : type.getDeclaredFields()) {
                if (Modifier.isStatic(field.getModifiers())) continue;
                Class<?> kind = field.getType();
                if (kind.isPrimitive() || kind.isArray() || kind == Object.class || Context.class.isAssignableFrom(kind)
                        || View.class.isAssignableFrom(kind) || platform(kind.getName())) continue;
                field.setAccessible(true);
                Object kept = field.get(value);
                if (kept != null) found.add(kept);
            }
        }
        return found;
    }

    private static boolean platform(String name) {
        return name.startsWith("java.") || name.startsWith("javax.") || name.startsWith("android.")
                || name.startsWith("androidx.") || name.startsWith("kotlin.") || name.startsWith("dalvik.");
    }

    /**
     * A context [value] keeps in an instance field, of its class or one above, that leads to an
     * activity: the field's own, or the context of a view it keeps. A merged lambda types its fields
     * Object, so those are read too.
     */
    @Nullable
    private static Context screenKeptIn(@Nullable Object value) throws IllegalAccessException {
        if (value == null) return null;
        for (Class<?> type = value.getClass(); type != null && type != Object.class; type = type.getSuperclass()) {
            for (Field field : type.getDeclaredFields()) {
                if (Modifier.isStatic(field.getModifiers())) continue;
                Class<?> kind = field.getType();
                if (kind != Object.class && !Context.class.isAssignableFrom(kind) && !View.class.isAssignableFrom(kind)) continue;
                field.setAccessible(true);
                Object kept = field.get(value);
                Context context = kept instanceof View ? ((View) kept).getContext() : kept instanceof Context ? (Context) kept : null;
                if (context != null && activityOf(context) != null) return context;
            }
        }
        return null;
    }

    /**
     * [call] as Continue runs it again later, with a copy of any touch in it: Facebook recycles its
     * own once the touch is handled, and 590's plugin footer sender takes one.
     */
    static Object[] keptForLater(Object[] call) {
        Object[] held = call.clone();
        for (int at = 0; at < held.length; at++) {
            if (held[at] instanceof MotionEvent) held[at] = MotionEvent.obtain((MotionEvent) held[at]);
        }
        return held;
    }

    @Nullable
    private static AlertDialog ask(@Nullable Context screen, int kind, @Nullable String type, String descriptor, Object[] call) {
        Activity activity = activityOf(screen);
        if (activity == null || activity.isFinishing() || activity.isDestroyed()) return null;
        Object[] held = keptForLater(call);
        AlertDialog question = new AlertDialog.Builder(activity, PostTextSelect.dark(activity)
                ? android.R.style.Theme_DeviceDefault_Dialog_Alert
                : android.R.style.Theme_DeviceDefault_Light_Dialog_Alert)
                .setMessage(questionOf(activity, kind, type))
                .setPositiveButton(L10n.t(activity, "Continue"), (shown, which) -> again(kind, descriptor, held))
                .setNegativeButton(L10n.t(activity, "Cancel"), null)
                .create();
        Object pauser = story(kind) ? storyPauser(call) : null;
        boolean paused = pauser != null && holdStory(pauser);
        if (story(kind) && !paused) Logger.printDebug(() -> "Ask before a like: the story plays on under the question");
        question.setOnDismissListener(gone -> {
            forget(question);
            if (paused) letStoryPlay(pauser);
        });
        try {
            question.show();
        } catch (RuntimeException failure) {
            if (paused) letStoryPlay(pauser);
            throw failure;
        }
        return question;
    }

    /**
     * The story viewer's pauser for a story reaction's [call]: the first of its values, or of the
     * values one keeps in an instance field, that {@link #storyPauserOf} leads to one from. Both
     * reaction handlers keep the story viewer's environment in a field. Null when none does or the
     * search fails, and the question goes up over a playing story.
     */
    @Nullable
    static Object storyPauser(Object[] call) {
        try {
            for (Object value : call) {
                Object pauser = value == null ? null : storyPauserOf(value);
                if (pauser != null) return pauser;
            }
            for (Object value : call) {
                if (value == null) continue;
                for (Class<?> type = value.getClass(); type != null && type != Object.class && !framework(type);
                        type = type.getSuperclass()) {
                    for (Field field : type.getDeclaredFields()) {
                        if (Modifier.isStatic(field.getModifiers()) || field.getType().isPrimitive()) continue;
                        field.setAccessible(true);
                        Object kept = field.get(value);
                        Object pauser = kept == null ? null : storyPauserOf(kept);
                        if (pauser != null) return pauser;
                    }
                }
            }
        } catch (Throwable failure) {
            HookStatus.threw(FamilyNames.ASK_BEFORE_LIKE, "story pauser", failure);
        }
        return null;
    }

    /** Whether [type] is Android's or Java's own, whose fields keep nothing of the story viewer's. */
    private static boolean framework(Class<?> type) {
        String name = type.getName();
        return name.startsWith("android.") || name.startsWith("java.") || name.startsWith("androidx.");
    }

    /** Pauses the story [pauser] belongs to. False when the pause failed, so nothing waits to resume. Never throws. */
    private static boolean holdStory(Object pauser) {
        try {
            pauseStory(pauser);
            return true;
        } catch (Throwable failure) {
            HookStatus.threw(FamilyNames.ASK_BEFORE_LIKE, "story pause while asking", failure);
            return false;
        }
    }

    /** Lets the story [pauser] belongs to play again. Never throws. */
    private static void letStoryPlay(Object pauser) {
        try {
            resumeStory(pauser);
        } catch (Throwable failure) {
            HookStatus.threw(FamilyNames.ASK_BEFORE_LIKE, "story play after asking", failure);
        }
    }

    /**
     * Filled in by the patch: the story viewer's pauser when [environment] is the story viewer's
     * environment, else null. Answers [environment] itself when it's {@link #pauserForTests} until
     * filled.
     */
    @Nullable
    public static Object storyPauserOf(Object environment) {
        return environment == pauserForTests ? environment : null;
    }

    /** Filled in by the patch: Facebook's pause, under the reason it pauses a story for its own dialogs. */
    public static void pauseStory(Object pauser) {
        pausedForTests++;
    }

    /** Filled in by the patch: Facebook's resume from that reason. */
    public static void resumeStory(Object pauser) {
        pausedForTests--;
    }

    /** Runs the held handler again, which its hook lets through this time. Never throws. */
    static void again(int kind, String descriptor, Object[] call) {
        replaying = true;
        try {
            handler(descriptor).invoke(call[0], Arrays.copyOfRange(call, 1, call.length));
            Logger.printDebug(() -> "Ask before a like: the " + KINDS[kind] + " went through");
        } catch (Throwable failure) {
            HookStatus.threw(FamilyNames.ASK_BEFORE_LIKE,
                    story(kind) ? "reaction after asking" : follows(kind) ? "follow after asking" : "like after asking", failure);
        } finally {
            replaying = false;
        }
    }

    private static void forget(Dialog gone) {
        Dialog up = open == null ? null : open.get();
        if (up == null || up == gone) open = null;
    }

    /** Whether [question] is still up over the screen [from] belongs to. */
    private static boolean showingOver(@Nullable Dialog question, @Nullable Context from) {
        if (question == null || !question.isShowing()) return false;
        Activity activity = activityOf(question.getContext());
        return activity != null && activity == activityOf(from) && !activity.isFinishing() && !activity.isDestroyed();
    }

    /** The handler [descriptor] names, as Lowner;->name(params)ret, found once and kept. */
    static Method handler(String descriptor) throws ReflectiveOperationException {
        Method known = HANDLERS.get(descriptor);
        if (known != null) return known;
        int arrow = descriptor.indexOf("->");
        int start = descriptor.indexOf('(', arrow);
        int end = descriptor.indexOf(')', start);
        if (arrow < 0 || start < 0 || end < 0) throw new NoSuchMethodException(descriptor);
        List<Class<?>> parameters = new ArrayList<>();
        for (int at = start + 1; at < end; ) {
            int last = at;
            while (descriptor.charAt(last) == '[') last++;
            if (descriptor.charAt(last) == 'L') last = descriptor.indexOf(';', last);
            parameters.add(type(descriptor.substring(at, last + 1)));
            at = last + 1;
        }
        Method found = type(descriptor.substring(0, arrow))
                .getDeclaredMethod(descriptor.substring(arrow + 2, start), parameters.toArray(new Class<?>[0]));
        found.setAccessible(true);
        HANDLERS.put(descriptor, found);
        return found;
    }

    /** The class a dex type descriptor names. */
    static Class<?> type(String name) throws ClassNotFoundException {
        switch (name) {
            case "Z": return boolean.class;
            case "B": return byte.class;
            case "C": return char.class;
            case "S": return short.class;
            case "I": return int.class;
            case "J": return long.class;
            case "F": return float.class;
            case "D": return double.class;
            default:
                String binary = name.startsWith("[") ? name : name.substring(1, name.length() - 1);
                return Class.forName(binary.replace('/', '.'), false, AskBeforeLike.class.getClassLoader());
        }
    }

    @Nullable
    private static Activity activityOf(@Nullable Context context) {
        for (int depth = 0; context != null && depth < CONTEXT_DEPTH; depth++) {
            if (context instanceof Activity) return (Activity) context;
            if (!(context instanceof ContextWrapper)) return null;
            context = ((ContextWrapper) context).getBaseContext();
        }
        return null;
    }
}
