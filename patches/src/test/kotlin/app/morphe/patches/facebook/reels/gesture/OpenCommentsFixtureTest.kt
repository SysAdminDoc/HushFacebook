/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.patches.facebook.reels.gesture

import app.morphe.ExtensionDex
import app.morphe.Fixtures
import app.morphe.PatchContexts
import app.morphe.patches.facebook.comments.options.DOCK_NAME
import app.morphe.patches.facebook.comments.options.UFI_DOCK
import app.morphe.patches.facebook.comments.options.isReactionPicker
import app.morphe.patches.facebook.feed.FixtureDex
import app.morphe.patches.facebook.media.taptoplay.FRAGMENT_ACTIVITY
import app.morphe.patches.facebook.media.taptoplay.MOTION_EVENT
import app.morphe.patches.facebook.media.taptoplay.touchDispatches
import app.morphe.patches.facebook.misc.extension.EXTENSION_PACKAGE
import app.morphe.patches.facebook.misc.extension.SETTINGS_STATUS
import app.morphe.patches.facebook.misc.extension.localRegisterCount
import app.morphe.patches.facebook.misc.extension.requireThisIntact
import app.morphe.patches.facebook.reels.doubletap.GESTURE_REACTION
import app.morphe.patches.facebook.reels.doubletap.HEART_RISE
import app.morphe.patches.facebook.reels.doubletap.MUTATE_LIKE
import app.morphe.patches.facebook.reels.doubletap.doubleTapLikes
import app.morphe.patches.facebook.reels.doubletap.classesWithAncestors
import app.morphe.patches.facebook.reels.doubletap.feedPhotoFixtureClasses
import app.morphe.patches.facebook.reels.doubletap.hearts
import app.morphe.patches.facebook.reels.doubletap.isAttachmentDoubleTap
import app.morphe.patches.facebook.reels.doubletap.isGestureReactionComponent
import app.morphe.patches.facebook.reels.doubletap.isReelLike
import app.morphe.patches.facebook.reels.doubletap.mountedView
import app.morphe.patches.facebook.reels.doubletap.turnOffDoubleTapLikePatch
import app.morphe.patches.facebook.reels.doubletap.typesMadeBy
import app.morphe.patches.facebook.reels.hold.SPEED_UP_LOG
import app.morphe.patches.facebook.reels.hold.isLongPressHandler
import com.android.tools.smali.dexlib2.AccessFlags
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.builder.BuilderOffsetInstruction
import com.android.tools.smali.dexlib2.iface.ClassDef
import com.android.tools.smali.dexlib2.iface.Method
import com.android.tools.smali.dexlib2.iface.instruction.FiveRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.Instruction
import com.android.tools.smali.dexlib2.iface.instruction.NarrowLiteralInstruction
import com.android.tools.smali.dexlib2.iface.instruction.OneRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.ReferenceInstruction
import com.android.tools.smali.dexlib2.iface.instruction.RegisterRangeInstruction
import com.android.tools.smali.dexlib2.iface.instruction.TwoRegisterInstruction
import com.android.tools.smali.dexlib2.iface.reference.FieldReference
import com.android.tools.smali.dexlib2.iface.reference.MethodReference
import com.android.tools.smali.dexlib2.iface.reference.StringReference
import com.android.tools.smali.dexlib2.immutable.ImmutableClassDef
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Open comments with a gesture (#179) on every Facebook build the bundle declares (arm64 and
 * armv7): one Comment button object whose static click handler holds "ufi_comment_tap" and whose
 * constructor takes the reel the double-tap like takes, the reel like helper's double-tap like, the
 * gesture view's heart, and the long-press handlers with their Unit return, plus for Clean mode the
 * click's own sheet calls and what each handler keeps for them. The patch's hooks are put
 * on each build's own classes after Turn off double tap to like has changed the same helper, view and
 * heart, which is the order the patch runs in. Reads the fixture bundles from HUSHFACEBOOK_FIXTURE_DIR
 * and skips without it.
 */
class OpenCommentsFixtureTest {
    private val Instruction.call: MethodReference?
        get() = (this as? ReferenceInstruction)?.reference as? MethodReference

    private val Instruction.field: FieldReference?
        get() = (this as? ReferenceInstruction)?.reference as? FieldReference

    private fun Method.code(): List<Instruction> = implementation!!.instructions.toList()

    private fun key(method: MethodReference) =
        method.definingClass + "->" + method.name + method.parameterTypes.joinToString("", "(", ")") + method.returnType

    private fun sameMethod(a: Method, b: Method) = key(a) == key(b)

    private fun declaredBundles(): Map<String, List<File>> {
        val versions = Fixtures.versions()
        assertTrue("the bundle declares no Facebook build", versions.isNotEmpty())
        return versions.associateWith { version -> Fixtures.files { it.extension == "apkm" && it.name.contains("-$version-") } }
    }

    private class Found(
        val helper: ClassDef,
        val doubleTapLike: Method,
        val component: ClassDef,
        val view: ClassDef,
        val heart: Method,
        val button: ClassDef,
        val click: Method,
        val handlers: List<ClassDef>,
        val attachmentClass: ClassDef,
        val owners: List<ClassDef>,
        val activity: ClassDef,
        val feedbackParams: ClassDef,
        val holder: ClassDef,
        val dock: ClassDef,
        /** The classes holding the reaction picker's log name, and the touch interceptor its popup gets. */
        val pickerHolders: List<ClassDef>,
        val interceptor: ClassDef,
        /** The interceptor's onTouch and the fields it reads the tray's pill through. */
        val tray: TrayTouch,
        /** How the extension reads which reaction each place in a tray holds, and the classes that takes (#607). */
        val places: TrayReactions,
        val placeClasses: List<ClassDef>,
    )

    /** Every class in [bundle] declaring a field of [type], what the patch's reference index hands it and more. */
    private fun keeping(bundle: File, type: String): List<ClassDef> {
        val found = mutableListOf<ClassDef>()
        FixtureDex.forEach(bundle) { dex ->
            for (classDef in dex.classes) {
                if (classDef.fields.any { it.type == type }) found += ImmutableClassDef.of(classDef)
            }
        }
        return found
    }

