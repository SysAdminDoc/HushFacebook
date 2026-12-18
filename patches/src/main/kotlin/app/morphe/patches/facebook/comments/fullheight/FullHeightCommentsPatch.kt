/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.patches.facebook.comments.fullheight

import app.morphe.patcher.StringComparisonType
import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.extensions.InstructionExtensions.addInstructionsWithLabels
import app.morphe.patcher.extensions.InstructionExtensions.getInstruction
import app.morphe.patcher.patch.BytecodePatchContext
import app.morphe.patcher.patch.PatchException
import app.morphe.patcher.patch.patch
import app.morphe.patcher.util.proxy.mutableTypes.MutableMethod
import app.morphe.patcher.util.smali.ExternalLabel
import app.morphe.patches.facebook.ads.sponsoredprofile.SPONSORED_DATA_FIELD
import app.morphe.patches.facebook.ads.sponsoredprofile.SPONSORED_DATA_TYPE
import app.morphe.patches.facebook.comments.summaries.descriptor
import app.morphe.patches.facebook.feed.GRAPHQL_STORY
import app.morphe.patches.facebook.feed.aidetected.EXTENSION_CLASSES
import app.morphe.patches.facebook.feed.isStringTable
import app.morphe.patches.facebook.feed.methodsHolding
import app.morphe.patches.facebook.feed.methodsNaming
import app.morphe.patches.facebook.feed.namesString
import app.morphe.patches.facebook.feed.resolveStatic
import app.morphe.patches.facebook.feed.storyModelAccessors
import app.morphe.patches.facebook.feed.tableStringAt
import app.morphe.patches.facebook.media.taptoplay.hookTouches
import app.morphe.patches.facebook.misc.extension.EXTENSION_PACKAGE
import app.morphe.patches.facebook.misc.extension.enableStatus
import app.morphe.patches.facebook.misc.extension.facebookExtensionPatch
import app.morphe.patches.facebook.misc.extension.freeLocalsAt
import app.morphe.patches.facebook.misc.extension.localRegisterCount
import app.morphe.patches.facebook.misc.extension.parameterRegisterNumber
import app.morphe.patches.facebook.misc.extension.requireParameterIntact
import app.morphe.patches.facebook.misc.extension.requireStatusMethod
import app.morphe.patches.facebook.misc.extension.requireThisIntact
import app.morphe.patches.facebook.misc.settings.settingsPatch
import app.morphe.patches.shared.compat.AppCompatibilities
import app.morphe.util.ControlFlow
import app.morphe.util.RegisterLiveness
import app.morphe.util.executeBytecode
import app.morphe.util.namedRegisters
import com.android.tools.smali.dexlib2.AccessFlags
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.iface.ClassDef
import com.android.tools.smali.dexlib2.iface.Method
import com.android.tools.smali.dexlib2.iface.instruction.FiveRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.Instruction
import com.android.tools.smali.dexlib2.iface.instruction.NarrowLiteralInstruction
import com.android.tools.smali.dexlib2.iface.instruction.OneRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.ReferenceInstruction
import com.android.tools.smali.dexlib2.iface.instruction.TwoRegisterInstruction
import com.android.tools.smali.dexlib2.iface.reference.FieldReference
import com.android.tools.smali.dexlib2.iface.reference.MethodReference
import com.android.tools.smali.dexlib2.iface.reference.StringReference
import com.android.tools.smali.dexlib2.iface.reference.TypeReference

private const val PATCH = "Open comments at full height"

/**
 * The comment sheet's parameters, a kept class. The one constructor taking a float takes the
 * share of the screen's height the sheet opens to.
 */
internal const val POPOVER_PARAMS = "Lcom/facebook/ufiservices/flyout/params/PopoverParams;"

/** The kept factory building the Intent of Facebook's split-screen comments, the video above the sheet. */
internal const val SPLIT_SCREEN_FACTORY = "Lcom/facebook/feedback/splitscreen/SplitScreenFeedbackContainerFragmentFactory;"

/** The surface name the reel viewer's footer logs, held by the classes of two split-screen launchers. */
internal const val REEL_FOOTER = "fb_shorts_viewer_footer"

/** The reason the feed's split-screen launcher logs when the post's view has no size yet, held by its class. */
internal const val UNIT_NOT_MEASURED = "unit_view_not_measured"

/** The reason the two watch-and-comment launchers log when they don't open the split screen. */
internal const val NOT_ENTERED = "split_screen_not_entered"

/** The kept launcher of Facebook's video split screen, which shrinks a reel into the top of the screen above the comments. */
internal const val VIDEO_SPLIT_SCREEN = "Lcom/facebook/video/platform/splitscreen/launcher/SplitScreenLauncher;"

/** The kept base of what [VIDEO_SPLIT_SCREEN] shows under the video, the comments among them. */
internal const val SPLIT_SCREEN_VIEW = "Lcom/facebook/video/platform/splitscreen/viewprovider/BaseSplitScreenViewProvider;"

private const val FUNCTION0 = "Lkotlin/jvm/functions/Function0;"

private const val INTENT = "Landroid/content/Intent;"

/** What a reel description's tap logs when it opens the comments of a feed video's reel, held by its click handler. */
internal const val DESCRIPTION_TAP = "mfc_description_tap"

/**
 * What the same click handler hands the split screen it tries first. The comment flyout it falls back to
 * holds [DESCRIPTION_TAP] too, so this tells the handler apart.
 */
internal const val DESCRIPTION_SPLIT = "mfc_caption"

/** The kept class of Facebook's server gates. */
internal const val MOBILE_CONFIG = "Lcom/facebook/mobileconfig/factory/MobileConfigUnsafeContext;"

/** Facebook's popover fragment, a kept class: its configuration change asks whether it fills the screen. */
internal const val SIMPLE_POPOVER = "Lcom/facebook/widget/popover/SimplePopoverFragment;"

/** The comment sheet's popover fragment, a kept class, holding the share of the screen's height it opens to. */
internal const val UFI_POPOVER = "Lcom/facebook/ufiservices/flyout/fragment/SimpleUFIPopoverFragment;"

/** The trace Facebook's comments helper opens while it sets up a comment sheet's views, held by that method. */
internal const val SET_COMMENT_VIEWS = "ComponentsCommentsHelper.setCommentViews"

internal const val FIND_VIEW = "Landroid/view/View;->findViewById(I)Landroid/view/View;"

/** The comment sheet's arguments, a kept class, which the comments helper's view setup is handed. */
internal const val FEEDBACK_PARAMS = "Lcom/facebook/ufiservices/flyout/params/FeedbackParams;"

/** What [FEEDBACK_PARAMS]'s toString prints before whether the sheet is a watch-and-comment one. */
internal const val WATCH_AND_COMMENT = ", isWatchAndCommentSurface="

internal const val FULL_HEIGHT_COMMENTS = "$EXTENSION_PACKAGE/comments/FullHeightComments;"
internal const val SHEET_HEIGHT = "$FULL_HEIGHT_COMMENTS->sheetHeight(F)F"
internal const val SKIP_SPLIT_SCREEN = "$FULL_HEIGHT_COMMENTS->skipSplitScreen()Z"
internal const val DESCRIPTION_OPENS_COMMENTS = "$FULL_HEIGHT_COMMENTS->descriptionOpensComments(Z)Z"
internal const val FILLS_SCREEN = "$FULL_HEIGHT_COMMENTS->fillsScreen(F)Z"
internal const val WATCH_HEADER = "$FULL_HEIGHT_COMMENTS->watchHeader(Landroid/view/View;IZ)V"
internal const val TAP_THROUGH = "$FULL_HEIGHT_COMMENTS->tapThrough(Landroid/app/Dialog;I)Z"
internal const val SPONSORED_GATE = "$FULL_HEIGHT_COMMENTS->sponsoredGate(Ljava/lang/Object;)Ljava/lang/Object;"
internal const val SPLIT_SCREEN_HOST = "$FULL_HEIGHT_COMMENTS->splitScreenHost(Ljava/lang/String;)Ljava/lang/String;"

/** The reason the split screen's gates log for a surface they keep out, held by each of them. */
internal const val SPLIT_SCREEN_GATE = "Split screen only resizes the Tab and VDD host players; other surfaces stay off"

