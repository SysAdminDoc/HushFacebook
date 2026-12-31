/*
 * Forked from:
 * https://github.com/andrewliang25/morphe-patches/blob/5db2e57e133aede5297c48b419168cf30fd89953/patches/src/main/kotlin/app/andrewliang/patches/facebook/hidesponsoredreels/HideSponsoredReelsPatch.kt
 * Copyright 2026 Andrew Liang (GPL-3.0).
 *
 * Modified for Hushfacebook (Facebook), 2026.
 */
package app.morphe.patches.facebook.ads.sponsoredreels

import app.morphe.patcher.patch.classDefByStrings
import app.morphe.patcher.patch.mutableClassDefBy
import app.morphe.patcher.patch.mutableClassDefByOrNull
import app.morphe.patcher.patch.patch
import app.morphe.patches.shared.compat.AppCompatibilities
import app.morphe.patches.facebook.misc.extension.facebookExtensionPatch
import app.morphe.patches.facebook.misc.extension.enableStatus
import app.morphe.patches.facebook.misc.extension.patchLog
import app.morphe.patches.facebook.misc.extension.requireLocals
import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.extensions.InstructionExtensions.getInstruction
import app.morphe.patcher.util.smali.ExternalLabel
import app.morphe.patcher.StringComparisonType
import app.morphe.patches.facebook.feed.aidetected.EXTENSION_CLASSES
import app.morphe.util.findMutableMethodOf
import app.morphe.util.returnEarly
import app.morphe.util.singleOrPatchException
import app.morphe.util.superclassChain
import com.android.tools.smali.dexlib2.iface.reference.TypeReference
import app.morphe.patcher.extensions.InstructionExtensions.replaceInstruction
import app.morphe.patcher.patch.PatchException
import app.morphe.patcher.util.proxy.mutableTypes.MutableMethod
import app.morphe.patcher.util.proxy.mutableTypes.MutableMethod.Companion.toMutable
import com.android.tools.smali.dexlib2.AccessFlags
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.builder.MutableMethodImplementation
import com.android.tools.smali.dexlib2.iface.Method
import com.android.tools.smali.dexlib2.iface.instruction.FiveRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.Instruction
import com.android.tools.smali.dexlib2.iface.instruction.OneRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.ReferenceInstruction
import com.android.tools.smali.dexlib2.iface.reference.FieldReference
import com.android.tools.smali.dexlib2.iface.reference.MethodReference
import com.android.tools.smali.dexlib2.iface.reference.StringReference
import com.android.tools.smali.dexlib2.immutable.ImmutableMethod
import com.android.tools.smali.dexlib2.util.MethodUtil
import app.morphe.patches.facebook.misc.settings.settingsPatch

private const val LISTENABLE_FUTURE = "Lcom/google/common/util/concurrent/ListenableFuture;"
private const val SETTABLE_FUTURE = "Lcom/google/common/util/concurrent/SettableFuture;"

private const val PATCH = SPONSORED_REELS_PATCH

