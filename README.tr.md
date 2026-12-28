# Pano

[English README](README.md)

Pano, bir Mac ile bir Android telefon arasında pano metnini Bluetooth Low Energy, dosyaları
yerel Wi-Fi ya da VPN üzerinden paylaşır. Pano metni ve paylaştığın dosyalar doğrudan
iki cihaz arasında gider. Hesap gerekmez. Güncellemeler GitHub’dan gelir.

Arayüz (menü çubuğu, telefon ekranları, bildirimler) cihazın diline uyar: İngilizce ya da Türkçe.

## Ne yapar

- **Mac'ten telefona, otomatik.** Mac'te kopyaladığın metin telefonun panosuna düşer.
- **Telefondan Mac'e, tek dokunuşla.** Android arka plandaki uygulamaların panoyu okumasına
  izin vermez; bu yüzden telefon kopyaladığını kendiliğinden fark edemez. Göndermek için
  bir kez dokunursun: hızlı ayarlardaki **Pano** kutucuğu, bildirimdeki **Mac'e gönder**
  düğmesi ya da paylaş menüsündeki **Mac'e gönder**.
- **Dosya, iki yönde.** Mac'te dosyayı sürüklemeye başla, ekranın üstünde çıkan kutuya bırak ya da menüden
  **Dosya gönder…**'i seç. Telefonda bir ya da daha çok dosyayı paylaş, **Mac'e gönder**'i
  seç. Gelen dosya İndirilenler'e kaydedilir; alan tarafta onay sorulmaz.
  Telefonda fotoğraf ve videolar galerideki **Pano** albümüne gider.

## Ne yapmaz

- Pano paylaşımı yalnızca düz metindir, en fazla 256 KiB. Kopyalanan görsel ya da biçimli
  metin gitmez.
- Dosya için iki cihaz aynı Wi-Fi ağında olmalı (ya da Mac telefonun erişim noktasına bağlı)
  veya Tailscale gibi cihazları birbirine bağlayan aynı VPN'de.
  Klasör gönderilmez, yarım kalan aktarım kaldığı yerden sürmez.
- Menzil yaklaşık 10 m (Bluetooth LE); dosya aktarımını başlatmak için de geçerli.
- Pano geçmişi tutmaz. Yalnızca Mac ve Android desteklenir (iPhone ve Windows yok).

## Gereksinimler

- Mac: macOS 13 veya üstü. `mac/build.sh` Apple silicon (arm64) için derler.
- Telefon: Bluetooth LE'li, Android 14 veya üstü.

## Kurulum

### Hazır sürümden

