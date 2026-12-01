import { Component, type ErrorInfo, type ReactNode } from 'react';
import { IconAlertTriangle } from './Icons';

export interface ErrorBoundaryProps {
  children: ReactNode;
  fallbackTitle?: string;
  fallbackMessage?: string;
  retryLabel?: string;
  fullPage?: boolean;
  onReset?: () => void;
}

interface ErrorBoundaryState {
  hasError: boolean;
}

export class ErrorBoundary extends Component<ErrorBoundaryProps, ErrorBoundaryState> {
  state: ErrorBoundaryState = { hasError: false };

  static getDerivedStateFromError(): ErrorBoundaryState {
    return { hasError: true };
  }

  componentDidCatch(error: Error, info: ErrorInfo) {
    console.error('[ErrorBoundary] Bileşen hatası yakalandı:', error, info.componentStack);
  }

  private handleRetry = () => {
    this.setState({ hasError: false });
    this.props.onReset?.();
  };

  render() {
    if (!this.state.hasError) {
      return this.props.children;
    }

    const {
      fallbackTitle = 'Bileşen yüklenemedi',
      fallbackMessage = 'Beklenmeyen bir görünüm hatası oluştu. Diğer bölümleri kullanmaya devam edebilir veya yeniden deneyebilirsiniz.',
      retryLabel = 'Tekrar Dene',
      fullPage = false
    } = this.props;

    return (
      <div
        className={`error-boundary-fallback ${fullPage ? 'error-boundary-fullpage' : ''}`}
        role="alert"
      >
        <div className="error-boundary-card">
          <span className="error-boundary-icon" aria-hidden="true">
            <IconAlertTriangle size={28} />
          </span>
          <h2 className="error-boundary-title">{fallbackTitle}</h2>
          <p className="error-boundary-message">{fallbackMessage}</p>
          <button
            type="button"
            className="btn-error-retry"
            onClick={this.handleRetry}
          >
            {retryLabel}
          </button>
        </div>
      </div>
    );
  }
}
