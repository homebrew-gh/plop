import { StrictMode } from 'react'
import { createRoot } from 'react-dom/client'

// Self-hosted Homelab Zine fonts (offline-safe for Start9 / Tor).
// Note: Space Mono ships weights 400 and 700 only.
import '@fontsource/rubik/600.css'
import '@fontsource/rubik/700.css'
import '@fontsource/dm-sans/400.css'
import '@fontsource/dm-sans/500.css'
import '@fontsource/dm-sans/600.css'
import '@fontsource/space-mono/400.css'
import '@fontsource/space-mono/700.css'

import './styles/tokens.css'
import './styles/app.css'
import { App } from './App'

createRoot(document.getElementById('root')!).render(
  <StrictMode>
    <App />
  </StrictMode>,
)
