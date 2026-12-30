/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.patches.facebook.misc.resignedtrust

import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.extensions.InstructionExtensions.getInstruction
import app.morphe.patcher.patch.PatchException
import app.morphe.patcher.patch.classDefBy
import app.morphe.patcher.patch.classDefByOrNull
import app.morphe.patcher.patch.document
import app.morphe.patcher.patch.mutableClassDefBy
import app.morphe.patcher.patch.patch
import app.morphe.patcher.util.proxy.mutableTypes.MutableMethod
import app.morphe.patcher.util.smali.ExternalLabel
import app.morphe.patches.facebook.misc.extension.localRegisterCount
import app.morphe.patches.facebook.misc.extension.requireLocals
import app.morphe.util.classDefForEachReferencing
import app.morphe.util.executeResources
import com.android.tools.smali.dexlib2.AccessFlags
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.iface.Method
import com.android.tools.smali.dexlib2.iface.instruction.OneRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.ReferenceInstruction
import com.android.tools.smali.dexlib2.iface.reference.FieldReference
import com.android.tools.smali.dexlib2.iface.reference.MethodReference
import com.android.tools.smali.dexlib2.iface.reference.StringReference
import org.w3c.dom.Document
import org.w3c.dom.Element

internal const val FAMILY_LINK_HANDOFF = "Lapp/morphe/extension/facebook/coexist/FamilyLinkHandoff;->" +
    "publicLink(Landroid/content/Intent;Ljava/util/List;)Landroid/content/Intent;"

internal const val FAMILY_SCOPE_DROP = "Components matching the intent were found but none match the given scope. ["

private const val HANDOFF = "Instagram link handoff"

/**
 * The family scope filter's refusal, `return-object` of the null it answers when no target is left
 * and the scope isn't fail-open, asks the extension first. The extension answers a link-only intent
 * for a plain Instagram or Threads web link and null for anything else, so every other refusal stays
 * as it was (#287).
 *
 * The refusal is the first `return-object` after the drop's log line, and the next instruction
 * returns the intent the scope was given (its fail-open answer); anything shaped otherwise is
 * refused with the reason. On 585 the filter is an instance method, so its intent and target list
 * are p2 and p4; a static one would hold them in p1 and p3. `invoke-static` takes 4-bit registers,
 * so both must be v15 or lower.
 */
internal fun MutableMethod.handOffDroppedFamilyLinks() {
    val refusal = familyScopeRefusal()
    addInstructions(
        refusal.index,
        """
            invoke-static { v${refusal.intent}, v${refusal.targets} }, $FAMILY_LINK_HANDOFF
            move-result-object v${refusal.register}
        """,
    )
}

/** Where the scope filter answers its null refusal, the register it returns, and its intent and target list. */
internal data class FamilyScopeRefusal(val index: Int, val register: Int, val intent: Int, val targets: Int)

/** The scope filter's null refusal. */
internal fun MutableMethod.familyScopeRefusal(): FamilyScopeRefusal {
    val code = implementation!!.instructions.toList()
    val logged = code.indexOfFirst { instruction ->
        instruction.opcode == Opcode.CONST_STRING &&
            ((instruction as ReferenceInstruction).reference as StringReference).string == FAMILY_SCOPE_DROP
    }
    if (logged < 0) throw PatchException("$HANDOFF: the scope filter has no drop log line.")
    val index = (logged + 1 until code.size).firstOrNull { code[it].opcode == Opcode.RETURN_OBJECT }
        ?: throw PatchException("$HANDOFF: nothing returns after the scope filter's drop log line.")

    val instance = if (AccessFlags.STATIC.isSet(accessFlags)) 0 else 1
    val parameterBase = implementation!!.registerCount - (parameterTypes.size + instance)
    val intent = parameterBase + instance + 1
    val targets = parameterBase + instance + 3
    if (targets > 15) throw PatchException("$HANDOFF: the scope filter's intent and targets sit in v$intent and v$targets, which the call can't name.")
    val refusal = (code[index] as OneRegisterInstruction).registerA
    val failOpen = code.getOrNull(index + 1)
    if (refusal == intent || failOpen?.opcode != Opcode.RETURN_OBJECT || (failOpen as OneRegisterInstruction).registerA != intent) {
        throw PatchException("$HANDOFF: the scope filter's refusal isn't followed by its fail-open answer.")
    }
    return FamilyScopeRefusal(index, refusal, intent, targets)
}

internal const val INSTAGRAM_APP_PICK = "Lapp/morphe/extension/facebook/coexist/InstagramApp;->" +
    "open(Landroid/content/Context;Landroid/content/Intent;)Landroid/content/Intent;"

private const val PICK = "Instagram app pick"

