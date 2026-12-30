# SafeZone Moto

Motosiklet sürücüleri için yol tehlikesi ve güvenli rota sunucusu. ESP32 + MPU6050 sensöründen gelen titreşimi XGBoost modeliyle değerlendirir, tehlikeleri SQLite'a kaydeder ve Kocaeli için **en hızlı** ile **en güvenli** (en az çukurlu) rotayı hesaplar.

> **Deneme projesidir.** Gerçek sürüş güvenliği için kullanmayın. Bu klasör sunucu tarafıdır; projenin tamamı için [ana README](../README.md) dosyasına bakın.

## Nasıl çalışır?

```
ESP32 + MPU6050 --Bluetooth--> Android uygulaması --/predict--> model
                                      |--/hazards--> SQLite kayıtları
                                      '--/route----> en hızlı ve en güvenli rota
```

| Klasör / dosya | Görevi |
|---|---|
| `api.py` | FastAPI uygulaması. `/predict`: 10 ölçüm + hız → 14 özellik → model |
| `hazards/` | Tehlike kayıtları, yakındakileri bulma, Kocaeli sınır kontrolü |
| `routing/` | OpenStreetMap yol ağı ve rota hesabı |
| `ble_bridge.py` | Emülatör için: ESP32 verisini bilgisayarın Bluetooth'undan uygulamaya taşır |
| `model_goruntule.py` | Modelin 100 karar ağacını tarayıcıda gösterir (`modeli_ac.bat`) |
| `scripts/route_benchmark.py` | Hızlı ve güvenli rotayı çok sayıda yolculukta karşılaştırır |
| `tests/` | Otomatik testler |

**En güvenli rota:** süresi en hızlı rotanın en fazla %30 üstünde olan rotalar içinde en az çukurdan geçendir. `other` (diğer tehlike) kayıtları yalnızca haritada görünür, rotayı etkilemez.

## Kurulum (Windows, Python 3.11)

```bat
start_backend.bat setup
start_backend.bat
```

Kontrol: <http://127.0.0.1:8000/health>, API dokümanı: <http://127.0.0.1:8000/docs>

Testler:

```bat
venv\Scripts\python.exe -m unittest discover -s tests
```

## Ölçülen sonuçlar

60 yapay çukur ve 300 yolculukla yapılan karşılaştırmada güvenli rota %95 daha az çukurdan geçti; süre artışı ortanca %10, en fazla %29 oldu.

## Bilinen sınırlar

- Modelin %80,9 test doğruluğu büyük olasılıkla iyimserdir: etiketler yolculuk bazında verilmiş, aynı yolculuğun komşu satırları hem eğitime hem teste düşmüştür.
- Model yanlış alarm verebilir; hız ve sensörün duruş açısı kararı etkiler.
- Rota süreleri canlı trafik içermez.
- API'de kimlik doğrulama yoktur. İnternete açmayın, yalnızca yerel ağda kullanın.

## Kaynaklar

- **Model, eğitim notebook'u, sunum ve tahmin çıktısı:** [Anna Kyloni, pothole-road-anomaly-telemetry-ml](https://github.com/Anna-Kyloni/pothole-road-anomaly-telemetry-ml). Hazır alınmıştır, bu projede eğitilmemiştir; hakları yazarına aittir. Ayrıntılar [MODEL.md](MODEL.md) dosyasında.
- **Eğitim verisi:** Kaggle, `dextergoes/pothole-sensor-data`
- **Kocaeli il sınırı:** [geoBoundaries](https://www.geoboundaries.org) (OpenStreetMap kaynaklı)
- **Yol ağı ve harita verisi:** © [OpenStreetMap katkıcıları](https://www.openstreetmap.org/copyright), ODbL 1.0. `routing/data/kocaeli_graph.npz` bu veriden türetilmiştir.
