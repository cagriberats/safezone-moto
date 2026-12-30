"""En hızlı / en güvenli rotayı İzmit'te çok sayıda rastgele yolculukta ölçer.

    venv\\Scripts\\python.exe scripts\\route_benchmark.py                 # veritabanındaki kayıtlarla
    venv\\Scripts\\python.exe scripts\\route_benchmark.py --simulate 60   # bellekte 60 rastgele çukurla (DB'ye yazılmaz)

Veritabanı sadece okunur.
"""

import argparse
import random
import statistics
import sys
import time
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent.parent))

from hazards import repository  # noqa: E402
from routing.engine import get_network  # noqa: E402

# İzmit merkez ve çevresi (Derince - Kartepe girişi)
LAT, LON = (40.735, 40.800), (29.830, 30.010)


def main() -> None:
    parser = argparse.ArgumentParser()
    parser.add_argument("--trips", type=int, default=300)
    parser.add_argument("--simulate", type=int, default=0, help="rastgele çukur sayısı (ana yollarda)")
    parser.add_argument("--seed", type=int, default=1)
    parser.add_argument("--max-detour", type=float, default=0.30)
    args = parser.parse_args()

    net = get_network()
    rng = random.Random(args.seed)
    inside = [(float(y), float(x)) for x, y in net.geo if LAT[0] < y < LAT[1] and LON[0] < x < LON[1]]
    trips = []
    while len(trips) < args.trips:
        a, b = rng.choice(inside), rng.choice(inside)
        if abs(a[0] - b[0]) + abs(a[1] - b[1]) > 0.02:  # en az ~2 km
            trips.append((a, b))

    if args.simulate:
        # Gerçekten kullanılan yollara koy: başka rastgele yolculukların rotası üzerinden seç.
        hazards = []
        while len(hazards) < args.simulate:
            r, _ = net.routes(rng.choice(inside), rng.choice(inside), [])
            hazards.append((len(hazards) + 1, *rng.choice(r.geometry)))
    else:
        hazards = repository.all_positions()

    matched = net.match_hazards(hazards)
    print(f"Çukur kaydı: {len(hazards)}  (yola uzak olduğu için sayılmayan: {len(matched.unmatched)})")

    took, affected, broken = [], [], 0
    total_fast = total_safe = 0
    for a, b in trips:
        t = time.perf_counter()
        fast, safe = net.routes(a, b, hazards, args.max_detour)
        took.append(time.perf_counter() - t)
        total_fast += fast.hazard_count
        total_safe += safe.hazard_count
        broken += safe.hazard_count > fast.hazard_count or safe.duration_s > fast.duration_s * (1 + args.max_detour) + 1e-6
        if fast.hazard_count:
            affected.append((fast, safe))

    print(f"Yolculuk: {len(trips)}  | en hızlı rotada çukur olan: {len(affected)}")
    print(f"Toplam çukur: en hızlı {total_fast}, en güvenli {total_safe}"
          + (f"  (%{100 * (1 - total_safe / total_fast):.0f} azalma)" if total_fast else ""))
    if affected:
        extra = [100 * (s.duration_s / f.duration_s - 1) for f, s in affected]
        print(f"Tamamen çukursuz yol bulunan: {sum(s.hazard_count == 0 for _, s in affected)}/{len(affected)}")
        print(f"Güvenli rotanın ek süresi: ortanca %{statistics.median(extra):.1f}, en fazla %{max(extra):.1f}")
    print(f"Kural ihlali (daha çok çukur veya süre sınırı aşımı): {broken}")
    print(f"Hesap süresi: ortanca {statistics.median(took) * 1000:.0f} ms, en uzun {max(took) * 1000:.0f} ms")


if __name__ == "__main__":
    main()
