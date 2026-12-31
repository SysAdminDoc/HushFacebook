/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.patches.facebook.media.progressbar

import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.patch.PatchException
import app.morphe.patcher.util.proxy.mutableTypes.MutableMethod
import com.android.tools.smali.dexlib2.AccessFlags
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.builder.BuilderOffsetInstruction
import com.android.tools.smali.dexlib2.iface.instruction.ReferenceInstruction
import com.android.tools.smali.dexlib2.immutable.ImmutableClassDef
import com.android.tools.smali.dexlib2.immutable.ImmutableMethod
import com.android.tools.smali.dexlib2.immutable.ImmutableMethodImplementation
import com.android.tools.smali.dexlib2.immutable.ImmutableMethodParameter
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertThrows
import org.junit.Test

/**
 * Where the scrubber's progress update checks for a drag before its time writer, where the newer
 * player's controls extension posts its hide, and where the bar's step for TalkBack works out its
 * spot, on each shape Facebook has shipped, beside the near misses refused.
 */
class KeepProgressBarShapesTest {
    private val base = "Lfixture/Base;"
    private val state = "Lfixture/State;"
    private val write = "invoke-static {p0}, $base->write($base)V"

    private fun method(name: String, body: String) = MutableMethod(
        ImmutableMethod(
            base, name, listOf(ImmutableMethodParameter(base, null, null)), "V",
            AccessFlags.PUBLIC.value or AccessFlags.STATIC.value, null, null,
            ImmutableMethodImplementation(3, emptyList(), null, null),
        ),
    ).apply { addInstructions(0, body.trimIndent()) }

    private val controls = "Lfixture/Controls;"
    private val other = "Lfixture/Other;"

    /** A video extension's event method, with room for the hide's handler, runnable and wide delay. */
    private fun event(body: String) = MutableMethod(
        ImmutableMethod(
            base, "event", listOf(ImmutableMethodParameter(base, null, null)), "V",
            AccessFlags.PUBLIC.value or AccessFlags.STATIC.value, null, null,
            ImmutableMethodImplementation(6, emptyList(), null, null),
        ),
    ).apply { addInstructions(0, body.trimIndent()) }

    /**
     * The controls extension's branch as 586 (`LX/0YE3;->A0J`) and 587 (`LX/0Oru;->A0K`) have it: drop
     * the pending hide, then post it after 10 seconds with accessibility on, else 3, the short wait
     * jumping back to the post.
     */
    private val controlsHide = """
        sget-object v3, $controls->handler:Landroid/os/Handler;
        const/4 v0, 0x0
        invoke-virtual {v3, v0}, $REMOVE_CALLBACKS
        sget-object v2, $controls->hide:Ljava/lang/Runnable;
        invoke-static {}, Lfixture/Accessibility;->on()Z
        move-result v0
        if-eqz v0, :short
        const-wide/16 v0, 0x2710
        :post
        invoke-virtual {v3, v2, v0, v1}, $POST_DELAYED
        return-void
        :short
        const-wide/16 v0, 0xbb8
        goto :post
    """

    /**
     * 586 merged the controls extension's event method with fifteen other video extensions', picked
     * by class. Only the hide's post goes through the extension: the method's first instruction and
     * every other extension's branch stay Facebook's, and the short wait still jumps to the post (#447).
     */
    @Test
    fun `586's merged controls extension keeps running the other extensions`() {
        val method = event("""
            instance-of v0, p0, $controls
            if-eqz v0, :other
            $controlsHide
            :other
            instance-of v0, p0, $other
            if-eqz v0, :done
            invoke-static {p0}, $other->handle($base)V
            :done
            return-void
        """)
        val original = method.implementation!!.instructions.toList()
        val post = original.indexOfFirst { (it as? ReferenceInstruction)?.reference?.toString() == POST_DELAYED }
        method.noHidePostWhileKept()
        val patched = method.implementation!!.instructions.toList()
        assertEquals("the hook added or dropped instructions", original.size, patched.size)
        assertEquals("the method no longer starts with Facebook's pick", Opcode.INSTANCE_OF, patched[0].opcode)
        assertEquals(POSTS_CONTROLS_HIDE, (patched[post] as ReferenceInstruction).reference.toString())
        assertEquals(Opcode.INVOKE_STATIC, patched[post].opcode)
        val others = original.indices.filter { it != post }
        assertEquals(others.map { original[it].opcode }, others.map { patched[it].opcode })
        val jump = patched.indexOfFirst { it.opcode == Opcode.GOTO }
        assertEquals("the short wait no longer jumps to the post", post, (patched[jump] as BuilderOffsetInstruction).target.location.index)
    }

