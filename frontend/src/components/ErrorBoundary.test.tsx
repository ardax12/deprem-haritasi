import { describe, expect, it, vi } from 'vitest';
import { render, screen } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { ErrorBoundary } from './ErrorBoundary';

function ExplodingChild({ shouldThrow }: { shouldThrow: boolean }) {
  if (shouldThrow) {
    throw new Error('Simulated WebGL crash');
  }
  return <div>Harita hazır</div>;
}

describe('ErrorBoundary', () => {
  it('catches child render errors, shows Turkish alert fallback, and recovers on retry', async () => {
    const consoleSpy = vi.spyOn(console, 'error').mockImplementation(() => {});
    const onReset = vi.fn();
    let shouldThrow = true;

    function DynamicChild() {
      return <ExplodingChild shouldThrow={shouldThrow} />;
    }

    try {
      const user = userEvent.setup();
      render(
        <ErrorBoundary
          fallbackTitle="Harita yüklenemedi"
          fallbackMessage="Harita bileşeni başlatılamadı."
          retryLabel="Haritayı Yeniden Dene"
          onReset={onReset}
        >
          <DynamicChild />
        </ErrorBoundary>
      );

      const alert = screen.getByRole('alert');
      expect(alert).toHaveTextContent('Harita yüklenemedi');
      expect(alert).toHaveTextContent('Harita bileşeni başlatılamadı.');

      shouldThrow = false;
      await user.click(screen.getByRole('button', { name: 'Haritayı Yeniden Dene' }));

      expect(onReset).toHaveBeenCalledTimes(1);
      expect(screen.getByText('Harita hazır')).toBeInTheDocument();
      expect(screen.queryByRole('alert')).not.toBeInTheDocument();
    } finally {
      consoleSpy.mockRestore();
    }
  });
});