/** The window a popover fragment sets up, the one parameter of [SIMPLE_POPOVER]'s dialog setup. */
private const val DIALOG = "Landroid/app/Dialog;"

/** What Facebook's own tap-through calls on a part-height sheet over the reel viewer. */
internal const val CANCEL_OUTSIDE = "Landroid/app/Dialog;->setCanceledOnTouchOutside(Z)V"

private const val INT_VALUE = "Ljava/lang/Number;->intValue()I"

/**
 * Open comments at full height (#179).
 *
 * The comment sheet is a popover whose parameters, [POPOVER_PARAMS], carry a share of the screen's
 * height from the one constructor taking a float to the sheet's fragment (583 `PopoverParams.A00`,
 * read into `SimpleUFIPopoverFragment.A02`). One, the default the class builds for itself, makes
 * a phone's sheet full screen; anything less sizes the dialog's window to that share of the
 * screen's height at the bottom. Reels ask for two thirds, and videos and some posts for a share a
 * server value sets. First thing in that constructor, the extension is handed the share and its
 * answer goes back into the same register, so with the switch on a share below one becomes one.
 * Post, video, reel and story comment sheets all build their parameters there.
 *
 * A reel's or a feed video's Comment button first tries Facebook's split screen, the video on top
 * and the comments under it, through five launchers that each answer whether they opened it. Each
 * already answers false when its server gate is off, and the button then opens the regular sheet.
 * Three are found as the boolean methods building [SPLIT_SCREEN_FACTORY]'s Intent in the classes
 * naming [REEL_FOOTER] or holding [UNIT_NOT_MEASURED] (583 `LX/Xv5;->A00`, `LX/XRV;->A00`,
 * `LX/4Uk;->A08`; 586's Android 9 build asks a string table for the footer, `LX/07hI;->A00(I)` from
 * `LX/0gHt;->A00` and `LX/0grM;->A00`), and two as the boolean methods holding [NOT_ENTERED] (583 `LX/Xv4;->A00`,
 * `LX/Xys;->A01`; 587 asks a string table for it). First thing in each, the extension is asked, and a yes answers false.
 *
 * When those say no, the Reels tab's button (587 `LX/0CPs;->A00`) tries a sixth, [VIDEO_SPLIT_SCREEN]'s
 * opener (587 arm64 `A0f`, x86_64 `A0g`), before the regular sheet. It shrinks the reel into the top of
 * the screen and opens the comments under it, and a full-height sheet then covers the shrunken reel a
 * moment later (#501). It's the one instance boolean method of that class taking a [SPLIT_SCREEN_VIEW]
 * and a Function0, and all six of its callers open the regular sheet (`LX/0OoH;->A01`) on a no or
 * hand the no back to a caller that does. It's hooked the same way as the five.
 *
 * Facebook kept ads out of the split screen (#586). Before the video shrinks, the Comment buttons
 * ask one gate (588 arm64 `LX/0QSU;->A07`, from the Reels tab's `LX/0A7e`, feed videos' `LX/09Hg`
 * and the video page's `LX/0Db1`) and the comment bars another of the same shape (`A08`). Each is
 * a static boolean method naming [SPLIT_SCREEN_GATE] and taking the post's story first (589's Android
 * 9 build asks a string table for it, `LX/04sD;->A00` from `LX/0mJZ;->A07` and `A08`), reads the
 * story's `sponsored_data` and checks one pair of server flags for an ad and another for the rest.
 * On the S22 the ad pair was off and the other on, so an ad reel's comments opened in the regular
 * sheet over the reel while every other reel's opened in the split screen. Right after the read the
 * extension is handed what was read, and its answer goes back into the same register: null at
 * Facebook's height, so an ad is checked against the other pair, and what was read otherwise.
 *
 * The same gates check those flags only for some viewers. Each asks its second parameter, the
 * viewer's config (588 `LX/0AHh;`), for an object (`HKq()`, 588 `LX/059m;`) holding the viewer's
 * host name, kept by that object's one constructor taking it first (589's `LX/05iH;` takes a
 * boolean after it), and a static method of that
 * object (588 `A0G`) answers from the Reels tab's flag for FB_SHORTS_IN_WATCH_TAB, from the reel
 * viewer's for UNIFIED_PLAYER_VDD and UNIFIED_PLAYER_VDD_IN_WARION, and no for any other host. A
 * reel swiped to from a long feed video plays in a viewer of its own host, so its comments opened
 * in the regular sheet (#586, the reporter's log: a 286 s video opened by BY_NF_TO_VH_DEEPLINK, then
 * a part-height sheet from surface 24). Right after each null test of that object the extension is
 * handed its host, and a host coming back is put in a new object of the same class in its place,
 * its other arguments read off the old one, so the gate answers for that host instead.
 *
 * A tap on a feed video reel's description (585 `LX/0dPx;->A00`, the click handler of
 * `FbShortsViewerDescriptionComponentSpec`) reads a server gate, and when it's open tries the split
 * screen through one of those launchers (585 `LX/0cvi;->A00`, "mfc_caption"). A no there opens the
 * regular sheet instead of growing the text, so with the switch on "more" opened the comments (#269).
 * The gate is the last boolean [MOBILE_CONFIG] call before the handler loads [DESCRIPTION_TAP] (on the
 * Android 9 build, `LX/0eGm;->A00`, before it asks the string table `LX/0fY4;->A00` for it), its
 * `move-result` followed by an `if-eqz` on the same register that skips to the text's own expansion.
 * Between the two, the extension is handed the gate's answer and its own goes back into the same
 * register, so with the switch on the gate reads closed and the description expands in place.
 *
 * A share of one doesn't always fill the screen: [UFI_POPOVER]'s answer to [SIMPLE_POPOVER]'s
 * "fill the screen?" question (583 `A0F`) can still say no from a screen size against a server
 * value, and the window then opens as a centered box 80% of the screen tall, which on the S22 kept
 * a reel's comments at about two thirds. The question is found as the one no-argument boolean call
 * to [SIMPLE_POPOVER] in its `onConfigurationChanged`, and [UFI_POPOVER]'s override of it reads
 * the share from its one float field. First thing in that override, the extension is handed the
 * share, and a yes answers that the sheet fills the screen, the way Facebook draws a post's comments.
 * 584 has no override: Redex folded it into [SIMPLE_POPOVER]'s own final `A0D`, which answers yes
 * for any other popover and casts itself to [UFI_POPOVER] for the sheet's checks. There the hook
 * goes right after that one cast, the share read off the cast fragment into a free local.
 *
 * A full-screen reel sheet still shows the reel in the sheet's header, a LithoView above the
 * comment list, so the list starts a third of the way down. The header either holds the video or,
 * on the Reels tab, where the sheet is a watch-and-comment one, is a see-through tap area over the
 * reel still playing behind the sheet (the S25 on 583, 2026-10-18: no TextureView in the sheet's
 * window, `isWatchAndCommentSurface=true` in its [FEEDBACK_PARAMS]). The method holding
 * [SET_COMMENT_VIEWS] (583 arm64 `LX/A7c;->A0A(View, View, FeedbackParams)`) finds that header by
 * an id in its first [FIND_VIEW] call on the sheet's views, its first parameter, and is handed the
 * sheet's [FEEDBACK_PARAMS], whose watch-and-comment boolean is the one its toString prints after
 * [WATCH_AND_COMMENT] (583 arm64 `A0l`). First thing in it, the extension is handed those views,
 * that id and that boolean, and hides the header of a watch-and-comment sheet, or one holding a
 * video. A post's header, its reactions, is neither and stays. The same hook tells Pause reels while
 * comments are open (#266) that a sheet opened, whatever the full-height switch says; it pauses the
 * reel through Tap to play's player bridge and plays it on once the sheet's views leave the window.
 *
 * A sheet that stops part way up takes a tap on the reel above it as a tap outside and closes
 * (#315). [SIMPLE_POPOVER]'s dialog setup, its one method taking a dialog and calling
 * [CANCEL_OUTSIDE] (585 `A0D(Dialog)`; on 587 [UFI_POPOVER]'s `A0I(Dialog)` override, reading its
 * own field), already lets those taps through behind a server gate for a
 * part-height comment sheet opened from the reel viewer: it reads the surface the sheet was opened
 * from off an Integer field of [UFI_POPOVER] (585 `A0N`), compares it with 20, and on the gate keeps
 * the sheet on an outside tap and adds FLAG_NOT_TOUCH_MODAL to its window, the last thing it does.
 * Right after that read the extension is handed the dialog and the surface, and a yes, meaning it
 * did the same itself, ends the setup there. A Tap a reel above its comments switch of its own
 * drives it, and with full height on the setup never gets that far.
 *
 * In the default selection with its switches off. Until one is turned on, the only change is that
 * an ad's comments open in the split screen like any other reel's.
 */
