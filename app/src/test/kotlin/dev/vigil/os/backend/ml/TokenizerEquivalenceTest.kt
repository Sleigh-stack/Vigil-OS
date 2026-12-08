package dev.vigil.os.backend.ml

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Validates the Kotlin WordPiece tokenizer against ground truth produced by
 * the Hugging Face tokenizer the classifier was trained with (same vocab).
 * If these drift, on-device inference quality would silently degrade.
 */
class TokenizerEquivalenceTest {

    private val tokenizer = vocabLines().let(WordPieceTokenizer::fromVocabLines)

    private fun vocabLines(): List<String> {
        // JVM unit tests run with the module dir as working directory; assets
        // are not on the test classpath, so load the vocab from source tree.
        val candidates = listOf(
            File("src/main/assets/model/vocab.txt"),
            File("app/src/main/assets/model/vocab.txt"),
        )
        val file = candidates.firstOrNull { it.exists() }
            ?: error("vocab.txt not found in any of: $candidates")
        return file.readLines(Charsets.UTF_8)
    }

    @Test
    fun `special tokens match training vocabulary indices`() {
        assertEquals(0, tokenizer.padId)
        assertEquals(100, tokenizer.unkId)
        assertEquals(101, tokenizer.clsId)
        assertEquals(102, tokenizer.sepId)
    }

    @Test
    fun `encodes exactly like the training tokenizer`() {
        // Ground truth from AutoTokenizer (same vocab), max_length=96:
        // [CLS] your account has been locked . verify your banking details immediately ! [SEP] PAD...
        val enc = tokenizer.encode("Your account has been locked. Verify your banking details immediately!", 96)
        val expected = intArrayOf(
            101, 2115, 4070, 2038, 2042, 5299, 1012, 20410, 2115, 8169, 4751, 3202, 999, 102,
        )
        assertArrayEquals(expected, enc.inputIds.copyOf(expected.size))
        // Attention mask covers exactly the real tokens, then padding.
        assertEquals(expected.size, enc.attentionMask.count { it == 1 })
        assertEquals(0, enc.attentionMask[expected.size])
        assertEquals(0, enc.inputIds[expected.size])
    }

    @Test
    fun `urls and punctuation split like bert basic tokenization`() {
        // http://secure-verify.top -> http : / / secure - verify . top (9 pieces)
        val enc = tokenizer.encode("http://secure-verify.top", 96)
        // [CLS] + 9 + [SEP] = 11 real token positions.
        assertEquals(11, enc.attentionMask.count { it == 1 })
    }

    @Test
    fun `emoji become unk and accents fold like the training tokenizer`() {
        // Ground truth ids from AutoTokenizer on the same vocab:
        // [CLS] hey lunch tomorrow ? [UNK] cafe [SEP]
        val enc = tokenizer.encode("hey lunch tomorrow? 🎉 café", 96)
        val expected = intArrayOf(101, 4931, 6265, 4826, 1029, 100, 7668, 102)
        assertArrayEquals(expected, enc.inputIds.copyOf(expected.size))
        assertEquals(expected.size, enc.attentionMask.count { it == 1 })
    }

    @Test
    fun `wordpiece segmentation and unk fallback match the reference algorithm`() {
        // Synthetic vocab: "walking" must segment greedily, "swim" cannot be
        // represented and must collapse to [UNK] (single ASCII letters are all
        // in the real BERT vocab, hence the synthetic one).
        val lines = listOf("[PAD]", "[UNK]", "[CLS]", "[SEP]", "walk", "##ing")
        val tiny = WordPieceTokenizer.fromVocabLines(lines)
        fun decode(id: Int) = lines[id]

        val walk = tiny.encode("walking", 16)
        assertEquals(listOf("[CLS]", "walk", "##ing", "[SEP]"), walk.inputIds.take(4).map(::decode))

        val unknown = tiny.encode("swim", 16)
        assertEquals(listOf("[CLS]", "[UNK]", "[SEP]"), unknown.inputIds.take(3).map(::decode))
    }

    @Test
    fun `long text is truncated to max length with final SEP`() {
        val enc = tokenizer.encode("word ".repeat(500), 96)
        assertEquals(96, enc.inputIds.size)
        assertEquals(96, enc.attentionMask.count { it == 1 })
        assertEquals(tokenizer.sepId, enc.inputIds[95])
        assertEquals(tokenizer.clsId, enc.inputIds[0])
    }

    @Test
    fun `token type ids are all zero and padding uses PAD id`() {
        val enc = tokenizer.encode("hi", 32)
        assertArrayEquals(IntArray(32), enc.tokenTypeIds)
        assertEquals(tokenizer.padId, enc.inputIds[31])
        assertEquals(0, enc.attentionMask[31])
    }
}
