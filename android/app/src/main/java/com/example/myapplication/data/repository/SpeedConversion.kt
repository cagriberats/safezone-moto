package com.example.myapplication.data.repository

/** m/s → km/sa çarpanı. */
const val MPS_TO_KMH = 3.6f

/**
 * Location.speed (m/s) değerini km/sa'e çevirir.
 * Cihaz hız vermiyorsa ya da değer geçersizse (negatif, NaN, sonsuz) null döner:
 * ekranda sahte bir hız yerine "--" gösterilir.
 */
fun speedKmhOrNull(hasSpeed: Boolean, speedMps: Float): Float? {
    if (!hasSpeed || speedMps.isNaN() || speedMps.isInfinite() || speedMps < 0f) return null
    return speedMps * MPS_TO_KMH
}
