/*
 * Copyright (C) 2026 Voice Keyboard contributors
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 */

package dev.patrickgold.florisboard.vk.taplog

import android.text.InputType
import android.view.inputmethod.EditorInfo

/**
 * Voice Keyboard: whether the tap log may record in a field. Asked when a field opens and again before
 * every line, so a field that turns private halfway stops the log at once.
 *
 * Nothing at all is written in a field it refuses, not even taps: where the finger lands on a number
 * pad gives a PIN away as well as the digits do.
 */
object TapLogPrivacy {

    enum class Skip {
        /** Recording is allowed here. */
        NONE,
        PASSWORD,
        /** Number, phone and date fields: PINs, card codes. */
        NUMBER,
        /** The app asked for no learning, or incognito is on. */
        INCOGNITO,
        EXCLUDED_APP,
        /** No app name: nothing to check the excluded list against. */
        NO_APP,
        /** A terminal or other raw editor that takes key events, not text. */
        RAW_EDITOR,
        /** One of the keyboard's own fields (emoji search, translate bar). */
        INTERNAL_FIELD,
    }

    private val PASSWORD_TEXT = setOf(
        InputType.TYPE_TEXT_VARIATION_PASSWORD,
        InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD,
        InputType.TYPE_TEXT_VARIATION_WEB_PASSWORD,
    )

    fun reason(
        inputType: Int,
        imeOptions: Int,
        packageName: String?,
        excludedApps: Set<String>,
        incognitoNow: Boolean,
        internalField: Boolean,
    ): Skip {
        if (internalField) return Skip.INTERNAL_FIELD
        val cls = inputType and InputType.TYPE_MASK_CLASS
        val variation = inputType and InputType.TYPE_MASK_VARIATION
        when (cls) {
            InputType.TYPE_NULL -> return Skip.RAW_EDITOR
            InputType.TYPE_CLASS_NUMBER, InputType.TYPE_CLASS_PHONE, InputType.TYPE_CLASS_DATETIME ->
                return if (cls == InputType.TYPE_CLASS_NUMBER && variation == InputType.TYPE_NUMBER_VARIATION_PASSWORD) {
                    Skip.PASSWORD
                } else {
                    Skip.NUMBER
                }
            InputType.TYPE_CLASS_TEXT -> if (variation in PASSWORD_TEXT) return Skip.PASSWORD
        }
        if (imeOptions and EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING != 0) return Skip.INCOGNITO
        if (incognitoNow) return Skip.INCOGNITO
        val app = packageName.orEmpty()
        if (app.isEmpty()) return Skip.NO_APP
        if (app in excludedApps) return Skip.EXCLUDED_APP
        return Skip.NONE
    }
}
