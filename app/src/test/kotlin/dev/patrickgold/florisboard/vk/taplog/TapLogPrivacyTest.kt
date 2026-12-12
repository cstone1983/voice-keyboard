package dev.patrickgold.florisboard.vk.taplog

import android.text.InputType
import android.view.inputmethod.EditorInfo
import dev.patrickgold.florisboard.vk.taplog.TapLogPrivacy.Skip
import kotlin.test.Test
import kotlin.test.assertEquals

class TapLogPrivacyTest {
    private val text = InputType.TYPE_CLASS_TEXT
    private val app = "com.example.chat"

    private fun reason(
        inputType: Int = text,
        imeOptions: Int = 0,
        pkg: String? = app,
        excluded: Set<String> = emptySet(),
        incognito: Boolean = false,
        internal: Boolean = false,
    ) = TapLogPrivacy.reason(inputType, imeOptions, pkg, excluded, incognito, internal)

    @Test
    fun `plain text in an app records`() {
        assertEquals(Skip.NONE, reason())
        assertEquals(Skip.NONE, reason(inputType = text or InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS))
    }

    @Test
    fun `passwords never record`() {
        for (v in listOf(
            InputType.TYPE_TEXT_VARIATION_PASSWORD,
            InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD,
            InputType.TYPE_TEXT_VARIATION_WEB_PASSWORD,
        )) {
            assertEquals(Skip.PASSWORD, reason(inputType = text or v))
        }
        assertEquals(
            Skip.PASSWORD,
            reason(inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_VARIATION_PASSWORD),
        )
    }

    @Test
    fun `numbers, phones and dates never record`() {
        assertEquals(Skip.NUMBER, reason(inputType = InputType.TYPE_CLASS_NUMBER))
        assertEquals(Skip.NUMBER, reason(inputType = InputType.TYPE_CLASS_PHONE))
        assertEquals(Skip.NUMBER, reason(inputType = InputType.TYPE_CLASS_DATETIME))
    }

    @Test
    fun `raw editors, incognito and no-learning fields never record`() {
        assertEquals(Skip.RAW_EDITOR, reason(inputType = InputType.TYPE_NULL))
        assertEquals(Skip.INCOGNITO, reason(incognito = true))
        assertEquals(Skip.INCOGNITO, reason(imeOptions = EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING))
    }

    @Test
    fun `excluded apps, unknown apps and the keyboard's own fields never record`() {
        assertEquals(Skip.EXCLUDED_APP, reason(excluded = setOf(app)))
        assertEquals(Skip.NONE, reason(excluded = setOf("com.other")))
        assertEquals(Skip.NO_APP, reason(pkg = null))
        assertEquals(Skip.NO_APP, reason(pkg = ""))
        assertEquals(Skip.INTERNAL_FIELD, reason(internal = true))
    }
}
