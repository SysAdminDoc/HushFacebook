/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.patches.facebook.navigation.bottomtabbar

import app.morphe.ExtensionDex
import app.morphe.Fixtures
import app.morphe.PatchContexts
import app.morphe.patcher.patch.mutableClassDefBy
import app.morphe.patches.facebook.feed.FixtureDex
import app.morphe.patches.facebook.feed.aidetected.EXTENSION_CLASSES
import com.android.tools.smali.dexlib2.AccessFlags
import com.android.tools.smali.dexlib2.Opcode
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
import com.android.tools.smali.dexlib2.iface.reference.TypeReference
import com.android.tools.smali.dexlib2.util.MethodUtil
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * The reel under a top tab bar (#264), and the Reels header kept below it (#390), on every Facebook
 * build the bundle declares: the content
 * manager is the one class tracing the padding setup, it has exactly two top padding methods (each
 * ends by returning a static (controller, boolean) int answer), and the patch hands each answer to
 * the extension right before its return and changes nothing else. Reads the fixture bundles from
 * HUSHFACEBOOK_FIXTURE_DIR and skips without it.
 */
class ReelUnderTopBarFixtureTest {
    private fun List<Instruction>.opcodes() = map { it.opcode }.filter { it != Opcode.NOP }

    @Test
    fun `each declared build hands the content's top padding to the extension`() {
        val versions = Fixtures.versions()
        assertTrue("the bundle declares no Facebook build", versions.isNotEmpty())
        for (version in versions) {
            for (bundle in Fixtures.files { it.extension == "apkm" && it.name.contains("-$version-") }) {
                val name = bundle.name
                val holders = FixtureDex.classesHolding(bundle, CONTENT_PADDING_TRACE)
                    .filterNot { it.type.startsWith(EXTENSION_CLASSES) }.distinctBy { it.type }
                assertEquals("$name: classes tracing \"$CONTENT_PADDING_TRACE\"", 1, holders.size)
                val holder = holders.single()
                val methods = topPaddingMethods(holder)
                assertEquals("$name: top padding methods", 2, methods.size)
                val before = methods.associate { (method, _) -> method.name to method.implementation!!.instructions.toList() }
                // Positive control: each ends by returning the answer of a (controller, boolean) int call.
                for ((method, register) in methods) {
                    val code = before.getValue(method.name)
                    val ask = (code[code.size - 3] as ReferenceInstruction).reference as MethodReference
                    assertEquals("$name: ${method.name} asks a static", Opcode.INVOKE_STATIC, code[code.size - 3].opcode)
                    assertEquals("$name: ${method.name}'s answer", "I", ask.returnType)
                    assertTrue("$name: ${method.name} returns what it asked", (code.last() as OneRegisterInstruction).registerA == register)
                }
                PatchContexts.of(listOf(holder))
                hookReelUnderTopBar { why -> throw AssertionError("$name: $why") }
                val patched = mutableClassDefBy(holder.type)
                for ((method, register) in methods) {
                    val code = before.getValue(method.name)
                    val after = patched.methods.single { it.name == method.name && it.parameterTypes.isEmpty() }
                        .implementation!!.instructions.toList()
                    assertEquals("$name: ${method.name} gained two instructions", code.opcodes().size + 2, after.opcodes().size)
                    val hand = after[after.size - 3] as FiveRegisterInstruction
                    assertEquals("$name: ${method.name} hands the answer to the extension",
                        listOf(Opcode.INVOKE_STATIC, PAGES_TOP, 1, register),
                        listOf(hand.opcode, ((hand as ReferenceInstruction).reference as MethodReference).toString(), hand.registerCount, hand.registerC))
                    assertEquals("$name: ${method.name} takes the answer back",
                        listOf(Opcode.MOVE_RESULT, register, Opcode.RETURN, register),
                        listOf(after[after.size - 2].opcode, (after[after.size - 2] as OneRegisterInstruction).registerA,
                            after.last().opcode, (after.last() as OneRegisterInstruction).registerA))
                    assertEquals("$name: the rest of ${method.name} is Facebook's", code.opcodes().dropLast(1),
                        after.opcodes().dropLast(3))
                }
            }
        }
    }

    /**
     * #390: the Reels header. onCreateView finds it on four paths that all meet at one store into
     * a LithoView field, and the hook goes right after that store with the register it stored.
     */
    @Test
    fun `each declared build hands the Reels header to the extension right after storing it`() {
        val versions = Fixtures.versions()
        assertTrue("the bundle declares no Facebook build", versions.isNotEmpty())
        for (version in versions) {
            for (bundle in Fixtures.files { it.extension == "apkm" && it.name.contains("-$version-") }) {
                val name = bundle.name
                val fragment = FixtureDex.classes(bundle, setOf(VIDEO_HOME_ROOT_FRAGMENT)).getValue(VIDEO_HOME_ROOT_FRAGMENT)
                val onCreateView = fragment.methods.single { it.name == "onCreateView" }
                val before = onCreateView.implementation!!.instructions.toList()
                val (store, register) = reelsHeaderStore(onCreateView)
                    ?: throw AssertionError("$name: onCreateView has no single store of a LithoView field")
                // Positive control: the store is of a LithoView field of the fragment, and every LithoView cast in the method feeds it.
                val field = (before[store] as ReferenceInstruction).reference as FieldReference
                assertEquals("$name: the header's field", listOf(VIDEO_HOME_ROOT_FRAGMENT, "Lcom/facebook/litho/LithoView;"),
                    listOf(field.definingClass, field.type))
                val casts = before.filter { it.opcode == Opcode.CHECK_CAST &&
                    ((it as ReferenceInstruction).reference as TypeReference).type == "Lcom/facebook/litho/LithoView;" }
                assertTrue("$name: LithoView casts in onCreateView", casts.size >= 2)

                PatchContexts.of(listOf(fragment))
                hookReelsHeader { why -> throw AssertionError("$name: $why") }
                val after = mutableClassDefBy(VIDEO_HOME_ROOT_FRAGMENT).methods.single { it.name == "onCreateView" }
                    .implementation!!.instructions.toList()
                assertEquals("$name: onCreateView gained one instruction", before.opcodes().size + 1, after.opcodes().size)
                val hand = after[store + 1] as FiveRegisterInstruction
                assertEquals("$name: the header goes to the extension right after the store",
                    listOf(Opcode.INVOKE_STATIC, REELS_HEADER_MADE, 1, register),
                    listOf(hand.opcode, ((hand as ReferenceInstruction).reference as MethodReference).toString(), hand.registerCount, hand.registerC))
                assertEquals("$name: the rest of onCreateView is Facebook's", before.opcodes(),
                    (after.take(store + 1) + after.drop(store + 2)).opcodes())
            }
        }
    }

    /**
     * #466: the Reels row height. The list's maker logs the height it worked out after " computed="
     * and stores that register once into an int field of the list section it makes; the hook goes
     * right before that store, on the same register with a register holding the maker, and changes
     * nothing else. The tab bar padding it logs after " tabPad=" is one of its own public int fields,
     * set in its constructor, and the extension's stub comes out reading exactly that field. The one
     * helper it calls with the Activity for an Integer finds the list by a literal id and reads its
     * height, and the extension's list id stub comes out answering that id. On 588's Android 9 build
     * a static of the logging class logs what its one caller, the maker, hands it.
     */
    @Test
    fun `each declared build hands the Reels row height to the extension right before storing it`() {
        val versions = Fixtures.versions()
        assertTrue("the bundle declares no Facebook build", versions.isNotEmpty())
        for (version in versions) {
            for (bundle in Fixtures.files { it.extension == "apkm" && it.name.contains("-$version-") }) {
                val name = bundle.name
                val holders = FixtureDex.classesHolding(bundle, ROW_HEIGHT_LOG)
                    .filterNot { it.type.startsWith(EXTENSION_CLASSES) }.distinctBy { it.type }
                assertEquals("$name: classes logging \"$ROW_HEIGHT_LOG\"", 1, holders.size)
                val holder = holders.single()
                val logged = holder.methods.single { method ->
                    method.implementation?.instructions?.any {
                        ((it as? ReferenceInstruction)?.reference as? StringReference)?.string == ROW_HEIGHT_LOG
                    } == true
                }
                // 588's Android 9 build logs in a static of its own that the maker calls with each value.
                val logger = logged.takeIf { AccessFlags.STATIC.isSet(it.accessFlags) && reelRowStore(it) == null }
                val maker = if (logger == null) logged else FixtureDex.methodsWhere(bundle, { dex -> dex.typeSection.any { it == holder.type } }) { method ->
                    method.implementation?.instructions?.any { instruction ->
                        val ref = (instruction as? ReferenceInstruction)?.reference as? MethodReference
                        ref != null && ref.definingClass == holder.type && MethodUtil.methodSignaturesMatch(ref, logger)
                    } == true
                }.singleOrNull() ?: throw AssertionError("$name: ${holder.type}->${logged.name} has no single caller")
                val owner = if (logger == null) holder else FixtureDex.classes(bundle, setOf(maker.definingClass)).getValue(maker.definingClass)
                val before = maker.implementation!!.instructions.toList()
                val (store, register) = (if (logger == null) reelRowStore(maker) else reelRowStore(maker, logger))
                    ?: throw AssertionError("$name: ${maker.name} has no single store of the logged row height")
                // Positive control: the store is into an int field of a section the maker makes itself.
                val field = (before[store] as ReferenceInstruction).reference as FieldReference
                assertEquals("$name: the row height's field type", "I", field.type)
                val made = before.filter { it.opcode == Opcode.NEW_INSTANCE }
                    .map { ((it as ReferenceInstruction).reference as TypeReference).type }
                assertTrue("$name: ${field.definingClass} is made in ${maker.name}", field.definingClass in made)
                // Positive control: the maker register is `this` or its one copy, and the padding a public int field the constructor sets.
                val self = makerRegister(maker) ?: throw AssertionError("$name: ${maker.name} keeps itself in no low register")
                val parameters = maker.implementation!!.registerCount - (maker.parameterTypes.size + 1)
                assertTrue("$name: v$self holds ${maker.name}'s this", self == parameters || before.any {
                    it.opcode in setOf(Opcode.MOVE_OBJECT, Opcode.MOVE_OBJECT_FROM16, Opcode.MOVE_OBJECT_16) &&
                        (it as TwoRegisterInstruction).registerA == self && it.registerB == parameters
                })
                val padding = (if (logger == null) tabPadField(maker) else tabPadField(maker, logger))
                    ?: throw AssertionError("$name: ${maker.name} logs no tab bar padding field")
                assertTrue("$name: ${padding.name} is a public int field of ${owner.type}", owner.fields.any {
                    it.name == padding.name && it.type == "I" && AccessFlags.PUBLIC.isSet(it.accessFlags)
                } && AccessFlags.PUBLIC.isSet(owner.accessFlags))
                val constructor = owner.methods.single { it.name == "<init>" }.implementation!!.instructions
                assertTrue("$name: the constructor sets ${padding.name}", constructor.any {
                    it.opcode == Opcode.IPUT && ((it as ReferenceInstruction).reference as FieldReference).toString() == padding.toString()
                })

                // Positive control: the list height helper finds a view by a literal id and reads that view's height.
                val ask = listHeightHelper(maker) ?: throw AssertionError("$name: ${maker.name} calls no single list height helper")
                val helperClass = FixtureDex.classes(bundle, setOf(ask.definingClass)).getValue(ask.definingClass)
                val helper = helperClass.methods.single { MethodUtil.methodSignaturesMatch(it, ask) }
                val listId = firstViewId(helper) ?: throw AssertionError("$name: $ask finds no view by a literal id first")
                val helperCode = helper.implementation!!.instructions.toList()
                val find = helperCode.indexOfFirst { ((it as? ReferenceInstruction)?.reference as? MethodReference)?.name == "findViewById" }
                val listRegister = (helperCode[find + 1] as OneRegisterInstruction).registerA
                assertTrue("$name: $ask reads the height of the view it finds", helperCode.drop(find + 2).take(4).any {
                    ((it as? ReferenceInstruction)?.reference as? MethodReference)?.name == "getHeight" &&
                        (it as FiveRegisterInstruction).registerC == listRegister
                })

                val extension = ExtensionDex.classDef(TAB_BAR_SCROLL_AWAY)
                val root = FixtureDex.classes(bundle, setOf(field.definingClass)).values.single()
                val section = FixtureDex.classes(bundle, setOf(root.superclass!!)).values.single()
                val children = root.methods.single { method ->
                    method.parameterTypes.size == 1 && method.body().any { it.ref().toString() == "watch_items" }
                }
                val stateType = children.body().first { it.opcode == Opcode.CHECK_CAST }.ref().toString()
                val state = FixtureDex.classes(bundle, setOf(stateType)).values.single()
                val list = FixtureDex.classesHolding(bundle, "DataDiffSection").single { it.superclass == section.type }
                val callbackType = list.methods.flatMap { it.body() }.mapNotNull { it.ref() as? MethodReference }
                    .single { it.name == "<init>" && it.parameterTypes.size == 3 &&
                        it.parameterTypes.takeLast(2) == listOf("Ljava/util/List;", "Ljava/util/List;") }.definingClass
                val callback = FixtureDex.classes(bundle, setOf(callbackType)).values.single()
                val checks = FixtureDex.classes(bundle, setOf(callback.superclass!!)).values.single()
                val sectionContext = FixtureDex.classes(bundle, setOf(children.parameterTypes.single().toString())).values.single()
                val litho = FixtureDex.classes(bundle, setOf(sectionContext.superclass!!)).values.single()
                val chain = listChain(bundle, sectionContext)
                val players = FixtureDex.methodsNamed(bundle, PLAYER_SHOWS)
                    .single { AccessFlags.ABSTRACT.isSet(it.accessFlags) }.definingClass
                PatchContexts.of(
                    (listOf(holder, owner, helperClass, extension, root, section, state, list, callback, checks, sectionContext, litho) + chain +
                        FixtureDex.classes(bundle, setOf(players, "Lcom/facebook/katana/activity/FbMainTabActivity;")).values + FixtureDex.classesNaming(bundle, players))
                        .distinctBy { it.type },
                )
                hookReelRow { why -> throw AssertionError("$name: $why") }
                checkReelResize(name, field, list, mutableClassDefBy(list.type), mutableClassDefBy(callback.type),
                    checks, mutableClassDefBy(checks.type))
                checkReelUpdate(name, field, root, children, state)
                checkListFilled(name, root, chain)
                checkPlayerAsked(name, players)
                val after = mutableClassDefBy(owner.type).methods.single { it.name == maker.name &&
                    it.parameterTypes.map(Any::toString) == maker.parameterTypes.map(Any::toString) }
                    .implementation!!.instructions.toList().toMutableList()
                // The list's context goes to the extension as the maker starts. Positive control: Facebook
                // asks the same register for its resources or its activity further on.
                val (read, context) = makerContext(maker) ?: throw AssertionError("$name: ${maker.name} reads no context on every run")
                assertTrue("$name: the context is read before the row is stored", read < store)
                assertTrue("$name: v$context is a context Facebook works from", before.drop(read + 1).any {
                    val ref = it.ref() as? MethodReference
                    it is FiveRegisterInstruction && it.registerC == context && ref != null &&
                        (ref.name == "getResources" || ref.returnType == "Landroid/app/Activity;")
                })
                val told = after.removeAt(read + 1)
                assertEquals("$name: the list's context goes to the extension",
                    listOf(Opcode.INVOKE_STATIC_RANGE, REEL_LIST_FOR, 1, context),
                    listOf(told.opcode, told.ref().toString(), (told as RegisterRangeInstruction).registerCount, told.startRegister))
                assertEquals("$name: ${maker.name} gained two more instructions", before.opcodes().size + 2, after.opcodes().size)
                val hand = after[store] as FiveRegisterInstruction
                assertEquals("$name: the row height and the maker go to the extension right before the store",
                    listOf(Opcode.INVOKE_STATIC, REEL_ROW, 2, register, self),
                    listOf(hand.opcode, ((hand as ReferenceInstruction).reference as MethodReference).toString(), hand.registerCount,
                        hand.registerC, hand.registerD))
                val stub = mutableClassDefBy(TAB_BAR_SCROLL_AWAY).methods.single { it.name == TAB_PADDING_STUB }
                    .implementation!!.instructions.toList()
                assertEquals("$name: the stub reads the maker's padding",
                    listOf(Opcode.CHECK_CAST, owner.type, Opcode.IGET, padding.toString(), Opcode.RETURN),
                    listOf(stub[0].opcode, ((stub[0] as ReferenceInstruction).reference as TypeReference).type,
                        stub[1].opcode, ((stub[1] as ReferenceInstruction).reference as FieldReference).toString(), stub[2].opcode))
                val idStub = mutableClassDefBy(TAB_BAR_SCROLL_AWAY).methods.single { it.name == REELS_LIST_ID_STUB }
                    .implementation!!.instructions.toList()
                assertEquals("$name: the list id stub answers the id the helper finds",
                    listOf(Opcode.CONST, listId, Opcode.RETURN),
                    listOf(idStub[0].opcode, (idStub[0] as NarrowLiteralInstruction).narrowLiteral, idStub[1].opcode))
                assertEquals("$name: the answer is what gets stored",
                    listOf(Opcode.MOVE_RESULT, register, Opcode.IPUT, field.toString()),
                    listOf(after[store + 1].opcode, (after[store + 1] as OneRegisterInstruction).registerA,
                        after[store + 2].opcode, ((after[store + 2] as ReferenceInstruction).reference as FieldReference).toString()))
                assertEquals("$name: the rest of ${maker.name} is Facebook's", before.opcodes(),
                    (after.take(store) + after.drop(store + 2)).opcodes())
            }
        }
    }

    private fun Method.body() = implementation?.instructions?.toList().orEmpty()
    private fun Instruction.ref() = (this as? ReferenceInstruction)?.reference

    /** #531: a turned tablet's sideways player covers the reels, and the rows under it stay as they were. */
    private fun checkPlayerAsked(name: String, players: String) {
        val stub = mutableClassDefBy(TAB_BAR_SCROLL_AWAY).methods.single { it.name == PLAYER_STUB }.body()
        assertEquals("$name: the stub asks the screen for its player",
            listOf(Opcode.INVOKE_STATIC, Opcode.MOVE_RESULT_OBJECT, Opcode.IF_EQZ, Opcode.INVOKE_INTERFACE, Opcode.MOVE_RESULT, Opcode.RETURN),
            stub.take(6).opcodes())
        val finder = stub[0].ref() as MethodReference
        assertEquals("$name: found from a context", listOf("Landroid/content/Context;") to players,
            finder.parameterTypes.map(Any::toString) to finder.returnType)
        assertEquals("$players->$PLAYER_SHOWS()Z", stub[3].ref().toString())
        // Positive control: the viewer's screen answers that question itself, and the main screen hands over who does.
        assertTrue("$name: the reels viewer's screen asks its own player",
            players in mutableClassDefBy("Lcom/facebook/chrome/FbChromeDelegatingActivity;").interfaces)
        assertTrue("$name: the main screen has a player to ask",
            mutableClassDefBy("Lcom/facebook/katana/activity/FbMainTabActivity;").methods.any { it.returnType == players })
    }

    /** A turn can resize the list without another call to the maker. Request one local section update. */
    private fun checkReelUpdate(name: String, height: FieldReference, root: ClassDef, children: Method, state: ClassDef) {
        val patched = mutableClassDefBy(root.type)
        val code = patched.methods.single { MethodUtil.methodSignaturesMatch(it, children) }.body()
        val bind = code.indexOfFirst { it.ref().toString() == "$TAB_BAR_SCROLL_AWAY->bindReelSection(Ljava/lang/Object;I)V" }
        assertTrue("$name: bind the scoped Reels context before building pages, even without a swipe", bind > 0)
        val reads = code.indices.filter { code[it].opcode == Opcode.IGET && code[it].ref().toString() == height.toString() }
        val write = code.indexOfFirst { it.opcode == Opcode.IPUT && it.ref().toString() == height.toString() }
        assertTrue("$name: update this root before the child reads its height", write in 1 until bind && reads.last() > bind)
        val hand = code[bind] as FiveRegisterInstruction
        assertEquals((code[bind - 1] as TwoRegisterInstruction).registerA, hand.registerD)
        assertTrue("$name: pass this section's context", code.take(bind).filterIsInstance<TwoRegisterInstruction>().any {
            it.opcode == Opcode.MOVE_OBJECT_FROM16 && it.registerA == hand.registerC &&
                it.registerB == children.implementation!!.registerCount - 1
        })
        val original = root.methods.single { method ->
            method.body().any { it.ref().toString() == "updateState:WatchDiscoverRootSection.releasePostChain" }
        }.body()
        val queue = original[original.indexOfFirst { it.ref().toString() == "updateState:WatchDiscoverRootSection.releasePostChain" } + 1].ref()
        val stub = mutableClassDefBy(TAB_BAR_SCROLL_AWAY).methods.single { it.name == "requestReelResize" }.body()
        val request = patched.directMethods.single { it.toString() == stub.first().ref().toString() }.body()
        // Facebook's own queue hands the root's key and the update to the section tree. So does this,
        // by the tree the extension read as the root was built.
        val scoped = queue as MethodReference
        val queued = mutableClassDefBy(children.parameterTypes.single().toString()).methods.single { MethodUtil.methodSignaturesMatch(it, scoped) }.body()
        val update = queued.last { it.opcode == Opcode.INVOKE_VIRTUAL }
        assertEquals("$name: queue on the section tree", update.ref().toString(), request.single { it.opcode == Opcode.INVOKE_VIRTUAL }.ref().toString())
        assertTrue("$name: never mutate the displayed root", request.none { it.opcode == Opcode.IPUT })
        val homeStub = mutableClassDefBy(TAB_BAR_SCROLL_AWAY).methods.single { it.name == SECTION_HOME_STUB }.body()
        assertEquals("$name: the stub answers with what it's told",
            listOf(Opcode.INVOKE_STATIC, Opcode.MOVE_RESULT_OBJECT, Opcode.RETURN_OBJECT), homeStub.take(3).opcodes())
        val home = patched.directMethods.single { it.toString() == homeStub.first().ref().toString() }.body()
        val read = { from: List<Instruction> ->
            from.filter { it.opcode == Opcode.INVOKE_VIRTUAL || it.opcode == Opcode.IGET_OBJECT }.map { it.ref().toString() }.toSet()
        }
        assertEquals("$name: the tree and key Facebook's queue reads", read(queued) - update.ref().toString(), read(home))
        assertEquals("$name: the tree, then the key", listOf(2, 1, 0),
            (home.single { it.opcode == Opcode.FILLED_NEW_ARRAY } as FiveRegisterInstruction).let { listOf(it.registerCount, it.registerC, it.registerD) })

        // #531: the viewer a reel in the feed opens has the same root, in a screen of its own.
        val screen = mutableClassDefBy(TAB_BAR_SCROLL_AWAY).methods.single { it.name == SECTION_CONTEXT_STUB }.body()
        assertEquals("$name: the stub reads the section's Android context",
            listOf(Opcode.CHECK_CAST, Opcode.IGET_OBJECT, Opcode.RETURN_OBJECT), screen.take(3).opcodes())
        assertEquals(children.parameterTypes.single().toString(), screen[0].ref().toString())
        // Its getter unwraps that to the application's context, which belongs to no screen.
        val held = screen[1].ref() as FieldReference
        assertEquals("Landroid/content/Context;", held.type)
        assertTrue("$name: ${held.name} is what the class was made with", mutableClassDefBy(held.definingClass).directMethods.any { made ->
            made.name == "<init>" && made.body().any { it.opcode == Opcode.IPUT_OBJECT && it.ref().toString() == held.toString() }
        })

        val next = mutableClassDefBy(state.type)
        val pending = next.instanceFields.single { field -> state.fields.none { it.name == field.name } }
        assertTrue(next.fields.any { it.name == pending.name })
        val apply = state.methods.single { it.returnType == "V" && it.parameterTypes.size == 1 }
        val dispatch = next.methods.single { MethodUtil.methodSignaturesMatch(it, apply) }.body()
        assertEquals("$name: preserve the built-in updates", apply.body().opcodes(), dispatch.takeLast(apply.body().size).opcodes())
        assertTrue(dispatch.any { it.opcode == Opcode.IPUT && it.ref().toString() == pending.toString() })
        assertTrue(code.take(write).any { it.opcode == Opcode.IGET && it.ref().toString() == pending.toString() })
        assertTrue("$name: carry a resize for one layout only", code.take(bind).any {
            it.opcode == Opcode.IPUT && it.ref().toString() == pending.toString()
        })
    }

    /** A section tree, then the classes that lead from it to the list view it fills. */
    private fun listChain(bundle: File, sectionContext: ClassDef): List<ClassDef> {
        val recycler = "Landroidx/recyclerview/widget/RecyclerView;"
        fun of(type: String) = FixtureDex.classes(bundle, setOf(type)).values.single()
        // The section tree is what the context answers that takes updates by key.
        val tree = sectionContext.methods.filter { it.parameterTypes.isEmpty() && it.returnType.startsWith("L") }
            .map { it.returnType }.distinct().mapNotNull { FixtureDex.classes(bundle, setOf(it)).values.singleOrNull() }
            .single { type -> type.methods.any { it.parameterTypes.size == 3 && it.parameterTypes[0] == "Ljava/lang/String;" &&
                it.parameterTypes[2] == "Ljava/lang/String;" && it.returnType == "V" } }
        // The batcher takes the tree's rows and passes them on to a target of the same kind.
        val batcher = tree.instanceFields.map { it.type }.distinct().filter { it.startsWith("LX/") }.map(::of)
            .single { it.interfaces.isNotEmpty() && it.instanceFields.any { field -> field.type in it.interfaces } }
        val target = batcher.instanceFields.single { it.type in batcher.interfaces }.type
        val targets = FixtureDex.classesNaming(bundle, target).filter { target in it.interfaces && it.type != batcher.type }
        val binders = targets.flatMap { it.instanceFields }.map { it.type }.distinct().filter { it.startsWith("LX/") }.map(::of)
            .filter { binder -> binder.instanceFields.any { it.type == recycler } }
        assertTrue("no binder behind $target", binders.isNotEmpty())
        return listOf(tree, batcher, of(target)) + targets + binders
    }

    /**
     * #531: a tablet on its side has two Reels lists, the tab's and the one Facebook's sideways player
     * fills, and the extension tells them apart by the view each section tree fills right now.
     */
    private fun checkListFilled(name: String, root: ClassDef, chain: List<ClassDef>) {
        val stub = mutableClassDefBy(TAB_BAR_SCROLL_AWAY).methods.single { it.name == SECTION_LIST_STUB }.body()
        assertEquals("$name: the stub answers the list it's told",
            listOf(Opcode.INVOKE_STATIC, Opcode.MOVE_RESULT_OBJECT, Opcode.RETURN_OBJECT), stub.take(3).opcodes())
        val code = mutableClassDefBy(root.type).directMethods.single { it.toString() == stub.first().ref().toString() }.body()
        val steps = code.filter { it.opcode == Opcode.IGET_OBJECT }.map { it.ref() as FieldReference }
        assertEquals("$name: tree, batcher, target, binder", 4, steps.size)
        assertEquals("$name: starts at the tree", chain[0].type, steps[0].definingClass)
        assertEquals("$name: the batcher the tree tells its rows to", chain[1].type, steps[0].type)
        assertEquals(chain[1].type, steps[1].definingClass)
        assertEquals("$name: the target that owns the binder", steps[3].definingClass, steps[2].type)
        // Positive control: the binder clears that field in the method that takes the list away, after it
        // is done with the view, and sets it in the one that gives it a list.
        val binder = chain.single { it.type == steps[3].definingClass }
        val writes = binder.methods.filter { method -> method.parameterTypes == listOf(steps[3].type) &&
            method.body().any { it.opcode == Opcode.IPUT_OBJECT && it.ref().toString() == steps[3].toString() } }
        assertEquals("$name: ${steps[3]} is set and cleared", 2, writes.size)
        val kinds = writes.map { method ->
            val put = method.body().single { it.opcode == Opcode.IPUT_OBJECT && it.ref().toString() == steps[3].toString() }
            (put as TwoRegisterInstruction).registerA == method.implementation!!.registerCount - 1
        }
        assertEquals("$name: one keeps the view it's given, the other doesn't", setOf(true, false), kinds.toSet())
    }

    /** #531. The same reel object can go from 1540 to 2289 pixels. Keep its identity and refresh its content. */
    private fun checkReelResize(
        name: String, height: FieldReference, original: ClassDef, list: ClassDef, callback: ClassDef,
        before: ClassDef, checks: ClassDef,
    ) {
        val compare = original.methods.single { it.returnType == "Z" && it.parameterTypes == listOf(list.superclass) }
        val equality = list.methods.single { MethodUtil.methodSignaturesMatch(it, compare) }.body()
        assertEquals("$name: a height change must invalidate even an equal list", Opcode.INVOKE_STATIC, equality.first().opcode)
        val call = equality.first() as FiveRegisterInstruction
        val self = compare.implementation!!.registerCount - 2
        assertEquals(listOf(2, self, self + 1), listOf(call.registerCount, call.registerC, call.registerD))
        assertEquals(listOf(Opcode.INVOKE_STATIC, Opcode.MOVE_RESULT, Opcode.IF_EQZ, Opcode.CONST_4, Opcode.RETURN) +
            compare.body().opcodes(), equality.opcodes())
        val gate = list.methods.single { MethodUtil.methodSignaturesMatch(it, equality.first().ref() as MethodReference) }
        val refs = gate.body().map { it.ref().toString() }
        assertTrue("$name: only the watch_items list", "watch_items" in refs)
        assertEquals("$name: both roots supply the very height the maker stored", 2, refs.count { it == height.toString() })
        assertEquals("$name: the extension decides whether to refresh", 1,
            refs.count { it == "$TAB_BAR_SCROLL_AWAY->refreshReels(II)Z" })

        val diff = list.methods.single { method -> method.body().any {
            (it.ref() as? MethodReference)?.let { ref -> ref.definingClass == callback.type && ref.name == "<init>" } == true
        } }
        val code = diff.body()
        val at = code.indexOfFirst { it.ref().toString() == gate.toString() }
        assertTrue("$name: the same gate runs when the rows themselves differ", at > 0)
        val init = code[at - 1] as FiveRegisterInstruction
        assertTrue(init.ref().toString().startsWith("${callback.type}-><init>("))
        val old = diff.implementation!!.registerCount - 3
        val args = code[at] as FiveRegisterInstruction
        assertEquals(listOf(2, old, old + 1), listOf(args.registerCount, args.registerC, args.registerD))
        val flag = code[at + 2] as TwoRegisterInstruction
        assertEquals(listOf(Opcode.IPUT_BOOLEAN, init.registerC, (code[at + 1] as OneRegisterInstruction).registerA),
            listOf(flag.opcode, flag.registerB, flag.registerA))
        assertTrue(callback.fields.any { it.toString() == flag.ref().toString() })
        assertEquals("$name: the DEX writer sees exactly one instance flag", 1,
            callback.instanceFields.count { it.toString() == flag.ref().toString() })
        val comparators = before.methods.filter { it.returnType == "Z" && it.parameterTypes == listOf("I", "I") }
        assertEquals(2, comparators.size)
        for (method in comparators) {
            val after = checks.methods.single { MethodUtil.methodSignaturesMatch(it, method) }.body()
            if (Opcode.IF_NE in method.body().opcodes()) {
                val atCast = after.indexOfFirst { it.opcode == Opcode.CHECK_CAST && it.ref().toString() == callback.type }
                val read = after[atCast + 1] as TwoRegisterInstruction
                assertEquals("$name: the flag beats the same-object shortcut", flag.ref().toString(), read.ref().toString())
                assertEquals((after[atCast] as OneRegisterInstruction).registerA, read.registerB)
                val originalCode = method.body().opcodes()
                assertEquals(originalCode.take(atCast + 1) + listOf(Opcode.IGET_BOOLEAN, Opcode.IF_EQZ, Opcode.CONST_4, Opcode.RETURN) +
                    originalCode.drop(atCast + 1), after.opcodes())
            } else {
                assertEquals("$name: keep item identity", method.body().opcodes(), after.opcodes())
            }
        }
    }

    @Test
    fun `the extension has the row hook`() {
        val type = REEL_ROW.substringBefore("->")
        val hook = ExtensionDex.classDef(type).methods.singleOrNull { it.name == "reelRow" }
        assertNotNull("the extension has no TabBarScrollAway.reelRow", hook)
        assertEquals(REEL_ROW, "${hook!!.definingClass}->${hook.name}(${hook.parameterTypes.joinToString("")})${hook.returnType}")
        assertTrue("reelRow isn't static", AccessFlags.STATIC.isSet(hook.accessFlags))
        val told = ExtensionDex.classDef(type).methods.singleOrNull { it.name == "reelListFor" }
        assertNotNull("the extension has no TabBarScrollAway.reelListFor", told)
        assertEquals(REEL_LIST_FOR, "${told!!.definingClass}->${told.name}(${told.parameterTypes.joinToString("")})${told.returnType}")
        assertTrue("reelListFor isn't static", AccessFlags.STATIC.isSet(told.accessFlags))
        val stub = ExtensionDex.classDef(type).methods.singleOrNull {
            it.name == TAB_PADDING_STUB && it.returnType == "I" && AccessFlags.STATIC.isSet(it.accessFlags) &&
                it.parameterTypes.map(CharSequence::toString) == listOf("Ljava/lang/Object;")
        }
        assertNotNull("the extension has no static int $TAB_PADDING_STUB(Object) stub", stub)
        val idStub = ExtensionDex.classDef(type).methods.singleOrNull {
            it.name == REELS_LIST_ID_STUB && it.returnType == "I" && AccessFlags.STATIC.isSet(it.accessFlags) && it.parameterTypes.isEmpty()
        }
        assertNotNull("the extension has no static int $REELS_LIST_ID_STUB() stub", idStub)
        val contextStub = ExtensionDex.classDef(type).methods.singleOrNull {
            it.name == SECTION_CONTEXT_STUB && it.returnType == "Landroid/content/Context;" && AccessFlags.STATIC.isSet(it.accessFlags) &&
                it.parameterTypes.map(CharSequence::toString) == listOf("Ljava/lang/Object;")
        }
        assertNotNull("the extension has no static Context $SECTION_CONTEXT_STUB(Object) stub", contextStub)
        for ((name, returns, takes) in listOf(
            Triple(SECTION_HOME_STUB, "[Ljava/lang/Object;", listOf("Ljava/lang/Object;")),
            Triple(SECTION_LIST_STUB, "Landroid/view/View;", listOf("Ljava/lang/Object;")),
            Triple(REQUEST_STUB, "Z", listOf("Ljava/lang/Object;", "Ljava/lang/String;", "I")),
        )) {
            assertNotNull("the extension has no static $returns $name$takes stub", ExtensionDex.classDef(type).methods.singleOrNull {
                it.name == name && it.returnType == returns && AccessFlags.STATIC.isSet(it.accessFlags) &&
                    it.parameterTypes.map(CharSequence::toString) == takes
            })
        }
        val playerStub = ExtensionDex.classDef(type).methods.singleOrNull {
            it.name == PLAYER_STUB && it.returnType == "Z" && AccessFlags.STATIC.isSet(it.accessFlags) &&
                it.parameterTypes.map(CharSequence::toString) == listOf("Landroid/content/Context;")
        }
        assertNotNull("the extension has no static boolean $PLAYER_STUB(Context) stub", playerStub)
    }

    @Test
    fun `the extension has the header hook`() {
        val type = REELS_HEADER_MADE.substringBefore("->")
        val hook = ExtensionDex.classDef(type).methods.singleOrNull { it.name == "headerMade" }
        assertNotNull("the extension has no ReelsHeaderClear.headerMade", hook)
        assertEquals(REELS_HEADER_MADE, "${hook!!.definingClass}->${hook.name}(${hook.parameterTypes.joinToString("")})${hook.returnType}")
        assertTrue("headerMade isn't static", AccessFlags.STATIC.isSet(hook.accessFlags))
    }

    @Test
    fun `the extension has the hook`() {
        val type = PAGES_TOP.substringBefore("->")
        val hook = ExtensionDex.classDef(type).methods.singleOrNull { it.name == "pagesTop" }
        assertNotNull("the extension has no TabBarScrollAway.pagesTop", hook)
        assertEquals(PAGES_TOP, "${hook!!.definingClass}->${hook.name}(${hook.parameterTypes.joinToString("")})${hook.returnType}")
        assertTrue("pagesTop isn't static", AccessFlags.STATIC.isSet(hook.accessFlags))
    }
}
