package com.example.myapplication.data.model

/** Bir dış kaynağın (GPS, ESP32, sunucu) bağlantı durumu. */
enum class ConnectionStatus {
    /** Kaynak kapalı ya da entegrasyonu henüz yapılmadı. */
    DISCONNECTED,

    /** Gerekli çalışma zamanı izni verilmedi. */
    NO_PERMISSION,

    /** Açık ama henüz veri gelmiyor (ör. GPS sinyali aranıyor, konum servisi kapalı). */
    SEARCHING,

    /** Gerçek veri geliyor. */
    CONNECTED,

    /** Gerçek değil; mock/demo veri üretiliyor. */
    DEMO,
}
