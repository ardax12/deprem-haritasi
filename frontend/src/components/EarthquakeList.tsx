import React, { useRef, useState } from 'react';
import type { EarthquakeItem, FilterParams } from '../types/earthquake';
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
import { ActivitySummaryStrip } from './ActivitySummaryStrip';
import { IconClock, IconSea, IconLake, IconGlobe, IconAlertTriangle, IconSearch, IconInfo } from './Icons';

interface EarthquakeListProps {
  items: EarthquakeItem[];
  selectedItem: EarthquakeItem | null;
  onSelect: (item: EarthquakeItem) => void;
  onOpenDetail: (item: EarthquakeItem) => void;
  loading: boolean;
  timeRange?: FilterParams['timeRange'];
  totalCount?: number;
  hasMore?: boolean;
  loadingMore?: boolean;
  onLoadMore?: () => void;
  error?: string | null;
  onRetry?: () => void;
  userLocation?: Coordinates | null;
  nowMs?: number;
}

interface EarthquakeCardItemProps {
  item: EarthquakeItem;
  index: number;
  isSelected: boolean;
  onSelect: (item: EarthquakeItem) => void;
  onOpenDetail: (item: EarthquakeItem) => void;
  onNavigateCard: (nextIndex: number) => void;
  userLocation?: Coordinates | null;
  nowMs?: number;
}

