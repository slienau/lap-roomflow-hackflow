import type { Source } from './poller.ts'

const SOURCE_NAMES: Record<Source, string> = {
  analytics: 'Analytics',
  catalog: 'Catalog',
  booking: 'Booking',
}

/** Non-blocking error banner: names what is unavailable, and disappears once every source answers again. */
export function renderBanner(element: HTMLElement, failed: Source[], retrySeconds: number, lastSuccess: string | null): void {
  element.hidden = failed.length === 0
  if (failed.length === 0) {
    return
  }
  const names = failed.map((source) => SOURCE_NAMES[source]).join(' and ')
  const since = lastSuccess === null ? 'No data loaded yet.' : `Showing data from ${lastSuccess}.`
  element.textContent = `${names} unavailable. Retrying every ${retrySeconds} s. ${since}`
}