/** The hosts Facebook asks Android about so it can see the apps that take Instagram links (#679). */
internal val INSTAGRAM_LINK_HOSTS = listOf("instagram.com", "www.instagram.com")

/**
 * Lets Facebook see every app that takes Instagram links. Android hides from an app the other apps
 * its manifest doesn't ask about, and Facebook asks about Instagram and Threads only by their
 * package names, so `Instagram links open in` could never list a copy of Instagram under another
 * package, and no link could open in one (#679, seen on the S22). Visibility is per app, so one
 * `<intent>` per host is enough, each with the one `<data>` a query intent may carry. A host
 * already asked about isn't added again, so two patches can both call this.
 */
internal fun askAboutInstagramLinkApps(document: Document) {
    val manifest = document.documentElement
    fun Element.childElements(tag: String) =
        (0 until childNodes.length).mapNotNull { childNodes.item(it) as? Element }.filter { it.tagName == tag }
    val application = manifest.childElements("application").firstOrNull()
        ?: throw PatchException("$PICK: AndroidManifest.xml has no application element")
    val queries = manifest.childElements("queries").firstOrNull()
        ?: document.createElement("queries").also { manifest.insertBefore(it, application) }
    val asked = queries.childElements("intent")
        .filter { intent -> intent.childElements("action").any { it.getAttribute("android:name") == VIEW_ACTION } }
        .flatMap { intent -> intent.childElements("data") }
        .filter { it.getAttribute("android:scheme") == "https" }
        .map { it.getAttribute("android:host") }
        .toSet()
    for (host in INSTAGRAM_LINK_HOSTS) {
        if (host in asked) continue
        queries.appendChild(document.createElement("intent").apply {
            appendChild(document.createElement("action").apply { setAttribute("android:name", VIEW_ACTION) })
            appendChild(document.createElement("data").apply {
                setAttribute("android:scheme", "https")
                setAttribute("android:host", host)
            })
        })
    }
}

private const val VIEW_ACTION = "android.intent.action.VIEW"

/** Asks about the apps that take Instagram links ([askAboutInstagramLinkApps]) in Facebook's manifest. */
internal val instagramLinkAppsPatch = patch {
    executeResources {
        document("AndroidManifest.xml").use { askAboutInstagramLinkApps(it) }
    }
}

private const val SCOPE_CONTEXT = "Landroid/content/Context;"
private const val SCOPE_INTENT = "Landroid/content/Intent;"
private val RESOLVER_PARAMETERS = listOf(SCOPE_CONTEXT, SCOPE_INTENT, "Ljava/lang/String;")

/**
 * Every intent scope's activity resolver, the methods [pickInstagramApp] goes in (#679).
 *
 * Facebook launches an activity through one of its intent scopes (internal, same key, family,
 * trusted app, external, third party, accessible by any app, in-app browser), each a subclass of
 * the base the family scope extends. Every scope resolves an activity launch in its own copy of
 * one (Context, Intent, String) method and a service launch in another of the same shape. The
 * family's activity resolver is the one of its methods that hands [filter] the targets read from
 * `ResolveInfo.activityInfo`, and the rest of the scopes' are the methods of that name and shape
 * in the base's subclasses. The family filter alone wasn't enough: a story's Open in Instagram
 * (591 `LX/03qc`) launches Instagram's own app with the link through Facebook's external intent
 * handler, whose scope is accessible by any app, and never reaches the family filter. A scope that
 * inherits its resolver runs its parent's, which is hooked; the services' resolvers are left alone.
 * Fewer than two found means the shape moved, and that's refused with the reason.
 */
internal fun scopeActivityResolvers(filter: Method): List<MutableMethod> {
    val family = classDefBy(filter.definingClass)
    val base = family.superclass
    if (base == null || base == "Ljava/lang/Object;") {
        throw PatchException("$PICK: the family scope ${family.type} extends no scope base.")
    }
    val handing = family.methods.filter { method ->
        method.resolverShaped() && method.callees().any { it.definingClass == filter.definingClass && it.name == filter.name }
    }
    val activities = handing.filter { method -> method.callees().any(::readsActivityInfo) }
    val resolver = activities.singleOrNull()
        ?: throw PatchException("$PICK: ${activities.size} of the family scope's methods resolve activities through its filter, not one.")

    val found = mutableListOf<MutableMethod>()
    val seen = mutableSetOf(base)
    val queue = ArrayDeque(listOf(base))
    while (queue.isNotEmpty()) {
        val parent = queue.removeFirst()
        if (classDefBy(parent).methods.any { it.name == resolver.name && it.resolverShaped() }) {
            mutableClassDefBy(parent).methods.filterTo(found) { it.name == resolver.name && it.resolverShaped() }
        }
        val children = mutableListOf<String>()
        // A subclass names its superclass, so only the classes naming this one are read (the reference index).
        classDefForEachReferencing(types = listOf(parent)) { if (it.superclass == parent) children += it.type }
        children.filter(seen::add).forEach(queue::addLast)
    }
    if (found.size < 2) {
        throw PatchException("$PICK: found ${found.size} scope activity resolvers named ${resolver.name} under $base.")
    }
    return found
}