1. [Sürümler sayfasından](https://github.com/iyigirisim/pano/releases)
   `Pano-mac-<sürüm>.zip` ve `Pano-android-<sürüm>.apk` dosyalarını indir.
   Açmadan önce her dosya için `shasum -a 256` çıktısını GitHub'daki SHA-256 ile
   karşılaştır. Eşleşmiyorsa kurulumu durdur. Bu kontrol indirilen dosyayı GitHub'daki
   kopyayla karşılaştırır. Mac'in ad-hoc imzası yayıncının kimliğini doğrulamaz.
2. **Mac:** zip'i aç, `Pano.app`'i `/Applications` klasörüne taşı. Uygulama ad-hoc imzalı
   ve noter onaylı (notarized) değil; bunun için ücretli bir Apple Developer hesabı
   gerekiyor. Bu yüzden macOS ilk açılışta izin vermez. `Pano.app`'e sağ tıkla, **Aç**'ı
   seç, çıkan uyarıda tekrar **Aç**'a bas. Bu seçenek çıkmazsa uygulamayı bir kez açmayı
   dene, sonra **Sistem Ayarları > Gizlilik ve Güvenlik** bölümünde **Yine de Aç**'a bas.
   Gatekeeper'ı topyekûn kapatma. İndirilmiş bir dosyaya güvenmek istemiyorsan kaynaktan
   kendin derle.
3. **Android:** APK'yı telefonda aç; istenirse tarayıcına ya da dosya yöneticine bilinmeyen
   kaynaklardan kurulum izni ver. Android güncellemeyi reddederse kurulu uygulamayı
   silmeden [imza sertifikasını kontrol et](RELEASING.md#verify-downloads).

### Kaynaktan derleme

Mac (Xcode komut satırı araçları gerekir):

```sh
cd mac && ./build.sh --install     # derler, ad-hoc imzalar, /Applications'a kopyalar, açar
```

`./build.sh` ilk derlemede Sparkle 2.11.1’i indirip doğrular. Ardından
`mac/build/Pano.app` ve `mac/build/Pano-mac-<sürüm>.zip` üretir.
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
   kod gösteriliyorsa eşleştiğini kontrol edip onayla. Ardından telefonda Pano'yu
   açıp Mac'i onayla. Yeniden bağlandığında Mac'teki pencereden telefona izin ver.
   Yalnız kendin başlattığın bağlantıya izin ver. İki uygulama da tek cihazı hatırlar.
   Güncelleme öncesindeki Bluetooth eşleşmesi tek başına erişim sağlamaz.
4. **Hızlı ayarlar kutucuğu:** bildirim panelini iki kez aşağı çek, düzenle (kalem)
   düğmesine dokun, **Pano** kutucuğunu üstteki alana sürükle.
5. **Paylaş menüsü:** herhangi bir uygulamada metni ya da dosyayı paylaş, **Mac'e gönder**'i seç.
6. **İlk dosya:** macOS yerel ağ, İndirilenler klasörü ve bildirim izni isteyebilir. İzin ver;
   bu sırada ilk deneme başarısız olduysa dosyayı yeniden gönder.

### Pil kısıtlaması

Android, pil tasarrufu için arka plan hizmetini durdurabilir; o zaman Mac telefona
ulaşamaz. Uygulamadaki düğmeyle Pano'yu pil optimizasyonundan muaf tut. Samsung
telefonlarda ayrıca **Ayarlar > Pil > Arka plan kullanım sınırları** bölümüne bak: Pano
"Uyuyan uygulamalar" ya da "Derin uyuyan uygulamalar" listesinde olmasın, "Hiç uyumayan
uygulamalar" listesine ekle.

## Güncellemeler

İki cihaza da bir kez 0.5.0 veya üstünü kur. Eski sürümlerde güncelleyici yok.
Her uygulama varsayılan olarak yaklaşık günde bir kez GitHub’daki son kararlı
sürümü kontrol eder. GitHub ve indirme sunucuları IP adresi gibi olağan HTTPS
istek bilgilerini görür. Pano metni, paylaşılan dosyalar ve eşleşen cihazların
kimlikleri gönderilmez.

- **Mac** Sparkle ile imzalı sürüm listesini denetler, güncellemeyi indirip doğrular
  ve kurulum önerir. Menüden **Güncellemeleri denetle…** seçeneğini kullanabilir
  veya **Otomatik güncellemeler** seçeneğini kapatabilirsin. macOS güncellemeden
  sonra Bluetooth iznini yeniden isteyebilir.
- **Android** paylaşım durmuşken de yalnızca kotasız ağlarda otomatik denetim yapar.
  Elle denetim mobil veri kullanabilir. APK boyutu, SHA-256
  özeti, paket adı, sürümü ve imza sertifikası doğrulandıktan sonra dosya İndirilenler’e
  kaydedilir. Bildirime dokunup APK’yı açarak kurulumu başlat. Sonraki başarılı
  kontrolde güncelleyici kendi indirdiği eski paketi temizler. Sağ üstteki **Oto güncelle**
  anahtarıyla otomatik indirmeyi açıp kapatabilirsin. Elle denetlemek için bilgi
  simgesine, ardından **Güncellemeler** ve **Şimdi denetle** seçeneklerine dokun.

Otomatik internet isteklerini durdurmak için güncellemeleri **iki cihazda da** kapat.

## Gizlilik

**Sürüm bilgisi.** 0.3.0 ve öncesinde uygulama içi cihaz onayı, metin kalıbı filtresi
ve aşağıdaki dosya kabul kısıtları yoktur. İki uygulamayı birlikte güncelle.
Eski sürümlerde hassas bilgi kopyalamadan önce otomatik göndermeyi kapat.

- Pano metni Mac ile telefon arasında doğrudan Bluetooth üzerinden gider.
- Dosya baytları yerel ağdan, ortak Wi-Fi yoksa VPN'den gider. Her dosya için yeni bir
  anahtarla (AES-256-GCM) şifrelenir. Anahtar şifreli Bluetooth bağlantısından gider.
- Android uygulaması internet izni ister, çünkü Android aynı Wi-Fi'daki Mac'e bağlantı dahil
  her ağ bağlantısı için bu izni şart koşar. Güncellemeler de bu izni kullanır.
- Mac'te, parola yöneticilerinin gizli, geçici ya da otomatik üretilmiş diye işaretlediği
  pano içeriği hiçbir zaman gönderilmez.
- Mac, yaygın API anahtarı, erişim belirteci ve özel anahtar biçimlerini yerel olarak
  kontrol eder. Bir eşleşme varsa metnin tamamı atlanır. **Panoyu şimdi gönder** de
  aynı kontrolü uygular. Filtre her sırrı tanıyamaz ve bazen örnek kodu da engelleyebilir.
  Dosya içeriği ve telefondan gelen metin bu kontrolden geçmez.
- Bu kontroller için iki uygulamayı da güncelle. Pano şifreli Bluetooth bağlantısını
  kullanır ve her iki tarafta sistemin verdiği cihaz kimliğini saklar. Cihaz değiştirmek
  için iki tarafta da Pano'dan eski cihazı unut, uygulamaları yeniden açıp kurulumu
  tekrarla. Güvenmediğin cihazın Bluetooth eşleşmesini de sistem ayarlarından kaldır.

## Bilinen sınırlar

- Pano metni en fazla 256 KiB.
- Aynı anda en fazla iki dosya alınır. Dosya başına sınır 1 GiB.
  Yalnız [listedeki uzantılar](PROTOCOL.md#dosya-kabulü) otomatik kaydedilir.
  Android 0.4.2 ve sonrası onaylı Mac'ten gelen APK'ları da kabul eder.
  Bildirime dokunarak İndirilenler'i aç. Kurulumu başlatmak için APK'yı kendin aç.
  Mac APK kabul etmez. Gizli dosyalar, diğer kurulum paketleri, betikler ve arşivler kapsam dışı.
  Uzantı kontrolü içeriği doğrulamaz. Yalnız beklediğin dosyaları aç.
- Cihazları birbirinden yalıtan misafir ya da ofis Wi-Fi ağları ve bazı VPN'ler dosya
  aktarımını engeller.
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
- **Dosya gitmiyor:** iki cihazın aynı Wi-Fi ya da VPN ağında olduğunu, ikisinde de aynı Pano sürümünün
  çalıştığını ve Mac'te **Sistem Ayarları > Gizlilik ve Güvenlik > Yerel Ağ** bölümünde
  Pano'ya izin verildiğini kontrol et (macOS 15 veya üstü).

## Protokol

[PROTOCOL.md](PROTOCOL.md) dosyasına bak (Türkçe).

## Lisans

MIT, bkz. [LICENSE](LICENSE). Sürüm adımları: [RELEASING.md](RELEASING.md).
