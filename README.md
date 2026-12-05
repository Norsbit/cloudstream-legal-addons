# CloudStream Yasal İçerik Eklentileri

CloudStream 3 (cs3) için hazırlanmış, **yasal ve ücretsiz kaynaklar** çeken eklenti deposu.

## Eklentiler

| Eklenti | Kaynak | İçerik | TvType |
|---|---|---|---|
| `ArchiveOrgProvider` | [archive.org](https://archive.org) | Ücretsiz filmler, klasik diziler, animeler, kısa filmler (17M+ kayıt) | Movie, TvSeries |
| `AdultEmbedProvider` | [adultembed.com](https://adultembed.com) | +18 içerik (uygulamada "NSFW sağlayıcılar" seçeneği açıkken görünür) | NSFW |

> Bu depo **korsan içerik çekmez**. Tüm kaynaklar API'lerini açıkça ücretsiz sunan
> servislerdir (Internet Archive kamuya açık arşiv; AdultEmbed anahtarsız açık API).

## Gereksinimler

- JDK 17
- Android SDK (bu makinede: `/Users/tarikguven/Library/Android/sdk`, `local.properties` içinde tanımlı)
- İnternet (ilk derlemede Gradle + bağımlılıklar indirilir)

## Derleme

```bash
cd cloudstream-legal-addons

# Tüm eklentileri derle → **/build/*.cs3
./gradlew make

# Tek eklenti
./gradlew ArchiveOrgProvider:make
./gradlew AdultEmbedProvider:make

# Repo JSON üret (build/plugins.json)
./gradlew makePluginsJson
```

Çıktılar: `ArchiveOrgProvider/build/*.cs3` ve `AdultEmbedProvider/build/*.cs3`.

## Telefona kurulum (yerel test)

1. `.cs3` dosyasını telefona kopyala.
2. CloudStream 3 → **Ayarlar → Eklentiler → Yerel eklenti seç** (dosya seçici).
3. Yeni Android sürümlerinde uygulamaya "Tüm dosyalara erişim" izni ver:
   ```bash
   adb shell appops set --uid com.lagradost.cloudstream3.prerelease MANAGE_EXTERNAL_STORAGE allow
   ```
   (Paket adı kullandığınız cs3 sürümüne göre değişir: `.debug`, `.prerelease` vb.)

## GitHub'da yayınlama (repo URL'si)

1. Bu depoyu GitHub'a itin (`main`/`master`).
2. `repo.json` içindeki `KULLANICI_AD/depo_adi` yazan yeri kendi deponuzla değiştirin:
   `https://raw.githubusercontent.com/KULLANICI_AD/depo_adi/builds/plugins.json`
3. `.github/workflows/build.yml` her push'ta `./gradlew make makePluginsJson` çalıştırıp
   `builds` branch'ine `.cs3` + `plugins.json` dosyalarını iter.
4. CloudStream'de **Ayarlar → Eklentiler → Depo ekle** ile şu URL'yi verin:
   `https://raw.githubusercontent.com/KULLANICI_AD/depo_adi/master/repo.json`

## Sürümleme

Her yayınlamada ilgili modülün `build.gradle.kts` dosyasındaki `version = 1`
değerini `1` artırın; CloudStream güncelleme olarak algılar.

## Proje yapısı

```
cloudstream-legal-addons/
├── build.gradle.kts            # Kök: AGP, Kotlin, cloudstream gradle eklentisi
├── settings.gradle.kts         # build.gradle.kts olan klasörleri otomatik modül yapar
├── repo.json                   # CloudStream depo manifestosu
├── gradlew                     # Gradle 8.12 wrapper
├── .github/workflows/build.yml # CI: derle + builds branch'ine push
├── ArchiveOrgProvider/
│   ├── build.gradle.kts        # version, description, status, tvTypes, iconUrl
│   └── src/main/
│       ├── AndroidManifest.xml
│       └── kotlin/com/tarikguven/archiveorg/
│           ├── ArchiveOrgPlugin.kt     # @CloudstreamPlugin kayıt
│           └── ArchiveOrgProvider.kt   # MainAPI: getMainPage/search/load/loadLinks
└── AdultEmbedProvider/
    ├── build.gradle.kts
    └── src/main/
        ├── AndroidManifest.xml
        └── kotlin/com/tarikguven/adultembed/
            ├── AdultEmbedPlugin.kt
            └── AdultEmbedProvider.kt
```

## API notları (doğrulanmış, 2026-12)

### archive.org
- Liste/arama: `GET /advancedsearch.php?q=...&fl[]=identifier&fl[]=title&fl[]=mediatype&rows=26&page=N&output=json`
- Detay: `GET /metadata/{identifier}` → `metadata` + `files`
- Oynatma: `GET /download/{identifier}/{dosya}` (doğrudan mp4/h264)
- Koleksiyonlar: `feature_films` (~30K), `classic_tv` (~11K), `anime` (~38K), `short_films` (~4.7K)

### adultembed.com
- Arama: `GET /api/v1/search?q=...&page=N`
- Kategoriler: `GET /api/v1/categories?page=1`
- Kategoriye göre liste: `GET /api/database/browse/?categories={slug}&sort=-published_at&page=N`
- Detay: `GET /api/videos/{id}`
- Oynatma zinciri:
  1. `GET /player/embed/{id}/` → `NONCE` + `PRIMARY_ID`
  2. `POST /player/resolve/{id}/` (`{"n": NONCE, "source_id": PRIMARY_ID}`, `Referer: .../player/embed/{id}/`)
  3. `GET {r}` → `302` → Direct CDN (`*.mp4`) **veya** DoodStream tarzı embed (`playmogo.com/e/...`)
- Nonce IP'ye bağlı ~90 sn; 403/boş yanıtta player sayfası yeniden çekilir.
- `source_type=direct` kaynağına sahip ~72K video doğrudan CDN'den oynar.
- Yerleşik `Playmogo` extractor'ı CloudStream'de hazır kayıtlıdır.
