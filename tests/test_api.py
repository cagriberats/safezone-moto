"""
SafeZone Moto API testleri (ek paket gerektirmez: unittest + FastAPI TestClient).

Çalıştırma (proje klasöründe):
    python -m unittest discover -s tests -v

Her test kendi geçici SQLite dosyasını kullanır; gerçek safezone.db'ye dokunulmaz.
"""

import os
import sqlite3
import sys
import tempfile
import unittest
from contextlib import closing
from pathlib import Path
from unittest import mock

PROJECT_ROOT = Path(__file__).resolve().parent.parent
sys.path.insert(0, str(PROJECT_ROOT))
os.chdir(PROJECT_ROOT)  # api.py modeli göreli yoldan yükler

from fastapi.testclient import TestClient  # noqa: E402

import api  # noqa: E402

# Tüm örnekler Kocaeli içinde (İzmit merkez). Testler geçici veritabanı kullanır.
IZMIT = (40.765400, 29.940800)
GEBZE = (40.802700, 29.430700)

POTHOLE = {
    "latitude": IZMIT[0],
    "longitude": IZMIT[1],
    "speed": 37.5,
    "hazard_type": "pothole",
    "prediction_score": 0.912,
    "source": "model_detection",
}


def sensor_samples(n=10):
    return [
        {"accelerometerX": 0.02, "accelerometerY": -0.01, "accelerometerZ": 1.0 + 0.05 * (i % 3),
         "gyroX": 0.5, "gyroY": -0.3, "gyroZ": 0.1}
        for i in range(n)
    ]


class ApiTestCase(unittest.TestCase):
    def setUp(self):
        self.tmp = tempfile.TemporaryDirectory()
        self.db_path = Path(self.tmp.name) / "test.db"
        os.environ["SAFEZONE_DB_PATH"] = str(self.db_path)
        self.client = TestClient(api.app)
        self.client.__enter__()  # lifespan -> init_db()

    def tearDown(self):
        self.client.__exit__(None, None, None)
        os.environ.pop("SAFEZONE_DB_PATH", None)
        self.tmp.cleanup()

    def post(self, **overrides):
        return self.client.post("/hazards", json={**POTHOLE, **overrides})


class CreateAndListTests(ApiTestCase):
    def test_create_pothole_returns_201_with_server_fields(self):
        r = self.post()
        self.assertEqual(r.status_code, 201, r.text)
        body = r.json()
        self.assertEqual(body["id"], 1)
        self.assertEqual(body["hazard_type"], "pothole")
        self.assertEqual(body["source"], "model_detection")
        self.assertAlmostEqual(body["prediction_score"], 0.912)
        self.assertIsNone(body["cluster_id"])
        self.assertIn("created_at", body)

    def test_created_hazard_is_listed(self):
        self.post()
        r = self.client.get("/hazards")
        self.assertEqual(r.status_code, 200)
        body = r.json()
        self.assertEqual(body["total"], 1)
        self.assertEqual(body["items"][0]["latitude"], POTHOLE["latitude"])

    def test_hazard_is_really_stored_in_sqlite(self):
        self.post()
        with closing(sqlite3.connect(self.db_path)) as conn:  # closing: Windows dosyayı kilitli tutmasın
            rows = conn.execute(
                "SELECT latitude, longitude, speed, hazard_type, prediction_score, source FROM hazards"
            ).fetchall()
        self.assertEqual(rows, [(IZMIT[0], IZMIT[1], 37.5, "pothole", 0.912, "model_detection")])

    def test_user_report_without_score_and_speed_is_allowed(self):
        r = self.client.post("/hazards", json={
            "latitude": GEBZE[0], "longitude": GEBZE[1], "hazard_type": "rough_road", "source": "user_report",
        })
        self.assertEqual(r.status_code, 201, r.text)
        self.assertIsNone(r.json()["speed"])

    def test_list_filters_and_pagination(self):
        self.post()
        self.post(hazard_type="rough_road", source="user_report", prediction_score=None)
        self.post()
        self.assertEqual(self.client.get("/hazards?hazard_type=pothole").json()["total"], 2)
        self.assertEqual(self.client.get("/hazards?source=user_report").json()["total"], 1)
        page = self.client.get("/hazards?limit=2&offset=0").json()
        self.assertEqual((page["total"], page["count"]), (3, 2))
        self.assertEqual(page["items"][0]["id"], 3)  # en yeni önce


