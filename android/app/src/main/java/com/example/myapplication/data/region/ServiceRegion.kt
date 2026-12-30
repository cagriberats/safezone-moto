package com.example.myapplication.data.region

import com.example.myapplication.data.model.GeoPoint
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min

/**
 * Uygulamanın hizmet bölgesi: Kocaeli il sınırı (assets/kocaeli.geojson).
 *
 * Veri: geoBoundaries (OpenStreetMap kaynaklı) gerçek il poligonu; yaklaşık bir kutu değil.
 * Poligon kıyı çizgisini izler (İzmit Körfezi ve Karadeniz dışarıda).
 * Kural sunucudakiyle (hazards/region.py) birebir aynı: sınırın en fazla [TOLERANCE_M] metre
 * dışındaki noktalar da kabul edilir (kıyı yollarında GPS sapması için).
 */
class ServiceRegion(
    val name: String,
    /** Her poligon: [dış halka, delik1, ...]; halka noktaları (boylam, enlem) çiftleri. */
    private val polygons: List<List<List<DoubleArray>>>,
) {
    val minLat: Double
    val maxLat: Double
    val minLon: Double
    val maxLon: Double

    init {
        val points = polygons.flatten().flatten()
        require(points.isNotEmpty()) { "Bölge poligonu boş" }
        minLon = points.minOf { it[0] }
        maxLon = points.maxOf { it[0] }
        minLat = points.minOf { it[1] }
        maxLat = points.maxOf { it[1] }
    }

    val center: GeoPoint get() = GeoPoint((minLat + maxLat) / 2, (minLon + maxLon) / 2)

    /** Harita çizimi için sınır çizgileri (her halka bir çizgi). */
    val outlines: List<List<GeoPoint>>
        get() = polygons.flatten().map { ring -> ring.map { GeoPoint(it[1], it[0]) } }

    fun contains(point: GeoPoint, toleranceMeters: Double = TOLERANCE_M): Boolean {
        val dLat = toleranceMeters / M_PER_DEG_LAT
        val dLon = toleranceMeters / (M_PER_DEG_LAT * cos(Math.toRadians((minLat + maxLat) / 2)))
        if (point.latitude !in (minLat - dLat)..(maxLat + dLat)) return false
        if (point.longitude !in (minLon - dLon)..(maxLon + dLon)) return false
        if (strictlyContains(point)) return true
        return toleranceMeters > 0 && distanceToBorderMeters(point) <= toleranceMeters
    }

    fun strictlyContains(point: GeoPoint): Boolean = polygons.any { poly ->
        inRing(point, poly.first()) && poly.drop(1).none { inRing(point, it) }
    }

    /** Sınır çizgisine en kısa uzaklık (metre, yerel düzlem yaklaşımı). */
    fun distanceToBorderMeters(point: GeoPoint): Double {
        val kx = M_PER_DEG_LAT * cos(Math.toRadians(point.latitude))
        val ky = M_PER_DEG_LAT
        var best = Double.MAX_VALUE
        for (ring in polygons.flatten()) {
            for (i in 0 until ring.size - 1) {
                val x1 = (ring[i][0] - point.longitude) * kx
                val y1 = (ring[i][1] - point.latitude) * ky
                val x2 = (ring[i + 1][0] - point.longitude) * kx
                val y2 = (ring[i + 1][1] - point.latitude) * ky
                best = min(best, segmentDistanceFromOrigin(x1, y1, x2, y2))
            }
        }
        return best
    }

    companion object {
        const val TOLERANCE_M = 100.0
        private const val M_PER_DEG_LAT = 111_320.0

        /** assets/kocaeli.geojson içeriğinden (FeatureCollection, Polygon/MultiPolygon). */
        fun fromGeoJson(text: String, name: String = "Kocaeli"): ServiceRegion {
            val root = Json.parseToJsonElement(text).jsonObject
            val polygons = mutableListOf<List<List<DoubleArray>>>()
            for (feature in root.getValue("features").jsonArray) {
                val geometry = feature.jsonObject.getValue("geometry").jsonObject
                val coordinates = geometry.getValue("coordinates").jsonArray
                val parts = when (geometry.getValue("type").jsonPrimitive.content) {
                    "MultiPolygon" -> coordinates.map { it.jsonArray }
                    "Polygon" -> listOf(coordinates)
                    else -> emptyList()
                }
                parts.forEach { polygons += it.toRings() }
            }
            return ServiceRegion(name, polygons)
        }

        private fun JsonArray.toRings(): List<List<DoubleArray>> = map { ring ->
            ring.jsonArray.map { c ->
                val pair = c.jsonArray
                doubleArrayOf(pair[0].jsonPrimitive.content.toDouble(), pair[1].jsonPrimitive.content.toDouble())
            }
        }

        /** Ray casting (çift-tek kuralı). */
        private fun inRing(p: GeoPoint, ring: List<DoubleArray>): Boolean {
            var inside = false
            var j = ring.size - 1
            for (i in ring.indices) {
                val xi = ring[i][0]
                val yi = ring[i][1]
                val xj = ring[j][0]
                val yj = ring[j][1]
                if ((yi > p.latitude) != (yj > p.latitude) &&
                    p.longitude < (xj - xi) * (p.latitude - yi) / (yj - yi) + xi
                ) {
                    inside = !inside
                }
                j = i
            }
            return inside
        }

        private fun segmentDistanceFromOrigin(x1: Double, y1: Double, x2: Double, y2: Double): Double {
            val dx = x2 - x1
            val dy = y2 - y1
            val len2 = dx * dx + dy * dy
            val t = if (len2 == 0.0) 0.0 else max(0.0, min(1.0, (-x1 * dx - y1 * dy) / len2))
            return hypot(x1 + t * dx, y1 + t * dy)
        }
    }
}
