# Pano

Mac ile Android arasında, yalnız Bluetooth Low Energy üzerinden metin panosu paylaşımı.
Ağ, sunucu, hesap yok. Menzil ~10 m.

- **Mac → telefon:** Mac'te kopyaladığın metin otomatik olarak telefonun panosuna düşer.
  Parola yöneticilerinin gizli işaretlediği içerik gönderilmez.
- **Telefon → Mac:** hızlı ayarlardaki **Pano** kutucuğu, bildirimdeki **Mac'e gönder**
  düğmesi ya da paylaş menüsünden **Mac'e gönder**. (Android arka planda panoyu okutmaz.)

## Kurulum

**Mac** (macOS 13+):

```sh
cd mac && ./build.sh --install
```

Menü çubuğunda pano simgesi çıkar; Bluetooth iznini onayla. Menüden "Girişte başlat"ı aç.

**Android** (Android 14+):

```sh
cd android && ./gradlew installDebug   # telefon USB/kablosuz hata ayıklamayla bağlı olmalı
```

Ya da `android/app/build/outputs/apk/debug/app-debug.apk` dosyasını telefona atıp kur.
Uygulamada **Başlat** → izinleri ver → **Pil kısıtlamasını kaldır**. Hızlı ayarları
düzenleyip **Pano** kutucuğunu ekle.

İlk bağlantıda iki cihazda da Bluetooth eşleşme onayı çıkar; ikisini de onayla.

## Bilinen sınırlar

- Yalnız metin, en fazla 256 KiB.
- Samsung pil optimizasyonu hizmeti uyutabilir; kısıtlamayı kaldırmak bu yüzden gerekli.
- Mac uygulaması ad-hoc imzalı; her yeniden derlemede macOS Bluetooth iznini tekrar sorabilir.

Protokol: [PROTOCOL.md](PROTOCOL.md).
