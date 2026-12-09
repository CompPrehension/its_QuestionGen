package its.questions.gen.formulations

import its.model.expressions.operators.CompareWithComparisonOperator
import its.model.nodes.AggregationMethod
import org.apache.lucene.morphology.russian.RussianLuceneMorphology

object LocalizationRU : Localization {
    override val codePrefix: String = "RU"


    override val TRUE = "Верно"
    override val FALSE = "Неверно"

    override val NOT_IMPORTANT = "Не имеет значения"
    override val NO_EFFECT = "Не влияет"

    override val YES = "Да"
    override val NO = "Нет"

    override val GREATER = "Больше"
    override val LESS = "Меньше"
    override val EQUAL = "Равно"
    override val NOT_EQUAL = "Не равно"

    override val CANNOT_BE_DETERMINED = "Невозможно определить"

    override val THATS_CORRECT = "Верно."
    override val THATS_INCORRECT = "Это неверно."
    override fun THATS_INCORRECT_BECAUSE(reason: String): String = "Это неверно, поскольку $reason."
    override fun IN_THIS_SITUATION(fact: String): String = "В данной ситуации $fact."
    override val PLEASE_MATCH = "Пожалуйста, сопоставьте ответы"

    override fun WHY_DO_YOU_THINK_THAT(assumed_result: String): String = "Почему вы считаете, что $assumed_result?"
    override val LETS_FIGURE_IT_OUT = "Давайте разберемся."
    override fun WE_CAN_CONCLUDE_THAT(result: String): String  = "Можно заключить, что $result."
    override fun SO_WEVE_DISCUSSED_WHY(result: String): String = "Итак, мы обсудили, почему $result."
    override fun SO_WEVE_DISCUSSED_WHY_ALL(results: List<String>): String =
        "Итак, мы обсудили, ${enumerate(results.map { "почему $it" }, "и")}."
    override fun WE_ALREADY_DISCUSSED_THAT(fact: String): String = "Мы уже говорили о том, что $fact."

    override val WHICH_IS_TRUE_HERE = "Что из перечисленного применимо в данной ситуации?"
    override val NONE_OF_THE_ABOVE_APPLIES = "Ничто из вышеперечисленного не применимо"

    override fun IS_IT_TRUE_THAT(statement: String): String = "Верно ли, что $statement?"
    override fun WHY_IS_IT_THAT(statement: String): String = "Почему $statement?"
    override fun WE_NEED_TO_CHECK_THAT(statement: String): String = "Необходимо проверить, что $statement"

    override fun DEFAULT_REASONING_START_QUESTION(reasoning_topic: String): String = "С чего надо начать, чтобы проверить, что $reasoning_topic?"
    override val DEFAULT_NEXT_STEP_QUESTION: String = "Какой следующий шаг необходим для решения задачи?"

    override val WHAT_DO_YOU_WANT_TO_DISCUSS_FURTHER: String = "В чем бы вы хотели разобраться подробнее?"
    override val NO_FURTHER_DISCUSSION_NEEDED: String = "Подробный разбор не нужен"

    override val IMPOSSIBLE_TO_FIND: String = "Невозможно найти."
    override fun ALSO_FITS_THE_CRITERIA(object_descr: String) = "${object_descr.replaceFirstChar { it.uppercase() }} тоже удовлетворяет условию."

    override fun AGGREGATION_CORRECT_EXPL(answer_descr: String, branches_descr: String): String = "Вы верно оценили ситуацию, однако это значит, что $answer_descr - из-за того, что $branches_descr."
    override fun AGGREGATION_INCORRECT_BRANCHES_DESCR(branches_descr: String): String = THATS_INCORRECT_BECAUSE(branches_descr)
    override fun AGGREGATION_MISSED_BRANCHES_DESCR_PRIMARY(branches_descr: String): String = "Это неверно, поскольку вы не упомянули, что $branches_descr - это влияет на ситуацию в данном случае."
    override fun AGGREGATION_MISSED_BRANCHES_DESCR_CONCAT(branches_descr: String): String = "Вы также не упомянули, что $branches_descr - это влияет на ситуацию в данном случае."
    override fun SIM_AGGREGATION_EXPLANATION(
        aggregationMethod: AggregationMethod,
        aggregationDescription: String,
        branchesDescription: String,
        isCorrect: Boolean,
    ): String =
        "Это неверно. Чтобы понять, что $aggregationDescription, " + "${if (aggregationMethod == AggregationMethod.AND) "все" else "хотя бы один"} из описанных выше факторов (${branchesDescription}) " + "${if (aggregationMethod == AggregationMethod.AND) "должны" else "должен"} выполняться. " + if (isCorrect) "В данном случае так и происходит." else "Однако в данном случае это не так."

    override fun SIM_AGGREGATION_NULL_EXPLANATION(branchesDescription: String): String =
        "Это неверно, поскольку в данной ситуации все из описанных выше факторов (${branchesDescription}) " + "не влияют на решение, а значит, об общем результате в данном случае говорить не приходится."

    override fun COMPARE_A_PROPERTY_TO_A_CONSTANT(propertyName: LocalizedName, objName: LocalizedName, propertyVal: String): String {
        return "Имеет ли ${propertyName.nominative} ${objName.inCase(Case.Gen)} значение $propertyVal?" // TODO использовать это для оператора равно
    }

    private val morphology = RussianLuceneMorphology()

