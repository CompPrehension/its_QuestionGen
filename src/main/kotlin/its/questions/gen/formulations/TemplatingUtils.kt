package its.questions.gen.formulations

import com.github.max_person.templating.InterpretationData
import com.github.max_person.templating.Template
import com.github.max_person.templating.TemplatingModifier
import its.model.definition.DomainDefWithMeta
import its.model.definition.DomainModel
import its.model.definition.DomainRef
import its.model.definition.types.EnumValue
import its.model.definition.types.Obj
import its.model.expressions.Operator
import its.model.nodes.*
import its.questions.gen.QuestioningSituation
import its.questions.gen.formulations.v2.generation.GigaChatAPI
import its.questions.gen.formulations.v2.generation.QuestionGeneratorFabric
import its.questions.gen.visitors.declaredVariableTypes
import its.reasoner.LearningSituation
import padeg.lib.Padeg

object TemplatingUtils {

    @JvmStatic
    fun DomainDefWithMeta<*>.getLocalizedName(localizationCode : String) : String {
        return this.metadata[localizationCode, "localizedName"]
            ?.toString()
            ?: throw IllegalArgumentException("'$this' doesn't have a $localizationCode localized name")
    }

    @JvmStatic
    fun <T : DomainDefWithMeta<T>> DomainRef<T>.getLocalizedName(domainModel : DomainModel, localizationCode : String) : String {
        return this.findInOrUnknown(domainModel).getLocalizedName(localizationCode)
    }

    /** HTML-подобные теги. Содержимое элемента в склонение не отдаётся. */
    private val htmlTagRegex = Regex("""</?[^<>]+>""")

    /**
     * Парадигмы лемм и правки после склонения. Задаётся снаружи (обычно один раз при старте);
     */
    @Volatile
    private var caseParadigms: Map<String, List<String>> = emptyMap()

    /** Ошибочная форма Padeg → лемма из [caseParadigms]. */
    @Volatile
    private var padegMistakes: Map<String, String> = emptyMap()

    @Volatile
    private var spellingFixes: Map<String, String> = emptyMap()

    /**
     * Задать исключения правил склонения вручную в формате: лемма → ровно 6 форм (Nom…Pre).
     * [mistakes] — что ожидается от склонения в формате: ошибочное слово -> его лемма.
     * Полностью заменяет предыдущие парадигмы и mistakes.
     */
    @JvmStatic
    @JvmOverloads
    fun setCaseOverrides(
        paradigms: Map<String, List<String>>,
        mistakes: Map<String, String> = emptyMap(),
    ) {
        require(paradigms.values.all { it.size == Case.entries.size }) {
            "Each paradigm must have ${Case.entries.size} forms (Nom…Pre)"
        }
        caseParadigms = paradigms.mapKeys { it.key.lowercase() }
            .mapValues { (_, forms) -> forms.map { it.lowercase() } }
        padegMistakes = mistakes.mapKeys { it.key.lowercase() }
            .mapValues { it.value.lowercase() }
    }

    /** Автоматические замены без учета падежа. */
    @JvmStatic
    fun setSpellingFixes(fixes: Map<String, String>) {
        spellingFixes = fixes.mapKeys { it.key.lowercase() }
            .mapValues { it.value.lowercase() }
    }

    private fun String.replaceWordPreserveCase(wrong: String, correct: String): String {
        val pattern = Regex("""(?<!\p{L})${Regex.escape(wrong)}(?!\p{L})""", RegexOption.IGNORE_CASE)
        return pattern.replace(this) { match ->
            val matched = match.value
            when {
                matched.all { !it.isLetter() || it.isUpperCase() } -> correct.uppercase()
                matched.first().isUpperCase() -> correct.replaceFirstChar { it.uppercaseChar() }
                else -> correct
            }
        }
    }

