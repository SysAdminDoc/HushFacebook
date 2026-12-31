/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.patches.facebook.misc.gmscore

import app.morphe.ExtensionDex
import app.morphe.PatchContexts
import app.morphe.patcher.patch.PatchException
import com.android.tools.smali.dexlib2.AccessFlags
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.builder.BuilderOffsetInstruction
import com.android.tools.smali.dexlib2.iface.ClassDef
import com.android.tools.smali.dexlib2.iface.Method
import com.android.tools.smali.dexlib2.iface.instruction.Instruction
import com.android.tools.smali.dexlib2.iface.instruction.NarrowLiteralInstruction
import com.android.tools.smali.dexlib2.iface.instruction.OneRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.ReferenceInstruction
import com.android.tools.smali.dexlib2.iface.instruction.RegisterRangeInstruction
import com.android.tools.smali.dexlib2.iface.reference.MethodReference
import com.android.tools.smali.dexlib2.iface.reference.StringReference
import com.android.tools.smali.dexlib2.iface.value.StringEncodedValue
import com.android.tools.smali.dexlib2.immutable.ImmutableClassDef
import com.android.tools.smali.dexlib2.immutable.ImmutableField
import com.android.tools.smali.dexlib2.immutable.ImmutableMethod
import com.android.tools.smali.dexlib2.immutable.ImmutableMethodImplementation
import com.android.tools.smali.dexlib2.immutable.ImmutableMethodParameter
import com.android.tools.smali.dexlib2.immutable.instruction.ImmutableInstruction10x
import com.android.tools.smali.dexlib2.immutable.instruction.ImmutableInstruction11n
import com.android.tools.smali.dexlib2.immutable.instruction.ImmutableInstruction11x
import com.android.tools.smali.dexlib2.immutable.instruction.ImmutableInstruction21c
import com.android.tools.smali.dexlib2.immutable.instruction.ImmutableInstruction21t
import com.android.tools.smali.dexlib2.immutable.instruction.ImmutableInstruction31c
import com.android.tools.smali.dexlib2.immutable.instruction.ImmutableInstruction35c
import com.android.tools.smali.dexlib2.immutable.reference.ImmutableFieldReference
import com.android.tools.smali.dexlib2.immutable.reference.ImmutableMethodReference
import com.android.tools.smali.dexlib2.immutable.reference.ImmutableStringReference
import com.android.tools.smali.dexlib2.immutable.value.ImmutableStringEncodedValue
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.w3c.dom.Document
import org.w3c.dom.Element
import org.xml.sax.InputSource
import java.io.StringReader
import java.io.StringWriter
import javax.xml.parsers.DocumentBuilderFactory
import javax.xml.transform.TransformerFactory
import javax.xml.transform.dom.DOMSource
import javax.xml.transform.stream.StreamResult

/**
 * GmsCore support on Facebook: which names move to microG-RE's vendor, the two checks and every text
 * it finds before changing anything, what a patch context holds after it runs, and the manifest.
 */
class GmsCoreSupportTest {
    private val availabilityOwner = "LX/0674;"
    private val providerOwner = "LX/0yJO;"
    private val registrationOwner = "LX/3Ua;"
    private val credentialManager = "Landroid/credentials/CredentialManager;"

    private fun load(register: Int, text: String): Instruction =
        ImmutableInstruction21c(Opcode.CONST_STRING, register, ImmutableStringReference(text))

    private fun method(owner: String, name: String, parameters: List<String>, returns: String, flags: Int, registers: Int,
                       vararg body: Instruction) = ImmutableMethod(owner, name,
        parameters.map { ImmutableMethodParameter(it, null, null) }, returns, flags, null, null,
        ImmutableMethodImplementation(registers, body.toList(), null, null))

    private fun classDef(type: String, methods: List<Method>, fields: List<ImmutableField> = emptyList()): ClassDef =
        ImmutableClassDef(type, AccessFlags.PUBLIC.value, "Ljava/lang/Object;", null, null, null, fields, methods)

