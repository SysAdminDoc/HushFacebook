/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.patches.facebook.misc.analytics

import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.patch.PatchException
import app.morphe.patcher.util.proxy.mutableTypes.MutableMethod
import com.android.tools.smali.dexlib2.AccessFlags
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.iface.ClassDef
import com.android.tools.smali.dexlib2.iface.Method
import com.android.tools.smali.dexlib2.iface.instruction.Instruction
import com.android.tools.smali.dexlib2.iface.instruction.OneRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.ReferenceInstruction
import com.android.tools.smali.dexlib2.iface.instruction.RegisterRangeInstruction
import com.android.tools.smali.dexlib2.iface.reference.StringReference
import com.android.tools.smali.dexlib2.immutable.ImmutableClassDef
import com.android.tools.smali.dexlib2.immutable.ImmutableField
import com.android.tools.smali.dexlib2.immutable.ImmutableMethod
import com.android.tools.smali.dexlib2.immutable.ImmutableMethodImplementation
import com.android.tools.smali.dexlib2.immutable.ImmutableMethodParameter
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Remove photo metadata's anchors on classes shaped like 591's, and on the shapes a later build could
 * give them: each hook reads and answers the registers it should, and a shape it doesn't know is
 * turned down.
 */
class PhotoMetadataShapesTest {
    private val content = "Lfixture/Content;"
    private val body = "Lfixture/Body;"
    private val file = "Ljava/io/File;"
    private val string = "Ljava/lang/String;"
    private val stream = "Ljava/io/InputStream;"
    private val output = "Ljava/io/OutputStream;"
    private val address = "Landroid/net/Uri;"

    private fun method(
        owner: String, name: String, takes: List<String>, returns: String, registers: Int, code: String, static: Boolean = false,
    ): MutableMethod = MutableMethod(
        ImmutableMethod(
            owner, name, takes.map { ImmutableMethodParameter(it, null, null) }, returns,
            AccessFlags.PUBLIC.value or (if (static) AccessFlags.STATIC.value else 0) or
                (if (name == "<init>") AccessFlags.CONSTRUCTOR.value else 0),
            null, null, ImmutableMethodImplementation(registers, emptyList(), null, null),
        ),
    ).apply { addInstructions(0, code.trimIndent()) }

    private fun owner(type: String, parent: String, fields: List<String>, vararg methods: Method): ClassDef = ImmutableClassDef(
        type, AccessFlags.PUBLIC.value, parent, null, null, null,
        fields.mapIndexed { i, field -> ImmutableField(type, "A0$i", field, AccessFlags.PUBLIC.value, null, null, null) },
        methods.map { ImmutableMethod.of(it) },
    )

    private fun constructor(owner: String, vararg takes: String, code: String = "return-void"): MutableMethod {
        val width = 1 + takes.sumOf { (if (it == "J") 2 else 1).toInt() }
        return method(owner, "<init>", takes.toList(), "V", width + 2, code)
    }

    private fun Method.code(): List<Instruction> = implementation!!.instructions.toList()
    private fun Instruction.reference() = (this as? ReferenceInstruction)?.reference
        ?.let { (it as? StringReference)?.string ?: it.toString() }
    private fun Instruction.range() = (this as RegisterRangeInstruction).let { it.startRegister to it.registerCount }
    private fun Instruction.register() = (this as OneRegisterInstruction).registerA

    private fun contentWith(vararg more: Method) = owner(
        content, "Ljava/lang/Object;", listOf("J", file, stream, string),
        constructor(content, file, string), constructor(content, file, string, "J"), constructor(content, file, string, string),
        constructor(content, string, string, stream, code = "const-string v0, \"stream-\"\nreturn-void"), *more,
    )

    @Test
    fun `an upload's content is known by its four constructors and no others`() {
        assertTrue(isUploadContent(contentWith()))
        assertFalse("a way in the hooks don't cover", isUploadContent(contentWith(constructor(content, file, "I"))))
        assertFalse("a stream that isn't named", isUploadContent(owner(
            content, "Ljava/lang/Object;", listOf("J", file, stream),
            constructor(content, file, string), constructor(content, file, string, "J"),
            constructor(content, file, string, string), constructor(content, string, string, stream),
        )))
    }