const EarthquakeCardItem = React.memo<EarthquakeCardItemProps>(({
  item,
  index,
  isSelected,
  onSelect,
  onOpenDetail,
  onNavigateCard,
  userLocation,
  nowMs
}) => {
  const magVal = item.magnitude?.value;
  const magType = item.magnitude?.type ?? '';
  const loc = parseItemLocation(item);
  const relTime = formatRelativeTime(item.occurredAt, nowMs);
  const magDisplay = formatMagnitudeValue(magVal);
  const depthDisplay = formatDepth(item.depthKm);
  const userDist = userLocation
    ? formatUserDistance(userLocation, item.latitude, item.longitude)
    : null;

  const handleCardKeyDown = (e: React.KeyboardEvent<HTMLButtonElement>) => {
    if (e.key === 'ArrowDown') {
      e.preventDefault();
      onNavigateCard(index + 1);
    } else if (e.key === 'ArrowUp') {
      e.preventDefault();
      onNavigateCard(index - 1);
    } else if (e.key === 'Enter') {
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
        aria-label={`${loc.displayTitle}, Büyüklük ${magDisplay}${magType && magVal !== null && magVal !== undefined ? ` ${magType}` : ''}, Derinlik ${depthDisplay}. Haritada seçmek için tıklayın, detay için Enter tuşuna basın.`}
        onClick={() => onSelect(item)}
        onKeyDown={handleCardKeyDown}
      >
        <div className="card-top">
          <div className={`mag-badge ${getMagClass(magVal)}`}>
            <span className="mag-value tabular-nums">{magVal !== null && magVal !== undefined ? magVal.toFixed(1) : '—'}</span>
            {magType ? <span className="mag-type">{magType}</span> : null}
          </div>

          <div className="card-title-block">
            <div className="card-title-header">
              <h3 className="card-place-title">
                {loc.displayTitle}
              </h3>
              {relTime && <span className="badge-rel-time">{relTime}</span>}
            </div>
            <div className="card-time">
              <span className="time-with-icon tabular-nums"><IconClock size={12} /> {formatTsiWithUtc(item.occurredAt)}</span>
              {loc.isLake ? (
                <span className="card-env-tag lake"><IconLake size={12} /> Göl İçi</span>
              ) : loc.isOffshore ? (
                <span className="card-env-tag sea"><IconSea size={12} /> Açık Deniz</span>
              ) : loc.isCrossBorder ? (
                <span className="card-env-tag border"><IconGlobe size={12} /> Sınır Ötesi</span>
              ) : null}
            </div>
          </div>
        </div>

        <div className="card-specs card-details">
          <span className={`source-tag ${item.source === 'KOERI' ? 'tag-koeri' : 'tag-afad'}`}>
            {formatSourceLabel(item.source)}
          </span>
          <span className="detail-dot">•</span>
          <span className="detail-item">
            Derinlik: <strong className="tabular-nums">{depthDisplay}</strong>
          </span>
          {userDist && (
            <>
              <span className="detail-dot">•</span>
              <span className="detail-distance-badge tabular-nums" title="Konumunuza yaklaşık kuş uçuşu mesafe (tarayıcıda hesaplandı)">
                {userDist.label}
              </span>
            </>
          )}
          {item.solutionQuality && (
            <>
              <span className="detail-dot">•</span>
              <span className="detail-quality-badge">{formatSolutionQuality(item.solutionQuality, true)}</span>
            </>
          )}
          {item.matchStatus === 'AUTO_MATCHED' && (
            <>
              <span className="detail-dot">•</span>
              <span className="detail-matched-badge" title="AFAD ve Kandilli bültenleriyle karşılıklı doğrulanmış sismik olay">
                ✓ AFAD &amp; Kandilli Doğrulandı
              </span>
            </>
          )}
          {item.revisionNumber > 1 && (
            <>
              <span className="detail-dot">•</span>
              <span className="detail-rev-badge tabular-nums">Güncellendi (Rev. {item.revisionNumber})</span>
            </>
          )}
        </div>
      </button>

      <div className="card-bottom">
        <button
          type="button"
          className="btn-card-detail"
          onClick={() => onOpenDetail(item)}
          aria-label={`${loc.displayTitle} deprem detaylarını aç, büyüklük ${magDisplay}${magType && magVal !== null && magVal !== undefined ? ` ${magType}` : ''}`}
        >
          Detayları Gör →
        </button>
      </div>
    </article>
  );
});

EarthquakeCardItem.displayName = 'EarthquakeCardItem';

export const EarthquakeList: React.FC<EarthquakeListProps> = ({
  items,
  selectedItem,
  onSelect,
  onOpenDetail,
  loading,
  timeRange = '24h',
  totalCount,
  hasMore,
  loadingMore,
  onLoadMore,
  error,
  onRetry,
  userLocation,
  nowMs
}) => {
  const [advisoryVisible, setAdvisoryVisible] = useState<boolean>(true);
  const scrollAreaRef = useRef<HTMLDivElement>(null);

  const handleNavigateCard = (nextIndex: number) => {
    if (nextIndex < 0 || nextIndex >= items.length) return;
    const targetBtn = scrollAreaRef.current?.querySelector<HTMLButtonElement>(
      `button[data-card-index="${nextIndex}"]`
    );
    targetBtn?.focus();
    onSelect(items[nextIndex]);
  };

  if (loading && items.length === 0) {
    return (
      <div className="list-wrapper">
        <div className="list-placeholder" aria-live="polite">
          <div className="loader-spinner" />
          <p>Son depremler yükleniyor...</p>
        </div>
      </div>
    );
  }

  if (error && items.length === 0) {
    return (
      <div className="list-wrapper">
        <div className="list-empty list-error-state" aria-live="assertive" role="alert">
          <span className="empty-icon"><IconAlertTriangle size={36} /></span>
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

  if (items.length === 0) {
    return (
      <div className="list-wrapper">
        <div className="list-empty" aria-live="polite">
          <span className="empty-icon"><IconSearch size={36} /></span>
          <h3>Kayıt Bulunamadı</h3>
          <p>Belirttiğiniz filtre kriterlerine uygun bir deprem kaydı bulunamadı. Filtreleri genişleterek tekrar deneyin.</p>
        </div>
      </div>
    );
  }

  const countDisplay = totalCount !== undefined && totalCount > items.length
    ? `${items.length} / ${totalCount}`
    : `${items.length}`;

  return (
    <div className="list-wrapper">
      <div className="list-header">
        <h2 className="list-title">Deprem Olayları (<span className="tabular-nums">{countDisplay}</span>)</h2>
        <span className="list-hint">Haritada görmek için tıklayın • ↑/↓ ile gezin</span>
      </div>

      <ActivitySummaryStrip items={items} timeRange={timeRange} nowMs={nowMs} />

      {advisoryVisible && (
        <div className="list-advisory-banner" role="status">
          <div className="advisory-content">
            <IconInfo size={16} className="advisory-icon" />
            <p className="advisory-text">
              <strong>Sarsıntı mı hissettiniz?</strong> AFAD ve Kandilli istasyonlarının ilk otomatik çözümleri genellikle 2–5 dakika içinde sisteme yansır. Sayfa otomatik güncellenmektedir.
            </p>
          </div>
          <button
            type="button"
            className="btn-dismiss-advisory"
            onClick={() => setAdvisoryVisible(false)}
            aria-label="Bilgilendirmeyi Kapat"
          >
            ✕
          </button>
        </div>
      )}

      <div className="earthquake-scroll-area" ref={scrollAreaRef} aria-label="Deprem Listesi">
        {items.map((item, idx) => (
          <EarthquakeCardItem
            key={item.id}
            item={item}
            index={idx}
            isSelected={selectedItem?.id === item.id}
            onSelect={onSelect}
            onOpenDetail={onOpenDetail}
            onNavigateCard={handleNavigateCard}
            userLocation={userLocation}
            nowMs={nowMs}
          />
        ))}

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
      </div>
    </div>
  );
};
