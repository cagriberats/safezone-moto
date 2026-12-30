"""Coğrafi yardımcılar: mesafe ve arama kutusu."""

import math

EARTH_RADIUS_M = 6_371_008.8
METERS_PER_DEGREE_LAT = 111_320.0


def haversine_m(lat1: float, lon1: float, lat2: float, lon2: float) -> float:
    """İki nokta arasındaki büyük daire mesafesi (metre)."""
    phi1, phi2 = math.radians(lat1), math.radians(lat2)
    d_phi = math.radians(lat2 - lat1)
    d_lambda = math.radians(lon2 - lon1)
    a = math.sin(d_phi / 2) ** 2 + math.cos(phi1) * math.cos(phi2) * math.sin(d_lambda / 2) ** 2
    return 2 * EARTH_RADIUS_M * math.asin(math.sqrt(a))


def bounding_box(lat: float, lon: float, radius_m: float) -> tuple[float, float, float | None, float | None]:
    """
    Noktanın çevresinde radius_m'yi kapsayan enlem/boylam kutusu.
    SQL'de indeksle hızlı ön eleme için kullanılır; kesin mesafe sonra haversine ile hesaplanır.

    Kutu 180. meridyeni aşarsa ya da kutba çok yakınsa boylam sınırı None döner
    (boylamla eleme yapılmaz, sonuç yine doğru olur, sadece daha az verimli).
    """
    d_lat = radius_m / METERS_PER_DEGREE_LAT
    min_lat, max_lat = max(-90.0, lat - d_lat), min(90.0, lat + d_lat)

    cos_lat = math.cos(math.radians(lat))
    if cos_lat < 1e-6:
        return min_lat, max_lat, None, None
    d_lon = radius_m / (METERS_PER_DEGREE_LAT * cos_lat)
    min_lon, max_lon = lon - d_lon, lon + d_lon
    if min_lon < -180 or max_lon > 180:
        return min_lat, max_lat, None, None
    return min_lat, max_lat, min_lon, max_lon
