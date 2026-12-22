package app.milestone

import java.io.File
import java.net.URLClassLoader
import org.junit.Assert.assertNotNull
import org.junit.Test

/**
 * [Type] and Theme.kt's own values refer to each other. Which one a process loads
 * first depends on the screen it opens on, so each order gets a class loader of its
 * own here: a style read while the other side is still initializing would be null.
 */
class TypeLoadOrderTest {

    private fun materialStyles(first: String) {
        val classpath = System.getProperty("java.class.path").split(File.pathSeparator).map { File(it).toURI().toURL() }
        URLClassLoader(classpath.toTypedArray(), ClassLoader.getSystemClassLoader().parent).use { loader ->
            Class.forName(first, true, loader)
            val styles = Class.forName("app.milestone.MaterialStyles", true, loader)
            val typography = styles.getDeclaredMethod("getTypography").invoke(styles.getField("INSTANCE").get(null))
            for (role in listOf("getHeadlineSmall", "getBodyLarge", "getBodySmall", "getLabelLarge", "getLabelMedium")) {
                assertNotNull("$role with $first loaded first", typography.javaClass.getMethod(role).invoke(typography))
            }
        }
    }

    @Test
    fun typeFirst() = materialStyles("app.milestone.Type")

    @Test
    fun themeFirst() = materialStyles("app.milestone.ThemeKt")
}