@Suppress("unused")
val fullHeightCommentsPatch = patch(
    // The README table check reads this literal; PATCH carries the same text for the messages.
    name = "Open comments at full height",
    description = "Opens the comment sheet at full or half height instead of part way up. Full height fills the " +
        "screen on posts, videos, reels and stories. Half height covers half the screen, and the reel or video " +
        "keeps playing above it. On reels and videos, Comment opens that sheet instead of the split view. " +
        "Other switches pause a reel while its comments are open, let a tap on the reel above a half-open sheet " +
        "play or pause it, and put a magnifier at the top of the comments that searches them for your words. " +
        "All start off. Turn them on in Hushfacebook settings > Comments and writing.",
) {
    category("Comments")
    dependsOn(settingsPatch, facebookExtensionPatch)
    compatibleWith(*AppCompatibilities.facebook())

    executeBytecode {
        // Everything is found before anything changes, so a build missing one part is left as it was.
        requireStatusMethod("fullHeightComments")
        val params = classDefByOrNull(POPOVER_PARAMS) ?: refuse("$POPOVER_PARAMS isn't in this build")
        val sheet = sheetConstructor(params)
        val height = floatRegister(sheet)
        val launchers = splitScreenLaunchers(
            (footerNamers() + holders(UNIT_NOT_MEASURED)).distinctBy { it.type },
            notEnteredNamers(),
        ) + videoSplitScreenOpener(classDefByOrNull(VIDEO_SPLIT_SCREEN) ?: refuse("$VIDEO_SPLIT_SCREEN isn't in this build"))
        val popover = classDefByOrNull(SIMPLE_POPOVER) ?: refuse("$SIMPLE_POPOVER isn't in this build")
        val ufiPopover = classDefByOrNull(UFI_POPOVER) ?: refuse("$UFI_POPOVER isn't in this build")
        val fills = fillsScreenSite(popover, ufiPopover)
        val share = shareField(fills.method)
        val viewHolders = holders(SET_COMMENT_VIEWS)
        val views = commentViewsSetup(viewHolders)
        val header = headerId(views, viewHolders.filter { it.type == views.definingClass }.flatMap { it.methods })
        val feedbackParams = classDefByOrNull(FEEDBACK_PARAMS) ?: refuse("$FEEDBACK_PARAMS isn't in this build")
        val watchAndComment = watchAndCommentField(feedbackParams)
        val tapThrough = tapThroughSite(listOf(popover, ufiPopover))
        val tapTables = holders(DESCRIPTION_TAP).associateBy { it.type }
        val description = descriptionGate(holders(DESCRIPTION_SPLIT)) { call -> tapTables[call.definingClass]?.let { resolveStatic(it, call) } }
        val story = classDefByOrNull(GRAPHQL_STORY) ?: refuse("$GRAPHQL_STORY isn't in this build")
        val sponsoredReads = storyModelAccessors(story, SPONSORED_DATA_FIELD, SPONSORED_DATA_TYPE)
        val sponsored = sponsoredReads.singleOrNull()
            ?: refuse("expected one accessor of $GRAPHQL_STORY's $SPONSORED_DATA_FIELD as $SPONSORED_DATA_TYPE, found ${sponsoredReads.size}")
        val adGates = sponsoredGates(methodsNaming(SPLIT_SCREEN_GATE, ::isStoryGate), sponsored)
        val hostSites = adGates.flatMap { gate -> splitHostSites(gate.method) { classDefByOrNull(it) } }

        // A tap on the reel above a part-height sheet is played or paused from the screen's touch
        // hook, which Tap to play and Keep playing in the background put in too (#731). It checks
        // the screen before it adds anything.
        hookTouches(PATCH, doubleTap = false)
        mutableClassDefBy(POPOVER_PARAMS).methods.single { it.descriptor() == sheet.descriptor() }
            .raiseSheet(height)
        for (launcher in launchers) {
            mutableClassDefBy(launcher.definingClass).methods.single { it.descriptor() == launcher.descriptor() }
                .skipSplitScreen()
        }
        for (gate in adGates) {
            mutableClassDefBy(gate.method.definingClass).methods.single { it.descriptor() == gate.method.descriptor() }
                .splitScreenGate(gate, hostSites.filter { it.method.descriptor() == gate.method.descriptor() })
        }
        mutableClassDefBy(description.method.definingClass).methods.single { it.descriptor() == description.method.descriptor() }
            .keepDescriptionInPlace(description)
        mutableClassDefBy(fills.method.definingClass).methods.single { it.descriptor() == fills.method.descriptor() }
            .fillScreen(fills, share)
        mutableClassDefBy(views.definingClass).methods.single { it.descriptor() == views.descriptor() }
            .watchHeader(header, feedbackParamsRegister(views), watchAndComment)
        mutableClassDefBy(tapThrough.method.definingClass).methods.single { it.descriptor() == tapThrough.method.descriptor() }
            .tapThrough(tapThrough)
        enableStatus("fullHeightComments")
    }
}

private fun refuse(detail: String): Nothing = throw PatchException("$PATCH: $detail")

private fun BytecodePatchContext.holders(string: String) =
    classDefByStrings(string, StringComparisonType.EQUALS).filterNot { it.type.startsWith(EXTENSION_CLASSES) }

/** The classes with a method naming [REEL_FOOTER], held or asked of a string table ([methodsNaming]). */
private fun BytecodePatchContext.footerNamers() =
    methodsNaming(REEL_FOOTER) { !isStringTable(it) }.map { it.definingClass }.distinct().mapNotNull { classDefByOrNull(it) }

/**
 * The boolean methods naming [NOT_ENTERED], held or asked of a string table ([methodsNaming]). 587
 * moved the literal into a string table, so neither launcher holds it itself.
 */
private fun BytecodePatchContext.notEnteredNamers(): List<Method> =
    methodsNaming(NOT_ENTERED) { it.returnType == "Z" && !isStringTable(it) }

/** The one constructor of [params], the comment sheet's parameters, that takes a float: the sheet's height. */
internal fun sheetConstructor(params: ClassDef): Method {
    val constructors = params.methods.filter { method ->
        method.name == "<init>" && method.parameterTypes.count { it.toString() == "F" } == 1
    }
    return constructors.singleOrNull()
        ?: refuse("expected one constructor of ${params.type} taking one float, found ${constructors.size}")
}

private fun width(type: String) = if (type == "J" || type == "D") 2 else 1

/**
 * The register [method]'s one float parameter arrives in. The parameters fill the last registers,
 * after `this`, so the first one sits as far from the end as the parameters are wide.
 */
internal fun floatRegister(method: Method): Int {
    val types = method.parameterTypes.map(CharSequence::toString)
    val registers = method.implementation?.registerCount ?: refuse("${method.descriptor()} has no code")
    var register = registers - types.sumOf(::width)
    for (type in types) {
        if (type == "F") return register
        register += width(type)
    }
    refuse("${method.descriptor()} takes no float")
}

/** Whether [method] answers with a boolean and builds the Intent of [SPLIT_SCREEN_FACTORY]. */
internal fun buildsSplitScreen(method: Method): Boolean =
    method.returnType == "Z" && method.implementation?.instructions?.any { instruction ->
        val call = (instruction as? ReferenceInstruction)?.reference as? MethodReference
        instruction.opcode.name.startsWith("invoke") && call?.definingClass == SPLIT_SCREEN_FACTORY &&
            call.returnType == INTENT
    } == true

/**
 * The five split-screen launchers: the three boolean methods among [factoryHolders], the classes
 * naming [REEL_FOOTER] or holding [UNIT_NOT_MEASURED], that build the factory's Intent, and the two
 * boolean methods among [notEntered], the methods naming [NOT_ENTERED] themselves or through a string
 * table. Each needs a local register for the hook.
 */