@Suppress("unused")
val hideSponsoredReelsPatch = patch(
    name = "Hide sponsored reels",
    description = "Removes ads from Reels and Watch, including product banners over reels and ads in the middle " +
        "of videos, so you can watch without interruptions. On by default. Turn it off in Hushfacebook settings " +
        "> Reels and Watch.",
    default = true,
) {
    category("Ads")
    dependsOn(settingsPatch)
    compatibleWith(*AppCompatibilities.facebook())
    dependsOn(facebookExtensionPatch)

    execute {
        // The server inlines the ads into each fetched page, so the page arriving at the
        // collection is where they come out: see ReelPages.kt for how the three methods and the
        // ad item base are found. Replace the incoming page with one that has no ads in it, at
        // both levels a page enters.
        val pages = reelPages(PATCH)
        // An ad can also come as an ordinary item around a story with sponsored data, so the
        // filters ask each item for its story too: see ReelItemStory.kt.
        val items = reelItemStory(pages.adBase)
        val adBase = pages.adBase.toBinaryName()
        fillReelItemStubs(items)
        pages.pageInserts.forEach { it.filterPageFirst(adBase) }
        pages.announcePage.filterPageFirst(adBase, ANNOUNCED_AD_FILTER)
        pages.itemInsert.dropItemFirst(adBase)
        pages.addPage.filterSectionsFirst(adBase)

        // The Reels tab's story loader draws those ads from Facebook's ad pool one slot at a time,
        // and the pool marks each as used before a page holds it. Its vends answer no ad first:
        // see ReelsAdPool.kt.
        val poolVends = reelsAdPoolVends()
        poolVends.forEach { it.holdPoolAdFirst() }

        // The Reels row in the News feed draws its ad tiles from a second pool, through the same
        // two base methods (#216). A build that moved it keeps the rest: see ReelsAdPool.kt.
        try {
            fbShortsAdPoolVends(poolVends).forEach { it.holdPoolAdFirst(HOLD_ROW_AD) }
        } catch (moved: PatchException) {
            patchLog.warning("${moved.message}. The patch goes on without holding the ads in the feed's Reels row.")
        }

        // Promotions between reels come from a pool of their own: see ReelsAdPool.kt.
        try {
            promotionPoolVends(poolVends).forEach { it.holdPoolAdFirst(HOLD_PROMOTION) }
        } catch (moved: PatchException) {
            patchLog.warning("${moved.message}. Hide promoted posts goes on without holding the promotions between reels.")
        }

        // A profile's or Page's Reels tab fetches its own ads through a query of its own, outside
        // the pool. Each method sending it returns first: see ProfileReelAds.kt.
        profileReelAdFetches().forEach { it.holdProfileReelAdsFirst() }

        // The client-side insert paths stay blocked. None of them fired in the logging run, but
        // they are what the app would use if a future release went back to inserting on the device,
        // and blocking them costs nothing.
        //
        // Only the inserts are blocked, not the requests that feed them. Stopping those would save
        // data, but belongs with the prefetch patch, and they have not been checked for organic
        // side effects.
        listOf(
            VideoHomeInsertAdsFingerprint,
            RealtimeIntentAdInsertFingerprint,
            SfdAdInsertFingerprint,
            PoeAdRenderFingerprint,
        ).forEach { it.method.returnEarly() }

        // Banners over a reel and mid-rolls are fetched while the reel plays, not in the page, so
        // the filters cannot see them. Their fetches return a failed future instead. Each caller
        // handles it as a network error: it stores no ad, and no query goes out.
        holdAdBreakFetches()

        // The ad-break lookup retries a failed fetch each second while the reel plays. Its tick
        // returns -1, the value for a reel with no media, which stops the poller. The lookup then
        // never starts.
        stopDeferredCardPoller()

        // An ad that still reaches a reel or a video opens its comments without the floating ad
        // button: see AdPills.kt. A build that draws the button another way keeps the rest.
        try {
            holdAdPills()
        } catch (moved: PatchException) {
            patchLog.warning("${moved.message}. The patch goes on without holding the ad button on comments.")
        }

        enableStatus("sponsoredReels")
    }
}

/**
 * Makes every ad-break fetch return a failed future: the banner helper, the ad-break server API's
 * queries, and the idle state's and the extended break's own queries on the shared executor.
 *
 * <p>585 (Redex): the banner helper returns the SettableFuture it creates where 584 declared
 * ListenableFuture, so [futureCallBefore] reads either. 587 declares the server API's video query
 * as the transform future it builds, an obfuscated subclass of Guava's AbstractFuture that a
 * SettableFuture isn't, so that query is held at its executor call instead. AdBreakFixtureTest
 * runs this on every declared build.
 */
