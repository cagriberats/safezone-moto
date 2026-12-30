"""Veritabanı işlemleri. Router'lar SQL bilmez, sadece bu fonksiyonları çağırır."""

import sqlite3
from datetime import datetime, timezone
from typing import Optional

from hazards.database import connect
from hazards.geo import bounding_box, haversine_m
from hazards.region import TOLERANCE_M, get_region
from hazards.schemas import HazardCreate, HazardSource, HazardType

COLUMNS = "id, latitude, longitude, speed, hazard_type, prediction_score, created_at, source, cluster_id"


def _region_filter() -> tuple[list[str], list]:
    """
    Kocaeli dışındaki kayıtlar listelenmez (veritabanından silinmez).
    Önce indeksli kutu eleme, sonra gerçek poligon kontrolü (in_region SQL fonksiyonu).
    """
    min_lat, max_lat, min_lon, max_lon = get_region().bbox(TOLERANCE_M)
    return (
        ["latitude BETWEEN ? AND ?", "longitude BETWEEN ? AND ?", "in_region(latitude, longitude) = 1"],
        [min_lat, max_lat, min_lon, max_lon],
    )


def _row_to_dict(row: sqlite3.Row) -> dict:
    return dict(row)


def create_hazard(data: HazardCreate) -> dict:
    created_at = datetime.now(timezone.utc).isoformat()
    with connect() as conn:
        cursor = conn.execute(
            """
            INSERT INTO hazards (latitude, longitude, speed, hazard_type, prediction_score, created_at, source)
            VALUES (?, ?, ?, ?, ?, ?, ?)
            """,
            (
                data.latitude,
                data.longitude,
                data.speed,
                data.hazard_type.value,
                data.prediction_score,
                created_at,
                data.source.value,
            ),
        )
        row = conn.execute(f"SELECT {COLUMNS} FROM hazards WHERE id = ?", (cursor.lastrowid,)).fetchone()
    return _row_to_dict(row)


def list_hazards(
    limit: int,
    offset: int,
    hazard_type: Optional[HazardType] = None,
    source: Optional[HazardSource] = None,
) -> tuple[list[dict], int]:
    """En yeni kayıt önce, sadece Kocaeli içi. (kayıtlar, filtreye uyan toplam sayı) döner."""
    where, params = _region_filter()
    if hazard_type is not None:
        where.append("hazard_type = ?")
        params.append(hazard_type.value)
    if source is not None:
        where.append("source = ?")
        params.append(source.value)
    where_sql = f"WHERE {' AND '.join(where)}"

    with connect() as conn:
        total = conn.execute(f"SELECT COUNT(*) FROM hazards {where_sql}", params).fetchone()[0]
        rows = conn.execute(
            f"SELECT {COLUMNS} FROM hazards {where_sql} ORDER BY created_at DESC, id DESC LIMIT ? OFFSET ?",
            [*params, limit, offset],
        ).fetchall()
    return [_row_to_dict(r) for r in rows], total


def all_positions() -> list[tuple[int, float, float]]:
    """
    Rota hesabına giren kayıtlar: Kocaeli'deki çukur ve bozuk yollar (id, enlem, boylam).
    "Diğer tehlike" (other) sadece haritada görünür, güvenli rotayı etkilemez.
    """
    where, params = _region_filter()
    where.append("hazard_type != ?")
    params.append(HazardType.OTHER.value)
    with connect() as conn:
        rows = conn.execute(
            f"SELECT id, latitude, longitude FROM hazards WHERE {' AND '.join(where)} ORDER BY id", params
        ).fetchall()
    return [(r["id"], r["latitude"], r["longitude"]) for r in rows]


def find_nearby(
    latitude: float,
    longitude: float,
    radius_m: float,
    limit: int,
    hazard_type: Optional[HazardType] = None,
) -> list[dict]:
    """
    Noktaya radius_m içindeki Kocaeli kayıtları, yakından uzağa.
    1) Enlem/boylam kutusuyla SQL'de indeksli ön eleme, 2) haversine ile kesin mesafe.

    Bu fonksiyon ileride tekrarlı tespitleri birleştirirken de kullanılacak
    (yeni tespitin yakınında aynı türde yakın tarihli kayıt var mı?).
    """
    min_lat, max_lat, min_lon, max_lon = bounding_box(latitude, longitude, radius_m)
    where = ["latitude BETWEEN ? AND ?"]
    params: list = [min_lat, max_lat]
    if min_lon is not None:
        where.append("longitude BETWEEN ? AND ?")
        params += [min_lon, max_lon]
    if hazard_type is not None:
        where.append("hazard_type = ?")
        params.append(hazard_type.value)
    region_where, region_params = _region_filter()
    where += region_where
    params += region_params

    with connect() as conn:
        rows = conn.execute(
            f"SELECT {COLUMNS} FROM hazards WHERE {' AND '.join(where)}", params
        ).fetchall()

    results = []
    for row in rows:
        item = _row_to_dict(row)
        distance = haversine_m(latitude, longitude, item["latitude"], item["longitude"])
        if distance <= radius_m:
            item["distance_m"] = round(distance, 1)
            results.append(item)
    results.sort(key=lambda h: h["distance_m"])
    return results[:limit]
