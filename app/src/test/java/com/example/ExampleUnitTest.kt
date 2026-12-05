package com.example

import com.example.ai.LocalLlmEngine
import com.example.ai.ModelDownloadManager
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.io.RandomAccessFile

class ExampleUnitTest {

    @Test
    fun `system prompt enforces Hindi-speaking offline assistant rules`() {
        val prompt = LocalLlmEngine.HINDI_SYSTEM_PROMPT
        assertTrue(prompt.contains("S AI Assistant"))
        assertTrue(prompt.contains("हिंदी"))
        assertTrue(prompt.contains("उर्दू"))
        assertTrue(prompt.contains("इंटरनेट"))
    }

    @Test
    fun `model constants match Qwen2_5 0_5B Q3_K_M specification`() {
        assertEquals("Qwen2.5-0.5B-Instruct-Q3_K_M.gguf", ModelDownloadManager.MODEL_FILE_NAME)
        assertTrue(ModelDownloadManager.MODEL_URL.contains("second-state/Qwen2.5-0.5B-Instruct-GGUF"))
        assertTrue(ModelDownloadManager.EXPECTED_MODEL_BYTES > 350_000_000L)
    }

    @Test
    fun `gguf header check distinguishes valid and invalid files`() {
        val tempDir = kotlin.io.path.createTempDirectory("gguf_test").toFile()
        try {
            val bad = File(tempDir, "bad.gguf").apply { writeText("HTML error page") }
            val magicOnly = File(tempDir, "small.gguf").apply {
                writeBytes(byteArrayOf('G'.code.toByte(), 'G'.code.toByte(), 'U'.code.toByte(), 'F'.code.toByte()))
            }
            val valid = File(tempDir, "good.gguf")
            RandomAccessFile(valid, "rw").use { raf ->
                raf.write(byteArrayOf('G'.code.toByte(), 'G'.code.toByte(), 'U'.code.toByte(), 'F'.code.toByte()))
                raf.setLength(55L * 1024L * 1024L)
            }

            assertFalse(hasGgufMagicAndMinSize(bad))
            assertFalse(hasGgufMagicAndMinSize(magicOnly))
            assertTrue(hasGgufMagicAndMinSize(valid))
        } finally {
            tempDir.deleteRecursively()
        }
    }

    private fun hasGgufMagicAndMinSize(file: File): Boolean {
        if (!file.exists() || file.length() < 50L * 1024L * 1024L) return false
        val header = file.inputStream().use { s ->
            ByteArray(4).also { buf -> s.read(buf) }
        }
        return header[0] == 'G'.code.toByte() &&
            header[1] == 'G'.code.toByte() &&
            header[2] == 'U'.code.toByte() &&
            header[3] == 'F'.code.toByte()
    }
}
