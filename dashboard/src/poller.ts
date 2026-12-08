export type Source = 'analytics' | 'catalog' | 'booking'

export interface LoadContext {
  /** Selected building, or '' for all buildings. */
  buildingId: string
  signal: AbortSignal
  timeoutMs: number
}

/** One dashboard element: fetches its own endpoint and renders into its own section. */
export interface Widget {
  source: Source
  load(context: LoadContext): Promise<void>
}

export interface PollerOptions {
  widgets: Widget[]
  intervalMs: number
  getBuildingId: () => string
  /** Called after every round with the sources that failed (empty when all answered). */
  onRound: (failed: Source[]) => void
}

export interface Poller {
  /** Drops the running round and starts a new one now, e.g. after a filter change. */
  pollNow: () => void
}

export function startPoller(options: PollerOptions): Poller {
  let round = 0
  let timer: number | undefined
  let controller: AbortController | undefined
  // A request gives up well before the next round is due.
  const timeoutMs = Math.round(options.intervalMs * 0.8)

  async function poll(): Promise<void> {
    const current = ++round
    window.clearTimeout(timer)
    controller?.abort()
    controller = new AbortController()
    const context: LoadContext = { buildingId: options.getBuildingId(), signal: controller.signal, timeoutMs }
    const results = await Promise.allSettled(options.widgets.map((widget) => widget.load(context)))
    if (current !== round) {
      // A newer round started meanwhile (filter change): its result counts, not this one.
      return
    }
    const failed = new Set<Source>()
    results.forEach((result, index) => {
      if (result.status === 'rejected') {
        failed.add(options.widgets[index].source)
      }
    })
    options.onRound([...failed])
    // The next round is scheduled only now, so slow answers never make rounds overlap.
    timer = window.setTimeout(() => void poll(), options.intervalMs)
  }

  void poll()
  return { pollNow: () => void poll() }
}