    /** The classes the patch reads in [bundle], each the only one of its kind. */
    private fun read(bundle: File): Found {
        val name = bundle.name
        val helpers = FixtureDex.classesHolding(bundle, MUTATE_LIKE)
        val like = helpers.flatMap { it.methods }.filter(::isReelLike).also {
            assertEquals("$name: reel likes holding \"$MUTATE_LIKE\"", 1, it.size)
        }.single()
        val helper = helpers.single { it.type == like.definingClass }
        val doubleTapLike = doubleTapLikes(helper).also { assertEquals("$name: double-tap likes", 1, it.size) }.single()

        val component = FixtureDex.classesHolding(bundle, GESTURE_REACTION).filter(::isGestureReactionComponent)
            .also { assertEquals("$name: gesture components", 1, it.size) }.single()
        val viewType = mountedView(component) ?: throw AssertionError("$name: the component makes no one view")
        val view = FixtureDex.classes(bundle, setOf(viewType)).getValue(viewType)
        val heart = hearts(view).also { assertEquals("$name: hearts", 1, it.size) }.single()
        val ownerTypes = setOf(viewType) + typesMadeBy(view) + typesMadeBy(component)
        val owners = classesWithAncestors(bundle, ownerTypes).values.toList()

        val buttons = FixtureDex.classesHolding(bundle, COMMENT_TAP).mapNotNull { owner ->
            owner.methods.singleOrNull { isCommentClick(it, owner) }?.let { owner to it }
        }
        assertEquals("$name: classes with a click handler holding \"$COMMENT_TAP\"", 1, buttons.size)
        val (button, click) = buttons.single()

        val handlers = FixtureDex.classesHolding(bundle, SPEED_UP_LOG).filter(::isLongPressHandler)
        assertTrue("$name: no long-press handler", handlers.isNotEmpty())

        val attachmentClass = FixtureDex.classesHolding(bundle, HEART_RISE).single { owner ->
            owner.methods.any { isAttachmentDoubleTap(it, doubleTapLike) }
        }
        val activity = FixtureDex.classes(bundle, setOf(FRAGMENT_ACTIVITY)).getValue(FRAGMENT_ACTIVITY)
        assertEquals("$name: FbFragmentActivity's touch dispatches", 1, touchDispatches(activity).size)
        val feedbackParams = FixtureDex.classes(bundle, setOf(FEEDBACK_PARAMS)).getValue(FEEDBACK_PARAMS)
        val holderType = sheetCalls(click, doubleTapLike.parameterTypes[0].toString()).holder
        val holder = FixtureDex.classes(bundle, setOf(holderType)).getValue(holderType)
        val dock = FixtureDex.classes(bundle, setOf(UFI_DOCK))[UFI_DOCK] ?: throw AssertionError("$name: no $UFI_DOCK")
        val pickerHolders = FixtureDex.classesHolding(bundle, DOCK_NAME)
        val picker = pickerHolders.flatMap { it.methods }.filter(::isReactionPicker)
            .also { assertEquals("$name: reaction pickers", 1, it.size) }.single()
        val tray = trayTouch(picker) { type -> FixtureDex.classes(bundle, setOf(type))[type] }
        val interceptor = FixtureDex.classes(bundle, setOf(tray.touch.definingClass)).getValue(tray.touch.definingClass)
        val places = trayReactions(
            dock,
            pickerHolders.single { it.type == picker.definingClass },
            classOf = { type -> FixtureDex.classes(bundle, setOf(type))[type] },
            reactions = FixtureDex.classesHolding(bundle, FEEDBACK_REACTION_LABEL),
            keeping = { type -> keeping(bundle, type) },
        )
        val placeTypes = setOf(places.item, places.faceType, places.model, places.id.definingClass)
        val placeClasses = FixtureDex.classes(bundle, placeTypes).values.toList()
        assertEquals("$name: the classes a tray's places are read through", placeTypes, placeClasses.map { it.type }.toSet())
        return Found(helper, doubleTapLike, component, view, heart, button, click, handlers, attachmentClass, owners, activity,
            feedbackParams, holder, dock, pickerHolders, interceptor, tray, places, placeClasses)
    }

