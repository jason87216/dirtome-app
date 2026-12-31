package org.dirtome.app

import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class PromptLocaleTest {
    @Test
    fun translatedPromptsRetainMaskingAndBatchIds() {
        val app = RuntimeEnvironment.getApplication()
        val prompts =
            listOf("zh-TW", "zh-CN", "en").map { tag ->
                val config = android.content.res.Configuration(app.resources.configuration)
                config.setLocale(java.util.Locale.forLanguageTag(tag))
                val context = app.createConfigurationContext(config)
                val name = "/storage/private/0912-345-678.txt"
                val question = itemQuestion(context, name)
                val batch = exportQuestions(context, listOf(name), listOf("abc-1"))
                for (prompt in listOf(question, batch)) {
                    assertFalse(prompt.contains("private"))
                    assertFalse(prompt.contains("0912"))
                    assertTrue(prompt.contains(".txt"))
                }
                assertTrue(batch.contains("abc-1"))
                question
            }
        assertEquals(3, prompts.toSet().size)
    }
}
