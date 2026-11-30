import React, { useState, useEffect } from 'react';
import type { FilterParams } from '../types/earthquake';
import { TURKISH_PROVINCES, findProvinceByName } from '../data/provinces';
import {
  IconChevronDown,
  IconCrosshair,
  IconSearch,
  IconSliders,
  IconX
} from './Icons';

export type LocationStatus = 'idle' | 'loading' | 'active' | 'denied' | 'unsupported';

interface FilterBarProps {
  filters: FilterParams;
  onChange: (updated: Partial<FilterParams>) => void;
  onReset: () => void;
  itemsCount?: number;
  totalCount?: number;
  placeInputRef?: React.RefObject<HTMLInputElement | null>;
  locationStatus?: LocationStatus;
  onToggleLocation?: () => void;
}

export const FilterBar: React.FC<FilterBarProps> = ({
  filters,
  onChange,
  onReset,
  placeInputRef,
  locationStatus = 'idle',
  onToggleLocation
}) => {
  const [prevPlace, setPrevPlace] = useState(filters.place);
  const [localPlace, setLocalPlace] = useState(filters.place);
  const [mobileDrawerOpen, setMobileDrawerOpen] = useState<boolean>(false);

  // Sync local place input when parent filters change (e.g. on reset)
  if (filters.place !== prevPlace) {
    setPrevPlace(filters.place);
    setLocalPlace(filters.place);
  }

  // Debounce search input by 350ms to prevent request flooding and race conditions
  useEffect(() => {
    const timer = setTimeout(() => {
      if (localPlace !== filters.place) {
        onChange({ place: localPlace });
      }
    }, 350);
    return () => clearTimeout(timer);
  }, [localPlace, filters.place, onChange]);

  const handlePlaceKeyDown = (e: React.KeyboardEvent<HTMLInputElement>) => {
    if (e.key === 'Enter') {
      e.preventDefault();
      const matched = findProvinceByName(localPlace);
      const targetPlace = matched ? matched.name : localPlace;
      if (matched && matched.name !== localPlace) {
        setLocalPlace(matched.name);
      }
      if (targetPlace !== filters.place) {
        onChange({ place: targetPlace });
      }
    }
  };

  const handleClearPlace = () => {
    setLocalPlace('');
    onChange({ place: '' });
  };

  const activeFilterCount =
    (filters.timeRange !== '24h' ? 1 : 0) +
    (filters.minMagnitude !== null ? 1 : 0) +
    (filters.source && filters.source !== 'ALL' ? 1 : 0) +
    (filters.place.trim() !== '' ? 1 : 0) +
    (filters.sortBy !== 'occurredAt:desc' ? 1 : 0);

  const isChipActive = (type: 'all' | 'felt' | 'major' | '3d') => {
    if (type === 'all') {
      return filters.minMagnitude === null && filters.timeRange === '24h' && !filters.place && (!filters.source || filters.source === 'ALL');
    }
    if (type === 'felt') {
      return filters.minMagnitude === 3.5 && filters.timeRange === '24h';
    }
    if (type === 'major') {
      return filters.minMagnitude === 4.5 && filters.timeRange === '7d';
    }
    if (type === '3d') {
      return filters.timeRange === '3d' && filters.minMagnitude === null;
    }
    return false;
  };

  const handleChipClick = (type: 'all' | 'felt' | 'major' | '3d') => {
    if (type === 'all') {
      onReset();
    } else if (type === 'felt') {
      onChange({ minMagnitude: 3.5, timeRange: '24h' });
    } else if (type === 'major') {
      onChange({ minMagnitude: 4.5, timeRange: '7d' });
    } else if (type === '3d') {
      onChange({ timeRange: '3d', minMagnitude: null });
    }
  };

  const locationBtnLabel =
    locationStatus === 'loading'
      ? 'Konum alınıyor...'
      : locationStatus === 'active'
        ? 'Konumuma Mesafe ✓'
        : 'Konumuma Mesafe';

  return (
    <div className="filter-wrapper" role="search" aria-label="Deprem Filtreleri">
      <div className="filter-command-bar">
        <div className="filter-chips-bar">
          <div className="filter-chips-container" role="group" aria-label="Hızlı Filtre Çipleri">
            <button
              type="button"
              className={`chip-btn ${isChipActive('all') ? 'active' : ''}`}
              aria-pressed={isChipActive('all')}
              onClick={() => handleChipClick('all')}
            >
              Tümü (24s)
            </button>
            <button
              type="button"
              className={`chip-btn ${isChipActive('felt') ? 'active' : ''}`}
              aria-pressed={isChipActive('felt')}
              onClick={() => handleChipClick('felt')}
            >
              Hissedilenler (M ≥ 3.5)
            </button>
            <button
              type="button"
              className={`chip-btn ${isChipActive('major') ? 'active' : ''}`}
              aria-pressed={isChipActive('major')}
              onClick={() => handleChipClick('major')}
            >
              Belirgin (M ≥ 4.5)
            </button>
            <button
              type="button"
              className={`chip-btn ${isChipActive('3d') ? 'active' : ''}`}
              aria-pressed={isChipActive('3d')}
              onClick={() => handleChipClick('3d')}
            >
              Son 3 Gün
            </button>

            {onToggleLocation && (
              <button
                type="button"
                className={`chip-btn chip-btn-location ${locationStatus === 'active' ? 'active' : ''}`}
                aria-pressed={locationStatus === 'active'}
                disabled={locationStatus === 'loading'}
                onClick={onToggleLocation}
                title="Konumunuz yalnızca tarayıcı içinde mesafe hesaplamak için kullanılır; sunucuya gönderilmez."
              >
                <IconCrosshair size={12} />
                <span>{locationBtnLabel}</span>
              </button>
            )}
          </div>

          <button
            type="button"
            className={`btn-mobile-filter-toggle ${mobileDrawerOpen || activeFilterCount > 0 ? 'has-active' : ''}`}
            aria-expanded={mobileDrawerOpen}
            aria-controls="filter-controls-panel"
            onClick={() => setMobileDrawerOpen((prev) => !prev)}
          >
            <IconSliders size={13} />
            <span>{activeFilterCount > 0 ? `Filtrele (${activeFilterCount})` : 'Filtrele'}</span>
            <IconChevronDown
              size={12}
              className={`badge-caret-icon ${mobileDrawerOpen ? 'rotated' : ''}`}
            />
          </button>
        </div>

        <div
          id="filter-controls-panel"
          className={`filter-bar ${mobileDrawerOpen ? 'filter-bar-mobile-open' : ''}`}
        >
          <div className="filter-group filter-group-grow">
            <label htmlFor="place-search-input" className="filter-label">Yer / Bölge Arama</label>
            <div className="search-input-wrapper">
              <IconSearch size={13} className="search-input-icon" />
              <input
                ref={placeInputRef}
                id="place-search-input"
                type="text"
                className="filter-input filter-input-search"
                placeholder="İl, ilçe veya bölge ara..."
                list="provinces-datalist"
                autoComplete="off"
                value={localPlace}
                onChange={(e) => setLocalPlace(e.target.value)}
                onKeyDown={handlePlaceKeyDown}
              />
              <datalist id="provinces-datalist">
                {TURKISH_PROVINCES.map((prov) => (
                  <option key={prov.plate} value={prov.name} label={`${prov.name} (${prov.region})`} />
                ))}
              </datalist>
              {localPlace ? (
                <button
                  type="button"
                  className="btn-clear-input"
                  onClick={handleClearPlace}
                  title="Aramayı Temizle"
                  aria-label="Aramayı Temizle"
                >
                  <IconX size={13} />
                </button>
              ) : (
                <kbd className="search-kbd" aria-hidden="true">/</kbd>
              )}
            </div>
          </div>

          <div className="filter-group">
            <label htmlFor="time-range-select" className="filter-label">Zaman Aralığı</label>
            <select
              id="time-range-select"
              className="filter-select"
              value={filters.timeRange}
              onChange={(e) => onChange({ timeRange: e.target.value as FilterParams['timeRange'] })}
            >
              <option value="24h">Son 24 Saat</option>
              <option value="3d">Son 3 Gün</option>
              <option value="7d">Son 7 Gün</option>
              <option value="30d">Son 30 Gün</option>
            </select>
          </div>

          <div className="filter-group">
            <label htmlFor="min-magnitude-select" className="filter-label">Min Büyüklük</label>
            <select
              id="min-magnitude-select"
              className="filter-select"
              value={filters.minMagnitude !== null && filters.minMagnitude !== undefined ? filters.minMagnitude.toFixed(1) : ''}
              onChange={(e) => {
                const val = e.target.value !== '' ? parseFloat(e.target.value) : null;
                onChange({ minMagnitude: val });
              }}
            >
              <option value="">Tüm Büyüklükler</option>
              <option value="2.0">M ≥ 2.0</option>
              <option value="3.0">M ≥ 3.0</option>
              <option value="3.5">M ≥ 3.5</option>
              <option value="4.0">M ≥ 4.0</option>
              <option value="4.5">M ≥ 4.5</option>
              <option value="5.0">M ≥ 5.0</option>
            </select>
          </div>

          <div className="filter-group">
            <label htmlFor="source-select" className="filter-label">Veri Kaynağı</label>
            <select
              id="source-select"
              className="filter-select"
              value={filters.source || 'ALL'}
              onChange={(e) => onChange({ source: e.target.value as FilterParams['source'] })}
            >
              <option value="ALL">AFAD &amp; Kandilli</option>
              <option value="AFAD">Yalnızca AFAD</option>
              <option value="KOERI">Yalnızca Kandilli</option>
            </select>
          </div>

          <div className="filter-group">
            <label htmlFor="sort-select" className="filter-label">Sıralama</label>
            <select
              id="sort-select"
              className="filter-select"
              value={filters.sortBy}
              onChange={(e) => onChange({ sortBy: e.target.value as FilterParams['sortBy'] })}
            >
              <option value="occurredAt:desc">En Yeni</option>
              <option value="magnitude:desc">En Büyük</option>
            </select>
          </div>

          {onToggleLocation && mobileDrawerOpen && (
            <div className="filter-group filter-group-mobile-location">
              <button
                type="button"
                className={`chip-btn chip-btn-location filter-mobile-location-btn ${locationStatus === 'active' ? 'active' : ''}`}
                aria-pressed={locationStatus === 'active'}
                disabled={locationStatus === 'loading'}
                onClick={onToggleLocation}
              >
                <IconCrosshair size={13} />
                <span>{locationBtnLabel}</span>
              </button>
            </div>
          )}

          {activeFilterCount > 0 && (
            <div className="filter-meta">
              <button
                type="button"
                className="btn-reset"
                onClick={onReset}
                title="Filtreleri Temizle"
                aria-label="Filtreleri Temizle"
              >
                <IconX size={12} />
                <span>Temizle</span>
              </button>
            </div>
          )}
        </div>
      </div>

      {(locationStatus === 'denied' || locationStatus === 'unsupported') && (
        <div className="location-status-note" role="status">
          {locationStatus === 'denied'
            ? 'Konum izni verilmedi. Mesafe hesaplaması devre dışı bırakıldı (konum verisi hiçbir sunucuya gönderilmez).'
            : 'Tarayıcınız konum servislerini desteklemiyor.'}
        </div>
      )}
    </div>
  );
};
