import React, { useMemo, useRef } from 'react';
import type { EarthquakeItem, FilterParams } from '../types/earthquake';
import type {
  DisplayEarthquakeItem,
  EventViewMode,
  MagnitudeTierFilter
} from '../utils/eventGrouping';
import { parseItemLocation } from '../utils/locationHelper';
import { formatRelativeTime } from '../utils/timeHelper';
import { formatUserDistance, type Coordinates } from '../utils/geoHelper';
import {
  formatDepth,
  formatMagnitudeValue,
  formatSolutionQuality,
  formatSourceLabel,
  formatTsiWithUtc,
  getMagClass
} from '../utils/formatters';
import { TURKISH_PROVINCES } from '../data/provinces';
import { ActivitySummaryStrip } from './ActivitySummaryStrip';
import {
  IconAlertTriangle,
  IconChevronRight,
  IconClock,
  IconGlobe,
  IconLake,
  IconSea,
  IconSearch
} from './Icons';

interface EarthquakeListProps {
  items: EarthquakeItem[];
  displayItems?: DisplayEarthquakeItem[];
  summaryItems?: EarthquakeItem[];
  selectedItem: EarthquakeItem | null;
  onSelect: (item: EarthquakeItem) => void;
  onKeyboardSelect?: (item: EarthquakeItem) => void;
  onOpenDetail: (item: EarthquakeItem) => void;
  loading: boolean;
  timeRange?: FilterParams['timeRange'];
  totalCount?: number;
  countTitle?: string;
  hasMore?: boolean;
  loadingMore?: boolean;
  onLoadMore?: () => void;
  error?: string | null;
  onRetry?: () => void;
  userLocation?: Coordinates | null;
  nowMs?: number;
  viewMode?: EventViewMode;
  onViewModeChange?: (mode: EventViewMode) => void;
  showViewModeToggle?: boolean;
  activeTier?: MagnitudeTierFilter;
  onSelectTier?: (tier: MagnitudeTierFilter) => void;
  activeProvinceSlug?: string | null;
  onSelectProvinceSlug?: (slug: string) => void;
}

interface EarthquakeCardItemProps {
  entry: DisplayEarthquakeItem;
  index: number;
  isSelected: boolean;
  onSelect: (item: EarthquakeItem) => void;
  onOpenDetail: (item: EarthquakeItem) => void;
  onNavigateCard: (nextIndex: number) => void;
  userLocation?: Coordinates | null;
  nowMs?: number;
}

const SKELETON_ROWS = [0, 1, 2, 3, 4, 5];

