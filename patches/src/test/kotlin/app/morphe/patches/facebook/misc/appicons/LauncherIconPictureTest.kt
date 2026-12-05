/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.patches.facebook.misc.appicons

import app.morphe.patcher.patch.PatchException
import app.morphe.patches.facebook.misc.extension.PatchLogCapture
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.w3c.dom.Document
import org.w3c.dom.Element
import java.awt.image.BufferedImage
import java.io.ByteArrayOutputStream
import java.io.File
import javax.imageio.ImageIO
import javax.xml.parsers.DocumentBuilderFactory
import javax.xml.transform.TransformerFactory
import javax.xml.transform.dom.DOMSource
import javax.xml.transform.stream.StreamResult

/**
 * The launcher icon patch with Icon picture set (#592), on a decoded folder laid out as Facebook's
 * is: a PNG becomes a foreground at every density, each the 108 dp layer's size with the picture
 * in its 72 dp safe zone, an SVG becomes the foreground's vector, and a picture that can't be used
 * leaves the icon as it was with a warning instead of failing the patch.
 */
class LauncherIconPictureTest {
    @get:Rule val folder = TemporaryFolder()

    private lateinit var resources: FolderResources
    private val iconPath = "res/mipmap-anydpi/icon_katana.xml"

    /** A decoded APK as a folder, the way the patcher hands its files to a resource patch. */
    private class FolderResources(val root: File) : IconResources {
        override fun decode(vararg globs: String): List<String> {
            val patterns = globs.map { glob -> Regex(glob.split('*').joinToString("[^/]*") { Regex.escape(it) }) }
            return root.walkTopDown().filter { it.isFile }.map { it.relativeTo(root).invariantSeparatorsPath }
                .filter { path -> patterns.any { it.matches(path) } }.sorted().toList()
        }

        override fun file(path: String) = File(root, path)

        override fun edit(path: String, change: (Document) -> Unit) {
            val document = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(file(path))
            change(document)
            TransformerFactory.newInstance().newTransformer().transform(DOMSource(document), StreamResult(file(path)))
        }
    }

    @Before
    fun decodedFacebook() {
        val root = folder.newFolder("decoded")
        fun write(path: String, text: String) = File(root, path).apply { parentFile.mkdirs() }.writeText(text.trimIndent())
        write(
            "AndroidManifest.xml",
            """
            <manifest xmlns:android="http://schemas.android.com/apk/res/android" package="com.facebook.katana">
                <application android:icon="@mipmap/icon_katana" android:roundIcon="@mipmap/icon_katana"/>
            </manifest>
            """,
        )
        write(
            iconPath,
            """
            <adaptive-icon xmlns:android="http://schemas.android.com/apk/res/android">
                <background android:drawable="@mipmap/icon_katana_background"/>
                <foreground android:drawable="@mipmap/icon_katana_foreground"/>
                <monochrome android:drawable="@drawable/icon_katana_monochrome"/>
            </adaptive-icon>
            """,
        )
        for (density in LAUNCHER_DENSITIES) {
            File(root, "res/mipmap-${density.qualifier}/icon_katana_foreground.png").apply { parentFile.mkdirs() }.writeBytes(png(8, 8))
        }
        resources = FolderResources(root)
        PristineLauncherIcon.clear()
    }

    @After
    fun forgetTheIcon() = PristineLauncherIcon.clear()

    private fun picture(name: String, bytes: ByteArray) = folder.newFile(name).apply { writeBytes(bytes) }.path

    private fun icon(): Document = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(resources.file(iconPath))

    private fun Document.layer(tag: String): Element? =
        documentElement.childNodes.let { nodes -> (0 until nodes.length).mapNotNull { nodes.item(it) as? Element } }.firstOrNull { it.tagName == tag }

    private fun pictureFiles() = resources.decode("res/*/$PICTURE_NAME.png")

    @Test
    fun `a PNG goes in at every density at the layer's size, padded to the safe zone`() {
        // Wider than tall, opaque red with a blue right half, so both the padding and the shape show.
        val image = BufferedImage(200, 100, BufferedImage.TYPE_INT_ARGB)
        for (y in 0 until 100) for (x in 0 until 200) image.setRGB(x, y, if (x < 100) 0xffff0000.toInt() else 0xff0000ff.toInt())
        val infos = PatchLogCapture.infos { drawLauncherIcon(resources, null, null, picture("mine.png", png(image))) }

        assertEquals(LAUNCHER_DENSITIES.map { "res/mipmap-${it.qualifier}/$PICTURE_NAME.png" }.sorted(), pictureFiles())
        for (density in LAUNCHER_DENSITIES) {
            val layer = density.layer
            val zone = density.safeZone
            assertEquals("the safe zone is two thirds of the layer", layer * 2, zone * 3)
            val drawn = ImageIO.read(resources.file("res/mipmap-${density.qualifier}/$PICTURE_NAME.png"))
            assertEquals(density.qualifier, layer to layer, drawn.width to drawn.height)
            // The picture's longer side fills the safe zone and its shorter one is centered too.
            val left = (layer - zone) / 2
            val top = (layer - zone / 2) / 2
            for (y in 0 until layer) for (x in 0 until layer) {
                val alpha = drawn.getRGB(x, y) ushr 24
                val inside = x in left until left + zone && y in top until top + zone / 2
                assertEquals("${density.qualifier} at $x, $y", if (inside) 0xff else 0, alpha)
            }
            assertEquals(0xffff0000.toInt(), drawn.getRGB(left, top))
            assertEquals(0xff0000ff.toInt(), drawn.getRGB(left + zone - 1, top + zone / 2 - 1))
        }

        val icon = icon()
        val front = icon.layer("foreground")!!
        assertEquals("@mipmap/$PICTURE_NAME", front.getAttribute("android:drawable"))
        assertFalse("the foreground draws nothing else", front.hasChildNodes())
        assertEquals("no themed layer drawing the logo in its place", null, icon.layer("monochrome"))
        assertEquals("@mipmap/icon_katana_background", icon.layer("background")!!.getAttribute("android:drawable"))
        assertTrue(infos.toString(), infos.single().contains("the home screen icon is your picture mine.png, 200 by 100 pixels, scaled up"))
        assertTrue("Pick the app icon's Facebook choice keeps the icon as it was", PristineLauncherIcon.xml!!.contains("icon_katana_foreground"))
    }

