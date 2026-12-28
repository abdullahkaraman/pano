# Pano BLE protokolü

Android GATT sunucusu (peripheral), Mac istemci (central).

| Öğe | UUID | Özellik |
| --- | --- | --- |
| Servis | `6E1F0001-5A3C-4B8E-9D2A-7C1B0E9F4A10` | reklamı yapılır |
| `toPhone` | `6E1F0002-5A3C-4B8E-9D2A-7C1B0E9F4A10` | write, şifreli |
| `toMac` | `6E1F0003-5A3C-4B8E-9D2A-7C1B0E9F4A10` | notify, CCCD şifreli |
| `files` | `6E1F0004-5A3C-4B8E-9D2A-7C1B0E9F4A10` | read, şifreli; değeri bayt 1. Varlığı telefonun dosya desteklediğini gösterir |

Şifreli izinler ilk erişimde işletim sisteminin Bluetooth eşleşmesini (bonding) tetikler;
bağlantı LE Secure Connections ile şifrelenir.

## Çerçeve

Her mesaj: `uint32 big-endian bayt uzunluğu` + `UTF-8 metin`. Çerçeve `MTU - 3` baytlık
parçalara bölünür; alıcı parçaları biriktirir, uzunluk dolunca mesajı çıkarır. Bağlantı
koparsa yarım tampon atılır. Üst sınır 256 KiB.

Uzunluğun en üst biti 1 ise çerçeve kontrol mesajıdır: kalan 31 bit uzunluk, içerik UTF-8 JSON.
Üst sınır aynıdır; metin ve kontrol çerçeveleri aynı kuyrukta sırayla gider.

## Yoklama

Mac, abone olduktan sonra kuyruk boşken 20 saniyede bir `toPhone`'a boş (0 bayt) yazar.
Telefon bir kez boş yazma görünce 60 saniyelik süreyi işletir: süre dolarsa Mac'i kopmuş sayar,
GATT bağlantısını keser ve reklama döner. Boş yazma göndermeyen eski Mac'te süre işlemez; eski
telefon boş yazmayı yok sayar. Abone olmayan cihazın yazması reddedilir, Mac reddi görünce
servisi yeniden keşfedip abone olur.

## Dosya aktarımı

Kontrol mesajları BLE'den, dosya baytları yerel ağdan TCP ile gider. İki yönde de telefon dinler
(aktarım başına bir `ServerSocket`, geçici port), Mac bağlanır.

### Uyumluluk

Mac, `files` karakteristiğini görürse abone olduktan sonra `{"t":"hello"}` yollar. Telefon o
bağlantıda `hello` gelmeden kontrol çerçevesi göndermez. Karakteristik yoksa Mac hiç kontrol
çerçevesi göndermez; metin eskisi gibi çalışır. İki bilgi de bağlantıyla birlikte sıfırlanır.

### Kontrol mesajları

| Yön | Mesaj |
| --- | --- |
| Mac'ten telefona dosya | Mac: `{"t":"offer","id","name","size","key"}` |
| | Telefon: `{"t":"ready","id","hosts":[ipv4...],"port"}` ya da `{"t":"fail","id","reason"}` |
| | Mac hiçbir adrese ulaşamazsa `{"t":"fail","id","reason"}` yollar, telefon dinlemeyi bırakır |
| Telefondan Mac'e dosya | Telefon: `{"t":"offer","id","name","size","key","hosts","port"}` |
| | Mac bağlanır ya da `{"t":"fail","id","reason"}` yollar |

- `id`: rastgele UUID. `key`: her aktarımda yeni 32 rastgele baytın base64'ü.
- `size`: bayt; -1 bilinmiyor.
- `reason` için `no_wifi` (ortak ağ yok ya da adreslere ulaşılamadı), `policy` (dosya kabul edilmedi) veya `error` kullanılır.
- `hosts`: telefonun açık, loopback olmayan `wlan*`, `swlan*`, `ap*`, `eth*`, `tun*` (VPN)
  arayüzlerindeki IPv4 adresleri, bu sırayla. Hiç yoksa `no_wifi`. Mac ilk sekiz girdide
  yalnız RFC 1918, 169.254.0.0/16 ve 100.64.0.0/10 adreslerini, 1024 ve üzeri portlarda
  sırayla dener. Adres başına yaklaşık 4 saniye bekler.

### Dosya kabulü

Her uç kendi onayladığı tek eşten gelen teklifleri işler. Alıcı aynı anda en fazla iki
dosya alır. Boyut bilinmese bile yazılan veri dosya başına 1 GiB ile sınırlıdır.
Boyut bildirilmişse son kayıtla birlikte toplamın bu boyuta eşit olması gerekir.
Ad gizli olamaz, dizin içeremez ve UTF-8 olarak en fazla 200 bayt olabilir.
Android 0.4.2 ve sonrası ayrıca onaylı Mac'ten gelen `.apk` dosyalarını aynı sınırlarla
İndirilenler'e kaydeder. Bildirim klasörü açar. Kurulumu yalnız kullanıcı başlatır.
Mac APK kabul etmez. İki yön için ortak uzantılar büyük/küçük harf ayrımı olmadan aşağıdadır.

`jpg jpeg png gif webp heic heif avif bmp tif tiff dng mp4 mov m4v mkv webm avi 3gp mp3 m4a aac wav flac ogg opus amr pdf txt md csv tsv json docx xlsx pptx odt ods odp`

### Akış

Kayıt: `uint32 big-endian uzunluk` + `AES-256-GCM şifreli metin` + `16 bayt etiket`. Uzunluk şifreli
metin ile etiketin toplamıdır. Düz metin en fazla 64 KiB; daha uzunu yer ayrılmadan reddedilir.

- Nonce (12 bayt): 1 bayt yön (1 Mac'ten telefona, 2 telefondan Mac'e), 3 sıfır bayt, `uint64
  big-endian` sayaç. Sayaç her yönde 0'dan başlar, her kayıtta artar.
- AAD (1 bayt): dosyanın son kaydında 1, diğer bütün kayıtlarda 0. Alıcı son kaydı, AAD 1 ile
  doğrulanmasından anlar.

1. Mac bağlanınca ilk kayıt olarak `pano` düz metnini yollar (AAD 0). Telefon geçerli bir ilk kayıt
   görene ya da 30 saniye dolana dek bağlantı kabul eder, geçersizleri kapatır. İlk kayıt 5 saniyede
   tamamlanmalıdır.
2. Gönderen dosyayı yollar; son kayıt boş olabilir. Son kayıttan önce akış biterse aktarım
   başarısızdır. `size` biliniyorsa toplam ona eşit olmalıdır.
3. Alıcı dosyayı kaydeder, sonra `ok` düz metinli bir kayıt yollar (AAD 0). Gönderen ancak bunu
   görünce başarı bildirir.

Akış başladıktan sonra iki tarafta da okuma süresi 30 saniyedir. Hata olursa yarım dosya silinir;
kaldığı yerden devam yoktur.
