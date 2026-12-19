package com.appforge

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.appforge.spec.SpecJson
import com.appforge.ui.preview.SpecPreview
import com.appforge.ui.theme.AppForgeTheme
import org.junit.Rule
import org.junit.Test

/**
 * Compose UI tests for the spec preview. These compile in CI
 * (assembleDebugAndroidTest); running them needs a device/emulator,
 * which was not available in stage 7 — see docs/07-testing.md.
 */
class SpecPreviewTest {

    @get:Rule
    val composeRule = createComposeRule()

    private fun notesSpec() = SpecJson.parse(NOTES_SPEC_JSON)

    @Test
    fun previewShowsAppNameAndStartScreen() {
        composeRule.setContent {
            AppForgeTheme { SpecPreview(notesSpec()) }
        }
        composeRule.onNodeWithText("مفكرتي").assertIsDisplayed()
        composeRule.onNodeWithText("ملاحظاتي").assertIsDisplayed()
    }

    @Test
    fun previewNavigatesToEditorScreen() {
        composeRule.setContent {
            AppForgeTheme { SpecPreview(notesSpec()) }
        }
        composeRule.onNodeWithText("تحرير").performClick()
        composeRule.onNodeWithText("حفظ").assertIsDisplayed()
    }

    @Test
    fun previewTogglesDirectionAndTheme() {
        composeRule.setContent {
            AppForgeTheme { SpecPreview(notesSpec()) }
        }
        composeRule.onNodeWithText("RTL").performClick()
        composeRule.onNodeWithText("LTR").assertIsDisplayed()
        composeRule.onNodeWithText("فاتح").performClick()
        composeRule.onNodeWithText("داكن").assertIsDisplayed()
    }
}

private const val NOTES_SPEC_JSON = """
{"specVersion":1,"app":{"name":"مفكرتي","packageId":"com.appforge.generated.notes",
"versionName":"1.0","versionCode":1,"locale":"ar","direction":"rtl",
"theme":{"primaryColor":"#9A3412","secondaryColor":"#0F766E","darkMode":"system"}},
"permissions":[],"data":{"entities":[{"id":"note","name":"Note","fields":[
{"id":"id","name":"id","type":"integer","primaryKey":true,"required":true,"searchable":false},
{"id":"title","name":"title","type":"string","primaryKey":false,"required":true,"searchable":true}]}]},
"screens":[{"id":"notesList","title":"ملاحظاتي","type":"list","entity":"note","components":[
{"id":"notes","type":"list","label":"قائمة الملاحظات","action":{"type":"navigate","target":"noteEditor"}},
{"id":"add","type":"fab","label":"ملاحظة جديدة","action":{"type":"create","target":"noteEditor"}}]},
{"id":"noteEditor","title":"تحرير","type":"form","entity":"note","components":[
{"id":"titleField","type":"textField","label":"العنوان","field":"title"},
{"id":"save","type":"button","label":"حفظ","action":{"type":"save"}}]}],
"navigation":{"startScreen":"notesList","routes":[
{"from":"notesList","to":"noteEditor","trigger":"open"}]}}
"""
