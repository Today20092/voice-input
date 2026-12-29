package org.futo.voiceinput.benchmark

import org.junit.Assert.*
import org.junit.Test

class BenchmarkScoringTest {
    @Test fun exactAndNormalization() {
        val score = BenchmarkScoring.score("Ｈｅｌｌｏ, WORLD! I'm here.", "hello world im here")
        assertEquals(0.0, score.words!!.rate, 0.0)
        assertEquals(0.0, score.characters!!.rate, 0.0)
    }
    @Test fun countsAndEmptyOutput() {
        assertEquals(EditScore(1, 0, 0, 3), BenchmarkScoring.score("one two three", "one four three").words)
        assertEquals(EditScore(0, 1, 0, 3), BenchmarkScoring.score("one two three", "one three").words)
        assertEquals(EditScore(0, 0, 1, 3), BenchmarkScoring.score("one two three", "one two four three").words)
        assertEquals(EditScore(0, 2, 0, 2), BenchmarkScoring.score("hello world", "").words)
    }
    @Test fun unavailableReferenceAndInsertionsOverOneHundredPercent() {
        listOf(null, "", "?!").forEach { assertNotNull(BenchmarkScoring.score(it, "hello").unavailable) }
        assertTrue(BenchmarkScoring.score("hello", "hello one two three").words!!.rate > 1)
    }
    @Test fun wordPairsMarkEveryScoredMistakeInTheOriginalSpelling() {
        fun text(said: String, heard: String) = BenchmarkScoring.compareWords(said, heard).joinToString(" ") {
            if (it.same) it.heard!! else "[${it.said.orEmpty()}|${it.heard.orEmpty()}]"
        }
        assertEquals("Leave it [inside|beside] the front door.", text("leave it inside the front door", "Leave it beside the front door."))
        assertEquals("[um|] hello", text("um hello", "hello"))
        assertEquals("hello [|big] world", text("hello world", "hello big world"))
        assertEquals("twenty four", text("twenty-four", "twenty four"))
        assertEquals("[one|] [two|]", text("one two", " "))
        for ((said, heard) in listOf("a b c d e" to "b c x e f", "I'm late - sorry!" to "im so late", "one two three" to "three two one")) {
            val score = BenchmarkScoring.score(said, heard).words!!
            assertEquals(score.substitutions + score.deletions + score.insertions, BenchmarkScoring.compareWords(said, heard).count { !it.same })
        }
    }
    @Test fun numbersAndFillersAreNotSilentlyEquivalent() {
        assertTrue(BenchmarkScoring.score("twenty four", "24").words!!.rate > 0)
        assertEquals(1, BenchmarkScoring.score("um hello", "hello").words!!.deletions)
        assertEquals("twenty four", BenchmarkScoring.normalize("twenty-four"))
    }
}