    /** 585's availability check cut down to the three texts it's found by. */
    private fun availability(owner: String = availabilityOwner, version: String = "MetadataValueReader",
                             flags: Int = AccessFlags.PUBLIC.value or AccessFlags.STATIC.value, registers: Int = 4) = classDef(owner, listOf(
        method(owner, "A04", listOf("Landroid/content/Context;", "I"), "I", flags, registers,
            load(0, "com.google.android.gms"), load(0, version), load(0, "This should never happen."),
            ImmutableInstruction11n(Opcode.CONST_4, 0, 1), ImmutableInstruction11x(Opcode.RETURN, 0))))

    /** androidx's framework provider, which holds Android's CredentialManager. */
    private fun provider(owner: String = providerOwner, registers: Int = 2) = classDef(owner,
        listOf(method(owner, "isAvailableOnDevice", emptyList(), "Z", AccessFlags.PUBLIC.value, registers,
            ImmutableInstruction11n(Opcode.CONST_4, 0, 1), ImmutableInstruction11x(Opcode.RETURN, 0))),
        listOf(ImmutableField(owner, "A00", credentialManager, AccessFlags.PRIVATE.value or AccessFlags.FINAL.value, null, null, null)))

    /** The two ways 585 asks for a Cloud Messaging token, one a jumbo load, and a static field naming Play services. */
    private fun registration(texts: List<String> = listOf("com.google.android.c2dm.intent.REGISTER", "com.google.iid.TOKEN_REQUEST")) =
        classDef(registrationOwner, listOf(method(registrationOwner, "A00", listOf("Landroid/content/Context;"), "V",
            AccessFlags.PUBLIC.value, 20,
            *texts.mapIndexed { index, text ->
                if (index == 1) ImmutableInstruction31c(Opcode.CONST_STRING_JUMBO, 17, ImmutableStringReference(text)) else load(0, text)
            }.toTypedArray(),
            load(1, "com.facebook.katana"),
            ImmutableInstruction10x(Opcode.RETURN_VOID))),
            listOf(ImmutableField(registrationOwner, "A01", "Ljava/lang/String;", AccessFlags.STATIC.value,
                ImmutableStringEncodedValue("com.google.android.gms"), null, null)))

    /**
     * 591's push receiver cut down to its certificate check: a Set load and its branch to the drop, the load of
     * Google's certificates and its branch to the drop, the call on to the receiver it extends, then the drop. Eight
     * registers with this, a Context and an Intent: this is v5, the Context v6 (p1), the Intent v7.
     */
    private fun pushReceiver() = classDef(TRUSTED_PUSH_RECEIVER, listOf(method(TRUSTED_PUSH_RECEIVER, "onReceive",
        listOf("Landroid/content/Context;", "Landroid/content/Intent;"), "V", AccessFlags.PUBLIC.value or AccessFlags.FINAL.value, 8,
        ImmutableInstruction21c(Opcode.SGET_OBJECT, 0, ImmutableFieldReference("LX/0ya4;", "A01", "Ljava/util/Set;")),
        ImmutableInstruction21t(Opcode.IF_EQZ, 0, 10),
        ImmutableInstruction21c(Opcode.SGET_OBJECT, 1, ImmutableFieldReference("LX/0ya4;", "A00", "Ljava/util/List;")),
        ImmutableInstruction21t(Opcode.IF_EQZ, 1, 6),
        ImmutableInstruction35c(Opcode.INVOKE_SUPER, 3, 5, 6, 7, 0, 0, ImmutableMethodReference("LX/00uH;", "onReceive",
            listOf("Landroid/content/Context;", "Landroid/content/Intent;"), "V")),
        ImmutableInstruction10x(Opcode.RETURN_VOID),
        ImmutableInstruction10x(Opcode.RETURN_VOID))))

    private fun supported(): List<ClassDef> = listOf(availability(), provider(), registration(), pushReceiver())

    /** The extension's GmsCore class, which holds the vendor mark the patch rewrites. */
    private val markOwner = GMS_CORE_VENDOR_MARK.substringBefore("->")
    private fun mark(): ClassDef = ExtensionDex.classDef(markOwner)

