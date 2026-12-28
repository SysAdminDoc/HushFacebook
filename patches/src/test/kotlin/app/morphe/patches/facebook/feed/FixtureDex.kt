/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.patches.facebook.feed

import app.morphe.patches.facebook.feed.aidetected.EXTENSION_CLASSES
import com.android.tools.smali.dexlib2.Opcodes
import com.android.tools.smali.dexlib2.dexbacked.DexBackedDexFile
import com.android.tools.smali.dexlib2.iface.ClassDef
import com.android.tools.smali.dexlib2.iface.Method
import com.android.tools.smali.dexlib2.iface.instruction.Instruction
import com.android.tools.smali.dexlib2.iface.instruction.ReferenceInstruction
import com.android.tools.smali.dexlib2.iface.reference.FieldReference
import com.android.tools.smali.dexlib2.iface.reference.MethodReference
import com.android.tools.smali.dexlib2.iface.reference.TypeReference
import com.android.tools.smali.dexlib2.immutable.ImmutableClassDef
import com.android.tools.smali.dexlib2.immutable.ImmutableMethod
import java.io.File
import java.lang.ref.SoftReference
import java.nio.ByteBuffer
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import java.nio.file.Path
import java.nio.file.attribute.BasicFileAttributes
import java.nio.file.attribute.FileTime
import java.security.DigestOutputStream
import java.security.MessageDigest
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.locks.ReentrantReadWriteLock
import java.util.zip.ZipFile
import java.util.zip.ZipInputStream

/**
 * The dex files of a fixture bundle, parsed once per test JVM (FixtureParseMemo) from the files
 * FixtureDexCache expanded. Only those expanded dex files land in the worker's temporary
 * directory, and the parsed set is held softly, so the fixture task's heap decides how long it
 * stays. Returned immutable copies keep none of the dex they came from.
 */
internal object FixtureDex {
    private val cache = FixtureDexCache().also { cache ->
        Runtime.getRuntime().addShutdownHook(Thread({ cache.close() }, "fixture-dex-cleanup"))
    }
    private val parsed = FixtureParseMemo(cache::forEach) { bytes ->
        IndexedDex(DexBackedDexFile(Opcodes.getDefault(), ByteBuffer.wrap(bytes)))
    }

    private fun forEachDex(bundle: File, visit: (DexBackedDexFile) -> Unit) {
        for (indexed in parsed.get(bundle)) visit(indexed.dex)
    }

    private fun forEachIndexed(bundle: File, visit: (IndexedDex) -> Unit) {
        for (indexed in parsed.get(bundle)) visit(indexed)
    }

    /**
     * Every dex of the bundle, one at a time, for a test that looks for several things in one
     * pass. Whatever [visit] keeps has to be copied out, as the other readers here do.
     */
    fun forEach(bundle: File, visit: (DexBackedDexFile) -> Unit) = forEachDex(bundle, visit)

    /** The classes of [types] the bundle carries, by type. */
    fun classes(bundle: File, types: Set<String>): Map<String, ClassDef> {
        val found = mutableMapOf<String, ClassDef>()
        forEachIndexed(bundle) { indexed ->
            // In class order within each dex, as a walk of dex.classes finds them.
            types.filter { it !in found }.mapNotNull { type -> indexed.classIndex(type) }.sorted().forEach { index ->
                val classDef = indexed.dex.classSection[index]
                found[classDef.type] = ImmutableClassDef.of(classDef)
            }
        }
        return found
    }

    /**
     * Every method that [wanted] picks, in the dex files [dexFilter] lets through. The filter is how
     * a whole-APK search stays quick: a call needs its target in the dex's method section, and a
     * name needs to be in its string section, so a dex without them can be skipped unread.
     */
    fun methodsWhere(bundle: File, dexFilter: (DexBackedDexFile) -> Boolean, wanted: (Method) -> Boolean): List<Method> {
        val found = mutableListOf<Method>()
        forEachDex(bundle) { dex ->
            if (!dexFilter(dex)) return@forEachDex
            for (classDef in dex.classes) {
                for (method in classDef.methods) {
                    if (wanted(method)) found += ImmutableMethod.of(method)
                }
            }
        }
        return found
    }

