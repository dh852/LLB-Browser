package app.learnbrowser.data

enum class Recall { AGAIN, GOOD, EASY }

/** How well a word is remembered. [due] is the day to repeat it, counted from 1970; a new word is due at once. */
data class Progress(val step: Int = 0, val due: Long = 0) {
    /** Days until the next time after this answer; 0 means once more in the same session. */
    fun daysAfter(recall: Recall): Int = when (recall) {
        Recall.AGAIN -> 0
        Recall.GOOD -> interval(step)
        Recall.EASY -> interval(step + 1)
    }

    fun after(recall: Recall, today: Long): Progress = Progress(
        step = when (recall) {
            Recall.AGAIN -> 0
            Recall.GOOD -> step + 1
            Recall.EASY -> step + 2
        }.coerceAtMost(DAYS.size),
        due = today + daysAfter(recall),
    )

    private fun interval(step: Int) = DAYS[step.coerceAtMost(DAYS.lastIndex)]

    private companion object {
        /** Each time the word was remembered, the next pause is two to three times longer. */
        val DAYS = listOf(1, 3, 7, 16, 35, 90)
    }
}