    private fun Method.instructions(): List<Instruction> = implementation?.instructions?.toList().orEmpty()

    private fun Instruction.text() = ((this as? ReferenceInstruction)?.reference as? StringReference)?.string

    private fun failure(classes: List<ClassDef>) = assertThrows(PatchException::class.java) { planGmsCore(classes) }.message!!

    @Test
    fun namesMoveToMicrogsVendorAndEverythingElseStays() {
        assertEquals("app.morphe.android.gms", gmsCoreText("com.google.android.gms"))
        assertEquals("app.morphe", gmsCoreText("com.google"))
        assertEquals("app.morphe.android.c2dm.intent.REGISTER", gmsCoreText("com.google.android.c2dm.intent.REGISTER"))
        assertEquals("app.morphe.iid.TOKEN_REQUEST", gmsCoreText("com.google.iid.TOKEN_REQUEST"))
        assertEquals("content://app.morphe.android.gsf.gservices/prefix", gmsCoreText("content://com.google.android.gsf.gservices/prefix"))
        assertEquals("content://app.morphe.settings", gmsCoreText("content://com.google.settings"))
        // The version key and the ad ID service keep Google's names: microG-RE answers to both as they are.
        for (kept in listOf("com.google.android.gms.version", "com.google.android.gms.ads.identifier.service.START",
            "content://com.google.settingsx", "com.google.android.gmsx", "com.facebook.katana")) assertNull(kept, gmsCoreText(kept))
    }

    /** #782: MicroG 7 (microG-RE) keeps app.morphe for every name, content addresses included, when the option picks it. */
    @Test
    fun microG7NamesTakeAppRevancedWhenTheOptionPicksIt() {
        assertEquals("app.revanced.android.gms", gmsCoreText("com.google.android.gms", MICROG_RE_VENDOR))
        assertEquals("the account type", "app.revanced", gmsCoreText("com.google", MICROG_RE_VENDOR))
        assertEquals("app.revanced.android.c2dm.intent.REGISTER", gmsCoreText("com.google.android.c2dm.intent.REGISTER", MICROG_RE_VENDOR))
        assertEquals("app.revanced.android.c2dm.permission.RECEIVE",
            gmsCoreText("com.google.android.c2dm.permission.RECEIVE", MICROG_RE_VENDOR))
        assertEquals("app.revanced.iid.TOKEN_REQUEST", gmsCoreText("com.google.iid.TOKEN_REQUEST", MICROG_RE_VENDOR))
        assertEquals("content://app.revanced.android.gsf.gservices/prefix",
            gmsCoreText("content://com.google.android.gsf.gservices/prefix", MICROG_RE_VENDOR))
        assertNull(gmsCoreText("com.facebook.katana", MICROG_RE_VENDOR))
        assertEquals("app.revanced.android.gms.SPOOFED_PACKAGE_SIGNATURE", spoofedSignatureMetadata(MICROG_RE_VENDOR))
        // Morphe MicroG is the default since 8.0 went stable.
        assertEquals("app.morphe.android.gms", GMS_CORE_PACKAGE)
        assertEquals("app.morphe.android.c2dm.", GMS_CORE_C2DM)
        assertEquals("app.morphe.android.gms.SPOOFED_PACKAGE_SIGNATURE", SPOOFED_SIGNATURE_METADATA)
    }

