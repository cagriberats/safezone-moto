package com.example.myapplication.data.remote

import java.util.Calendar
import java.util.TimeZone

/**
 * Sunucunun created_at değerini (ör. "2026-12-07T20:16:58.618641Z") epoch milisaniyeye çevirir.
 * java.time minSdk 24'te yok (API 26+), bu yüzden küçük bir ayrıştırıcı.
 * Saat dilimi yoksa UTC kabul edilir (sunucu her zaman UTC yazar).
 */
internal object IsoTimestamp {
    private val PATTERN = Regex(
        """^(\d{4})-(\d{2})-(\d{2})[T ](\d{2}):(\d{2}):(\d{2})(?:\.(\d{1,9}))?(Z|[+-]\d{2}:?\d{2})?$""",
    )

    fun parseMillis(text: String): Long {
        val m = PATTERN.matchEntire(text.trim())
            ?: throw IllegalArgumentException("Geçersiz zaman: $text")
        val g = m.groupValues
        val calendar = Calendar.getInstance(TimeZone.getTimeZone("UTC")).apply {
            clear()
            set(g[1].toInt(), g[2].toInt() - 1, g[3].toInt(), g[4].toInt(), g[5].toInt(), g[6].toInt())
        }
        val millis = g[7].padEnd(3, '0').take(3).ifEmpty { "0" }.toLong()
        val offsetMillis = when (val zone = g[8]) {
            "", "Z" -> 0L
            else -> {
                val sign = if (zone[0] == '-') -1 else 1
                val digits = zone.substring(1).replace(":", "")
                sign * (digits.take(2).toLong() * 60 + digits.drop(2).toLong()) * 60_000L
            }
        }
        return calendar.timeInMillis + millis - offsetMillis
    }
}
