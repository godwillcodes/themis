package codes.godwill.themis.core

import java.io.File
import java.util.Properties
import javax.xml.parsers.DocumentBuilderFactory

/**
 * Loads the owner's real SMS export for tests that run only on the owner's machine.
 *
 * Rules for everything that touches this:
 *  - report counts, template names and short keys, never message text or parsed values;
 *  - run checks through [check], which strips the detail from any failure.
 */
object PrivateCorpus {

    class Settings(private val values: Properties, val root: File) {
        fun text(name: String): String? = values.getProperty(name)?.takeIf { it.isNotBlank() }
        fun number(name: String): Int? = text(name)?.toIntOrNull()
        val keySecret: ByteArray get() = requireNotNull(text("key.secret")) { "key.secret is missing" }.toByteArray()
    }

    /** Null on any machine that does not hold the private settings file, such as GitHub. */
    fun settings(): Settings? {
        var folder: File? = File("").absoluteFile
        while (folder != null) {
            val candidate = File(folder, "private-settings.properties")
            if (candidate.isFile) {
                val values = Properties().apply { candidate.inputStream().use { load(it) } }
                return Settings(values, folder)
            }
            folder = folder.parentFile
        }
        return null
    }

    fun load(settings: Settings): List<RawMessage> {
        val path = requireNotNull(settings.text("corpus.path")) { "corpus.path is missing" }
        val factory = DocumentBuilderFactory.newInstance().apply {
            setFeature("http://apache.org/xml/features/disallow-doctype-decl", true)
            isExpandEntityReferences = false
        }
        val builder = factory.newDocumentBuilder().apply {
            // The default handler prints the offending text to the console. Stay silent instead.
            setErrorHandler(object : org.xml.sax.ErrorHandler {
                override fun warning(exception: org.xml.sax.SAXParseException) = Unit
                override fun error(exception: org.xml.sax.SAXParseException) = throw exception
                override fun fatalError(exception: org.xml.sax.SAXParseException) = throw exception
            })
        }
        val document = builder.parse(File(settings.root, path))
        val nodes = document.getElementsByTagName("sms")
        return (0 until nodes.length).map { index ->
            val attributes = nodes.item(index).attributes
            fun value(name: String) = attributes.getNamedItem(name)?.nodeValue
            RawMessage(
                sender = value("address").orEmpty(),
                receivedAtMs = value("date")?.toLongOrNull() ?: 0L,
                sentAtMs = value("date_sent")?.toLongOrNull()?.takeIf { it > 0 },
                direction = if (value("type") == "1") Direction.INBOUND else Direction.OUTBOUND,
                body = value("body").orEmpty(),
            )
        }
    }

    /**
     * Runs one check against real data. If it fails for any reason, the original
     * error is discarded and replaced by one that names the check and the type of
     * error only, because the original may quote a message.
     */
    fun check(name: String, block: () -> Unit) {
        try {
            block()
        } catch (error: Throwable) {
            val kind = if (error is AssertionError) "did not hold" else "threw ${error::class.simpleName}"
            throw CorpusCheckFailed("Private corpus check \"$name\" $kind.")
        }
    }

    /** Has no cause and no stack detail from the original failure. */
    class CorpusCheckFailed(message: String) : AssertionError(message)
}
