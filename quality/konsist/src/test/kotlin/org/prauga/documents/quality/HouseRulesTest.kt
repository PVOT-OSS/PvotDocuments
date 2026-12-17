// SPDX-FileCopyrightText: 2026 Saalim Quadri <danascape@gmail.com>
// SPDX-License-Identifier: GPL-3.0-or-later

package org.prauga.documents.quality

import com.lemonappdev.konsist.api.Konsist
import com.lemonappdev.konsist.api.verify.assertFalse
import com.lemonappdev.konsist.api.verify.assertTrue
import org.junit.Test

/** The code rules that the compiler, Lint and detekt don't check. */
class HouseRulesTest {
    private val scope =
        Konsist.scopeFromProject().slice {
            !it.projectPath.removePrefix("/").startsWith("PvotLib/")
        }

    private val mainFiles = scope.files.filter { "/app/src/main/" in it.path }

    /** Types are imported, never written out as `org.example.Type` in code. */
    @Test
    fun codeNeverSpellsOutAFullyQualifiedName() {
        scope.files.assertFalse { file -> codeLines(file.text).any(QUALIFIED::containsMatchIn) }
    }

    @Test
    fun logsGoThroughTimber() {
        scope.files.assertFalse { file -> file.hasImport { it.name == "android.util.Log" } }
    }

    @Test
    fun viewModelsAreNamedSoAndMadeByHilt() {
        scope
            .classes()
            .filter { cls -> cls.parents().any { it.name == VIEW_MODEL } }
            .assertTrue {
                it.name.endsWith(VIEW_MODEL) && it.hasAnnotationWithName(HILT_VIEW_MODEL)
            }
    }

    /** A ViewModel outlives its screen, so it must not keep a Context, Activity or View. */
    @Test
    fun viewModelsHoldNoContext() {
        scope
            .classes()
            .filter { cls -> cls.parents().any { it.name == VIEW_MODEL } }
            .assertFalse { cls ->
                cls.primaryConstructor?.parameters.orEmpty().any { it.type.name in UI_HANDLES }
            }
    }

    @Test
    fun codeNeverAssertsNotNull() {
        mainFiles.assertFalse { file -> codeLines(file.text).any { "!!" in it } }
    }

    @Test
    fun coroutinesNeverBlockOrEscapeTheirScope() {
        mainFiles.assertFalse { file ->
            codeLines(file.text).any { BLOCKING_OR_GLOBAL.containsMatchIn(it) }
        }
    }

    /** One public type per file, and the file is named after it. */
    @Test
    fun eachPublicTypeHasAFileOfItsOwn() {
        mainFiles.assertTrue { file ->
            val types =
                (file.classes(includeNested = false) +
                        file.interfaces(includeNested = false) +
                        file.objects(includeNested = false))
                    .filterNot { it.hasPrivateModifier }
                    .map { it.name }
            types.size <= 1 && types.all { it == file.name }
        }
    }

    /** Code is grouped by feature, never in app-wide `util` or `ui` buckets. */
    @Test
    fun packagesAreFeaturesNotBuckets() {
        mainFiles.assertFalse { file ->
            val segments =
                file.packagee?.name.orEmpty().removePrefix(BASE_PACKAGE).split('.').filter {
                    it.isNotEmpty()
                }
            segments.any { it in BUCKETS } || segments.firstOrNull() == "ui"
        }
    }

    private companion object {
        const val VIEW_MODEL = "ViewModel"
        const val HILT_VIEW_MODEL = "HiltViewModel"
        const val BASE_PACKAGE = "org.prauga.documents"
        val UI_HANDLES = setOf("Context", "Activity", "ComponentActivity", "View", "Fragment")
        val BUCKETS = setOf("util", "utils", "helper", "helpers", "manager", "managers")
        val BLOCKING_OR_GLOBAL = Regex("""\b(runBlocking|GlobalScope)\b""")

        /** A package path then a capitalised type, as in `org.prauga.documents.Foo`. */
        val QUALIFIED =
            Regex(
                """\b(?:org|com|android|androidx|java|javax|kotlinx|dagger)""" +
                    """(?:\.[a-z][a-z0-9_]*)+\.[A-Z]"""
            )

        /** The lines of [text] that are code, without string literals and comments. */
        fun codeLines(text: String): Sequence<String> =
            text
                .lineSequence()
                .filterNot { it.startsWith("package ") || it.startsWith("import ") }
                .map(::code)

        fun code(line: String): String =
            line.replace(Regex(""""(?:[^"\\]|\\.)*""""), "\"\"").substringBefore("//").let {
                val start = it.trimStart()
                if (start.startsWith("*") || start.startsWith("/*")) "" else it
            }
    }
}
