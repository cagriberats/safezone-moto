"""OpenStreetMap yol verisinden rota ağı üretir: data/kocaeli_roads.json -> data/kocaeli_graph.npz

Çalıştırma (proje klasöründe):
    venv\\Scripts\\python.exe -m routing.build

Sadece yol verisi ya da buradaki kurallar değişince gerekir. Sunucu yalnızca .npz dosyasını okur.
Veri: © OpenStreetMap katkıcıları (ODbL).

Veri Overpass API'den alındı (TR-41): motorway..living_street ve bağlantı yolları, ayrıca highway=service
(otopark içi / site girişi gibi service=* etiketliler ve özel yollar hariç), bunlara bağlı dönüş yasakları.

Ağ "kenar tabanlıdır": durumlar yönlü yol parçaları, geçişler kavşaktaki dönüşlerdir. Böylece dönüş
yasakları ve U dönüşü kuralı doğrudan uygulanır.
"""

import json
import math
from collections import Counter, defaultdict
from pathlib import Path

import numpy as np
from scipy.sparse import csr_matrix
from scipy.sparse.csgraph import connected_components

DATA_DIR = Path(__file__).resolve().parent / "data"
ROADS_PATH = DATA_DIR / "kocaeli_roads.json"
GRAPH_PATH = DATA_DIR / "kocaeli_graph.npz"

M_PER_DEG_LAT = 111_320.0

# maxspeed etiketi olmayan yollar için varsayılan sınır (km/sa). VARSAYIM: Kocaeli yollarının ~%96'sında etiket yok.
DEFAULT_LIMIT_KMH = {
    "motorway": 120, "trunk": 90, "primary": 70, "secondary": 60, "tertiary": 50,
    "unclassified": 50, "residential": 30, "living_street": 20, "service": 20,
    "motorway_link": 60, "trunk_link": 50, "primary_link": 45, "secondary_link": 40, "tertiary_link": 40,
}
MAX_KMH = 100.0  # motosiklet için üst sınır (varsayım)
REALISTIC_FACTOR = 0.85  # ortalama hız sınırın altında kalır (varsayım; canlı trafik verisi yok)
UNPAVED = {"unpaved", "dirt", "gravel", "ground", "earth", "sand", "mud"}
UNPAVED_MAX_KMH = 25.0

TURN_PENALTY_S = 5.0  # kavşakta 45 dereceden keskin dönüş
SHARP_TURN_PENALTY_S = 10.0  # 135 dereceden keskin
BLOCKED = {"no", "private", "delivery", "permit"}


def _allowed(tags: dict) -> bool:
    """Motosiklet girebilir mi? En özel etiket kazanır."""
    for key in ("motorcycle", "motor_vehicle", "vehicle", "access"):
        if key in tags:
            return tags[key] not in BLOCKED
    return True


def _directions(tags: dict) -> tuple[bool, bool]:
    """(ileri, geri) yönde sürülebilir mi?"""
    oneway = tags.get("oneway")
    if oneway in ("yes", "true", "1"):
        return True, False
    if oneway == "-1":
        return False, True
    if oneway in ("reversible", "alternating"):
        return False, False  # yönü saate göre değişir: güvenli tarafta kal, kullanma
    if oneway != "no" and (tags.get("junction") in ("roundabout", "circular") or tags["highway"] == "motorway"):
        return True, False
    return True, True


def _speed_kmh(tags: dict) -> float:
    limit = DEFAULT_LIMIT_KMH[tags["highway"]]
    try:
        limit = float(tags["maxspeed"])
    except (KeyError, ValueError):
        pass
    speed = min(limit, MAX_KMH) * REALISTIC_FACTOR
    if tags.get("surface") in UNPAVED:
        speed = min(speed, UNPAVED_MAX_KMH)
    return max(speed, 5.0)


def _bearing(a: tuple[float, float], b: tuple[float, float]) -> float:
    k = math.cos(math.radians(a[1]))
    return math.degrees(math.atan2((b[0] - a[0]) * k, b[1] - a[1])) % 360


def _length(points: list[tuple[float, float]]) -> float:
    total = 0.0
    for (x1, y1), (x2, y2) in zip(points, points[1:]):
        k = math.cos(math.radians((y1 + y2) / 2))
        total += math.hypot((x2 - x1) * k, y2 - y1) * M_PER_DEG_LAT
    return total


