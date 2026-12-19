package com.yunchong.reader.core.encoding

import org.junit.Assert.assertEquals
import org.junit.Test
import java.nio.charset.Charset

class EncodingDetectorTest {

    private fun bytesOf(text: String, charset: String): ByteArray =
        text.toByteArray(Charset.forName(charset))

    private fun bytesOf(text: String, charset: Charset): ByteArray =
        text.toByteArray(charset)

    // ---------------------------------------------------------------- BOM

    @Test
    fun `detects utf8 bom and skips 3 bytes`() {
        val bom = byteArrayOf(0xEF.toByte(), 0xBB.toByte(), 0xBF.toByte())
        val guess = EncodingDetector.detect(bom + "中文测试".toByteArray(Charsets.UTF_8))
        assertEquals(TextCharset.UTF_8, guess.charset)
        assertEquals(3, guess.bomLength)
    }

    @Test
    fun `detects utf16le bom and skips 2 bytes`() {
        val guess = EncodingDetector.detect(
            byteArrayOf(0xFF.toByte(), 0xFE.toByte(), 0x2D, 0x4E)
        )
        assertEquals(TextCharset.UTF_16LE, guess.charset)
        assertEquals(2, guess.bomLength)
    }

    @Test
    fun `detects utf16be bom and skips 2 bytes`() {
        val guess = EncodingDetector.detect(
            byteArrayOf(0xFE.toByte(), 0xFF.toByte(), 0x4E, 0x2D)
        )
        assertEquals(TextCharset.UTF_16BE, guess.charset)
        assertEquals(2, guess.bomLength)
    }

    // ------------------------------------------------------------ 单字节

    @Test
    fun `detects ascii`() {
        val guess = EncodingDetector.detect("hello world\nsecond line".toByteArray(Charsets.US_ASCII))
        assertEquals(TextCharset.ASCII, guess.charset)
        assertEquals(0, guess.bomLength)
    }

    // -------------------------------------------------------------- UTF-8

    @Test
    fun `detects plain utf8 chinese`() {
        val guess = EncodingDetector.detect("第一章 初入江湖，他推开门。".toByteArray(Charsets.UTF_8))
        assertEquals(TextCharset.UTF_8, guess.charset)
        assertEquals(0, guess.bomLength)
    }

    @Test
    fun `detects utf8 with ascii prefix`() {
        val text = "Chapter 1: The Beginning\n第一章 初入江湖\n他推开门。"
        val guess = EncodingDetector.detect(text.toByteArray(Charsets.UTF_8))
        assertEquals(TextCharset.UTF_8, guess.charset)
    }

    // ------------------------------------------------------- GB2312 / BIG5

    @Test
    fun `detects gb2312 chinese`() {
        val text = "第一章 初入江湖，他推开门，看见院子里站着一个人。"
        val guess = EncodingDetector.detect(bytesOf(text, "GB2312"))
        assertEquals(TextCharset.GB2312, guess.charset)
    }

    @Test
    fun `detects big5 chinese`() {
        val text = "第一章 初入江湖，他推開門，看見院子裡站著一個人。"
        val guess = EncodingDetector.detect(bytesOf(text, "BIG5"))
        assertEquals(TextCharset.BIG5, guess.charset)
    }

    @Test
    fun `ascii head then gb2312 body`() {
        val head = "Chapter 1\n".toByteArray(Charsets.US_ASCII)
        val body = bytesOf("这是正文内容，用来测试延伸扫描。", "GB2312")
        val guess = EncodingDetector.detect(head + body)
        assertEquals(TextCharset.GB2312, guess.charset)
    }

    // ------------------------------------------------------------ 边界

    @Test
    fun `empty input falls back to utf8`() {
        val guess = EncodingDetector.detect(ByteArray(0))
        assertEquals(TextCharset.UTF_8, guess.charset)
    }

    @Test
    fun `respects explicit length shorter than array`() {
        val full = "hello world".toByteArray(Charsets.US_ASCII) +
            bytesOf("中文", "GB2312")
        // 只探测前 5 字节：纯 ASCII
        val guess = EncodingDetector.detect(full, 5)
        assertEquals(TextCharset.ASCII, guess.charset)
    }
}