    /** A method posting two runnables with a delay can't say which is the hide, so it's refused. */
    @Test
    fun `a second post is refused`() {
        val method = event("""
            $controlsHide
            invoke-virtual {v3, v2, v0, v1}, $POST_DELAYED
            return-void
        """)
        assertThrows(PatchException::class.java) { method.noHidePostWhileKept() }
    }

    private val fade = "Lfixture/Fade;"
    private val dispatcher = "Lfixture/Dispatcher;"

    private fun instance(type: String, name: String, parameters: List<String>, body: String) = ImmutableMethod.of(
        MutableMethod(
            ImmutableMethod(
                type, name, parameters.map { ImmutableMethodParameter(it, null, null) }, "V",
                AccessFlags.PUBLIC.value, null, null, ImmutableMethodImplementation(3, emptyList(), null, null),
            ),
        ).apply { addInstructions(0, body.trimIndent()) },
    )

    /** 587's `LX/0Otp;`: a constructor keeping the controls' dispatcher, and a run() sending it the fade. */
    private fun fadeClass(type: String = fade, vararg extra: ImmutableMethod) = ImmutableClassDef(
        type, AccessFlags.PUBLIC.value, "Ljava/lang/Object;", listOf(RUNNABLE), null, null, null,
        listOf(
            instance(type, "<init>", listOf(dispatcher), """
                invoke-direct {p0}, Ljava/lang/Object;-><init>()V
                iput-object p1, p0, $type->dispatcher:$dispatcher
                return-void
            """),
            instance(type, "run", emptyList(), """
                iget-object v0, p0, $type->dispatcher:$dispatcher
                invoke-interface {v0}, $dispatcher->fade()V
                return-void
            """),
        ) + extra,
    )

    private val second = "Lfixture/Second;"

    /**
     * 587's `LX/0Oru;->A0K`: drop the pending hide, build the runnable once into the field the hide reads
     * first, post it. [before] runs ahead of it, as other extensions' branches do where Redex merged them.
     */
    private fun fadeHide(
        before: String = "",
        build: String = "new-instance v2, $fade\ninvoke-direct {v2, p0}, $fade-><init>($dispatcher)V",
        store: String = "iput-object v2, p0, $controls->hide:Ljava/lang/Runnable;",
        posted: String = "v2",
    ) = event("""
        $before
        sget-object v3, $controls->handler:Landroid/os/Handler;
        const/4 v0, 0x0
        invoke-virtual {v3, v0}, $REMOVE_CALLBACKS
        iget-object v2, p0, $controls->hide:Ljava/lang/Runnable;
        if-nez v2, :cached
        $build
        :cached
        $store
        const-wide/16 v0, 0xbb8
        invoke-virtual {v3, $posted, v0, v1}, $POST_DELAYED
        return-void
    """)

    @Test
    fun `587's fade runnable is the one the controls hide builds and posts`() {
        val classes = mapOf(fade to fadeClass())
        val (runnable, run) = extensionFadeRunnable(fadeHide(), classes::get)
        assertEquals(fade, runnable.type)
        assertEquals("run", run.name)
    }

    /** 587 v7a (`LX/0Ksp;->A0I`) merges the hide with other extensions' branches that build a dozen runnables of their own. */
    @Test
    fun `the merged hide's other runnables are passed over`() {
        val other = """
            new-instance v2, $second
            invoke-direct {v2, p0}, $second-><init>($dispatcher)V
            invoke-static {v2}, Lfixture/Queue;->add(Ljava/lang/Runnable;)V
            new-instance v4, $second
            invoke-direct {v4, p0}, $second-><init>($dispatcher)V
            iput-object v4, p0, $controls->other:Ljava/lang/Runnable;
        """
        val classes = mapOf(fade to fadeClass(), second to fadeClass(second))
        assertEquals(fade, extensionFadeRunnable(fadeHide(before = other), classes::get).first.type)
    }

    /** A runnable with more methods than its constructor and run() may be merged with others, and the hook returns at the top. */
    @Test
    fun `a fade runnable carrying other methods is refused`() {
        val merged = fadeClass(fade, instance(fade, "other", emptyList(), "return-void"))
        assertThrows(PatchException::class.java) { extensionFadeRunnable(fadeHide(), mapOf(fade to merged)::get) }
    }

