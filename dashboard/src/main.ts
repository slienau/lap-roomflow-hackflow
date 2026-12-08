import './style.css'

// Relative URL: Nginx (container) or the Vite dev proxy forwards /api to the gateway.
const PROBE_URL = '/api/docs/catalog'

interface OpenApiDoc {
  info?: { title?: string; version?: string }
}

const statusEl = document.querySelector<HTMLDivElement>('#status')!

async function probe(): Promise<void> {
  try {
    const response = await fetch(PROBE_URL)
    if (!response.ok) {
      showError(`${PROBE_URL} answered HTTP ${response.status}`)
      return
    }
    const doc = (await response.json()) as OpenApiDoc
    statusEl.className = 'ok'
    statusEl.textContent =
      `${PROBE_URL} answered HTTP ${response.status}: ` +
      `"${doc.info?.title ?? 'unknown'}" ${doc.info?.version ?? ''}`.trim()
  } catch (error) {
    showError(`${PROBE_URL} failed: ${String(error)}`)
  }
}

function showError(message: string): void {
  statusEl.className = 'error'
  statusEl.textContent = message
}

void probe()
