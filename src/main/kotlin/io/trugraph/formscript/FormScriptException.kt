package io.trugraph.formscript

/** A diagnostic from the lexer or the parser, carrying the code §2.2 defines. */
class FormScriptException(
    val code: String,
    val detail: String,
    val line: Int,
    val column: Int,
) : RuntimeException("$code at line $line, column $column: $detail")