internal fun holdAdBreakFetches() {
    val adBreakFetch = AdBreakFetchFingerprint.method.instructions()

    // The banner helper. All banner requests go through it. From 590 the fetch hands the banner
    // query's task to an executor itself, so those calls are held in the fetch instead.
    val bannerFetch = adBreakFetch.futureCallBefore(BANNER_FETCH_LOG)
    if (bannerFetch.returnType == LISTENABLE_FUTURE || bannerFetch.returnType == SETTABLE_FUTURE) {
        mutableClassDefBy(bannerFetch.definingClass).methods
            .filter { MethodUtil.methodSignaturesMatch(it, bannerFetch) }
            .singleOrPatchException("$PATCH: the banner query helper $bannerFetch, declared on its own class")
            .let(::returnFailedFuture)
    } else {
        val fetch = AdBreakFetchFingerprint.method
        bannerTaskHolds(adBreakFetch, "${fetch.definingClass}->${fetch.name}").forEach { call ->
            fetch.replaceInstruction(call, "invoke-static { }, ${failedFutureOn(fetch.definingClass)}")
        }
    }

    // The ad-break server API. Each of its methods that returns a future is an ad query. One that
    // declares a ListenableFuture returns the failed future at once. One that declares the narrower
    // future type the fetch stores (587's transform future) can't return a SettableFuture, so its
    // executor call hands the failed future to the transform: no query goes out, and the transform
    // fails with it.
    val videoFetch = adBreakFetch.futureCallBefore(VIDEO_FETCH_LOG)
    val videoFetcher = videoFetch.definingClass
    val narrowed = videoFetch.returnType.takeUnless { it == LISTENABLE_FUTURE || it == SETTABLE_FUTURE }
    val apiMethods = mutableClassDefBy(videoFetcher).methods.toList()
    val queries = apiMethods.filter { it.returnType == LISTENABLE_FUTURE }
    val narrowedQueries = apiMethods.filter { narrowed != null && it.returnType == narrowed }
    check(queries.isNotEmpty() || narrowedQueries.isNotEmpty()) { "$videoFetcher has no method that returns a future" }
    queries.forEach(::returnFailedFuture)
    narrowedQueries.forEach { query ->
        query.replaceInstruction(
            queryExecutorCallIndex(query.instructions(), "${query.definingClass}->${query.name}"),
            "invoke-static { }, ${failedFutureOn(query.definingClass)}",
        )
    }

    // The Reels ads run their own video ad query on the GraphQL executor, which the whole app
    // shares. Thus only that executor call changes. The helper call has the same size and no
    // arguments, so the next move-result gets the failed future. A query of the server API that
    // answers a ListenableFuture already returns the failed future first thing.
    reelsVideoAdQueries().filterNot { it.definingClass == videoFetcher && it.returnType == LISTENABLE_FUTURE }.forEach { query ->
        query.replaceInstruction(
            idleExecutorCallIndex(query.instructions(), "${query.definingClass}->${query.name}"),
            "invoke-static { }, ${failedFutureOn(query.definingClass)}",
        )
    }

    // An extended break, the longer ad break a video can queue up, runs its own query on the
    // same shared executor, so its executor call gets the failed future too.
    val extendedBreak = ExtendedBreakQueryFingerprint.method
    extendedBreak.replaceInstruction(
        idleExecutorCallIndex(
            extendedBreak.instructions(),
            "${extendedBreak.definingClass}->${extendedBreak.name}",
            EXTENDED_BREAK_QUERY,
            EXTENDED_BREAK_FUTURES,
        ),
        "invoke-static { }, ${failedFutureOn(extendedBreak.definingClass)}",
    )
}

/**
 * Makes the tick of the deferred-card ad-break state answer -1 ("no media"), so its poller stops.
 *
 * <p>577 names each state in the state's own class, so the class holding the literal is the state
 * and declares the tick. 580 names every state from one method on the abstract base, by
 * `instance-of`, and the tick moved up into a parent the deferred-card state shares with two
 * other states. There the state is the type tested just before the literal, and the tick answers
 * -1 only for an instance of it, so the other states keep their own behaviour.
 */