    /** Every method named [name], in the dex files whose strings hold that name: one Redex keeps. */
    fun methodsNamed(bundle: File, name: String): List<Method> =
        methodsWhere(bundle, { dex -> indexedOf(bundle, dex).hasString(name) }) { it.name == name }

    /**
     * Every method [wanted] picks that names [literal], itself or by asking a string table among the
     * classes holding it: the fixture side of the patches' own methodsNaming. A table's indices for
     * the literal are read once.
     */
    fun methodsNaming(bundle: File, literal: String, wanted: (Method) -> Boolean = { true }): List<Method> {
        val holders = classesHolding(bundle, literal).filterNot { it.type.startsWith(EXTENSION_CLASSES) }.associateBy { it.type }
        val tables = holders.values.filter { owner -> owner.methods.any { isStringTable(it) && holdsString(it, literal) } }
            .map { it.type }.toSet()
        val indices = HashMap<String, Set<Int>>()
        fun asks(code: List<Instruction>, at: Int): Boolean {
            val index = tableIndexAt(code, at) ?: return false
            val call = (code[at] as ReferenceInstruction).reference as MethodReference
            if (call.definingClass !in tables) return false
            return index in indices.getOrPut("$call") {
                resolveStatic(holders.getValue(call.definingClass), call)?.let { tableIndices(it, literal) }.orEmpty()
            }
        }
        return methodsWhere(bundle, { dex -> indexedOf(bundle, dex).let { it.hasString(literal) || tables.any(it::hasType) } }) { method ->
            if (method.definingClass.startsWith(EXTENSION_CLASSES) || !wanted(method)) return@methodsWhere false
            val code = method.implementation?.instructions?.toList() ?: return@methodsWhere false
            holdsString(method, literal) || code.indices.any { asks(code, it) }
        }
    }

    /** Every class with a method that loads exactly [string]. Only the dex files holding it are walked. */
    fun classesHolding(bundle: File, string: String): List<ClassDef> {
        val found = mutableListOf<ClassDef>()
        forEachIndexed(bundle) { indexed ->
            for (index in indexed.classesHolding(string)) found += ImmutableClassDef.of(indexed.dex.classSection[index])
        }
        return found
    }

    /**
     * Every class naming [type]: as its superclass or an interface, or in its code as a type or a
     * member's owner. The fixture side of the patches' classDefForEachReferencing on one type; only
     * the dex files whose type section holds it are walked.
     */
    fun classesNaming(bundle: File, type: String): List<ClassDef> {
        val found = mutableListOf<ClassDef>()
        forEachIndexed(bundle) { indexed ->
            if (!indexed.hasType(type)) return@forEachIndexed
            for (classDef in indexed.dex.classes) {
                if (names(classDef, type)) found += ImmutableClassDef.of(classDef)
            }
        }
        return found
    }

    private fun names(classDef: ClassDef, type: String): Boolean =
        classDef.superclass == type || type in classDef.interfaces || classDef.methods.any { method ->
            method.implementation?.instructions?.any { instruction ->
                when (val reference = (instruction as? ReferenceInstruction)?.reference) {
                    is TypeReference -> reference.type == type
                    is MethodReference -> reference.definingClass == type
                    is FieldReference -> reference.definingClass == type
                    else -> false
                }
            } == true
        }

    private fun indexedOf(bundle: File, dex: DexBackedDexFile): IndexedDex = parsed.get(bundle).first { it.dex === dex }
}

/**
 * A parsed dex and what FixtureDex has learned about it: where each class type sits, whether a
 * string or type is in its tables, and which classes load a string. The fixture tests ask the same
 * questions of the same bundles hundreds of times, and each used to walk every class of every dex
 * (63 minutes for the whole fixture suite on XRAY-PC, 2026-12-25). This sits beside the dex in the
 * softly held parsed set, so a short heap drops both together.
 */
internal class IndexedDex(val dex: DexBackedDexFile) {
    private val strings by lazy { SortedNames(dex.stringSection) }
    private val types by lazy { SortedNames(dex.typeSection) }
    private val holders = ConcurrentHashMap<String, IntArray>()