    /** #782: the option Manager shows, Morphe MicroG first and by default, microG-RE beside it, and nothing else accepted. */
    @Test
    fun theMicrogOptionDefaultsToMicroG8AndOffersMicroG7() {
        val option = gmsCoreSupportPatch.options[GMS_CORE_VENDOR_OPTION]
        assertEquals("app.morphe", option.default)
        assertEquals(listOf("Morphe MicroG (MicroG 8)" to "app.morphe", "microG-RE (MicroG 7)" to "app.revanced"),
            option.values!!.toList())
        assertTrue(option.required)
        assertEquals("app.morphe", chosenGmsCoreVendor())
        try {
            gmsCoreSupportPatch.options.set(GMS_CORE_VENDOR_OPTION, MICROG_RE_VENDOR)
            assertEquals(MICROG_RE_VENDOR, chosenGmsCoreVendor())
            assertThrows(Exception::class.java) { gmsCoreSupportPatch.options.set(GMS_CORE_VENDOR_OPTION, "com.example") }
        } finally {
            gmsCoreSupportPatch.options.set(GMS_CORE_VENDOR_OPTION, GMS_CORE_VENDOR)
        }
    }

    /**
     * #782: with microG-RE picked, every planned text and field says app.revanced at the same sites the default plan
     * has, and the extension's own mark is rewritten so its availability check asks for microG-RE too.
     */
    @Test
    fun microG7CarriesItsVendorThroughEveryEditAndTheExtensionsMark() {
        val classes = supported() + mark()
        val microG8 = planGmsCore(classes)
        val plan = planGmsCore(classes, MICROG_RE_VENDOR)
        assertEquals(MICROG_RE_VENDOR, plan.vendor)
        assertEquals(listOf("app.revanced.android.gms", "app.revanced.android.c2dm.intent.REGISTER", "app.revanced.iid.TOKEN_REQUEST"),
            plan.texts.map { it.text })
        fun GmsCorePlan.sites() = texts.map { "${it.method.definingClass}->${it.method.name}@${it.index}" }
        assertEquals("the same sites as MicroG 8's", microG8.sites(), plan.sites())
        assertEquals(listOf(GmsCoreField(registrationOwner, "A01", "app.revanced.android.gms")), plan.fields)

        val context = PatchContexts.of(classes)
        applyGmsCore(plan)
        val loads = context.mutableClassDefBy(registrationOwner).methods.single().instructions().mapNotNull { it.text() }
        assertEquals(listOf("app.revanced.android.c2dm.intent.REGISTER", "app.revanced.iid.TOKEN_REQUEST", "com.facebook.katana"), loads)
        val answer = context.mutableClassDefBy(markOwner).methods.single { it.name == "vendor" }.instructions()
        assertEquals(Opcode.CONST_STRING, answer[0].opcode)
        assertEquals("the extension asks for microG-RE", MICROG_RE_VENDOR, answer[0].text())
        assertEquals(Opcode.RETURN_OBJECT, answer[1].opcode)
        assertEquals(2, answer.size)
    }

    /** The default build's mark says Morphe MicroG, the vendor the extension was built with and the reroute names. */
    @Test
    fun theDefaultMarkSaysMorpheMicrog() {
        assertEquals("the extension as built", MORPHE_MICROG_VENDOR,
            ExtensionDex.classDef(markOwner).methods.single { it.name == "vendor" }.instructions()[0].text())
        val classes = supported() + mark()
        val context = PatchContexts.of(classes)
        applyGmsCore(planGmsCore(classes))
        assertEquals(MORPHE_MICROG_VENDOR, context.mutableClassDefBy(markOwner).methods.single { it.name == "vendor" }.instructions()[0].text())
    }

    /** A mark that isn't `return "app.morphe"` refuses, and the preflight asks before the manifest changes. */
    @Test
    fun aMarkOfAnotherShapeRefuses() {
        val flags = AccessFlags.PUBLIC.value or AccessFlags.STATIC.value
        for (body in listOf(listOf(load(0, MICROG_RE_VENDOR), ImmutableInstruction11x(Opcode.RETURN_OBJECT, 0)),
            listOf(load(0, MORPHE_MICROG_VENDOR), load(0, MORPHE_MICROG_VENDOR), ImmutableInstruction11x(Opcode.RETURN_OBJECT, 0)))) {
            val wrong = classDef(markOwner, listOf(method(markOwner, "vendor", emptyList(), "Ljava/lang/String;", flags, 1, *body.toTypedArray())))
            PatchContexts.of(supported() + wrong)
            val message = assertThrows(PatchException::class.java) { gmsCoreVendorMark() }.message!!
            assertTrue(message, message.contains("MicroG mark differs"))
        }
    }

