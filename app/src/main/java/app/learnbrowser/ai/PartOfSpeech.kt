package app.learnbrowser.ai

import app.learnbrowser.data.Language

/** [code] is what the model answers. The names are fixed for the common native languages; for others the model names it. */
enum class PartOfSpeech(val code: String, private val ru: String, private val uk: String) {
    NOUN("noun", "существительное", "іменник"),
    PROPER_NAME("proper name", "имя собственное", "власна назва"),
    VERB("verb", "глагол", "дієслово"),
    PHRASAL_VERB("phrasal verb", "фразовый глагол", "фразове дієслово"),
    MODAL_VERB("modal verb", "модальный глагол", "модальне дієслово"),
    ADJECTIVE("adjective", "прилагательное", "прикметник"),
    ADVERB("adverb", "наречие", "прислівник"),
    PRONOUN("pronoun", "местоимение", "займенник"),
    NUMERAL("numeral", "числительное", "числівник"),
    ARTICLE("article", "артикль", "артикль"),
    PREPOSITION("preposition", "предлог", "прийменник"),
    CONJUNCTION("conjunction", "союз", "сполучник"),
    PARTICLE("particle", "частица", "частка"),
    INTERJECTION("interjection", "междометие", "вигук"),
    PHRASE("phrase", "выражение", "вираз");

    fun name(language: Language): String? = when (language.code) {
        "ru" -> ru
        "uk" -> uk
        "en" -> code
        else -> null
    }

    companion object {
        /** Whether these names and those of [WordForm] exist in this language. */
        fun hasNames(language: Language) = NOUN.name(language) != null
    }
}

/** A grammatical form, named in the same way every time. [code] is what the model answers. */
enum class WordForm(val code: String, private val ru: String, private val uk: String) {
    BASE("base form", "начальная форма", "початкова форма"),
    PLURAL("plural", "множественное число", "множина"),
    PAST("past tense", "прошедшее время", "минулий час"),
    PAST_PARTICIPLE("past participle", "причастие прошедшего времени", "дієприкметник минулого часу"),
    PRESENT_PARTICIPLE("present participle", "причастие настоящего времени", "дієприкметник теперішнього часу"),
    GERUND("gerund", "герундий", "герундій"),
    THIRD_PERSON("third person singular", "3-е лицо, единственное число", "3-тя особа однини"),
    COMPARATIVE("comparative", "сравнительная степень", "вищий ступінь"),
    SUPERLATIVE("superlative", "превосходная степень", "найвищий ступінь"),
    POSSESSIVE("possessive", "притяжательная форма", "присвійна форма"),
    OTHER("other", "", "");

    fun name(language: Language): String? = when (language.code) {
        "ru" -> ru
        "uk" -> uk
        "en" -> code
        else -> null
    }.takeIf { this != OTHER }
}
