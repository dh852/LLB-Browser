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
}
