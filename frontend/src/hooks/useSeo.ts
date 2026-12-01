import { useEffect } from 'react';
import type { EarthquakeItem } from '../types/earthquake';
import { parseItemLocation } from '../utils/locationHelper';
import { formatDepth, formatMagnitudeCompact, formatMagnitudeWithScale } from '../utils/formatters';
import { findProvinceByName } from '../data/provinces';

const FAQ_PAGE_SCHEMA = {
  '@type': 'FAQPage',
  mainEntity: [
    {
      '@type': 'Question',
      name: 'Türkiye Deprem Haritası verileri nereden alınmaktadır?',
      acceptedAnswer: {
        '@type': 'Answer',
        text: 'Haritada sunulan sarsıntı verileri, T.C. İçişleri Bakanlığı Afet ve Acil Durum Yönetimi Başkanlığı (AFAD) Deprem Dairesi ve Boğaziçi Üniversitesi Kandilli Rasathanesi (KOERI-BDTİM) kamuya açık bültenlerinden otomatik olarak derlenmektedir.'
      }
    },
    {
      '@type': 'Question',
      name: 'AFAD ile Kandilli Rasathanesi deprem verileri arasında neden fark olabilir?',
      acceptedAnswer: {
        '@type': 'Answer',
        text: 'AFAD ve Kandilli Rasathanesi farklı sismik istasyon ağlarına ve farklı jeolojik hesaplama modellerine sahiptir. Depremin ilk anlarında otomatik hesaplamalar farklılık gösterebilir; sismologların manuel revizyonları sonrasında veriler birbirine yaklaşır.'
      }
    },
    {
      '@type': 'Question',
      name: 'Deprem büyüklük türleri (Mw, ML, Md) ne anlama gelir?',
      acceptedAnswer: {
        '@type': 'Answer',
        text: 'Mw (Moment Büyüklüğü), açığa çıkan fiziksel enerjiyi ölçen en güvenilir büyüklük birimidir. ML (Yerel Büyüklük / Richter), yerel sismografların genliğine dayanır. Md (Süreye Bağlı Büyüklük) ise sarsıntı sinyalinin süresinden hesaplanır.'
      }
    },
    {
      '@type': 'Question',
      name: 'Deprem haritası verileri ne sıklıkla güncellenir?',
      acceptedAnswer: {
        '@type': 'Answer',
        text: 'Uygulama arka planda 5 dakikada bir otomatik olarak güncellenir. Ayrıca kullanıcılar arayüzdeki \'Yenile\' butonunu kullanarak istedikleri an en güncel sarsıntıları sorgulayabilir.'
      }
    },
    {
      '@type': 'Question',
      name: 'Deprem izleme haritası mobil cihazlarda ve çevrimdışı çalışır mı?',
      acceptedAnswer: {
        '@type': 'Answer',
        text: 'Evet. Proje Aşamalı Web Uygulaması (PWA) olarak geliştirilmiştir. Akıllı telefonunuza ana ekran uygulaması olarak yüklenebilir ve internet kesintilerinde cihaz hafızasına alınan son depremleri göstermeye devam eder.'
      }
    }
  ]
};

interface UseSeoOptions {
  provinceName?: string | null;
  activeItem?: EarthquakeItem | null;
}

