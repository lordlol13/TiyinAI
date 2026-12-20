package uz.tingeai.argon

import org.json.JSONObject
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import uz.tingeai.argon.llm.CloudPrivacyMasker
import java.io.File

class CloudPrivacyMaskerTest {
    private val rawPanRegex = Regex("""\b\d{4}[\s\-]?\d{4}[\s\-]?\d{4}[\s\-]?\d{4}\b""")
    private val uzPhoneRegex = Regex("""(?:\+?998[\s\-()]*(?:\d[\s\-()]*){8}\d|\b998\d{9}\b)""")

    private fun locateFixturesDir(): File {
        val candidates = listOf(
            File("fixtures"),
            File("../fixtures"),
            File("../../fixtures"),
        )
        return candidates.firstOrNull { it.isDirectory }
            ?: error("Could not locate fixtures directory from ${File(".").absolutePath}")
    }

    @Test
    fun masksPansPhonesAccountsAndBalancesAcrossFixtures() {
        val fixturesDir = locateFixturesDir()
        val jsonlFiles = fixturesDir.listFiles { _, name -> name.endsWith(".jsonl") }?.toList().orEmpty()
        assertTrue("Expected at least one .jsonl fixture", jsonlFiles.isNotEmpty())

        var checked = 0
        for (file in jsonlFiles) {
            file.forEachLine { line ->
                val trimmed = line.trim()
                if (trimmed.isEmpty()) return@forEachLine
                val text = JSONObject(trimmed).optString("text", "")
                if (text.isEmpty()) return@forEachLine
                checked++
                val masked = CloudPrivacyMasker.maskForCloud(text)
                assertFalse("Raw 16-digit PAN survived in $masked", rawPanRegex.containsMatchIn(masked))
                assertFalse("Raw +998 phone survived in $masked", uzPhoneRegex.containsMatchIn(masked))
                assertFalse("Account number л/с 44551 survived in $masked", masked.contains("44551"))
            }
        }
        assertTrue("Expected fixture rows to be checked", checked > 0)
    }

    @Test
    fun masksExplicitPansPhonesCardsAndBalancesWhileKeepingIntent() {
        val input = "Переведи 50 000 сум с карты 8600 1234 5678 9012 на +998 90 123 45 67, баланс 1 200 000 сум, л/с 998877"
        val masked = CloudPrivacyMasker.maskForCloud(input)
        assertFalse(masked.contains("8600"))
        assertFalse(masked.contains("9012"))
        assertFalse(masked.contains("998"))
        assertFalse(masked.contains("998877"))
        assertFalse(masked.contains("1 200 000"))
        assertTrue(masked.contains("50 000 сум"))
        assertTrue(masked.contains("Переведи"))
    }
}
