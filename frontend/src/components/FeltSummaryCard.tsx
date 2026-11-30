import React, { useState, useEffect, lazy, Suspense } from 'react';
import type { EarthquakeItem, FeltReportSummary } from '../types/earthquake';
import { fetchFeltSummary } from '../services/api';

const FeltSurveyWizard = lazy(() =>
  import('./FeltSurveyWizard').then((m) => ({ default: m.FeltSurveyWizard }))
);

interface FeltSummaryCardProps {
  item: EarthquakeItem;
  onWizardOpenChange?: (open: boolean) => void;
}

function getIntensityBadgeClass(intensity: number): string {
  if (intensity < 2.5) return 'felt-badge-low';
  if (intensity < 4.5) return 'felt-badge-moderate';
  if (intensity < 6.0) return 'felt-badge-strong';
  return 'felt-badge-violent';
}

export const FeltSummaryCard: React.FC<FeltSummaryCardProps> = ({ item, onWizardOpenChange }) => {
  const [summary, setSummary] = useState<FeltReportSummary | null>(null);
  const [loading, setLoading] = useState<boolean>(true);
  const [wizardOpen, setWizardOpen] = useState<boolean>(false);
  const [showProvinces, setShowProvinces] = useState<boolean>(false);

  const setWizardState = (open: boolean) => {
    setWizardOpen(open);
    onWizardOpenChange?.(open);
  };

  useEffect(() => {
    let active = true;
    const controller = new AbortController();

    fetchFeltSummary(item.id, controller.signal)
      .then((data) => {
        if (active) setSummary(data);
      })
      .catch((err) => {
        if (err.name !== 'AbortError') {
          console.warn('Hissedilme özeti alınamadı:', err);
        }
      })
      .finally(() => {
        if (active) setLoading(false);
      });

    return () => {
      active = false;
      controller.abort();
    };
  }, [item.id]);

  const handleWizardSuccess = (newSummary: FeltReportSummary) => {
    setSummary(newSummary);
    setWizardState(false);
  };

  const provinceListId = `felt-provinces-${item.id.replace(/[^a-zA-Z0-9_-]/g, '')}`;

  return (
    <div className="felt-summary-card">
      <div className="felt-card-header">
        <div className="felt-card-title-group">
          <svg
            className="felt-card-icon"
            width="18"
            height="18"
            viewBox="0 0 24 24"
            fill="none"
            stroke="currentColor"
            strokeWidth="2"
            strokeLinecap="round"
            strokeLinejoin="round"
            aria-hidden="true"
          >
            <path d="M2 12h3l2.5-7 4 14 3-9 2.5 5H22" />
          </svg>
          <span className="felt-card-title">Topluluk Hissedilme Düzeyi (EMS-98)</span>
        </div>

        {summary?.alreadyReportedByClient ? (
          <span className="felt-reported-badge">✓ Bildiriminiz Alındı</span>
        ) : summary && summary.totalReports > 0 ? (
          <button
            type="button"
            className="felt-btn-report-cta"
            onClick={() => setWizardState(true)}
          >
            <svg className="btn-cta-svg" width="13" height="13" viewBox="0 0 24 24" fill="none" stroke="currentColor" strokeWidth="2.5" strokeLinecap="round" strokeLinejoin="round" aria-hidden="true">
              <path d="M22 12h-4l-3 9L9 3l-3 9H2" />
            </svg>
            <span>Hissettiniz mi?</span>
          </button>
        ) : null}
      </div>

      {loading ? (
        <div className="felt-loading" aria-live="polite">Hissedilme verileri yükleniyor...</div>
      ) : summary && summary.totalReports > 0 ? (
        <div className="felt-stats-body">
          <div className="felt-metric-row">
            <div className={`felt-intensity-badge ${getIntensityBadgeClass(summary.averageIntensity)}`}>
              {summary.averageIntensity.toFixed(1)}
            </div>
            <div className="felt-metric-info">
              <strong className="felt-category-text">{summary.intensityCategory}</strong>
              <span className="felt-sub-text">
                Toplam <strong className="tabular-nums">{summary.totalReports}</strong> vatandaş bildirimi · <em>{summary.dominantReaction}</em>
              </span>
            </div>
          </div>

          {summary.reportsByProvince && summary.reportsByProvince.length > 0 && (
            <div className="felt-provinces-section">
              <button
                type="button"
                className="felt-btn-toggle-provinces"
                aria-expanded={showProvinces}
                aria-controls={provinceListId}
                onClick={() => setShowProvinces(!showProvinces)}
              >
                {showProvinces ? '▲ İllere göre dağılımı gizle' : `▼ İllere göre dağılımı gör (${summary.reportsByProvince.length} il)`}
              </button>

              {showProvinces && (
                <div id={provinceListId} className="felt-province-grid">
                  {summary.reportsByProvince.map((p) => (
                    <div key={p.province} className="felt-province-item">
                      <span className="felt-prov-name">{p.province}</span>
                      <span className="felt-prov-count tabular-nums">{p.count} bildirim</span>
                      <span className="felt-prov-score tabular-nums">Ort. {p.avgIntensity.toFixed(1)}</span>
                    </div>
                  ))}
                </div>
              )}
            </div>
          )}
        </div>
      ) : (
        <div className="felt-empty-state">
          <p className="felt-empty-desc">
            Bu deprem için henüz vatandaş bildirimi girilmedi. Sarsıntıyı hissettiyseniz gözlemlerinizi paylaşın.
          </p>
          {!summary?.alreadyReportedByClient && (
            <button
              type="button"
              className="btn-modal-primary felt-btn-submit-first"
              onClick={() => setWizardState(true)}
            >
              İlk Bildirimi Siz Yapın →
            </button>
          )}
        </div>
      )}

      {wizardOpen && (
        <Suspense fallback={null}>
          <FeltSurveyWizard
            item={item}
            onClose={() => setWizardState(false)}
            onSuccess={handleWizardSuccess}
          />
        </Suspense>
      )}
    </div>
  );
};