    @Test
    fun `an SVG that converts goes in as the foreground's vector, with no PNG`() {
        val svg = """<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 24 24"><circle cx="12" cy="12" r="10" fill="#e53935"/></svg>"""
        val warnings = PatchLogCapture.warnings {
            drawLauncherIcon(resources, LauncherIconStyle.HUSHFACEBOOK.key, "#ffffff", picture("mark.svg", svg.toByteArray()))
        }
        assertEquals(emptyList<String>(), warnings)
        assertEquals(emptyList<String>(), pictureFiles())
        val icon = icon()
        val front = icon.layer("foreground")!!
        assertFalse(front.hasAttribute("android:drawable"))
        val vector = front.getElementsByTagName("vector").item(0) as Element
        assertEquals("36", vector.getAttribute("android:viewportWidth"))
        val path = vector.getElementsByTagName("path").item(0) as Element
        assertEquals("#ffe53935", path.getAttribute("android:fillColor"))
        assertEquals(null, icon.layer("monochrome"))
        assertEquals("#ffffffff", (icon.layer("background")!!.getElementsByTagName("color").item(0) as Element).getAttribute("android:color"))
    }

    @Test
    fun `an SVG that doesn't convert leaves the icon as it was and says why`() {
        val before = resources.file(iconPath).readBytes()
        val svg = """<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 24 24"><text y="20">FB</text></svg>"""
        val warnings = PatchLogCapture.warnings { drawLauncherIcon(resources, null, null, picture("words.svg", svg.toByteArray())) }
        val warning = warnings.single()
        assertTrue(warning, warning.startsWith("Hushfacebook settings, Icon picture: the SVG \"words.svg\" has text in it"))
        assertTrue(warning, warning.endsWith("The home screen icon is patched without it."))
        assertArrayEquals("the stock icon", before, resources.file(iconPath).readBytes())
        assertEquals(emptyList<String>(), pictureFiles())
        assertEquals(null, PristineLauncherIcon.xml)
    }

    @Test
    fun `a picture that can't be used leaves out only the picture, never the patch`() {
        val before = resources.file(iconPath).readBytes()
        for (path in listOf(folder.root.resolve("gone.png").path, picture("notes.png", "not a picture".toByteArray()))) {
            val warnings = PatchLogCapture.warnings { drawLauncherIcon(resources, null, null, path) }
            assertTrue(warnings.toString(), warnings.single().startsWith("Hushfacebook settings, Icon picture: "))
            assertArrayEquals(path, before, resources.file(iconPath).readBytes())
        }
        // With a style picked, the style is still drawn.
        val warnings = PatchLogCapture.warnings {
            drawLauncherIcon(resources, LauncherIconStyle.HUSHFACEBOOK.key, null, folder.root.resolve("gone.svg").path)
        }
        assertTrue(warnings.single().contains("there's no file at"))
        val front = icon().layer("foreground")!!
        assertEquals("the logo's four shapes", 4, front.getElementsByTagName("path").length)
        assertEquals(emptyList<String>(), pictureFiles())
    }

    @Test
    fun `a Facebook that already has the picture's name is refused before anything changes`() {
        val before = resources.file(iconPath).readBytes()
        File(resources.root, "res/mipmap-hdpi/$PICTURE_NAME.png").writeBytes(png(8, 8))
        val message = assertThrows(PatchException::class.java) {
            drawLauncherIcon(resources, null, null, picture("mine.png", png(64, 64)))
        }.message!!
        assertTrue(message, message.contains("already has res/mipmap-hdpi/$PICTURE_NAME.png"))
        assertArrayEquals(before, resources.file(iconPath).readBytes())
        assertEquals(listOf("res/mipmap-hdpi/$PICTURE_NAME.png"), pictureFiles())
    }

    private fun png(width: Int, height: Int) = png(BufferedImage(width, height, BufferedImage.TYPE_INT_ARGB))

    private fun png(image: BufferedImage): ByteArray = ByteArrayOutputStream().also { assertTrue(ImageIO.write(image, "png", it)) }.toByteArray()
}