    // для <= и >= описание инвертировано
    private val operatorMap = mapOf(
        CompareWithComparisonOperator.ComparisonOperator.Greater to "Больше ли",
        CompareWithComparisonOperator.ComparisonOperator.LessEqual to "Больше ли",
        CompareWithComparisonOperator.ComparisonOperator.Less to "Меньше ли",
        CompareWithComparisonOperator.ComparisonOperator.GreaterEqual to "Меньше ли"
    )

    private val genderToEqualOpMap = mapOf(
        "мр" to "Равен ли",
        "жр" to "Равна ли",
        "ср" to "Равно ли"
    )

    override fun COMPARE_A_PROPERTY_TO_A_NUMERIC_CONST(
        propertyName: LocalizedName,
        objName: LocalizedName,
        propertyVal: String,
        operator: CompareWithComparisonOperator.ComparisonOperator
    ): String {
        val operatorStr: String = if (operator == CompareWithComparisonOperator.ComparisonOperator.Equal ||
            operator == CompareWithComparisonOperator.ComparisonOperator.NotEqual) {
            try {
                val morphInfo = morphology.getMorphInfo(propertyName.nominative)
                val gender = extractGender(morphInfo)
                genderToEqualOpMap[gender]!!
            } catch (e: Exception) {
                "Равно ли"
            }

        } else {
            operatorMap[operator]!!
        }
        return "$operatorStr ${propertyName.nominative} ${objName.inCase(Case.Gen)} $propertyVal?"
    }

    override fun COMPARE_A_PROPERTY(propertyName: LocalizedName, objName: LocalizedName, propertyVal: String): String {
        return "Сравните значение ${propertyName.inCase(Case.Gen)} ${objName.inCase(Case.Gen)} со значением $propertyVal"
    }

    override fun CHECK_OBJ_PROPERTY_OR_CLASS(propertyName: LocalizedName, objName: LocalizedName): String {
        return "Каково значение ${propertyName.inCase(Case.Gen)} ${objName.inCase(Case.Gen)}?"
    }

    override fun COMPARE_WITH_SAME_PROPS_OF_DIFF_OBJ(
        propertyName: LocalizedName,
        objName1: LocalizedName,
        objName2: LocalizedName,
        operator: CompareWithComparisonOperator.ComparisonOperator
    ): String {
        val operatorStr: String = if (operator == CompareWithComparisonOperator.ComparisonOperator.Equal ||
            operator == CompareWithComparisonOperator.ComparisonOperator.NotEqual) {
            try {
                val morphInfo = morphology.getMorphInfo(propertyName.nominative)
                val gender = extractGender(morphInfo)
                genderToEqualOpMap[gender]!!
            } catch (e: Exception) {
                "Равно ли"
            }

        } else {
            operatorMap[operator]!!
        }

        val propertyOfObj2: String = if (operator == CompareWithComparisonOperator.ComparisonOperator.Equal ||
            operator == CompareWithComparisonOperator.ComparisonOperator.NotEqual) {
            propertyName.inCase(Case.Dat)
        } else {
            propertyName.inCase(Case.Gen)
        }
        return "$operatorStr ${propertyName.nominative} ${objName1.inCase(Case.Gen)} $propertyOfObj2 ${objName2.inCase(Case.Gen)}?"
    }

    override fun COMPARE_A_PROPERTY_WITH_SAME_PROPS_OF_DIFF_OBJ(
        propertyName: LocalizedName,
        objName1: LocalizedName,
        objName2: LocalizedName
    ): String {
        return "Сравните ${propertyName.nominative} ${objName1.inCase(Case.Gen)} с ${propertyName.inCase(Case.Ins)} ${objName2.inCase(Case.Gen)}"
    }

    override fun CHECK_OBJECT_CLASS(className: LocalizedName, objName: LocalizedName): String {
        return "Каким ${className.inCase(Case.Ins)} является ${objName.nominative}?"
    }

    override fun IS_OBJ_A_CLASS(className: LocalizedName, objName: LocalizedName): String {
        return "Является ли ${objName.nominative} ${className.inCase(Case.Ins)}?"
    }

    override fun GREATER_THAN(objName: LocalizedName): String {
        return "У ${objName.inCase(Case.Gen)} больше"
    }

    override fun COMPARE_PROP_EXPL(propertyName: LocalizedName, objName: LocalizedName, value: String): String {
        return "${propertyName.nominative} ${objName.inCase(Case.Gen)} имеет значение $value"
    }

    override fun CHECK_OBJ_CLASS_EXPL(className: LocalizedName, objName: LocalizedName): String {
        return "${objName.nominative} является ${className.inCase(Case.Ins)}"
    }

    override fun COMPARE_PROP_OF_DIFF_OBJS_EXPL(firstStatement: String, secondStatement: String): String {
        return "$firstStatement, а $secondStatement"
    }

    override fun DEFAULT_PROP_ASSERTION(propertyName: LocalizedName, objName: LocalizedName, value: String): String {
        return "${propertyName.nominative} ${objName.inCase(Case.Gen)} имеет значение $value"
    }


    private fun extractGender(morphInfo: List<String>): String? {
        for (info in morphInfo) {
            if (info.contains("жр")) return "жр"
            if (info.contains("мр")) return "мр"
            if (info.contains("ср")) return "ср"
        }
        return null
    }
}
