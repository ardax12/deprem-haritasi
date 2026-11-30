import type { EarthquakeItem } from '../types/earthquake';

export const TSI_TIME_ZONE = 'Europe/Istanbul';

export type MagnitudeTier = 'gray' | 'green' | 'yellow' | 'orange' | 'red';

function parseIsoDate(isoStr?: string | null): Date | null {
  if (!isoStr) return null;
  const d = new Date(isoStr);
  return Number.isNaN(d.getTime()) ? null : d;
}

function getCalendarDayInZone(date: Date, timeZone: string): string {
  return new Intl.DateTimeFormat('en-CA', {
    timeZone,
    year: 'numeric',
    month: '2-digit',
    day: '2-digit'
  }).format(date);
}

/**
 * Formats an ISO timestamp as HH:mm:ss TSİ pinned to Europe/Istanbul.
 */
export function formatTsiTime(isoStr?: string | null): string {
  const date = parseIsoDate(isoStr);
  if (!date) return 'Bilinmiyor';
  return (
    date.toLocaleTimeString('tr-TR', {
      timeZone: TSI_TIME_ZONE,
      hour: '2-digit',
      minute: '2-digit',
      second: '2-digit'
    }) + ' TSİ'
  );
}

/**
 * Formats an ISO timestamp as HH:mm UTC.
 */
export function formatUtcTime(isoStr?: string | null): string {
  const date = parseIsoDate(isoStr);
  if (!date) return '';
  return date.toISOString().substring(11, 16) + ' UTC';
}

/**
 * Formats an ISO timestamp in Turkish (Europe/Istanbul) with full date and time.
 */
export function formatTsiDateTime(
  isoStr?: string | null,
  options: { withSeconds?: boolean; month?: 'short' | 'long' } = {}
): string {
  const date = parseIsoDate(isoStr);
  if (!date) return '-';
  const { withSeconds = false, month = 'short' } = options;
  return (
    date.toLocaleString('tr-TR', {
      timeZone: TSI_TIME_ZONE,
      day: 'numeric',
      month,
      year: 'numeric',
      hour: '2-digit',
      minute: '2-digit',
      ...(withSeconds ? { second: '2-digit' } : {})
    }) + ' TSİ'
  );
}

/**
 * Formats an ISO timestamp in UTC (YYYY-MM-DD HH:mm[:ss] UTC).
 */
export function formatUtcDateTime(
  isoStr?: string | null,
  options: { withSeconds?: boolean } = {}
): string {
  const date = parseIsoDate(isoStr);
  if (!date) return '-';
  const endIdx = options.withSeconds ? 19 : 16;
  return date.toISOString().replace('T', ' ').substring(0, endIdx) + ' UTC';
}

/**
 * Formats an ISO timestamp showing both TSİ and UTC.
 * Automatically includes the UTC date when the UTC calendar day differs from TSİ (00:00–02:59 TSİ).
 */
export function formatTsiWithUtc(isoStr?: string | null): string {
  const date = parseIsoDate(isoStr);
  if (!date) return '-';

  const tsi = formatTsiDateTime(isoStr, { month: 'short', withSeconds: false });
  const tsiDay = getCalendarDayInZone(date, TSI_TIME_ZONE);
  const utcDay = getCalendarDayInZone(date, 'UTC');

  if (tsiDay !== utcDay) {
    const utcShort = date.toLocaleString('tr-TR', {
      timeZone: 'UTC',
      day: 'numeric',
      month: 'short',
      hour: '2-digit',
      minute: '2-digit'
    });
    return `${tsi} (${utcShort} UTC)`;
  }

  return `${tsi} (${formatUtcTime(isoStr)})`;
}

export function getMagnitudeTier(val?: number | null): MagnitudeTier {
  if (val === null || val === undefined || Number.isNaN(val)) return 'gray';
  if (val < 3.0) return 'green';
  if (val < 4.5) return 'yellow';
  if (val < 6.0) return 'orange';
  return 'red';
}

export function getMagClass(val?: number | null): string {
  return `mag-${getMagnitudeTier(val)}`;
}

export function formatMagnitudeValue(val?: number | null): string {
  if (val === null || val === undefined || Number.isNaN(val)) return 'Raporlanmadı';
  return val.toFixed(1);
}

export function formatMagnitudeWithScale(magnitude?: EarthquakeItem['magnitude'] | null): string {
  const val = magnitude?.value;
  if (val === null || val === undefined || Number.isNaN(val)) return 'Raporlanmadı';
  const scale = magnitude?.type?.trim();
  return scale ? `${val.toFixed(1)} ${scale}` : val.toFixed(1);
}

export function formatMagnitudeCompact(magnitude?: EarthquakeItem['magnitude'] | null): string {
  const val = magnitude?.value;
  if (val === null || val === undefined || Number.isNaN(val)) return 'Deprem';
  return `M${val.toFixed(1)}`;
}

export function formatDepth(depthKm?: number | null): string {
  if (depthKm === null || depthKm === undefined || Number.isNaN(depthKm)) return 'Raporlanmadı';
  return `${depthKm} km`;
}

export function formatSolutionQuality(quality?: string | null, compact = false): string {
  if (!quality) return '';
  const q = quality.toUpperCase();
  if (q === 'AUTOMATIC') return compact ? 'Otomatik' : 'Otomatik Çözüm';
  if (q === 'MANUAL' || q === 'MANUAL_REVIEWED') return compact ? 'İncelendi' : 'Uzman İncelemesi';
  if (q === 'PRELIMINARY') return 'Ön Çözüm';
  return quality;
}

export function formatSourceLabel(source?: string | null): string {
  return source === 'KOERI' ? 'Kandilli' : 'AFAD';
}

export function formatSourceFullLabel(source?: string | null): string {
  return source === 'KOERI' ? 'Kandilli (KOERI)' : 'AFAD';
}
