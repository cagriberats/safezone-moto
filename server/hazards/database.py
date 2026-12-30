"""SQLite bağlantısı ve şema.

Veritabanı dosyası varsayılan olarak proje klasöründe `safezone.db` olur.
Başka bir yol için SAFEZONE_DB_PATH ortam değişkeni kullanılır (testler bunu yapar).
"""

import os
import sqlite3
from contextlib import contextmanager
from pathlib import Path
from typing import Iterator

from hazards.region import is_in_region
from hazards.schemas import HazardSource, HazardType

PROJECT_ROOT = Path(__file__).resolve().parent.parent
DEFAULT_DB_PATH = PROJECT_ROOT / "safezone.db"


def get_db_path() -> Path:
    return Path(os.environ.get("SAFEZONE_DB_PATH", DEFAULT_DB_PATH))


def _sql_in(values: list[str]) -> str:
    return ", ".join(f"'{v}'" for v in values)


# CHECK kısıtları Python tarafındaki doğrulamanın ikinci savunma hattıdır;
# izin verilen değerler enum'lardan üretilir, böylece iki yer birbirinden kopmaz.
SCHEMA = f"""
CREATE TABLE IF NOT EXISTS hazards (
    id               INTEGER PRIMARY KEY AUTOINCREMENT,
    latitude         REAL    NOT NULL CHECK (latitude  BETWEEN -90  AND 90),
    longitude        REAL    NOT NULL CHECK (longitude BETWEEN -180 AND 180),
    speed            REAL             CHECK (speed IS NULL OR speed >= 0),
    hazard_type      TEXT    NOT NULL CHECK (hazard_type IN ({_sql_in([t.value for t in HazardType])})),
    prediction_score REAL             CHECK (prediction_score IS NULL OR prediction_score BETWEEN 0 AND 1),
    created_at       TEXT    NOT NULL,
    source           TEXT    NOT NULL CHECK (source IN ({_sql_in([s.value for s in HazardSource])})),
    -- İleride birleştirme için: aynı noktadaki tekrarlı tespitler aynı kümeye bağlanacak.
    cluster_id       INTEGER
);
CREATE INDEX IF NOT EXISTS idx_hazards_lat_lon    ON hazards (latitude, longitude);
CREATE INDEX IF NOT EXISTS idx_hazards_created_at ON hazards (created_at);
CREATE INDEX IF NOT EXISTS idx_hazards_cluster_id ON hazards (cluster_id);
"""


@contextmanager
def connect() -> Iterator[sqlite3.Connection]:
    """İstek başına kısa ömürlü bağlantı: hata yoksa commit, her durumda kapat."""
    conn = sqlite3.connect(get_db_path())
    conn.row_factory = sqlite3.Row
    # SQL içinde bölge filtresi: WHERE in_region(latitude, longitude) = 1
    conn.create_function("in_region", 2, lambda lat, lon: int(is_in_region(lat, lon)), deterministic=True)
    try:
        yield conn
        conn.commit()
    except Exception:
        conn.rollback()
        raise
    finally:
        conn.close()


def init_db() -> None:
    """Tablo ve indeksler yoksa oluşturur (uygulama açılışında çağrılır)."""
    path = get_db_path()
    path.parent.mkdir(parents=True, exist_ok=True)
    with connect() as conn:
        conn.executescript(SCHEMA)


def ping() -> None:
    """Veritabanı okunabiliyor mu? (GET /health). Hata varsa istisna fırlatır."""
    with connect() as conn:
        conn.execute("SELECT COUNT(*) FROM hazards").fetchone()
