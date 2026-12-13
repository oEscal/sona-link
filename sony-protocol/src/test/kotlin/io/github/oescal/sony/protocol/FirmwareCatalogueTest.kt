package io.github.oescal.sony.protocol

import java.time.LocalDate
import kotlin.test.*

class FirmwareCatalogueTest {
    private val today = LocalDate.of(2026, 12, 13)
    private fun entry(model: String, version: String = "3.1.5", date: String = "2026年6月30日", term: String = "から開始") =
        """<info><content><productType>$model</productType><startUpdate>$date</startUpdate>
            <networkDL><term>$term</term><softwareVersion><![CDATA[$version]]></softwareVersion></networkDL>
            </content></info>"""
    private val fixture = FirmwareCatalogue.models.joinToString("") {
        entry(when (it) {
            "WH-1000XM3" -> "WH-1000XM3/WH-1000XM2/WI-1000X"
            "WF-LS900N" -> "LinkBuds S (WF-LS900N)"
            "WH-ULT900N" -> "ULT WEAR (WH-ULT900N)"
            else -> it
        })
    }
    private fun parse(entries: String) = FirmwareCatalogue.fromSony("<root><update>$entries</update></root>", today)

    @Test fun datesAliasesAndSuspendedOrUnrelatedRows() {
        val entries = parse(entry("WH-1000XM6", "3.0.0", "2023年3月2日（木）") + fixture +
            entry("WH-1000XM6", "4.0.0", "2026年7月1日", "公開停止") +
            entry("WH-1000XM6", "5.0.0", "2027年1月1日") +
            entry("WH-1000XM6 Pro", "9.0.0", "2026年8月1日") +
            entry("WF-1000XM6", "4.0.0", "2026年10月15日"))
        assertEquals(10, entries.size)
        assertEquals("3.1.5", entries.getValue("WH-1000XM6").version)
        assertEquals("4.0.0", entries.getValue("WF-1000XM6").version)
        assertEquals("WF-LS900N", FirmwareCatalogue.model("LinkBuds S"))
        assertNull(FirmwareCatalogue.model("my WH-1000XM6 clone"))
        assertEquals(entries, FirmwareCatalogue.decode(FirmwareCatalogue.encode(entries, today), today))
    }

    @Test fun dateIntegrityAndMaliciousOrIncompleteContent() {
        val index = FirmwareCatalogue.encode(parse(fixture), today)
        assertEquals("3.1.5", FirmwareCatalogue.decode(index, today.plusDays(7)).getValue("WH-1000XM6").version)
        assertFails { FirmwareCatalogue.decode(index, today.plusDays(8)) }
        assertFails { FirmwareCatalogue.decode(index.replace("3.1.5", "https://example.org"), today) }
        assertFails { FirmwareCatalogue.decode(index.replace("WH-1000XM6", "WF-1000XM6"), today) }
        assertFails { parse(entry("WH-1000XM6")) }
        assertFails { FirmwareCatalogue.fromSony("<!DOCTYPE root><root>$fixture</root>", today) }
        assertFails { parse(fixture.replace("3.1.5", "1.2.3-beta")) }
    }

    @Test fun numericComparisonRequiresConfirmedVersion() {
        val r = FirmwareRelease("WH-1000XM6", "3.10.1", today)
        assertTrue(r.newerThan("3.9.9"))
        assertTrue(r.newerThan("2.30.5"))
        for (installed in listOf("3.10.1","3.10.2","4.1.2","","3.1","unknown","-1.0.0","99999999999.0.0"))
            assertFalse(r.newerThan(installed))
    }
}
