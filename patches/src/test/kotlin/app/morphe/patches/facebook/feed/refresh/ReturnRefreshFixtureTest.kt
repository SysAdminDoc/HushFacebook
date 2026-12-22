/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.patches.facebook.feed.refresh

import app.morphe.ExtensionDex
import app.morphe.Fixtures
import app.morphe.PatchContexts
import app.morphe.patches.facebook.feed.FixtureDex
import app.morphe.patches.facebook.feed.holdsString
import app.morphe.patches.facebook.feed.isStringTable
import app.morphe.patches.facebook.feed.namesString
import app.morphe.patches.facebook.feed.resolveStatic
import app.morphe.patches.facebook.misc.extension.SETTINGS_STATUS
import app.morphe.patches.facebook.misc.extension.parameterRegister
import app.morphe.patches.facebook.misc.extension.parameterRegisterNumber
import app.morphe.util.ControlFlow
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
import com.android.tools.smali.dexlib2.iface.reference.FieldReference
import com.android.tools.smali.dexlib2.iface.reference.MethodReference
import com.android.tools.smali.dexlib2.iface.reference.StringReference
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Block background-return feed refresh on every Facebook build the bundle declares. Each holds one
 * FeedRefreshTriggerController resume callback, one feed warm-start check, the only method loading
 * its trace name, and one place the reset to feed writes down its outcome. The patch, run on them,
 * asks the extension first in the callback, right after the warm-start check's is-the-feed-empty
 * answer, and first in the reset's log, and leaves the rest of each method as it was. Reads the
 * fixture bundles from HUSHFACEBOOK_FIXTURE_DIR and skips without it.
 */
class ReturnRefreshFixtureTest {
    private val extension = "Lapp/morphe/extension/facebook/feed/ReturnRefresh;"
    private val skip = "$extension->skip()Z"
    private val holdWarmStart = "$extension->holdWarmStart()Z"
    private val resetToFeed = "$extension->resetToFeed(Ljava/lang/String;Ljava/lang/String;)V"
    private val keepFeedWhileAway = "$extension->keepFeedWhileAway()Z"
    private val holdAutoScroll = "$extension->holdAutoScroll()Z"
    private val noteHotStart = "$extension->hotStart()V"
    private val holdStalePost = "$extension->holdStalePost()Z"
    private val holdTabAutoRefresh = "$extension->holdTabAutoRefresh()Z"
    private val holdTabEntryHotLoad = "$extension->holdTabEntryHotLoad()Z"
    private val backScrolled = "Lapp/morphe/extension/facebook/feed/HomeBack;->backScrolled()Z"
    private val backAtTop = "Lapp/morphe/extension/facebook/feed/HomeBack;->backAtTop()Z"
    private val keepProfile = "$extension->keepProfileOnPictureSync(Ljava/lang/Object;Ljava/lang/String;)Z"

    /** What the dex files holding the in-app checks' callers load: two kept method names and the pause worker's event. */
    private val callerTexts = setOf("onSetUserVisibleHint", "refreshForRevisit", "refresh_stale_post_on_pause")

    /**
     * Per build, the methods of the executor's class that ask the hot-start check and hand the executor
     * its decision, by their parameters and answer. 587 had one; 588, 589 and 590 have none again,
     * since NewsFeedFragment's onSetUserVisibleHint calls both itself (590 arm64 `LX/02ey;`, with the
     * pause worker `LX/08eu;` the executor's only other caller).
     */
    private val relayShapes = mapOf(
        "589.0.0.103.55" to mapOf(
            "arm64-v8a" to emptyList<String>(),
            "armeabi-v7a" to emptyList(),
            "arm64-v8a-minapi28-storeless" to emptyList(),
        ),
        "591.1.0.61.56" to mapOf(
            "arm64-v8a" to emptyList(),
            "armeabi-v7a" to emptyList(),
            "arm64-v8a-minapi28-storeless" to emptyList(),
        ),
    )

    /**
     * Per build, whether onBackPressed makes a merged lambda that refreshes at the top (589 and 590)
     * rather than logging it itself. 590's lambda (arm64 `LX/0Nnx;`) does it inline in a case of its
     * invoke rather than in a method of its own.
     */
    private val backInLambda = mapOf("589.0.0.103.55" to true, "591.1.0.61.56" to true)

