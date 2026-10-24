package io.trugraph.formscript

import io.trugraph.formscript.ast.Document
import io.trugraph.formscript.lexer.Lexer
import io.trugraph.formscript.parser.Parser

/** The entry point of the runtime: source text in, a document out. */
object FormScript {

    fun parse(source: String): Document = Parser(Lexer(source).tokenize()).parseDocument()

    fun tokens(source: String) = Lexer(source).tokenize()
}