    @Test
    fun `on each declared build the anchors are found and unique`() {
        val checked = mutableSetOf<String>()
        for ((version, bundles) in declaredBundles()) {
            for (bundle in bundles) {
                val name = bundle.name
                val found = read(bundle)
                val itemType = found.doubleTapLike.parameterTypes[0].toString()

                // Positive control: the Comment button object is public, its click handler public, and its
                // constructor takes the reel's type once.
                assertTrue("$name: ${found.button.type} isn't public", AccessFlags.PUBLIC.isSet(found.button.accessFlags))
                assertTrue("$name: the click handler isn't public", AccessFlags.PUBLIC.isSet(found.click.accessFlags))
                val constructor = found.button.methods.single { it.name == "<init>" }
                assertEquals("$name: the constructor takes the reel once", 1,
                    constructor.parameterTypes.count { it.toString() == itemType })
                assertTrue("$name: the constructor needs 1 to 14 locals", constructor.localRegisterCount() in 1..14)
                assertTrue("$name: the constructor returns", constructor.code().any { it.opcode == Opcode.RETURN_VOID })

                // The heart is static (the event, the view); the double-tap like has a free local.
                assertEquals("$name: the heart's parameters", listOf(MOTION_EVENT, found.view.type),
                    found.heart.parameterTypes.map(CharSequence::toString))
                assertTrue("$name: the double-tap like has no free local", found.doubleTapLike.localRegisterCount() >= 1)

                // Each long-press handler: the reel it captured, one invoke, one Unit return, a free local.
                for (handler in found.handlers) {
                    assertTrue("$name: ${handler.type} keeps no $ITEM_FIELD", handler.fields.any { it.name == ITEM_FIELD })
                    val invoke = handler.methods.single(::isInvoke)
                    assertEquals("$name: ${handler.type}'s Unit returns", 1, unitReturns(invoke).size)
                    assertTrue("$name: ${handler.type}'s invoke has no free local", invoke.localRegisterCount() >= 1)
                }
                // The control: the click handler is the only static method of the button that holds the log name.
                assertEquals("$name: click handlers", 1, found.button.methods.count { isCommentClick(it, found.button) })

                // Clean mode: how the click builds and shows the sheet, with its own log names and number,
                // and each handler keeps what that takes and has one constructor taking the reel once.
                val sheet = sheetCalls(found.click, itemType)
                assertEquals("$name: the click's log names", listOf("unknown", "vdd_comment_button"), sheet.names)
                assertEquals("$name: the click's number", 0x18, sheet.number)
                assertEquals("$name: the sheet is shown from what was built", sheet.build.returnType, sheet.show.parameterTypes.last().toString())
                // 590 hands the show the session between the context and the sheet (arm64 `LX/0D79;->A02`, read 2026-12-13).
                assertEquals("$name: the show takes the session", name.contains("-590."), sheet.show.parameterTypes.size == 3)
                assertEquals("$name: the story is merged with the reel", sheet.story.returnType, sheet.merge.parameterTypes[1].toString())
                assertTrue("$name: the merged story fits the wrap",
                    sheet.wrap.parameterTypes.single().toString() in setOf(sheet.merge.returnType, OBJECT))
                val kept = mapOf(ITEM_FIELD to itemType, SESSION_FIELD to FB_USER_SESSION, ENVIRONMENT_FIELD to sheet.environment,
                    STORY_FIELD to sheet.holder, CONFIG_FIELD to sheet.config)
                for (handler in found.handlers) {
                    kept.forEach { (field, type) ->
                        assertEquals("$name: ${handler.type}'s $field", type, handler.fields.singleOrNull { it.name == field }?.type)
                    }
                    val init = handler.methods.single { it.name == "<init>" }
                    assertEquals("$name: ${handler.type}'s constructor takes the reel once", 1,
                        init.parameterTypes.count { it.toString() == itemType })
                    assertTrue("$name: ${handler.type}'s constructor needs 1 to 14 locals", init.localRegisterCount() in 1..14)
                }
                // The controls' handler keeps no story holder, so the helper makes one: the holder has one
                // public (reel, Integer) constructor, and its story getter derives a story from the reel.
                val holderInit = holderInit(found.holder, itemType)
                assertEquals("$name: the holder's constructor", listOf(itemType, INTEGER), holderInit.parameterTypes.map(CharSequence::toString))
                val getter = found.holder.methods.single { key(it) == key(sheet.story) }
                assertTrue("$name: the holder's story getter derives no story from the reel", getter.code().any { call ->
                    call.opcode in setOf(Opcode.INVOKE_STATIC, Opcode.INVOKE_STATIC_RANGE) &&
                        call.call?.let { it.parameterTypes.firstOrNull()?.toString() == itemType && it.returnType == GRAPHQL_STORY } == true
                })

                // The keyboard flag toString labels is a final boolean of the sheet's parameters, and it is
                // the one the sheet's first-load keyboard step reads.
                val keyboard = keyboardFlag(found.feedbackParams) ?: throw AssertionError("$name: no boolean after \"$KEYBOARD_LABEL\"")
                val declared = found.feedbackParams.fields.single { it.name == keyboard.name }
                assertTrue("$name: ${keyboard.name} isn't final", AccessFlags.FINAL.isSet(declared.accessFlags))
                val firstLoads = FixtureDex.classesHolding(bundle, KEYBOARD_STEP).flatMap { it.methods }
                    .filter { app.morphe.patches.facebook.feed.holdsString(it, KEYBOARD_STEP) }
                assertEquals("$name: methods holding \"$KEYBOARD_STEP\"", 1, firstLoads.size)
                assertTrue("$name: the first-load keyboard step doesn't read ${keyboard.name}",
                    firstLoads.single().code().any { it.opcode == Opcode.IGET_BOOLEAN && it.field.toString() == keyboard.toString() })
                val builds = found.feedbackParams.methods.filter { it.name == "<init>" }
                assertEquals("$name: FeedbackParams' constructors", 2, builds.size)
                val build = builds.single { it.parameterTypes.map(CharSequence::toString) != listOf(PARCEL) }
                val store = keyboardStore(build, keyboard)
                assertNotNull("$name: the builder constructor doesn't store ${keyboard.name} once from a register it drops", store)
                assertTrue("$name: the store isn't on the object the constructor made",
                    (build.code()[store!!] as TwoRegisterInstruction).registerB == build.localRegisterCount())
                // The control: the phone builds' constructor reuses the object's register before it returns,
                // so a hook reading the flag back at a return verifies on no device, and the guard says so.
                // The Android 9 build's keeps its object to the end, and the guard lets that one through.
                val returnAt = build.code().withIndex().filter { it.value.opcode == Opcode.RETURN_VOID }.map { it.index }
                assertTrue("$name: the builder constructor never returns", returnAt.isNotEmpty())
                val android9 = name.substringAfter("-$version-").contains("-minapi")
                assertEquals("$name: whether the guard finds the builder constructor's object intact at its returns",
                    android9, runCatching { build.requireThisIntact("control", returnAt) }.isSuccess)

                // Hold a feed photo or video to react (#454): the reaction tray has the one constructor read from 587,
                // taking a Context and the session, and holds the tray in this at each return.
                val docks = dockConstructors(found.dock)
                assertEquals("$name: the tray's constructors", listOf(listOf(CONTEXT, FB_USER_SESSION)),
                    docks.map { init -> init.parameterTypes.map(CharSequence::toString) })
                // The control: the reaction picker Like's long press runs news up this same tray.
                val pickers = FixtureDex.classesHolding(bundle, DOCK_NAME).flatMap { it.methods }.filter(::isReactionPicker)
                assertTrue("$name: no reaction picker news up the tray", pickers.isNotEmpty() && pickers.all { picker ->
                    picker.code().any { it.opcode == Opcode.NEW_INSTANCE && (it as ReferenceInstruction).reference.toString() == UFI_DOCK }
                })

                // The popup's touch interceptor the picker gives the tray: an OnTouchListener whose onTouch
                // reads the tray and asks whether the popup still shows, as 588's LX/0jlw does.
                val trayTouch = found.interceptor.methods.single { it.name == "onTouch" }
                assertTrue("$name: ${found.interceptor.type} isn't an OnTouchListener",
                    found.interceptor.interfaces.any { it.toString() == ON_TOUCH_LISTENER })
                assertEquals("$name: the interceptor's onTouch", listOf(VIEW, MOTION), trayTouch.parameterTypes.map(CharSequence::toString))
                assertTrue("$name: the interceptor's onTouch has fewer than 4 free locals", trayTouch.localRegisterCount() >= 4)
                // It reads the tray's pill as 588's does: its own field holds the picker, which holds
                // the tray (the class RopeStyleUFIDockView extends), whose drawable it measures.
                val tray = found.tray
                assertEquals("$name: the interceptor's own field", found.interceptor.type, tray.controller.definingClass)
                assertTrue("$name: the tray's field isn't the picker's (${tray.dock.definingClass})",
                    found.pickerHolders.any { it.type == tray.dock.definingClass } && tray.controller.type == tray.dock.definingClass)
                assertTrue("$name: the pill's class ${tray.pill.definingClass} isn't the tray's",
                    tray.pill.definingClass in listOf(found.dock.type, found.dock.superclass) && tray.dock.type == tray.pill.definingClass)
                assertEquals("$name: the pill", DRAWABLE, tray.pill.type)
                assertTrue("$name: the interceptor's onTouch doesn't read the tray", trayTouch.code().any {
                    it.opcode == Opcode.CHECK_CAST && (it as ReferenceInstruction).reference.toString() == UFI_DOCK
                })
                assertTrue("$name: the interceptor's onTouch doesn't ask whether the popup shows", trayTouch.code().any {
                    it.call?.let { call -> call.definingClass == POPUP_WINDOW && call.name == "isShowing" } == true
                })
                // The control: the picker sets this one interceptor, and no other listener it news up is taken.
                val pickerCode = pickers.single().code()
                val listenersMade = pickerCode.filter { it.opcode == Opcode.NEW_INSTANCE }.map { (it as ReferenceInstruction).reference.toString() }
                assertTrue("$name: the picker never news up ${found.interceptor.type}", found.interceptor.type in listenersMade)
                assertEquals("$name: the picker's setTouchInterceptor calls", 1,
                    pickerCode.count { it.call?.let { call -> call.definingClass == POPUP_WINDOW && call.name == SET_TOUCH_INTERCEPTOR } == true })

                // #607: the tray's accessibility helper numbers its nodes by the tray's list, the one the
                // extension reads, and lists one node more after them (-3, a label), so a tray of seven
                // reactions lists 8. A click on node n hands the tray the place at n of that list.
                val places = found.places
                assertEquals("$name: the tray's list", listOf(UFI_DOCK, TRAY_LIST), listOf(places.list.definingClass, places.list.type))
                val listed = FixtureDex.methodsWhere(bundle, { true }) { method ->
                    method.name == "getVisibleVirtualViews" &&
                        method.implementation?.instructions?.any { it.field?.toString() == places.list.toString() } == true
                }
                assertEquals("$name: accessibility helpers listing the tray's places", 1, listed.size)
                assertTrue("$name: the helper lists no label node after the places", listed.single().code().any {
                    it.opcode == Opcode.CONST_4 && (it as NarrowLiteralInstruction).narrowLiteral == -3
                })
                val clicks = FixtureDex.methodsWhere(bundle, { true }) { method ->
                    method.definingClass == listed.single().definingClass && method.name == "onPerformActionForVirtualView" &&
                        method.implementation != null
                }
                assertTrue("$name: the helper's click doesn't take a place of the list", clicks.singleOrNull()?.code()?.let { code ->
                    code.any { it.field?.toString() == places.list.toString() } &&
                        code.any { it.opcode == Opcode.CHECK_CAST && (it as ReferenceInstruction).reference.toString() == places.item }
                } == true)
                // Each place keeps what it shows, an interface that says whether it's still a placeholder;
                // the one kind of it keeping a FeedbackReaction does so in a field, and the reaction's id
                // is the int its toString writes first. All of it public, as the helper reads it from the
                // extension's package.
                val byType = found.placeClasses.associateBy { it.type }
                val face = byType.getValue(places.faceType)
                assertTrue("$name: what a place shows isn't an interface", AccessFlags.INTERFACE.isSet(face.accessFlags))
                assertTrue("$name: what a place shows has no $PLACEHOLDER()Z",
                    face.methods.any { it.name == PLACEHOLDER && it.returnType == "Z" && it.parameterTypes.isEmpty() })
                assertTrue("$name: ${places.model} doesn't show a place",
                    byType.getValue(places.model).interfaces.any { it.toString() == places.faceType })
                assertEquals("$name: the reaction's id", "I", places.id.type)
                val reaction = byType.getValue(places.id.definingClass)
                assertEquals("$name: the model keeps the reaction", reaction.type, places.reaction.type)
                val written = reaction.methods.single { it.name == "toString" }.code()
                val labelAt = written.indexOfFirst { (it as? ReferenceInstruction)?.reference?.let { ref -> (ref as? StringReference)?.string } == FEEDBACK_REACTION_LABEL }
                val idAt = written.indexOfFirst { it.opcode == Opcode.IGET && it.field?.toString() == places.id.toString() }
                assertTrue("$name: toString doesn't read the id before its label", idAt in 0 until labelAt)
                (found.placeClasses + found.dock).forEach { owner ->
                    assertTrue("$name: ${owner.type} isn't public", AccessFlags.PUBLIC.isSet(owner.accessFlags))
                }
                listOf(places.list, places.face, places.reaction, places.id).forEach { field ->
                    val owner = (found.placeClasses + found.dock).single { it.type == field.definingClass }
                    assertTrue("$name: $field isn't public", owner.fields.single { it.name == field.name }.let { AccessFlags.PUBLIC.isSet(it.accessFlags) })
                }
                checked += version
            }
        }
        assertEquals("a declared build has no fixture", declaredBundles().keys, checked)
    }

