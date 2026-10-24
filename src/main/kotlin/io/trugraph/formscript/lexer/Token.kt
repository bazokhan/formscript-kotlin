package io.trugraph.formscript.lexer

import java.math.BigDecimal
import java.math.BigInteger

enum class TokenType {
    IDENTIFIER,
    KEYWORD,

    INT,
    DECIMAL,
    SIZE,
    STRING,
    DURATION,
    DATE,
    DATETIME,

    LBRACE,
    RBRACE,
    LPAREN,
    RPAREN,
    LBRACKET,
    RBRACKET,

    COLON,
    COMMA,
    SEMICOLON,
    EQUALS,
    DOT,
    DOTDOT,
    QUESTION,
    DOLLAR,

    ARROW,
    FAT_ARROW,

    BANG,
    PLUS,
    MINUS,
    STAR,
    SLASH,
    PERCENT,

    EQ,
    NE,
    LT,
    LE,
    GT,
    GE,
    COALESCE,

    EOF,
}

/** The payload of a literal token. */
sealed interface Literal {
    data class Text(val value: String) : Literal

    data class Whole(val value: BigInteger) : Literal

    data class Fraction(val value: BigDecimal) : Literal

    data class Flag(val value: Boolean) : Literal

    data object NullValue : Literal

    data object InapplicableValue : Literal

    /** A duration literal, kept in its source form because its unit decides its meaning. */
    data class Span(val text: String) : Literal

    /** A date or datetime literal, kept in its source form. */
    data class Moment(val text: String, val datetime: Boolean) : Literal

    /** A size literal such as `5MB`. */
    data class Size(val value: BigDecimal, val unit: String) : Literal
}

data class Token(
    val type: TokenType,
    val text: String,
    val line: Int,
    val column: Int,
    val start: Int,
    val end: Int,
    val literal: Literal? = null,
) {
    /** True when the token is the given word, whether it is a hard keyword or an identifier. */
    fun isWord(word: String): Boolean =
        text == word && (type == TokenType.KEYWORD || type == TokenType.IDENTIFIER)

    /** True when the token is a plain identifier and may name a declaration. */
    fun isName(): Boolean = type == TokenType.IDENTIFIER

    override fun toString(): String = if (type == TokenType.EOF) "end of input" else "`$text`"
}
