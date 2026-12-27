# ArkadasLAN (NeoForge 1.21.1)

Hep açık bilgisayardaki sunucu için: portu UPnP ile açar, adresi gösterir,
görüş mesafesini sınırlayarak internet kullanımını azaltır.

## 1. jar dosyasını üret
GitHub yolu:
1. github.com'da yeni bir depo aç ve bu klasörün içindekileri yükle.
2. `.github` klasörü gizli olduğu için yüklenmezse: "Add file > Create new file",
   ad olarak `.github/workflows/build.yml` yaz ve dosyanın içeriğini yapıştır.
3. "Actions" sekmesinde derleme bitince `arkadaslan-jar` dosyasını indir ve zip'ten çıkar.

Kendi bilgisayarında: JDK 21 ve Gradle 8.14 ile `gradle build` (çıktı: `build/libs`).

## 2. Sunucuyu kur (hep açık bilgisayarda)
1. neoforged.net'ten 1.21.1 kurucusunu indir: `java -jar <kurucu>.jar --installServer`
2. `run.bat` / `run.sh` ile bir kez çalıştır, `eula.txt` içinde `eula=true` yap.
3. jar'ı ve paketin modlarını `mods` klasörüne koy. Yalnızca istemciye ait modları
   (gölgelendirici, minimap arayüzü vb.) sunucudan çıkarman gerekebilir.
   Paketin hazır "server pack"i varsa onu kullan.
4. Eski dünyanı taşımak için `saves/<dünya adı>` klasörünü sunucuda `world` adıyla kopyala
   (önce yedek al).
5. `server.properties`: `white-list=true`, `online-mode=true`. Arkadaşların için
   konsolda `whitelist add <isim>`, kendin için ayrıca `op <isim>`.
6. Bilgisayarda uyku modunu kapat.

## 3. Bağlan
Adres sunucu konsolunda yazar; oyunda operatörler `/adres` ile görür.
Arkadaşlarının bu modu kurması gerekmez.

## Ayarlar
`config/arkadaslan-common.toml` (değiştirince sunucuyu yeniden başlat).

## Sınırlar
- Modeminde UPnP açık olmalı; değilse portu elle yönlendir.
- CGNAT varsa doğrudan IPv4 bağlantısı çalışmaz. IPv6 için iki tarafta da IPv6 olmalı
  ve modemin güvenlik duvarında porta izin vermen gerekebilir.
- Ev IP'n değişebilir; Discord webhook ayarı yeni adresi otomatik gönderir.
