package com.example.myapplication

import com.example.myapplication.data.model.GeoPoint
import com.example.myapplication.data.navigation.Route
import com.example.myapplication.data.navigation.RouteTracker
import com.example.myapplication.data.remote.ApiClient
import com.example.myapplication.data.remote.LatLonDto
import com.example.myapplication.data.remote.RouteRequestDto
import com.example.myapplication.data.remote.RouteResponseDto
import com.example.myapplication.data.remote.toModel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RouteTrackerTest {
    // Doğuya ~1 km, sonra kuzeye ~1 km.
    private val a = GeoPoint(40.76, 29.94)
    private val b = GeoPoint(40.76, 29.94 + 1000 / 84_317.0)
    private val c = GeoPoint(40.76 + 1000 / 111_320.0, b.longitude)
    private val route = Route(listOf(a, b, c), 2000.0, 200.0, listOf(300.0, 1500.0), toll = false)

    private fun between(p: GeoPoint, q: GeoPoint, t: Double) =
        GeoPoint(p.latitude + t * (q.latitude - p.latitude), p.longitude + t * (q.longitude - p.longitude))

    private fun north(p: GeoPoint, m: Double) = GeoPoint(p.latitude + m / 111_320.0, p.longitude)

    @Test
    fun remainingShrinksAndPassedHazardsAreDropped() {
        val t = RouteTracker(route)
        val start = t.update(a)
        assertEquals(2000.0, start.remaining.distanceM, 5.0)
        assertEquals(2, start.remaining.hazards)
        val mid = t.update(between(a, b, 0.4))
        assertEquals(1600.0, mid.remaining.distanceM, 5.0)
        assertEquals(160.0, mid.remaining.durationS, 1.0)
        assertEquals(1, mid.remaining.hazards)
        assertFalse(mid.arrived)
        t.update(between(b, c, 0.6))
        assertEquals(0, t.update(between(b, c, 0.6)).remaining.hazards)
        assertTrue(t.update(c).arrived)
    }

    @Test
    fun smallGpsErrorIsNotOffRouteButLeavingIs() {
        val t = RouteTracker(route)
        repeat(5) { assertFalse(t.update(north(between(a, b, 0.1 * it), 20.0)).offRoute) }
        val p = between(a, b, 0.5)
        assertFalse(t.update(north(p, 60.0)).offRoute)
        assertFalse(t.update(north(p, 70.0)).offRoute)
        assertTrue(t.update(north(p, 80.0)).offRoute)
        assertFalse(t.update(p).offRoute) // yola dönünce sıfırlanır
        assertTrue(t.update(north(p, 300.0)).offRoute) // çok uzak: hemen
    }

    @Test
    fun routeThatReturnsDoesNotJumpToTheEnd() {
        // Gidip aynı yoldan dönen rota: başlangıçta varış noktasının da yanındayız.
        val back = Route(listOf(a, b, a), 2000.0, 200.0, emptyList(), false)
        val t = RouteTracker(back)
        assertFalse(t.update(a).arrived)
        assertEquals(1800.0, t.update(between(a, b, 0.2)).remaining.distanceM, 5.0)
        for (i in 3..10) t.update(between(a, b, i / 10.0))
        for (i in 1..5) t.update(between(b, a, i / 10.0))
        assertEquals(400.0, t.update(between(b, a, 0.6)).remaining.distanceM, 5.0)
    }

    @Test
    fun bearingIsClockwiseFromNorth() {
        assertEquals(90.0, RouteTracker.bearing(a, b), 0.5)
        assertEquals(0.0, RouteTracker.bearing(b, c), 0.5)
        assertEquals(270.0, RouteTracker.bearing(b, a), 0.5)
    }

    @Test
    fun jsonMatchesServer() {
        val body = """{"fastest":{"distance_m":120.5,"duration_s":14.0,"hazard_count":1,"hazard_ids":[7],""" +
            """"hazard_offsets_m":[60.2],"toll":false,"geometry":[[40.76,29.94],[40.761,29.94]]},""" +
            """"safest":{"distance_m":150.0,"duration_s":17.0,"hazard_count":0,"hazard_ids":[],"hazard_offsets_m":[],""" +
            """"toll":false,"geometry":[[40.76,29.94],[40.761,29.94]]},"same":false,"max_detour_pct":30.0}"""
        val plan = ApiClient.json.decodeFromString<RouteResponseDto>(body).toModel()
        assertEquals(1, plan.fastest.hazardCount)
        assertEquals(GeoPoint(40.761, 29.94), plan.safest.points.last())
        val request = ApiClient.json.encodeToString(
            RouteRequestDto.serializer(), RouteRequestDto(LatLonDto(1.0, 2.0), LatLonDto(3.0, 4.0)),
        )
        assertFalse(request.contains("heading"))
    }
}