    @Test
    fun theReroutePlansBothChecksAndEveryTextAndRunsInAPatchContext() {
        val plan = planGmsCore(supported())
        assertEquals(availabilityOwner, plan.availability.definingClass)
        assertEquals(providerOwner, plan.frameworkProvider.definingClass)
        assertEquals(listOf("app.morphe.android.gms", "app.morphe.android.c2dm.intent.REGISTER", "app.morphe.iid.TOKEN_REQUEST"),
            plan.texts.map { it.text })
        assertEquals(listOf(GmsCoreField(registrationOwner, "A01", "app.morphe.android.gms")), plan.fields)

        val context = PatchContexts.of(supported() + mark())
        applyGmsCore(plan)
        val registered = context.mutableClassDefBy(registrationOwner)
        val loads = registered.methods.single().instructions()
        assertEquals(listOf("app.morphe.android.c2dm.intent.REGISTER", "app.morphe.iid.TOKEN_REQUEST", "com.facebook.katana"),
            loads.mapNotNull { it.text() })
        assertEquals("the jumbo load stays jumbo, in its register", Opcode.CONST_STRING_JUMBO to 17,
            loads[1].opcode to (loads[1] as OneRegisterInstruction).registerA)
        assertEquals("app.morphe.android.gms", (registered.staticFields.single().initialValue as StringEncodedValue).value)
        val checked = context.mutableClassDefBy(availabilityOwner).methods.single().instructions()
        // A static check of four registers holds its Context in v2 (p0).
        assertAsksTheExtension(checked, contextRegister = 2)
        // The provider asks the extension first, in its local v0: with microG-RE it hands back 0, without it
        // the branch lands on its own first instruction and its own answer stands.
        val provider = context.mutableClassDefBy(providerOwner).methods.single().instructions()
        assertEquals(Opcode.INVOKE_STATIC, provider[0].opcode)
        val asked = (provider[0] as ReferenceInstruction).reference as MethodReference
        assertEquals(GMS_CORE_SIGNS_IN_THROUGH_MICROG,
            "${asked.definingClass}->${asked.name}(${asked.parameterTypes.joinToString("")})${asked.returnType}")
        assertEquals(Opcode.MOVE_RESULT to 0, provider[1].opcode to (provider[1] as OneRegisterInstruction).registerA)
        assertEquals(Opcode.IF_EQZ to 0, provider[2].opcode to (provider[2] as OneRegisterInstruction).registerA)
        assertEquals("the branch skips to the provider's own body", 5, (provider[2] as BuilderOffsetInstruction).target.location.index)
        assertEquals(Opcode.CONST_4 to 0, provider[3].opcode to (provider[3] as OneRegisterInstruction).registerA)
        assertEquals(0, (provider[3] as NarrowLiteralInstruction).narrowLiteral)
        assertEquals(Opcode.RETURN to 0, provider[4].opcode to (provider[4] as OneRegisterInstruction).registerA)
        assertEquals("the provider's own answer is still there", 1, (provider[5] as NarrowLiteralInstruction).narrowLiteral)
        assertEquals(Opcode.RETURN, provider[6].opcode)
        assertEquals(7, provider.size)
        assertEquals("the check's own texts move too", "app.morphe.android.gms", checked[3].text())
    }

    @Test
    fun anInstanceCheckHandsTheExtensionItsContextNotItself() {
        val classes = listOf(availability(flags = AccessFlags.PUBLIC.value, registers = 5), provider(), registration(), pushReceiver(), mark())
        val context = PatchContexts.of(classes)
        applyGmsCore(planGmsCore(classes))
        // Five registers with this, a Context and an int as parameters: this is v2 (p0) and the Context v3 (p1).
        assertAsksTheExtension(context.mutableClassDefBy(availabilityOwner).methods.single().instructions(), contextRegister = 3)
    }

