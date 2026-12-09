package its.questions.gen.formulations

/** Локализованное название элемента домена и (при наличии) падежные формы его склоняемого префикса. */
data class LocalizedName(
    val nominative: String,
    val caseForms: List<String>? = null,
) {
    init {
        if (caseForms != null) {
            require(caseForms.size == Case.entries.size && caseForms.all { it.isNotEmpty() }) {
                "localizedNameCases for '$nominative' must have ${Case.entries.size} non-empty forms (Nom|Gen|Dat|Acc|Ins|Pre), got: $caseForms"
            }
            require(matchesPrefix(nominative, caseForms[0])) {
                "localizedName '$nominative' must start with nominative case form '${caseForms[0]}' at a word boundary"
            }
        }
    }

    fun inCase(case: Case?): String {
        if (case == null || case == Case.Nom || caseForms == null) {
            return nominative
        }
        val nomPrefix = caseForms[0]
        val matched = nominative.substring(0, nomPrefix.length)
        val inflected = applyCasing(matched, caseForms[case.ordinal])
        return inflected + nominative.substring(nomPrefix.length)
    }

    companion object {
        private const val DELIMITER = '|'

        @JvmStatic
        fun parseCaseForms(raw: String): List<String> {
            val forms = raw.split(DELIMITER).map { it.trim() }
            require(forms.size == Case.entries.size && forms.all { it.isNotEmpty() }) {
                "localizedNameCases must have ${Case.entries.size} non-empty forms separated by '$DELIMITER', got: '$raw'"
            }
            return forms
        }

        @JvmStatic
        fun parse(nominative: String, rawCases: String?): LocalizedName {
            return LocalizedName(nominative, rawCases?.let(::parseCaseForms))
        }

        internal fun matchesPrefix(text: String, prefix: String): Boolean {
            if (text.length < prefix.length || !text.regionMatches(0, prefix, 0, prefix.length, ignoreCase = true)) {
                return false
            }
            if (text.length == prefix.length) {
                return true
            }
            val next = text[prefix.length]
            return !next.isLetterOrDigit() && next != '-'
        }

        private fun applyCasing(matched: String, target: String): String {
            var letterCount = 0
            var allUpper = true
            for (ch in matched) {
                if (ch.isLetter()) {
                    letterCount++
                    if (!ch.isUpperCase()) {
                        allUpper = false
                    }
                }
            }
            return when {
                letterCount > 1 && allUpper -> target.uppercase()
                matched.isNotEmpty() && matched[0].isUpperCase() -> target.replaceFirstChar { it.uppercaseChar() }
                else -> target
            }
        }
    }
}