    @Test
    fun `each content constructor takes its clean file or stream first`() {
        for (takes in listOf(arrayOf(file, string), arrayOf(file, string, string))) {
            val steps = constructor(content, *takes).apply { cleanContent() }.code()
            assertEquals(CLEAN_FILE, steps[0].reference())
            assertEquals("the file", 3 to 1, steps[0].range())
            assertEquals(Opcode.MOVE_RESULT_OBJECT, steps[1].opcode)
            assertEquals(3, steps[1].register())
            assertEquals(3, steps.size)
        }
        val steps = constructor(content, string, string, stream).apply { cleanContent() }.code()
        assertEquals(CLEAN_STREAM, steps[0].reference())
        assertEquals("the stream, third", 5 to 1, steps[0].range())
        assertEquals(5, steps[1].register())
    }

    /** Facebook believes the length it's handed, so a smaller file under the old one would stop the upload short. */
    @Test
    fun `the constructor that's told a length gets the clean file's own`() {
        val steps = constructor(content, file, string, "J").apply { cleanContent() }.code()
        assertEquals(listOf(CLEAN_FILE, null, CLEAN_LENGTH, null, null), steps.map { it.reference() })
        assertEquals(3, steps[1].register())
        assertEquals("the clean file, its type and the length", 3 to 4, steps[2].range())
        assertEquals(Opcode.MOVE_RESULT_WIDE, steps[3].opcode)
        assertEquals("where the length was", 5, steps[3].register())
    }

    private fun writer(owner: String, code: String) = method(owner, "A04", listOf(output), "V", 5, code)

    @Test
    fun `the file body asks its file for a length and a slice of a file is another body`() {
        val length = "invoke-virtual { p1 }, $file->length()J\nmove-result-wide v0\nreturn-void"
        assertTrue(isFileBody(owner(body, "Lfixture/Base;", listOf(file),
            constructor(body, file, string, string, code = length), writer(body, "return-void"))))
        assertFalse("a slice", isFileBody(owner(body, "Lfixture/Base;", listOf(file),
            constructor(body, file, string, string, "J", "J", code = length), writer(body, "return-void"))))
        assertFalse("no length", isFileBody(owner(body, "Lfixture/Base;", listOf(file),
            constructor(body, file, string, string), writer(body, "return-void"))))
        assertFalse("nothing written", isFileBody(owner(body, "Lfixture/Base;", listOf(file),
            constructor(body, file, string, string, code = length))))
    }

    private val opensAddress = """
        iget-object v0, p0, $body->A00:$address
        invoke-virtual { v1, v0 }, Landroid/content/ContentResolver;->openInputStream($address)$stream
        iget-object v2, p0, $body->A00:$address
        invoke-virtual { v2 }, $address->getPath()$string
        return-void
    """

    @Test
    fun `every address a body reads is cleaned before it's used`() {
        val length = method(body, "A00", emptyList(), "J", 3, """
            iget-object v0, p0, $body->A00:$address
            const-wide/16 v0, -0x1
            return-wide v0
        """)
        val other = method(body, "A01", emptyList(), string, 2, "const/4 v0, 0x0\nreturn-object v0")
        val sends = owner(body, "Lfixture/Base;", listOf(address), writer(body, opensAddress), length, other)
        assertTrue(isAddressBody(sends))
        assertEquals("the length and the writing", setOf("A00", "A04"), addressReaders(sends).map { it.name }.toSet())

        val steps = writer(body, opensAddress).apply { cleanAddresses() }.code()
        assertEquals(listOf(1, 5), steps.indices.filter { steps[it].reference() == CLEAN_ADDRESS })
        assertEquals("the first address", 0 to 1, steps[1].range())
        assertEquals(0, steps[2].register())
        assertEquals("the second address", 2 to 1, steps[5].range())
        assertEquals(2, steps[6].register())
    }

