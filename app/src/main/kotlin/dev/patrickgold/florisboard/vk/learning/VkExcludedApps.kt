/*
 * Copyright (C) 2026 Voice Keyboard contributors
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 */

package dev.patrickgold.florisboard.vk.learning

import dev.patrickgold.florisboard.FlorisImeService
import dev.patrickgold.florisboard.app.FlorisPreferenceStore

/**
 * Voice Keyboard: the apps the person excluded from learning (Settings > Voice Keyboard > Learning,
 * one package name per line). Dictation learning has always checked it; typing learning (word counts,
 * word pairs, touch habits, fixes) and the tap log check it too.
 */
object VkExcludedApps {
    private val prefs by FlorisPreferenceStore

    @Volatile private var cachedText: String? = null
    @Volatile private var cached: Set<String> = emptySet()

    fun parse(text: String): Set<String> =
        text.lines().map { it.trim() }.filter { it.isNotEmpty() }.toSet()

    /** The list as it is now. Read on the typing path, so the parsed set is kept until the text changes. */
    fun current(): Set<String> {
        val text = runCatching { prefs.dictate.vkLearningExcludedApps.get() }.getOrDefault("")
        if (text != cachedText) {
            cached = parse(text)
            cachedText = text
        }
        return cached
    }

    fun isExcluded(packageName: String?): Boolean {
        val app = packageName.orEmpty()
        return app.isNotEmpty() && app in current()
    }

    /** Whether the field the keyboard is on belongs to an excluded app. */
    fun currentFieldExcluded(): Boolean = isExcluded(FlorisImeService.currentEditorInfo()?.packageName)
}