    /** Without the cache there's no telling the hide's runnable from another branch's. */
    @Test
    fun `a hide posting a runnable it doesn't cache is refused`() {
        assertThrows(PatchException::class.java) { extensionFadeRunnable(fadeHide(store = "nop"), mapOf(fade to fadeClass())::get) }
    }

    @Test
    fun `a hide posting another runnable than it builds is refused`() {
        val build = "new-instance v4, $fade\ninvoke-direct {v4, p0}, $fade-><init>($dispatcher)V"
        assertThrows(PatchException::class.java) { extensionFadeRunnable(fadeHide(build = build), mapOf(fade to fadeClass())::get) }
    }

    private fun progress(body: String): Pair<MutableMethod, ProgressUpdate> {
        val writer = method("write", "return-void")
        val update = method("update", body)
        val classDef = ImmutableClassDef(base, AccessFlags.PUBLIC.value, "Ljava/lang/Object;", null, null, null, null,
            listOf(ImmutableMethod.of(writer), ImmutableMethod.of(update)))
        return update to ProgressUpdate(classDef, update, writer)
    }

    /** Up to 585 the writer runs right after an if-ne on the drag state. */
    @Test
    fun `585's drag check falls through to the writer`() {
        val (update, found) = progress("""
            const/4 v1, 0x0
            sget-object v0, $state->DRAG:Ljava/lang/Integer;
            if-ne v1, v0, :done
            $write
            :done
            return-void
        """)
        assertEquals(1, dragCheck(update, found))
    }

    /**
     * 586 (`LX/0A4r;->A06`) jumps to the writer from an if-eq on the drag state and falls through to an
     * idle state check and more gates that also end there, the last an if-eqz.
     */
    @Test
    fun `586's drag check jumps to the writer`() {
        val (update, found) = progress("""
            const/4 v1, 0x0
            sget-object v0, $state->DRAG:Ljava/lang/Integer;
            if-eq v1, v0, :write
            sget-object v0, $state->IDLE:Ljava/lang/Integer;
            if-ne v1, v0, :done
            invoke-static {}, Lfixture/Gate;->open()Z
            move-result v0
            if-eqz v0, :done
            :write
            $write
            :done
            return-void
        """)
        assertEquals(1, dragCheck(update, found))
    }

    /** An if-eq onto the writer that compares something other than a static state isn't the drag check. */
    @Test
    fun `a jump to the writer after another read is refused`() {
        val (update, found) = progress("""
            const/4 v1, 0x0
            const/4 v0, 0x1
            if-eq v1, v0, :write
            invoke-static {}, Lfixture/Gate;->open()Z
            move-result v0
            if-eqz v0, :done
            :write
            $write
            :done
            return-void
        """)
        assertThrows(PatchException::class.java) { dragCheck(update, found) }
    }

    /** Two state checks jumping to the writer leave no one place for the hook. */
    @Test
    fun `two state jumps to the writer are refused`() {
        val (update, found) = progress("""
            const/4 v1, 0x0
            sget-object v0, $state->DRAG:Ljava/lang/Integer;
            if-eq v1, v0, :write
            sget-object v0, $state->SEEK:Ljava/lang/Integer;
            if-eq v1, v0, :write
            invoke-static {}, Lfixture/Gate;->open()Z
            move-result v0
            if-eqz v0, :done
            :write
            $write
            :done
            return-void
        """)
        assertThrows(PatchException::class.java) { dragCheck(update, found) }
    }

    @Test
    fun `a writer run twice is refused`() {
        val (update, found) = progress("""
            const/4 v1, 0x0
            sget-object v0, $state->DRAG:Ljava/lang/Integer;
            if-ne v1, v0, :done
            $write
            $write
            :done
            return-void
        """)
        assertThrows(PatchException::class.java) { dragCheck(update, found) }
    }

    private val seekBar = "Lfixture/Bar;"
    private val stepper = "Lfixture/Stepper;"
    private val listener = SEEK_BAR_LISTENER

    /** 591's step (`LX/0D8s;`) without the checks of which action it is and the events it sends. */
    private val steps = """
        iget-object v3, p0, $stepper->bar:$seekBar
        const/4 v5, 0x1
        const/16 v2, 0xb
        iget-boolean v0, v3, $seekBar->dragged:Z
        if-nez v0, :done
        invoke-virtual {v3}, $GET_PROGRESS
        move-result v4
        add-int/2addr v2, v4
        invoke-static {v2}, Lfixture/Clamp;->within(I)I
        move-result v2
        if-eq v2, v4, :done
        iget-object v1, v3, $seekBar->listener:$listener
        if-eqz v1, :done
        invoke-interface {v1, v3}, $listener->$ON_START_TRACKING
        invoke-virtual {v3, v2}, $SET_PROGRESS
        invoke-interface {v1, v3, v2, v5}, $listener->$ON_PROGRESS_CHANGED
        invoke-interface {v1, v3}, $listener->$ON_STOP_TRACKING
        :done
        return v5
    """

