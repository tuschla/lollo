package app.milestone

import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.platform.Font
import app.milestone.resources.Res
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.usePinned
import org.jetbrains.compose.resources.ExperimentalResourceApi
import platform.Foundation.NSData
import platform.Foundation.NSURL
import platform.Foundation.dataWithContentsOfURL
import platform.posix.memcpy

internal actual val AppFontFamily: FontFamily = FontFamily(
    bundled("schibsted_grotesk_regular", FontWeight.Normal),
    bundled("schibsted_grotesk_medium", FontWeight.Medium),
    bundled("schibsted_grotesk_bold", FontWeight.Bold),
    bundled("schibsted_grotesk_extrabold", FontWeight.ExtraBold),
)

/** The bundled font file [name]. Compose's own resource fonts load inside a
 *  composition only, and [Type] is read outside it (text measuring, the run map). */
private fun bundled(name: String, weight: FontWeight): Font =
    Font(identity = name, getData = { fontBytes(name) }, weight = weight)

@OptIn(ExperimentalResourceApi::class, ExperimentalForeignApi::class)
private fun fontBytes(name: String): ByteArray {
    val uri = Res.getUri("font/$name.ttf")
    val data = NSURL.URLWithString(uri)?.let { NSData.dataWithContentsOfURL(it) } ?: error("no bundled font at $uri")
    val bytes = ByteArray(data.length.toInt())
    bytes.usePinned { memcpy(it.addressOf(0), data.bytes, data.length) }
    return bytes
}