export function useSeo({ provinceName, activeItem }: UseSeoOptions) {
  useEffect(() => {
    const origin = window.location.origin;
    const matchedProvince = provinceName ? findProvinceByName(provinceName) : null;
    const provinceSlug = matchedProvince?.slug;
    const eventPathMatch = window.location.pathname.match(/^\/deprem\/([^/]+)\/?$/i);
    let routeEventId: string | null = null;
    if (eventPathMatch) {
      try {
        routeEventId = decodeURIComponent(eventPathMatch[1]);
      } catch {
        routeEventId = eventPathMatch[1];
      }
    }
    const canonicalEventId = routeEventId ? (activeItem?.id ?? routeEventId) : null;

    // Query parameters (?event=...) should never alter canonical tags, while /deprem/:id permalinks keep their own canonical URL.
    const canonicalUrl = canonicalEventId
      ? `${origin}/deprem/${encodeURIComponent(canonicalEventId)}`
      : provinceSlug
        ? `${origin}/son-depremler/${provinceSlug}`
        : `${origin}/`;

    let pageTitle = 'Türkiye Deprem İzleme - Canlı AFAD & Kandilli Haritası ve Son Depremler';
    let metaDescription = 'AFAD ve Kandilli anlık açık verileriyle Türkiye ve komşu ülkelerdeki son depremleri canlı interaktif harita, derinlik, büyüklük ve revizyon geçmişiyle izleyin.';

    if (activeItem) {
      const loc = parseItemLocation(activeItem);
      const magCompact = formatMagnitudeCompact(activeItem.magnitude);
      const magWithScale = formatMagnitudeWithScale(activeItem.magnitude);
      const depthText = formatDepth(activeItem.depthKm);
      pageTitle = `${magCompact} - ${loc.displayTitle} Depremi | Türkiye Deprem İzleme`;
      metaDescription = `${loc.displayTitle} bölgesinde gerçekleşen ${magWithScale} büyüklüğündeki depremin koordinatları, odak derinliği (${depthText}) ve sismik verileri.`;
    } else if (provinceName) {
      pageTitle = `${provinceName} Son Depremler - Canlı Deprem Haritası | Türkiye Deprem İzleme`;
      metaDescription = `${provinceName} ve çevresinde meydana gelen güncel sarsıntılar, son deprem listesi ve canlı fay haritası ile anlık güncellenmektedir.`;
    }

    document.title = pageTitle;

    // Update Meta Description
    let descTag = document.querySelector('meta[name="description"]');
    if (!descTag) {
      descTag = document.createElement('meta');
      descTag.setAttribute('name', 'description');
      document.head.appendChild(descTag);
    }
    descTag.setAttribute('content', metaDescription);

    // Update Canonical URL
    let canonTag = document.querySelector('link[rel="canonical"]');
    if (!canonTag) {
      canonTag = document.createElement('link');
      canonTag.setAttribute('rel', 'canonical');
      document.head.appendChild(canonTag);
    }
    canonTag.setAttribute('href', canonicalUrl);

    // Update Open Graph tags
    const setOgTag = (property: string, content: string) => {
      let og = document.querySelector(`meta[property="${property}"]`);
      if (!og) {
        og = document.createElement('meta');
        og.setAttribute('property', property);
        document.head.appendChild(og);
      }
      og.setAttribute('content', content);
    };

    setOgTag('og:title', pageTitle);
    setOgTag('og:description', metaDescription);
    setOgTag('og:url', canonicalUrl);

    // Build Schema.org JSON-LD graph (GEO / WebApplication & BreadcrumbList standard)
    const jsonLdGraph: Record<string, unknown>[] = [
      {
        '@type': 'WebApplication',
        '@id': `${origin}/#webapp`,
        name: 'Türkiye Deprem Haritası',
        alternateName: 'AFAD & Kandilli Canlı Deprem İzleme Haritası',
        description: 'AFAD ve Kandilli Rasathanesi kamuya açık verileriyle Türkiye son depremlerini canlı harita üzerinde gösteren bağımsız sismik izleme platformu.',
        url: `${origin}/`,
        applicationCategory: 'UtilitiesApplication',
        operatingSystem: 'All',
        inLanguage: 'tr',
        offers: {
          '@type': 'Offer',
          price: '0',
          priceCurrency: 'TRY',
          url: `${origin}/`
        }
      },
      {
        '@type': 'WebSite',
        '@id': `${origin}/#website`,
        url: `${origin}/`,
        name: 'Türkiye Deprem Haritası',
        alternateName: [
          'Deprem Haritası',
          'Türkiye Canlı Deprem İzleme',
          'AFAD ve Kandilli Deprem Haritası'
        ],
        inLanguage: 'tr'
      },
      {
        '@type': 'BreadcrumbList',
        itemListElement: [
          {
            '@type': 'ListItem',
            position: 1,
            name: 'Ana Sayfa',
            item: `${origin}/`
          },
          ...(provinceName && provinceSlug ? [{
            '@type': 'ListItem',
            position: 2,
            name: `${provinceName} Son Depremler`,
            item: `${origin}/son-depremler/${provinceSlug}`
          }] : [])
        ]
      },
      { ...FAQ_PAGE_SCHEMA, '@id': `${origin}/#faq` }
    ];

    if (activeItem) {
      const loc = parseItemLocation(activeItem);
      const srcName = activeItem.source === 'KOERI' ? 'Kandilli Rasathanesi' : 'AFAD';
      const magWithScale = formatMagnitudeWithScale(activeItem.magnitude);
      const depthText = formatDepth(activeItem.depthKm);
      jsonLdGraph.push({
        '@type': 'Event',
        '@id': `${origin}/deprem/${encodeURIComponent(activeItem.id)}`,
        name: `${loc.displayTitle} Depremi`,
        startDate: activeItem.occurredAt,
        location: {
          '@type': 'Place',
          name: loc.displayTitle,
          geo: {
            '@type': 'GeoCoordinates',
            latitude: activeItem.latitude,
            longitude: activeItem.longitude
          }
        },
        description: `${loc.displayTitle} bölgesinde ${magWithScale} büyüklüğünde, ${depthText} odak derinliğinde ${srcName} tarafından kaydedilen deprem.`
      });
    }

    // Insert or update script tag
    let scriptTag = document.getElementById('schema-org-seo') as HTMLScriptElement | null;
    if (!scriptTag) {
      scriptTag = document.createElement('script');
      scriptTag.id = 'schema-org-seo';
      scriptTag.type = 'application/ld+json';
      document.head.appendChild(scriptTag);
    }
    scriptTag.textContent = JSON.stringify({
      '@context': 'https://schema.org',
      '@graph': jsonLdGraph
    });
  }, [provinceName, activeItem]);
}