internal fun splitScreenLaunchers(factoryHolders: List<ClassDef>, notEntered: List<Method>): List<Method> {
    val built = factoryHolders.flatMap { it.methods }.filter(::buildsSplitScreen).distinctBy { it.descriptor() }
    if (built.size != 3) {
        refuse(
            "expected three boolean methods building $SPLIT_SCREEN_FACTORY's Intent beside \"$REEL_FOOTER\" or " +
                "\"$UNIT_NOT_MEASURED\", found ${built.size}: ${built.joinToString { it.descriptor() }}",
        )
    }
    val logged = notEntered.filter { it.returnType == "Z" }.distinctBy { it.descriptor() }
    if (logged.size != 2) {
        refuse(
            "expected two boolean methods logging \"$NOT_ENTERED\", found ${logged.size}: " +
                logged.joinToString { it.descriptor() },
        )
    }
    val launchers = (built + logged).distinctBy { it.descriptor() }
    if (launchers.size != 5) refuse("the split-screen launchers overlap: ${launchers.joinToString { it.descriptor() }}")
    for (launcher in launchers) {
        if (launcher.localRegisterCount() < 1) refuse("${launcher.descriptor()} has no local register for the hook")
    }
    return launchers
}

/**
 * [VIDEO_SPLIT_SCREEN]'s opener in [launcher]: its one instance method answering a boolean that takes a
 * [SPLIT_SCREEN_VIEW] and a Function0. It needs a local register for the hook.
 */
internal fun videoSplitScreenOpener(launcher: ClassDef): Method {
    val openers = launcher.methods.filter { method ->
        val types = method.parameterTypes.map(CharSequence::toString)
        !AccessFlags.STATIC.isSet(method.accessFlags) && method.returnType == "Z" && method.implementation != null &&
            SPLIT_SCREEN_VIEW in types && FUNCTION0 in types
    }
    val opener = openers.singleOrNull()
        ?: refuse(
            "expected one instance boolean method of $VIDEO_SPLIT_SCREEN taking $SPLIT_SCREEN_VIEW and $FUNCTION0, " +
                "found ${openers.size}: ${openers.joinToString { it.descriptor() }}",
        )
    if (opener.localRegisterCount() < 1) refuse("${opener.descriptor()} has no local register for the hook")
    return opener
}

/**
 * First thing in the sheet's constructor: hand the extension the height in [register] and keep its
 * answer there. The call takes it as a range, so any register number works.
 */
internal fun MutableMethod.raiseSheet(register: Int) {
    addInstructions(
        0,
        """
            invoke-static/range { v$register .. v$register }, $SHEET_HEIGHT
            move-result v$register
        """,
    )
}

/**
 * Where the comment sheet answers the "fill the screen?" question: instruction [index] of [method],
 * with the sheet's fragment in [fragment] and [answer] a local the hook may write there.
 */
internal data class FillsScreenSite(val method: Method, val index: Int, val fragment: Int, val answer: Int)

/**
 * Where [ufiPopover] answers [popover]'s "fill the screen?" question, the one no-argument boolean
 * method of [popover] that its `onConfigurationChanged` calls. Through 583 that's the first
 * instruction of [ufiPopover]'s override, the fragment in `this`. Without an override (584) it's
 * the instruction right after [popover]'s own body tests `this` with one instance-of
 * [UFI_POPOVER], skips the rest on false and casts it, an instruction nothing else jumps to.
 * Either way the fragment's register and a free local both have to fit the hook's `iget`.
 */
internal fun fillsScreenSite(popover: ClassDef, ufiPopover: ClassDef): FillsScreenSite {
    val changed = popover.methods.singleOrNull {
        it.name == "onConfigurationChanged" && it.parameterTypes.map(CharSequence::toString) == listOf("Landroid/content/res/Configuration;")
    } ?: refuse("$SIMPLE_POPOVER has no onConfigurationChanged(Configuration)")
    val asked = changed.implementation!!.instructions.mapNotNull { (it as? ReferenceInstruction)?.reference as? MethodReference }
        .filter { it.definingClass == SIMPLE_POPOVER && it.parameterTypes.isEmpty() && it.returnType == "Z" }
        .distinctBy { it.name }
    val question = asked.singleOrNull()
        ?: refuse("expected one no-argument boolean call in $SIMPLE_POPOVER's onConfigurationChanged, found ${asked.size}")
    val override = ufiPopover.methods.singleOrNull {
        it.name == question.name && it.parameterTypes.isEmpty() && it.returnType == "Z" && it.implementation != null
    }
    val site = if (override != null) {
        if (override.localRegisterCount() < 1) refuse("${override.descriptor()} has no local register for the hook")
        FillsScreenSite(override, 0, override.localRegisterCount(), 0)
    } else {
        val folded = popover.methods.singleOrNull {
            it.name == question.name && it.parameterTypes.isEmpty() && it.returnType == "Z" && it.implementation != null
        } ?: refuse("$UFI_POPOVER doesn't override ${question.name}()Z, and $SIMPLE_POPOVER has no body for it")
        foldedSite(folded)
    }
    if (site.fragment > 15 || site.answer > 15) {
        refuse("${site.method.descriptor()} keeps the fragment in v${site.fragment}, past what the hook's iget can name")
    }
    return site
}

/**
 * The instruction after [method]'s one `instance-of vX, this, UFI` / `if-eqz vX` / `check-cast
 * this, UFI`, where `this` holds the comment sheet's fragment, as its [FillsScreenSite]. 585's
 * Android 9 build copies `this` first and casts the copy (`move-object v2, v6` / `check-cast v2,
 * UFI`); the copy then holds the fragment.
 */
private fun foldedSite(method: Method): FillsScreenSite {
    val code = method.implementation!!.instructions.toList()
    val self = method.localRegisterCount()
    fun names(instruction: Instruction, opcode: Opcode) = instruction.opcode == opcode &&
        ((instruction as ReferenceInstruction).reference as? TypeReference)?.type == UFI_POPOVER
    fun castsTo(instruction: Instruction, register: Int) =
        names(instruction, Opcode.CHECK_CAST) && (instruction as OneRegisterInstruction).registerA == register
    // Each test: the instance-of's index, the cast's index and the register the cast leaves the fragment in.
    val casts = (0 until code.size - 3).mapNotNull { at ->
        val test = code[at]
        val skip = code[at + 1]
        val next = code[at + 2]
        if (!names(test, Opcode.INSTANCE_OF) || (test as TwoRegisterInstruction).registerB != self ||
            skip.opcode != Opcode.IF_EQZ || (skip as OneRegisterInstruction).registerA != test.registerA
        ) {
            return@mapNotNull null
        }
        when {
            castsTo(next, self) -> Triple(at, at + 2, self)
            next.opcode in OBJECT_MOVES && (next as TwoRegisterInstruction).registerB == self && castsTo(code[at + 3], next.registerA) ->
                Triple(at, at + 3, next.registerA)
            else -> null
        }
    }
    val (at, cast, fragment) = casts.singleOrNull()
        ?: refuse("expected ${method.descriptor()} to test and cast this to $UFI_POPOVER once, found ${casts.size}")
    val index = cast + 1
    val flow = ControlFlow.of(method)
    val jumps = flow.instructions.indices.filter { it != cast && (index in flow.normal[it] || index in flow.exceptional[it]) }
    if (jumps.isNotEmpty()) refuse("${method.descriptor()} jumps to the instruction after its cast from ${jumps.joinToString()}")
    method.requireThisIntact(PATCH, (at until cast).toList())
    return FillsScreenSite(method, index, fragment, method.freeLocalsAt(PATCH, index, 1).single())
}

private val OBJECT_MOVES = setOf(Opcode.MOVE_OBJECT, Opcode.MOVE_OBJECT_FROM16)

/** The one float field of [UFI_POPOVER] that [fills] reads: the share of the screen's height. */
internal fun shareField(fills: Method): FieldReference {
    val read = fills.implementation!!.instructions.filter { it.opcode == Opcode.IGET }
        .mapNotNull { (it as ReferenceInstruction).reference as? FieldReference }
        .filter { it.definingClass == UFI_POPOVER && it.type == "F" }
        .distinctBy { it.name }
    return read.singleOrNull() ?: refuse("expected ${fills.descriptor()} to read one float of its own, found ${read.size}")
}

