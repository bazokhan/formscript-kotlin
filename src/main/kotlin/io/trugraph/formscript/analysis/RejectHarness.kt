package io.trugraph.formscript.analysis

import io.trugraph.formscript.FormScript
import io.trugraph.formscript.FormScriptException

/**
 * The harness for the §18.2 reject rows.
 *
 * A row is a document that must be refused with a stated code. The stages are
 * filtered the way §2.5 says: the errors of the earliest stage that has any, and the
 * stated code must be the first of them.
 */
object RejectHarness {

    /** A row that is already a document is used as written; an expression is wrapped in one. */
    fun asDocument(fragment: String): String {
        val trimmed = fragment.trim()
        if (DOCUMENT_START.containsMatchIn(trimmed)) return trimmed
        return "form a version = \"1.0\" { field x { type = any, value = $trimmed } }"
    }

    /** The code of the first error the document produces, or null when it is accepted. */
    fun firstError(fragment: String): String? {
        val document = try {
            FormScript.parse(asDocument(fragment))
        } catch (error: FormScriptException) {
            return error.code
        }
        val diagnostics = DocumentAnalyzer().analyze(document)
        return diagnostics.firstOrNull { it.severity == "error" }?.code
    }

    private val DOCUMENT_START = Regex("^(form|namespace|include|import)\\b")
}
