import { describe, it, expect, vi } from 'vitest';
import { render, screen, fireEvent } from '@testing-library/react';
import { InfoModal } from './InfoModal';

describe('InfoModal', () => {
  it('renders nothing when closed', () => {
    const { container } = render(<InfoModal isOpen={false} onClose={vi.fn()} />);
    expect(container.firstChild).toBeNull();
  });

  it('switches tabs via click and keyboard arrows and preserves official attributions', () => {
    const onClose = vi.fn();
    render(<InfoModal isOpen={true} onClose={onClose} />);

    expect(screen.getByRole('dialog')).toBeInTheDocument();
    expect(screen.getByRole('tab', { name: 'Veri & Sistem' })).toHaveAttribute('aria-selected', 'true');
    expect(screen.getByRole('link', { name: /AFAD Deprem Dairesi/i })).toHaveAttribute('href', 'https://deprem.afad.gov.tr');
    expect(screen.getByRole('link', { name: /Kandilli KOERI-BDTİM/i })).toHaveAttribute('href', 'http://www.koeri.boun.edu.tr/scripts/lst0.asp');

    // Switch via ArrowRight key from first tab to Büyüklük Ölçekleri
    const sourceTab = screen.getByRole('tab', { name: 'Veri & Sistem' });
    fireEvent.keyDown(sourceTab, { key: 'ArrowRight' });
    expect(screen.getByRole('tab', { name: 'Büyüklük Ölçekleri' })).toHaveAttribute('aria-selected', 'true');
    expect(screen.getByText(/Moment Büyüklüğü/i)).toBeInTheDocument();

    // Click Güvenlik Kuralları tab
    fireEvent.click(screen.getByRole('tab', { name: 'Güvenlik Kuralları' }));
    expect(screen.getByRole('tab', { name: 'Güvenlik Kuralları' })).toHaveAttribute('aria-selected', 'true');
    expect(screen.getByText(/Çök - Kapan - Tutun/i)).toBeInTheDocument();

    // Escape closes modal
    fireEvent.keyDown(window, { key: 'Escape' });
    expect(onClose).toHaveBeenCalledTimes(1);
  });

  it('traps Tab focus back inside modal when focus is outside', () => {
    render(<InfoModal isOpen={true} onClose={vi.fn()} />);
    const dialog = screen.getByRole('dialog');

    // Focus document body (outside modal), then press Tab
    document.body.focus();
    fireEvent.keyDown(window, { key: 'Tab' });

    expect(dialog.contains(document.activeElement)).toBe(true);
  });
});
