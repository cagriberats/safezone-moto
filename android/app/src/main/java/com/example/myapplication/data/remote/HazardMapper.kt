package com.example.myapplication.data.remote

import com.example.myapplication.data.model.GeoPoint
import com.example.myapplication.data.model.Hazard
import com.example.myapplication.data.model.HazardSource
import com.example.myapplication.data.model.HazardType
import com.example.myapplication.data.model.NearbyHazard
import com.example.myapplication.data.model.NewHazard

/* DTO <-> uygulama modeli dönüşümleri. Sadece ağ katmanı kullanır. */

internal fun HazardType.toDto() = when (this) {
    HazardType.POTHOLE -> HazardTypeDto.POTHOLE
    HazardType.ROUGH_ROAD -> HazardTypeDto.ROUGH_ROAD
    HazardType.OTHER -> HazardTypeDto.OTHER
}

internal fun HazardTypeDto.toModel() = when (this) {
    HazardTypeDto.POTHOLE -> HazardType.POTHOLE
    HazardTypeDto.ROUGH_ROAD -> HazardType.ROUGH_ROAD
    HazardTypeDto.OTHER -> HazardType.OTHER
}

internal fun HazardSource.toDto() = when (this) {
    HazardSource.USER_REPORT -> HazardSourceDto.USER_REPORT
    HazardSource.MODEL_DETECTION -> HazardSourceDto.MODEL_DETECTION
    HazardSource.TEST -> HazardSourceDto.TEST
}

internal fun HazardSourceDto.toModel() = when (this) {
    HazardSourceDto.USER_REPORT -> HazardSource.USER_REPORT
    HazardSourceDto.MODEL_DETECTION -> HazardSource.MODEL_DETECTION
    HazardSourceDto.TEST -> HazardSource.TEST
}

internal fun NewHazard.toDto() = HazardCreateDto(
    latitude = location.latitude,
    longitude = location.longitude,
    speed = speedKmh,
    hazardType = type.toDto(),
    predictionScore = confidence,
    source = source.toDto(),
)

/** created_at okunamazsa IllegalArgumentException → ApiError.InvalidResponse. */
internal fun HazardDto.toModel() = Hazard(
    id = id,
    type = hazardType.toModel(),
    source = source.toModel(),
    timestampMillis = IsoTimestamp.parseMillis(createdAt),
    location = GeoPoint(latitude, longitude),
    speedKmh = speed,
    confidence = predictionScore,
)

internal fun NearbyHazardDto.toModel() = NearbyHazard(
    hazard = Hazard(
        id = id,
        type = hazardType.toModel(),
        source = source.toModel(),
        timestampMillis = IsoTimestamp.parseMillis(createdAt),
        location = GeoPoint(latitude, longitude),
        speedKmh = speed,
        confidence = predictionScore,
    ),
    distanceMeters = distanceM,
)
