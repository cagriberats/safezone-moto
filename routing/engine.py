"""En hızlı ve en güvenli rota hesabı. HTTP ve veritabanı bilmez; tehlikeler dışarıdan verilir.

En hızlı : tahmini süresi en kısa rota (canlı trafik yok).
En güvenli: süresi en hızlının en fazla (1 + max_detour) katı olan rotalar içinde EN AZ tehlikeli olan;
            eşitlikte en kısa süreli olan. Yaklaşık ceza puanı yerine kesin çözüm:
            önce 0 tehlikeli en hızlı rota aranır, süre sınırını aşıyorsa 1, 2, ... tehlikeye izin verilir.
"""

import json
import math
from bisect import bisect_left, bisect_right
from dataclasses import dataclass, field
from functools import lru_cache
from pathlib import Path

import numpy as np
from scipy.sparse import csr_matrix
from scipy.sparse.csgraph import dijkstra

from routing.build import GRAPH_PATH, M_PER_DEG_LAT

HAZARD_MATCH_M = 25.0  # tehlike yola bundan uzaksa hiçbir yola sayılmaz (GPS hatası payı)
SAME_HAZARD_M = 10.0  # aynı yolda bu kadar yakın kayıtlar tek çukur sayılır (tekrar eden tespit)
SNAP_MAX_M = 300.0  # başlangıç/varış yola bundan uzaksa rota yok
CANDIDATE_M = 15.0  # bölünmüş yolda doğru şeridi kaçırmamak için en yakına ek pay
HEADING_PENALTY_S = 300.0  # gidiş yönünün tersine başlamanın bedeli (hemen U dönüşü önerilmesin)


class RoutingError(Exception):
    """code: no_road_near_origin | no_road_near_destination | no_route"""

    def __init__(self, code: str):
        super().__init__(code)
        self.code = code


@dataclass(frozen=True)
class Snap:
    lat: float
    lon: float
    distance_m: float
    edge: int
    offset: float  # kenar başından itibaren 0..1


@dataclass
class Route:
    distance_m: float
    duration_s: float
    hazard_ids: list[int]
    hazard_offsets_m: list[float]  # her tehlikenin rota başından uzaklığı
    toll: bool
    geometry: list[tuple[float, float]]  # (lat, lon)
    edges: list[int] = field(repr=False, default_factory=list)

    @property
    def hazard_count(self) -> int:
        return len(self.hazard_offsets_m)


class _Hazards:
    """Tehlikelerin yönlü kenarlar üzerindeki yeri. `groups[e]` = sıralı [(offset, [id, ...]), ...]"""

    def __init__(self, n_edges: int):
        self.count = np.zeros(n_edges, dtype=np.int32)
        self.groups: dict[int, list[tuple[float, list[int]]]] = {}
        self.unmatched: list[int] = []

    def between(self, e: int, a: float, b: float) -> list[tuple[float, list[int]]]:
        return [g for g in self.groups.get(e, ()) if a <= g[0] <= b]


