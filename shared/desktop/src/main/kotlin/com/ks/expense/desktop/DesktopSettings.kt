package com.ks.expense.desktop

import com.ks.utility.theme.ThemeMode
import java.io.StringReader
import java.io.StringWriter
import java.nio.file.Files
import java.nio.file.Path
import java.util.Properties

/** The settings that are not secret: language and theme. A language of "" follows the computer's. */
class DesktopSettings(private val file: Path) {
    private val values = Properties().apply {
        if (Files.exists(file)) runCatching { load(StringReader(Files.readString(file))) }
    }

    var language: String
        get() = values.getProperty("language", "").takeIf { it in LANGUAGES } ?: ""
        set(value) = put("language", value)

    var theme: ThemeMode
        get() = ThemeMode.parse(values.getProperty("theme"))
        set(value) = put("theme", value.storedValue)

    private fun put(key: String, value: String) {
        values.setProperty(key, value)
        writeAtomically(file, StringWriter().also { values.store(it, null) }.toString().toByteArray())
    }

    companion object {
        val LANGUAGES = listOf("", "en", "hi")
    }
}
