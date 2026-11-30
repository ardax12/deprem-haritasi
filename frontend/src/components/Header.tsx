import React, { useEffect, useRef, useState } from 'react';
import type { Freshness, SourceStatus, SystemStatus } from '../types/earthquake';
import { fetchStatus } from '../services/api';
import { formatSourceFullLabel, formatTsiDateTime, formatTsiTime, formatUtcTime } from '../utils/formatters';
import { IconInfo, IconDownload, IconSeismicLogo } from './Icons';

interface HeaderProps {
  freshness?: Freshness;
  itemsCount?: number;
  totalCount: number;
  loading: boolean;
  onRefresh: () => void;
  onOpenInfo?: () => void;
  isInstallable?: boolean;
  onInstall?: () => void;
  isOnline?: boolean;
  nowMs?: number;
}

type EffectiveFreshness = 'offline' | 'connecting' | 'current' | 'delayed' | 'stale';

function formatLastFetch(isoStr?: string | null): string {
  const tsi = formatTsiTime(isoStr);
  if (tsi === 'Bilinmiyor') return tsi;
  const utc = formatUtcTime(isoStr);
  return utc ? `${tsi} (${utc})` : tsi;
}

function computeEffectiveFreshness(
  freshness: Freshness | undefined,
  isOnline: boolean,
  nowMs: number
): EffectiveFreshness {
  if (!isOnline) return 'offline';
  if (!freshness) return 'connecting';

  const ts = freshness.lastSuccessfulFetchAt ? Date.parse(freshness.lastSuccessfulFetchAt) : Number.NaN;
  const ageMinutes = Number.isNaN(ts) ? null : (nowMs - ts) / 60_000;

  if ((ageMinutes !== null && ageMinutes > 60) || freshness.status === 'stale') {
    return 'stale';
  }
  if ((ageMinutes !== null && ageMinutes > 20) || freshness.status === 'delayed' || freshness.status === 'error') {
    return 'delayed';
  }
  return 'current';
}

function getSourceBadgeMeta(source: SourceStatus, nowMs: number): { cls: string; label: string } {
  const ts = source.lastSuccessfulFetchAt ? Date.parse(source.lastSuccessfulFetchAt) : Number.NaN;
  const ageMinutes = Number.isNaN(ts) ? null : (nowMs - ts) / 60_000;

  if (source.status === 'error') {
    return { cls: 'badge-red', label: 'Hata' };
  }
  if ((ageMinutes !== null && ageMinutes > 60) || source.status === 'stale') {
    return { cls: 'badge-red', label: 'Eski (> 60 dk)' };
  }
  if ((ageMinutes !== null && ageMinutes > 20) || source.status === 'delayed') {
    return { cls: 'badge-yellow', label: 'Gecikmeli' };
  }
  return { cls: 'badge-green', label: 'Güncel' };
}

