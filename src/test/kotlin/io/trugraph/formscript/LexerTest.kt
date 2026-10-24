package io.trugraph.formscript

import io.trugraph.formscript.lexer.Literal
import io.trugraph.formscript.lexer.TokenType
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Test
import java.math.BigDecimal
import java.math.BigInteger

class LexerTest {

    private fun lex(source: String) = FormScript.tokens(source).dropLast(1)

    private fun codeOf(source: String): String {
        val error = assertThrows(FormScriptException::class.java) { FormScript.tokens(source) }
        return error.code
    }

    private fun quoted(inner: String) = "\"" + inner + "\""

    @Test
    fun `a short duration takes the longest unit`() {
        assertEquals("6mo", (lex("6mo")[0].literal as Literal.Span).text)
        assertEquals("6m", (lex("6m")[0].literal as Literal.Span).text)
        assertEquals("30d", (lex("30d")[0].literal as Literal.Span).text)
    }

    @Test
    fun `an ISO duration is one literal`() {
        assertEquals("PT30M", (lex("PT30M")[0].literal as Literal.Span).text)
        assertEquals("P1Y2M3D", (lex("P1Y2M3D")[0].literal as Literal.Span).text)
        assertEquals("PT2H30M", (lex("PT2H30M")[0].literal as Literal.Span).text)
    }

    @Test
    fun `a name that begins with P is still a name`() {
        assertEquals(TokenType.IDENTIFIER, lex("Page")[0].type)
        assertEquals("Page", lex("Page")[0].text)
        assertEquals(TokenType.IDENTIFIER, lex("PT")[0].type)
    }

    @Test
    fun `a date and a datetime are literals`() {
        assertEquals(TokenType.DATE, lex("2026-10-10")[0].type)
        assertEquals(TokenType.DATETIME, lex("2026-10-10T14:30:00Z")[0].type)
        assertEquals("2026-10-10", (lex("2026-10-10")[0].literal as Literal.Moment).text)
    }

    @Test
    fun `the minus sign is its own token`() {
        val tokens = lex("a-1")
        assertEquals("a", tokens[0].text)
        assertEquals(TokenType.MINUS, tokens[1].type)
        assertEquals("1", tokens[2].text)
    }

    @Test
    fun `a number may carry digit separators`() {
        assertEquals(BigInteger("1000000"), (lex("1_000_000")[0].literal as Literal.Whole).value)
        assertEquals(BigDecimal("1.5e-9"), (lex("1.5e-9")[0].literal as Literal.Fraction).value)
    }

    @Test
    fun `a size bound carries its unit`() {
        val literal = lex("5MB")[0].literal as Literal.Size
        assertEquals(BigDecimal("5"), literal.value)
        assertEquals("MB", literal.unit)
    }

    @Test
    fun `a string understands every escape of the specification`() {
        val source = quoted("quote \\\" backslash \\\\ slash \\/ newline \\n tab \\t")
        assertEquals("quote \" backslash \\ slash / newline \n tab \t", (lex(source)[0].literal as Literal.Text).value)
        assertEquals("\uD83D\uDE00", (lex(quoted("\\u{1F600}"))[0].literal as Literal.Text).value)
    }

    @Test
    fun `the lexer rejects what the specification rejects`() {
        assertEquals("E-LEX-01", codeOf("\"unterminated"))
        assertEquals("E-LEX-02", codeOf(quoted("bad \\q escape")))
        assertEquals("E-LEX-03", codeOf("1 && 2"))
        assertEquals("E-LEX-03", codeOf("1 || 2"))
        assertEquals("E-SYN-06", codeOf("__reserved"))
    }

    @Test
    fun `comments are trivia`() {
        val tokens = lex("# one\n// two\n/* three */ form")
        assertEquals(1, tokens.size)
        assertEquals("form", tokens[0].text)
    }
}
