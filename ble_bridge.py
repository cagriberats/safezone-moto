"""SafeZone Moto - ESP32 BLE -> Android emulator PC koprusu (SADECE GELISTIRME).

Neden: Android emulatorunun Bluetooth'u sanaldir, gercek ESP32'yi goremez. Bu betik
bilgisayarin GERCEK Bluetooth'u ile ESP32'ye baglanir ve aldigi 20 baytlik paketleri
HIC DEGISTIRMEDEN TCP ile uygulamaya iletir. Veri sahte degildir; sadece Bluetooth isini
telefon yerine bilgisayar yapar. Uygulamada kaynak "PC koprusu" diye gorunur.

Calistirma: start_ble_bridge.bat  (ya da: venv\\Scripts\\python.exe ble_bridge.py)
Emulator uygulamasi 10.0.2.2:8765'e baglanir (10.0.2.2 = emulatorden bilgisayarin 127.0.0.1'i).

TCP cercevesi: [tip u8][uzunluk u16 LE][veri]
  1 = bilgi JSON (ESP32'den okunan)   2 = IMU paketi (20 bayt, ESP32'den aynen)
  3 = kopru durumu JSON               4 = canlilik sinyali (1 sn'de bir)
Protokol: Android data/sensor/BridgeSensorLink.kt ve esp32/safezone_moto_ble ile ayni.
"""

import argparse
import asyncio
import json
import struct
import sys
import time

from bleak import BleakClient, BleakScanner

SERVICE_UUID = "b7039a3c-a94b-4c75-8cfe-b67c1475c1cd"
IMU_CHAR_UUID = "b6ad04ab-fa5f-43a4-8c67-6888ca3904bd"
INFO_CHAR_UUID = "339c12c4-55a7-4af0-a57d-cc0ee5fb090d"
LEGACY_SERVICE_UUID = "12345678-1234-1234-1234-123456789abc"
DEVICE_NAME = "SafeZone_Moto"

TYPE_INFO, TYPE_PACKET, TYPE_STATUS, TYPE_HEARTBEAT = 1, 2, 3, 4


def log(msg: str) -> None:
    print(f"[{time.strftime('%H:%M:%S')}] {msg}", flush=True)


def frame(kind: int, payload: bytes) -> bytes:
    return struct.pack("<BH", kind, len(payload)) + payload