    /** Each type index's class in the class section, or -1 for a type the dex only refers to. */
    private val classOfType: IntArray by lazy {
        val classes = dex.classSection
        val found = IntArray(dex.typeSection.size) { -1 }
        for (index in classes.indices) {
            // class_def_item starts with its class_idx, the type index of the class itself.
            val type = dex.buffer.readSmallUint(classes.getOffset(index))
            if (found[type] < 0) found[type] = index
        }
        // A check that the raw read above is the class's own type, at both ends of the section.
        for (index in listOf(0, classes.size - 1).filter { it >= 0 }.distinct()) {
            val type = dex.buffer.readSmallUint(classes.getOffset(index))
            check(dex.typeSection[type] == classes[index].type) { "class_idx of class $index isn't its type" }
        }
        found
    }

    fun hasString(value: String): Boolean = strings.holds(value)

    fun hasType(value: String): Boolean = types.holds(value)

    /** The class section index of the class whose type is [type], or null when this dex has none. */
    fun classIndex(type: String): Int? = types.indexOf(type)?.let { classOfType[it] }?.takeIf { it >= 0 }

    /** The class section indices of every class with a method that loads exactly [string], in class order. */
    fun classesHolding(string: String): IntArray = holders.getOrPut(string) {
        if (!hasString(string)) IntArray(0) else {
            val classes = dex.classSection
            classes.indices.filter { index -> classes[index].methods.any { holdsString(it, string) } }.toIntArray()
        }
    }
}

/**
 * A dex string or type table. The dex format keeps both sorted, so a name is found by binary
 * search once the table has been seen to be in String.compareTo order; a table that isn't is
 * searched end to end, as before.
 */
internal class SortedNames(private val names: List<String>) {
    private val sorted = (1 until names.size).all { names[it - 1] < names[it] }

    fun holds(name: String): Boolean = indexOf(name) != null

    fun indexOf(name: String): Int? {
        if (!sorted) return names.indexOf(name).takeIf { it >= 0 }
        var low = 0
        var high = names.size - 1
        while (low <= high) {
            val middle = (low + high) ushr 1
            val order = names[middle].compareTo(name)
            when {
                order < 0 -> low = middle + 1
                order > 0 -> high = middle - 1
                else -> return middle
            }
        }
        return null
    }
}

/**
 * Each bundle's dex files, read and parsed once per test JVM and kept softly. [read] hands over a
 * bundle's dex bytes in order (FixtureDexCache.forEach, which hashes the whole bundle and checks
 * every expanded file as it goes), and [parse] turns each into what the callers walk.
 *
 * The fixture tests ask for the same one or two bundles several hundred times. Hashing a 217 MB
 * bundle twice and 149 MB of dex once more on every ask was most of their time, so it happens on
 * the first ask now and the parsed set answers the rest. A bundle is known again by its real path,
 * size, modification time and file key, and one replaced under the same path in a way that moves
 * any of those is read afresh. A swap that keeps all four is left to :patches:fixtureTest, which
 * holds the fixture folder's SHA-256 digests from its start to its end. A heap that runs short
 * drops a parsed set, and the next ask reads it again from the expanded files.
 */
internal class FixtureParseMemo<T : Any>(
    private val read: (File, (ByteArray) -> Unit) -> Unit,
    private val parse: (ByteArray) -> T,
) {
    private data class Identity(val path: String, val size: Long, val modified: FileTime, val key: Any?)
    private val parsed = ConcurrentHashMap<Identity, SoftReference<List<T>>>()

    fun get(bundle: File): List<T> {
        val identity = identity(bundle)
        parsed[identity]?.get()?.let { return it }
        synchronized(parsed) {
            parsed[identity]?.get()?.let { return it }
            val files = mutableListOf<T>()
            read(bundle) { bytes -> files += parse(bytes) }
            check(identity(bundle) == identity) { "Fixture changed while reading: ${bundle.name}" }
            // An earlier version of the same file is no use to anyone now.
            parsed.keys.removeIf { it.path == identity.path }
            val kept = files.toList()
            parsed[identity] = SoftReference(kept)
            return kept
        }
    }

    private fun identity(bundle: File): Identity {
        val path = bundle.toPath().toRealPath()
        val attributes = Files.readAttributes(path, BasicFileAttributes::class.java)
        return Identity(path.toString(), attributes.size(), attributes.lastModifiedTime(), attributes.fileKey())
    }
}

