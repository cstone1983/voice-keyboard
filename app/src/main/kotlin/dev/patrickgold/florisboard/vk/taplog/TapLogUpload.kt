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

import java.net.URLEncoder

/**
 * Where a tap log batch is sent, relative to the server's base URL (`<base_url>vk/taplog`), like every
 * other learning endpoint (`vk/personal`, `vk/audio`...). The server's gateway forwards only `vk/...` to
 * the learning service; 6.4.0.59 sent `taplog` without it and got "not found".
 */
internal object TapLogUpload {
    const val PATH = "vk/taplog"

    fun path(batchName: String): String = "$PATH?name=" + URLEncoder.encode(batchName, "UTF-8")
}
