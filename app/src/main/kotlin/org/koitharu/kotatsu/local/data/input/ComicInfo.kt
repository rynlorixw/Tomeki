package org.koitharu.kotatsu.local.data.input

import okio.FileSystem
import okio.Path
import okio.buffer
import org.xml.sax.Attributes
import org.xml.sax.InputSource
import org.xml.sax.SAXException
import org.xml.sax.helpers.DefaultHandler
import java.io.IOException
import java.io.StringReader
import javax.xml.parsers.SAXParserFactory

/** Optional sidecar for third-party archives. A native MangaIndex always wins. */
internal class ComicInfo private constructor(private val fields: Map<String, String>) {
	val title = fields["Title"]
	val number = fields["Number"]
	val volume = fields["Volume"]?.toIntOrNull()?.coerceAtLeast(0) ?: 0
	val displayTitle = fields["Series"]?.let { if (number == null) it else "$it #$number" } ?: title
	val writers = names("Writer")
	val genres = names("Genre")
	val summary = fields["Summary"]

	private fun names(key: String) = fields[key].orEmpty().split(',', ';')
		.map { it.trim() }.filter { it.isNotEmpty() }.toSet()

	companion object {
		private const val LIMIT = 256 * 1024
		fun read(fs: FileSystem, root: Path): ComicInfo? {
			try {
				val path = fs.list(root).firstOrNull { it.name.equals("ComicInfo.xml", true) } ?: return null
				return fs.source(path).buffer().use {
					if (it.request(LIMIT + 1L)) null else parse(it.readUtf8())
				}
			} catch (_: IOException) {
				return null
			}
		}

		fun parse(xml: String): ComicInfo? {
			if (xml.length > LIMIT || "<!DOCTYPE" in xml || "<!ENTITY" in xml) return null
			val values = mutableMapOf<String, String>()
			val handler = object : DefaultHandler() {
				var depth = 0
				val text = StringBuilder()
				override fun resolveEntity(publicId: String?, systemId: String?) = throw SAXException("External entity")
				override fun startElement(uri: String?, localName: String?, qName: String, attributes: Attributes) {
					if (++depth == 1 && qName != "ComicInfo") throw SAXException("Not ComicInfo")
					if (depth == 2) text.clear()
					if (depth > 32) throw SAXException("Nested too deeply")
				}
				override fun characters(ch: CharArray, start: Int, length: Int) {
					if (depth == 2) text.append(ch, start, length)
				}
				override fun endElement(uri: String?, localName: String?, qName: String) {
					if (depth-- == 2 && text.isNotBlank()) values[qName] = text.toString().trim()
				}
			}
			return try {
				SAXParserFactory.newInstance().newSAXParser().parse(InputSource(StringReader(xml.removePrefix("\uFEFF"))), handler)
				ComicInfo(values)
			} catch (_: SAXException) {
				null
			} catch (_: IOException) {
				null
			}
		}
	}
}
