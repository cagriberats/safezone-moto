# SafeZone Moto

Motosiklet sürücüleri için yol tehlikesi tespiti ve güvenli rota denemesi. ESP32 + MPU6050 sensörü titreşimi ölçer, Android uygulaması sunucuya gönderir, XGBoost modeli yolun normal mi bozuk mu olduğunu tahmin eder. Bulunan çukurlar haritaya kaydedilir ve Kocaeli için **en hızlı** ile **en güvenli** rota hesaplanır.

> **Deneme projesidir.** Gerçek sürüş güvenliği için kullanmayın.

## Klasörler

| Klasör | İçinde ne var? |
|---|---|
| [`server/`](server/) | Python sunucusu (FastAPI): model, tehlike kayıtları, rota hesabı, Bluetooth köprüsü |
| [`android/`](android/) | Android uygulaması (Kotlin, Jetpack Compose, MapLibre) |
| [`esp32/`](esp32/) | ESP32 + MPU6050 yazılımı (Arduino) |

## Nasıl çalışır?

```
MPU6050 → ESP32 ──Bluetooth──▶ Android uygulaması ──/predict──▶ XGBoost modeli
                  (emülatörde        ├──/hazards──▶ SQLite tehlike kayıtları
                   ble_bridge.py)    └──/route────▶ en hızlı ve en güvenli rota
```

- **Tespit:** 10 ölçüm (yaklaşık 2 saniye) ve hız sunucuya gider, 14 özellik hesaplanır, model karar verir.
- **"Bildir" komutu:** Sürüşte "bildir" denince o yer işaretlenir, sürüş bitince türü sorulur.
- **En güvenli rota:** Süresi en hızlının en fazla %30 üstünde olan rotalar içinde en az çukurdan geçendir.

## Kurulum (Windows)

Gerekenler: Python 3.11, Android Studio, Arduino IDE (ESP32 kart desteğiyle).

**1. Sunucu**

```bat
cd server
start_backend.bat setup
start_backend.bat
```

Kontrol: <http://127.0.0.1:8000/health>

**2. ESP32:** `esp32/safezone_moto_ble/safezone_moto_ble.ino` dosyasını karta yükleyin. MPU6050 bağlantısı: SDA → GPIO 21, SCL → GPIO 22.

**3. Android:** Android Studio'da **`android`** klasörünü açın (deponun kökünü değil). Emülatör için ek ayar gerekmez. Gerçek telefon için `android/local.properties` dosyasına [`local.properties.example`](android/local.properties.example) içindeki satırları ekleyin.

**4. Emülatörde gerçek sensör:** Emülatör Bluetooth kullanamaz; bilgisayarın Bluetooth'u için `server/start_ble_bridge.bat` dosyasını açık tutun ve `local.properties` içinde `safezone.sensorBridge` satırını ayarlayın.

## Testler

```bat
cd server
venv\Scripts\python.exe -m unittest discover -s tests

cd ..\android
gradlew.bat testDebugUnitTest
```

## Bilinen sınırlar

- Modelin gerçek yoldaki başarısı ölçülmedi. Yanlış alarm verebilir; hız ve sensörün duruş açısı kararı etkiler.
- Rota süreleri tahmindir, canlı trafik içermez.
- API'de kimlik doğrulama yoktur. İnternete açmayın, yalnızca yerel ağda kullanın.
- "Bildir" komutu Android'in ses tanıma servisini kullanır; ses internet üzerinden işlenebilir.

## Kaynaklar

- **Model, eğitim notebook'u, sunum ve tahmin çıktısı:** [Anna Kyloni](https://github.com/Anna-Kyloni/pothole-road-anomaly-telemetry-ml). Hazır alınmıştır, bu projede eğitilmemiştir; hakları yazarına aittir. Ayrıntılar: [`server/MODEL.md`](server/MODEL.md)
- **Yol verisi:** © [OpenStreetMap katkıcıları](https://www.openstreetmap.org/copyright), ODbL 1.0
- **Harita görüntüsü:** [OpenFreeMap](https://openfreemap.org)
- **Kocaeli il sınırı:** [geoBoundaries](https://www.geoboundaries.org)
