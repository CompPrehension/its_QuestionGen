package its.questions.gen.formulations

import its.model.definition.ClassInheritorDef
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

object TemplatingUtils {

    private const val LOCALIZED_NAME_META = "localizedName"
    private const val LOCALIZED_NAME_CASES_META = "localizedNameCases"
    private val whitespaceRegex = Regex("\\s+")

    @JvmStatic
    fun DomainDefWithMeta<*>.resolveLocalizedName(localizationCode: String): LocalizedName {
        val nominative = this.metadata[localizationCode, LOCALIZED_NAME_META]
            ?.toString()
            ?: throw IllegalArgumentException("'$this' doesn't have a $localizationCode localized name")
        val ownCases = this.metadata[localizationCode, LOCALIZED_NAME_CASES_META]?.toString()
        if (ownCases != null) {
            return LocalizedName.parse(nominative, ownCases)
        }
        if (this is ClassInheritorDef<*>) {
            var ancestor = this.parentClass
            while (ancestor != null) {
                val ancestorCases = ancestor.metadata[localizationCode, LOCALIZED_NAME_CASES_META]?.toString()
                if (ancestorCases != null) {
                    val forms = LocalizedName.parseCaseForms(ancestorCases)
                    if (LocalizedName.matchesPrefix(nominative, forms[0])) {
                        return LocalizedName(nominative, forms)
                    }
                }
                ancestor = ancestor.parentClass
            }
        }
        return LocalizedName(nominative)
    }

    @JvmStatic
    @JvmOverloads
    fun DomainDefWithMeta<*>.getLocalizedName(localizationCode: String, case: Case? = null): String {
        return resolveLocalizedName(localizationCode).inCase(case)
    }

    @JvmStatic
    @JvmOverloads
    fun <T : DomainDefWithMeta<T>> DomainRef<T>.getLocalizedName(
        domainModel: DomainModel,
        localizationCode: String,
        case: Case? = null,
    ): String {
        return this.findInOrUnknown(domainModel).getLocalizedName(localizationCode, case)
    }

    @JvmStatic
    fun String.capitalize(): String {
        return this.replaceFirstChar { it.uppercaseChar() }
    }

    @JvmStatic
    private fun String.cleanup(): String {
        return this.replace(whitespaceRegex, " ")
    }

    @JvmStatic
    fun String.interpret(
        learningSituation: LearningSituation,
        localizationCode: String,
        contextVars: Map<String, Any> = emptyMap(),
    ): String {
        return OperatorTemplateParser.interpret(this, learningSituation, localizationCode, contextVars).cleanup()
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