    @Test
    fun theExtensionCarriesTheMethodsTheChecksCall() {
        for (reference in listOf(GMS_CORE_AVAILABILITY, GMS_CORE_SIGNS_IN_THROUGH_MICROG, GMS_CORE_TRUSTS_PUSH)) {
            val owner = reference.substringBefore("->")
            val name = reference.substringAfter("->").substringBefore("(")
            val answering = ExtensionDex.classDef(owner).methods.filter { it.name == name }
            assertEquals("one $name method in $owner", 1, answering.size)
            val method = answering.single()
            assertEquals(reference,
                "${method.definingClass}->${method.name}(${method.parameterTypes.joinToString("")})${method.returnType}")
            assertTrue("$name is public static, so any class can call it", AccessFlags.PUBLIC.isSet(method.accessFlags) &&
                AccessFlags.STATIC.isSet(method.accessFlags))
        }
    }

    /** The check opens by asking the extension about microG-RE with its Context and returning that answer. */
    private fun assertAsksTheExtension(answered: List<Instruction>, contextRegister: Int) {
        assertEquals(Opcode.INVOKE_STATIC_RANGE, answered[0].opcode)
        val call = answered[0] as RegisterRangeInstruction
        assertEquals("the call takes the Context register alone", contextRegister to 1, call.startRegister to call.registerCount)
        val called = (answered[0] as ReferenceInstruction).reference as MethodReference
        assertEquals(GMS_CORE_AVAILABILITY,
            "${called.definingClass}->${called.name}(${called.parameterTypes.joinToString("")})${called.returnType}")
        assertEquals(Opcode.MOVE_RESULT to contextRegister, answered[1].opcode to (answered[1] as OneRegisterInstruction).registerA)
        assertEquals(Opcode.RETURN to contextRegister, answered[2].opcode to (answered[2] as OneRegisterInstruction).registerA)
    }

    @Test
    fun hushfacebooksOwnClassesKeepGooglesNames() {
        val probe = "Lapp/morphe/extension/facebook/Probe;"
        val extension = classDef(probe, listOf(method(probe, "A00", emptyList(), "V", AccessFlags.PUBLIC.value, 1,
            load(0, "com.google.android.gms"), ImmutableInstruction10x(Opcode.RETURN_VOID))),
            listOf(ImmutableField(probe, "A01", "Ljava/lang/String;", AccessFlags.STATIC.value,
                ImmutableStringEncodedValue("com.google.android.gms"), null, null)))
        val plan = planGmsCore(supported() + extension)
        assertTrue(plan.texts.none { it.method.definingClass == probe })
        assertTrue(plan.fields.none { it.type == probe })
    }

    @Test
    fun refusesWhenACheckIsMissingOrDoubled() {
        assertTrue(failure(listOf(provider(), registration())).contains("availability check has 0 matches"))
        assertTrue(failure(supported() + availability("LX/0675;")).contains("availability check has 2 matches"))
        // Without the version metadata read it's some other method that names Play services.
        assertTrue(failure(listOf(availability(version = "MetadataReader"), provider(), registration()))
            .contains("availability check has 0 matches"))
        assertTrue(failure(listOf(availability(), registration())).contains("framework provider has 0 matches"))
        assertTrue(failure(supported() + provider("LX/0yJP;")).contains("framework provider has 2 matches"))
        // A provider whose one register is this has no local to answer in.
        assertTrue(failure(listOf(availability(), provider(registers = 1), registration()))
            .contains("framework provider has no local register"))
        assertTrue(failure(listOf(availability(), provider(), registration())).contains("push receiver has 0 matches"))
    }

