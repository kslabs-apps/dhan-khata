package com.ks.expense.desktop

import com.ks.utility.lang.Catalog
import com.ks.utility.lang.Translator
import java.util.Locale

/** English and Hindi text from the shared catalogue, then the app's own files. */
object Texts {
    private fun catalog(path: String): Catalog =
        Catalog.parse(checkNotNull(Texts::class.java.getResource("/$path")) { "Missing $path" }.readText())

    private val layers by lazy {
        listOf("common", "app").map { layer -> listOf("en", "hi").associateWith { catalog("lang/$layer/$it.json") } }
    }

    fun translator(language: String): Translator =
        Translator(language.ifEmpty { Locale.getDefault().language }, layers)
}
