package com.furina.classtools.data.privacy

import android.app.Application
import android.content.pm.ApplicationInfo
import com.furina.classtools.R
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.xmlpull.v1.XmlPullParser

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28, 34], application = Application::class, instrumentedPackages = ["com.vivo.push.sdk"])
class BackupRulesTest {
    @Test fun backupsAndDeviceTransfersExcludeEveryAppStorageDomain() {
        val app = RuntimeEnvironment.getApplication()
        assertEquals(0, app.applicationInfo.flags and ApplicationInfo.FLAG_ALLOW_BACKUP)
        val domains = setOf(
            "root", "file", "database", "sharedpref", "external",
            "device_root", "device_file", "device_database", "device_sharedpref",
        )
        for ((resource, expectedSections) in listOf(
            R.xml.backup_rules to setOf("full-backup-content"),
            R.xml.data_extraction_rules to setOf("cloud-backup", "device-transfer"),
        )) {
            val sections = mutableMapOf<String, MutableSet<String>>()
            var section = ""
            app.resources.getXml(resource).use { xml ->
                while (xml.next() != XmlPullParser.END_DOCUMENT) {
                    if (xml.eventType != XmlPullParser.START_TAG) continue
                    when (val tag = xml.name) {
                        "data-extraction-rules" -> Unit
                        in expectedSections -> {
                            section = tag
                            assertTrue(sections.put(section, mutableSetOf()) == null)
                        }
                        "exclude" -> {
                            assertEquals(".", xml.getAttributeValue(null, "path"))
                            assertTrue(sections.getValue(section).add(xml.getAttributeValue(null, "domain")))
                        }
                        else -> fail("Unexpected backup rule: $tag")
                    }
                }
            }
            assertEquals(expectedSections.associateWith { domains }, sections)
        }
    }
}
