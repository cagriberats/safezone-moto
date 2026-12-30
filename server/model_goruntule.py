"""xgboost_pothole_detector.joblib dosyasını okunabilir bir HTML sayfasına çevirir ve tarayıcıda açar.

Model dosyasını sadece okur, değiştirmez. Çalıştırma: modeli_ac.bat dosyasına çift tıkla.
"""

import json
import math
import sys
import webbrowser
from pathlib import Path

import joblib
import pandas as pd

HERE = Path(__file__).resolve().parent
MODEL = HERE / "xgboost_pothole_detector.joblib"
SAMPLES = HERE / "model_predictions_output.csv"
TEMPLATE = HERE / "model_goruntule_sablon.html"
OUTPUT = HERE / "model_goruntule.html"


def build() -> Path:
    model = joblib.load(MODEL)
    booster = model.get_booster()
    names = [str(n) for n in model.feature_names_in_]
    config = json.loads(booster.save_config())
    base = float(config["learner"]["learner_model_param"]["base_score"].strip("[]"))
    rows = pd.read_csv(SAMPLES)
    data = {
        "features": names,
        "importance": [float(v) for v in model.feature_importances_],
        "params": {k: v for k, v in model.get_params().items() if isinstance(v, (int, float, str)) and v == v},
        "base": math.log(base / (1 - base)),
        "trees": [json.loads(t) for t in booster.get_dump(dump_format="json")],
        # Test verisinden örnekler: gerçek etiketi ve modelin Python'da verdiği olasılık ile birlikte.
        "samples": [
            {"x": [float(r[n]) for n in names], "label": int(r["true_label"]), "p": float(r["pothole_probability"])}
            for _, r in rows.head(200).iterrows()
        ],
    }
    html = TEMPLATE.read_text(encoding="utf-8").replace("__MODEL__", json.dumps(data))
    OUTPUT.write_text(html, encoding="utf-8")
    return OUTPUT


if __name__ == "__main__":
    path = build()
    print(f"Hazır: {path}")
    if "--no-open" not in sys.argv:
        webbrowser.open(path.as_uri())