const EarthquakeCardItem = React.memo<EarthquakeCardItemProps>(({
  entry,
  index,
  isSelected,
  onSelect,
  onOpenDetail,
  onNavigateCard,
  userLocation,
  nowMs
}) => {
  const item = entry.primary;
  const partner = entry.partner;
  const magVal = item.magnitude?.value;
  const magType = item.magnitude?.type ?? '';
  const loc = parseItemLocation(item);
  const relTime = formatRelativeTime(item.occurredAt, nowMs);
  const magDisplay = formatMagnitudeValue(magVal);
  const depthDisplay = formatDepth(item.depthKm);
  const userDist = userLocation
    ? formatUserDistance(userLocation, item.latitude, item.longitude)
    : null;

  const partnerMagText = partner?.magnitude?.value !== null && partner?.magnitude?.value !== undefined
    ? partner.magnitude.value.toFixed(1)
    : null;
  const primaryMagText = magVal !== null && magVal !== undefined ? magVal.toFixed(1) : null;

  const handleCardKeyDown = (e: React.KeyboardEvent<HTMLButtonElement>) => {
    if (e.key === 'ArrowDown') {
      e.preventDefault();
      onNavigateCard(index + 1);
    } else if (e.key === 'ArrowUp') {
      e.preventDefault();
      onNavigateCard(index - 1);
    } else if (e.key === 'Enter' || e.key === ' ' || e.key === 'Spacebar') {
      e.preventDefault();
      onOpenDetail(item);
    }
  };

  return (
    <article
      className={`earthquake-card ${isSelected ? 'selected' : ''}`}
      aria-current={isSelected ? 'true' : undefined}
    >
      <button
        type="button"
        className="card-select-surface"
        data-card-index={index}
        aria-pressed={isSelected}
        aria-label={`${loc.displayTitle}, Büyüklük ${magDisplay}${magType && magVal !== null && magVal !== undefined ? ` ${magType}` : ''}, Derinlik ${depthDisplay}. Haritada seçmek için tıklayın, detayları açmak için Enter veya Boşluk tuşuna basın.`}
        onClick={() => onSelect(item)}
        onKeyDown={handleCardKeyDown}
      >
        <div className={`mag-badge ${getMagClass(magVal)}`}>
          <span className="mag-value tabular-nums">{magVal !== null && magVal !== undefined ? magVal.toFixed(1) : '—'}</span>
          {magType ? <span className="mag-type">{magType}</span> : null}
        </div>

        <div className="card-body">
          <div className="card-title-header">
            <h3 className="card-place-title">{loc.displayTitle}</h3>
            {relTime && <span className="badge-rel-time">{relTime}</span>}
          </div>

          <div className="card-time">
            <span className="time-with-icon tabular-nums">
              <IconClock size={11} /> {formatTsiWithUtc(item.occurredAt)}
            </span>
            {loc.isLake ? (
              <span className="card-env-tag lake"><IconLake size={11} /> Göl</span>
            ) : loc.isOffshore ? (
              <span className="card-env-tag sea"><IconSea size={11} /> Deniz</span>
            ) : loc.isCrossBorder ? (
              <span className="card-env-tag border"><IconGlobe size={11} /> Sınır Ötesi</span>
            ) : null}
          </div>

          <div className="card-specs card-details">
            {partner ? (
              <span
                className="detail-matched-badge detail-unified-badge tabular-nums"
                title={`AFAD ve Kandilli tarafından eşleştirilen aynı deprem olayı (${formatSourceLabel(item.source)} ${primaryMagText ?? '—'} · ${formatSourceLabel(partner.source)} ${partnerMagText ?? '—'})`}
              >
                ✓ {formatSourceLabel(item.source)} {primaryMagText ?? '—'} · {formatSourceLabel(partner.source)} {partnerMagText ?? '—'}
              </span>
            ) : (
              <span className={`source-tag ${item.source === 'KOERI' ? 'tag-koeri' : 'tag-afad'}`}>
                {formatSourceLabel(item.source)}
              </span>
            )}
            <span className="detail-item">
              <strong className="tabular-nums">{depthDisplay}</strong>
            </span>
            {userDist && (
              <span className="detail-distance-badge tabular-nums" title="Konumunuza yaklaşık kuş uçuşu mesafe (tarayıcıda hesaplandı)">
                • {userDist.label}
              </span>
            )}
            {item.solutionQuality && !partner && (
              <span className="detail-quality-badge">{formatSolutionQuality(item.solutionQuality, true)}</span>
            )}
            {!partner && item.matchStatus === 'AUTO_MATCHED' && (
              <span className="detail-matched-badge" title="AFAD ve Kandilli bültenleriyle karşılıklı doğrulanmış sismik olay">
                <span className="matched-badge-full">✓ AFAD &amp; Kandilli</span>
                <span className="matched-badge-short" aria-hidden="true">✓ Çift Kaynak</span>
              </span>
            )}
            {item.revisionNumber > 1 && (
              <span className="detail-rev-badge tabular-nums">Rev. {item.revisionNumber}</span>
            )}
          </div>
        </div>
      </button>

      <a
        href={`/deprem/${encodeURIComponent(item.id)}`}
        className="btn-card-detail"
        onClick={(e) => {
          if (!e.metaKey && !e.ctrlKey && !e.shiftKey && !e.altKey && e.button === 0) {
            e.preventDefault();
            onOpenDetail(item);
          }
        }}
        title="Deprem detaylarını aç"
        aria-label={`${loc.displayTitle} deprem detaylarını aç, büyüklük ${magDisplay}${magType && magVal !== null && magVal !== undefined ? ` ${magType}` : ''}`}
      >
        <IconChevronRight size={16} />
      </a>
    </article>
  );
});