class Bridge:
    def __init__(self) -> None:
        self.clients: set[asyncio.StreamWriter] = set()
        self.info: bytes | None = None
        self.status = {"esp32": "searching", "message": "ESP32 aranıyor"}
        self.packets = 0
        self.lost = 0
        self.last_seq: int | None = None

    # ---- TCP (uygulama tarafi) ----
    async def on_client(self, reader: asyncio.StreamReader, writer: asyncio.StreamWriter) -> None:
        peer = writer.get_extra_info("peername")
        log(f"Uygulama bağlandı: {peer}")
        self.clients.add(writer)
        self.send_to(writer, frame(TYPE_STATUS, json.dumps(self.status).encode()))
        if self.info is not None and self.status["esp32"] == "connected":
            self.send_to(writer, frame(TYPE_INFO, self.info))
        try:
            await reader.read()  # uygulama veri gondermez; baglanti kapanana kadar bekle
        except (ConnectionError, OSError):
            pass
        finally:
            self.clients.discard(writer)
            writer.close()
            log(f"Uygulama ayrıldı: {peer}")

    def send_to(self, writer: asyncio.StreamWriter, data: bytes) -> None:
        try:
            writer.write(data)
        except (ConnectionError, OSError, RuntimeError):
            self.clients.discard(writer)

    def broadcast(self, data: bytes) -> None:
        for w in list(self.clients):
            self.send_to(w, data)

    def set_status(self, esp32: str, message: str) -> None:
        self.status = {"esp32": esp32, "message": message}
        log(message)
        self.broadcast(frame(TYPE_STATUS, json.dumps(self.status).encode()))

    async def heartbeat(self) -> None:
        last_report = time.monotonic()
        last_count = 0
        while True:
            await asyncio.sleep(1)
            self.broadcast(frame(TYPE_HEARTBEAT, b""))
            if time.monotonic() - last_report >= 5 and self.status["esp32"] == "connected":
                rate = (self.packets - last_count) / (time.monotonic() - last_report)
                log(f"Paket: {self.packets} (≈{rate:.1f}/sn), kayıp: {self.lost}, uygulama: {len(self.clients)}")
                last_report, last_count = time.monotonic(), self.packets

    # ---- BLE (ESP32 tarafi) ----
    def on_notify(self, _sender, data: bytearray) -> None:
        payload = bytes(data)
        if len(payload) == 20:
            seq = payload[2] | (payload[3] << 8)
            if self.last_seq is not None:
                gap = (seq - self.last_seq - 1) % 65536
                if 0 < gap <= 200:
                    self.lost += gap
            self.last_seq = seq
        self.packets += 1
        self.broadcast(frame(TYPE_PACKET, payload))

    async def find_device(self, timeout: float):
        found = {}

        def match(device, adv) -> bool:
            uuids = [u.lower() for u in (adv.service_uuids or [])]
            if SERVICE_UUID in uuids or (device.name or adv.local_name) == DEVICE_NAME:
                found["kind"] = "new"
                return True
            if LEGACY_SERVICE_UUID in uuids:
                found["kind"] = "legacy"
                return True
            return False

        device = await BleakScanner.find_device_by_filter(match, timeout=timeout)
        return device, found.get("kind")

    async def ble_loop(self) -> None:
        while True:
            self.set_status("searching", "ESP32 (SafeZone_Moto) aranıyor…")
            device, kind = await self.find_device(timeout=10.0)
            if device is None:
                self.set_status("searching", "ESP32 bulunamadı (10 sn). Açık mı, yakında mı, yeni firmware yüklü mü? Tekrar aranıyor…")
                await asyncio.sleep(2)
                continue
            if kind == "legacy":
                self.set_status("searching", "ESP32'de ESKİ kod (sketch_dec6a) var. esp32/safezone_moto_ble firmware'ini yükle.")
                await asyncio.sleep(5)
                continue

            disconnected = asyncio.Event()
            self.set_status("connecting", f"ESP32 bulundu ({device.address}), bağlanılıyor…")
            try:
                async with BleakClient(device, disconnected_callback=lambda _c: disconnected.set(), timeout=15.0) as client:
                    if client.services.get_service(SERVICE_UUID) is None:
                        self.set_status("searching", "Cihazda SafeZone servisi yok (yanlış firmware?).")
                        await asyncio.sleep(5)
                        continue
                    info = bytes(await client.read_gatt_char(INFO_CHAR_UUID))
                    log(f"Cihaz bilgisi: {info.decode(errors='replace')}")
                    self.info = info
                    self.last_seq = None
                    self.set_status("connected", f"ESP32'ye bağlı ({device.address})")
                    self.broadcast(frame(TYPE_INFO, info))
                    await client.start_notify(IMU_CHAR_UUID, self.on_notify)
                    await disconnected.wait()
            except Exception as e:  # noqa: BLE001 - her hata yeniden denemeye gider
                log(f"BLE hatası: {type(e).__name__}: {e}")
            self.info = None
            self.set_status("searching", "ESP32 bağlantısı koptu; 2 sn sonra yeniden aranacak.")
            await asyncio.sleep(2)


async def main() -> None:
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("--host", default="127.0.0.1", help="TCP dinleme adresi (emülatör için 127.0.0.1 yeterli)")
    parser.add_argument("--port", type=int, default=8765)
    args = parser.parse_args()

    bridge = Bridge()
    server = await asyncio.start_server(bridge.on_client, args.host, args.port)
    log(f"PC köprüsü dinliyor: {args.host}:{args.port}  (emülatörden: 10.0.2.2:{args.port})")
    log("Durdurmak için Ctrl+C.")
    async with server:
        await asyncio.gather(server.serve_forever(), bridge.heartbeat(), bridge.ble_loop())


if __name__ == "__main__":
    try:
        asyncio.run(main())
    except KeyboardInterrupt:
        print("\nKöprü durduruldu.")
        sys.exit(0)
    except OSError as e:
        print(f"[HATA] {e}  (8765 portu başka bir köprü tarafından kullanılıyor olabilir)")
        sys.exit(1)
