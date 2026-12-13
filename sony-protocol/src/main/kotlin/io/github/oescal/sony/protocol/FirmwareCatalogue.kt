package io.github.oescal.sony.protocol

import java.io.StringReader
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import javax.xml.parsers.DocumentBuilderFactory
import org.w3c.dom.Element
import org.xml.sax.InputSource

data class FirmwareRelease(val model: String, val version: String, val date: LocalDate) {
    fun newerThan(installed: String): Boolean {
        if (!FirmwareCatalogue.validVersion(installed)) return false
        val current = installed.split('.').map(String::toInt)
        version.split('.').map(String::toInt).forEachIndexed { index, value ->
            if (value != current[index]) return value > current[index]
        }
        return false
    }
}

/** Shared by the scheduled catalogue publisher and the phone's direct Sony fallback. */
object FirmwareCatalogue {
    const val SOURCE = "https://www.sony.jp/headphone/update/xml/update.xml"
    const val MAX_BYTES = 1_048_576
    val models = listOf("WH-1000XM6", "WH-1000XM5", "WH-1000XM4", "WH-1000XM3",
        "WF-1000XM6", "WF-1000XM5", "WF-1000XM4", "WH-CH720N", "WH-ULT900N", "WF-LS900N")
    private val versionPattern = Regex("""(?:0|[1-9][0-9]{0,3})(?:\.(?:0|[1-9][0-9]{0,3})){2}""")
    fun validVersion(version: String) = versionPattern.matches(version)
    fun model(name: String): String? = when (val key = name.trim().uppercase()) {
        "ULT WEAR", "ULT WEAR (WH-ULT900N)" -> "WH-ULT900N"
        "LINKBUDS S", "LINKBUDS S (WF-LS900N)" -> "WF-LS900N"
        else -> key.takeIf { it in models }
    }

    private fun Element.field(tag: String) = getElementsByTagName(tag).item(0)?.textContent?.trim().orEmpty()

    fun fromSony(xml: String, today: LocalDate): Map<String, FirmwareRelease> {
        // Decode as UTF-8 before parsing and never let the XML parser resolve a DTD.
        require(xml.length <= MAX_BYTES && "<!DOCTYPE" !in xml && '\u0000' !in xml)
        val parser = DocumentBuilderFactory.newInstance().newDocumentBuilder()
        parser.setEntityResolver { _, _ -> error("External entities are disabled") }
        val root = parser.parse(InputSource(StringReader(xml))).documentElement
        require(root.tagName == "root")
        val entries = root.getElementsByTagName("content")
        val formatter = DateTimeFormatter.ofPattern("uuuu年M月d日").withResolverStyle(java.time.format.ResolverStyle.STRICT)
        val latest = mutableMapOf<String, FirmwareRelease>()
        for (i in 0 until entries.length) {
            val entry = entries.item(i) as Element
            val products = entry.field("productType").split('/').mapNotNull(::model)
            if (products.isEmpty()) continue
            val network = entry.getElementsByTagName("networkDL").item(0) as? Element ?: continue
            val term = network.field("term")
            if (!term.endsWith("開始") || "停止" in term || "中止" in term) continue
            val version = network.field("softwareVersion")
            if (!validVersion(version)) continue
            val date = LocalDate.parse(entry.field("startUpdate").substringBefore("（"), formatter)
            if (date > today) continue
            for (product in products) {
                val previous = latest[product]
                if (previous == null || date > previous.date)
                    latest[product] = FirmwareRelease(product, version, date)
            }
        }
        require(latest.keys.containsAll(models)) { "Incomplete Sony firmware catalogue" }
        return latest
    }

    // Only canonical model names, versions and dates travel through GitHub. No remote links or markup.
    fun encode(releases: Map<String, FirmwareRelease>, today: LocalDate) = buildString {
        appendLine("v1 $today")
        for (model in models) with(releases.getValue(model)) { appendLine("$model $version $date") }
    }

    fun decode(text: String, today: LocalDate): Map<String, FirmwareRelease> {
        require(text.length <= 2048)
        val rows = text.trimEnd().lines()
        require(rows.size == models.size + 1 && rows.first().startsWith("v1 "))
        val published = LocalDate.parse(rows.first().substring(3))
        require(published in today.minusWeeks(1)..today.plusDays(1))
        return models.associateWith { model ->
            val fields = rows[models.indexOf(model) + 1].split(' ')
            require(fields.size == 3 && fields[0] == model && validVersion(fields[1]))
            val date = LocalDate.parse(fields[2])
            require(date <= published)
            FirmwareRelease(model, fields[1], date)
        }
    }
}
