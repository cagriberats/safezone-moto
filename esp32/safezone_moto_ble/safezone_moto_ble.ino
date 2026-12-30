
#include <Wire.h>
#include <BLEDevice.h>
#include <BLEServer.h>
#include <BLEUtils.h>
#include <BLE2902.h>

// ---- Donanim ---------------------------------------------------------------
#define SDA_PIN 21
#define SCL_PIN 22
#define MPU_ADDR 0x68

// ---- BLE -------------------------------------------------------------------
#define DEVICE_NAME "SafeZone_Moto"
#define SERVICE_UUID "b7039a3c-a94b-4c75-8cfe-b67c1475c1cd"
#define IMU_CHAR_UUID "b6ad04ab-fa5f-43a4-8c67-6888ca3904bd"
#define INFO_CHAR_UUID "339c12c4-55a7-4af0-a57d-cc0ee5fb090d"

#define FW_VERSION "safezone-imu/1.0"
#define PROTOCOL_VERSION 1

// ---- Olcum ayarlari ----------------------------------------------------------
#define SAMPLE_RATE_HZ 20
#define SAMPLE_PERIOD_MS (1000 / SAMPLE_RATE_HZ)
// MPU6050 kayit degerleri ve bunlara karsilik gelen olcekler (datasheet).
#define ACCEL_CONFIG_VALUE 0x08  // AFS_SEL=1 -> +-4 g
#define ACCEL_LSB_PER_G 8192
#define GYRO_CONFIG_VALUE 0x08  // FS_SEL=1 -> +-500 derece/sn
#define GYRO_LSB_PER_DPS_TEXT "65.5"
#define DLPF_CONFIG_VALUE 0x03  // ~44 Hz ivme / ~42 Hz jiroskop filtresi

BLEServer *server = nullptr;
BLECharacteristic *imuChar = nullptr;
BLECharacteristic *infoChar = nullptr;

volatile uint32_t connectedClients = 0;
bool mpuOk = false;
uint8_t whoAmI = 0;
uint16_t seq = 0;
bool readErrorSinceLastPacket = false;
uint32_t nextSampleAt = 0;
uint32_t lastReinitTry = 0;
uint32_t lastSerialLog = 0;
uint32_t sentSinceLog = 0;
uint32_t readErrors = 0;
uint32_t zeroReads = 0;

// ---- MPU6050 -----------------------------------------------------------------
bool mpuWrite(uint8_t reg, uint8_t value) {
  Wire.beginTransmission(MPU_ADDR);
  Wire.write(reg);
  Wire.write(value);
  return Wire.endTransmission() == 0;
}

bool mpuRead(uint8_t reg, uint8_t *buf, uint8_t len) {
  Wire.beginTransmission(MPU_ADDR);
  Wire.write(reg);
  if (Wire.endTransmission(false) != 0) return false;
  if (Wire.requestFrom((uint8_t)MPU_ADDR, len, (uint8_t) true) != len) return false;
  for (uint8_t i = 0; i < len; i++) buf[i] = Wire.read();
  return true;
}

