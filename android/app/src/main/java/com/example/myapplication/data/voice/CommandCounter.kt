package com.example.myapplication.data.voice

/**
 * Tanınan metinde tek komutu ("bildir") sayar.
 *
 * Ses tanıma aynı cümleyi büyüyerek tekrar tekrar gönderir ("bildir", "bildir burada", ...).
 * Bu yüzden bir dinleme oturumunda sadece ÖNCEKİNDEN FAZLA olan komutlar yeni sayılır.
 */
class CommandCounter(private val command: String = "bildir") {
    private var counted = 0

    fun newSession() {
        counted = 0
    }

    /** @param alternatives aynı sesin olası metinleri. @return yeni söylenen komut sayısı. */
    fun onText(alternatives: List<String>): Int {
        val count = alternatives.maxOfOrNull { text ->
            text.lowercase(TURKISH).split(NOT_LETTER).count { it == command }
        } ?: 0
        val new = (count - counted).coerceAtLeast(0)
        counted += new
        return new
    }

    private companion object {
        val TURKISH: java.util.Locale = java.util.Locale.forLanguageTag("tr-TR")
        val NOT_LETTER = Regex("[^\\p{L}]+")
    }
}
