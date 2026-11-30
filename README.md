# Türkiye Deprem İzleme Haritası

Türkiye ve yakın çevresindeki güncel sismik hareketliliği **AFAD** (Afet ve Acil Durum Yönetimi Başkanlığı) ve **Kandilli Rasathanesi (KOERI-BDTİM)** açık bültenlerinden derleyen, kaynak revizyonlarını ve kurumlar arası eşleşmeleri takip eden, topluluk tabanlı *"Sarsıntıyı Hissettiniz mi?"* (`felt_report`) bildirimlerini ve **MTA** diri fay hattı bağlamını sunan açık kaynaklı izleme platformu.

> **Önemli Bilgilendirme:** Bu platform bağımsız bir açık veri izleme arayüzüdür; **resmi bir acil durum, afet müdahale veya erken uyarı sistemi değildir.** Deprem anında ve sonrasında resmi duyurular için daima [AFAD (afad.gov.tr)](https://www.afad.gov.tr) ve yetkili kurumların yönlendirmelerini esas alın.

---

## Temel Özellikler

- **Çift Kaynaklı Veri Alımı & Revizyon Takibi:** AFAD JSON API ve Kandilli (KOERI) `lst0.asp` bültenlerini arka planda periyodik olarak çeker, revizyon geçmişini saklar ve aynı olaya ait kurum kayıtlarını otomatik eşleştirir.
- **Sismik Radar Arayüzü (WCAG 2.2 AA):**
  - Harita (MapLibre GL + MTA diri fay hatları) ve erişilebilir olay listesi (haritasız tam klavye navigasyonu: `/` arama, `↑`/`↓` olay gezintisi, `Enter` detay).
  - Büyüklüklerin 4 kademeli renk + sayısal ölçek (`ML`/`Mw`/`Md`) ile çift kodlanması ve tüm zamanlarda **TSİ + UTC** gösterimi.
  - Canlı 30 sn veri tazeliği saati (>20 dk gecikmeli, >60 dk eski veri uyarısı) ve AFAD/KOERI ayrı kaynak sağlık penceresi.
  - Sıfır sunucu maliyetli istemci içi sismik özet şeridi, isteğe bağlı (yalnızca tarayıcı içi) konum mesafesi ve en yakın MTA diri fay geometrik mesafe bilgisi.
- **Sarsıntıyı Hissettiniz mi? (Crowdsourced Felt Reports):** IP hash tabanlı tekrar/oran sınırlamalı (`X-Real-IP` / `CF-Connecting-IP` yapılandırılabilir) hissedilme anketi ve EMS-98 uyumlu özet.
- **Günlük Arşiv & Saklama Politikası:** 90 günden eski olayların doğrulamalı NDJSON/gzip arşiv dışa aktarımı ve otomatik temizlik.
- **PWA & SEO:** Sürüm kontrollü Service Worker (`deprem-shell-v3`), 81 il sayfası (`/son-depremler/{il}`), olay kalıcı bağlantıları (`/deprem/{id}`), dinamik `sitemap.xml`, `robots.txt` ve `llms.txt`.

---

## Teknoloji Yığını

| Katman | Teknolojiler |
| :--- | :--- |
| **Backend** | Java 21, Spring Boot 4.1.1, Spring WebMVC, Spring Data JPA, Flyway, Caffeine Cache, Actuator |
| **Veritabanı** | PostgreSQL 16 (üretim) / H2 PostgreSQL uyumluluk modu (yerel geliştirme & test) |
| **Frontend** | React 19, TypeScript (`strict: true`), Vite 8, MapLibre GL 6, Vanilla CSS, Vitest 5 + Testing Library, `oxlint` |
| **Altyapı & CI** | Çok aşamalı `Dockerfile` (ARM64 + AMD64), Nginx `proxy_cache`, GitHub Actions (H2, PostgreSQL 16 `tr_TR`, Frontend) |

---

## Yerel Geliştirme

### Gereksinimler
- **JDK 21**
- **Node.js 22+** ve `npm`

### 1. Frontend Kurulum ve Geliştirme Sunucusu
```bash
cd frontend
npm ci
npm run dev
```
Geliştirme sunucusu `http://localhost:5173` üzerinde açılır ve `/api` isteklerini `http://localhost:8080` adresine yönlendirir.

### 2. Backend (H2 Bellek İçi Veritabanı)
```bash
# Linux / macOS
./gradlew bootRun

# Windows
.\gradlew.bat bootRun
```
Backend `http://localhost:8080` üzerinde çalışır. Spring Boot üzerinden derlenmiş statik dosyaları servis etmek için önce `frontend/` içinde `npm run build` çalıştırın (derlenmiş çıktı `src/main/resources/static/` dizinine yazılır ve `.gitignore` ile takip dışı tutulur).

### 3. Kalite ve Test Komutları (CI Eşleniği)
```bash
# Backend (compile warnings + unit/integration testleri)
./gradlew test build -x bootJar

# Backend (Türkçe yerel ayar regresyon kontrolü)
./gradlew test --rerun-tasks -Duser.language=tr -Duser.country=TR

# Frontend (Vitest + oxlint sıfır uyarı + TypeScript strict build)
cd frontend
npm test
npm run lint
npm run build
```

---

## Üretim Dağıtımı ($0/ay Hedef Mimari)

### 1. Oracle Cloud Always Free (Ampere A1 ARM64) + Cloudflare Free (Önerilen)

Uygulama `linux/arm64` ve `linux/amd64` uyumlu çok aşamalı [`Dockerfile`](Dockerfile), PostgreSQL 16 + Spring Boot + Nginx `proxy_cache` içeren [`docker-compose.prod.yml`](docker-compose.prod.yml) ve [`nginx/conf.d/deprem.conf`](nginx/conf.d/deprem.conf) / [`nginx/conf.d/deprem-ssl.conf.example`](nginx/conf.d/deprem-ssl.conf.example) yapılandırmasıyla sıfır maliyetli 7/24 üretim çalışması için hazırdır.

1. **OCI Always Free VM Kurulumu:**
   - Ubuntu 24.04 LTS üzerinde Ampere A1 (`VM.Standard.A1.Flex`, örn. 2–4 OCPU, 12–24 GB RAM) ve 200 GB blok disk oluşturun.
   - Güvenlik listesinde / UFW'de yalnızca `80/tcp`, `443/tcp` (tercihen Cloudflare IP aralıkları) ve `22/tcp` portlarını açın.
   - Docker Engine + Docker Compose eklentisini kurun.
2. **Ortam Değişkenleri:**
   - `.env.example` dosyasını `.env` olarak kopyalayın ve güçlü değerler girin:
     - `POSTGRES_PASSWORD`
     - `APP_SECURITY_SALT` (en az 32 rastgele karakter, örn. `openssl rand -hex 32`)
     - `APP_ADMIN_API_KEY` (arşiv dışa aktarma/doğrulama/backfill uç noktaları için)
     - `APP_SITE_BASE_URL` ve `CORS_ALLOWED_ORIGINS` (örn. `https://deprem.alanadiniz.com`)
     - `APP_SECURITY_TRUST_X_REAL_IP=true` (yalnızca Compose Nginx + Cloudflare arkasında!)
3. **Cloudflare Origin CA & SSL (Full Strict):**
   - Cloudflare panelinde domain DNS kaydını Proxy (turuncu bulut) ile OCI VM IP'sine yönlendirin ve SSL/TLS modunu **Full (strict)** yapın.
   - Cloudflare Origin CA sertifikasını `nginx/ssl/live/fullchain.pem` ve `nginx/ssl/live/privkey.pem` olarak yerleştirin (asla Git'e eklemeyin), `nginx/conf.d/deprem-ssl.conf.example` dosyasını `deprem-ssl.conf` olarak kopyalayın ve `nginx/conf.d/deprem.conf` içinde HTTP -> HTTPS `301` yönlendirmesini etkinleştirin.
4. **Başlatma:**
   ```bash
   docker compose -f docker-compose.prod.yml up -d --build
   ```
   - Nginx `/api/v1/earthquakes` ve `/api/v1/status` için kısa süreli mikro-önbellek (`proxy_cache` + `stale-while-revalidate`) ve `ShallowEtagHeaderFilter` ile trafik artışlarını backend'i yormadan karşılar.
   - `/archive` dizini kalıcı Docker volume üzerinde saklanır.
5. **Otomatik Yedekleme (OCI Object Storage — 20 GB Always Free):**
   - Günlük `pg_dump -Fc` çıktısını GPG ile şifreleyip `oci os object put` cron göreviyle OCI Object Storage ücretsiz katmanına aktarabilirsiniz.

### 2. Geçici Barındırma: Render + Supabase

Docker dağıtımı için [`render.yaml`](render.yaml) şablonu repoda korunmaktadır. Doğrudan Cloudflare/Nginx katmanı olmayan Render ortamlarında istemci IP sahteciliğini önlemek için `APP_SECURITY_TRUST_X_REAL_IP=false` olarak bırakın.

---

## Veri Kaynakları ve Atıflar

- **AFAD:** T.C. İçişleri Bakanlığı Afet ve Acil Durum Yönetimi Başkanlığı Deprem Dairesi Başkanlığı ([deprem.afad.gov.tr](https://deprem.afad.gov.tr))
- **KOERI:** Boğaziçi Üniversitesi Kandilli Rasathanesi ve Deprem Araştırma Enstitüsü — BDTİM ([koeri.boun.edu.tr](http://www.koeri.boun.edu.tr/scripts/lst0.asp))
- **MTA:** Maden Tetkik ve Arama Genel Müdürlüğü — Türkiye Diri Fay Haritası verileri
- **Harita Altlığı:** OpenStreetMap katkıcıları & OpenFreeMap vektör altlıkları

---

## Lisans

Bu proje açık kaynaklı olarak geliştirilmektedir. Detaylar ve katkı kuralları için [`AGENTS.md`](AGENTS.md) dosyasına göz atabilirsiniz.
