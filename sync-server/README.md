# VELOX Together — Ultra-Light WebSocket Sync Relay (`v3.0.0`)

Ultra-hafif, sıfır disk kullanan (<15 MB RAM) gerçek zamanlı şarkı senkronizasyon sunucusu.
**Hiçbir ses/video dosyası barındırmaz ve YouTube'a tek bir istek bile atmaz** — yalnızca odadaki cihazlar arasında ~150 byte'lık oynatma koordinasyon sinyali (`videoId`, `positionMs`, `serverTimeMs`) iletir.

## 2 Dakikada Linux Sunucuna Kurulum

### Seçenek 1 — Docker Compose (Özel Şifre Korumalı — Önerilen)
```bash
git clone https://github.com/kayradivrik/Velox-Yt.git
cd Velox-Yt/sync-server
# docker-compose.yml içindeki ACCESS_KEY değerini kendi gizli şifren yap!
docker compose up -d --build
```

### Seçenek 2 — Doğrudan Node.js
```bash
cd Velox-Yt/sync-server
npm install --omit=dev
ACCESS_KEY="kendi_gizli_sifren" MAX_ROOMS=4 PORT=8765 node server.js
```

> **Güvenlik:** `ACCESS_KEY` tanımlandığında, şifreni bilmeyen hiçbir yabancı veya bot sunucuna oda kuramaz / katılamaz (timing-safe doğrulama + IP başına hız sınırı + `MAX_ROOMS` koruması). APK içinde hiçbir sunucu IP'si veya şifre gömülü değildir.

### Sağlık Kontrolü
```bash
curl http://SUNUCU_IP:8765/health
# {"status":"ok","service":"velox-together-relay","version":"3.0.0",...}
```

### Güvenlik Duvarı (UFW)
```bash
sudo ufw allow 8765/tcp
```

### VELOX Android Uygulamasına Bağlanma
1. VELOX Android'de üstteki **Birlikte Dinle** (kişi simgesi) düğmesine bas.
2. Sunucu adresi kutusuna `ws://SUNUCU_IP:8765` (veya Nginx/Caddy HTTPS arkasındaysa `wss://sync.domainin.com`) yaz.
3. **Oda Kur** → 6 haneli kodu paylaş → partnerin **Odaya Katıl** ile bağlansın!
