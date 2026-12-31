/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.patches.facebook.ads.sponsoredposts

import app.morphe.patcher.StringComparisonType
import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.extensions.InstructionExtensions.getInstruction
import app.morphe.patcher.patch.PatchException
import app.morphe.patcher.patch.classDefBy
import app.morphe.patcher.patch.classDefByStrings
import app.morphe.patcher.patch.mutableClassDefBy
import app.morphe.patcher.util.proxy.mutableTypes.MutableMethod
import app.morphe.patcher.util.smali.ExternalLabel
import app.morphe.patches.facebook.feed.holdsString
import app.morphe.patches.facebook.misc.extension.EXTENSION_PACKAGE
import app.morphe.patches.facebook.misc.extension.requireLocals
import app.morphe.util.findMutableMethodOf
import com.android.tools.smali.dexlib2.AccessFlags
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.iface.ClassDef
import com.android.tools.smali.dexlib2.iface.Method
import com.android.tools.smali.dexlib2.iface.instruction.FiveRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.Instruction
import com.android.tools.smali.dexlib2.iface.instruction.OneRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.ReferenceInstruction
import com.android.tools.smali.dexlib2.iface.reference.MethodReference
import com.android.tools.smali.dexlib2.iface.reference.StringReference

/*
 * The ads in the Notifications tab's own list (#163). Read from both 591 builds, 2026-12-31; the
 * obfuscated names are for reviewers, the code never writes one down.
 *
 * The tab's rows are GraphQL models behind one interface (591 LX/0h5b;, the kept typenames are
 * NotifPage*Row). A static factory (LX/0839;->A00) turns each into what the tab draws by its
 * row_type, NOTIFICATION, BLOKS, NT_VIEW, FOLDER, BUCKET_HEADER and three more, and answers null for
 * a type it doesn't know, which every caller skips. AD and PYMK are in Facebook's kept list of row
 * types, but 591's factory builds neither, so an ad that's on screen came in as one of the others.
 *
 * What tells it apart is the row's rvpv_logging_metadata, a model of two strings: unique_id, which
 * the wrapper around each row logs its views under, and ad_tracking_token, which that wrapper adds
 * to the log as "ad_client_token" on "fb_jewel_page" only when there is one. Which rows the server
 * gives a token can't be read from the app. A row without one is never touched, and the kinds that
 * come with one are counted for the diagnostics.
 *
 * So the factory asks the extension first, and an ad's row gets the answer an unknown type gets. A
 * second factory with the same rows (LX/0AxS;->A00) builds the lists behind what's been seen, the
 * next request's parameters and the home screen widget. It's left alone, so the unread count and the
 * cursors work with every row Facebook sent. The tab asks for its next page when the last rows it
 * shows are three from the end (LX/0D99;->Khi), whether or not the page before it added any.
 */

/** The extension class that judges a row, and the stubs [hookNotificationTabAds] fills in. */
internal const val NOTIFICATION_TAB_ADS = "$EXTENSION_PACKAGE/notifications/NotificationTabAds;"
internal const val HIDE_NOTIFICATION_TAB_AD = "$NOTIFICATION_TAB_ADS->hide(Ljava/lang/Object;)Z"
internal const val AD_TOKEN_STUB = "adToken"
internal const val ROW_TYPE_STUB = "rowType"

/** Kept literals: the row types the tab's factory builds and nothing else names together. */
internal val TAB_ROW_TYPES = listOf("NOTIFICATION", "NT_VIEW", "BLOKS", "FOLDER", "BUCKET_HEADER")

/** Kept literals: what the row's wrapper logs an ad's token as, and the surface it logs it on. */
internal const val AD_CLIENT_TOKEN = "ad_client_token"
internal const val JEWEL_SURFACE = "fb_jewel_page"

/** What the hook needs: the factory, the row's type, and the way from a row to its ad token. */
internal class NotificationTabRows(
    val factory: Method,
    val rowType: MethodReference,
    val metadata: Method,
    val adToken: MethodReference,
)

private fun Method.code(): List<Instruction> = implementation?.instructions?.toList().orEmpty()

private fun Instruction.called() = (this as? ReferenceInstruction)?.reference as? MethodReference

private fun Instruction.string() = ((this as? ReferenceInstruction)?.reference as? StringReference)?.string

/** Whether [method] is the tab's row factory: a static of one object answering an object, that names [TAB_ROW_TYPES]. */
internal fun isTabRowFactory(method: Method): Boolean =
    method.implementation != null && AccessFlags.STATIC.isSet(method.accessFlags) &&
        method.returnType.startsWith("L") && method.parameterTypes.singleOrNull()?.startsWith("L") == true &&
        TAB_ROW_TYPES.all { holdsString(method, it) }

/** The getters answering a string that [factory] calls on the row it's handed: it asks for one, the row's type. */
internal fun rowTypeGetters(factory: Method): List<MethodReference> {
    val row = factory.parameterTypes.single().toString()
    return factory.code().filter { it.opcode == Opcode.INVOKE_INTERFACE }.mapNotNull { it.called() }
        .filter { it.definingClass == row && it.returnType == "Ljava/lang/String;" && it.parameterTypes.isEmpty() }
        .distinct()
}

/**
 * The getter whose answer [method] puts in its log as [AD_CLIENT_TOKEN]: the value of the map entry
 * under that name, followed back to the interface call it came from. Null in any other shape.
 */