export const Header: React.FC<HeaderProps> = ({
  freshness,
  itemsCount,
  totalCount,
  loading,
  onRefresh,
  onOpenInfo,
  isInstallable,
  onInstall,
  isOnline = true,
  nowMs
}) => {
  const [disclaimerCompact, setDisclaimerCompact] = useState<boolean>(() => {
    try {
      return (
        localStorage.getItem('deprem_disclaimer_compact') === 'true' ||
        localStorage.getItem('deprem_disclaimer_dismissed') === 'true'
      );
    } catch {
      return false;
    }
  });

  const [internalNowMs, setInternalNowMs] = useState<number>(() => Date.now());
  const [popoverOpen, setPopoverOpen] = useState<boolean>(false);
  const [systemStatus, setSystemStatus] = useState<SystemStatus | null>(null);
  const [statusLoading, setStatusLoading] = useState<boolean>(false);
  const [statusError, setStatusError] = useState<string | null>(null);

  const popoverWrapperRef = useRef<HTMLDivElement>(null);
  const popoverTriggerRef = useRef<HTMLButtonElement>(null);

  // Lightweight 30s ticker when parent doesn't supply a synchronized clock
  useEffect(() => {
    if (nowMs !== undefined) return;
    const timer = window.setInterval(() => {
      setInternalNowMs(Date.now());
    }, 30_000);
    return () => window.clearInterval(timer);
  }, [nowMs]);

  const effectiveNowMs = nowMs ?? internalNowMs;

  // Fetch per-source AFAD/KOERI health when popover opens
  useEffect(() => {
    if (!popoverOpen) return;
    let active = true;

    fetchStatus()
      .then((res) => {
        if (active) setSystemStatus(res);
      })
      .catch((err: unknown) => {
        if (active) {
          setStatusError(err instanceof Error ? err.message : 'Kaynak durumu alınamadı.');
        }
      })
      .finally(() => {
        if (active) setStatusLoading(false);
      });

    return () => {
      active = false;
    };
  }, [popoverOpen]);

  const handleTogglePopover = () => {
    const next = !popoverOpen;
    setPopoverOpen(next);
    if (next) {
      setStatusLoading(true);
      setStatusError(null);
    }
  };

  // Close popover on Escape or outside click
  useEffect(() => {
    if (!popoverOpen) return;

    const handleKeyDown = (e: KeyboardEvent) => {
      if (e.key === 'Escape') {
        e.preventDefault();
        setPopoverOpen(false);
        popoverTriggerRef.current?.focus();
      }
    };

    const handlePointerDown = (e: MouseEvent) => {
      if (popoverWrapperRef.current && !popoverWrapperRef.current.contains(e.target as Node)) {
        setPopoverOpen(false);
      }
    };

    window.addEventListener('keydown', handleKeyDown);
    document.addEventListener('mousedown', handlePointerDown);
    return () => {
      window.removeEventListener('keydown', handleKeyDown);
      document.removeEventListener('mousedown', handlePointerDown);
    };
  }, [popoverOpen]);

  const handleToggleDisclaimerCompact = (nextCompact: boolean) => {
    setDisclaimerCompact(nextCompact);
    try {
      localStorage.setItem('deprem_disclaimer_compact', String(nextCompact));
      localStorage.removeItem('deprem_disclaimer_dismissed');
    } catch {
      // Ignore storage failures in restricted browsing contexts
    }
  };

  const effectiveFreshness = computeEffectiveFreshness(freshness, isOnline, effectiveNowMs);

  const badgeMeta: Record<EffectiveFreshness, { cls: string; text: string; title: string }> = {
    offline: {
      cls: 'badge-gray',
      text: '○ Çevrimdışı',
      title: 'İnternet bağlantısı yok — kaynak detaylarını görüntüle'
    },
    connecting: {
      cls: 'badge-gray',
      text: 'Bağlanıyor...',
      title: 'Kaynak bağlantısı kuruluyor'
    },
    current: {
      cls: 'badge-green',
      text: '● Canlı / Güncel',
      title: 'Kaynak güncel (< 20 dk) — AFAD ve Kandilli durumunu gör'
    },
    delayed: {
      cls: 'badge-yellow',
      text: '▲ Gecikmeli Veri',
      title: 'Veri alımı 20 dakikadan uzun süredir gecikmeli — kaynak durumunu gör'
    },
    stale: {
      cls: 'badge-red',
      text: '✕ Eski Veri (> 60 dk)',
      title: 'Veri alımı 60 dakikadan eski — kaynak durumunu gör'
    }
  };

  const activeBadge = badgeMeta[effectiveFreshness];

  const countDisplay = itemsCount !== undefined && totalCount > itemsCount
    ? `${itemsCount} / ${totalCount}`
    : `${totalCount}`;

  return (
    <header className="app-header">
      <section
        className={`header-disclaimer-banner ${disclaimerCompact ? 'header-disclaimer-compact' : ''}`}
        aria-label="Resmi Bilgilendirme Notu"
      >
        <span className="disclaimer-icon" aria-hidden="true"><IconInfo size={14} /></span>
        {disclaimerCompact ? (
          <span className="disclaimer-text disclaimer-text-compact">
            Bağımsız açık veri izleme aracıdır; resmi acil durum veya erken uyarı sistemi değildir (AFAD &amp; Kandilli).
          </span>
        ) : (
          <span className="disclaimer-text">
            <strong>Bilgilendirme Notu:</strong> Bağımsız açık veri izleme aracıdır; resmi acil durum hizmeti veya erken uyarı sistemi değildir. Veriler{' '}
            <a href="https://deprem.afad.gov.tr" target="_blank" rel="noopener noreferrer" className="external-link">
              AFAD
            </a>{' '}ve{' '}
            <a href="https://www.koeri.boun.edu.tr/scripts/lst0.asp" target="_blank" rel="noopener noreferrer" className="external-link">
              Kandilli Rasathanesi (KOERI-BDTİM)
            </a>{' '}kamuya açık bültenlerinden derlenmektedir.
          </span>
        )}
        <button
          type="button"
          className="btn-dismiss-banner"
          onClick={() => handleToggleDisclaimerCompact(!disclaimerCompact)}
          aria-expanded={!disclaimerCompact}
          aria-label={disclaimerCompact ? 'Bilgilendirme notunu genişlet' : 'Bilgilendirme notunu küçült'}
          title={disclaimerCompact ? 'Tam bilgilendirme notunu göster' : 'Bilgilendirme notunu tek satıra küçült'}
        >
          {disclaimerCompact ? 'Detay' : 'Küçült'}
        </button>
      </section>

      <div className="header-main">
        <div className="header-title-group">
          <div className="header-logo-icon" aria-hidden="true">
            <IconSeismicLogo size={22} />
          </div>
          <div>
            <h1 className="header-title">Türkiye Deprem İzleme Haritası</h1>
            <p className="header-subtitle">
              AFAD &amp; Kandilli Açık Deprem Kataloğu • <span className="tabular-nums">{countDisplay}</span> Olay Listelendi
            </p>
          </div>
        </div>

        <div className="header-actions">
          <div className="status-indicators" ref={popoverWrapperRef}>
            <span className="source-label">Kaynaklar: <strong>AFAD &amp; Kandilli</strong></span>
            <button
              ref={popoverTriggerRef}
              type="button"
              className={`badge badge-trigger ${activeBadge.cls}`}
              title={activeBadge.title}
              aria-expanded={popoverOpen}
              aria-haspopup="dialog"
              aria-controls="source-health-popover"
              onClick={handleTogglePopover}
            >
              <span>{activeBadge.text}</span>
              <span className="badge-caret" aria-hidden="true">{popoverOpen ? '▴' : '▾'}</span>
            </button>
            <span className="last-sync-time tabular-nums">
              Son Kontrol: {formatLastFetch(freshness?.lastSuccessfulFetchAt)}
            </span>

            {popoverOpen && (
              <div
                id="source-health-popover"
                className="source-health-popover"
                role="dialog"
                aria-label="Kaynak Sağlık Durumu"
              >
                <div className="source-popover-header">
                  <strong>Kaynak Sağlık Durumu</strong>
                  <button
                    type="button"
                    className="btn-popover-close"
                    onClick={() => setPopoverOpen(false)}
                    aria-label="Kaynak durum penceresini kapat"
                  >
                    ✕
                  </button>
                </div>

                {statusLoading && (
                  <p className="source-popover-state" aria-live="polite">AFAD ve Kandilli durumu sorgulanıyor...</p>
                )}

                {statusError && (
                  <p className="source-popover-error" role="alert">{statusError}</p>
                )}

                {!statusLoading && !statusError && systemStatus && (
                  <div className="source-popover-list">
                    {systemStatus.sources.map((src) => {
                      const meta = getSourceBadgeMeta(src, effectiveNowMs);
                      return (
                        <div key={src.name} className="source-popover-item">
                          <div className="source-popover-row">
                            <span className="source-popover-name">{formatSourceFullLabel(src.name)}</span>
                            <span className={`badge ${meta.cls}`}>{meta.label}</span>
                          </div>
                          <div className="source-popover-meta tabular-nums">
                            <span>Son başarılı alım: {formatLastFetch(src.lastSuccessfulFetchAt)}</span>
                            {src.coverage.from && src.coverage.to && (
                              <span>
                                Katalog kapsamı: {formatTsiDateTime(src.coverage.from)} — {formatTsiDateTime(src.coverage.to)}
                              </span>
                            )}
                          </div>
                        </div>
                      );
                    })}
                  </div>
                )}

                <p className="source-popover-footnote">
                  20 dk üzeri gecikmeli, 60 dk üzeri eski veri olarak işaretlenir.
                </p>
              </div>
            )}
          </div>

          {isInstallable && (
            <button
              type="button"
              className="btn-install-app"
              onClick={onInstall}
              title="Deprem Haritasını Cihazınıza Yükleyin (PWA)"
              aria-label="Uygulamayı Yükle"
            >
              <IconDownload size={15} className="install-icon" />
              <span>Uygulamayı Yükle</span>
            </button>
          )}

          {onOpenInfo && (
            <button
              type="button"
              className="btn-info"
              onClick={onOpenInfo}
              title="Deprem Bilgi Rehberi ve SSS"
              aria-label="Deprem Bilgi Rehberi ve Sıkça Sorulan Sorular"
            >
              <IconInfo size={15} />
              <span>Rehber & SSS</span>
            </button>
          )}

          <button
            type="button"
            className={`btn-refresh ${loading ? 'loading' : ''}`}
            onClick={onRefresh}
            disabled={loading}
            aria-label="Verileri Şimdi Yenile"
            title="Verileri Yenile"
          >
            <svg
              width="15"
              height="15"
              viewBox="0 0 24 24"
              fill="none"
              stroke="currentColor"
              strokeWidth="2"
              strokeLinecap="round"
              strokeLinejoin="round"
              className={`refresh-icon ${loading ? 'spinning' : ''}`}
              aria-hidden="true"
            >
              <path d="M23 4v6h-6" />
              <path d="M1 20v-6h6" />
              <path d="M3.51 9a9 9 0 0 1 14.85-3.36L23 10M1 14l4.64 4.36A9 9 0 0 0 20.49 15" />
            </svg>
            <span>{loading ? 'Yenileniyor...' : 'Yenile'}</span>
          </button>
        </div>
      </div>
    </header>
  );
};
