"""Rota testleri. Küçük yapay ağlarda sonuç, tüm yolları tek tek deneyen ayrı bir hesapla karşılaştırılır."""

import os
import random
import sys
import tempfile
import unittest
from pathlib import Path

PROJECT_ROOT = Path(__file__).resolve().parent.parent
sys.path.insert(0, str(PROJECT_ROOT))
os.chdir(PROJECT_ROOT)

from fastapi.testclient import TestClient  # noqa: E402

import api  # noqa: E402
from routing.build import build  # noqa: E402
from routing.engine import RoadNetwork, RoutingError, get_network  # noqa: E402

LAT0, LON0 = 40.76, 29.94
STEP = 0.004  # ~400 m


def osm(nodes, ways, relations=()):
    """nodes: {id: (satır, sütun)}, ways: [(id, [düğümler], etiketler)]"""
    elements = [{"type": "node", "id": i, "lat": LAT0 + r * STEP, "lon": LON0 + c * STEP} for i, (r, c) in nodes.items()]
    elements += [{"type": "way", "id": i, "nodes": ns, "tags": {"highway": "residential", **t}} for i, ns, t in ways]
    for kind, a, via, b in relations:
        elements.append({"type": "relation", "id": 1, "tags": {"restriction": kind}, "members": [
            {"role": "from", "type": "way", "ref": a}, {"role": "via", "type": "node", "ref": via},
            {"role": "to", "type": "way", "ref": b}]})
    return {"elements": elements, "osm3s": {"timestamp_osm_base": "test"}}


def grid(size, rng=None):
    nodes = {r * size + c: (r, c) for r in range(size) for c in range(size)}
    ways = []
    for r in range(size):
        for c in range(size):
            for dr, dc in ((0, 1), (1, 0)):
                if r + dr < size and c + dc < size:
                    tags = {"maxspeed": str(rng.choice([30, 50, 70]))} if rng else {}
                    if rng and rng.random() < 0.2:
                        tags["oneway"] = "yes"
                    ways.append((100 + len(ways), [r * size + c, (r + dr) * size + c + dc], tags))
    return nodes, ways


def at(r, c):
    return LAT0 + r * STEP, LON0 + c * STEP


def brute_force(net: RoadNetwork, start, goal, hazards, limit_factor):
    """Başlangıç/varış yol parçası ortasında; tekrar etmeyen tüm kenar dizilerini dener."""
    hz = net.match_hazards(hazards)
    follow = {}
    for s, d, w in zip(net.turn_src, net.turn_dst, net.turn_s):
        follow.setdefault(int(s), []).append((int(d), float(w)))
    starts = [(e, t) for e, t, _ in net._directed([net.snap(*start)])]
    goals = {e: t for e, t, _ in net._directed([net.snap(*goal)])}
    best = {}  # tehlike sayısı -> en kısa süre

    def visit(e, seen, time, count):
        if e in goals:
            # bu kenara baştan girildi
            total, n = time + goals[e] * net.time[e], count + len(hz.between(e, 0, goals[e]))
            best[n] = min(best.get(n, 1e18), total)
        time, count = time + net.time[e], count + int(hz.count[e])
        for f, w in follow.get(e, []):
            if f not in seen:
                visit(f, seen | {f}, time + w, count)

    for e, t in starts:
        for f, w in follow.get(e, []):
            visit(f, {f}, (1 - t) * net.time[e] + w, len(hz.between(e, t, 1)))
        if e in goals and goals[e] >= t:
            n = len(hz.between(e, t, goals[e]))
            best[n] = min(best.get(n, 1e18), (goals[e] - t) * net.time[e])
    fastest = min(best.values())
    k = min(n for n, total in best.items() if total <= fastest * limit_factor + 1e-6)
    return fastest, k, best[k]


