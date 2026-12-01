import React, { useEffect, useRef, useState } from 'react';
import type { Freshness, SourceStatus, SystemStatus } from '../types/earthquake';
import { fetchStatus } from '../services/api';
import { formatSourceFullLabel, formatTsiDateTime, formatTsiTime, formatUtcTime } from '../utils/formatters';
import {
  IconChevronDown,
  IconDownload,
  IconInfo,
  IconRefresh,
  IconSeismicLogo,
  IconX
} from './Icons';

interface HeaderProps {
  freshness?: Freshness;
  itemsCount?: number;
  totalCount: number;
  countTitle?: string;
  loading: boolean;
  onRefresh: () => void;
  onOpenInfo?: () => void;
  isInstallable?: boolean;
  onInstall?: () => void;
  isOnline?: boolean;
  nowMs?: number;
  activeProvinceName?: string | null;
  onNavigateHome?: () => void;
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
  countTitle,
  loading,
  onRefresh,
  onOpenInfo,
  isInstallable,
  onInstall,
  isOnline = true,
  nowMs,
  activeProvinceName,
  onNavigateHome
}) => {
  const [disclaimerCompact, setDisclaimerCompact] = useState<boolean>(() => {
    try {
      const savedCompact = localStorage.getItem('deprem_disclaimer_compact');
      if (savedCompact !== null) {
        return savedCompact === 'true';
      }
      if (localStorage.getItem('deprem_disclaimer_dismissed') === 'true') {
        return true;
      }
    } catch {
      // Ignore storage access errors
    }
    return typeof window !== 'undefined' && window.innerWidth <= 640;
  });

  const [internalNowMs, setInternalNowMs] = useState<number>(() => Date.now());
  const [popoverOpen, setPopoverOpen] = useState<boolean>(false);
  const [systemStatus, setSystemStatus] = useState<SystemStatus | null>(null);
  const [statusLoading, setStatusLoading] = useState<boolean>(false);
  const [statusError, setStatusError] = useState<string | null>(null);

  const popoverWrapperRef = useRef<HTMLDivElement>(null);
  const popoverTriggerRef = useRef<HTMLButtonElement>(null);
  const popoverCloseBtnRef = useRef<HTMLButtonElement>(null);

  useEffect(() => {
    if (nowMs !== undefined) return;
    const timer = window.setInterval(() => {
      setInternalNowMs(Date.now());
    }, 30_000);
    return () => window.clearInterval(timer);
  }, [nowMs]);

  const effectiveNowMs = nowMs ?? internalNowMs;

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

  const handleClosePopover = (restoreFocus: boolean) => {
    setPopoverOpen(false);
    if (restoreFocus) {
      popoverTriggerRef.current?.focus();
    }
  };

  const handleTogglePopover = () => {
    const next = !popoverOpen;
    setPopoverOpen(next);
    if (next) {
      setStatusLoading(true);
      setStatusError(null);
    }
  };

  useEffect(() => {
    if (!popoverOpen) return;

    const focusFrame = window.requestAnimationFrame(() => {
      popoverCloseBtnRef.current?.focus();
    });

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
      window.cancelAnimationFrame(focusFrame);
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

  const badgeMeta: Record<EffectiveFreshness, { cls: string; dotCls: string; text: string; title: string }> = {
    offline: {
      cls: 'badge-gray',
      dotCls: 'status-dot-gray',
      text: 'Çevrimdışı',
      title: 'İnternet bağlantısı yok — kaynak detaylarını görüntüle'
    },
    connecting: {
      cls: 'badge-gray',
      dotCls: 'status-dot-gray',
      text: 'Bağlanıyor...',
      title: 'Kaynak bağlantısı kuruluyor'
    },
    current: {
      cls: 'badge-green',
      dotCls: 'status-dot-green',
      text: 'Canlı / Güncel',
      title: 'Kaynak güncel (< 20 dk) — AFAD ve Kandilli durumunu gör'
    },
    delayed: {
      cls: 'badge-yellow',
      dotCls: 'status-dot-yellow',
      text: 'Gecikmeli Veri',
      title: 'Veri alımı 20 dakikadan uzun süredir gecikmeli — kaynak durumunu gör'
    },
    stale: {
      cls: 'badge-red',
      dotCls: 'status-dot-red',
      text: 'Eski Veri (> 60 dk)',
      title: 'Veri alımı 60 dakikadan eski — kaynak durumunu gör'
    }
  };

  const activeBadge = badgeMeta[effectiveFreshness];

  const countDisplay = itemsCount !== undefined && totalCount > itemsCount
    ? `${itemsCount} / ${totalCount}`
    : `${totalCount}`;

  return (
    <header className="app-header">
      {!disclaimerCompact && (
        <section
          className="header-disclaimer-banner"
          aria-label="Resmi Bilgilendirme Notu"
        >
          <span className="disclaimer-icon" aria-hidden="true"><IconInfo size={13} /></span>
          <span className="disclaimer-text disclaimer-text-compact">
            Bağımsız açık veri izleme aracıdır; resmi acil durum veya erken uyarı sistemi değildir (
            <a href="https://deprem.afad.gov.tr" target="_blank" rel="noopener noreferrer" className="external-link">
              AFAD
            </a>{' '}
            &amp;{' '}
            <a href="http://www.koeri.boun.edu.tr/scripts/lst0.asp" target="_blank" rel="noopener noreferrer" className="external-link">
              Kandilli
            </a>
            ).
          </span>
          <button
            type="button"
            className="btn-dismiss-banner"
            onClick={() => handleToggleDisclaimerCompact(true)}
            aria-expanded="true"
            aria-label="Bilgilendirme notunu küçült"
            title="Bilgilendirme çubuğunu küçült"
          >
            Küçült
          </button>
        </section>
      )}

      <div className="header-main">
        <div className="header-title-group">
          <div className="brand-mark" aria-hidden="true">
            <IconSeismicLogo size={18} />
          </div>
          <div className="header-title-inline">
            <h1 className="header-title">
              {activeProvinceName ? (
                <a
                  href="/"
                  className="header-title-link"
                  title="Tüm Türkiye deprem haritasına dön"
                  onClick={(e) => {
                    if (
                      onNavigateHome &&
                      !e.metaKey &&
                      !e.ctrlKey &&
                      !e.shiftKey &&
                      !e.altKey &&
                      e.button === 0
                    ) {
                      e.preventDefault();
                      onNavigateHome();
                    }
                  }}
                >
                  {activeProvinceName} Son Depremler
                </a>
              ) : (
                'Türkiye Deprem İzleme Haritası'
              )}
            </h1>
            <span className="header-count-pill tabular-nums" title={countTitle ?? 'Listelenen deprem kaydı sayısı'}>
              {countDisplay}
            </span>
            {disclaimerCompact && (
              <button
                type="button"
                className="btn-disclaimer-restore"
                onClick={() => handleToggleDisclaimerCompact(false)}
                aria-expanded="false"
                aria-label="Bilgilendirme notunu genişlet"
                title="Bağımsız açık veri izleme aracıdır; resmi acil durum veya erken uyarı sistemi değildir (AFAD & Kandilli) — genişletmek için tıklayın"
              >
                <IconInfo size={13} />
              </button>
            )}
          </div>
        </div>

        <div className="header-actions">
          <div className="status-indicators" ref={popoverWrapperRef}>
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
              <span className={`status-dot ${activeBadge.dotCls}`} aria-hidden="true" />
              <span>{activeBadge.text}</span>
              <IconChevronDown
                size={12}
                className={`badge-caret-icon ${popoverOpen ? 'rotated' : ''}`}
              />
            </button>
            <span className="last-sync-time tabular-nums">
              {formatLastFetch(freshness?.lastSuccessfulFetchAt)}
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
                    ref={popoverCloseBtnRef}
                    type="button"
                    className="btn-popover-close"
                    onClick={() => handleClosePopover(true)}
                    aria-label="Kaynak durum penceresini kapat"
                  >
                    <IconX size={14} />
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
                            <span>Son alım: {formatLastFetch(src.lastSuccessfulFetchAt)}</span>
                            {src.coverage.from && src.coverage.to && (
                              <span>
                                Kapsam: {formatTsiDateTime(src.coverage.from)} — {formatTsiDateTime(src.coverage.to)}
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

          <div className="header-btn-group">
            {isInstallable && (
              <button
                type="button"
                className="btn-install-app"
                onClick={onInstall}
                title="Deprem Haritasını Cihazınıza Yükleyin (PWA)"
                aria-label="Uygulamayı Yükle"
              >
                <IconDownload size={14} className="install-icon" />
                <span className="btn-label-desktop">Yükle</span>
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
                <IconInfo size={14} />
                <span className="btn-label-desktop">Rehber</span>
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
              <IconRefresh size={14} className={`refresh-icon ${loading ? 'spinning' : ''}`} />
              <span>{loading ? 'Yenileniyor...' : 'Yenile'}</span>
            </button>
          </div>
        </div>
      </div>
    </header>
  );
};