    /**
     * #801: Facebook's push receiver drops every push whose send permission isn't owned by an app signed with Google's
     * certificates, so with MicroG every push went nowhere. The extension answers right before the certificate load,
     * with the Context from p1, and a yes lands on the call that delivers the push. A no falls through to the stock check.
     */
    @Test
    fun microgsPushesReachTheReceiverFacebookExtends() {
        val plan = planGmsCore(supported())
        assertEquals(TRUSTED_PUSH_RECEIVER, plan.pushTrust.method.definingClass)
        assertEquals("the certificate load, then the delivering call", 2 to 4, plan.pushTrust.certificates to plan.pushTrust.deliver)

        val context = PatchContexts.of(supported() + mark())
        applyGmsCore(plan)
        val code = context.mutableClassDefBy(TRUSTED_PUSH_RECEIVER).methods.single().instructions()
        assertEquals(10, code.size)
        assertEquals(Opcode.INVOKE_STATIC_RANGE, code[2].opcode)
        val call = code[2] as RegisterRangeInstruction
        assertEquals("the call takes the Context (p1) alone", 6 to 1, call.startRegister to call.registerCount)
        val called = (code[2] as ReferenceInstruction).reference as MethodReference
        assertEquals(GMS_CORE_TRUSTS_PUSH, "${called.definingClass}->${called.name}(${called.parameterTypes.joinToString("")})${called.returnType}")
        assertEquals("the answer goes in the load's own register", Opcode.MOVE_RESULT to 1, code[3].opcode to (code[3] as OneRegisterInstruction).registerA)
        assertEquals(Opcode.IF_NEZ to 1, code[4].opcode to (code[4] as OneRegisterInstruction).registerA)
        assertEquals("a yes lands on the delivering call", 7, (code[4] as BuilderOffsetInstruction).target.location.index)
        assertEquals(Opcode.INVOKE_SUPER, code[7].opcode)
        assertEquals("the stock certificate load is kept", Opcode.SGET_OBJECT, code[5].opcode)
        assertEquals("the stock drop branches still land on the drop", listOf(9, 9),
            listOf(code[1], code[6]).map { (it as BuilderOffsetInstruction).target.location.index })
    }

    @Test
    fun refusesWhenFacebookStopsAskingForATokenTheOldWay() {
        val both = listOf("com.google.android.c2dm.intent.REGISTER", "com.google.iid.TOKEN_REQUEST")
        for (gone in both) {
            val message = failure(listOf(availability(), provider(), registration(both - gone)))
            assertTrue(message, message.contains("Facebook no longer names $gone"))
            assertTrue(message, message.endsWith("Nothing was changed."))
        }
    }

    private fun xml(text: String): Document =
        DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(InputSource(StringReader(text.trimIndent())))

    private fun Document.text(): String = StringWriter().also {
        TransformerFactory.newInstance().newTransformer().transform(DOMSource(this), StreamResult(it))
    }.toString()

    private fun Document.elements(tag: String) =
        getElementsByTagName(tag).let { nodes -> (0 until nodes.length).map { nodes.item(it) as Element } }

    /** 585's manifest cut down to the Cloud Messaging parts and its query block. */
    private val manifest = """
        <manifest xmlns:android="http://schemas.android.com/apk/res/android" package="com.facebook.katana">
          <uses-permission android:name="com.google.android.c2dm.permission.RECEIVE"/>
          <uses-permission android:name="com.google.android.gms.permission.AD_ID"/>
          <application>
            <meta-data android:name="com.google.android.gms.version" android:value="@integer/google_play_services_version"/>
            <receiver android:name="com.google.firebase.iid.FirebaseInstanceIdReceiver" android:permission="com.google.android.c2dm.permission.SEND">
              <intent-filter><action android:name="com.google.android.c2dm.intent.RECEIVE"/></intent-filter>
            </receiver>
          </application>
          <queries><intent><action android:name="android.intent.action.VIEW"/></intent></queries>
        </manifest>
    """

