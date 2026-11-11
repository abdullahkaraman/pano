# Pano

[English README](README.md)

Pano, bir Mac ile bir Android telefon arasında pano metnini Bluetooth Low Energy
üzerinden paylaşır. Ağ, sunucu ve hesap yok. Hiçbir şey iki cihazın dışına çıkmaz.

Arayüz (menü çubuğu, telefon ekranları, bildirimler) cihazın diline uyar: İngilizce ya da Türkçe.

## Ne yapar

- **Mac'ten telefona, otomatik.** Mac'te kopyaladığın metin telefonun panosuna düşer.
- **Telefondan Mac'e, tek dokunuşla.** Android arka plandaki uygulamaların panoyu okumasına
  izin vermez; bu yüzden telefon kopyaladığını kendiliğinden fark edemez. Göndermek için
  bir kez dokunursun: hızlı ayarlardaki **Pano** kutucuğu, bildirimdeki **Mac'e gönder**
  düğmesi ya da paylaş menüsündeki **Mac'e gönder**.

## Ne yapmaz

- Yalnızca düz metin, en fazla 256 KiB. Görsel, dosya ya da biçimli metin yok.
- Menzil yaklaşık 10 m (Bluetooth LE).
- Pano geçmişi tutmaz. Yalnızca Mac ve Android desteklenir (iPhone ve Windows yok).

## Gereksinimler

- Mac: macOS 13 veya üstü. `mac/build.sh` Apple silicon (arm64) için derler.
- Telefon: Bluetooth LE'li, Android 14 veya üstü.

## Kurulum

### Hazır sürümden

1. [Sürümler sayfasından](https://github.com/abdullahkaraman/pano/releases)
   `Pano-mac-<sürüm>.zip` ve `Pano-android-<sürüm>.apk` dosyalarını indir.
2. **Mac:** zip'i aç, `Pano.app`'i `/Applications` klasörüne taşı. Uygulama ad-hoc imzalı
   ve noter onaylı (notarized) değil; bunun için ücretli bir Apple Developer hesabı
   gerekiyor. Bu yüzden macOS ilk açılışta izin vermez. `Pano.app`'e sağ tıkla, **Aç**'ı
   seç, çıkan uyarıda tekrar **Aç**'a bas. Bu seçenek çıkmazsa uygulamayı bir kez açmayı
   dene, sonra **Sistem Ayarları > Gizlilik ve Güvenlik** bölümünde **Yine de Aç**'a bas.
   Gatekeeper'ı topyekûn kapatma. İndirilmiş bir dosyaya güvenmek istemiyorsan kaynaktan
   kendin derle.
3. **Android:** APK'yı telefonda aç; istenirse tarayıcına ya da dosya yöneticine bilinmeyen
   kaynaklardan kurulum izni ver.

### Kaynaktan derleme

Mac (Xcode komut satırı araçları gerekir):

```sh
cd mac && ./build.sh --install     # derler, ad-hoc imzalar, /Applications'a kopyalar, açar
```

`./build.sh` tek başına yalnızca `mac/build/Pano.app` ve `mac/build/Pano-mac-<sürüm>.zip` üretir.
Bakımcılar için: `scripts/release-build.sh` imzalı iki sürüm dosyasını da `dist/` altına üretir.

Android (JDK 17+ ve Android SDK gerekir; yolunu `android/local.properties` içine
`sdk.dir=...` olarak yaz):

```sh
cd android && ./gradlew installDebug   # telefon USB ya da kablosuz hata ayıklamayla bağlı olmalı
```

Ya da `android/app/build/outputs/apk/debug/app-debug.apk` dosyasını elle kur.

## İlk kurulum

1. **Mac:** Pano'yu başlat. Menü çubuğunda pano simgesi çıkar. Bluetooth iznini ver.
   Menüden **Girişte başlat**'ı açarsan uygulama Mac açılınca kendiliğinden başlar.
2. **Telefon:** Pano'yu aç, **Başlat**'a dokun, izinleri ver, sonra **Pil kısıtlamasını
   kaldır**'a dokunup onayla.
3. **Eşleşme:** ilk bağlantıda iki cihazda da Bluetooth eşleşme onayı çıkar. İkisinde de
   onayla. Bu, işletim sisteminin olağan Bluetooth eşleşmesidir; karakteristikler şifreli
   olduğu için kendiliğinden tetiklenir.
4. **Hızlı ayarlar kutucuğu:** bildirim panelini iki kez aşağı çek, düzenle (kalem)
   düğmesine dokun, **Pano** kutucuğunu üstteki alana sürükle.
5. **Paylaş menüsü:** herhangi bir uygulamada metni paylaş, **Mac'e gönder**'i seç.

### Pil kısıtlaması

Android, pil tasarrufu için arka plan hizmetini durdurabilir; o zaman Mac telefona
ulaşamaz. Uygulamadaki düğmeyle Pano'yu pil optimizasyonundan muaf tut. Samsung
telefonlarda ayrıca **Ayarlar > Pil > Arka plan kullanım sınırları** bölümüne bak: Pano
"Uyuyan uygulamalar" ya da "Derin uyuyan uygulamalar" listesinde olmasın, "Hiç uyumayan
uygulamalar" listesine ekle.

## Gizlilik

- Veri Mac ile telefon arasında doğrudan Bluetooth üzerinden gider. Pano internet izni istemez.
- Mac'te, parola yöneticilerinin gizli, geçici ya da otomatik üretilmiş diye işaretlediği
  pano içeriği hiçbir zaman gönderilmez.
- Bağlantı Bluetooth eşleşmesiyle (LE Secure Connections) şifrelenir.

## Bilinen sınırlar

- Yalnızca metin, en fazla 256 KiB.
- Mac uygulaması noter onaylı değil; yukarıdaki Kurulum bölümüne bak.
- Samsung ve diğer üreticilerin pil yönetimi hizmeti durdurabilir.
- Bazı klavyeler (örneğin SwiftKey) kendi pano listesini tutar ve orada eski bir öğeyi
  göstermeye devam edebilir. Sistemin Yapıştır komutu doğru metni yapıştırır.

## Sorun giderme

- **Eşleşme onayı çıkmıyor:** Mac menü çubuğu menüsünün en üstündeki durum satırına bak;
  ne olduğunu söyler (aranıyor, bağlanıyor, eşleşme olmadı). İki tarafta da Bluetooth'un
  açık olduğunu ve telefonda hizmetin çalıştığını kontrol et.
- **Bağlanmıyor ya da takılıyor:** Mac'te ve telefonda Bluetooth ayarlarından diğer
  cihazın eşleşmesini kaldır, sonra yeniden başlat; eşleşme baştan yapılır.
- **Yeniden derlemeden sonra Mac Bluetooth iznini tekrar soruyor:** uygulama ad-hoc imzalı
  olduğu için macOS her derlemeyi yeni bir uygulama sayar. İzni yeniden ver.
- **Telefon metin almıyor:** pil kısıtlamasının kaldırıldığını ve Pano bildiriminin
  göründüğünü kontrol et.

## Protokol

[PROTOCOL.md](PROTOCOL.md) dosyasına bak (Türkçe).

## Lisans

MIT, bkz. [LICENSE](LICENSE). Sürüm adımları: [RELEASING.md](RELEASING.md).