    /**
     * Per build, whether the hot-start check asks the warm-start check through an interface its class
     * implements (589, and 590's arm64 `LX/02iE;->A0G` through `LX/03Vg;->JXH`).
     */
    private val checkThroughInterface = mapOf("589.0.0.103.55" to true, "591.1.0.61.56" to true)

    private fun versionOf(name: String) = backInLambda.keys.firstOrNull { name.contains("-$it-") } ?: throw AssertionError("$name has no pin")

    private fun Method.body(): List<Instruction> = implementation!!.instructions.toList()

    private fun Instruction.call(): String? = ((this as? ReferenceInstruction)?.reference)?.toString()

    private fun Instruction.callRegisters(): List<Int> = when (this) {
        is RegisterRangeInstruction -> (startRegister until startRegister + registerCount).toList()
        is FiveRegisterInstruction -> listOf(registerC, registerD, registerE, registerF, registerG).take(registerCount)
        else -> emptyList()
    }

    private fun signature(method: Method) =
        method.definingClass + "->" + method.name + method.parameterTypes.joinToString("", "(", ")") + method.returnType

    /** Whether [method] answers [value] somewhere: a constant of it returned straight away. */
    private fun answers(method: Method, value: Int): Boolean = method.body().zipWithNext().any { (constant, ret) ->
        constant is NarrowLiteralInstruction && constant.narrowLiteral == value && ret.opcode == Opcode.RETURN &&
            (ret as OneRegisterInstruction).registerA == (constant as OneRegisterInstruction).registerA
    }

    @Test
    fun `the extension has the entries the patch calls, public and static`() {
        for (entry in listOf(skip, holdWarmStart, resetToFeed, keepFeedWhileAway, holdAutoScroll, noteHotStart,
            holdStalePost, holdTabAutoRefresh, holdTabEntryHotLoad, backScrolled, backAtTop, keepProfile)) {
            val method = ExtensionDex.classDef(entry.substringBefore("->")).methods.associateBy(::signature)[entry]
            assertTrue("the extension has no $entry", method != null)
            assertTrue("$entry isn't public static",
                AccessFlags.PUBLIC.isSet(method!!.accessFlags) && AccessFlags.STATIC.isSet(method.accessFlags))
        }
    }

    @Test
    fun `each declared build holds the feed on every check of a return`() {
        val versions = Fixtures.versions()
        assertTrue("the bundle declares no Facebook build", versions.isNotEmpty())
        val checked = mutableSetOf<String>()
        for (version in versions) {
            for (bundle in Fixtures.files { it.extension == "apkm" && it.name.contains("-$version-") }) {
                check(bundle)
                checked += version
            }
        }
        assertEquals("a declared build has no fixture", versions, checked)
    }