    private fun String.applyCaseOverrides(case: Case): String {
        var result = this
        val paradigms = caseParadigms
        val mistakes = padegMistakes
        for ((lemma, forms) in paradigms) {
            val correct = forms[case.ordinal]
            val wrongForms = buildSet {
                add(lemma)
                addAll(forms)
                mistakes.forEach { (mistake, targetLemma) ->
                    if (targetLemma == lemma) add(mistake)
                }
            }.filter { it != correct }
            for (wrong in wrongForms) {
                result = result.replaceWordPreserveCase(wrong, correct)
            }
        }
        for ((wrong, correct) in spellingFixes) {
            result = result.replaceWordPreserveCase(wrong, correct)
        }
        return result
    }

    private fun String.declineWithPadeg(caseNum: Int, case: Case): String =
        Padeg.getAppointmentPadeg(this, caseNum)
            .replace(Regex("\\s+"), " ")
            .applyCaseOverrides(case)

    @JvmStatic
    fun String.toCase(case: Case?) : String{
        val resolvedCase = case ?: Case.Nom
        val caseNum = resolvedCase.ordinal + 1
        val spans = topLevelTagSpans(this)
        if (spans.isEmpty()) {
            return declineWithPadeg(caseNum, resolvedCase)
        }

        // Элемент целиком заменяется одним словом: Padeg склоняет фразу вокруг, не код внутри.
        val elements = ArrayList<String>(spans.size)
        val tokens = ArrayList<String>(spans.size)
        val masked = StringBuilder()
        var last = 0
        for ((index, span) in spans.withIndex()) {
            val (start, end) = span
            masked.append(substring(last, start))
            var token = "xq${index}tag"
            while (contains(token) || tokens.contains(token)) token += "z"
            tokens += token
            elements += substring(start, end)
            masked.append(token)
            last = end
        }
        masked.append(substring(last))
        var declined = masked.toString().declineWithPadeg(caseNum, resolvedCase)
        for (index in elements.indices) {
            declined = declined.replace(tokens[index], elements[index])
        }
        return declined
    }

    /** Элемент целиком, от открывающего тега до парного закрывающего. Вложенные внутрь не попадают. */
    private fun topLevelTagSpans(text: String): List<Pair<Int, Int>> {
        val tags = htmlTagRegex.findAll(text).toList()
        if (tags.isEmpty()) return emptyList()
        val spans = mutableListOf<Pair<Int, Int>>()
        var i = 0
        while (i < tags.size) {
            val open = tags[i]
            val openName = htmlTagName(open.value)
            val isClose = open.value.startsWith("</")
            val isEmpty = open.value.endsWith("/>")
            if (isClose || isEmpty || openName.isEmpty()) {
                spans += open.range.first to open.range.last + 1
                i++
                continue
            }
            var depth = 1
            var closeAt = -1
            var j = i + 1
            while (j < tags.size) {
                val tag = tags[j]
                if (htmlTagName(tag.value) == openName) {
                    if (tag.value.startsWith("</")) {
                        depth--
                        if (depth == 0) {
                            closeAt = j
                            break
                        }
                    } else if (!tag.value.endsWith("/>")) {
                        depth++
                    }
                }
                j++
            }
            if (closeAt < 0) {
                spans += open.range.first to open.range.last + 1
                i++
            } else {
                spans += open.range.first to tags[closeAt].range.last + 1
                i = closeAt + 1
            }
        }
        return spans
    }

    private fun htmlTagName(tag: String): String {
        var body = tag.removePrefix("</").removePrefix("<").removeSuffix(">")
        if (body.endsWith("/")) body = body.dropLast(1)
        return body.trim().takeWhile { it.isLetterOrDigit() || it == '-' || it == ':' }.lowercase()
    }

    @JvmStatic
    fun String.capitalize() : String{
        return this.replaceFirstChar { it.uppercaseChar() }
    }


    @JvmStatic
    private fun String.cleanup() : String{
        return this.replace(Regex("\\s+"), " ")
    }

    private object TemplateModifier{
        @TemplatingModifier
        fun String.case(case : String) : String {
            return this.toCase(Case.fromString(case))
        }
    }

