import { describe, expect, it } from 'vitest';
import {
  formatDepth,
  formatMagnitudeCompact,
  formatMagnitudeValue,
  formatMagnitudeWithScale,
  formatSolutionQuality,
  formatSourceFullLabel,
  formatSourceLabel,
  formatTsiDateTime,
  formatTsiTime,
  formatTsiWithUtc,
  formatUtcDateTime,
  formatUtcTime,
  getMagClass,
  getMagnitudeTier
} from './formatters';

describe('formatters — time formatting (Europe/Istanbul & UTC)', () => {
  it('pins TSİ time to Europe/Istanbul (+03:00)', () => {
    expect(formatTsiTime('2026-04-12T22:30:15Z')).toBe('01:30:15 TSİ');
    expect(formatTsiTime(null)).toBe('Bilinmiyor');
    expect(formatTsiTime('not-a-date')).toBe('Bilinmiyor');
  });

  it('formats UTC time and date-time cleanly', () => {
    expect(formatUtcTime('2026-04-12T22:30:15Z')).toBe('22:30 UTC');
    expect(formatUtcTime(undefined)).toBe('');
    expect(formatUtcDateTime('2026-04-12T22:30:15Z')).toBe('2026-04-12 22:30 UTC');
    expect(formatUtcDateTime('2026-04-12T22:30:15Z', { withSeconds: true })).toBe('2026-04-12 22:30:15 UTC');
    expect(formatUtcDateTime(null)).toBe('-');
  });

  it('includes UTC date only when TSİ and UTC fall on different calendar days', () => {
    // 10:15 UTC == 13:15 TSİ (same calendar day: 12 Apr)
    const sameDay = formatTsiWithUtc('2026-04-12T10:15:00Z');
    expect(sameDay).toContain('13:15 TSİ');
    expect(sameDay).toContain('(10:15 UTC)');

    // 22:30 UTC (12 Apr) == 01:30 TSİ (13 Apr) -> different calendar days
    const rollover = formatTsiWithUtc('2026-04-12T22:30:00Z');
    expect(rollover).toContain('13');
    expect(rollover).toContain('01:30 TSİ');
    expect(rollover).toContain('12');
    expect(rollover).toContain('22:30 UTC');
    expect(rollover).not.toContain('(22:30 UTC)');

    expect(formatTsiWithUtc(null)).toBe('-');
    expect(formatTsiDateTime(undefined)).toBe('-');
  });
});

describe('formatters — 4-tier seismic magnitude ramp and data honesty', () => {
  it('classifies magnitude tiers and CSS classes accurately', () => {
    expect(getMagnitudeTier(null)).toBe('gray');
    expect(getMagnitudeTier(undefined)).toBe('gray');
    expect(getMagnitudeTier(Number.NaN)).toBe('gray');
    expect(getMagnitudeTier(2.9)).toBe('green');
    expect(getMagnitudeTier(3.0)).toBe('yellow');
    expect(getMagnitudeTier(4.4)).toBe('yellow');
    expect(getMagnitudeTier(4.5)).toBe('orange');
    expect(getMagnitudeTier(5.9)).toBe('orange');
    expect(getMagnitudeTier(6.0)).toBe('red');
    expect(getMagnitudeTier(7.8)).toBe('red');

    expect(getMagClass(null)).toBe('mag-gray');
    expect(getMagClass(5.1)).toBe('mag-orange');
    expect(getMagClass(6.4)).toBe('mag-red');
  });

  it('uses "Raporlanmadı" fallback for missing magnitude and depth values', () => {
    expect(formatMagnitudeValue(null)).toBe('Raporlanmadı');
    expect(formatMagnitudeValue(undefined)).toBe('Raporlanmadı');
    expect(formatMagnitudeValue(Number.NaN)).toBe('Raporlanmadı');
    expect(formatMagnitudeValue(4.26)).toBe('4.3');

    expect(formatMagnitudeWithScale(null)).toBe('Raporlanmadı');
    expect(formatMagnitudeWithScale({ value: null, type: 'ML' })).toBe('Raporlanmadı');
    expect(formatMagnitudeWithScale({ value: 4.2, type: 'ML' })).toBe('4.2 ML');
    expect(formatMagnitudeWithScale({ value: 5.0, type: '  ' })).toBe('5.0');

    expect(formatMagnitudeCompact(null)).toBe('Deprem');
    expect(formatMagnitudeCompact({ value: 3.8, type: 'ML' })).toBe('M3.8');

    expect(formatDepth(null)).toBe('Raporlanmadı');
    expect(formatDepth(Number.NaN)).toBe('Raporlanmadı');
    expect(formatDepth(7.5)).toBe('7.5 km');
  });

  it('formats solution quality and official source labels', () => {
    expect(formatSolutionQuality('AUTOMATIC')).toBe('Otomatik Çözüm');
    expect(formatSolutionQuality('AUTOMATIC', true)).toBe('Otomatik');
    expect(formatSolutionQuality('MANUAL_REVIEWED')).toBe('Uzman İncelemesi');
    expect(formatSolutionQuality('MANUAL', true)).toBe('İncelendi');
    expect(formatSolutionQuality('PRELIMINARY')).toBe('Ön Çözüm');
    expect(formatSolutionQuality(null)).toBe('');

    expect(formatSourceLabel('KOERI')).toBe('Kandilli');
    expect(formatSourceLabel('AFAD')).toBe('AFAD');
    expect(formatSourceFullLabel('KOERI')).toBe('Kandilli (KOERI)');
    expect(formatSourceFullLabel('AFAD')).toBe('AFAD');
  });
});