    @Test
    fun `on each declared build the patch applies after Turn off double tap to like and every hook sits where it's claimed`() {
        val checked = mutableSetOf<String>()
        for ((version, bundles) in declaredBundles()) {
            for (bundle in bundles) {
                val name = bundle.name
                val found = read(bundle)
                val classes = (listOf(found.helper, found.component, found.view, found.attachmentClass, found.button, found.activity, found.feedbackParams, found.holder, found.dock, found.interceptor) +
                    found.owners + found.handlers + found.pickerHolders + found.placeClasses + feedPhotoFixtureClasses(bundle)).distinctBy { it.type } +
                    ExtensionDex.classDef(SETTINGS_STATUS) + ExtensionDex.classDef(REEL_GESTURES) + ExtensionDex.classDef(REACTION_HOLD)
                val context = PatchContexts.of(classes)
                turnOffDoubleTapLikePatch.execute(context)

                // The old patch changed the helper, the view and the heart; what this one needs is still found.
                val anchors = context.findGestureAnchors()
                assertEquals("$name: the button", found.button.type, anchors.button.type)
                assertEquals("$name: the heart", found.heart.name, anchors.heart.name)
                assertEquals("$name: the handlers", found.handlers.map { it.type }.toSet(),
                    anchors.handlers.map { it.invoke.definingClass }.toSet())
                val before = anchors.handlers.associate { it.invoke.definingClass to it.invoke.code() }
                val madeBefore = anchors.handlers.associate { it.constructor.definingClass to it.constructor.code() }
                val heartBefore = anchors.heart.code()
                val doubleTapBefore = anchors.doubleTapLike.code()
                val constructorBefore = anchors.constructor.code()
                val dispatchBefore = anchors.dispatch.code()
                val paramsBefore = anchors.params.code()
                val storeBefore = keyboardStore(anchors.params, anchors.keyboard)!!
                val docksBefore = anchors.docks.associate { key(it) to it.code() }
                assertEquals("$name: the tray's touch interceptor", found.interceptor.type, anchors.trayTouch.touch.definingClass)
                val trayTouchBefore = anchors.trayTouch.touch.code()
                context.applyGestureAnchors(anchors)

                fun patched(method: Method): Method =
                    context.mutableClassDefBy(method.definingClass).methods.single { sameMethod(it, method) }

                // A double tap: the reel copied down and asked about before anything else runs.
                val doubleTap = patched(anchors.doubleTapLike).code()
                assertEquals("$name: the double tap's first instruction", Opcode.MOVE_OBJECT_FROM16, doubleTap[0].opcode)
                assertEquals("$name: the reel the double tap hands on",
                    anchors.doubleTapLike.localRegisterCount() + 1, (doubleTap[0] as TwoRegisterInstruction).registerB)
                assertEquals("$name: the double tap's question", DOUBLE_TAP, doubleTap[1].call.toString())
                assertEquals("$name: shape of the double tap's hook",
                    listOf(Opcode.MOVE_OBJECT_FROM16, Opcode.INVOKE_STATIC, Opcode.MOVE_RESULT, Opcode.IF_EQZ, Opcode.RETURN_VOID),
                    doubleTap.take(5).map { it.opcode })
                assertEquals("$name: the rest of the double tap like is Facebook's",
                    doubleTapBefore.map { it.opcode }, doubleTap.drop(5).map { it.opcode })

                // The heart: the view first, the rest untouched.
                val heart = patched(anchors.heart).code()
                assertEquals("$name: the heart's first call", NOTE_VIEW, heart[0].call.toString())
                // An inserted instruction can add or drop the alignment NOP before the heart's array payload.
                assertEquals("$name: the heart's rest", heartBefore.map { it.opcode }.filter { it != Opcode.NOP },
                    heart.drop(1).map { it.opcode }.filter { it != Opcode.NOP })

                // The button's constructor: the reel and the object before every return.
                val constructor = patched(anchors.constructor).code()
                val returns = constructorBefore.count { it.opcode == Opcode.RETURN_VOID }
                assertEquals("$name: constructor hooks", returns, constructor.count { it.call.toString() == REMEMBER })
                assertEquals("$name: constructor instructions added", constructorBefore.size + 2 * returns, constructor.size)
                constructor.withIndex().filter { it.value.opcode == Opcode.RETURN_VOID }.forEach { (index, _) ->
                    assertEquals("$name: remember sits before the return", REMEMBER, constructor[index - 1].call.toString())
                    assertEquals("$name: the reel is copied first", Opcode.MOVE_OBJECT_FROM16, constructor[index - 2].opcode)
                }

                // Each long-press handler asks first, then returns the Unit it returned before.
                for (hook in anchors.handlers) {
                    val handler = patched(hook.invoke).code()
                    assertEquals("$name: ${hook.invoke.definingClass}'s question", LONG_PRESS, handler[0].call.toString())
                    assertEquals("$name: shape of the long-press hook",
                        listOf(Opcode.INVOKE_STATIC_RANGE, Opcode.MOVE_RESULT, Opcode.IF_EQZ, Opcode.SGET_OBJECT, Opcode.RETURN_OBJECT),
                        handler.take(5).map { it.opcode })
                    assertEquals("$name: the Unit it returns", hook.unit.toString(), handler[3].field.toString())
                    assertEquals("$name: the rest of the handler is Facebook's",
                        before.getValue(hook.invoke.definingClass).map { it.opcode }, handler.drop(5).map { it.opcode })

                    // Its constructor: the handler and its reel before every return.
                    val made = patched(hook.constructor).code()
                    val madeOriginal = madeBefore.getValue(hook.constructor.definingClass)
                    val ends = madeOriginal.count { it.opcode == Opcode.RETURN_VOID }
                    assertEquals("$name: ${hook.constructor.definingClass}'s constructor hooks", ends,
                        made.count { it.call.toString() == REMEMBER_HANDLER })
                    assertEquals("$name: handler constructor instructions added", madeOriginal.size + 2 * ends, made.size)
                    made.withIndex().filter { it.value.opcode == Opcode.RETURN_VOID }.forEach { (index, _) ->
                        assertEquals("$name: rememberHandler sits before the return", REMEMBER_HANDLER, made[index - 1].call.toString())
                        assertEquals("$name: the reel is copied first", Opcode.MOVE_OBJECT_FROM16, made[index - 2].opcode)
                        assertEquals("$name: the reel copied is the one the constructor takes",
                            hook.constructor.localRegisterCount() + 1 + hook.itemParameter,
                            (made[index - 2] as TwoRegisterInstruction).registerB)
                    }
                }

                // Clean mode: the helper the patch adds builds the sheet with the click's calls in one
                // range, then shows it, and the stub hands it its six objects.
                val sheet = anchors.sheet
                val helper = context.mutableClassDefBy(REEL_GESTURES).methods.single { it.name == SHEET_HELPER }
                val itemType = anchors.doubleTapLike.parameterTypes[0].toString()
                assertEquals("$name: the helper's parameters",
                    listOf(VIEW, FB_USER_SESSION, itemType, sheet.environment, sheet.holder, sheet.config),
                    helper.parameterTypes.map(CharSequence::toString))
                assertTrue("$name: the helper isn't public static",
                    AccessFlags.PUBLIC.isSet(helper.accessFlags) && AccessFlags.STATIC.isSet(helper.accessFlags))
                val helperCode = helper.code()
                val buildCall = helperCode.single { it.call?.let(::key) == key(sheet.build) } as RegisterRangeInstruction
                assertEquals("$name: the builder's range", listOf(0, sheet.build.parameterTypes.size),
                    listOf(buildCall.startRegister, buildCall.registerCount))
                // The number sits right before the two booleans, wherever 585's List pushed it.
                val numberWrite = helperCode.subList(0, helperCode.indexOf(buildCall as Instruction)).last {
                    (it as? OneRegisterInstruction)?.registerA == sheet.numberArgument
                }
                assertEquals("$name: the helper's number", sheet.number, (numberWrite as NarrowLiteralInstruction).narrowLiteral)
                // 587 takes the reel's feedback in v4 (v5 from 590): the helper hands null, and the builder reads the props' own.
                val beforeBuild = helperCode.subList(0, helperCode.indexOf(buildCall as Instruction))
                val feedbackWrite = beforeBuild.last { (it as? OneRegisterInstruction)?.registerA == sheet.feedbackArgument }
                assertEquals("$name: the helper's feedback", listOf(Opcode.CONST_4, 0),
                    listOf(feedbackWrite.opcode, (feedbackWrite as NarrowLiteralInstruction).narrowLiteral))
                // Every argument the builder types as the reel gets the reel: v3, and from 590 v4 copied from it.
                val reelArguments = sheet.build.parameterTypes.withIndex().filter { it.value.toString() == itemType }.map { it.index }
                assertEquals("$name: where the builder takes the reel", if (sheet.build.parameterTypes.size == 21) listOf(3, 4) else listOf(3),
                    reelArguments)
                for (argument in reelArguments.drop(1)) {
                    val copy = beforeBuild.last { (it as? OneRegisterInstruction)?.registerA == argument }
                    assertEquals("$name: the reel again in v$argument", listOf(Opcode.MOVE_OBJECT, 3),
                        listOf(copy.opcode, (copy as TwoRegisterInstruction).registerB))
                }
                val calls = helperCode.mapNotNull { it.call?.let(::key) }
                listOf(sheet.surface, sheet.story, sheet.merge, sheet.wrap, sheet.build, sheet.show).map(::key).forEach {
                    assertTrue("$name: the helper never calls $it", it in calls)
                }
                // The sheet is shown with the context (v0), the session where the show takes it (v2), and the built sheet (v1).
                val showCall = helperCode.single { it.call?.let(::key) == key(sheet.show) } as FiveRegisterInstruction
                assertEquals("$name: what the show is handed", if (sheet.show.parameterTypes.size == 3) listOf(0, 2, 1) else listOf(0, 1),
                    listOf(showCall.registerC, showCall.registerD, showCall.registerE).take(showCall.registerCount))
                assertEquals("$name: the helper's log names", sheet.names,
                    helperCode.mapNotNull { ((it as? ReferenceInstruction)?.reference as? StringReference)?.string })
                // With no story holder, the helper makes one from the reel right before asking it for the story.
                val storyAt = helperCode.indexOfFirst { it.call?.let(::key) == key(sheet.story) }
                assertEquals("$name: the holder made before the story is asked for",
                    listOf(Opcode.IF_NEZ, Opcode.NEW_INSTANCE, Opcode.CONST_4, Opcode.INVOKE_DIRECT),
                    helperCode.subList(storyAt - 4, storyAt).map { it.opcode })
                assertEquals("$name: the holder made", sheet.holder, (helperCode[storyAt - 3] as ReferenceInstruction).reference.toString())
                assertEquals("$name: the holder's constructor called", key(anchors.holderInit), helperCode[storyAt - 1].call?.let(::key))
                // 587's builder takes the props in v6 (the feedback moved ahead of the surface), so v7 holds the null;
                // 590's second reel moves both one on.
                assertEquals("$name: where the props go", if (sheet.build.parameterTypes.size == 21) 7 else 6, sheet.propsArgument)
                assertEquals("$name: the reel and a null Integer handed to it", listOf(sheet.propsArgument, 3, sheet.propsArgument + 1),
                    (helperCode[storyAt - 1] as FiveRegisterInstruction).let { listOf(it.registerC, it.registerD, it.registerE) })
                val sheetStub = context.mutableClassDefBy(REEL_GESTURES).methods.single { it.name == SHEET_STUB }.code()
                val handOff = sheetStub.single { it.call?.name == SHEET_HELPER } as RegisterRangeInstruction
                assertEquals("$name: the stub hands the helper its six objects", 6, handOff.registerCount)
                assertEquals("$name: the stub casts each object first", 6, sheetStub.count { it.opcode == Opcode.CHECK_CAST })

                // Every touch: the activity and the event (p0 and p1) handed over first, the rest Facebook's.
                val dispatch = patched(anchors.dispatch)
                val touch = dispatch.code()
                assertEquals("$name: the touch hook", FEED_PRESS, touch[0].call.toString())
                val range = touch[0] as RegisterRangeInstruction
                assertEquals("$name: the touch hook's registers", listOf(dispatch.implementation!!.registerCount - 2, 2),
                    listOf(range.startRegister, range.registerCount))
                assertEquals("$name: the rest of the dispatch is Facebook's", dispatchBefore.map { it.opcode },
                    touch.drop(1).map { it.opcode })

                // The sheet's parameters: the value the constructor stores in the keyboard flag, asked about
                // right before the store, in the store's own register and no other.
                val params = patched(anchors.params).code()
                assertEquals("$name: keyboard hooks", 1, params.count { it.call.toString() == KEYBOARD })
                assertEquals("$name: keyboard instructions added", paramsBefore.size + 2, params.size)
                val hook = params.indexOfFirst { it.call.toString() == KEYBOARD }
                assertEquals("$name: the hook sits where the store was", storeBefore, hook)
                assertEquals("$name: shape of the keyboard hook", listOf(Opcode.INVOKE_STATIC, Opcode.MOVE_RESULT, Opcode.IPUT_BOOLEAN),
                    params.subList(hook, hook + 3).map { it.opcode })
                val value = (paramsBefore[storeBefore] as TwoRegisterInstruction).registerA
                val ask = params[hook] as FiveRegisterInstruction
                assertEquals("$name: the hook asks about the stored value alone", listOf(1, value), listOf(ask.registerCount, ask.registerC))
                assertEquals("$name: the answer goes where the store reads", value, (params[hook + 1] as OneRegisterInstruction).registerA)
                assertEquals("$name: the store is Facebook's", listOf(anchors.keyboard.toString(), value),
                    listOf(params[hook + 2].field.toString(), (params[hook + 2] as TwoRegisterInstruction).registerA))
                assertEquals("$name: the rest of the constructor is Facebook's", paramsBefore.map { it.opcode },
                    (params.take(hook) + params.drop(hook + 2)).map { it.opcode })

                // Each reaction tray: handed over (this, in one range) right before every return, the rest Facebook's.
                assertEquals("$name: the tray's constructors hooked", 1, anchors.docks.size)
                for (init in anchors.docks) {
                    val original = docksBefore.getValue(key(init))
                    val made = patched(init).code()
                    val ends = original.count { it.opcode == Opcode.RETURN_VOID }
                    assertEquals("$name: tray hooks", ends, made.count { it.call.toString() == DOCK_MADE })
                    assertEquals("$name: tray instructions added", original.size + ends, made.size)
                    made.withIndex().filter { it.value.opcode == Opcode.RETURN_VOID }.forEach { (index, _) ->
                        val handOver = made[index - 1] as RegisterRangeInstruction
                        assertEquals("$name: the tray handed over before the return", DOCK_MADE, made[index - 1].call.toString())
                        assertEquals("$name: the tray handed over is this", listOf(init.localRegisterCount(), 1),
                            listOf(handOver.startRegister, handOver.registerCount))
                    }
                    assertEquals("$name: the rest of the tray's constructor is Facebook's", original.map { it.opcode },
                        made.filter { it.call.toString() != DOCK_MADE }.map { it.opcode })
                }

                // The tray's touch interceptor: the tray's pill read from this through the picker and the
                // tray, nulls skipped, then the popup's view, the event and the pill (p1, p2 and the pill,
                // in v1 to v3) asked about first, true returned at once, the rest Facebook's.
                val intercepted = patched(anchors.trayTouch.touch)
                val trayTouch = intercepted.code()
                val registers = intercepted.implementation!!.registerCount
                assertEquals("$name: shape of the interceptor's hook",
                    listOf(Opcode.CONST_4, Opcode.MOVE_OBJECT_FROM16, Opcode.IGET_OBJECT, Opcode.IF_EQZ, Opcode.IGET_OBJECT,
                        Opcode.IF_EQZ, Opcode.IGET_OBJECT, Opcode.MOVE_OBJECT_FROM16, Opcode.MOVE_OBJECT_FROM16,
                        Opcode.INVOKE_STATIC_RANGE, Opcode.MOVE_RESULT, Opcode.IF_EQZ, Opcode.CONST_4, Opcode.RETURN),
                    trayTouch.take(14).map { it.opcode })
                fun moved(at: Int) = (trayTouch[at] as TwoRegisterInstruction).let { listOf(it.registerA, it.registerB) }
                fun fieldRead(at: Int) = (trayTouch[at] as TwoRegisterInstruction).let { listOf(it.registerA, it.registerB) } to
                    ((trayTouch[at] as ReferenceInstruction).reference as FieldReference).let { "${it.definingClass}->${it.name}:${it.type}" }
                fun FieldReference.descriptor() = "${this.definingClass}->${this.name}:${this.type}"
                assertEquals("$name: the pill starts null", listOf(3, 0),
                    listOf((trayTouch[0] as OneRegisterInstruction).registerA, (trayTouch[0] as NarrowLiteralInstruction).narrowLiteral))
                assertEquals("$name: this", listOf(0, registers - 3), moved(1))
                assertEquals("$name: the picker", listOf(0, 0) to found.tray.controller.descriptor(), fieldRead(2))
                assertEquals("$name: the tray", listOf(0, 0) to found.tray.dock.descriptor(), fieldRead(4))
                assertEquals("$name: the pill", listOf(3, 0) to found.tray.pill.descriptor(), fieldRead(6))
                assertEquals("$name: the view and the event", listOf(listOf(1, registers - 2), listOf(2, registers - 1)), listOf(moved(7), moved(8)))
                assertEquals("$name: the interceptor's question", TRAY_TOUCHED, trayTouch[9].call.toString())
                val asked = trayTouch[9] as RegisterRangeInstruction
                assertEquals("$name: the interceptor hands v1 to v3", listOf(1, 3), listOf(asked.startRegister, asked.registerCount))
                assertEquals("$name: the interceptor answers true", 1, (trayTouch[12] as NarrowLiteralInstruction).narrowLiteral)
                assertEquals("$name: the rest of the interceptor is Facebook's", trayTouchBefore.map { it.opcode },
                    trayTouch.drop(14).map { it.opcode })

                // #607: the key stub hands the tray and the place (p0, p1) to the helper the patch adds and
                // returns its answer; the helper, with one register of its own, reads the place the way the
                // tray's accessibility helper does and answers the reaction's id, -1 for anything else in a
                // place and -2 for no tray or a place past the end.
                val places = anchors.trayReactions
                assertEquals("$name: the places read", listOf(found.places.list, found.places.face, found.places.reaction, found.places.id).map { it.toString() },
                    listOf(places.list, places.face, places.reaction, places.id).map { it.toString() })
                val keyHelper = context.mutableClassDefBy(REACTION_HOLD).methods.single { it.name == REACTION_KEY_HELPER }
                assertEquals("$name: the key helper's parameters", listOf(OBJECT, "I"), keyHelper.parameterTypes.map(CharSequence::toString))
                assertEquals("$name: the key helper's answer", "I", keyHelper.returnType)
                assertEquals("$name: the key helper's registers", 3, keyHelper.implementation!!.registerCount)
                assertTrue("$name: the key helper isn't public static",
                    AccessFlags.PUBLIC.isSet(keyHelper.accessFlags) && AccessFlags.STATIC.isSet(keyHelper.accessFlags))
                val keyCode = keyHelper.code()
                assertEquals("$name: shape of the key helper",
                    listOf(Opcode.INSTANCE_OF, Opcode.IF_EQZ, Opcode.CHECK_CAST, Opcode.IGET_OBJECT, Opcode.IF_EQZ, Opcode.IF_LTZ,
                        Opcode.INVOKE_INTERFACE, Opcode.MOVE_RESULT, Opcode.IF_GE, Opcode.INVOKE_INTERFACE, Opcode.MOVE_RESULT_OBJECT,
                        Opcode.INSTANCE_OF, Opcode.IF_EQZ, Opcode.CHECK_CAST, Opcode.IGET_OBJECT, Opcode.IF_EQZ,
                        Opcode.INVOKE_INTERFACE, Opcode.MOVE_RESULT, Opcode.IF_NEZ,
                        Opcode.INSTANCE_OF, Opcode.IF_EQZ, Opcode.CHECK_CAST, Opcode.IGET_OBJECT, Opcode.IF_EQZ,
                        Opcode.IGET, Opcode.RETURN, Opcode.CONST_4, Opcode.RETURN, Opcode.CONST_4, Opcode.RETURN),
                    keyCode.map { it.opcode })
                fun typeAt(at: Int) = (keyCode[at] as ReferenceInstruction).reference.toString()
                assertEquals("$name: what the key helper casts to and reads",
                    listOf(UFI_DOCK, UFI_DOCK, places.list.toString(), "Ljava/util/List;->size()I", "Ljava/util/List;->get(I)Ljava/lang/Object;",
                        places.item, places.item, places.face.toString(), "${places.faceType}->$PLACEHOLDER()Z",
                        places.model, places.model, places.reaction.toString(), places.id.toString()),
                    listOf(0, 2, 3, 6, 9, 11, 13, 14, 16, 19, 21, 22, 24).map(::typeAt))
                assertEquals("$name: the key helper's answers", listOf(-1, -2),
                    listOf(26, 28).map { (keyCode[it] as NarrowLiteralInstruction).narrowLiteral })
                // Where each branch lands: no tray or past the end on -2, anything else in the place on -1.
                assertEquals("$name: the key helper's branches",
                    mapOf(1 to 28, 4 to 28, 5 to 28, 8 to 28, 12 to 26, 15 to 26, 18 to 26, 20 to 26, 23 to 26),
                    keyCode.withIndex().filter { it.value is BuilderOffsetInstruction }
                        .associate { (at, branch) -> at to (branch as BuilderOffsetInstruction).target.location.index })
                // It reads the place it's given (p1, after the one local) from the list it read off the tray.
                val get = keyCode[9] as FiveRegisterInstruction
                assertEquals("$name: the place read", listOf(2, 1, 2), listOf(get.registerCount, get.registerC, get.registerD))
                val keyStub = context.mutableClassDefBy(REACTION_HOLD).methods.single { it.name == REACTION_KEY_STUB }.code()
                assertEquals("$name: the key stub's hand-off", listOf(Opcode.INVOKE_STATIC, Opcode.MOVE_RESULT, Opcode.RETURN),
                    keyStub.take(3).map { it.opcode })
                assertEquals("$name: the key stub calls the helper", "$REACTION_HOLD->$REACTION_KEY_HELPER(${OBJECT}I)I", keyStub[0].call.toString())
                val handed = keyStub[0] as FiveRegisterInstruction
                val stubRegisters = context.mutableClassDefBy(REACTION_HOLD).methods.single { it.name == REACTION_KEY_STUB }.implementation!!.registerCount
                assertEquals("$name: the key stub hands its two parameters", listOf(2, stubRegisters - 2, stubRegisters - 1),
                    listOf(handed.registerCount, handed.registerC, handed.registerD))

                // The stub in the extension presses the button's click handler.
                val stub = context.mutableClassDefBy(REEL_GESTURES).methods.single { it.name == OPEN_STUB }.code()
                assertEquals("$name: the stub's press", "${found.button.type}->${found.click.name}", stub.first { it.opcode == Opcode.INVOKE_STATIC }.call!!.let { it.definingClass + "->" + it.name })
                assertEquals("$name: the stub answers true", 1, (stub.first { it.opcode == Opcode.CONST_4 } as NarrowLiteralInstruction).narrowLiteral)

                val status = context.mutableClassDefBy(SETTINGS_STATUS).methods.single { it.name == "doubleTapLike" }
                assertEquals("$name: the old patch's status is on", 1, (status.code()[0] as NarrowLiteralInstruction).narrowLiteral)
                checked += version
            }
        }
        assertEquals("a declared build has no fixture", declaredBundles().keys, checked)
    }