internal fun adTokenGetter(method: Method): MethodReference? {
    val code = method.code()
    val at = code.indexOfFirst { it.string() == AD_CLIENT_TOKEN }
    if (at < 0) return null
    val name = (code[at] as OneRegisterInstruction).registerA
    val put = code.getOrNull(at + 1) as? FiveRegisterInstruction ?: return null
    if (code[at + 1].called()?.name != "put" || put.registerCount != 3 || put.registerD != name) return null
    val value = put.registerE
    val answer = (at - 1 downTo 1).firstOrNull {
        code[it].opcode.setsRegister() && (code[it] as? OneRegisterInstruction)?.registerA == value
    } ?: return null
    if (code[answer].opcode != Opcode.MOVE_RESULT_OBJECT || code[answer - 1].opcode != Opcode.INVOKE_INTERFACE) return null
    // It's only logged when there is one, so a row without a token isn't an ad to Facebook either.
    if ((answer + 1 until at).none { code[it].opcode == Opcode.IF_EQZ && (code[it] as OneRegisterInstruction).registerA == value }) {
        return null
    }
    return code[answer - 1].called()?.takeIf { it.returnType == "Ljava/lang/String;" && it.parameterTypes.isEmpty() }
}

/** The getters of [row] with no argument that answer [model]. */
internal fun gettersOf(row: ClassDef, model: String): List<Method> =
    row.methods.filter { it.returnType == model && it.parameterTypes.isEmpty() && !AccessFlags.STATIC.isSet(it.accessFlags) }

private fun requirePublicInterface(type: String): ClassDef {
    val classDef = classDefBy(type)
    if (!AccessFlags.INTERFACE.isSet(classDef.accessFlags) || !AccessFlags.PUBLIC.isSet(classDef.accessFlags)) {
        throw PatchException("$type isn't a public interface, so the extension can't ask it")
    }
    return classDef
}

/** The tab's rows, held to everything the rule rests on. */
internal fun notificationTabRows(): NotificationTabRows {
    val factories = classDefByStrings("BUCKET_HEADER", StringComparisonType.EQUALS)
        .distinctBy { it.type }.flatMap { it.methods.filter(::isTabRowFactory) }
    val factory = factories.singleOrNull()
        ?: throw PatchException("expected one factory of the Notifications tab's rows, found ${factories.size}")
    val rowTypes = rowTypeGetters(factory)
    val rowType = rowTypes.singleOrNull()
        ?: throw PatchException("expected ${factory.definingClass}->${factory.name} to ask a row one string, found ${rowTypes.size}")

    val tokens = classDefByStrings(JEWEL_SURFACE, StringComparisonType.EQUALS)
        .distinctBy { it.type }.flatMap { it.methods }
        .filter { holdsString(it, JEWEL_SURFACE) && holdsString(it, AD_CLIENT_TOKEN) }.mapNotNull(::adTokenGetter).distinct()
    val adToken = tokens.singleOrNull()
        ?: throw PatchException("expected one getter logged as \"$AD_CLIENT_TOKEN\" on \"$JEWEL_SURFACE\", found ${tokens.size}")
    requirePublicInterface(adToken.definingClass)
    val row = requirePublicInterface(factory.parameterTypes.single().toString())
    val metadata = gettersOf(row, adToken.definingClass)
    return NotificationTabRows(
        factory,
        rowType,
        metadata.singleOrNull() ?: throw PatchException("expected one getter of ${adToken.definingClass} on ${row.type}, found ${metadata.size}"),
        adToken,
    )
}

/** The extension's static `Object [name](Object)`. */
private fun tabStub(name: String): MutableMethod = mutableClassDefBy(NOTIFICATION_TAB_ADS).methods.singleOrNull {
    it.name == name && it.returnType == "Ljava/lang/Object;" && AccessFlags.STATIC.isSet(it.accessFlags) &&
        it.parameterTypes.map(CharSequence::toString) == listOf("Ljava/lang/Object;")
} ?: throw PatchException("$NOTIFICATION_TAB_ADS has no static Object $name(Object)")

/**
 * First thing in the factory: hands the extension the row, and answers null, as for a type the
 * factory doesn't know, when it says the row goes.
 */
internal fun MutableMethod.skipNotificationTabAds() {
    requireLocals(SPONSORED_POSTS_PATCH, 1)
    addInstructions(
        0,
        """
            invoke-static/range { p0 .. p0 }, $HIDE_NOTIFICATION_TAB_AD
            move-result v0
            if-eqz v0, :build
            const/4 v0, 0x0
            return-object v0
        """,
        ExternalLabel("build", getInstruction(0)),
    )
}

/** Leaves the ads out of the Notifications tab's list. Everything is found before anything is changed. */
internal fun hookNotificationTabAds() {
    val rows = notificationTabRows()
    val token = tabStub(AD_TOKEN_STUB)
    val type = tabStub(ROW_TYPE_STUB)
    val row = rows.metadata.definingClass
    token.addInstructions(
        0,
        """
            check-cast p0, $row
            invoke-interface { p0 }, $row->${rows.metadata.name}()${rows.metadata.returnType}
            move-result-object p0
            if-eqz p0, :none
            invoke-interface { p0 }, ${rows.adToken.definingClass}->${rows.adToken.name}()Ljava/lang/String;
            move-result-object p0
            :none
            return-object p0
        """,
    )
    type.addInstructions(
        0,
        """
            check-cast p0, $row
            invoke-interface { p0 }, $row->${rows.rowType.name}()Ljava/lang/String;
            move-result-object p0
            return-object p0
        """,
    )
    mutableClassDefBy(rows.factory.definingClass).findMutableMethodOf(rows.factory).skipNotificationTabAds()
}