/**
 * Where [site] says the sheet's "fill the screen?" answer starts: hand the extension the share from
 * [share], read off the fragment, and answer yes when it says so.
 */
internal fun MutableMethod.fillScreen(site: FillsScreenSite, share: FieldReference) {
    val answer = site.answer
    addInstructionsWithLabels(
        site.index,
        """
            iget v$answer, v${site.fragment}, $share
            invoke-static { v$answer }, $FILLS_SCREEN
            move-result v$answer
            if-eqz v$answer, :facebook
            return v$answer
        """,
        ExternalLabel("facebook", getInstruction(site.index)),
    )
}

/**
 * The method setting up a comment sheet's views: the one method among [holders] holding
 * [SET_COMMENT_VIEWS], an instance method taking the sheet's views first and its [FEEDBACK_PARAMS]
 * once, with four local registers for the hook.
 */
internal fun commentViewsSetup(holders: List<ClassDef>): Method {
    val found = holders.flatMap { methodsHolding(it, SET_COMMENT_VIEWS) }.distinctBy { it.descriptor() }
    val setup = found.singleOrNull()
        ?: refuse("expected one method holding \"$SET_COMMENT_VIEWS\", found ${found.size}: ${found.joinToString { it.descriptor() }}")
    if (AccessFlags.STATIC.isSet(setup.accessFlags) || setup.parameterTypes.firstOrNull()?.toString() != VIEW) {
        refuse("${setup.descriptor()} doesn't take the sheet's views first")
    }
    if (setup.parameterTypes.count { it.toString() == FEEDBACK_PARAMS } != 1) {
        refuse("${setup.descriptor()} doesn't take the sheet's $FEEDBACK_PARAMS once")
    }
    if (setup.localRegisterCount() < 4) refuse("${setup.descriptor()} has no four local registers for the hook")
    return setup
}

/**
 * The p register holding [setup]'s [FEEDBACK_PARAMS], counted the way smali counts them: p0 is the
 * instance, and a long or a double takes two.
 */
internal fun feedbackParamsRegister(setup: Method): Int {
    val types = setup.parameterTypes.map { it.toString() }
    return 1 + types.take(types.indexOf(FEEDBACK_PARAMS)).sumOf { width(it) }
}

/**
 * The boolean [params] prints right after [WATCH_AND_COMMENT] in its toString: whether the sheet is
 * a watch-and-comment one, the reel playing on behind it and seen through the sheet's header.
 */
internal fun watchAndCommentField(params: ClassDef): FieldReference {
    val toString = params.methods.singleOrNull { it.name == "toString" && it.parameterTypes.isEmpty() }
        ?: refuse("$FEEDBACK_PARAMS has no toString")
    val instructions = toString.implementation!!.instructions.toList()
    val label = instructions.indexOfFirst {
        it.opcode in STRINGS && ((it as ReferenceInstruction).reference as StringReference).string == WATCH_AND_COMMENT
    }
    if (label < 0) refuse("$FEEDBACK_PARAMS's toString doesn't print \"$WATCH_AND_COMMENT\"")
    // Only what the toString reads before printing its next label is this one's value.
    val value = instructions.drop(label + 1).takeWhile { it.opcode !in STRINGS }
        .filter { it.opcode == Opcode.IGET_BOOLEAN }
    val field = (value.singleOrNull() as? ReferenceInstruction)?.reference as? FieldReference
        ?: refuse("$FEEDBACK_PARAMS's toString reads ${value.size} booleans after \"$WATCH_AND_COMMENT\", expected one")
    if (field.definingClass != FEEDBACK_PARAMS) refuse("$FEEDBACK_PARAMS's toString prints $field after \"$WATCH_AND_COMMENT\"")
    return field
}

private val STRINGS = setOf(Opcode.CONST_STRING, Opcode.CONST_STRING_JUMBO)

/**
 * The id of the sheet's header: the literal [setup] loads right before its first [FIND_VIEW] call,
 * into that call's id register, the call made on [setup]'s first parameter.
 *
 * 588's Android 9+ build (#102, read 2026-11-19) moves each view lookup out to a private method of
 * the setup's class taking only a view, which the setup hands its first parameter before anything
 * writes it (`LX/0DsM;->A02(View)V` finds the header with [FIND_VIEW], `A01(View)V` the next view
 * with requireViewById). With no [FIND_VIEW] call of its own, the header is read the same way from
 * the one such method among [siblings] that makes one, on that method's own parameter.
 */
internal fun headerId(setup: Method, siblings: Iterable<Method> = emptyList()): Int {
    val instructions = setup.implementation!!.instructions.toList()
    if (instructions.none { it.findsView() }) {
        val lookups = instructions.indices.mapNotNull { at ->
            outlinedLookup(setup, instructions[at], siblings)?.let { at to it }
        }
        val (at, lookup) = lookups.singleOrNull()
            ?: refuse("${setup.descriptor()} makes no $FIND_VIEW call after loading an id, and hands its first parameter to ${lookups.size} private view lookups making one")
        setup.requireParameterIntact("$PATCH: ${setup.descriptor()}'s header lookup", 0, listOf(at))
        return findViewId(lookup)
    }
    return findViewId(setup)
}

private fun Instruction.findsView() =
    opcode == Opcode.INVOKE_VIRTUAL && (this as ReferenceInstruction).reference.toString() == FIND_VIEW

/**
 * The private (View)V method of [siblings] that [instruction] calls on [setup]'s `this` and first
 * parameter alone, when it makes a [FIND_VIEW] call.
 */
private fun outlinedLookup(setup: Method, instruction: Instruction, siblings: Iterable<Method>): Method? {
    if (instruction.opcode != Opcode.INVOKE_DIRECT) return null
    val call = instruction as FiveRegisterInstruction
    val ref = (instruction as ReferenceInstruction).reference as? MethodReference ?: return null
    if (ref.definingClass != setup.definingClass || ref.returnType != "V") return null
    if (ref.parameterTypes.map(CharSequence::toString) != listOf(VIEW)) return null
    if (call.registerCount != 2 || call.registerC != setup.localRegisterCount() || call.registerD != setup.parameterRegisterNumber(0)) return null
    val helper = siblings.singleOrNull { method ->
        method.definingClass == ref.definingClass && method.name == ref.name && method.returnType == ref.returnType &&
            method.parameterTypes.map(CharSequence::toString) == listOf(VIEW)
    } ?: return null
    if (!AccessFlags.PRIVATE.isSet(helper.accessFlags) || AccessFlags.STATIC.isSet(helper.accessFlags)) return null
    val body = helper.implementation?.instructions?.toList() ?: return null
    return helper.takeIf { body.any { it.findsView() } }
}

/** The literal [method] loads right before its first [FIND_VIEW] call, made on its first parameter. */
private fun findViewId(setup: Method): Int {
    val instructions = setup.implementation!!.instructions.toList()
    val at = instructions.indexOfFirst { it.findsView() }
    if (at < 1) refuse("${setup.descriptor()} makes no $FIND_VIEW call after loading an id")
    val call = instructions[at] as FiveRegisterInstruction
    val views = setup.implementation!!.registerCount - setup.parameterTypes.sumOf { width(it.toString()) }
    if (call.registerC != views) refuse("${setup.descriptor()}'s first $FIND_VIEW call isn't on its first parameter")
    val load = instructions[at - 1]
    if (load.opcode !in CONSTS || (load as OneRegisterInstruction).registerA != call.registerD) {
        refuse("${setup.descriptor()} doesn't load its first $FIND_VIEW call's id right before it")
    }
    return (load as NarrowLiteralInstruction).narrowLiteral
}

private const val VIEW = "Landroid/view/View;"

private val CONSTS = setOf(Opcode.CONST, Opcode.CONST_4, Opcode.CONST_16, Opcode.CONST_HIGH16)

/**
 * First thing in the setup of a comment sheet's views: hand the extension the sheet's views, the
 * first parameter, the header's [id] and the [watchAndComment] flag of the sheet's parameters in p
 * register [params], false when there are none, through four locals, which hold nothing yet.
 */
internal fun MutableMethod.watchHeader(id: Int, params: Int, watchAndComment: FieldReference) {
    addInstructionsWithLabels(
        0,
        """
            move-object/from16 v1, p1
            const v0, $id
            move-object/from16 v2, p$params
            const/4 v3, 0x0
            if-eqz v2, :watch
            iget-boolean v3, v2, $watchAndComment
            :watch
            invoke-static { v1, v0, v3 }, $WATCH_HEADER
        """,
    )
}

