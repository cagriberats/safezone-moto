package com.example.myapplication

import com.example.myapplication.data.model.GeoPoint
import com.example.myapplication.data.model.HazardSource
import com.example.myapplication.data.model.HazardType
import com.example.myapplication.data.model.NewHazard
import com.example.myapplication.data.remote.ApiError
import com.example.myapplication.data.remote.ApiResult
import com.example.myapplication.data.ride.MarkEvent
import com.example.myapplication.data.ride.RideMarks
import com.example.myapplication.data.voice.CommandCounter
import com.example.myapplication.data.voice.VoiceCommandListener
import com.example.myapplication.data.voice.VoiceStatus
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RideMarksTest {
    private class FakeVoice : VoiceCommandListener {
        override val status = MutableStateFlow(VoiceStatus.OFF)
        var command: (() -> Unit)? = null
        override fun start(onCommand: () -> Unit) { command = onCommand }
        override fun stop() { command = null }
        fun say() = command?.invoke()
    }

    private val izmit = GeoPoint(40.7654, 29.9408)
    private val voice = FakeVoice()
    private var here: GeoPoint? = izmit
    private var inRegion = true
    private var serverUp = true
    private var saved: String? = null
    private val sent = mutableListOf<NewHazard>()

    private fun rideMarks() = RideMarks(
        scope = CoroutineScope(Dispatchers.Unconfined),
        voice = voice,
        location = { here },
        speedKmh = { 40f },
        inRegion = { inRegion },
        create = { if (serverUp) { sent += it; ApiResult.Success(Unit) } else ApiResult.Failure(ApiError.Unreachable) },
        saved = saved,
        save = { saved = it },
        now = { 1_000L },
    )

    @Test
    fun counter_countsEachCommandOnceWhileTextGrows() {
        val c = CommandCounter()
        assertEquals(0, c.onText(listOf("bil")))
        assertEquals(1, c.onText(listOf("Bildir")))
        assertEquals(0, c.onText(listOf("bildir burada")))
        assertEquals(1, c.onText(listOf("bildir burada bildir")))
        assertEquals(0, c.onText(listOf("bildir burada bildir")))
        c.newSession()
        assertEquals(1, c.onText(listOf("bir dil", "BİLDİR!")))
    }

    @Test
    fun counter_ignoresOtherWords() {
        val c = CommandCounter()
        assertEquals(0, c.onText(listOf("bildirim geldi", "bildiri", "bildirdim")))
        assertEquals(0, c.onText(emptyList()))
    }

    @Test
    fun marksAreAskedOneByOneAfterRideAndSavedWithChosenType() {
        val r = rideMarks()
        r.startRide()
        voice.say()
        here = GeoPoint(40.77, 29.95)
        voice.say()
        assertEquals(2, r.state.value.marks.size)
        assertNull("sürüşte soru sorulmaz", r.state.value.question)
        r.stopRide()
        assertNull("sürüş bitince mikrofon kapanır", voice.command)

        r.answer(r.state.value.question!!, HazardType.POTHOLE)
        r.answer(r.state.value.question!!, HazardType.OTHER)
        assertNull(r.state.value.question)
        assertEquals(listOf(HazardType.POTHOLE, HazardType.OTHER), sent.map { it.type })
        assertEquals(izmit, sent[0].location)
        assertEquals(GeoPoint(40.77, 29.95), sent[1].location)
        assertTrue(sent.all { it.source == HazardSource.USER_REPORT })
    }

    @Test
    fun noMarkWithoutLocationOrOutsideRegion() {
        val r = rideMarks()
        r.startRide()
        here = null
        voice.say()
        assertTrue(r.state.value.lastEvent is MarkEvent.NoLocation)
        here = izmit
        inRegion = false
        voice.say()
        assertTrue(r.state.value.lastEvent is MarkEvent.OutsideRegion)
        assertTrue(r.state.value.marks.isEmpty())
    }

    @Test
    fun failedSaveKeepsMarkAndSurvivesRestart() {
        val r = rideMarks()
        r.startRide()
        voice.say()
        r.stopRide()
        serverUp = false
        r.answer(r.state.value.question!!, HazardType.POTHOLE)
        assertEquals(ApiError.Unreachable, r.state.value.error)
        assertNotNull(r.state.value.question)
        r.postpone()
        assertNull(r.state.value.question)

        serverUp = true
        val reopened = rideMarks()
        reopened.answer(reopened.state.value.question!!, HazardType.OTHER)
        assertEquals(1, sent.size)
        assertTrue(rideMarks().state.value.marks.isEmpty())
    }

    @Test
    fun listeningPausesInBackgroundOnlyDuringRide() {
        val r = rideMarks()
        r.setAppVisible(false)
        r.setAppVisible(true)
        assertNull(voice.command)
        r.startRide()
        r.setAppVisible(false)
        assertNull(voice.command)
        r.setAppVisible(true)
        assertNotNull(voice.command)
    }
}