internal fun stopDeferredCardPoller() {
    val nameMethod = UnresolvedAdStateFingerprint.method
    val instructions = nameMethod.instructions()
    val literal = instructions.indexOfFirst { it.string == DEFERRED_CARD_STATE }
    check(literal >= 0) { "\"$DEFERRED_CARD_STATE\" is not in ${nameMethod.definingClass}->${nameMethod.name}" }

    // The type tested just before the literal, when the name comes from an instance-of chain.
    val tested = (maxOf(0, literal - 3) until literal).reversed()
        .firstNotNullOfOrNull { index ->
            instructions[index].takeIf { it.opcode == Opcode.INSTANCE_OF }
                ?.let { ((it as ReferenceInstruction).reference as TypeReference).type }
        }
    val state = tested ?: nameMethod.definingClass

    // The tick the state runs: its own, or the nearest one it inherits.
    val tick = superclassChain(state)
        .mapNotNull { mutableClassDefByOrNull(it) }
        .firstNotNullOfOrNull { classDef -> adBreakTickAmong(classDef.methods, classDef.type) }
        ?: throw PatchException("$PATCH: no class of $state's hierarchy declares an ad-break tick")

    if (tick.definingClass == state) {
        tick.returnEarly(-1L)
        return
    }

    // Shared with sibling states: answer -1 only for the deferred-card one. Index 0, where no
    // local holds anything yet; this is copied down because instance-of takes 4-bit registers.
    tick.requireLocals("Hide sponsored reels", 2)
    tick.addInstructions(
        0,
        """
            move-object/from16 v0, p0
            instance-of v0, v0, $state
            if-eqz v0, :other_state
            const-wide/16 v0, -0x1
            return-wide v0
        """,
        ExternalLabel("other_state", tick.getInstruction(0)),
    )
}

/**
 * The ad-break tick among [methods], all declared by [owner]: null when none of them is one, and a
 * refusal when several are. Taking none of several would carry the walk up to a parent's tick,
 * which the state never runs, and the poller would keep retrying with nothing to say so.
 */
internal fun <T : Method> adBreakTickAmong(methods: Iterable<T>, owner: String): T? {
    val ticks = methods.filter(::isAdBreakTick)
    if (ticks.isEmpty()) return null
    return ticks.singleOrPatchException("$PATCH: the ad-break tick, (state, int)J with a body, that $owner declares")
}

private fun isAdBreakTick(method: Method) = method.returnType == "J" && method.parameterTypes.size == 2 &&
    method.parameterTypes[1].toString() == "I" && method.implementation != null

/** The state whose poller the lookup keeps retrying. */
private const val DEFERRED_CARD_STATE = "UnresolvedWithDeferredCardState"

private const val FAILED_FUTURE = "failedAdFetch"

/** Counts each fetch the failed future answers, for the diagnostic report. */
private const val HELD_AD_BREAK_FETCH = "${REELS_AD_FILTER}->heldAdBreakFetch()V"

/** Adds, once per class, a static method that returns a failed future. */
private fun failedFutureOn(classType: String): String {
    val reference = "$classType->$FAILED_FUTURE()$SETTABLE_FUTURE"
    val classDef = mutableClassDefBy(classType)
    if (classDef.methods.any { it.name == FAILED_FUTURE }) return reference

    ImmutableMethod(
        classType,
        FAILED_FUTURE,
        emptyList(),
        SETTABLE_FUTURE,
        AccessFlags.PUBLIC.value or AccessFlags.STATIC.value,
        null,
        null,
        MutableMethodImplementation(2),
    ).toMutable().apply {
        addInstructions(
            0,
            """
                invoke-static { }, $HELD_AD_BREAK_FETCH
                new-instance v0, Ljava/io/IOException;
                const-string v1, "Reels ad fetch blocked"
                invoke-direct { v0, v1 }, Ljava/io/IOException;-><init>(Ljava/lang/String;)V
                invoke-static { }, $SETTABLE_FUTURE->create()$SETTABLE_FUTURE
                move-result-object v1
                invoke-virtual { v1, v0 }, $SETTABLE_FUTURE->setException(Ljava/lang/Throwable;)Z
                return-object v1
            """,
        )
        classDef.methods.add(this)
    }

    return reference
}

/** Makes [method] return the failed future. It can write v0, because it returns at once. */
private fun returnFailedFuture(method: MutableMethod) =
    method.addInstructions(
        0,
        """
            invoke-static { }, ${failedFutureOn(method.definingClass)}
            move-result-object v0
            return-object v0
        """,
    )

/**
 * The last call before [log] that returns a future. This is the fetch that the log reports. A
 * call may declare either future type: 585's banner helper returns the SettableFuture it creates
 * (584's declared ListenableFuture), and the caller stores both into a ListenableFuture field.
 * 587 declares the video query as an obfuscated future class, so a call whose answer goes straight
 * into a ListenableFuture field counts too, whatever it declares. Matched by declared type alone,
 * that query was skipped and both logs led to the banner helper.
 */
internal fun List<Instruction>.futureCallBefore(log: String): MethodReference =
    this[futureCallIndexBefore(log)].methodReference!!