/** First thing in a split-screen launcher: while the extension says so, answer that it didn't open. */
internal fun MutableMethod.skipSplitScreen() {
    addInstructionsWithLabels(
        0,
        """
            invoke-static {}, $SKIP_SPLIT_SCREEN
            move-result v0
            if-eqz v0, :launch
            const/4 v0, 0x0
            return v0
        """,
        ExternalLabel("launch", getInstruction(0)),
    )
}

/**
 * Where a reel description's tap has read the gate sending it to the comments: instruction [index]
 * of [method], the `if-eqz` testing the gate's answer in [register].
 */
internal data class DescriptionGate(val method: Method, val index: Int, val register: Int)

/**
 * The gate in the one method among [holders] holding [DESCRIPTION_SPLIT] that names [DESCRIPTION_TAP]:
 * a boolean call to [MOBILE_CONFIG] whose `move-result` an `if-eqz` on the same register follows,
 * whose yes (the `if-eqz` falling through) runs on to the tap with no other such test on the way,
 * and the nearest one (fewest instructions to the tap) when several do. Up to 586 that was the last
 * gate before the tap in the code; 587 (arm64 `LX/0QGc;->A00`) lays the tap's block out at the end
 * of the method, past other gates, and reaches it from a test right after the gate's. Nothing else
 * may jump to that `if-eqz`, or the hook would be skipped on that path.
 * 585's Android 9 build asks a string table [resolve] finds for [DESCRIPTION_TAP]
 * (`LX/0fY4;->A00(I)String` from `LX/0eGm;->A00`) instead of loading it, so that call stands in for the string.
 */
internal fun descriptionGate(holders: List<ClassDef>, resolve: (MethodReference) -> Method? = { null }): DescriptionGate {
    val found = holders.flatMap { methodsHolding(it, DESCRIPTION_SPLIT) }.filter { namesString(it, DESCRIPTION_TAP, resolve) }
        .distinctBy { it.descriptor() }
    val method = found.singleOrNull() ?: refuse(
        "expected one method holding \"$DESCRIPTION_SPLIT\" and naming \"$DESCRIPTION_TAP\", found ${found.size}: " +
            found.joinToString { it.descriptor() },
    )
    val code = method.implementation!!.instructions.toList()
    val tap = code.indices.firstOrNull { at ->
        val named = code[at].opcode in STRINGS && ((code[at] as ReferenceInstruction).reference as StringReference).string == DESCRIPTION_TAP
        named || tableStringAt(code, at, resolve) == DESCRIPTION_TAP
    } ?: refuse("${method.descriptor()} names \"$DESCRIPTION_TAP\" only where its string table can't be read")
    val flow = ControlFlow.of(method)
    // Every gate read (only an invoke carries a method reference) tested right after it.
    val tests = code.indices.filter { at ->
        val call = (code[at] as? ReferenceInstruction)?.reference as? MethodReference
        val result = code.getOrNull(at + 1)
        val test = code.getOrNull(at + 2)
        call?.definingClass == MOBILE_CONFIG && call.returnType == "Z" &&
            result?.opcode == Opcode.MOVE_RESULT && test?.opcode == Opcode.IF_EQZ &&
            (test as OneRegisterInstruction).registerA == (result as OneRegisterInstruction).registerA
    }.map { it + 2 }
    val steps = tests.mapNotNull { test -> flow.steps(test + 1, tap, blocked = tests.toSet() - test)?.let { test to it } }
    val fewest = steps.minOfOrNull { it.second }
        ?: refuse("${method.descriptor()} reads no $MOBILE_CONFIG gate whose yes runs on to \"$DESCRIPTION_TAP\"")
    val nearest = steps.filter { it.second == fewest }.map { it.first }
    val index = nearest.singleOrNull()
        ?: refuse("expected one nearest gate before \"$DESCRIPTION_TAP\" in ${method.descriptor()}, found tests at ${nearest.joinToString()}")
    val jumps = flow.instructions.indices.filter { it != index - 1 && (index in flow.normal[it] || index in flow.exceptional[it]) }
    if (jumps.isNotEmpty()) refuse("${method.descriptor()} jumps to its gate's test from ${jumps.joinToString()}")
    return DescriptionGate(method, index, (code[index] as OneRegisterInstruction).registerA)
}

/** The fewest instructions run from [from] to [target] without passing any of [blocked], or null when none gets there. */
private fun ControlFlow.steps(from: Int, target: Int, blocked: Set<Int>): Int? {
    if (from in blocked) return null
    val distance = IntArray(instructions.size) { -1 }
    val queue = ArrayDeque(listOf(from))
    distance[from] = 0
    while (queue.isNotEmpty()) {
        val at = queue.removeFirst()
        if (at == target) return distance[at]
        for (next in normal[at] + exceptional[at]) {
            if (next in blocked || distance[next] >= 0) continue
            distance[next] = distance[at] + 1
            queue.addLast(next)
        }
    }
    return null
}

/**
 * Where [gate] says the description's gate is tested: hand the extension the gate's answer and keep
 * its own in the same register. The call takes it as a range, so any register number works.
 */
internal fun MutableMethod.keepDescriptionInPlace(gate: DescriptionGate) {
    addInstructions(
        gate.index,
        """
            invoke-static/range { v${gate.register} .. v${gate.register} }, $DESCRIPTION_OPENS_COMMENTS
            move-result v${gate.register}
        """,
    )
}

/**
 * Where a split-screen gate has read whether its post is an ad: instruction [index] of [method],
 * right after the `move-result-object` that keeps the story's `sponsored_data` in [register].
 */
internal data class SponsoredGate(val method: Method, val index: Int, val register: Int)

/** Whether [method] could be a split-screen gate: static, answering a boolean, taking the post's story first. */
internal fun isStoryGate(method: Method) = AccessFlags.STATIC.isSet(method.accessFlags) && method.returnType == "Z" &&
    method.parameterTypes.firstOrNull()?.toString() == GRAPHQL_STORY

private val NULL_TESTS = setOf(Opcode.IF_EQZ, Opcode.IF_NEZ)

/**
 * The split-screen gates that check ads apart (#586): the methods of [named], those naming
 * [SPLIT_SCREEN_GATE] whether they hold it or ask a string table for it, that could be gates
 * ([isStoryGate]; 588 arm64 `LX/0QSU;->A07` and `A08`). The other methods naming it take no story.
 * Each gate's read of [sponsored] is found by [sponsoredGate].
 */
internal fun sponsoredGates(named: List<Method>, sponsored: Method): List<SponsoredGate> {
    val gates = named.filter(::isStoryGate).distinctBy { it.descriptor() }
    if (gates.isEmpty()) refuse("no static boolean method taking $GRAPHQL_STORY first names \"$SPLIT_SCREEN_GATE\"")
    return gates.map { sponsoredGate(it, sponsored) }
}

/**
 * Where [method] reads whether its post is an ad: its one call of the story's `sponsored_data`
 * accessor [sponsored], kept by a `move-result-object` and tested by an `if-eqz` or `if-nez`, with
 * only constants into other registers between. Nothing else may jump to the instruction after the
 * read, where the hook goes, and nothing may read the register past its test, since the extension's
 * answer is a plain object.
 */
internal fun sponsoredGate(method: Method, sponsored: Method): SponsoredGate {
    val code = method.implementation?.instructions?.toList() ?: refuse("${method.descriptor()} has no code")
    val reads = code.indices.filter { ((code[it] as? ReferenceInstruction)?.reference as? MethodReference)?.descriptor() == sponsored.descriptor() }
    val read = reads.singleOrNull() ?: refuse("expected ${method.descriptor()} to call ${sponsored.descriptor()} once, found ${reads.size}")
    val result = code.getOrNull(read + 1)
    if (result?.opcode != Opcode.MOVE_RESULT_OBJECT) refuse("${method.descriptor()} doesn't keep what ${sponsored.name} answers")
    val register = (result as OneRegisterInstruction).registerA
    val index = read + 2
    val flow = ControlFlow.of(method)
    var test = index
    while (test < code.size && code[test].opcode in CONSTS && (code[test] as OneRegisterInstruction).registerA != register &&
        flow.normal[test] == listOf(test + 1)
    ) test++
    val tested = code.getOrNull(test)
    if (tested?.opcode !in NULL_TESTS || (tested as OneRegisterInstruction).registerA != register) {
        refuse("${method.descriptor()} doesn't test what ${sponsored.name} answers right away")
    }
    val jumps = flow.instructions.indices.filter { it != index - 1 && (index in flow.normal[it] || index in flow.exceptional[it]) }
    if (jumps.isNotEmpty()) refuse("${method.descriptor()} jumps past its ad check's read from ${jumps.joinToString()}")
    val liveness = RegisterLiveness.of(method)
    if (flow.normal[test].any { register in liveness.liveInto(it) }) refuse("${method.descriptor()} reads v$register after its ad check")
    return SponsoredGate(method, index, register)
}