    @Test
    fun `the extension has the hooks`() {
        val extension = ExtensionDex.classDef(REEL_GESTURES)
        fun shape(name: String): String {
            val method = extension.methods.singleOrNull { it.name == name }
            assertNotNull("ReelGestures has no $name", method)
            assertTrue("$name isn't static", AccessFlags.STATIC.isSet(method!!.accessFlags))
            return "${method.definingClass}->${method.name}(${method.parameterTypes.joinToString("")})${method.returnType}"
        }
        assertEquals(REMEMBER, shape("remember"))
        assertEquals(NOTE_VIEW, shape("noteView"))
        assertEquals(DOUBLE_TAP, shape("doubleTap"))
        assertEquals(LONG_PRESS, shape("longPress"))
        assertEquals("$REEL_GESTURES->$OPEN_STUB(Ljava/lang/Object;Ljava/lang/Object;Z)Z", shape(OPEN_STUB))
        assertEquals(REMEMBER_HANDLER, shape("rememberHandler"))
        assertEquals("$REEL_GESTURES->$SHEET_STUB(${OBJECT.repeat(6)})Z", shape(SHEET_STUB))

        val feed = ExtensionDex.classDef("$EXTENSION_PACKAGE/reels/PostLongPress;")
        val touch = feed.methods.singleOrNull {
            it.name == "touch" && AccessFlags.PUBLIC.isSet(it.accessFlags) && it.parameterTypes.firstOrNull()?.toString() == "Landroid/app/Activity;"
        }
        assertNotNull("PostLongPress has no public touch(Activity, MotionEvent)", touch)
        assertTrue("touch isn't static", AccessFlags.STATIC.isSet(touch!!.accessFlags))
        assertEquals(FEED_PRESS, "${touch.definingClass}->${touch.name}(${touch.parameterTypes.joinToString("")})${touch.returnType}")

        val keyboard = feed.methods.singleOrNull { it.name == "keyboardOnFirstLoad" }
        assertNotNull("PostLongPress has no keyboardOnFirstLoad", keyboard)
        assertTrue("keyboardOnFirstLoad isn't public static",
            AccessFlags.PUBLIC.isSet(keyboard!!.accessFlags) && AccessFlags.STATIC.isSet(keyboard.accessFlags))
        assertEquals(KEYBOARD, "${keyboard.definingClass}->${keyboard.name}(${keyboard.parameterTypes.joinToString("")})${keyboard.returnType}")

        val reactions = ExtensionDex.classDef("$EXTENSION_PACKAGE/reels/ReactionHold;")
        val dockMade = reactions.methods.singleOrNull { it.name == "dockMade" }
        assertNotNull("ReactionHold has no dockMade", dockMade)
        assertTrue("dockMade isn't public static",
            AccessFlags.PUBLIC.isSet(dockMade!!.accessFlags) && AccessFlags.STATIC.isSet(dockMade.accessFlags))
        assertEquals(DOCK_MADE, "${dockMade.definingClass}->${dockMade.name}(${dockMade.parameterTypes.joinToString("")})${dockMade.returnType}")
        val trayTouched = reactions.methods.singleOrNull { it.name == "trayTouched" }
        assertNotNull("ReactionHold has no trayTouched", trayTouched)
        assertTrue("trayTouched isn't public static",
            AccessFlags.PUBLIC.isSet(trayTouched!!.accessFlags) && AccessFlags.STATIC.isSet(trayTouched.accessFlags))
        assertEquals(TRAY_TOUCHED,
            "${trayTouched.definingClass}->${trayTouched.name}(${trayTouched.parameterTypes.joinToString("")})${trayTouched.returnType}")
        // #607: the stub the patch fills to read a tray's places, and no method of the helper's name yet.
        assertEquals(REACTION_HOLD, reactions.type)
        val keyStub = reactions.methods.singleOrNull { it.name == REACTION_KEY_STUB }
        assertNotNull("ReactionHold has no $REACTION_KEY_STUB", keyStub)
        assertTrue("$REACTION_KEY_STUB isn't public static",
            AccessFlags.PUBLIC.isSet(keyStub!!.accessFlags) && AccessFlags.STATIC.isSet(keyStub.accessFlags))
        assertEquals("$REACTION_HOLD->$REACTION_KEY_STUB(${OBJECT}I)I",
            "${keyStub.definingClass}->${keyStub.name}(${keyStub.parameterTypes.joinToString("")})${keyStub.returnType}")
        assertTrue("ReactionHold already has a $REACTION_KEY_HELPER", reactions.methods.none { it.name == REACTION_KEY_HELPER })
    }

    private companion object {
        /** The log name of the comment sheet's first-load keyboard step, which reads the flag the patch sets. */
        const val KEYBOARD_STEP = "FeedbackFragment.maybeShowKeyboardOnFirstLoad"
    }
}