/** Where [futureCallBefore] finds its call. */
internal fun List<Instruction>.futureCallIndexBefore(log: String): Int {
    val logIndex = indexOfFirst { it.string == log }
    check(logIndex >= 0) { "\"$log\" is not in the ad-break fetch" }

    return (logIndex - 1 downTo 0).firstOrNull { index ->
        this[index].methodReference?.let {
            it.returnType == LISTENABLE_FUTURE || it.returnType == SETTABLE_FUTURE || storedAsFuture(index)
        } == true
    } ?: throw PatchException(
        "$PATCH: the ad-break fetch makes no call returning a future before \"$log\"",
    )
}

/**
 * The banner calls to hold in the ad-break fetch [code] when its call before [BANNER_FETCH_LOG]
 * answers neither future type. 590 (`LX/0br2;->A05`, read 2026-12-13) builds the banner query's task
 * there and hands it to the app's shared executor helper (`LX/01Gu;->A0A`, which declares
 * TrustedListenableFutureTask, so the helper itself can't answer a SettableFuture and is shared
 * besides), or with a flag off asks the task for its future itself (`LX/085C;->BOw`). Both answers go
 * into the fetch's ListenableFuture field. So the holds are that executor call, static with its
 * answer moved straight after, and every call in the fetch asking the task's class for a
 * ListenableFuture with no arguments. The task is the new-instance last put in the executor call's
 * first register.
 */
internal fun bannerTaskHolds(code: List<Instruction>, method: String): List<Int> {
    val submit = requireReplaceableExecutorCall(code, code.futureCallIndexBefore(BANNER_FETCH_LOG), method)
    val task = (code[submit] as FiveRegisterInstruction).registerC
    val type = (submit - 1 downTo 0).firstNotNullOfOrNull { index ->
        code[index].takeIf { it.opcode == Opcode.NEW_INSTANCE && (it as OneRegisterInstruction).registerA == task }
            ?.let { ((it as ReferenceInstruction).reference as TypeReference).type }
    } ?: throw PatchException("$PATCH: the banner executor call in $method takes no task built before it")
    val asks = code.indices.filter { index ->
        val ref = code[index].methodReference ?: return@filter false
        ref.definingClass == type && ref.parameterTypes.isEmpty() && ref.returnType == LISTENABLE_FUTURE &&
            code[index].opcode in setOf(Opcode.INVOKE_VIRTUAL, Opcode.INVOKE_INTERFACE) &&
            code.getOrNull(index + 1)?.opcode == Opcode.MOVE_RESULT_OBJECT
    }
    return listOf(submit) + asks
}

/** Whether the call at [call] has its answer moved out and put straight into a ListenableFuture field. */
private fun List<Instruction>.storedAsFuture(call: Int): Boolean {
    val result = getOrNull(call + 1)?.takeIf { it.opcode == Opcode.MOVE_RESULT_OBJECT } as? OneRegisterInstruction
        ?: return false
    val store = getOrNull(call + 2)?.takeIf { it.opcode == Opcode.IPUT_OBJECT || it.opcode == Opcode.SPUT_OBJECT }
        ?: return false
    val field = (store as ReferenceInstruction).reference as? FieldReference ?: return false
    return field.type == LISTENABLE_FUTURE && (store as OneRegisterInstruction).registerA == result.registerA
}

/**
 * The executor call of a server API query that declares a narrower future than ListenableFuture:
 * the last call in it that hands back a SettableFuture, which the query then transforms into what
 * it returns. Static with its answer moved straight after, as the replacement is a static call of
 * the same size.
 */
internal fun queryExecutorCallIndex(instructions: List<Instruction>, method: String): Int {
    val execute = instructions.indices.lastOrNull { index ->
        instructions[index].methodReference?.returnType == SETTABLE_FUTURE
    } ?: throw PatchException("$PATCH: $method makes no call returning SettableFuture")
    return requireReplaceableExecutorCall(instructions, execute, method)
}