    @Test
    fun manifestSendsCloudMessagingToMicrogAndNamesFacebooksCertificate() {
        val document = xml(manifest)
        rerouteManifestToGmsCore(document)
        val names = document.elements("*").flatMap { element ->
            (0 until element.attributes.length).map { element.attributes.item(it).nodeValue }
        }
        assertTrue(document.text(), names.none { it.startsWith("com.google.android.c2dm.") })
        for (moved in listOf("permission.RECEIVE", "permission.SEND", "intent.RECEIVE")) {
            assertTrue(moved, "app.morphe.android.c2dm.$moved" in names)
        }
        // Only Cloud Messaging's names move in the manifest: MicroG reads the version key and AD_ID as Google's.
        assertTrue("com.google.android.gms.version" in names)
        assertTrue("com.google.android.gms.permission.AD_ID" in names)
        val queries = document.elements("queries").single()
        assertEquals("the package joins the query block Facebook already has, after the application", GMS_CORE_PACKAGE,
            (queries.lastChild as Element).getAttribute("android:name"))
        val spoof = document.elements("meta-data").single { it.getAttribute("android:name") == SPOOFED_SIGNATURE_METADATA }
        assertEquals("8a3c4b262d721acd49a4bf97d5213199c86fa2b9", spoof.getAttribute("android:value"))
        assertEquals("application", (spoof.parentNode as Element).tagName)
    }

    @Test
    fun aManifestWithoutQueriesGetsOneBeforeTheApplication() {
        val document = xml(manifest.replace("""<queries><intent><action android:name="android.intent.action.VIEW"/></intent></queries>""", ""))
        rerouteManifestToGmsCore(document)
        val queries = document.elements("queries").single()
        assertEquals("application", (queries.nextSibling as Element).tagName)
        assertEquals(GMS_CORE_PACKAGE, (queries.firstChild as Element).getAttribute("android:name"))
    }

    /** #782: with microG-RE picked, the manifest takes its app.revanced names, and none of Morphe MicroG's. */
    @Test
    fun manifestSendsCloudMessagingToMicroG7WhenPicked() {
        val document = xml(manifest)
        rerouteManifestToGmsCore(document, MICROG_RE_VENDOR)
        val names = document.elements("*").flatMap { element ->
            (0 until element.attributes.length).map { element.attributes.item(it).nodeValue }
        }
        for (name in listOf("app.revanced.android.c2dm.permission.RECEIVE", "app.revanced.android.c2dm.permission.SEND",
            "app.revanced.android.c2dm.intent.RECEIVE", "app.revanced.android.gms", "app.revanced.android.gms.SPOOFED_PACKAGE_SIGNATURE")) {
            assertTrue(name, name in names)
        }
        assertTrue(document.text(), names.none { it.startsWith("app.morphe.android.") || it.startsWith("com.google.android.c2dm.") })
    }

    @Test
    fun manifestRefusesUnchangedWhenItCantBeRerouted() {
        val cases = mapOf(
            "doesn't ask for Cloud Messaging's receive permission" to manifest.replace(
                """<uses-permission android:name="com.google.android.c2dm.permission.RECEIVE"/>""", ""),
            "already names $GMS_CORE_PACKAGE" to manifest.replace("<queries>", """<queries><package android:name="$GMS_CORE_PACKAGE"/>"""),
            "already names $SPOOFED_SIGNATURE_METADATA" to manifest.replace("<application>",
                """<application><meta-data android:name="$SPOOFED_SIGNATURE_METADATA" android:value="00"/>"""),
            "already names app.revanced.android.c2dm.intent.RECEIVE" to manifest.replace(
                "</intent-filter>", """<action android:name="app.revanced.android.c2dm.intent.RECEIVE"/></intent-filter>"""),
            // One already pointed at either MicroG refuses, so no build names both (#782).
            "already names app.revanced.android.gms" to manifest.replace("<queries>", """<queries><package android:name="app.revanced.android.gms"/>"""),
            "already names app.morphe.android.c2dm.intent.RECEIVE" to manifest.replace(
                "</intent-filter>", """<action android:name="app.morphe.android.c2dm.intent.RECEIVE"/></intent-filter>"""),
        )
        for ((reason, text) in cases) {
            val document = xml(text)
            val before = document.text()
            val message = assertThrows(PatchException::class.java) { rerouteManifestToGmsCore(document) }.message!!
            assertTrue(message, message.contains(reason))
            assertEquals(reason, before, document.text())
        }
    }
}