EarthquakeCardItem.displayName = 'EarthquakeCardItem';

const ProvinceDirectoryNav: React.FC<{
  activeProvinceSlug?: string | null;
  onSelectProvinceSlug?: (slug: string) => void;
}> = React.memo(({ activeProvinceSlug, onSelectProvinceSlug }) => (
  <details className="province-seo-directory">
    <summary className="province-seo-summary">
      İllere Göre Son Depremler (81 İl)
    </summary>
    <nav className="province-seo-grid" aria-label="81 İl Son Depremler Dizini">
      {TURKISH_PROVINCES.map((province) => {
        const isCurrent = activeProvinceSlug === province.slug;
        return (
          <a
            key={province.slug}
            href={`/son-depremler/${province.slug}`}
            className={`province-seo-link ${isCurrent ? 'active' : ''}`}
            aria-current={isCurrent ? 'page' : undefined}
            onClick={(e) => {
              if (
                onSelectProvinceSlug &&
                !e.metaKey &&
                !e.ctrlKey &&
                !e.shiftKey &&
                !e.altKey &&
                e.button === 0
              ) {
                e.preventDefault();
                onSelectProvinceSlug(province.slug);
              }
            }}
          >
            {province.name}
          </a>
        );
      })}
    </nav>
  </details>
));

ProvinceDirectoryNav.displayName = 'ProvinceDirectoryNav';