    /** A method of [type] answering a boolean, with six locals. */
    private fun answering(type: String, name: String, parameters: List<String>, body: String) = ImmutableMethod.of(
        MutableMethod(
            ImmutableMethod(
                type, name, parameters.map { ImmutableMethodParameter(it, null, null) }, "Z",
                AccessFlags.PUBLIC.value, null, null,
                ImmutableMethodImplementation(7 + parameters.size, emptyList(), null, null),
            ),
        ).apply { addInstructions(0, body.trimIndent()) },
    )

    private fun stepperClass(body: String) = ImmutableClassDef(
        stepper, AccessFlags.PUBLIC.value, "Ljava/lang/Object;", null, null, null, null,
        listOf(answering(stepper, "performAccessibilityAction", listOf("Landroid/view/View;", "I", "Landroid/os/Bundle;"), body)),
    )

    /** The step of a bar that makes itself a [stepper], and whose touch handler keeps its drag flag. */
    private fun stepOf(classes: Map<String, ImmutableClassDef>): BarStep {
        val bar = ImmutableClassDef(
            seekBar, AccessFlags.PUBLIC.value, SEEK_BAR, null, null, null, null,
            listOf(
                instance(seekBar, "<init>", listOf("Landroid/content/Context;"), """
                    invoke-direct {p0, p1}, $SEEK_BAR-><init>(Landroid/content/Context;)V
                    new-instance v0, $stepper
                    invoke-direct {v0, p0}, $stepper-><init>($seekBar)V
                    invoke-static {p0, v0}, Lfixture/Compat;->answers(Landroid/view/View;$stepper)V
                    return-void
                """),
                answering(seekBar, "onTouchEvent", listOf("Landroid/view/MotionEvent;"), """
                    const/4 v0, 0x1
                    iput-boolean v0, p0, $seekBar->dragged:Z
                    return v0
                """),
            ),
        )
        return barStep(bar, barTouch(bar), classes::get)
    }

    @Test
    fun `591's step is hooked where it compares the spot it lands on`() {
        val step = stepOf(mapOf(stepper to stepperClass(steps)))
        assertEquals(stepper, step.method.definingClass)
        assertEquals("the comparison isn't where the hook goes", 10, step.at)
        assertEquals("the spot isn't in v2", 2, step.register)
    }

    /** Each change leaves a step the hook would seek twice with, seek in a drag with, or not land with. */
    @Test
    fun `a step that isn't one whole drag to the spot it worked out is refused`() {
        val stop = "invoke-interface {v1, v3}, $listener->$ON_STOP_TRACKING"
        val set = "invoke-virtual {v3, v2}, $SET_PROGRESS"
        val misses = mapOf(
            "no check for a finger's drag" to steps.replace("if-nez v0, :done", "nop"),
            "a check of a flag no touch writes" to steps.replace("$seekBar->dragged:Z", "$seekBar->other:Z"),
            "a drag that never ends" to steps.replace(stop, "nop"),
            "a drag that ends twice" to steps.replace(stop, "$stop\n$stop"),
            "a drag that ends before the bar moves" to steps.replace(stop, "nop").replace(set, "$stop\n$set"),
            "another progress reported" to steps.replace("{v1, v3, v2, v5}", "{v1, v3, v4, v5}"),
            "the spot worked out again" to steps.replace("if-eqz v1, :done", "if-eqz v1, :done\nconst/4 v2, 0x0"),
            "no comparison of the spot" to steps.replace("if-eq v2, v4, :done", "nop"),
            "a jump onto the comparison" to steps.replace("const/4 v5, 0x1", "const/4 v5, 0x1\nif-eqz v5, :compare")
                .replace("if-eq v2, v4, :done", ":compare\nif-eq v2, v4, :done"),
        )
        for ((miss, body) in misses) {
            assertNotEquals("$miss changed nothing", steps, body)
            assertThrows(miss, PatchException::class.java) { stepOf(mapOf(stepper to stepperClass(body))) }
        }
        assertThrows("no delegate", PatchException::class.java) { stepOf(emptyMap()) }
    }
}