    @JvmStatic
    fun String.interpret(
        learningSituation: LearningSituation,
        localizationCode: String,
        contextVars: Map<String, Any> = emptyMap(),
    ) : String{
        val parse = Template(this, OperatorTemplateParser)
        val parsed = parse.interpret(
            InterpretationData()
                .withModifierObj(TemplateModifier)
                .withVar(OperatorTemplateParser.LEARNING_SITUATION, learningSituation)
                .withVar(OperatorTemplateParser.LOCALIZATION_CODE, localizationCode)
                .withVar(OperatorTemplateParser.CONTEXT_VARS, contextVars)
        ).cleanup()
        return parsed
    }

    @JvmStatic
    fun String.topLevelLlmCleanup() : String {
        return if(GigaChatAPI.isActive)
            GigaChatAPI.generate(this)
        else
            this
    }

    @JvmStatic
    fun String.interpretTopLevel(
        learningSituation: LearningSituation,
        localizationCode: String,
        contextVars: Map<String, Any> = emptyMap(),
    ) : String {
        return this.interpret(learningSituation, localizationCode, contextVars).topLevelLlmCleanup()
    }

    //region Получение и шаблонизация текстовой информации

    private const val ALIAS_ATR = "alias"
    internal val DecisionTreeElement.alias get() = metadata[ALIAS_ATR]!! as String

    private fun Any?.stringCheck(message: String): String {
        if (this !is String) throw IllegalArgumentException(message)
        return this
    }
    
    private fun DecisionTreeElement.getMeta(localizationCode: String, metaName: String) : Any? {
        //вынесено для возможности переопределить получение шаблона для всех - для тестирования и т.п.
        return metadata[localizationCode, metaName]
    }

    private fun DecisionTreeElement.getAndInterpretWithBranchResult(
        metaName: String,
        situation: QuestioningSituation,
        branchResult: BranchResult,
    ): String? {
        val localizationCode = situation.localizationCode
        val template = getMeta(localizationCode, metaName + "_" + branchResult.toString().lowercase())
                       ?: getMeta(localizationCode, metaName)
        return template?.toString()?.let {
            val result = it.interpretTopLevel(
                situation, localizationCode, mapOf("branchResult" to EnumValue("BranchResult", branchResult.name))
            )
            result
        }
    }

    //Узлы
    @JvmStatic
    internal fun DecisionTreeNode.asNextStep(situation: QuestioningSituation) : String {
        val localizationCode = situation.localizationCode
        return getMeta(localizationCode, "asNextStep")
            .stringCheck("Node '$this' doesn't have a $localizationCode associated 'as next step' description")
            .interpretTopLevel(situation, localizationCode)
    }

    @JvmStatic
    internal fun DecisionTreeNode.hasQuestion(situation: QuestioningSituation) : Boolean {
        return getMeta(situation.localizationCode, "question") is String
    }

    @JvmStatic
    internal fun DecisionTreeNode.question(situation: QuestioningSituation) : String {
        val localizationCode = situation.localizationCode
        return getMeta(localizationCode, "question")
            .stringCheck("Node '$this' doesn't have a $localizationCode associated question")
            .interpretTopLevel(situation, localizationCode)
    }

    @JvmStatic
    internal fun WhileCycleNode.question(situation: QuestioningSituation) : String {
        return questionMetaOrByExpr(situation, conditionExpr)
    }

    @JvmStatic
    internal fun QuestionNode.question(situation: QuestioningSituation) : String {
        return questionMetaOrByExpr(situation, expr)
    }

    @JvmStatic
    private fun DecisionTreeNode.questionMetaOrByExpr(situation: QuestioningSituation, expr: Operator) : String {
        val localizationCode = situation.localizationCode
        return (
                getMeta(localizationCode, "question")
                    ?.let { it as? String }
                    ?.interpretTopLevel(situation, localizationCode)
                ?: expr.generateQuestion(situation, decisionTree.declaredVariableTypes())
               ).stringCheck("Node '$this' doesn't have a $localizationCode associated question")

    }

    @JvmStatic
    internal fun WhileCycleNode.bodyNextStepQuestion(situation: QuestioningSituation) : String? {
        val localizationCode = situation.localizationCode
        return getMeta(localizationCode, "bodyNextStepQuestion")
            ?.let { it as? String }
            ?.interpretTopLevel(situation, localizationCode)
    }

