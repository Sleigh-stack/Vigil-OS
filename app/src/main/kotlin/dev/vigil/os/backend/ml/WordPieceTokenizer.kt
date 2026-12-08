package dev.vigil.os.backend.ml

import java.text.Normalizer

/**
 * Minimal BERT uncased WordPiece tokenizer matching the reference algorithm
 * (basic tokenization: whitespace split, punctuation split, lowercase,
 * accent stripping; then greedy longest-match-first WordPiece).
 *
 * Produces exactly the tensors the bundled classifier was trained on:
 * [CLS] tokens [SEP], attention mask 1 for real tokens, token type ids 0.
 *
 * Unit-tested against the Python tokenizer on real texts.
 */
class WordPieceTokenizer private constructor(
    private val vocab: Map<String, Int>,
) {
    val padId: Int = vocab.getValue(PAD)
    val clsId: Int = vocab.getValue(CLS)
    val sepId: Int = vocab.getValue(SEP)
    val unkId: Int = vocab.getValue(UNK)
    val vocabSize: Int = vocab.size

    /** Encoded model input; arrays are [maxLength] long. */
    data class Encoding(
        val inputIds: IntArray,
        val attentionMask: IntArray,
        val tokenTypeIds: IntArray,
    )

    fun encode(text: String, maxLength: Int): Encoding {
        val size = IntArray(maxLength)
        val mask = IntArray(maxLength)
        val types = IntArray(maxLength)

        size[0] = clsId
        mask[0] = 1
        var i = 1
        for (word in basicTokenize(text)) {
            for (piece in wordPiece(word)) {
                if (i >= maxLength - 1) break // reserve room for [SEP]
                size[i] = vocab[piece] ?: unkId
                mask[i] = 1
                i++
            }
        }
        size[i] = sepId
        mask[i] = 1
        return Encoding(size, mask, types)
    }

    /**
     * BERT basic tokenization, following the reference algorithm:
     * 1. drop control/format characters, normalize whitespace to ' '
     * 2. pad CJK ideographs with spaces
     * 3. split on whitespace
     * 4. per word: lowercase and strip accents (NFD, drop combining marks)
     * 5. split on punctuation (ASCII ranges + Unicode P*), each punct char
     *    becoming its own token ("secure-verify.top" -> secure - verify . top)
     *
     * Everything else (symbols, emoji) stays glued to its word and becomes
     * part of whatever WordPiece makes of it — matching the Python tokenizer.
     */
    internal fun basicTokenize(text: String): List<String> {
        val cleaned = StringBuilder(text.length)
        var i = 0
        while (i < text.length) {
            val cp = text.codePointAt(i)
            val charCount = Character.charCount(cp)
            when {
                Character.getType(cp).toInt() == Character.CONTROL.toInt() ||
                    Character.getType(cp).toInt() == Character.FORMAT.toInt() -> Unit
                Character.isWhitespace(cp) || Character.getType(cp).toInt() == Character.SPACE_SEPARATOR.toInt() -> cleaned.append(' ')
                isCjk(cp) -> {
                    cleaned.append(' ')
                    cleaned.appendCodePoint(cp)
                    cleaned.append(' ')
                }
                else -> cleaned.appendCodePoint(cp)
            }
            i += charCount
        }

        val words = mutableListOf<String>()
        for (rawWord in cleaned.toString().split(' ').filter { it.isNotEmpty() }) {
            val decomposed = Normalizer.normalize(rawWord.lowercase(), Normalizer.Form.NFD)
            val stripped = buildString {
                for (ch in decomposed) {
                if (Character.getType(ch).toInt() != Character.NON_SPACING_MARK.toInt()) append(ch)
                }
            }
            // Split on punctuation, keeping each punctuation char as a token.
            val current = StringBuilder()
            fun flush() {
                if (current.isNotEmpty()) {
                    words.add(current.toString())
                    current.clear()
                }
            }
            var j = 0
            while (j < stripped.length) {
                val cp = stripped.codePointAt(j)
                val charCount = Character.charCount(cp)
                if (isPunctuation(cp)) {
                    flush()
                    words.add(String(Character.toChars(cp)))
                } else {
                    current.appendCodePoint(cp)
                }
                j += charCount
            }
            flush()
        }
        return words
    }

    private fun isPunctuation(cp: Int): Boolean {
        if (cp in 33..47 || cp in 58..64 || cp in 91..96 || cp in 123..126) return true
        return when (Character.getType(cp).toInt()) {
            Character.CONNECTOR_PUNCTUATION.toInt(),
            Character.DASH_PUNCTUATION.toInt(),
            Character.START_PUNCTUATION.toInt(),
            Character.END_PUNCTUATION.toInt(),
            Character.INITIAL_QUOTE_PUNCTUATION.toInt(),
            Character.FINAL_QUOTE_PUNCTUATION.toInt(),
            Character.OTHER_PUNCTUATION.toInt(),
            -> true
            else -> false
        }
    }

    private fun isCjk(cp: Int): Boolean =
        (cp in 0x4E00..0x9FFF) || (cp in 0x3400..0x4DBF) || (cp in 0xF900..0xFAFF) ||
            (cp in 0x20000..0x2A6DF) || (cp in 0x2A700..0x2B73F) || (cp in 0x2B740..0x2B81F)

    /** Greedy longest-match-first WordPiece; unrepresentable words become [UNK]. */
    internal fun wordPiece(word: String): List<String> {
        if (word.length > MAX_CHARS_PER_WORD) return listOf(UNK_TOKEN)
        val pieces = mutableListOf<String>()
        var start = 0
        while (start < word.length) {
            var end = word.length
            var match: String? = null
            while (start < end) {
                val candidate = (if (start > 0) CONTINUATION else "") + word.substring(start, end)
                if (vocab.containsKey(candidate)) {
                    match = candidate
                    break
                }
                end--
            }
            if (match == null) return listOf(UNK_TOKEN)
            pieces.add(match)
            start = end
        }
        return pieces
    }

    companion object {
        const val PAD = "[PAD]"
        const val UNK = "[UNK]"
        const val CLS = "[CLS]"
        const val SEP = "[SEP]"
        const val UNK_TOKEN = "[UNK]"
        const val CONTINUATION = "##"
        const val MAX_CHARS_PER_WORD = 100

        /** Parses a standard BERT vocab.txt (one token per line, index = line number). */
        fun fromVocabLines(lines: List<String>): WordPieceTokenizer {
            val vocab = HashMap<String, Int>(lines.size * 2)
            lines.forEachIndexed { index, token -> vocab.putIfAbsent(token, index) }
            return WordPieceTokenizer(vocab)
        }
    }
}
