import type { EarthquakeItem } from '../types/earthquake';
import { findProvinceByName } from '../data/provinces';

export interface ParsedLocation {
  isOffshore: boolean;
  isLake: boolean;
  isCrossBorder: boolean;
  environment: 'offshore' | 'lake' | 'cross_border' | 'land';
  displayTitle: string;
  region: string;
  nearestSettlement: string | null;
  distanceKm: number | null;
}

const KNOWN_UPPER_ACRONYMS = new Set(['AFAD', 'KOERI', 'MTA', 'KAF', 'DAF', 'EAF', 'BDTIM']);

function isAllCapsPlace(text: string): boolean {
  const letters = text.replace(/[^A-Za-zÇĞİÖŞÜçğıöşü]/g, '');
  if (letters.length < 3) return false;
  return letters === letters.toLocaleUpperCase('tr-TR') && letters !== letters.toLocaleLowerCase('tr-TR');
}

function titleCaseToken(token: string, useTurkishLocale: boolean): string {
  if (!token) return token;
  if (KNOWN_UPPER_ACRONYMS.has(token)) return token;
  const lower = useTurkishLocale ? token.toLocaleLowerCase('tr-TR') : token.toLowerCase();
  const first = useTurkishLocale ? lower.charAt(0).toLocaleUpperCase('tr-TR') : lower.charAt(0).toUpperCase();
  return first + lower.slice(1);
}

/**
 * Converts ALL-CAPS Kandilli bulletin place strings (e.g. "AKDAM-KOZAN (ADANA)", "KALEMKOY-KINIK (IZMIR)")
 * into readable Turkish title case ("Akdam-Kozan (Adana)", "Kalemkoy-Kinik (İzmir)") while leaving
 * already mixed-case AFAD titles untouched.
 */
export function formatPlaceDisplayTitle(raw: string): string {
  const trimmed = raw.trim();
  if (!trimmed || !isAllCapsPlace(trimmed)) {
    return trimmed;
  }

  const hasTurkishUpper = /[İŞĞÜÖÇ]/.test(trimmed);

  // Format parenthesized province segments using canonical Turkish province names when recognized
  const formatted = trimmed.replace(/\(([^()]+)\)/g, (_full, inner: string) => {
    const matchedProvince = findProvinceByName(inner);
    if (matchedProvince) {
      return `(${matchedProvince.name})`;
    }
    const innerFormatted = inner.replace(/[A-Za-zÇĞİÖŞÜ]+/g, (word) => titleCaseToken(word, hasTurkishUpper));
    return `(${innerFormatted})`;
  });

  // Title-case tokens outside parentheses without touching already-resolved province text inside (...)
  return formatted.replace(/(^|\))([^()]*)/g, (_seg, lead: string, outside: string) => {
    const next = outside.replace(/[A-Za-zÇĞİÖŞÜ]+/g, (word) => {
      if (word.toUpperCase() === 'DENIZI') return 'Denizi';
      if (word.toUpperCase() === 'KORFEZI') return 'Körfezi';
      if (word.toUpperCase() === 'GOLU') return 'Gölü';
      if (word.toUpperCase() === 'ACIKLARI') return 'Açıkları';
      return titleCaseToken(word, hasTurkishUpper);
    });
    return lead + next;
  });
}

