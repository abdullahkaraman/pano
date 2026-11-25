# Pano BLE protokolü

Android GATT sunucusu (peripheral), Mac istemci (central).

| Öğe | UUID | Özellik |
| --- | --- | --- |
| Servis | `6E1F0001-5A3C-4B8E-9D2A-7C1B0E9F4A10` | reklamı yapılır |
| `toPhone` | `6E1F0002-5A3C-4B8E-9D2A-7C1B0E9F4A10` | write, şifreli |
| `toMac` | `6E1F0003-5A3C-4B8E-9D2A-7C1B0E9F4A10` | notify, CCCD şifreli |

Şifreli izinler ilk erişimde işletim sisteminin Bluetooth eşleşmesini (bonding) tetikler;
bağlantı LE Secure Connections ile şifrelenir.

## Çerçeve

Her mesaj: `uint32 big-endian bayt uzunluğu` + `UTF-8 metin`. Çerçeve `MTU - 3` baytlık
parçalara bölünür; alıcı parçaları biriktirir, uzunluk dolunca mesajı çıkarır. Bağlantı
koparsa yarım tampon atılır. Üst sınır 256 KiB.

## Yoklama

Mac, abone olduktan sonra kuyruk boşken 20 saniyede bir `toPhone`'a boş (0 bayt) yazar.
Telefon bir kez boş yazma görünce 60 saniyelik süreyi işletir: süre dolarsa Mac'i kopmuş sayar,
GATT bağlantısını keser ve reklama döner. Boş yazma göndermeyen eski Mac'te süre işlemez; eski
telefon boş yazmayı yok sayar. Abone olmayan cihazın yazması reddedilir, Mac reddi görünce
servisi yeniden keşfedip abone olur.