class ValidationTests(ApiTestCase):
    def assert_rejected(self, response):
        self.assertEqual(response.status_code, 422, response.text)

    def test_out_of_range_coordinates(self):
        self.assert_rejected(self.post(latitude=91))
        self.assert_rejected(self.post(longitude=-181))

    def test_null_island_rejected(self):
        self.assert_rejected(self.post(latitude=0, longitude=0))

    def test_wrong_types_rejected(self):
        self.assert_rejected(self.post(latitude="41.0"))   # metin olarak sayı
        self.assert_rejected(self.post(latitude="abc"))
        self.assert_rejected(self.post(speed=True))
        self.assert_rejected(self.post(latitude=None))

    def test_nan_rejected(self):
        raw = ('{"latitude": NaN, "longitude": 28.97, "hazard_type": "pothole", '
               '"prediction_score": 0.5, "source": "model_detection"}')
        r = self.client.post("/hazards", content=raw, headers={"Content-Type": "application/json"})
        self.assert_rejected(r)

    def test_invalid_enums_and_ranges(self):
        self.assert_rejected(self.post(hazard_type="crater"))
        self.assert_rejected(self.post(source="esp32"))
        self.assert_rejected(self.post(prediction_score=1.5))
        self.assert_rejected(self.post(speed=-3))

    def test_missing_and_extra_fields(self):
        body = dict(POTHOLE)
        del body["hazard_type"]
        self.assert_rejected(self.client.post("/hazards", json=body))
        self.assert_rejected(self.post(unexpected="x"))

    def test_model_detection_requires_score(self):
        self.assert_rejected(self.post(prediction_score=None))

    def test_nothing_stored_after_rejected_requests(self):
        self.post(latitude=91)
        self.assertEqual(self.client.get("/hazards").json()["total"], 0)


class NearbyTests(ApiTestCase):
    def test_returns_only_points_within_radius_sorted_by_distance(self):
        self.post()                                  # merkez
        self.post(latitude=IZMIT[0] + 0.00045)       # ~50 m kuzey
        self.post(latitude=IZMIT[0] + 0.018)         # ~2 km kuzey
        r = self.client.get("/hazards/nearby", params={"lat": IZMIT[0], "lon": IZMIT[1], "radius_m": 100})
        self.assertEqual(r.status_code, 200, r.text)
        body = r.json()
        self.assertEqual(body["count"], 2)
        distances = [h["distance_m"] for h in body["items"]]
        self.assertEqual(distances[0], 0.0)
        self.assertAlmostEqual(distances[1], 50.0, delta=1.0)

    def test_type_filter(self):
        self.post()
        self.post(hazard_type="other")
        r = self.client.get("/hazards/nearby", params={"lat": IZMIT[0], "lon": IZMIT[1], "hazard_type": "other"})
        self.assertEqual([h["hazard_type"] for h in r.json()["items"]], ["other"])

    def test_invalid_query_rejected(self):
        base = {"lat": IZMIT[0], "lon": IZMIT[1]}
        self.assertEqual(self.client.get("/hazards/nearby", params={**base, "radius_m": 0}).status_code, 422)
        self.assertEqual(self.client.get("/hazards/nearby", params={**base, "radius_m": 10_000}).status_code, 422)
        self.assertEqual(self.client.get("/hazards/nearby", params={"lat": 95, "lon": 28.9}).status_code, 422)
        self.assertEqual(self.client.get("/hazards/nearby", params={"lon": 28.9}).status_code, 422)