def build(osm: dict) -> dict:
    elements = osm["elements"]
    coords = {e["id"]: (e["lon"], e["lat"]) for e in elements if e["type"] == "node"}
    ways = [e for e in elements if e["type"] == "way" and _allowed(e["tags"])]
    relations = [e for e in elements if e["type"] == "relation"]

    # --- dönüş yasakları (kavşağı tek nokta olanlar) ---
    restrictions = []
    skipped = 0
    for r in relations:
        kind = r["tags"].get("restriction", "")
        members = defaultdict(list)
        for m in r["members"]:
            members[m["role"]].append((m["type"], m["ref"]))
        via = members["via"]
        simple = len(members["from"]) == 1 and len(members["to"]) == 1 and len(via) == 1 and via[0][0] == "node"
        if "motorcycle" in r["tags"].get("except", ""):
            continue
        if not simple or not kind.startswith(("no_", "only_")):
            skipped += 1
            continue
        restrictions.append((kind, members["from"][0][1], via[0][1], members["to"][0][1]))
    via_nodes = {r[2] for r in restrictions}

    # --- yolları kavşaklarda böl ---
    use = Counter(n for w in ways for n in w["nodes"])
    junction = {n for n, c in use.items() if c > 1} | {w["nodes"][i] for w in ways for i in (0, -1)} | via_nodes

    start, end, way_id, time_s, length_m, b_in, b_out, rev, toll = [], [], [], [], [], [], [], [], []
    geometry: list[list[tuple[float, float]]] = []

    def add(nodes, points, way, speed, is_toll):
        start.append(nodes[0])
        end.append(nodes[-1])
        way_id.append(way["id"])
        length = _length(points)
        length_m.append(length)
        time_s.append(length / (speed / 3.6))
        b_in.append(_bearing(points[0], points[1]))
        b_out.append(_bearing(points[-2], points[-1]))
        toll.append(is_toll)
        geometry.append(points)
        rev.append(-1)
        return len(start) - 1

    for w in ways:
        forward, backward = _directions(w["tags"])
        if not (forward or backward):
            continue
        speed = _speed_kmh(w["tags"])
        is_toll = w["tags"].get("toll") == "yes"
        nodes = w["nodes"]
        cut = [i for i, n in enumerate(nodes) if n in junction]
        for a, b in zip(cut, cut[1:]):
            part = nodes[a:b + 1]
            points = [coords[n] for n in part]
            if _length(points) == 0:
                continue
            f = add(part, points, w, speed, is_toll) if forward else -1
            r = add(part[::-1], points[::-1], w, speed, is_toll) if backward else -1
            if f >= 0 and r >= 0:
                rev[f], rev[r] = r, f

    # --- geçişler (dönüşler) ---
    out_edges, in_edges = defaultdict(list), defaultdict(list)
    for e, (s, t) in enumerate(zip(start, end)):
        out_edges[s].append(e)
        in_edges[t].append(e)

    banned, only = set(), {}
    for kind, from_way, via, to_way in restrictions:
        sources = [e for e in in_edges[via] if way_id[e] == from_way]
        targets = [e for e in out_edges[via] if way_id[e] == to_way]
        for s in sources:
            if kind.startswith("no_"):
                banned.update((s, t) for t in targets)
            elif targets:
                only.setdefault(s, set()).update(targets)

    src, dst, turn = [], [], []
    for node, incoming in in_edges.items():
        outgoing = out_edges[node]
        for i in incoming:
            exits = [o for o in outgoing if o != rev[i]]
            if not exits and rev[i] >= 0:
                exits = [rev[i]]  # çıkmaz sokak: tek seçenek geri dönmek
            for o in exits:
                if (i, o) in banned or (i in only and o not in only[i]):
                    continue
                angle = abs((b_in[o] - b_out[i] + 180) % 360 - 180)
                penalty = 0.0
                if len(outgoing) > 2 or angle > 135:
                    penalty = SHARP_TURN_PENALTY_S if angle > 135 else TURN_PENALTY_S if angle > 45 else 0.0
                src.append(i)
                dst.append(o)
                turn.append(penalty)

    # --- sadece her yerden her yere gidilebilen ana parça (kopuk adacıklar rota dışı) ---
    n = len(start)
    count, label = connected_components(
        csr_matrix((np.ones(len(src)), (src, dst)), shape=(n, n)), directed=True, connection="strong")
    keep = label == np.bincount(label).argmax()
    new_id = np.where(keep, np.cumsum(keep) - 1, -1)
    kept = np.flatnonzero(keep)

    rev_arr = np.array(rev)[kept]
    rev_arr = np.where(rev_arr >= 0, new_id[rev_arr], -1)
    src, dst, turn = new_id[np.array(src)], new_id[np.array(dst)], np.array(turn, dtype=np.float32)
    ok = (src >= 0) & (dst >= 0)
    src, dst, turn = src[ok], dst[ok], turn[ok]
    order = np.lexsort((dst, src))

    parts = [geometry[e] for e in kept]
    stats = {
        "ways": len(ways), "edges": int(len(kept)), "dropped_edges": int(n - len(kept)), "turns": int(ok.sum()),
        "components": int(count), "restrictions": len(restrictions), "skipped_restrictions": skipped,
        "banned_turns": len(banned), "osm_timestamp": osm["osm3s"]["timestamp_osm_base"],
    }
    return {
        "time_s": np.array(time_s)[kept], "length_m": np.array(length_m)[kept], "rev": rev_arr,
        "way_id": np.array(way_id)[kept], "bearing_in": np.array(b_in)[kept], "bearing_out": np.array(b_out)[kept],
        "toll": np.array(toll)[kept],
        "geo_ptr": np.concatenate([[0], np.cumsum([len(p) for p in parts])]),
        "geo": np.array([xy for p in parts for xy in p]),
        "turn_src": src[order], "turn_dst": dst[order], "turn_s": turn[order],
        "banned": np.array([(new_id[a], new_id[b]) for a, b in banned if keep[a] and keep[b]]).reshape(-1, 2),
        "stats": np.array(json.dumps(stats)),
    }


def main() -> None:
    osm = json.loads(ROADS_PATH.read_text(encoding="utf-8"))
    graph = build(osm)
    np.savez_compressed(GRAPH_PATH, **graph)
    print(json.dumps(json.loads(str(graph["stats"])), indent=2))
    print(f"{GRAPH_PATH} yazıldı ({GRAPH_PATH.stat().st_size / 1e6:.1f} MB)")


if __name__ == "__main__":
    main()
