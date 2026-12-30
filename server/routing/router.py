"""POST /route ve GET /route/snap."""

import logging
from typing import Annotated, Optional

from fastapi import APIRouter, HTTPException, Query
from pydantic import BaseModel, ConfigDict, Field

from hazards import repository
from hazards.region import REGION_NAME, is_in_region
from routing.engine import RoadNetwork, Route, RoutingError, get_network

router = APIRouter(prefix="/route", tags=["route"])
log = logging.getLogger("uvicorn.error")

ERROR_TEXT = {
    "no_road_near_origin": "Başlangıcın 300 m yakınında araç yolu yok.",
    "no_road_near_destination": "Varışın 300 m yakınında araç yolu yok.",
    "no_route": "Bu iki nokta arasında rota bulunamadı.",
}


class LatLon(BaseModel):
    model_config = ConfigDict(extra="forbid")
    latitude: float = Field(ge=-90, le=90, allow_inf_nan=False)
    longitude: float = Field(ge=-180, le=180, allow_inf_nan=False)


class RouteRequest(BaseModel):
    model_config = ConfigDict(extra="forbid", json_schema_extra={"examples": [{
        "origin": {"latitude": 40.7654, "longitude": 29.9408},
        "destination": {"latitude": 40.7630, "longitude": 29.8990},
    }]})

    origin: LatLon
    destination: LatLon
    heading: Optional[float] = Field(
        default=None, ge=0, le=360, allow_inf_nan=False,
        description="Gidiş yönü (derece, kuzey=0). Yolda yeniden hesaplarken gönderilir; hemen U dönüşü önerilmez.")
    max_detour_pct: float = Field(
        default=30, ge=0, le=200, description="En güvenli rota, en hızlıdan en fazla bu kadar uzun SÜREBİLİR.")


class RouteOut(BaseModel):
    distance_m: float
    duration_s: float = Field(description="Tahmini süre: hız sınırlarına göre, canlı trafik YOK")
    hazard_count: int = Field(description="Rotadaki tehlike sayısı (10 m'den yakın tekrar kayıtlar tek sayılır)")
    hazard_ids: list[int]
    hazard_offsets_m: list[float] = Field(description="Her tehlikenin rota başından uzaklığı, artan sırada")
    toll: bool = Field(description="Ücretli yol içeriyor")
    geometry: list[tuple[float, float]] = Field(description="[[enlem, boylam], ...]")


class RouteResponse(BaseModel):
    fastest: RouteOut
    safest: RouteOut
    same: bool = Field(description="true: en hızlı yol zaten en güvenli yol")
    max_detour_pct: float


class SnapResponse(BaseModel):
    latitude: float
    longitude: float
    distance_m: float = Field(description="Verilen noktanın en yakın araç yoluna uzaklığı")


def network_status() -> str:
    """/health için."""
    try:
        get_network()
        return "ok"
    except Exception as exc:  # noqa: BLE001 - rota yoksa bile sunucu çalışmaya devam eder
        return f"error: {exc.__class__.__name__}"


def _network() -> RoadNetwork:
    try:
        return get_network()
    except Exception as exc:  # noqa: BLE001
        log.error("Yol ağı yüklenemedi: %r", exc)
        raise HTTPException(503, "Yol ağı yüklenemedi. Çalıştır: venv\\Scripts\\python.exe -m routing.build") from exc


def _require_region(point: LatLon, name: str) -> None:
    if not is_in_region(point.latitude, point.longitude):
        raise HTTPException(422, f"{name} {REGION_NAME} il sınırı dışında.")


def _out(r: Route) -> RouteOut:
    return RouteOut(distance_m=round(r.distance_m, 1), duration_s=round(r.duration_s, 1), hazard_count=r.hazard_count,
                    hazard_ids=r.hazard_ids, hazard_offsets_m=r.hazard_offsets_m, toll=r.toll, geometry=r.geometry)


@router.post("", response_model=RouteResponse, summary="En hızlı ve en güvenli rota")
def route(request: RouteRequest) -> RouteResponse:
    """
    İki rota döner. En güvenli: süre sınırını aşmayan rotalar içinde en az tehlikeli olan.
    Kocaeli'deki çukur ve bozuk yol kayıtları (model, kullanıcı, test) hesaba katılır; "other" katılmaz.
    """
    _require_region(request.origin, "Başlangıç")
    _require_region(request.destination, "Varış")
    network = _network()
    try:
        fastest, safest = network.routes(
            (request.origin.latitude, request.origin.longitude),
            (request.destination.latitude, request.destination.longitude),
            repository.all_positions(),
            max_detour=request.max_detour_pct / 100,
            heading=request.heading,
        )
    except RoutingError as exc:
        raise HTTPException(404, ERROR_TEXT[exc.code]) from exc
    return RouteResponse(fastest=_out(fastest), safest=_out(safest), same=fastest.geometry == safest.geometry,
                         max_detour_pct=request.max_detour_pct)


@router.get("/snap", response_model=SnapResponse, summary="Noktaya en yakın araç yolu")
def snap(
    lat: Annotated[float, Query(ge=-90, le=90, allow_inf_nan=False)],
    lon: Annotated[float, Query(ge=-180, le=180, allow_inf_nan=False)],
) -> SnapResponse:
    """Haritaya uzun basarak eklenen çukurun yolun tam üstüne konması için."""
    _require_region(LatLon(latitude=lat, longitude=lon), "Nokta")
    s = _network().snap(lat, lon)
    return SnapResponse(latitude=round(s.lat, 6), longitude=round(s.lon, 6), distance_m=round(s.distance_m, 1))