    @JvmStatic
    internal fun WhileCycleNode.bodyNextStepExplanation(situation: QuestioningSituation) : String? {
        val localizationCode = situation.localizationCode
        return getMeta(localizationCode, "bodyNextStepExplanation")
            ?.let { it as? String }
            ?.interpretTopLevel(situation, localizationCode)
    }

    @JvmStatic
    internal fun TupleQuestionNode.TupleQuestionPart.question(situation: QuestioningSituation) : String {
        val localizationCode = situation.localizationCode
        return getMeta(localizationCode, "question")
            .stringCheck("'$this' doesn't have a $localizationCode associated question")
            .interpretTopLevel(situation, localizationCode)
    }

    @JvmStatic
    internal fun DecisionTreeNode.endingCause(situation: QuestioningSituation) : String {
        val localizationCode = situation.localizationCode
        return getMeta(localizationCode, "endingCause")
            .stringCheck("Node '$this' doesn't have a $localizationCode ending cause")
            .interpretTopLevel(situation, localizationCode) //TODO Если такого нет - т.е. у не-конечных узлов
    }

    @JvmStatic
    internal fun AggregationNode.description(situation: QuestioningSituation, result : BranchResult) : String {
        val localizationCode = situation.localizationCode
        return getAndInterpretWithBranchResult("description", situation, result)
            .stringCheck("Aggregation node '$this' doesn't have a $localizationCode description")
    }

    @JvmStatic
    internal fun AggregationNode.nullFormulation(situation: QuestioningSituation): String {
        val localizationCode = situation.localizationCode
        return getMeta(localizationCode, "nullFormulation").let { it as? String }
                   ?.interpretTopLevel(situation, localizationCode)
               ?: situation.localization.NO_EFFECT
    }

    @JvmStatic
    internal fun QuestionNode.trivialityExplanation(situation: QuestioningSituation) : String? {
        val localizationCode = situation.localizationCode
        return getMeta(localizationCode, "triviality")
            ?.let{it as String}
            ?.interpretTopLevel(situation, localizationCode)
    }

    //Выходы (стрелки)
    @JvmStatic
    internal fun Outcome<*>.text(situation: QuestioningSituation) : String? {
        val localizationCode = situation.localizationCode
        return getMeta(localizationCode, "text")
            ?.let{it as String}
            ?.interpretTopLevel(situation, localizationCode)
    }

    @JvmStatic
    internal fun Outcome<*>.explanation(situation: QuestioningSituation) : String? {
        val localizationCode = situation.localizationCode
        return getMeta(localizationCode, "explanation")
            ?.let{it as String}
            ?.interpretTopLevel(situation, localizationCode)
    }

    @JvmStatic
    internal fun TupleQuestionNode.TupleQuestionOutcome.text(situation: QuestioningSituation) : String? {
        val localizationCode = situation.localizationCode
        return getMeta(localizationCode, "text")
            ?.let{it as String}
            ?.interpretTopLevel(situation, localizationCode)
    }

    @JvmStatic
    internal fun TupleQuestionNode.TupleQuestionOutcome.explanation(situation: QuestioningSituation) : String? {
        val localizationCode = situation.localizationCode
        return getMeta(localizationCode, "explanation")
            ?.let{it as String}
            ?.interpretTopLevel(situation, localizationCode)
    }

    @JvmStatic
    internal fun FindErrorCategory.explanation(situation: QuestioningSituation, entityAlias : String) : String {
        val localizationCode = situation.localizationCode
        return getMeta(localizationCode, "explanation")
            .stringCheck("FindErrorCategory '$this' doesn't have a $localizationCode explanation")
            .interpretTopLevel(situation, localizationCode, mapOf("checked" to Obj(entityAlias)))
            .capitalize()
    }

    @JvmStatic
    internal fun Outcome<*>.nextStepQuestion(situation: QuestioningSituation) : String? {
        val localizationCode = situation.localizationCode
        return getMeta(localizationCode, "nextStepQuestion")
            ?.let{it as String}
            ?.interpretTopLevel(situation, localizationCode)
    }