/** Content-bound files belong only to this cache. Publication waits for complete extraction. */
internal class FixtureDexCache : AutoCloseable {
    internal val directory: Path = Files.createTempDirectory("hushfacebook-fixture-dex-")
    private data class Entry(val path: Path, val size: Long, val sha256: String)
    private val expanded = ConcurrentHashMap<String, List<Entry>>()
    private val lifecycle = ReentrantReadWriteLock()
    private var closed = false

    fun forEach(bundle: File, visit: (ByteArray) -> Unit) {
        val lock = lifecycle.readLock()
        lock.lock()
        try {
            check(!closed) { "Fixture cache is closed" }
            val content = hash(bundle)
            val entries = expanded.computeIfAbsent(content) { expand(bundle, content) }
            for (entry in entries) {
                check(Files.isRegularFile(entry.path, NOFOLLOW_LINKS) && Files.size(entry.path) == entry.size) {
                    "Fixture cache file changed: ${entry.path.fileName}"
                }
                val bytes = Files.readAllBytes(entry.path)
                check(bytes.size.toLong() == entry.size && digest(MessageDigest.getInstance("SHA-256").digest(bytes)) == entry.sha256) {
                    "Fixture cache bytes changed: ${entry.path.fileName}"
                }
                visit(bytes)
            }
            check(hash(bundle) == content) { "Fixture changed while reading: ${bundle.name}" }
        } finally {
            lock.unlock()
        }
    }

    private fun expand(bundle: File, content: String): List<Entry> {
        val work = Files.createTempDirectory(directory, "bundle-")
        try {
            val entries = mutableListOf<Entry>()
            ZipFile(bundle).use { zip ->
                val base = checkNotNull(zip.getEntry("base.apk")) { "${bundle.name} holds no base.apk" }
                ZipInputStream(zip.getInputStream(base).buffered()).use { apk ->
                    while (true) {
                        val entry = apk.nextEntry ?: break
                        if (!DEX.matches(entry.name)) continue
                        check(!entry.isDirectory && entries.none { it.path.fileName.toString() == entry.name }) {
                            "Duplicate or invalid fixture dex: ${entry.name}"
                        }
                        val path = work.resolve(entry.name)
                        val sha = MessageDigest.getInstance("SHA-256")
                        DigestOutputStream(Files.newOutputStream(path), sha).use { apk.copyTo(it) }
                        val size = Files.size(path)
                        check(size in 1..Int.MAX_VALUE.toLong()) { "Invalid fixture dex size: ${entry.name}" }
                        entries += Entry(path, size, digest(sha.digest()))
                    }
                }
            }
            check(entries.isNotEmpty()) { "${bundle.name} holds no dex files" }
            check(hash(bundle) == content) { "Fixture changed while expanding: ${bundle.name}" }
            return entries.toList()
        } catch (failure: Throwable) {
            try { remove(work) } catch (cleanup: Exception) { failure.addSuppressed(cleanup) }
            throw failure
        }
    }

    override fun close() {
        val lock = lifecycle.writeLock()
        lock.lock()
        try {
            if (closed) return
            remove(directory)
            expanded.clear()
            closed = true
        } finally {
            lock.unlock()
        }
    }

    private fun hash(file: File): String {
        val sha = MessageDigest.getInstance("SHA-256")
        file.inputStream().buffered().use { stream ->
            val buffer = ByteArray(64 * 1024)
            while (true) {
                val count = stream.read(buffer)
                if (count < 0) break
                sha.update(buffer, 0, count)
            }
        }
        return digest(sha.digest())
    }

    private fun digest(bytes: ByteArray) = bytes.joinToString("") { (it.toInt() and 255).toString(16).padStart(2, '0') }

    private fun remove(root: Path) {
        // Files.walk does not follow symlinks. Never traverse outside our owned temporary tree.
        Files.walk(root).use { paths -> paths.sorted(Comparator.reverseOrder()).forEach { Files.deleteIfExists(it) } }
    }

    companion object {
        private val DEX = Regex("""classes\d*\.dex""")
    }
}
