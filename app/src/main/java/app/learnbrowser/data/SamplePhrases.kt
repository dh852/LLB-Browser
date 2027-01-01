package app.learnbrowser.data

/** "Hello! This is how I read books." for listening to a voice in its language. */
object SamplePhrases {
    private val phrases = mapOf(
        "af" to "Hallo! Dit is hoe ek boeke lees.", "ar" to "مرحبا! هكذا أقرأ الكتب.", "be" to "Прывітанне! Вось так я чытаю кнігі.",
        "bg" to "Здравейте! Ето така чета книги.", "bn" to "নমস্কার! আমি এভাবে বই পড়ি।", "ca" to "Hola! Així és com llegeixo llibres.",
        "cs" to "Dobrý den! Takhle čtu knihy.", "cy" to "Helo! Dyma sut rydw i'n darllen llyfrau.", "da" to "Hej! Sådan læser jeg bøger.",
        "de" to "Hallo! So lese ich Bücher.", "el" to "Γεια σας! Έτσι διαβάζω βιβλία.", "en" to "Hello! This is how I read books.",
        "eo" to "Saluton! Tiel mi legas librojn.", "es" to "¡Hola! Así leo los libros.", "et" to "Tere! Nii ma loen raamatuid.",
        "fa" to "سلام! من این‌طور کتاب می‌خوانم.", "fi" to "Hei! Näin minä luen kirjoja.", "fr" to "Bonjour ! Voici comment je lis les livres.",
        "ga" to "Dia duit! Seo mar a léim leabhair.", "gl" to "Ola! Así leo os libros.", "gu" to "નમસ્તે! હું આ રીતે પુસ્તકો વાંચું છું.",
        "he" to "שלום! ככה אני קורא ספרים.", "hi" to "नमस्ते! मैं किताबें इस तरह पढ़ता हूँ।", "hr" to "Dobar dan! Ovako čitam knjige.",
        "ht" to "Bonjou! Se konsa mwen li liv.", "hu" to "Jó napot! Így olvasok könyveket.", "id" to "Halo! Beginilah cara saya membaca buku.",
        "is" to "Halló! Svona les ég bækur.", "it" to "Ciao! Ecco come leggo i libri.", "ja" to "こんにちは。私はこのように本を読みます。",
        "ka" to "გამარჯობა! მე ასე ვკითხულობ წიგნებს.", "kn" to "ನಮಸ್ಕಾರ! ನಾನು ಹೀಗೆ ಪುಸ್ತಕಗಳನ್ನು ಓದುತ್ತೇನೆ.", "ko" to "안녕하세요! 저는 책을 이렇게 읽습니다.",
        "lt" to "Laba diena! Štai taip aš skaitau knygas.", "lv" to "Labdien! Lūk, kā es lasu grāmatas.", "mk" to "Здраво! Вака читам книги.",
        "mr" to "नमस्कार! मी अशी पुस्तके वाचतो.", "ms" to "Helo! Beginilah cara saya membaca buku.", "mt" to "Bonġu! Hekk naqra l-kotba.",
        "nl" to "Hallo! Zo lees ik boeken.", "no" to "Hei! Slik leser jeg bøker.", "pl" to "Dzień dobry! Tak czytam książki.",
        "pt" to "Olá! É assim que eu leio livros.", "ro" to "Bună ziua! Așa citesc eu cărți.", "ru" to "Здравствуйте! Вот так я читаю книги.",
        "sk" to "Dobrý deň! Takto čítam knihy.", "sl" to "Dober dan! Tako berem knjige.", "sq" to "Përshëndetje! Kështu i lexoj librat.",
        "sv" to "Hej! Så här läser jag böcker.", "sw" to "Habari! Hivi ndivyo ninavyosoma vitabu.", "ta" to "வணக்கம்! நான் இப்படித்தான் புத்தகங்களைப் படிக்கிறேன்.",
        "te" to "నమస్కారం! నేను ఇలా పుస్తకాలు చదువుతాను.", "th" to "สวัสดี ฉันอ่านหนังสือแบบนี้", "tl" to "Kumusta! Ganito ako magbasa ng mga libro.",
        "tr" to "Merhaba! Kitapları böyle okuyorum.", "uk" to "Вітаю! Ось так я читаю книжки.", "ur" to "سلام! میں اس طرح کتابیں پڑھتا ہوں۔",
        "vi" to "Xin chào! Đây là cách tôi đọc sách.", "zh" to "你好！我就是这样读书的。",
    )

    fun of(language: Language) = phrases[language.code] ?: phrases.getValue("en")
}