    @JvmStatic
    internal fun Outcome<*>.nextStepBranchResult(situation: QuestioningSituation, branchResult : BranchResult) : String? {
        val localizationCode = situation.localizationCode
        return getAndInterpretWithBranchResult("nextStepBranchResult", situation, branchResult)
    }

    @JvmStatic
    internal fun Outcome<*>.nextStepExplanation(situation: QuestioningSituation) : String? {
        val localizationCode = situation.localizationCode
        return getMeta(localizationCode, "nextStepExplanation")
            ?.let{it as String}
            ?.interpretTopLevel(situation, localizationCode)
    }

    //Ветки
    @JvmStatic
    internal fun ThoughtBranch.description(situation: QuestioningSituation, result : BranchResult) : String {
        val localizationCode = situation.localizationCode
        return getAndInterpretWithBranchResult("description", situation, result)
            .stringCheck("Branch '$this' doesn't have a $localizationCode description")
    }

    @JvmStatic
    internal fun ThoughtBranch.nextStepQuestion(situation: QuestioningSituation) : String? {
        val localizationCode = situation.localizationCode
        return getMeta(localizationCode, "nextStepQuestion")
            ?.let{it as String}
            ?.interpretTopLevel(situation, localizationCode)
    }

    @JvmStatic
    internal fun ThoughtBranch.nextStepBranchResult(situation: QuestioningSituation, branchResult : BranchResult) : String? {
        return getAndInterpretWithBranchResult("nextStepBranchResult", situation, branchResult)
    }

    @JvmStatic
    internal fun ThoughtBranch.nextStepExplanation(situation: QuestioningSituation) : String {
        val localizationCode = situation.localizationCode
        return getMeta(localizationCode, "nextStepExplanation")
            .stringCheck("Branch '$this' doesn't have a $localizationCode next step explanation")
            .interpretTopLevel(situation ,localizationCode)
    }

    private fun Operator.generateQuestion(situation: QuestioningSituation, declaredVariableTypes: Map<String, String>) : String? {
        return QuestionGeneratorFabric(situation, situation.localization, declaredVariableTypes)
            .getContext(this)
            ?.generate(situation, situation.localization)
    }

    fun Operator.generateExplanation(situation: QuestioningSituation, correctAnswer : Any) : String? {
        return QuestionGeneratorFabric(situation, situation.localization)
            .getContext(this)
            ?.generateExplanation(situation, situation.localization, correctAnswer)
    }

    fun Operator.generateAnswer(situation: QuestioningSituation, answer : Any) : String? {
        return QuestionGeneratorFabric(situation, situation.localization)
            .getContext(this)
            ?.generateAnswer(situation, situation.localization, answer)
    }
}


enum class Case(val description: String) {
    Nom("именительный"), //именительный (кто? что?)
    Gen("родительный"), //родительный (кого? чего?)
    Dat("дательный"), //дательный (кому? чему?)
    Acc("винительный"), //винительный (кого? что?)
    Ins("творительный"), //творительный (кем? чем?)
    Pre("предложный"), //предложный (о ком? о чем?)
    ;

    companion object {
        @JvmStatic
        fun fromString(str: String) : Case? {
            return when(str.lowercase()){
                "и.п.", "им.п.", "и", "им", "и.", "им.", "n", "nom", "nom." -> Nom
                "р.п.", "род.п.", "р", "род", "р.", "род.", "g", "gen", "gen." -> Gen
                "д.п.", "дат.п.", "д", "дат", "д.", "дат.", "d", "dat", "dat." -> Dat
                "в.п.", "вин.п.", "в", "вин", "в.", "вин.", "a", "acc", "acc." -> Acc
                "т.п.", "тв.п.", "т", "тв", "т.", "тв.", "i", "ins", "ins." -> Ins
                "п.п.", "пр.п.", "п", "пр", "п.", "пр.", "p", "pre", "pre." -> Pre
                else -> null
            }
        }
    }
}
