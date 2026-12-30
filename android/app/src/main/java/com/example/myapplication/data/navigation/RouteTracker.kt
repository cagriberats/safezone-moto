package com.example.myapplication.data.navigation

import com.example.myapplication.data.model.GeoPoint
import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot

/**
 * Sürüş sırasında konumu rota çizgisine oturtur: nerede olduğumuz, ne kadar kaldığı, yoldan çıkıp çıkmadığımız.
 * Android'e bağımlı değildir (birim testi için).
 */
class RouteTracker(private val route: Route) {

    data class Progress(val remaining: RouteRemaining, val offRoute: Boolean, val arrived: Boolean)

    // Rota birkaç on km: yerel düzlem (metre) yeterince doğru.
    private val kx = M_PER_DEG * cos(Math.toRadians(route.points.first().latitude))
    private val xs = DoubleArray(route.points.size) { route.points[it].longitude * kx }
    private val ys = DoubleArray(route.points.size) { route.points[it].latitude * M_PER_DEG }
    private val along = DoubleArray(route.points.size).also { a ->
        for (i in 1 until a.size) a[i] = a[i - 1] + hypot(xs[i] - xs[i - 1], ys[i] - ys[i - 1])
    }
    private val total = along.last()

    private var position = 0.0
    private var offCount = 0

    fun update(point: GeoPoint): Progress {
        // Önce bulunduğumuz yerin yakınına bak: rota kendi üstünden geçiyorsa ileriye/geriye sıçramasın.
        val near = project(point, position - LOOK_BACK_M, position + LOOK_AHEAD_M)
        val best = near.takeIf { it.distance <= OFF_ROUTE_M } ?: project(point, 0.0, total)
        if (best.distance <= OFF_ROUTE_M) {
            position = best.along
            offCount = 0
        } else {
            // Rotadan çok uzaksa beklemeye gerek yok.
            offCount = if (best.distance > CLEARLY_OFF_M) OFF_ROUTE_FIXES else offCount + 1
        }
        val left = (total - position).coerceAtLeast(0.0)
        val share = if (total > 0) left / total else 0.0
        // Sunucunun mesafesiyle bizim düzlem hesabımız arasındaki küçük farkı ölçekle.
        val done = route.distanceM * (1 - share)
        return Progress(
            remaining = RouteRemaining(
                distanceM = route.distanceM * share,
                durationS = route.durationS * share,
                hazards = route.hazardOffsetsM.count { it > done },
            ),
            // Tek bir hatalı GPS noktası yeniden hesap başlatmasın.
            offRoute = offCount >= OFF_ROUTE_FIXES,
            arrived = offCount == 0 && left <= ARRIVAL_M,
        )
    }

    private class Projection(val distance: Double, val along: Double)

    private fun project(p: GeoPoint, from: Double, to: Double): Projection {
        val x = p.longitude * kx
        val y = p.latitude * M_PER_DEG
        var best = Projection(Double.MAX_VALUE, position)
        for (i in 0 until xs.size - 1) {
            if (along[i + 1] < from || along[i] > to) continue
            val dx = xs[i + 1] - xs[i]
            val dy = ys[i + 1] - ys[i]
            val len2 = dx * dx + dy * dy
            val length = along[i + 1] - along[i]
            // Parçanın sadece [from, to] aralığındaki kısmı aday.
            val lo = if (length > 0) ((from - along[i]) / length).coerceIn(0.0, 1.0) else 0.0
            val hi = if (length > 0) ((to - along[i]) / length).coerceIn(lo, 1.0) else 0.0
            val t = if (len2 == 0.0) 0.0 else (((x - xs[i]) * dx + (y - ys[i]) * dy) / len2).coerceIn(lo, hi)
            val d = hypot(x - (xs[i] + t * dx), y - (ys[i] + t * dy))
            if (d < best.distance) best = Projection(d, along[i] + t * (along[i + 1] - along[i]))
        }
        return best
    }

    companion object {
        private const val M_PER_DEG = 111_320.0
        const val OFF_ROUTE_M = 40.0
        const val CLEARLY_OFF_M = 100.0
        const val OFF_ROUTE_FIXES = 3
        const val ARRIVAL_M = 25.0
        private const val LOOK_BACK_M = 60.0
        private const val LOOK_AHEAD_M = 400.0

        /** a'dan b'ye yön: derece, kuzey = 0, saat yönünde. */
        fun bearing(a: GeoPoint, b: GeoPoint): Double {
            val dx = (b.longitude - a.longitude) * cos(Math.toRadians(a.latitude))
            val dy = b.latitude - a.latitude
            return (atan2(dx, dy) * 180 / PI + 360) % 360
        }
    }
}
