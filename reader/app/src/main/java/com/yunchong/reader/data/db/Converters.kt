package com.yunchong.reader.data.db

import androidx.room.TypeConverter
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * IntArray ↔ BLOB（大端定长）。用于 `book_text.deleted_map`、`search_session.hits`。
 */
class Converters {

    @TypeConverter
    fun intArrayToBlob(value: IntArray?): ByteArray? {
        if (value == null) return null
        val buffer = ByteBuffer.allocate(value.size * 4).order(ByteOrder.BIG_ENDIAN)
        for (item in value) buffer.putInt(item)
        return buffer.array()
    }

    @TypeConverter
    fun blobToIntArray(value: ByteArray?): IntArray? {
        if (value == null) return null
        require(value.size % 4 == 0) { "IntArray BLOB 长度必须是 4 的倍数" }
        val buffer = ByteBuffer.wrap(value).order(ByteOrder.BIG_ENDIAN)
        return IntArray(value.size / 4) { buffer.int }
    }
}
