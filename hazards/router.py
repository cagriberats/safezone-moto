"""/hazards endpoint'leri."""

from typing import Annotated, Optional

from fastapi import APIRouter, Body, Query, status

from hazards import repository
from hazards.schemas import (
    HazardCreate,
    HazardListResponse,
    HazardOut,
    HazardSource,
    HazardType,
    NearbyHazardResponse,
)

router = APIRouter(prefix="/hazards", tags=["hazards"])

CREATE_EXAMPLES = {
    "model_detection": {
        "summary": "XGBoost tespiti (çukur)",
        "description": "/predict sonucu ROAD_ANOMALY ise GPS konumuyla kaydedilir. "
                       "confidence 91.2 → prediction_score 0.912",
        "value": {
            "latitude": 40.765400,
            "longitude": 29.940800,
            "speed": 37.5,
            "hazard_type": "pothole",
            "prediction_score": 0.912,
            "source": "model_detection",
        },
    },
    "user_report": {
        "summary": "Kullanıcı bildirimi (bozuk yol)",
        "description": "Uygulamadaki Bildir ekranından; skor ve hız gönderilmeyebilir.",
        "value": {
            "latitude": 40.802700,
            "longitude": 29.430700,
            "hazard_type": "rough_road",
            "source": "user_report",
        },
    },
}


@router.post(
    "",
    response_model=HazardOut,
    status_code=status.HTTP_201_CREATED,
    summary="Tehlike kaydet",
    responses={422: {"description": "Doğrulama hatası (ör. Kocaeli dışı koordinat, enlem 90'dan büyük, bilinmeyen tür, metin olarak sayı)"}},
)
def create_hazard(
    hazard: Annotated[HazardCreate, Body(openapi_examples=CREATE_EXAMPLES)],
) -> dict:
    """
    Yeni bir tehlikeyi veritabanına kaydeder. `created_at` ve `id` sunucu tarafından atanır.
    Sadece Kocaeli il sınırı içindeki koordinatlar kabul edilir (sınıra 100 m tolerans); dışındakiler 422 ile reddedilir.

    Örnek:
    ```
    curl -X POST http://127.0.0.1:8000/hazards -H "Content-Type: application/json" \\
      -d '{"latitude": 40.765400, "longitude": 29.940800, "speed": 37.5,
           "hazard_type": "pothole", "prediction_score": 0.912, "source": "model_detection"}'
    ```
    """
    return repository.create_hazard(hazard)


@router.get("", response_model=HazardListResponse, summary="Tehlikeleri listele")
def list_hazards(
    limit: Annotated[int, Query(ge=1, le=500, description="En fazla kaç kayıt")] = 100,
    offset: Annotated[int, Query(ge=0, description="Sayfalama için atlanacak kayıt")] = 0,
    hazard_type: Annotated[Optional[HazardType], Query(description="Türe göre filtre")] = None,
    source: Annotated[Optional[HazardSource], Query(description="Kaynağa göre filtre")] = None,
) -> dict:
    """
    Kayıtlı tehlikeler, en yeni önce. Kocaeli dışındaki eski kayıtlar listelenmez (veritabanında durur).

    Örnek: `GET /hazards?limit=20&hazard_type=pothole`
    """
    items, total = repository.list_hazards(limit, offset, hazard_type, source)
    return {"total": total, "count": len(items), "items": items}


@router.get("/nearby", response_model=NearbyHazardResponse, summary="Yakındaki tehlikeler")
def nearby_hazards(
    lat: Annotated[float, Query(ge=-90, le=90, description="Enlem", examples=[40.765400])],
    lon: Annotated[float, Query(ge=-180, le=180, description="Boylam", examples=[29.940800])],
    radius_m: Annotated[float, Query(gt=0, le=5000, description="Yarıçap (metre)", examples=[200])] = 200,
    limit: Annotated[int, Query(ge=1, le=500)] = 50,
    hazard_type: Annotated[Optional[HazardType], Query()] = None,
) -> dict:
    """
    Verilen koordinata `radius_m` metre içindeki Kocaeli tehlikeleri, yakından uzağa; her kayıtta `distance_m` var.

    Örnek: `GET /hazards/nearby?lat=40.765400&lon=29.940800&radius_m=200`
    """
    items = repository.find_nearby(lat, lon, radius_m, limit, hazard_type)
    return {"latitude": lat, "longitude": lon, "radius_m": radius_m, "count": len(items), "items": items}
