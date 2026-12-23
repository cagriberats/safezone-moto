"""Hizmet bölgesi: Kocaeli il sınırı.

Sınır verisi `hazards/data/kocaeli.geojson`: geoBoundaries (OpenStreetMap kaynaklı) gerçek il poligonu,
yaklaşık bir kutu değil. Poligon kıyı çizgisini izler; İzmit Körfezi ve Karadeniz dışarıda kalır.

Tolerans: Kıyı yollarında (ör. Derince, Gölcük sahil yolu) GPS birkaç on metre sapabilir ve nokta
denize düşebilir. Bu yüzden sınırın en fazla TOLERANCE_M metre dışındaki noktalar da kabul edilir.
Bunun bedeli: komşu ile ortak sınırda da aynı kadar (100 m) pay vardır.

Aynı veri ve aynı kural Android uygulamasında da var (assets/kocaeli.geojson); sunucu yine de
kendisi kontrol eder, çünkü istemciye güvenilmez.
"""

import json
import math
from functools import lru_cache
from pathlib import Path

REGION_NAME = "Kocaeli"
DATA_PATH = Path(__file__).resolve().parent / "data" / "kocaeli.geojson"
TOLERANCE_M = 100.0

_M_PER_DEG_LAT = 111_320.0

Ring = list[tuple[float, float]]  # (lon, lat)


class _Region:
    def __init__(self, polygons: list[list[Ring]]):
        self.polygons = polygons  # her poligon: [dış halka, delik1, ...]
        lons = [lon for poly in polygons for ring in poly for lon, _ in ring]
        lats = [lat for poly in polygons for ring in poly for _, lat in ring]
        self.min_lon, self.max_lon = min(lons), max(lons)
        self.min_lat, self.max_lat = min(lats), max(lats)
        self.vertex_count = len(lons)

    def bbox(self, margin_m: float = 0.0) -> tuple[float, float, float, float]:
        """(min_lat, max_lat, min_lon, max_lon), margin_m kadar genişletilmiş."""
        d_lat = margin_m / _M_PER_DEG_LAT
        d_lon = margin_m / (_M_PER_DEG_LAT * math.cos(math.radians((self.min_lat + self.max_lat) / 2)))
        return self.min_lat - d_lat, self.max_lat + d_lat, self.min_lon - d_lon, self.max_lon + d_lon

    def strictly_contains(self, lat: float, lon: float) -> bool:
        for outer, *holes in self.polygons:
            if _in_ring(lon, lat, outer) and not any(_in_ring(lon, lat, h) for h in holes):
                return True
        return False

    def distance_to_border_m(self, lat: float, lon: float) -> float:
        """Noktanın sınır çizgisine en kısa uzaklığı (metre, yerel düzlem yaklaşımı; kısa mesafede yeterli)."""
        kx = _M_PER_DEG_LAT * math.cos(math.radians(lat))
        ky = _M_PER_DEG_LAT
        best = math.inf
        for poly in self.polygons:
            for ring in poly:
                for (x1, y1), (x2, y2) in zip(ring, ring[1:]):
                    best = min(best, _segment_distance(
                        0.0, 0.0, (x1 - lon) * kx, (y1 - lat) * ky, (x2 - lon) * kx, (y2 - lat) * ky,
                    ))
        return best

    def contains(self, lat: float, lon: float, tolerance_m: float = TOLERANCE_M) -> bool:
        min_lat, max_lat, min_lon, max_lon = self.bbox(tolerance_m)
        if not (min_lat <= lat <= max_lat and min_lon <= lon <= max_lon):
            return False
        if self.strictly_contains(lat, lon):
            return True
        return tolerance_m > 0 and self.distance_to_border_m(lat, lon) <= tolerance_m


def _in_ring(x: float, y: float, ring: Ring) -> bool:
    """Ray casting (çift-tek kuralı)."""
    inside = False
    j = len(ring) - 1
    for i in range(len(ring)):
        xi, yi = ring[i]
        xj, yj = ring[j]
        if (yi > y) != (yj > y) and x < (xj - xi) * (y - yi) / (yj - yi) + xi:
            inside = not inside
        j = i
    return inside


def _segment_distance(px, py, x1, y1, x2, y2) -> float:
    dx, dy = x2 - x1, y2 - y1
    length2 = dx * dx + dy * dy
    t = 0.0 if length2 == 0 else max(0.0, min(1.0, ((px - x1) * dx + (py - y1) * dy) / length2))
    return math.hypot(px - (x1 + t * dx), py - (y1 + t * dy))


@lru_cache(maxsize=1)
def get_region() -> _Region:
    data = json.loads(DATA_PATH.read_text(encoding="utf-8"))
    polygons: list[list[Ring]] = []
    for feature in data["features"]:
        geometry = feature["geometry"]
        parts = geometry["coordinates"] if geometry["type"] == "MultiPolygon" else [geometry["coordinates"]]
        for poly in parts:
            polygons.append([[(float(c[0]), float(c[1])) for c in ring] for ring in poly])
    return _Region(polygons)


def is_in_region(lat: float, lon: float) -> bool:
    """Kayıt kabul ve listeleme için tek kural."""
    return get_region().contains(lat, lon)