class KocaeliRegionTests(ApiTestCase):
    """Sadece Kocaeli içi kayıt kabul edilir; dışarıdaki eski kayıtlar listelenmez ama silinmez."""

    def test_accepts_points_across_kocaeli(self):
        for lat, lon in [GEBZE, (41.0706, 30.1528), (40.6917, 29.6158), (40.7538, 30.0247)]:  # Kandıra, Karamürsel, Kartepe
            self.assertEqual(self.post(latitude=lat, longitude=lon).status_code, 201, (lat, lon))

    def test_rejects_points_outside_kocaeli(self):
        outside = {
            "Fatih/İstanbul": (41.008238, 28.978359),
            "Tuzla/İstanbul (komşu)": (40.8160, 29.3010),
            "Sapanca/Sakarya (komşu)": (40.6917, 30.2683),
            "Yalova": (40.6550, 29.2769),
            "İzmit Körfezi ortası (deniz)": (40.7350, 29.7000),
            "Karadeniz": (41.3000, 30.0000),
            "Ankara": (39.92077, 32.85411),
        }
        for name, (lat, lon) in outside.items():
            r = self.post(latitude=lat, longitude=lon)
            self.assertEqual(r.status_code, 422, name)
            self.assertIn("Kocaeli", r.text, name)
        self.assertEqual(self.client.get("/hazards").json()["total"], 0)

    def test_coastal_gps_tolerance(self):
        # İzmit sahili (29.92 boylamı): kıyıdan ~40 m denize düşen GPS noktası kabul, ~335 m açık reddedilir.
        self.assertEqual(self.post(latitude=40.7596, longitude=29.92).status_code, 201)
        self.assertEqual(self.post(latitude=40.7558, longitude=29.92).status_code, 422)

    def insert_raw(self, lat, lon):
        """Bölge kuralı gelmeden önce kaydedilmiş bir satırı taklit eder (doğrudan SQL)."""
        with closing(sqlite3.connect(self.db_path)) as conn:
            conn.execute(
                "INSERT INTO hazards (latitude, longitude, hazard_type, created_at, source) VALUES (?, ?, 'pothole', ?, 'test')",
                (lat, lon, "2026-01-01T00:00:00+00:00"),
            )
            conn.commit()

    def test_outside_rows_hidden_from_list_and_nearby_but_kept(self):
        self.insert_raw(41.008238, 28.978359)   # İstanbul
        self.post()                              # İzmit
        body = self.client.get("/hazards").json()
        self.assertEqual((body["total"], [h["latitude"] for h in body["items"]]), (1, [IZMIT[0]]))
        near = self.client.get("/hazards/nearby", params={"lat": 41.008238, "lon": 28.978359, "radius_m": 500}).json()
        self.assertEqual(near["count"], 0)
        with closing(sqlite3.connect(self.db_path)) as conn:
            self.assertEqual(conn.execute("SELECT COUNT(*) FROM hazards").fetchone()[0], 2)  # silinmedi


class HealthTests(ApiTestCase):
    def test_health_ok(self):
        r = self.client.get("/health")
        self.assertEqual(r.status_code, 200)
        body = r.json()
        self.assertEqual(body["status"], "ok")
        self.assertTrue(body["model_loaded"])
        self.assertEqual(body["database"], "ok")
        self.assertEqual(body["region"], "Kocaeli")


class PredictStillWorksTests(ApiTestCase):
    def test_predict_with_10_samples(self):
        r = self.client.post("/predict", json={"speed": 35.0, "samples": sensor_samples(10)})
        self.assertEqual(r.status_code, 200, r.text)
        body = r.json()
        self.assertIn(body["prediction"], (0, 1))
        self.assertIn(body["result"], ("ROAD_ANOMALY", "NORMAL_ROAD"))
        self.assertTrue(0 <= body["confidence"] <= 100)

    def test_model_receives_all_14_features(self):
        """Eksik özellik hata vermez, NaN olarak modele gider ve sonucu bozar: bu test onu yakalar."""
        with mock.patch.object(api, "model", wraps=api.model) as spy:
            spy.classes_ = [0, 1]
            r = self.client.post("/predict", json={"speed": 9.7, "samples": sensor_samples()})
        self.assertEqual(r.status_code, 200)
        x = spy.predict.call_args.args[0]
        self.assertEqual(list(x.columns), list(api.model.feature_names_in_))
        self.assertFalse(x.isna().any().any(), x.T)

    def test_predict_still_requires_exactly_10_samples(self):
        r = self.client.post("/predict", json={"speed": 35.0, "samples": sensor_samples(9)})
        self.assertEqual(r.status_code, 400)


if __name__ == "__main__":
    unittest.main()