/**
 * The executor call of an ad query that runs on the shared GraphQL executor, the idle state's own
 * video ad query unless [literal] names another: the first call after the query's name that hands
 * back one of [futures], a SettableFuture unless the caller allows more. It has to be static with
 * its answer moved straight after, because the replacement is a static call of the same size.
 *
 * The name has to be the whole literal. The fingerprint found the method by a literal that only
 * holds it, since the patcher matches `strings` by containment, so a renamed query such as
 * "FBFetchReelsVideoAdsQueryV2" finds the method and leaves no literal to start from.
 */
internal fun idleExecutorCallIndex(
    instructions: List<Instruction>,
    method: String,
    literal: String = REELS_VIDEO_AD_QUERY,
    futures: Set<String> = setOf(SETTABLE_FUTURE),
): Int {
    val query = instructions.indexOfFirst { it.string == literal }
    if (query < 0) {
        throw PatchException(
            "$PATCH: $method holds no \"$literal\" literal, only a longer string the fingerprint " +
                "matched by containment, so it may not build the query this patch replaces",
        )
    }
    val execute = (query until instructions.size).firstOrNull { index ->
        instructions[index].methodReference?.returnType in futures
    } ?: throw PatchException(
        "$PATCH: $method makes no call returning ${futures.joinToString(" or ") { it.substringAfterLast('/').removeSuffix(";") }} " +
            "after \"$literal\"",
    )
    return requireReplaceableExecutorCall(instructions, execute, method)
}

/**
 * What the extended break's executor call may declare: a SettableFuture through 589, and from 590
 * (`LX/02mj;->A00` in `LX/0btF;->A0C`, read 2026-12-12) the ListenableFuture the shared executor
 * now declares. The failed future the patch puts in its place is a SettableFuture, which is one.
 */
internal val EXTENDED_BREAK_FUTURES = setOf(SETTABLE_FUTURE, LISTENABLE_FUTURE)

/**
 * Every method building the Reels ads' own video ad query: it holds [REELS_VIDEO_AD_QUERY] whole and
 * makes a call answering a SettableFuture after it ([buildsReelsVideoAdQuery]). 589 builds it in
 * one void method of the idle state (`LX/06Nk;->A0E`); 590 in two that answer the query's future
 * (`LX/085B;->A02` and `LX/0AMA;->BOw`). A string table holding the name makes no such call.
 */
internal fun reelsVideoAdQueries(): List<MutableMethod> {
    val found = classDefByStrings(REELS_VIDEO_AD_QUERY, StringComparisonType.EQUALS)
        .filterNot { it.type.startsWith(EXTENSION_CLASSES) }
        .flatMap { owner -> owner.methods.filter(::buildsReelsVideoAdQuery).map { owner.type to it } }
    if (found.isEmpty()) {
        throw PatchException("$PATCH: no method holds \"$REELS_VIDEO_AD_QUERY\" and hands the query to an executor after it")
    }
    return found.map { (type, method) -> mutableClassDefBy(type).findMutableMethodOf(method) }
}

/** Whether [method] holds [REELS_VIDEO_AD_QUERY] whole and makes a call answering a SettableFuture after it. */
internal fun buildsReelsVideoAdQuery(method: Method): Boolean {
    val code = method.implementation?.instructions?.toList() ?: return false
    val query = code.indexOfFirst { it.string == REELS_VIDEO_AD_QUERY }
    return query >= 0 && (query until code.size).any { code[it].methodReference?.returnType == SETTABLE_FUTURE }
}

/** [execute], once it's a static call with its answer moved straight after. */
private fun requireReplaceableExecutorCall(instructions: List<Instruction>, execute: Int, method: String): Int {
    if (instructions[execute].opcode != Opcode.INVOKE_STATIC) {
        throw PatchException("$PATCH: the executor call at $execute in $method is not invoke-static")
    }
    if (instructions.getOrNull(execute + 1)?.opcode != Opcode.MOVE_RESULT_OBJECT) {
        throw PatchException("$PATCH: the executor call at $execute in $method has no move-result-object after it")
    }
    return execute
}

private val Instruction.methodReference
    get() = (this as? ReferenceInstruction)?.reference as? MethodReference

private val Instruction.string
    get() = ((this as? ReferenceInstruction)?.reference as? StringReference)?.string

private fun MutableMethod.instructions(): List<Instruction> =
    implementation?.instructions?.toList()
        ?: throw IllegalStateException("$definingClass->$name has no body")