bool mpuInit() {
  // Once tam sifirla, sonra dahili 8 MHz saatle uyandir (0x00). Not: jiroskop PLL saati (0x01)
  // bazi klon modullerde olcumu tamamen durduruyor (tum degerler 0 kaliyor); eski calisan sketch de 0x00 kullaniyordu.
  if (!mpuWrite(0x6B, 0x80)) return false;  // DEVICE_RESET
  delay(100);
  if (!mpuWrite(0x6B, 0x00)) return false;  // uyan, dahili saat
  if (!mpuWrite(0x6C, 0x00)) return false;  // tum eksenler acik (standby yok)
  delay(10);
  if (!mpuRead(0x75, &whoAmI, 1)) return false;  // WHO_AM_I
  bool ok = mpuWrite(0x1A, DLPF_CONFIG_VALUE)    // CONFIG: DLPF
            && mpuWrite(0x19, 0x00)              // SMPLRT_DIV (DLPF acikken ic hiz 1 kHz)
            && mpuWrite(0x1B, GYRO_CONFIG_VALUE)
            && mpuWrite(0x1C, ACCEL_CONFIG_VALUE);
  if (!ok) return false;
  // Ayarlarin gercekten yazildigini dogrula (sahte/klon modullerde sorun cikabiliyor).
  uint8_t g = 0, a = 0;
  if (!mpuRead(0x1B, &g, 1) || !mpuRead(0x1C, &a, 1)) return false;
  if ((g & 0x18) != (GYRO_CONFIG_VALUE & 0x18) || (a & 0x18) != (ACCEL_CONFIG_VALUE & 0x18)) return false;
  // Sensor gercekten olcuyor mu? Yercekimi yuzunden ivme vektoru asla sifir olamaz.
  delay(50);
  uint8_t raw[6];
  if (!mpuRead(0x3B, raw, 6)) return false;
  int16_t ax = (int16_t)((raw[0] << 8) | raw[1]);
  int16_t ay = (int16_t)((raw[2] << 8) | raw[3]);
  int16_t az = (int16_t)((raw[4] << 8) | raw[5]);
  int32_t sum = abs((int32_t)ax) + abs((int32_t)ay) + abs((int32_t)az);
  if (sum < ACCEL_LSB_PER_G / 4) {  // < ~0.25 g: olcum yok
    Serial.printf("MPU6050 cevap veriyor ama olcum yok (ax=%d ay=%d az=%d).\n", ax, ay, az);
    return false;
  }
  return true;
}

void updateInfo() {
  char json[200];
  snprintf(json, sizeof(json),
           "{\"fw\":\"%s\",\"proto\":%d,\"rate_hz\":%d,\"accel_lsb_per_g\":%d,"
           "\"gyro_lsb_per_dps\":%s,\"mpu_ok\":%s,\"whoami\":\"0x%02X\"}",
           FW_VERSION, PROTOCOL_VERSION, SAMPLE_RATE_HZ, ACCEL_LSB_PER_G,
           GYRO_LSB_PER_DPS_TEXT, mpuOk ? "true" : "false", whoAmI);
  if (infoChar) infoChar->setValue((uint8_t *)json, strlen(json));
}

void tryInitMpu() {
  bool ok = mpuInit();
  if (ok != mpuOk) {
    mpuOk = ok;
    updateInfo();
  }
  Serial.printf(ok ? "MPU6050 hazir (WHO_AM_I=0x%02X, +-4g, +-500 dps, %d Hz)\n"
                   : "MPU6050 bulunamadi / ayarlanamadi (WHO_AM_I=0x%02X). Kablolari kontrol et; 1 sn sonra tekrar.\n",
                whoAmI, SAMPLE_RATE_HZ);
}

// ---- BLE ---------------------------------------------------------------------
class ServerCallbacks : public BLEServerCallbacks {
  void onConnect(BLEServer *s) override {
    connectedClients++;
    Serial.println("BLE: istemci baglandi");
  }
  void onDisconnect(BLEServer *s) override {
    if (connectedClients > 0) connectedClients--;
    Serial.println("BLE: baglanti kesildi, yeniden yayin yapiliyor");
    BLEDevice::startAdvertising();
  }
};

void putU16(uint8_t *p, uint16_t v) { p[0] = v & 0xFF; p[1] = v >> 8; }
void putU32(uint8_t *p, uint32_t v) { for (int i = 0; i < 4; i++) p[i] = (v >> (8 * i)) & 0xFF; }