export function parseItemLocation(item: EarthquakeItem): ParsedLocation {
  const rawPlace = item.place?.trim() || '';
  const isLakeByName = /(^|\s)(van g[oö]l[uü]|hazar g[oö]l[uü]|iznik g[oö]l[uü]|beyşehir g[oö]l[uü]|eğridir g[oö]l[uü]|sapanca g[oö]l[uü]|burdur g[oö]l[uü]|tuz g[oö]l[uü]|akşehir g[oö]l[uü]|g[oö]l[uü]?|baraj[iı]?)(\s|$|\(|-)/i.test(rawPlace);

  if (item.displayLocation && item.environment && !isLakeByName) {
    const isLake = item.environment === 'lake';
    const isOffshore = !isLake && (item.environment === 'offshore');
    const isCrossBorder = !isLake && (item.environment === 'cross_border');
    return {
      isOffshore,
      isLake,
      isCrossBorder,
      environment: isLake ? 'lake' : isOffshore ? 'offshore' : isCrossBorder ? 'cross_border' : 'land',
      displayTitle: formatPlaceDisplayTitle(item.displayLocation),
      region: formatPlaceDisplayTitle(item.place?.split('-')[0]?.trim() || item.province || 'Bölge'),
      nearestSettlement: item.nearestSettlement ?? null,
      distanceKm: item.distanceToCoastKm ?? null
    };
  }

  const bracketMatch = rawPlace.match(/^(.*?)\s*-\s*\[([0-9.,]+)\s*km\]\s*(.*?)(?:\s*\((.*?)\))?$/i);

  if (bracketMatch) {
    const region = formatPlaceDisplayTitle(bracketMatch[1].trim());
    const distanceKm = parseFloat(bracketMatch[2].replace(',', '.'));
    const district = formatPlaceDisplayTitle(bracketMatch[3].trim());
    const province = bracketMatch[4]?.trim() ? formatPlaceDisplayTitle(bracketMatch[4].trim()) : '';
    const nearestSettlement = district + (province ? ` (${province})` : '');

    const isSea = /(deniz|k[oö]rfez|akdeniz|karadeniz|ege|marmara)/i.test(region);
    const isLake = isLakeByName || /(^|\s)(van g[oö]l[uü]|hazar g[oö]l[uü]|iznik g[oö]l[uü]|beyşehir g[oö]l[uü]|eğridir g[oö]l[uü]|sapanca g[oö]l[uü]|burdur g[oö]l[uü]|tuz g[oö]l[uü]|akşehir g[oö]l[uü]|g[oö]l[uü]?|baraj[iı]?)(\s|$|\(|-)/i.test(region);

    if (isLake) {
      return {
        isOffshore: false,
        isLake: true,
        isCrossBorder: false,
        environment: 'lake',
        displayTitle: `${region} (${district} kıyısına • ${distanceKm} km)`,
        region,
        nearestSettlement,
        distanceKm
      };
    } else if (isSea) {
      return {
        isOffshore: true,
        isLake: false,
        isCrossBorder: false,
        environment: 'offshore',
        displayTitle: `${region} (Türkiye kıyısına • ${district} açıklarında • ${distanceKm} km)`,
        region,
        nearestSettlement,
        distanceKm
      };
    } else {
      return {
        isOffshore: false,
        isLake: false,
        isCrossBorder: true,
        environment: 'cross_border',
        displayTitle: `${region} (${district} sınırında • ${distanceKm} km)`,
        region,
        nearestSettlement,
        distanceKm
      };
    }
  }

  const normalizedPlace = formatPlaceDisplayTitle(rawPlace);

  const isPureLake = isLakeByName || /(^|\s)(van g[oö]l[uü]|hazar g[oö]l[uü]|iznik g[oö]l[uü]|beyşehir g[oö]l[uü]|eğridir g[oö]l[uü]|sapanca g[oö]l[uü]|burdur g[oö]l[uü]|tuz g[oö]l[uü]|akşehir g[oö]l[uü])(\s|$|\()/i.test(rawPlace);
  if (isPureLake) {
    return {
      isOffshore: false,
      isLake: true,
      isCrossBorder: false,
      environment: 'lake',
      displayTitle: `${normalizedPlace} (Göl İçi)`,
      region: normalizedPlace,
      nearestSettlement: item.district ? `${item.district}${item.province ? ` (${item.province})` : ''}` : null,
      distanceKm: null
    };
  }

  const isPureSea = /(deniz|k[oö]rfez|akdeniz|karadeniz|ege|marmara)/i.test(rawPlace) &&
    !rawPlace.toLowerCase().includes('denizli');
  if (isPureSea) {
    return {
      isOffshore: true,
      isLake: false,
      isCrossBorder: false,
      environment: 'offshore',
      displayTitle: `${normalizedPlace} (Açık Deniz)`,
      region: normalizedPlace,
      nearestSettlement: item.district ? `${item.district}${item.province ? ` (${item.province})` : ''}` : null,
      distanceKm: null
    };
  }

  return {
    isOffshore: false,
    isLake: false,
    isCrossBorder: false,
    environment: 'land',
    displayTitle: normalizedPlace || (item.district ? `${item.district} (${item.province ?? ''})` : item.province ?? 'Bilinmeyen Konum'),
    region: item.province || 'Kara',
    nearestSettlement: null,
    distanceKm: null
  };
}