class EngineTests(unittest.TestCase):
    def test_matches_brute_force_on_random_networks(self):
        rng = random.Random(7)
        compared = avoided = 0
        for _ in range(120):
            net = RoadNetwork(build(osm(*grid(3, rng))))
            if net.n < 8:
                continue
            # Yol parçalarının ortasına yakın noktalar (köşede iki yol eşit uzaklıkta olur, karşılaştırma belirsizleşir).
            spots = [(r + 0.0, c + 0.4) for r in range(3) for c in range(2)] + [(r + 0.6, c + 0.0) for r in range(2) for c in range(3)]
            a, b = rng.sample(spots, 2)
            if max(net.snap(*at(*a)).distance_m, net.snap(*at(*b)).distance_m) > 1:
                continue  # yol ana ağdan kopuk olduğu için atılmış: nokta kavşağa yapışır, karşılaştırma belirsiz
            limit = rng.choice([0.3, 1.0, 3.0])
            hazards = [(i, *at(*rng.choice(spots))) for i in range(rng.randint(0, 8))]
            fastest, safest = net.routes(at(*a), at(*b), hazards, limit)
            want_fast, want_count, want_safe = brute_force(net, at(*a), at(*b), hazards, 1 + limit)
            self.assertAlmostEqual(fastest.duration_s, want_fast, places=2)
            self.assertEqual(safest.hazard_count, want_count)
            self.assertAlmostEqual(safest.duration_s, want_safe, places=2)
            compared += 1
            avoided += safest.hazard_count < fastest.hazard_count
        self.assertGreater(compared, 40)
        self.assertGreater(avoided, 5)

    def test_detour_limit_is_respected(self):
        net = RoadNetwork(build(osm(*grid(3))))
        hazard = [(1, *at(0, 1.0 - 0.5)), (2, *at(0, 1.5))]
        _, safest = net.routes(at(0, 0.1), at(0, 1.9), hazard, 0.0)
        self.assertEqual(safest.hazard_count, 2)  # hiç uzamaya izin yok
        fastest, safest = net.routes(at(0, 0.1), at(0, 1.9), hazard, 3.0)
        self.assertEqual(safest.hazard_count, 0)
        self.assertGreater(safest.duration_s, fastest.duration_s)

    def test_oneway_and_turn_restriction(self):
        nodes, ways = grid(3)
        base = RoadNetwork(build(osm(nodes, ways)))
        way = {tuple(ns): i for i, ns, _ in ways}
        # 3-4 yolundan 4-5'e düz gitmek yasak.
        banned = RoadNetwork(build(osm(nodes, ways, [("no_straight_on", way[(3, 4)], 4, way[(4, 5)])])))
        start, goal = at(1, 0.5), at(1, 1.5)
        self.assertGreater(banned.routes(start, goal, [])[0].duration_s, base.routes(start, goal, [])[0].duration_s)
        one = [(i, ns, {"oneway": "-1"} if i == way[(4, 5)] else {}) for i, ns, _ in ways]
        net = RoadNetwork(build(osm(nodes, one)))
        r = net.routes(start, goal, [])[0]
        self.assertEqual(r.geometry[-2], tuple(round(v, 6) for v in at(1, 2)))  # 5 numaralı düğümden girer

    def test_duplicate_records_count_once_and_offroad_is_ignored(self):
        net = RoadNetwork(build(osm(*grid(3))))
        lat, lon = at(0, 0.5)
        hazards = [(1, lat, lon), (2, lat, lon + 0.00005), (3, lat + 0.002, lon)]  # 2: ~4 m, 3: ~220 m yoldan uzak
        hz = net.match_hazards(hazards)
        self.assertEqual(hz.unmatched, [3])
        r = net.routes(at(0, 0.1), at(0, 0.9), hazards, 0.0)[0]
        self.assertEqual((r.hazard_count, sorted(r.hazard_ids)), (1, [1, 2]))
        self.assertAlmostEqual(r.hazard_offsets_m[0], r.distance_m / 2, delta=3)

    def test_hazard_behind_is_not_counted(self):
        net = RoadNetwork(build(osm(*grid(3))))
        r = net.routes(at(0, 0.5), at(0, 0.9), [(1, *at(0, 0.2))])[0]
        self.assertEqual(r.hazard_count, 0)

    def test_heading_avoids_immediate_u_turn(self):
        net = RoadNetwork(build(osm(*grid(3))))
        free = net.routes(at(0, 0.5), at(0, 0.2), [])[0]
        east = net.routes(at(0, 0.5), at(0, 0.2), [], heading=90)[0]
        self.assertLess(free.distance_m, 150)
        self.assertGreater(east.distance_m, free.distance_m * 3)

    def test_far_from_road(self):
        net = RoadNetwork(build(osm(*grid(3))))
        with self.assertRaises(RoutingError):
            net.routes(at(-5, 0), at(1, 1), [])