/** A scope resolver's shape: an instance method with code, taking a context, an intent and a string and answering an intent. */
private fun Method.resolverShaped() = implementation != null && !AccessFlags.STATIC.isSet(accessFlags) &&
    returnType == SCOPE_INTENT && parameterTypes.map { it.toString() } == RESOLVER_PARAMETERS

/** The methods this method calls. */
private fun Method.callees(): List<MethodReference> = implementation?.instructions?.mapNotNull {
    (it as? ReferenceInstruction)?.reference as? MethodReference
} ?: emptyList()

/**
 * Whether [callee], a method of the app, reads `ResolveInfo.activityInfo`, which only an activity
 * lookup does, itself or through the app's methods it calls, at most [depth] calls down. 591 reads
 * it in the lookup the resolver calls; 589's resolver calls a wrapper around that lookup. A method
 * reading `ResolveInfo.serviceInfo` is a service lookup and isn't followed.
 */
private fun readsActivityInfo(callee: MethodReference, depth: Int = 2): Boolean {
    val owner = classDefByOrNull(callee.definingClass) ?: return false
    val method = owner.methods.firstOrNull {
        it.name == callee.name && it.returnType == callee.returnType &&
            it.parameterTypes.map { type -> type.toString() } == callee.parameterTypes.map { type -> type.toString() }
    } ?: return false
    val read = method.implementation?.instructions?.mapNotNull { instruction ->
        ((instruction as? ReferenceInstruction)?.reference as? FieldReference)
            ?.takeIf { it.definingClass == "Landroid/content/pm/ResolveInfo;" }?.name
    } ?: return false
    if ("serviceInfo" in read) return false
    if ("activityInfo" in read) return true
    return depth > 0 && method.callees().any { readsActivityInfo(it, depth - 1) }
}

/**
 * Hooks each of [resolvers] with [pickInstagramApp], after checking every one can take it, so a
 * build where one can't keeps all of them as they were.
 */
internal fun pickInstagramAppIn(resolvers: List<MutableMethod>) {
    resolvers.forEach { it.instagramPickContext() }
    resolvers.forEach { it.pickInstagramApp() }
}

/**
 * The resolver asks the extension first which Instagram an Instagram link goes to (#679).
 * Facebook aims every Instagram link at Instagram's own package: a story's profile link (588
 * `LX/0Kxh`, `instagram://user` by package, and `LX/0azn` from the story viewer,
 * `instagram.com/_u/`), a story's Open in Instagram (591 `LX/03qc`, Instagram's launch intent with
 * the link as its data) and feed links. The extension answers an intent for the Instagram picked
 * in settings, or the one Android opens instagram.com links in, and null for anything else. Its
 * answer is returned as the resolver's own; null runs the resolver as it was, the family filter's
 * #287 handoff included.
 *
 * The call goes in at index 0, where no local holds anything yet and nothing branches, so v0 is
 * free once the method has a local. The context and intent are the first two parameters, after
 * `this` on an instance method; `invoke-static` takes 4-bit registers, so both must be v15 or lower.
 */
internal fun MutableMethod.pickInstagramApp() {
    val context = instagramPickContext()
    val intent = context + 1
    addInstructions(
        0,
        """
            invoke-static { v$context, v$intent }, $INSTAGRAM_APP_PICK
            move-result-object v0
            if-eqz v0, :filter
            return-object v0
        """,
        ExternalLabel("filter", getInstruction(0)),
    )
}

/** The register holding the context [pickInstagramApp] hands over, the intent one above it; refuses a method that can't take the call. */
private fun MutableMethod.instagramPickContext(): Int {
    val types = parameterTypes.map { it.toString() }
    if (types.take(2) != listOf(SCOPE_CONTEXT, SCOPE_INTENT) || returnType.toString() != SCOPE_INTENT) {
        throw PatchException("$PICK: $definingClass->$name doesn't take a context and an intent and answer an intent.")
    }
    requireLocals(PICK, 1)
    val context = localRegisterCount() + if (AccessFlags.STATIC.isSet(accessFlags)) 0 else 1
    if (context + 1 > 15) {
        throw PatchException("$PICK: $definingClass->$name has its context and intent in v$context and v${context + 1}, which the call can't name.")
    }
    return context
}