    private fun check(bundle: File) {
        val name = bundle.name
        val controllers = FixtureDex.classesHolding(bundle, "FeedRefreshTriggerController")
        val callbacks = controllers.flatMap { it.methods.filter(::isReturnRefreshCallback) }
        assertEquals("$name: resume callbacks: ${callbacks.map(::signature)}", 1, callbacks.size)

        // The warm-start check is the one method loading its trace name. Its own skip answers 2,
        // which is what the hook answers for it.
        val warmOwners = FixtureDex.classesHolding(bundle, WARM_START_CHECK)
        val holding = warmOwners.flatMap { owner -> owner.methods.filter { holdsString(it, WARM_START_CHECK) } }
        assertEquals("$name: methods loading \"$WARM_START_CHECK\": ${holding.map(::signature)}", 1, holding.size)
        val warmStart = holding.single()
        assertTrue("$name: ${signature(warmStart)} isn't the warm-start check", isWarmStartCheck(warmStart))
        assertTrue("$name: ${signature(warmStart)} never answers $WARM_START_SKIPPED", answers(warmStart, WARM_START_SKIPPED))
        // Throws on a shape the hook can't go into: see emptyFeedAnswer.
        val answer = emptyFeedAnswer(warmStart)
        val empty = (warmStart.body()[answer] as OneRegisterInstruction).registerA

        val logOwners = FixtureDex.classesHolding(bundle, RESET_TO_FEED_OUTCOME)
        val logs = logOwners.flatMap { it.methods.filter(::isResetToFeedLog) }
        assertEquals("$name: reset-to-feed logs: ${logs.map(::signature)}", 1, logs.size)
        val log = logs.single()

        // The runnable that tears the feed down once Facebook has been away as long as the
        // warm-start threshold is the one method loading its log text.
        val teardownOwners = FixtureDex.classesHolding(bundle, LEFT_APP_TEARDOWN)
        val teardowns = teardownOwners.flatMap { owner -> owner.methods.filter { holdsString(it, LEFT_APP_TEARDOWN) } }
        assertEquals("$name: methods loading \"$LEFT_APP_TEARDOWN\": ${teardowns.map(::signature)}", 1, teardowns.size)
        val teardown = teardowns.single()
        assertTrue("$name: ${signature(teardown)} isn't the teardown runnable", isLeftAppTeardown(teardown))

        // NewsFeedFragment's foreground auto-scroll decision, the one method of its name, answers
        // its enum's NONE last.
        val decisions = FixtureDex.methodsWhere(bundle, { dex -> dex.stringSection.any { it == AUTO_SCROLL_DECISION } }) {
            it.name == AUTO_SCROLL_DECISION
        }
        assertEquals("$name: methods named $AUTO_SCROLL_DECISION: ${decisions.map(::signature)}", 1, decisions.size)
        val decision = decisions.single()
        assertTrue("$name: ${signature(decision)} isn't the auto-scroll decision", isAutoScrollDecision(decision))
        val scrollTypes = FixtureDex.classes(bundle, setOf(decision.definingClass, decision.returnType))
        val none = noAutoScrollAnswer(decision, scrollTypes.getValue(decision.returnType))
        val noneAt = decision.body().indexOfFirst { it.call() == none }
        assertEquals("$name: the NONE answer's return", Opcode.RETURN_OBJECT, decision.body()[noneAt + 1].opcode)

        // Inside the app: the stale-post executor, the hot-start check and NewsFeedTabDataFetch's
        // dispatch, each the one method of its shape loading its text.
        val executorOwners = FixtureDex.classesHolding(bundle, STALE_POST_CLEAR)
        val executors = executorOwners.flatMap { it.methods.filter(::isStalePostExecutor) }
        assertEquals("$name: stale-post executors: ${executors.map(::signature)}", 1, executors.size)
        val hotOwners = FixtureDex.classesHolding(bundle, HOT_START_CHECK)
        val hotStarts = hotOwners.flatMap { it.methods.filter(::isHotStartCheck) }
        assertEquals("$name: hot-start checks: ${hotStarts.map(::signature)}", 1, hotStarts.size)
        val fetchOwners = FixtureDex.classesHolding(bundle, TAB_DATA_FETCH)
        val fetches = fetchOwners.flatMap { it.methods.filter(::isTabDataFetch) }
        assertEquals("$name: tab data fetch dispatches: ${fetches.map(::signature)}", 1, fetches.size)
        val executor = executors.single()
        val hotStart = hotStarts.single()
        val fetch = fetches.single()
        // Throws on a shape the hook can't go into: see tabAutoRefresh.
        val autoRefresh = tabAutoRefresh(fetch)

        // On accounts with the friendly feed: NewsFeedFragment's onTabEntered, the one onTabEntered
        // marking the tab's badge, reloads the friendly feed with HOT_LOAD once Home was left long
        // enough. The friendly feed's loader is the class holding its first-entry prefetch.
        val entryOwners = FixtureDex.classesHolding(bundle, TAB_ENTRY_BADGED)
        val entries = entryOwners.flatMap { it.methods.filter(::isTabEntry) }
        assertEquals("$name: tab entries: ${entries.map(::signature)}", 1, entries.size)
        val entry = entries.single()
        val friendlyOwners = FixtureDex.classesHolding(bundle, FRIENDLY_FEED_PREFETCH)
        val friendlyLoaders = friendlyOwners.map { it.type }.toSet()
        val enumTypes = entry.body().filter { it.opcode == Opcode.SGET_OBJECT }
            .map { (it as ReferenceInstruction).reference as FieldReference }
            .filter { it.definingClass == it.type }.map { it.type }.toSet()
        val entryTypes = FixtureDex.classes(bundle, enumTypes)
        // Throws on a shape the hook can't go into: see tabEntryHotLoad.
        val hotLoad = tabEntryHotLoad(entry, friendlyLoaders) { entryTypes[it] }
        val hotLoadRegister = (entry.body()[hotLoad] as OneRegisterInstruction).registerA

        // Back on a scrolled Home (#247): NewsFeedFragment's onBackPressed, the one method loading its
        // refresh-at-the-top text, sends a feed that isn't at the top to its scroll there.
        // 589 moved the refresh at the top into a merged lambda's case, which onBackPressed makes.
        val holderOwners = FixtureDex.classesHolding(bundle, BACK_AT_TOP)
        val holders = holderOwners.flatMap { owner -> owner.methods.filter { holdsString(it, BACK_AT_TOP) } }
        assertEquals("$name: methods loading \"$BACK_AT_TOP\": ${holders.map(::signature)}", 1, holders.size)
        val holder = holders.single()
        val inLambda = backInLambda.getValue(versionOf(name))
        val back = if (!inLambda) holder else {
            val lambda = holderOwners.single()
            FixtureDex.methodsWhere(bundle, { dex -> dex.typeSection.any { it == lambda.type } }) {
                handsBackAtTopOn(it, lambda, holder)
            }.also { assertEquals("$name: onBackPressed making ${lambda.type}'s back-at-top case", 1, it.size) }.single()
        }
        assertTrue("$name: ${signature(back)} isn't onBackPressed", inLambda || isHomeBack(back))
        val backOwners = (holderOwners + FixtureDex.classes(bundle, setOf(back.definingClass)).values).distinctBy { it.type }
        // Throws on a shape the hook can't go into: see homeBackToTop.
        val backTest = homeBackToTop(back)
        val atTop = (back.body()[backTest] as OneRegisterInstruction).registerA

        // The tab's visibility change and the worker the feed posts on pause hand the executor their
        // decision, and the visibility change and the revisit refresh ask the hot-start check.
        val targets = setOf(signature(executor), signature(hotStart))
        // 587 moved the visibility change's half into the executor's own class, a (ZZ)V there that
        // asked the hot-start check and handed the executor its decision, and 588 put it back in
        // NewsFeedFragment's onSetUserVisibleHint. Where there is one, a call to a method of the
        // executor's class calling both counts as a call to each.
        val relays = FixtureDex.classes(bundle, setOf(executor.definingClass)).getValue(executor.definingClass).methods
            .filter { method ->
                val calls = method.implementation?.instructions?.map { it.call() }.orEmpty()
                signature(executor) in calls && signature(hotStart) in calls
            }.map(::signature).toSet()
        val relayVersion = relayShapes.keys.firstOrNull { name.contains("-$it-") } ?: throw AssertionError("$name has no pin")
        assertEquals("$name: methods of the executor's class asking the hot-start check and handing the executor its decision: $relays",
            relayShapes.getValue(relayVersion)[name.substringAfter("-$relayVersion-").substringBefore(".apkm")]
                ?: throw AssertionError("$name has no pin"),
            relays.map { "(" + it.substringAfter("(") }.sorted())
        val callers = FixtureDex.methodsWhere(bundle, { dex -> dex.stringSection.any { it in callerTexts } }) { method ->
            method.implementation?.instructions?.any { it.call() in targets || it.call() in relays } == true
        }
        fun callersOf(target: Method) = callers.filter { caller ->
            caller.body().any { it.call() == signature(target) || it.call() in relays }
        }
        assertTrue("$name: no onSetUserVisibleHint hands the executor a decision",
            callersOf(executor).any { it.name == "onSetUserVisibleHint" })
        assertTrue("$name: no pause worker hands the executor a decision",
            callersOf(executor).any { it.name == "run" && holdsString(it, "refresh_stale_post_on_pause") })
        assertTrue("$name: onSetUserVisibleHint doesn't ask the hot-start check",
            callersOf(hotStart).any { it.name == "onSetUserVisibleHint" })
        assertTrue("$name: refreshForRevisit doesn't ask the hot-start check",
            callersOf(hotStart).any { it.name == "refreshForRevisit" })

        // Pages and profiles (#637): every method posting that your picture changed tells a
        // (String, String) listener first (589's merged callback also logs an analytics pair), and
        // one implementer of those reads ProfileFragment from a weak reference to reload it.
        // ProfileFragment has one static relationship getter.
        // 589 (arm64 707827137) outlines the name into a string table, and the background sync asks it.
        val pictureHeld = FixtureDex.classesHolding(bundle, PICTURE_CHANGED)
        val pictureTables = pictureHeld.filter { owner ->
            owner.methods.any { isStringTable(it) && holdsString(it, PICTURE_CHANGED) }
        }.associateBy { it.type }
        val resolveTable: (MethodReference) -> Method? = { call -> pictureTables[call.definingClass]?.let { resolveStatic(it, call) } }
        val pictureAskers = if (pictureTables.isEmpty()) emptyList() else {
            FixtureDex.methodsWhere(bundle, { dex -> dex.typeSection.any { it.toString() in pictureTables } }) {
                !isStringTable(it) && !holdsString(it, PICTURE_CHANGED) && namesString(it, PICTURE_CHANGED, resolveTable)
            }
        }
        val pictureOwners = (pictureHeld + FixtureDex.classes(bundle, pictureAskers.map { it.definingClass }.toSet()).values)
            .distinctBy { it.type }
        val posts = pictureHeld.flatMap { owner -> owner.methods.filter { !isStringTable(it) && holdsString(it, PICTURE_CHANGED) } } +
            pictureAskers
        val candidates = pictureChangeListeners(posts)
        val candidateTypes = candidates.map { it.definingClass }.toSet()
        val profileTypes = FixtureDex.classes(bundle, setOf(PROFILE_FRAGMENT))
        val profile = profileTypes.getValue(PROFILE_FRAGMENT)
        val getters = profile.methods.filter(::isRelationshipGetter)
        assertEquals("$name: ProfileFragment's relationship getters: ${getters.map(::signature)}", 1, getters.size)
        val listenerOwners = mutableListOf<ClassDef>()
        FixtureDex.forEach(bundle) { dex -> listenerOwners += dex.classes.filter { it.interfaces.any(candidateTypes::contains) } }
        val screenTypes = profile.interfaces.toSet()
        val profileListeners = listenerOwners.flatMap { owner ->
            owner.methods.filter {
                implementsPictureChange(it, owner.interfaces, candidates) && screenReference(it, screenTypes) != null
            }
        }
        assertEquals("$name: picture listeners reading a profile screen: ${profileListeners.map(::signature)}", 1,
            profileListeners.size)
        val profileListener = profileListeners.single()
        val screen = screenReference(profileListener, screenTypes)!!

        val owners = (controllers + warmOwners + logOwners + teardownOwners + scrollTypes.values + executorOwners +
            hotOwners + fetchOwners + entryOwners + friendlyOwners + entryTypes.values + backOwners + pictureOwners +
            profileTypes.values + listenerOwners).distinctBy { it.type }
        val context = PatchContexts.of(owners + ExtensionDex.classDef(SETTINGS_STATUS))
        blockReturnRefreshPatch.execute(context)
        fun patched(method: Method) = context.mutableClassDefBy(method.definingClass).methods.single {
            it.name == method.name && it.returnType == method.returnType &&
                it.parameterTypes.map(CharSequence::toString) == method.parameterTypes.map(CharSequence::toString)
        }

        val callback = patched(callbacks.single()).body()
        assertEquals("$name: the callback's first call", skip, callback[0].call())

        // Right after the is-empty answer: an empty feed goes on to Facebook's load, a feed with
        // stories asks, and a yes answers the skip. Both no's land on Facebook's next instruction.
        val before = warmStart.body()
        val after = patched(warmStart).body()
        val added = after.subList(answer + 1, answer + 7)
        assertEquals("$name: the hook", listOf(Opcode.IF_NEZ, Opcode.INVOKE_STATIC, Opcode.MOVE_RESULT, Opcode.IF_EQZ,
            Opcode.CONST_16, Opcode.RETURN), added.map { it.opcode })
        assertEquals("$name: the question", holdWarmStart, added[1].call())
        assertEquals("$name: the registers", listOf(empty, empty, empty, empty, empty),
            listOf(added[0], added[2], added[3], added[4], added[5]).map { (it as OneRegisterInstruction).registerA })
        assertEquals("$name: the skip answer", WARM_START_SKIPPED, (added[4] as NarrowLiteralInstruction).narrowLiteral)
        val flow = ControlFlow.of(patched(warmStart))
        assertTrue("$name: an empty feed doesn't go on to Facebook's load", answer + 7 in flow.normal[answer + 1])
        assertTrue("$name: a no doesn't reach Facebook's code", answer + 7 in flow.normal[answer + 4])
        assertEquals("$name: one question", 1, after.count { it.call() == holdWarmStart })
        assertEquals("$name: the rest of the check", before.map { it.opcode },
            after.filterIndexed { index, _ -> index !in answer + 1..answer + 6 }.map { it.opcode })

        // The log hands on the two parameters it writes under the outcome and destination keys, on
        // 583 the two strings after the runnable's exit.
        val logBody = patched(log).body()
        assertEquals("$name: the log's first call", resetToFeed, logBody[0].call())
        val (outcome, destination) = resetToFeedArguments(log)!!
        assertEquals("$name: the outcome and destination", listOf("p2", "p3"),
            listOf(log.parameterRegister(outcome), log.parameterRegister(destination)))
        assertEquals("$name: what the log hands on", listOf(log.parameterRegisterNumber(outcome), log.parameterRegisterNumber(destination)),
            logBody[0].callRegisters())
        assertEquals("$name: the rest of the log", log.body().map { it.opcode }, logBody.drop(1).map { it.opcode })

        // The teardown asks first and returns without tearing down while the switch is on.
        val teardownBody = patched(teardown).body()
        assertEquals("$name: the teardown's first call", keepFeedWhileAway, teardownBody[0].call())
        assertEquals("$name: the teardown's hook", listOf(Opcode.INVOKE_STATIC, Opcode.MOVE_RESULT, Opcode.IF_EQZ,
            Opcode.RETURN_VOID), teardownBody.take(4).map { it.opcode })
        assertEquals("$name: the rest of the teardown", teardown.body().map { it.opcode }, teardownBody.drop(4).map { it.opcode })

        // The decision asks first and a yes lands on its own NONE answer.
        val decisionBody = patched(decision).body()
        assertEquals("$name: the decision's first call", holdAutoScroll, decisionBody[0].call())
        assertEquals("$name: the decision's hook", listOf(Opcode.INVOKE_STATIC, Opcode.MOVE_RESULT, Opcode.IF_NEZ),
            decisionBody.take(3).map { it.opcode })
        assertTrue("$name: a yes doesn't answer NONE", noneAt + 3 in ControlFlow.of(patched(decision)).normal[2])
        assertEquals("$name: NONE", none, decisionBody[noneAt + 3].call())
        assertEquals("$name: the rest of the decision", decision.body().map { it.opcode },
            decisionBody.drop(3).map { it.opcode })

        // The executor asks first and, on a yes, does nothing, as Facebook's own answer does.
        val executorBody = patched(executor).body()
        val hook = listOf(Opcode.INVOKE_STATIC, Opcode.MOVE_RESULT, Opcode.IF_EQZ, Opcode.RETURN_VOID)
        assertEquals("$name: the executor's first call", holdStalePost, executorBody[0].call())
        assertEquals("$name: the executor's hook", hook, executorBody.take(hook.size).map { it.opcode })
        assertEquals("$name: the rest of the executor", executor.body().map { it.opcode },
            executorBody.drop(hook.size).map { it.opcode })

        // The hot-start check only says it's running, then asks the warm-start check, whose own
        // question past its empty-feed load holds it: nothing in the hot-start check is skipped.
        val hotBody = patched(hotStart).body()
        assertEquals("$name: the hot-start check's first call", noteHotStart, hotBody[0].call())
        assertEquals("$name: the rest of the hot-start check", hotStart.body().map { it.opcode },
            hotBody.drop(1).map { it.opcode })
        val warmInterfaces = warmOwners.single { it.type == warmStart.definingClass }.interfaces.toSet()
        assertTrue("$name: the hot-start check doesn't ask the warm-start check",
            hotBody.any { asksCheck(it, warmStart, warmInterfaces) })
        assertEquals("$name: the hot-start check asks the warm-start check through an interface",
            checkThroughInterface.getValue(versionOf(name)), hotBody.none { it.call() == signature(warmStart) })

        // The dispatch asks where it loaded the refresh's cause, in that register, and a yes lands
        // right after the refresh, on the data fetch's own callback.
        val fetchBody = patched(fetch).body()
        val refresh = autoRefresh.refresh
        assertEquals("$name: the dispatch's hook", listOf(Opcode.INVOKE_STATIC, Opcode.MOVE_RESULT, Opcode.IF_NEZ),
            fetchBody.subList(refresh, refresh + 3).map { it.opcode })
        assertEquals("$name: the dispatch's question", holdTabAutoRefresh, fetchBody[refresh].call())
        assertEquals("$name: the dispatch's registers", listOf(autoRefresh.register, autoRefresh.register),
            listOf(fetchBody[refresh + 1], fetchBody[refresh + 2]).map { (it as OneRegisterInstruction).registerA })
        val patchedFlow = ControlFlow.of(patched(fetch))
        assertTrue("$name: a yes goes past the refresh", refresh + 4 in patchedFlow.normal[refresh + 2])
        assertTrue("$name: every way to the refresh asks first",
            patchedFlow.instructions.indices.none { it != refresh + 2 && refresh + 3 in patchedFlow.normal[it] })
        assertEquals("$name: the refresh", fetch.body()[refresh].call(), fetchBody[refresh + 3].call())
        assertEquals("$name: the rest of the dispatch", fetch.body().map { it.opcode },
            fetchBody.filterIndexed { index, _ -> index !in refresh..refresh + 2 }.map { it.opcode })

        // The tab entry asks where it loaded HOT_LOAD, with a call that takes no register, answers in
        // that register, and a yes lands right after the reload, on the rest of the tab entry.
        val entryBody = patched(entry).body()
        assertEquals("$name: the tab entry's hook", listOf(Opcode.INVOKE_STATIC, Opcode.MOVE_RESULT, Opcode.IF_NEZ),
            entryBody.subList(hotLoad, hotLoad + 3).map { it.opcode })
        assertEquals("$name: the tab entry's question", holdTabEntryHotLoad, entryBody[hotLoad].call())
        assertEquals("$name: the question's registers", 0, (entryBody[hotLoad] as FiveRegisterInstruction).registerCount)
        assertEquals("$name: the tab entry's registers", listOf(hotLoadRegister, hotLoadRegister),
            listOf(entryBody[hotLoad + 1], entryBody[hotLoad + 2]).map { (it as OneRegisterInstruction).registerA })
        assertTrue("$name: a yes doesn't skip the reload", hotLoad + 5 in ControlFlow.of(patched(entry)).normal[hotLoad + 2])
        assertEquals("$name: the reload", entry.body()[hotLoad + 1].call(), entryBody[hotLoad + 4].call())
        assertEquals("$name: one tab entry question", 1, entryBody.count { it.call() == holdTabEntryHotLoad })
        assertEquals("$name: the rest of the tab entry", entry.body().map { it.opcode },
            entryBody.filterIndexed { index, _ -> index !in hotLoad..hotLoad + 2 }.map { it.opcode })

        // Right before onBackPressed's at-the-top test: a feed that isn't at the top asks one
        // question and one that is asks the other, and a yes answers the press handled. A no lands
        // on Facebook's own test with Facebook's answer back in its register (#247, #675).
        val backBody = patched(back).body()
        val backHook = backBody.subList(backTest, backTest + 11)
        assertEquals("$name: the Back hook", listOf(Opcode.IF_NEZ, Opcode.INVOKE_STATIC, Opcode.MOVE_RESULT, Opcode.IF_EQZ,
            Opcode.RETURN, Opcode.INVOKE_STATIC, Opcode.MOVE_RESULT, Opcode.IF_EQZ, Opcode.RETURN, Opcode.CONST_16,
            Opcode.GOTO), backHook.map { it.opcode })
        assertEquals("$name: the scrolled Back question", backScrolled, backHook[1].call())
        assertEquals("$name: the Back at the top question", backAtTop, backHook[5].call())
        assertEquals("$name: the Back registers", List(9) { atTop },
            listOf(0, 2, 3, 4, 6, 7, 8, 9).map { (backHook[it] as OneRegisterInstruction).registerA } +
                (backBody[backTest + 11] as OneRegisterInstruction).registerA)
        assertEquals("$name: a no at the top puts Facebook's true back", 1L,
            (backHook[9] as NarrowLiteralInstruction).narrowLiteral.toLong())
        val backFlow = ControlFlow.of(patched(back))
        assertEquals("$name: a feed at the top asks its own question", setOf(backTest + 1, backTest + 5),
            backFlow.normal[backTest].toSet())
        assertTrue("$name: a scrolled no doesn't reach Facebook's test", backTest + 11 in backFlow.normal[backTest + 3])
        assertEquals("$name: a no at the top doesn't reach its true", setOf(backTest + 8, backTest + 9),
            backFlow.normal[backTest + 7].toSet())
        assertEquals("$name: the true doesn't reach Facebook's test", setOf(backTest + 11), backFlow.normal[backTest + 10].toSet())
        assertEquals("$name: Facebook's test", Opcode.IF_EQZ, backBody[backTest + 11].opcode)
        assertEquals("$name: one scrolled Back question", 1, backBody.count { it.call() == backScrolled })
        assertEquals("$name: one Back at the top question", 1, backBody.count { it.call() == backAtTop })
        fun kind(opcode: Opcode) = if (opcode == Opcode.GOTO_16 || opcode == Opcode.GOTO_32) Opcode.GOTO else opcode
        assertEquals("$name: the rest of onBackPressed", back.body().map { kind(it.opcode) },
            backBody.filterIndexed { index, _ -> index !in backTest until backTest + 11 }.map { kind(it.opcode) })

        // The profile listener asks first, with the screen its own fields hold and the getter's name,
        // and a yes returns before anything changes. Every no lands on Facebook's first instruction.
        val listenerBody = patched(profileListener).body()
        assertEquals("$name: the profile listener's hook", listOf(Opcode.IGET_OBJECT, Opcode.IF_EQZ, Opcode.IGET_OBJECT,
            Opcode.IF_EQZ, Opcode.INVOKE_VIRTUAL, Opcode.MOVE_RESULT_OBJECT, Opcode.CONST_STRING, Opcode.INVOKE_STATIC,
            Opcode.MOVE_RESULT, Opcode.IF_EQZ, Opcode.RETURN_VOID), listenerBody.take(11).map { it.opcode })
        assertEquals("$name: the holder", screen.holder.toString(), listenerBody[0].call())
        assertEquals("$name: the weak reference", screen.weak.toString(), listenerBody[2].call())
        assertEquals("$name: the getter's name", getters.single().name,
            ((listenerBody[6] as ReferenceInstruction).reference as StringReference).string)
        assertEquals("$name: the profile question", keepProfile, listenerBody[7].call())
        val listenerFlow = ControlFlow.of(patched(profileListener))
        for (branch in listOf(1, 3, 9)) {
            assertTrue("$name: a no at $branch doesn't reach Facebook's code", 11 in listenerFlow.normal[branch])
        }
        assertEquals("$name: one profile question", 1, listenerBody.count { it.call() == keepProfile })
        assertEquals("$name: the rest of the listener",
            profileListener.body().map { kind(it.opcode) }.filter { it != Opcode.NOP },
            listenerBody.drop(11).map { kind(it.opcode) }.filter { it != Opcode.NOP })
    }
}