export const EarthquakeList: React.FC<EarthquakeListProps> = ({
  items,
  displayItems,
  summaryItems,
  selectedItem,
  onSelect,
  onKeyboardSelect,
  onOpenDetail,
  loading,
  timeRange = '24h',
  totalCount,
  countTitle,
  hasMore,
  loadingMore,
  onLoadMore,
  error,
  onRetry,
  userLocation,
  nowMs,
  viewMode = 'unified',
  onViewModeChange,
  showViewModeToggle = false,
  activeTier = null,
  onSelectTier,
  activeProvinceSlug,
  onSelectProvinceSlug
}) => {
  const scrollAreaRef = useRef<HTMLDivElement>(null);

  const entries = useMemo<DisplayEarthquakeItem[]>(
    () => displayItems ?? items.map((primary) => ({ primary })),
    [displayItems, items]
  );

  const stripItems = summaryItems ?? items;

  const handleNavigateCard = (nextIndex: number) => {
    if (nextIndex < 0 || nextIndex >= entries.length) return;
    const targetBtn = scrollAreaRef.current?.querySelector<HTMLButtonElement>(
      `button[data-card-index="${nextIndex}"]`
    );
    targetBtn?.focus();
    (onKeyboardSelect ?? onSelect)(entries[nextIndex].primary);
  };

  if (loading && items.length === 0) {
    return (
      <div className="list-wrapper" aria-busy="true" aria-label="Son depremler yükleniyor">
        <div className="list-header">
          <h2 className="list-title">Deprem Olayları</h2>
          <span className="list-hint" role="status">Son depremler yükleniyor...</span>
        </div>
        <div className="earthquake-scroll-area list-skeleton-area" aria-hidden="true">
          {SKELETON_ROWS.map((idx) => (
            <div key={idx} className="skeleton-card">
              <div className="skeleton-badge" />
              <div className="skeleton-body">
                <div className="skeleton-line skeleton-line-title" />
                <div className="skeleton-line skeleton-line-sub" />
                <div className="skeleton-line skeleton-line-meta" />
              </div>
            </div>
          ))}
        </div>
      </div>
    );
  }

  if (error && items.length === 0) {
    return (
      <div className="list-wrapper">
        <div className="list-empty list-error-state" aria-live="assertive" role="alert">
          <span className="empty-icon"><IconAlertTriangle size={32} /></span>
          <h3>Bağlantı / Servis Hatası</h3>
          <p>{error}</p>
          {onRetry && (
            <button
              type="button"
              className="btn-error-retry"
              onClick={onRetry}
            >
              Tekrar Dene
            </button>
          )}
        </div>
      </div>
    );
  }

  if (items.length === 0 && stripItems.length === 0) {
    return (
      <div className="list-wrapper">
        <div className="list-empty" aria-live="polite">
          <span className="empty-icon"><IconSearch size={32} /></span>
          <h3>Kayıt Bulunamadı</h3>
          <p>Belirttiğiniz filtre kriterlerine uygun bir deprem kaydı bulunamadı. Filtreleri genişleterek tekrar deneyin.</p>
        </div>
        <ProvinceDirectoryNav
          activeProvinceSlug={activeProvinceSlug}
          onSelectProvinceSlug={onSelectProvinceSlug}
        />
      </div>
    );
  }

  const countDisplay = totalCount !== undefined && totalCount > entries.length
    ? `${entries.length} / ${totalCount}`
    : `${entries.length}`;

  return (
    <div className="list-wrapper">
      <div className="list-header">
        <h2 className="list-title" title={countTitle}>
          Deprem Olayları
          <span className="list-title-count"> (<span className="tabular-nums">{countDisplay}</span>)</span>
        </h2>

        {showViewModeToggle && onViewModeChange ? (
          <div className="view-mode-toggle" role="group" aria-label="Liste görünüm modu">
            <button
              type="button"
              className={`view-mode-btn ${viewMode === 'unified' ? 'active' : ''}`}
              aria-pressed={viewMode === 'unified'}
              title="AFAD ve Kandilli eşleşen kayıtları tek olay kartında birleştir"
              onClick={() => onViewModeChange('unified')}
            >
              Birleştirilmiş
            </button>
            <button
              type="button"
              className={`view-mode-btn ${viewMode === 'all' ? 'active' : ''}`}
              aria-pressed={viewMode === 'all'}
              title="AFAD ve Kandilli bülten kayıtlarını ayrı ayrı listele"
              onClick={() => onViewModeChange('all')}
            >
              Tüm Raporlar
            </button>
          </div>
        ) : (
          <span
            className="list-hint"
            title="AFAD ve Kandilli otomatik çözümleri genellikle 2–5 dk içinde yansır; ↑/↓ ile gezin, Enter ile detay açın"
          >
            2–5 dk AFAD/Kandilli<span className="list-hint-kbd"> • ↑/↓</span>
          </span>
        )}
      </div>

      <ActivitySummaryStrip
        items={stripItems}
        timeRange={timeRange}
        nowMs={nowMs}
        activeTier={activeTier}
        onSelectTier={onSelectTier}
      />

      <div className="earthquake-scroll-area" ref={scrollAreaRef} aria-label="Deprem Listesi">
        {entries.length === 0 && activeTier ? (
          <div className="list-empty" aria-live="polite">
            <span className="empty-icon"><IconSearch size={28} /></span>
            <h3>Bu Büyüklük Bandında Kayıt Yok</h3>
            <p>Seçili büyüklük bandında eşleşen olay bulunmuyor.</p>
            {onSelectTier && (
              <button
                type="button"
                className="btn-error-retry"
                onClick={() => onSelectTier(null)}
              >
                Band Filtresini Kaldır
              </button>
            )}
          </div>
        ) : (
          entries.map((entry, idx) => (
            <EarthquakeCardItem
              key={entry.primary.id}
              entry={entry}
              index={idx}
              isSelected={
                selectedItem?.id === entry.primary.id ||
                (entry.partner !== undefined && selectedItem?.id === entry.partner.id)
              }
              onSelect={onSelect}
              onOpenDetail={onOpenDetail}
              onNavigateCard={handleNavigateCard}
              userLocation={userLocation}
              nowMs={nowMs}
            />
          ))
        )}

        {hasMore && (
          <div className="list-load-more-container list-load-more">
            <button
              type="button"
              className="btn-load-more"
              onClick={onLoadMore}
              disabled={loadingMore}
            >
              {loadingMore ? 'Daha fazla yükleniyor...' : 'Daha Fazla Olay Yükle'}
            </button>
          </div>
        )}

        <ProvinceDirectoryNav
          activeProvinceSlug={activeProvinceSlug}
          onSelectProvinceSlug={onSelectProvinceSlug}
        />
      </div>
    </div>
  );
};