/**
 * Where [gate] says a split-screen gate has read whether its post is an ad: hand the extension what
 * was read and keep its answer in the same register. The call takes it as a range, so any register works.
 */
internal fun MutableMethod.splitScreenForAds(gate: SponsoredGate) {
    addInstructions(
        gate.index,
        """
            invoke-static/range { v${gate.register} .. v${gate.register} }, $SPONSORED_GATE
            move-result-object v${gate.register}
        """,
    )
}

/**
 * Where a split-screen gate has the viewer's host object (#586): instruction [index] of [method],
 * right after the null test of that object in [register], an object of class [host] made as
 * [made] says, with [scratch] the locals the hook may write there: the name first, then one for
 * each of the constructor's other arguments.
 */
internal data class SplitHostSite(
    val method: Method,
    val index: Int,
    val register: Int,
    val scratch: List<Int>,
    val host: String,
    val made: HostConstructor,
)

/**
 * The places [gate] has its viewer's host object: each no-argument call on its second parameter's
 * type answering an object, kept by a `move-result-object` and tested by an `if-eqz` right after.
 * Every such object is of one class, found by [classDef] and made as [hostConstructor] says.
 * Nothing else may jump to the instruction after a test, where the hook goes, and the object's
 * register must fit an `invoke-direct`.
 */
internal fun splitHostSites(gate: Method, classDef: (String) -> ClassDef?): List<SplitHostSite> {
    val code = gate.implementation?.instructions?.toList() ?: refuse("${gate.descriptor()} has no code")
    val viewer = gate.parameterTypes.getOrNull(1)?.toString() ?: refuse("${gate.descriptor()} takes no viewer config")
    val tests = code.indices.filter { call ->
        val reference = (code[call] as? ReferenceInstruction)?.reference as? MethodReference
        reference != null && code[call].opcode in VIEWER_CALLS && reference.definingClass == viewer &&
            reference.parameterTypes.isEmpty() && reference.returnType.startsWith("L") &&
            code.getOrNull(call + 1)?.opcode == Opcode.MOVE_RESULT_OBJECT && code.getOrNull(call + 2)?.opcode == Opcode.IF_EQZ &&
            (code[call + 2] as OneRegisterInstruction).registerA == (code[call + 1] as OneRegisterInstruction).registerA
    }
    if (tests.isEmpty()) refuse("${gate.descriptor()} doesn't null-test an object its $viewer answers")
    val hosts = tests.map { ((code[it] as ReferenceInstruction).reference as MethodReference).returnType }.distinct()
    val host = hosts.singleOrNull() ?: refuse("${gate.descriptor()}'s $viewer answers more than one class: ${hosts.joinToString()}")
    val made = hostConstructor(classDef(host) ?: refuse("$host isn't in this build"), classDef)
    val flow = ControlFlow.of(gate)
    return tests.map { call ->
        val register = (code[call + 1] as OneRegisterInstruction).registerA
        val index = call + 3
        if (index >= code.size) refuse("${gate.descriptor()} ends at its $host test")
        if (register > 15) refuse("${gate.descriptor()} keeps its $host in v$register, past an invoke-direct's reach")
        val jumps = flow.instructions.indices.filter { it != call + 2 && (index in flow.normal[it] || index in flow.exceptional[it]) }
        if (jumps.isNotEmpty()) refuse("${gate.descriptor()} jumps past its $host test from ${jumps.joinToString()}")
        val scratch = gate.freeLocalsAt("$PATCH, split screen host", index, 1 + made.carried.size)
        SplitHostSite(gate, index, register, scratch, host, made)
    }
}

private val VIEWER_CALLS = setOf(Opcode.INVOKE_INTERFACE, Opcode.INVOKE_VIRTUAL)

/**
 * How the viewer's host object is made: its one constructor taking the host name first
 * ([constructor], 588 `LX/059m;-><init>(String)`, 589 `LX/05iH;-><init>(String, boolean)`, 590
 * `LX/066U;-><init>(String, boolean)`), the field it keeps the name in ([name], its own up to 589,
 * a superclass's on 590), and the fields it keeps its other arguments in ([carried], in order),
 * which a new object takes from the old one.
 */
internal data class HostConstructor(val constructor: String, val name: FieldReference, val carried: List<FieldReference>)

private val FIELD_WRITES = setOf(
    Opcode.IPUT, Opcode.IPUT_OBJECT, Opcode.IPUT_BOOLEAN, Opcode.IPUT_BYTE, Opcode.IPUT_CHAR, Opcode.IPUT_SHORT,
)

/**
 * [HostConstructor] for [host]. Each argument must go into one field of its own type, of [host] or
 * of a superclass whose constructor it hands the argument to ([classDef] reads the superclasses),
 * and none may be a long or a double, so the new object's call takes one register for each.
 */
internal fun hostConstructor(host: ClassDef, classDef: (String) -> ClassDef? = { null }): HostConstructor {
    val constructors = host.methods.filter { it.name == "<init>" && it.parameterTypes.firstOrNull()?.toString() == STRING }
    val constructor = constructors.singleOrNull()
        ?: refuse("expected one ${host.type} constructor taking a String first, found ${constructors.size}")
    val types = constructor.parameterTypes.map { it.toString() }
    if (types.size > 4) refuse("${host.type}'s constructor takes ${types.size} arguments, more than an invoke-direct holds")
    val kept = types.mapIndexed { parameter, type ->
        if (type == "J" || type == "D") refuse("${host.type}'s constructor takes a $type, which needs two registers")
        val fields = keptFields(host, constructor, parameter, classDef)
        fields.singleOrNull()
            ?: refuse("expected ${host.type}'s constructor to keep its argument $parameter ($type) in one field, found ${fields.size}")
    }
    return HostConstructor("${host.type}-><init>(${types.joinToString("")})V", kept.first(), kept.drop(1))
}

private val DIRECT_CALLS = setOf(Opcode.INVOKE_DIRECT, Opcode.INVOKE_DIRECT_RANGE)

/**
 * The fields [constructor] of [owner] keeps its argument [parameter] in: its own writes of the
 * argument into a field of [owner] of the argument's type, or, when there are none, the fields the
 * superclass constructor it hands the argument to keeps it in. 590's `LX/066U;-><init>(String, Z)`
 * keeps only the boolean and hands the name to `LX/070O;-><init>(String)` (three classes up, since
 * Redex dropped the empty constructors between), which keeps it in `A0T`.
 */
private fun keptFields(
    owner: ClassDef,
    constructor: Method,
    parameter: Int,
    classDef: (String) -> ClassDef?,
    depth: Int = 0,
): List<FieldReference> {
    val type = constructor.parameterTypes[parameter].toString()
    val self = constructor.localRegisterCount()
    val register = constructor.parameterRegisterNumber(parameter)
    val code = constructor.implementation?.instructions?.toList().orEmpty()
    val own = code.filter {
        it.opcode in FIELD_WRITES && (it as TwoRegisterInstruction).registerA == register && it.registerB == self
    }.map { (it as ReferenceInstruction).reference as FieldReference }
        .filter { it.definingClass == owner.type && it.type == type }
        .distinctBy { it.name }
    if (own.isNotEmpty() || depth >= 8) return own
    return code.flatMap { instruction ->
        val call = (instruction as? ReferenceInstruction)?.reference as? MethodReference
        if (instruction.opcode !in DIRECT_CALLS || call == null || call.name != "<init>" ||
            call.definingClass == owner.type || !inherits(owner, call.definingClass, classDef)
        ) {
            return@flatMap emptyList()
        }
        val registers = instruction.namedRegisters()
        if (registers.firstOrNull() != self) return@flatMap emptyList()
        val types = call.parameterTypes.map { it.toString() }
        var slot = 1
        val handed = types.indices.filter { index ->
            val at = slot
            slot += if (types[index] == "J" || types[index] == "D") 2 else 1
            registers.getOrNull(at) == register && types[index] == type
        }
        val parent = classDef(call.definingClass) ?: return@flatMap emptyList()
        val superConstructor = parent.methods.singleOrNull {
            it.name == "<init>" && it.parameterTypes.map(CharSequence::toString) == types && it.implementation != null
        } ?: return@flatMap emptyList()
        handed.flatMap { keptFields(parent, superConstructor, it, classDef, depth + 1) }
    }.distinctBy { "${it.definingClass}->${it.name}" }
}

