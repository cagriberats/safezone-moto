
from contextlib import asynccontextmanager
from datetime import datetime, timezone
from pathlib import Path

from fastapi import FastAPI, HTTPException
from fastapi.responses import JSONResponse
from pydantic import BaseModel, ConfigDict, Field
from typing import List
import joblib
import pandas as pd
import numpy as np

from hazards import router as hazards_router
from hazards import database
from hazards.database import init_db
from hazards.region import REGION_NAME, get_region
from hazards.errors import register_error_handlers
from routing import router as routing_router
from routing.router import network_status

# XGBoost modelini yükle. Yol bu dosyaya göre: sunucu hangi klasörden başlatılırsa başlatılsın bulunur
# (eskiden göreli yoldu; proje klasörü dışından başlatınca açılışta FileNotFoundError ile kapanıyordu).
MODEL_PATH = Path(__file__).resolve().parent / "xgboost_pothole_detector.joblib"
model = joblib.load(MODEL_PATH)


@asynccontextmanager
async def lifespan(_app: FastAPI):
    # SQLite tablosu yoksa oluştur (safezone.db)
    init_db()
    region = get_region()  # sınır verisini açılışta yükle; dosya bozuksa sunucu hemen hata versin
    print(f"[SafeZone] Veritabanı: {database.get_db_path()}", flush=True)
    print(f"[SafeZone] Hizmet bölgesi: {REGION_NAME} ({region.vertex_count} noktalı il sınırı)", flush=True)
    print(f"[SafeZone] Rota yol ağı: {network_status()}", flush=True)
    yield


app = FastAPI(title="SafeZone Moto API", lifespan=lifespan)
app.include_router(hazards_router)
app.include_router(routing_router)
register_error_handlers(app)  # NaN/Infinity içeren hatalı isteklerde 500 yerine 422


class SensorSample(BaseModel):
    """Modelin eğitim birimleri: ivme g (iPhone/CoreMotion işaret kuralı: dururken yukarı eksen -1 g,
    telefon dik: yerçekimi Y'de), açısal hız rad/sn. Android uygulaması ESP32 verisini bu çerçeveye çevirir."""

    accelerometerX: float
    accelerometerY: float
    accelerometerZ: float
    gyroX: float
    gyroY: float
    gyroZ: float


class PredictionRequest(BaseModel):
    # Sadece API dokümantasyonundaki örnek istek; doğrulama davranışı değişmedi.
    model_config = ConfigDict(json_schema_extra={"examples": [{
        "speed": 9.7,
        "samples": [
            {"accelerometerX": 0.02, "accelerometerY": -0.01, "accelerometerZ": 1.0 + 0.05 * (i % 3),
             "gyroX": 0.5, "gyroY": -0.3, "gyroZ": 0.1}
            for i in range(10)
        ],
    }]})

    speed: float = Field(description="Hız, m/sn (eğitim verisindeki birim varsayımı; km/sa DEĞİL). 35 km/sa ≈ 9.7 m/sn.")
    samples: List[SensorSample] = Field(description="Tam 10 örnek, eskiden yeniye, ~5 Hz (≈2 sn)")


@app.get("/")
def home():
    return {"message": "SafeZone Moto API is running"}


@app.get("/health")
def health():
    """
    Sunucu ayakta mı? Android uygulaması ve start_backend.bat bunu kullanır.
    Veritabanı okunamıyorsa 503 döner.
    """
    try:
        database.ping()
        db_status = "ok"
    except Exception as exc:  # noqa: BLE001 - sağlık kontrolü hiçbir durumda çökmemeli
        db_status = f"error: {exc.__class__.__name__}"
    body = {
        "status": "ok" if db_status == "ok" else "degraded",
        "model_loaded": model is not None,
        "database": db_status,
        "routing": network_status(),
        "region": REGION_NAME,
        "time": datetime.now(timezone.utc).isoformat(),
    }
    return JSONResponse(body, status_code=200 if db_status == "ok" else 503)


@app.post("/predict")
def predict(request: PredictionRequest):

    if len(request.samples) != 10:
        raise HTTPException(
            status_code=400,
            detail="Exactly 10 sensor samples are required."
        )

    df = pd.DataFrame(
        [sample.model_dump() for sample in request.samples]
    )

    # Modelin eğitimindeki özellikleri hesapla
    df["accel_mag"] = np.sqrt(
        df["accelerometerX"]**2 +
        df["accelerometerY"]**2 +
        df["accelerometerZ"]**2
    )

    df["gyro_mag"] = np.sqrt(
        df["gyroX"]**2 +
        df["gyroY"]**2 +
        df["gyroZ"]**2
    )

    features = {
        "speed": request.speed,
        "accelerometerX": df["accelerometerX"].iloc[-1],
        "accelerometerY": df["accelerometerY"].iloc[-1],
        "accelerometerZ": df["accelerometerZ"].iloc[-1],
        "gyroX": df["gyroX"].iloc[-1],
        "gyroY": df["gyroY"].iloc[-1],
        "gyroZ": df["gyroZ"].iloc[-1],
        "accel_mag": df["accel_mag"].iloc[-1],
        "gyro_mag": df["gyro_mag"].iloc[-1],
        "accel_z_std": df["accelerometerZ"].std(ddof=1),
        "accel_mag_std": df["accel_mag"].std(ddof=1),
        "gyro_mag_std": df["gyro_mag"].std(ddof=1),
        "accel_z_mean": df["accelerometerZ"].mean(),
        "speed_mean": request.speed
    }

    columns = [
        "speed",
        "accelerometerX",
        "accelerometerY",
        "accelerometerZ",
        "gyroX",
        "gyroY",
        "gyroZ",
        "accel_mag",
        "gyro_mag",
        "accel_z_std",
        "accel_mag_std",
        "gyro_mag_std",
        "accel_z_mean",
        "speed_mean"
    ]

    X = pd.DataFrame([features], columns=columns)

    prediction = int(model.predict(X)[0])
    probabilities = model.predict_proba(X)[0]

    class_index = list(model.classes_).index(prediction)
    confidence = float(probabilities[class_index] * 100)

    result = (
        "ROAD_ANOMALY" if prediction == 1
        else "NORMAL_ROAD"
    )

    return {
        "prediction": prediction,
        "result": result,
        "confidence": round(confidence, 2)
    }
