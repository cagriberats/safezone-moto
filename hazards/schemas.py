"""İstek / yanıt modelleri ve doğrulama kuralları."""

from datetime import datetime
from enum import Enum
from typing import Optional

from pydantic import BaseModel, ConfigDict, Field, model_validator

from hazards.region import REGION_NAME, TOLERANCE_M, is_in_region


class HazardType(str, Enum):
    """Android uygulamasındaki HazardType ile aynı değerler."""

    POTHOLE = "pothole"
    ROUGH_ROAD = "rough_road"
    OTHER = "other"


class HazardSource(str, Enum):
    """Kaydın nereden geldiği. Tüm kaynaklar aynı tabloya yazılır."""

    USER_REPORT = "user_report"          # Kullanıcının uygulamadan bildirdiği
    MODEL_DETECTION = "model_detection"  # XGBoost /predict sonucu
    TEST = "test"                        # Geliştirme / deneme verisi


class HazardCreate(BaseModel):
    """POST /hazards gövdesi."""

    # Bilinmeyen alanlar reddedilir; "41.0" gibi metinler sayıya çevrilmez (strict).
    model_config = ConfigDict(
        extra="forbid",
        json_schema_extra={
            "examples": [
                {
                    "latitude": 40.765400,
                    "longitude": 29.940800,
                    "speed": 37.5,
                    "hazard_type": "pothole",
                    "prediction_score": 0.91,
                    "source": "model_detection",
                }
            ]
        },
    )

    latitude: float = Field(ge=-90, le=90, strict=True, allow_inf_nan=False, description="Enlem (WGS84)")
    longitude: float = Field(ge=-180, le=180, strict=True, allow_inf_nan=False, description="Boylam (WGS84)")
    speed: Optional[float] = Field(
        default=None, ge=0, le=300, strict=True, allow_inf_nan=False,
        description="Tespit anındaki hız, km/sa. Bilinmiyorsa gönderilmez.",
    )
    hazard_type: HazardType
    prediction_score: Optional[float] = Field(
        default=None, ge=0, le=1, strict=True, allow_inf_nan=False,
        description="Model güven skoru, 0..1. (/predict 'confidence' değeri 0..100 döner: 100'e bölünerek gönderilir.)",
    )
    source: HazardSource

    @model_validator(mode="after")
    def check_consistency(self) -> "HazardCreate":
        # (0, 0) "Null Island": GPS henüz konum bulamadığında sık görülen hatalı değer.
        if self.latitude == 0 and self.longitude == 0:
            raise ValueError("Geçersiz koordinat (0, 0): GPS konumu henüz alınmamış olabilir.")
        # Hizmet bölgesi: sadece Kocaeli il sınırı içi (+ kıyı/GPS toleransı). Bkz. hazards/region.py
        if not is_in_region(self.latitude, self.longitude):
            raise ValueError(
                f"Koordinat {REGION_NAME} il sınırı dışında ({self.latitude}, {self.longitude}). "
                f"Şimdilik sadece {REGION_NAME} içindeki tehlikeler kaydedilir (sınıra {TOLERANCE_M:.0f} m tolerans)."
            )
        if self.source == HazardSource.MODEL_DETECTION and self.prediction_score is None:
            raise ValueError("source='model_detection' kayıtlarında prediction_score zorunludur.")
        return self


class HazardOut(BaseModel):
    """Veritabanındaki bir tehlike kaydı."""

    id: int
    latitude: float
    longitude: float
    speed: Optional[float]
    hazard_type: HazardType
    prediction_score: Optional[float]
    created_at: datetime = Field(description="Sunucunun kaydettiği zaman (UTC, ISO 8601)")
    source: HazardSource
    cluster_id: Optional[int] = Field(
        default=None,
        description="İleride aynı noktadaki tekrarlı tespitleri gruplamak için. Şimdilik hep null.",
    )


class HazardListResponse(BaseModel):
    total: int = Field(description="Filtreye uyan toplam kayıt sayısı")
    count: int = Field(description="Bu yanıttaki kayıt sayısı")
    items: list[HazardOut]


class NearbyHazard(HazardOut):
    distance_m: float = Field(description="Sorgu noktasına uzaklık (metre)")


class NearbyHazardResponse(BaseModel):
    latitude: float
    longitude: float
    radius_m: float
    count: int
    items: list[NearbyHazard] = Field(description="Yakından uzağa sıralı")
