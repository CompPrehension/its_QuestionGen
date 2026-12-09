package its.questions.gen.formulations

import its.model.definition.loqi.OperatorLoqiBuilder
import its.questions.gen.visitors.ValueToAnswerString.toLocalizedString
import its.reasoner.LearningSituation
import its.reasoner.operators.DomainInterpreterReasoner
import its.reasoner.operators.OperatorReasoner.Companion.evalAs

/** Разбор и подстановка выражений `${expr}` / `$var` с необязательным модификатором `[case='...']`. */
internal object OperatorTemplateParser {

    fun interpret(
        template: String,
        learningSituation: LearningSituation,
        localizationCode: String,
        contextVars: Map<String, Any>,
    ): String {
        if ('$' !in template) {
            return template
        }
        val reasoner = DomainInterpreterReasoner(learningSituation, contextVars)
        val out = StringBuilder(template.length)
        var i = 0
        val len = template.length
        while (i < len) {
            val ch = template[i]
            if (ch == '\\' && i + 1 < len && template[i + 1] == '$') {
                out.append('$')
                i += 2
                continue
            }
            if (ch == '$' && i + 1 < len) {
                val next = template[i + 1]
                val exprEnd: Int
                val exprText: String
                if (next == '{') {
                    val closeIdx = findClosingBrace(template, i + 2)
                    require(closeIdx >= 0) { "Unclosed template interpolation in '$template'" }
                    exprText = template.substring(i + 2, closeIdx)
                    exprEnd = closeIdx + 1
                } else if (next == '_' || next.isLetter()) {
                    var end = i + 2
                    while (end < len && isSimpleIdentPart(template[end])) {
                        end++
                    }
                    exprText = template.substring(i + 1, end)
                    exprEnd = end
                } else {
                    out.append(ch)
                    i++
                    continue
                }

                val modifier = parseModifier(template, exprEnd)
                val case = modifier?.first
                i = modifier?.second ?: exprEnd

                val value = OperatorLoqiBuilder.buildExp(exprText).evalAs<Any>(reasoner)
                out.append(value.toLocalizedString(learningSituation, localizationCode, case))
                continue
            }
            out.append(ch)
            i++
        }
        return out.toString()
    }

    private fun isSimpleIdentPart(ch: Char): Boolean = ch == '_' || ch == '$' || ch.isLetterOrDigit()

    private fun findClosingBrace(text: String, start: Int): Int {
        var depth = 1
        var i = start
        val len = text.length
        while (i < len) {
            val ch = text[i]
            when {
                // Комментарии, экранированные идентификаторы и строки LOQI могут содержать кавычки и скобки.
                ch == '/' && i + 1 < len && text[i + 1] == '/' -> {
                    i += 2
                    while (i < len && text[i] != '\n' && text[i] != '\r') {
                        i++
                    }
                }
                ch == '/' && i + 1 < len && text[i + 1] == '*' -> {
                    val end = text.indexOf("*/", i + 2)
                    if (end < 0) return -1
                    i = end + 2
                }
                ch == '`' -> {
                    val end = text.indexOf('`', i + 1)
                    if (end < 0) return -1
                    i = end + 1
                }
                ch == '\'' || ch == '"' -> {
                    i = skipStringLiteral(text, i, ch)
                    if (i < 0) return -1
                }
                ch == '\\' && i + 1 < len -> i += 2
                ch == '{' -> {
                    depth++
                    i++
                }
                ch == '}' -> {
                    depth--
                    if (depth == 0) return i
                    i++
                }
                else -> i++
            }
        }
        return -1
    }

    private fun skipStringLiteral(text: String, start: Int, quote: Char): Int {
        val len = text.length
        val triple = start + 2 < len && text[start + 1] == quote && text[start + 2] == quote
        var i = if (triple) start + 3 else start + 1
        while (i < len) {
            val ch = text[i]
            if (ch == '\\' && i + 1 < len) {
                i += 2
                continue
            }
            if (triple) {
                if (ch == quote && i + 2 < len && text[i + 1] == quote && text[i + 2] == quote) {
                    return i + 3
                }
            } else if (ch == quote) {
                return i + 1
            }
            i++
        }
        return -1
    }

    private fun parseModifier(template: String, start: Int): Pair<Case, Int>? {
        if (start >= template.length || template[start] != '[') {
            return null
        }
        var i = skipWhitespace(template, start + 1)
        val nameStart = i
        if (i >= template.length || !(template[i].isLetter() || template[i] == '_')) {
            return null
        }
        while (i < template.length && (template[i].isLetterOrDigit() || template[i] == '_')) {
            i++
        }
        val name = template.substring(nameStart, i)
        i = skipWhitespace(template, i)
        if (i >= template.length || template[i] != '=') {
            // Обычный текст в квадратных скобках (например, `${X}[i]`), а не модификатор.
            return null
        }
        require(name == "case") { "Unknown template modifier '$name' in '$template'" }

        i = skipWhitespace(template, i + 1)
        require(i < template.length && (template[i] == '\'' || template[i] == '"')) {
            "Expected quoted string for modifier 'case' in '$template'"
        }
        val quote = template[i++]
        val value = StringBuilder()
        while (i < template.length && template[i] != quote) {
            if (template[i] == '\\' && i + 1 < template.length) {
                value.append(unescapeChar(template[i + 1]))
                i += 2
            } else {
                value.append(template[i++])
            }
        }
        require(i < template.length && template[i] == quote) {
            "Unclosed string literal in modifier 'case' in '$template'"
        }
        i = skipWhitespace(template, i + 1)
        if (i < template.length && template[i] == ',') {
            i = skipWhitespace(template, i + 1)
        }
        require(i < template.length && template[i] == ']') {
            "Malformed modifier syntax in '$template'"
        }
        val rawCase = value.toString()
        val parsedCase = Case.fromString(rawCase)
            ?: throw IllegalArgumentException("Unknown case '$rawCase' in '$template'")
        return parsedCase to (i + 1)
    }

    private fun skipWhitespace(text: String, start: Int): Int {
        var i = start
        while (i < text.length && text[i].isWhitespace()) {
            i++
        }
        return i
    }

    private fun unescapeChar(ch: Char): Char = when (ch) {
        'n' -> '\n'
        'r' -> '\r'
        't' -> '\t'
        'b' -> '\b'
        else -> ch
    }
}