    @Test
    fun `an address read something jumps past is refused`() {
        val jumped = writer(body, """
            if-eqz p1, :used
            iget-object v0, p0, $body->A00:$address
            :used
            invoke-virtual { v1, v0 }, Landroid/content/ContentResolver;->openInputStream($address)$stream
            return-void
        """)
        assertThrows(PatchException::class.java) { jumped.cleanAddresses() }
    }

    private val session = "Lcom/facebook/auth/usersession/FbUserSession;"
    private val item = "Lcom/facebook/ipc/media/MediaItem;"

    @Test
    fun `the camera's details and the position are skipped only when the switch says so`() {
        val camera = method("Lfixture/Items;", "A08", listOf(session, item), item, 6, "const-string v0, \"exif_tag_model\"\nreturn-object p2")
        assertTrue(packsCamera(camera))
        camera.leaveCameraOut()
        val packed = camera.code()
        assertEquals(LEAVE_DETAILS_OUT, packed[0].reference())
        assertEquals(Opcode.IF_EQZ, packed[2].opcode)
        assertEquals(Opcode.RETURN_OBJECT, packed[3].opcode)
        assertEquals("the item as it came", 5, packed[3].register())
        assertEquals("Facebook's own code follows", CAMERA_MODEL, packed[4].reference())

        val place = method("Lfixture/Place;", "A02", listOf(session), "Landroid/location/Location;", 3,
            "const-string v0, \"photo-exif\"\nconst/4 v1, 0x0\nreturn-object v1", static = true)
        assertTrue(readsPlace(place))
        place.leavePlaceOut()
        val read = place.code()
        assertEquals(LEAVE_DETAILS_OUT, read[0].reference())
        assertEquals("no position", listOf(Opcode.IF_EQZ, Opcode.CONST_4, Opcode.RETURN_OBJECT), read.subList(2, 5).map { it.opcode })
        assertEquals(PHOTO_PLACE, read[5].reference())
    }

    private fun mediaData(vararg takes: String, code: String) = method(MEDIA_DATA, "<init>", takes.toList(), "V", 4, code)

    @Test
    fun `the maker note is cleaned between the builder and the MediaData`() {
        val builder = "Lfixture/Builder;"
        val copies = mediaData(builder, code = """
            iget-object v0, p1, $builder->A0O:$string
            iput-object v0, p0, $MEDIA_DATA->$MAKER_NOTE:$string
            return-void
        """)
        assertEquals(1, makerNoteCopy(copies))
        copies.leaveTextOut(1, at = 1)
        val steps = copies.code()
        assertEquals(CLEAN_DETAILS, steps[1].reference())
        assertEquals(0 to 1, steps[1].range())
        assertEquals(0, steps[2].register())
        assertEquals(Opcode.IPUT_OBJECT, steps[3].opcode)

        assertNull("a parcel's", makerNoteCopy(mediaData("Landroid/os/Parcel;", code = """
            invoke-virtual { p1 }, Landroid/os/Parcel;->readString()$string
            move-result-object v0
            iput-object v0, p0, $MEDIA_DATA->$MAKER_NOTE:$string
            return-void
        """)))
    }

    private fun resized(before: String) = method("Lfixture/Done;", "onSuccess", listOf("Ljava/lang/Object;"), "V", 6, """
        iget-object v2, p1, $RESIZER_RESULT->A01:$string
        if-eqz v2, :none
        $before
        const-string v0, "exif_map_data"
        invoke-virtual { v1, v0, v2 }, Ljava/util/AbstractMap;->put(Ljava/lang/Object;Ljava/lang/Object;)Ljava/lang/Object;
        :none
        return-void
    """)

    @Test
    fun `a resized photo's details are cleaned before Facebook asks whether there are any`() {
        val done = resized("const/4 v1, 0x0")
        assertEquals(0, resizedDetails(done))
        done.leaveTextOut(0, at = 1)
        val steps = done.code()
        assertEquals(CLEAN_DETAILS, steps[1].reference())
        assertEquals(2, steps[2].register())
        assertEquals("the check for none sees the answer", Opcode.IF_EQZ, steps[3].opcode)
        assertNull("another value under that name", resizedDetails(resized("const/4 v2, 0x0")))
    }
}
