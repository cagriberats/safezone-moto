package com.example.myapplication.data.repository

import com.example.myapplication.data.model.ConnectionStatus
import com.example.myapplication.data.model.GeoPoint
import kotlinx.coroutines.flow.StateFlow

/**
 * Konum ve hız kaynağı.
 *
 * Birden çok ekran aynı anda konum isteyebilir (ör. sürüş + harita). Her biri kendi
 * [client] adıyla [start]/[stop] çağırır; son istemci durunca GPS kapanır.
 */
interface LocationRepository {
    val status: StateFlow<ConnectionStatus>

    /** Son bilinen konum; yoksa null. */
    val location: StateFlow<GeoPoint?>

    /** km/sa. Cihaz hız bilgisi vermiyorsa null (sahte değer üretilmez). */
    val speedKmh: StateFlow<Float?>

    fun start(client: String)
    fun stop(client: String)

    /** İzin sonradan verildiyse güncellemeleri yeniden başlatmayı dener. */
    fun retry()
}