void setup() {
  Serial.begin(115200);
  delay(200);
  Serial.println();
  Serial.println("SafeZone Moto IMU firmware " FW_VERSION);

  Wire.begin(SDA_PIN, SCL_PIN);
  Wire.setClock(400000);  // 14 bayt okuma ~0.4 ms

  BLEDevice::init(DEVICE_NAME);
  server = BLEDevice::createServer();
  server->setCallbacks(new ServerCallbacks());

  BLEService *service = server->createService(SERVICE_UUID);
  imuChar = service->createCharacteristic(IMU_CHAR_UUID, BLECharacteristic::PROPERTY_NOTIFY);
#if defined(CONFIG_BLUEDROID_ENABLED)
  imuChar->addDescriptor(new BLE2902());  // NimBLE bunu kendisi ekler
#endif
  infoChar = service->createCharacteristic(INFO_CHAR_UUID, BLECharacteristic::PROPERTY_READ);

  tryInitMpu();
  updateInfo();

  service->start();
  BLEAdvertising *adv = BLEDevice::getAdvertising();
  adv->addServiceUUID(SERVICE_UUID);
  adv->setScanResponse(true);
  BLEDevice::startAdvertising();
  Serial.println("BLE yayinda: '" DEVICE_NAME "'");

  nextSampleAt = millis();
}

void loop() {
  uint32_t now = millis();

  if (!mpuOk) {
    if (now - lastReinitTry >= 1000) {
      lastReinitTry = now;
      tryInitMpu();
    }
    delay(5);
    return;
  }

  if ((int32_t)(now - nextSampleAt) < 0) {
    delay(1);
    return;
  }
  nextSampleAt += SAMPLE_PERIOD_MS;
  // Cok geride kaldiysak (ornegin uzun bir BLE islemi) yakalamaya calisma, ritmi sifirla.
  if ((int32_t)(now - nextSampleAt) > (int32_t)(5 * SAMPLE_PERIOD_MS)) nextSampleAt = now + SAMPLE_PERIOD_MS;

  uint8_t raw[14];
  if (!mpuRead(0x3B, raw, 14)) {
    readErrors++;
    readErrorSinceLastPacket = true;
    if (readErrors % 20 == 0) {  // ~1 sn surekli hata: sensoru yeniden baslat
      mpuOk = false;
      updateInfo();
      Serial.println("MPU6050 okunamiyor; yeniden baslatilacak.");
    }
    return;  // bu olcum icin paket YOK (seq artmaz)
  }
  readErrors = 0;

  // Tum 12 veri bayti tam 0 ise sensor olcmeyi birakmis demektir (gercek sensorde gurultu ve yercekimi olur).
  // Sahte "0" paketi gonderme; 10 kez ust uste olursa sensoru yeniden baslat.
  bool allZero = true;
  for (int i = 0; i < 14; i++) {
    if (i == 6 || i == 7) continue;  // sicaklik
    if (raw[i] != 0) { allZero = false; break; }
  }
  if (allZero) {
    readErrorSinceLastPacket = true;
    if (++zeroReads >= 10) {
      zeroReads = 0;
      mpuOk = false;
      updateInfo();
      Serial.println("MPU6050 surekli 0 okuyor; yeniden baslatilacak.");
    }
    return;
  }
  zeroReads = 0;

  // raw: ax ay az temp gx gy gz (big-endian int16)
  uint8_t pkt[20];
  pkt[0] = PROTOCOL_VERSION;
  pkt[1] = readErrorSinceLastPacket ? 0x01 : 0x00;
  putU16(pkt + 2, seq);
  putU32(pkt + 4, now);
  const uint8_t order[6] = {0, 2, 4, 8, 10, 12};  // sicaklik (6) atlanir
  for (int i = 0; i < 6; i++) {
    int16_t v = (int16_t)((raw[order[i]] << 8) | raw[order[i] + 1]);
    putU16(pkt + 8 + 2 * i, (uint16_t)v);
  }
  seq++;
  readErrorSinceLastPacket = false;

  if (connectedClients > 0) {
    imuChar->setValue(pkt, sizeof(pkt));
    imuChar->notify();
    sentSinceLog++;
  }

  if (now - lastSerialLog >= 1000) {
    int16_t az = (int16_t)((raw[4] << 8) | raw[5]);
    Serial.printf("seq=%u istemci=%u gonderilen/sn=%u az=%.2fg\n", seq, connectedClients, sentSinceLog,
                  az / (float)ACCEL_LSB_PER_G);
    lastSerialLog = now;
    sentSinceLog = 0;
  }
}
