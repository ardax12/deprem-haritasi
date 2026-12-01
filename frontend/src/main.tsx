import { StrictMode } from 'react'
import { createRoot } from 'react-dom/client'
import './index.css'
import App from './App.tsx'
import { ErrorBoundary } from './components/ErrorBoundary.tsx'
import { registerServiceWorker } from './pwa'

registerServiceWorker()

createRoot(document.getElementById('root')!).render(
  <StrictMode>
    <ErrorBoundary
      fullPage
      fallbackTitle="Uygulama beklenmeyen bir hatayla karşılaştı"
      fallbackMessage="Görünüm oluşturulurken teknik bir sorun oluştu. Sayfayı yeniden yükleyerek devam edebilirsiniz."
      retryLabel="Sayfayı Yenile"
      onReset={() => window.location.reload()}
    >
      <App />
    </ErrorBoundary>
  </StrictMode>,
)
