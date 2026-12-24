# VELOX Together & Private Friends — Ultra-Light Zero-Trust Sync Relay (`v3.1.0`)

Ultra-hafif, sıfır disk ve sıfır veritabanı kullanan (<15 MB RAM) gerçek zamanlı şarkı senkronizasyonu ve özel arkadaş ağı sunucusu.
**Hiçbir ses/video dosyası barındırmaz, hiçbir kullanıcı kaydını diske yazmaz ve YouTube'a tek bir istek bile atmaz** — yalnızca şifreni bilen cihazlar arasında RAM üzerinde ~150 byte'lık oynatma & canlı "Şu An Dinliyor" sinyali iletir.

## Sıfır-Güven (Fail-Closed) Güvenlik Mimarisi
- **Zorunlu Güçlü Şifre (`ACCESS_KEY >= 12` karakter):** Şifre verilmezse veya 12 karakterden kısaysa sunucu bilerek açılmayı reddeder (yanlışlıkla halka açık bırakma ihtimali sıfırdır).
- **Timing-Safe Doğrulama + 5 sn Auth Zaman Aşımı:** WebSocket bağlantısı açıldıktan sonra 5 saniye içinde doğru `ACCESS_KEY` ile `AUTH` göndermeyen tüm soketler kapatılır.
- **Brute-Force IP Engeli:** Aynı IP'den 5 kez yanlış şifre denemesi yapılırsa o IP **15 dakika** boyunca otomatik engellenir.
- **Stealth 404 + Payload Sınırı:** Kök URL (`/`) `404` döner, paket boyutu `8 KiB` ile sınırlıdır, `MAX_ROOMS` ve `MAX_ONLINE_USERS` kotaları bellek taşmasını önler.
- **Sıfır Gömülü Gizli Bilgi:** APK ve GitHub reposu içinde hiçbir sunucu IP'si veya şifre bulunmaz; arkadaş listen yalnızca kendi telefonunda yerel olarak saklanır.

## 2 Dakikada Linux Sunucuna Kurulum

Önce güçlü bir 32 karakterlik rastgele şifre üret:
```bash
openssl rand -hex 16
```

### Seçenek 1 — Docker Compose (Önerilen)
```bash
git clone https://github.com/kayradivrik/Velox-Yt.git
cd Velox-Yt/sync-server
# docker-compose.yml içindeki ACCESS_KEY değerini ürettiğin şifreyle değiştir!
docker compose up -d --build
```

### Seçenek 2 — Doğrudan Node.js
```bash
cd Velox-Yt/sync-server
npm install --omit=dev
ACCESS_KEY="urettigin_32_karakterlik_sifre" MAX_ROOMS=4 MAX_ONLINE_USERS=20 PORT=8765 node server.js
```

### Sağlık Kontrolü
```bash
curl http://SUNUCU_IP:8765/health
# {"status":"ok","service":"velox-together-relay","version":"3.1.0","authRequired":true,...}
```

### Güvenlik Duvarı (UFW)
```bash
sudo ufw allow 8765/tcp
```

### VELOX Android Uygulamasına Bağlanma (Arkadaşlar & Birlikte Dinle)
1. VELOX Android'de üstteki **Birlikte Dinle** (kişi simgesi) düğmesine bas → **Oda & Sunucu** sekmesine geç.
2. Sunucu adresine `ws://SUNUCU_IP:8765` (Nginx/Caddy TLS arkasındaysa `wss://sync.domainin.com`) ve **Sunucu Şifresi** alanına `ACCESS_KEY` değerini yazıp **Çevrimiçi Ol**'a dokun.
3. **Arkadaşlar** sekmesindeki kişisel `VLX-XXXXXX` kodunu partnerinle/arkadaşınla paylaş ve onun kodunu ekle.
4. Artık kimin hangi şarkıyı dinlediğini canlı görebilir ve **Davet Et** / **Katıl** ile 6 haneli oda kodu yazmadan tek tıkla birlikte dinlemeye başlayabilirsin!