class RoadNetwork:
    def __init__(self, g: dict):
        self.time = g["time_s"]
        self.length = g["length_m"]
        self.rev = g["rev"]
        self.way_id = g["way_id"]
        self.toll = g["toll"]
        self.geo_ptr = g["geo_ptr"]
        self.geo = g["geo"]
        self.stats = json.loads(str(g["stats"]))
        self.n = n = len(self.time)

        self.turn_src, self.turn_dst, self.turn_s = g["turn_src"], g["turn_dst"], g["turn_s"]
        self._hazard_snaps: dict[tuple[float, float], Snap] = {}
        # Bir kenara nereden girilebildiği (varış kenarı için geri bakış).
        order = np.argsort(self.turn_dst, kind="stable")
        self._in_ptr = np.searchsorted(self.turn_dst[order], np.arange(n + 1))
        self._in_src, self._in_s = self.turn_src[order], self.turn_s[order]
        # Geçişin ağırlığı = dönüş cezası + girilen kenarın süresi.
        self.arc_w = self.turn_s + self.time[self.turn_dst]

        # Noktaya en yakın yol araması için tüm doğru parçaları (her fiziksel yol bir kez), yerel metre düzleminde.
        self.lat0 = float(self.geo[:, 1].mean())
        self.kx = M_PER_DEG_LAT * math.cos(math.radians(self.lat0))
        xy = self.geo * [self.kx, M_PER_DEG_LAT]
        step = np.zeros(len(xy))
        step[1:] = np.hypot(*(xy[1:] - xy[:-1]).T)
        step[self.geo_ptr[:-1]] = 0
        along = np.cumsum(step)
        edge_of = np.repeat(np.arange(n), np.diff(self.geo_ptr))
        self.point_offset = along - along[self.geo_ptr[:-1]][edge_of]
        total = self.point_offset[self.geo_ptr[1:] - 1]
        self.point_offset /= total[edge_of]
        canonical = (self.rev < 0) | (np.arange(n) < self.rev)
        first = np.flatnonzero((edge_of[:-1] == edge_of[1:]) & canonical[edge_of[:-1]])
        self.seg_edge = edge_of[first]
        self.seg_a, self.seg_d = xy[first], xy[first + 1] - xy[first]
        self.seg_len2 = np.maximum((self.seg_d ** 2).sum(axis=1), 1e-9)
        self.seg_o1, self.seg_o2 = self.point_offset[first], self.point_offset[first + 1]

    # ---- nokta -> yol ------------------------------------------------------------------------
    def _nearest(self, lat: float, lon: float, extra_m: float = 0.0) -> list[Snap]:
        """En yakın yol ve ona göre en fazla extra_m daha uzaktaki diğer yollar (her fiziksel yol bir kez)."""
        p = np.array([lon * self.kx, lat * M_PER_DEG_LAT])
        t = np.clip(((p - self.seg_a) * self.seg_d).sum(axis=1) / self.seg_len2, 0, 1)
        q = self.seg_a + t[:, None] * self.seg_d
        d = np.hypot(*(p - q).T)
        result, seen = [], set()
        close = np.flatnonzero(d <= d.min() + extra_m)
        for i in close[np.argsort(d[close], kind="stable")]:
            e = int(self.seg_edge[i])
            if e in seen:
                continue
            seen.add(e)
            offset = float(self.seg_o1[i] + t[i] * (self.seg_o2[i] - self.seg_o1[i]))
            result.append(Snap(float(q[i, 1] / M_PER_DEG_LAT), float(q[i, 0] / self.kx), float(d[i]), e, offset))
            if extra_m == 0:
                break
        return result

    def snap(self, lat: float, lon: float) -> Snap:
        return self._nearest(lat, lon)[0]

    def _directed(self, snaps: list[Snap]) -> list[tuple[int, float, float]]:
        """Her yolun sürülebilen yönleri: (kenar, offset, yola uzaklık)."""
        result = []
        for s in snaps:
            result.append((s.edge, s.offset, s.distance_m))
            if self.rev[s.edge] >= 0:
                result.append((int(self.rev[s.edge]), 1 - s.offset, s.distance_m))
        return result

    def _bearing_at(self, e: int, offset: float) -> float:
        a, b = self.geo_ptr[e], self.geo_ptr[e + 1]
        i = int(np.clip(np.searchsorted(self.point_offset[a:b], offset, side="right") - 1, 0, b - a - 2)) + a
        dx, dy = (self.geo[i + 1] - self.geo[i]) * [self.kx, M_PER_DEG_LAT]
        return math.degrees(math.atan2(dx, dy)) % 360

    # ---- tehlikeler --------------------------------------------------------------------------
    def match_hazards(self, hazards: list[tuple[int, float, float]]) -> _Hazards:
        """hazards: (id, lat, lon). Tehlike en yakın yola, iki yönlü yolda her iki yöne de yazılır."""
        result = _Hazards(self.n)
        raw: dict[int, list[tuple[float, int]]] = {}
        for hazard_id, lat, lon in hazards:
            # Çukurların yolu değişmez: her kayıt için arama bir kez yapılır (~10 ms/kayıt kazandırır).
            s = self._hazard_snaps.get((lat, lon))
            if s is None:
                s = self._hazard_snaps[(lat, lon)] = self.snap(lat, lon)
            if s.distance_m > HAZARD_MATCH_M:
                result.unmatched.append(hazard_id)
            else:
                raw.setdefault(s.edge, []).append((s.offset, hazard_id))
        for e, items in raw.items():
            groups: list[tuple[float, list[int]]] = []
            for offset, hazard_id in sorted(items):
                if groups and (offset - groups[-1][0]) * self.length[e] <= SAME_HAZARD_M:
                    groups[-1][1].append(hazard_id)
                else:
                    groups.append((offset, [hazard_id]))
            result.groups[e] = groups
            result.count[e] = len(groups)
            r = int(self.rev[e])
            if r >= 0:
                result.groups[r] = [(1 - o, ids) for o, ids in reversed(groups)]
                result.count[r] = len(groups)
        return result

    # ---- arama -------------------------------------------------------------------------------
    def _dijkstra(self, sources: dict[int, float], allowed: np.ndarray | None):
        """sources: kenar -> o kenarın SONUNA varış süresi. allowed: kullanılabilecek geçişler (None = hepsi)."""
        src, dst, w = self.turn_src, self.turn_dst, self.arc_w
        if allowed is not None:
            src, dst, w = src[allowed], dst[allowed], w[allowed]
        n = self.n
        s_dst = np.fromiter(sources.keys(), dtype=np.int64, count=len(sources))
        s_w = np.maximum(np.fromiter(sources.values(), dtype=np.float64, count=len(sources)), 1e-9)
        counts = np.bincount(src, minlength=n)
        indptr = np.concatenate([[0], np.cumsum(counts), [len(src) + len(s_dst)]])
        matrix = csr_matrix(
            (np.concatenate([np.maximum(w, 1e-9), s_w]), np.concatenate([dst, s_dst]), indptr), shape=(n + 1, n + 1))
        dist, pred = dijkstra(matrix, indices=n, return_predecessors=True)
        return dist[:n], pred[:n]

    def _finish(self, starts, goals, layers, hz: _Hazards | None, k: int):
        """
        Varışa en erken ulaşım. layers[j] = j tehlikeyle ulaşılan süreler (hz None ise tek katman).
        Dönüş: (süre, varış (kenar, offset), önceki kenar veya None, önceki katman, başlangıç) ya da None.
        """
        best = None
        for e, t, extra in goals:
            partial = t * self.time[e] + extra
            here = len(hz.between(e, 0, t)) if hz else 0
            if k - here >= 0:
                dist = layers[k - here][0]
                a, b = self._in_ptr[e], self._in_ptr[e + 1]
                if b > a:
                    via = dist[self._in_src[a:b]] + self._in_s[a:b]
                    i = int(via.argmin())
                    if np.isfinite(via[i]) and (best is None or via[i] + partial < best[0]):
                        best = (float(via[i] + partial), (e, t), int(self._in_src[a + i]), k - here, None)
            # Başlangıç ve varış aynı yol parçasında ve varış ileride.
            for se, st, s_extra in starts:
                if se == e and st <= t and (hz is None or len(hz.between(e, st, t)) == k):
                    direct = (t - st) * self.time[e] + s_extra + extra
                    if best is None or direct < best[0]:
                        best = (float(direct), (e, t), None, 0, (se, st))
        return best

    def _trace(self, found, layers, starts, hz: _Hazards) -> Route:
        _, (goal_e, goal_t), prev, k, direct = found
        if direct is not None:
            parts = [(goal_e, direct[1], goal_t)]
        else:
            chain = []
            e = prev
            while True:
                chain.append(e)
                _, pred, jump = layers[k]
                p = int(pred[e])
                if p != self.n and p >= 0:
                    e = p
                elif e in jump:  # bir tehlikeli kenardan geçerek bu katmana girildi
                    k, e = jump[e]
                else:
                    break
            chain.reverse()
            first_t = min((s for s in starts if s[0] == chain[0]), key=lambda s: s[2])[1]
            parts = [(chain[0], first_t, 1.0), *((e, 0.0, 1.0) for e in chain[1:]), (goal_e, 0.0, goal_t)]
        return self._to_route(parts, hz)

    def _to_route(self, parts, hz: _Hazards) -> Route:
        points: list[tuple[float, float]] = []
        ids: list[int] = []
        distance = duration = 0.0
        offsets: list[float] = []
        for (e, *_), (f, *_) in zip(parts, parts[1:]):
            a, b = self._in_ptr[f], self._in_ptr[f + 1]
            hit = np.flatnonzero(self._in_src[a:b] == e)
            duration += float(self._in_s[a + hit[0]])
        for e, a, b in parts:
            for offset, hazard_ids in hz.between(e, a, b):
                offsets.append(round(float(distance + (offset - a) * self.length[e]), 1))
                ids.extend(hazard_ids)
            distance += (b - a) * self.length[e]
            duration += (b - a) * self.time[e]
            for p in self._cut(e, a, b):
                if not points or points[-1] != p:
                    points.append(p)
        if len(points) == 1:
            points.append(points[0])
        return Route(float(distance), float(duration), list(dict.fromkeys(ids)), offsets,
                     bool(any(self.toll[e] for e, *_ in parts)), points, [e for e, *_ in parts])

    def _cut(self, e: int, a: float, b: float) -> list[tuple[float, float]]:
        lo, hi = self.geo_ptr[e], self.geo_ptr[e + 1]
        off, geo = self.point_offset[lo:hi], self.geo[lo:hi]

        def at(t):
            return float(np.interp(t, off, geo[:, 1])), float(np.interp(t, off, geo[:, 0]))

        i, j = bisect_right(off, a), bisect_left(off, b)
        inner = [(float(y), float(x)) for x, y in geo[i:j]]
        return [(round(y, 6), round(x, 6)) for y, x in [at(a), *inner, at(b)]]

    def routes(self, origin: tuple[float, float], destination: tuple[float, float],
               hazards: list[tuple[int, float, float]], max_detour: float = 0.30,
               heading: float | None = None) -> tuple[Route, Route]:
        """(en hızlı, en güvenli). heading: gidiş yönü (derece, kuzey=0), yolda yeniden hesaplarken verilir."""
        from_snaps = self._nearest(*origin, CANDIDATE_M)
        to_snaps = self._nearest(*destination, CANDIDATE_M)
        if from_snaps[0].distance_m > SNAP_MAX_M:
            raise RoutingError("no_road_near_origin")
        if to_snaps[0].distance_m > SNAP_MAX_M:
            raise RoutingError("no_road_near_destination")
        hz = self.match_hazards(hazards)

        # Aday yollardan uzak olanı seçmenin küçük bir bedeli var (1 m = 1 sn), yoksa yan yola atlayabilir.
        # Bu bedeller sadece seçim içindir; bildirilen süreye eklenmez.
        starts = []
        for e, t, d in self._directed(from_snaps):
            extra = d - from_snaps[0].distance_m
            if heading is not None and abs((self._bearing_at(e, t) - heading + 180) % 360 - 180) > 100:
                extra += HEADING_PENALTY_S
            starts.append((e, t, extra))
        goals = [(e, t, d - to_snaps[0].distance_m) for e, t, d in self._directed(to_snaps)]
        source = {}
        for e, t, extra in starts:
            cost = (1 - t) * self.time[e] + extra
            source[e] = min(cost, source.get(e, math.inf))

        layers = [(*self._dijkstra(source, None), {})]
        found = self._finish(starts, goals, layers, None, 0)
        if found is None:
            raise RoutingError("no_route")
        fastest = self._trace(found, layers, starts, hz)
        if fastest.hazard_count == 0:
            return fastest, fastest
        safest = self._safest(starts, goals, hz, fastest, fastest.duration_s * (1 + max_detour))
        return fastest, safest or fastest

    def _safest(self, starts, goals, hz: _Hazards, fastest: Route, limit_s: float) -> Route | None:
        free = hz.count[self.turn_dst] == 0  # tehlikesiz kenara giren geçişler
        risky = np.flatnonzero(~free)
        layers = []
        for k in range(fastest.hazard_count):
            sources: dict[int, float] = {}
            jump: dict[int, tuple[int, int]] = {}
            for e, t, extra in starts:
                if len(hz.between(e, t, 1.0)) == k:
                    cost = (1 - t) * self.time[e] + extra
                    if cost < sources.get(e, math.inf):
                        sources[e] = cost
            for a in risky:  # tehlikeli kenardan geçerek alt katmandan bu katmana
                e, p = int(self.turn_dst[a]), int(self.turn_src[a])
                below = k - int(hz.count[e])
                if below >= 0:
                    cost = layers[below][0][p] + self.arc_w[a]
                    if cost < sources.get(e, math.inf):
                        sources[e], jump[e] = float(cost), (below, p)
            if sources:
                dist, pred = self._dijkstra(sources, free)
            else:
                dist, pred = np.full(self.n, np.inf), np.full(self.n, -9999)
            layers.append((dist, pred, jump))
            found = self._finish(starts, goals, layers, hz, k)
            if found is not None:
                route = self._trace(found, layers, starts, hz)
                if route.duration_s <= limit_s:
                    return route
        return None


@lru_cache(maxsize=1)
def get_network(path: Path = GRAPH_PATH) -> RoadNetwork:
    with np.load(path) as data:
        return RoadNetwork({k: data[k] for k in data.files})
