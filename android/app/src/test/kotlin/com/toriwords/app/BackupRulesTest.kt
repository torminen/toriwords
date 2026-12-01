package com.toriwords.app

import org.junit.Assert.assertEquals
import org.junit.Test
import org.w3c.dom.Element
import java.io.File
import javax.xml.parsers.DocumentBuilderFactory

/** `data_extraction_rules.xml` matches data-model.md §10 (testing.md "Backup rules"). */
class BackupRulesTest {
    private val rules = DocumentBuilderFactory.newInstance().newDocumentBuilder()
        .parse(File("src/main/res/xml/data_extraction_rules.xml")).documentElement

    private fun paths(section: String, kind: String): Set<String> {
        val s = rules.getElementsByTagName(section).item(0) as Element
        val nodes = s.getElementsByTagName(kind)
        return (0 until nodes.length).map { (nodes.item(it) as Element).let { e -> "${e.getAttribute("domain")}:${e.getAttribute("path")}" } }.toSet()
    }

    private val included = setOf("database:user.sqlite", "database:user.sqlite-wal", "file:datastore/device_settings.preferences_pb")

    /** An include-list: the sticky fields, no_backup/ (device-marker) and the cache are never backed up or transferred. */
    @Test fun bothSectionsIncludeOnlyTheDatabaseAndDeviceSettings() {
        for (section in listOf("cloud-backup", "device-transfer")) {
            assertEquals(included, paths(section, "include"))
            assertEquals(emptySet<String>(), paths(section, "exclude"))
        }
    }

    @Test fun manifestWiresTheRules() {
        val app = DocumentBuilderFactory.newInstance().apply { isNamespaceAware = true }.newDocumentBuilder()
            .parse(File("src/main/AndroidManifest.xml")).getElementsByTagName("application").item(0) as Element
        assertEquals("@xml/data_extraction_rules", app.getAttributeNS("http://schemas.android.com/apk/res/android", "dataExtractionRules"))
    }
}