class RouteApiTests(unittest.TestCase):
    """Gerçek Kocaeli ağı, geçici veritabanı."""

    IZMIT = {"latitude": 40.7654, "longitude": 29.9408}
    WEST = {"latitude": 40.7630, "longitude": 29.8990}

    def setUp(self):
        self.tmp = tempfile.TemporaryDirectory()
        os.environ["SAFEZONE_DB_PATH"] = str(Path(self.tmp.name) / "test.db")
        self.client = TestClient(api.app)
        self.client.__enter__()

    def tearDown(self):
        self.client.__exit__(None, None, None)
        os.environ.pop("SAFEZONE_DB_PATH", None)
        self.tmp.cleanup()

    def route(self, **extra):
        return self.client.post("/route", json={"origin": self.IZMIT, "destination": self.WEST, **extra})

    def test_hazard_on_fastest_changes_safest(self):
        first = self.route().json()
        self.assertTrue(first["same"])
        self.assertEqual(first["fastest"]["hazard_count"], 0)
        lat, lon = first["fastest"]["geometry"][len(first["fastest"]["geometry"]) // 2]
        created = self.client.post("/hazards", json={
            "latitude": lat, "longitude": lon, "hazard_type": "pothole", "source": "test"})
        second = self.route().json()
        self.assertEqual(second["fastest"]["hazard_ids"], [created.json()["id"]])
        self.assertEqual(second["safest"]["hazard_count"], 0)
        self.assertFalse(second["same"])
        self.assertLessEqual(second["safest"]["duration_s"], second["fastest"]["duration_s"] * 1.3 + 0.1)

    def test_other_hazard_is_listed_but_does_not_affect_route(self):
        first = self.route().json()
        lat, lon = first["fastest"]["geometry"][len(first["fastest"]["geometry"]) // 2]
        created = self.client.post("/hazards", json={
            "latitude": lat, "longitude": lon, "hazard_type": "other", "source": "user_report"})
        self.assertEqual(created.status_code, 201)
        self.assertEqual(self.client.get("/hazards").json()["total"], 1)
        second = self.route().json()
        self.assertTrue(second["same"])
        self.assertEqual(second["fastest"]["hazard_count"], 0)
        self.assertEqual(second["fastest"]["geometry"], first["fastest"]["geometry"])

    def test_validation(self):
        outside = {"latitude": 41.0082, "longitude": 28.9784}
        self.assertEqual(self.client.post("/route", json={"origin": outside, "destination": self.WEST}).status_code, 422)
        self.assertEqual(self.route(heading=400).status_code, 422)
        self.assertEqual(self.client.post("/route", json={"origin": self.IZMIT}).status_code, 422)

    def test_snap_and_health(self):
        r = self.client.get("/route/snap", params={"lat": 40.7654, "lon": 29.9408})
        self.assertEqual(r.status_code, 200)
        again = self.client.get("/route/snap", params={"lat": r.json()["latitude"], "lon": r.json()["longitude"]})
        self.assertLess(again.json()["distance_m"], 0.5)
        self.assertEqual(self.client.get("/health").json()["routing"], "ok")

    def test_routes_obey_turn_bans_and_connect(self):
        net = get_network()
        allowed = set(zip(net.turn_src.tolist(), net.turn_dst.tolist()))
        rng = random.Random(3)
        for _ in range(40):
            a, b = (net.geo[rng.randrange(len(net.geo))] for _ in range(2))
            for r in net.routes((a[1], a[0]), (b[1], b[0]), []):
                self.assertTrue(all(pair in allowed for pair in zip(r.edges, r.edges[1:])))


if __name__ == "__main__":
    unittest.main()