/** Whether [type] is a superclass of [owner], as far as [classDef] can read the chain. */
private fun inherits(owner: ClassDef, type: String, classDef: (String) -> ClassDef?): Boolean {
    var next = owner.superclass
    for (step in 0 until 16) {
        val current = next ?: return false
        if (current == type) return true
        next = classDef(current)?.superclass
    }
    return false
}

private const val STRING = "Ljava/lang/String;"

/** [field] the way smali names it. */
internal fun fieldText(field: FieldReference) = "${field.definingClass}->${field.name}:${field.type}"

/** The `iget` that reads a field of [type] into one register. */
private fun fieldRead(type: String) = when (type) {
    "Z" -> "iget-boolean"
    "B" -> "iget-byte"
    "C" -> "iget-char"
    "S" -> "iget-short"
    "I", "F" -> "iget"
    else -> "iget-object"
}

/**
 * A split-screen gate's hooks, its ad check's [gate] and its host [sites], the last instruction
 * first, so each index still points where it was found.
 */
internal fun MutableMethod.splitScreenGate(gate: SponsoredGate, sites: List<SplitHostSite>) {
    val edits = sites.map { site -> site.index to { splitScreenOnHost(site) } } + (gate.index to { splitScreenForAds(gate) })
    edits.sortedByDescending { it.first }.forEach { it.second() }
}

/**
 * Where [site] says a split-screen gate has its viewer's host object: hand the extension the host
 * name, and when a name comes back put a new object of the same class in the object's register,
 * made with that name and the old object's other arguments. Facebook's own next instruction is
 * where a null answer goes.
 */
internal fun MutableMethod.splitScreenOnHost(site: SplitHostSite) {
    val holder = site.register
    val name = site.scratch.first()
    val carried = site.made.carried.zip(site.scratch.drop(1))
    val lines = listOf(
        "iget-object v$name, v$holder, ${fieldText(site.made.name)}",
        "invoke-static { v$name }, $SPLIT_SCREEN_HOST",
        "move-result-object v$name",
        "if-eqz v$name, :facebook",
    ) + carried.map { (field, into) -> "${fieldRead(field.type)} v$into, v$holder, ${fieldText(field)}" } + listOf(
        "new-instance v$holder, ${site.host}",
        "invoke-direct { ${(listOf(holder, name) + carried.map { it.second }).joinToString { "v$it" }} }, ${site.made.constructor}",
    )
    addInstructionsWithLabels(site.index, lines.joinToString("\n"), ExternalLabel("facebook", getInstruction(site.index)))
}

/**
 * Where a part-height comment sheet's dialog setup has read which surface opened it: instruction
 * [index] of [method], with the dialog in [dialog], the surface in [source] and [answer] a local
 * the hook may write there.
 */
internal data class TapThroughSite(val method: Method, val index: Int, val dialog: Int, val source: Int, val answer: Int)

/**
 * The instruction after the dialog setup, the one method of [popovers] ([SIMPLE_POPOVER] and
 * [UFI_POPOVER]) taking only a dialog and calling [CANCEL_OUTSIDE], reads the surface the sheet was
 * opened from: an `iget-object` of an Integer field of [UFI_POPOVER], an `if-eqz` on it, its
 * `intValue()` and the `move-result`, which a constant and an `if-ne` comparing the two follow.
 * Nothing else may jump there, the dialog has to be in its own register still, and it and the
 * surface both have to fit the hook's call. The setup is [SIMPLE_POPOVER]'s up to 586; 587 moved
 * it into [UFI_POPOVER]'s override (`A0I(Dialog)`), where the base's no longer calls [CANCEL_OUTSIDE].
 */
internal fun tapThroughSite(popovers: List<ClassDef>): TapThroughSite {
    val setups = popovers.flatMap { it.methods }.filter { method ->
        method.returnType == "V" && method.parameterTypes.map(CharSequence::toString) == listOf(DIALOG) &&
            method.implementation?.instructions?.any { (it as? ReferenceInstruction)?.reference?.toString() == CANCEL_OUTSIDE } == true
    }
    val method = setups.singleOrNull() ?: refuse(
        "expected one method of ${popovers.joinToString(" or ") { it.type }} taking a dialog and calling $CANCEL_OUTSIDE, " +
            "found ${setups.size}",
    )
    val code = method.implementation!!.instructions.toList()
    val reads = (2 until code.size - 3).filter { readsSource(code, it) }
    val at = reads.singleOrNull()
        ?: refuse("expected ${method.descriptor()} to read and compare one Integer of $UFI_POPOVER, found ${reads.size}")
    val index = at + 2
    val flow = ControlFlow.of(method)
    val jumps = flow.instructions.indices.filter { it != at + 1 && (index in flow.normal[it] || index in flow.exceptional[it]) }
    if (jumps.isNotEmpty()) refuse("${method.descriptor()} jumps to the instruction after its surface read from ${jumps.joinToString()}")
    method.requireParameterIntact(PATCH, 0, listOf(index))
    val dialog = method.parameterRegisterNumber(0)
    val source = (code[at + 1] as OneRegisterInstruction).registerA
    if (dialog > 15 || source > 15) {
        refuse("${method.descriptor()} keeps the dialog in v$dialog and the surface in v$source, past what the hook's call can name")
    }
    return TapThroughSite(method, index, dialog, source, method.freeLocalsAt(PATCH, index, 1).single())
}

/**
 * Whether [code] around [at] unboxes an Integer field of [UFI_POPOVER] there, after loading it and
 * skipping a null, and compares the int with a constant right after.
 */
private fun readsSource(code: List<Instruction>, at: Int): Boolean {
    val load = code[at - 2]
    val skip = code[at - 1]
    val call = code[at]
    val result = code[at + 1]
    val constant = code[at + 2]
    val compare = code[at + 3]
    if (load.opcode != Opcode.IGET_OBJECT) return false
    val field = (load as ReferenceInstruction).reference as FieldReference
    if (field.definingClass != UFI_POPOVER || field.type != "Ljava/lang/Integer;") return false
    val boxed = (load as TwoRegisterInstruction).registerA
    if (skip.opcode != Opcode.IF_EQZ || (skip as OneRegisterInstruction).registerA != boxed) return false
    if (call.opcode != Opcode.INVOKE_VIRTUAL || (call as ReferenceInstruction).reference.toString() != INT_VALUE) return false
    if ((call as FiveRegisterInstruction).registerC != boxed || result.opcode != Opcode.MOVE_RESULT) return false
    if (constant.opcode !in CONSTS || compare.opcode != Opcode.IF_NE) return false
    val source = (result as OneRegisterInstruction).registerA
    val loaded = (constant as OneRegisterInstruction).registerA
    val pair = compare as TwoRegisterInstruction
    return source != loaded && setOf(pair.registerA, pair.registerB) == setOf(source, loaded)
}

/**
 * Where [site] says the sheet's surface has been read: hand the extension the dialog and the
 * surface, and end the setup when it answers that it let the taps above the sheet through.
 */
internal fun MutableMethod.tapThrough(site: TapThroughSite) {
    addInstructionsWithLabels(
        site.index,
        """
            invoke-static { v${site.dialog}, v${site.source} }, $TAP_THROUGH
            move-result v${site.answer}
            if-eqz v${site.answer}, :facebook
            return-void
        """,
        ExternalLabel("facebook", getInstruction(site.index)),
    )
}
