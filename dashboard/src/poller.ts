export type Source = 'analytics' | 'catalog' | 'booking'

/** The kinds of change analytics' stream announces (docs/services/live-updates.md#stream-contract). */
export type ChangeSignal = 'rooms-changed' | 'bookings-changed' | 'occupancy-changed'

export interface LoadContext {
  /** Selected building, or '' for all buildings. */
  buildingId: string
  signal: AbortSignal
  timeoutMs: number
}

/** One dashboard element: fetches its own endpoint and renders into its own section. */
export interface Widget {
  source: Source
  /**
   * Change signals that reload this widget on their own (docs/services/live-updates.md, "Which signal
   * reloads what"). `rooms-changed` starts a full round, so no widget names it. Without signals the
   * widget reloads only with full rounds.
   */
  signals?: ChangeSignal[]
  load(context: LoadContext): Promise<void>
}

export interface PollerOptions {
  widgets: Widget[]
  intervalMs: number
  getBuildingId: () => string
  /** Called right before every full round, e.g. to reopen a closed stream. */
  beforeFullRound?: () => void
  /**
   * Called after every round with the sources whose widgets took part and the sources that failed.
   * A full round has every source taking part; a signal round only those of the widgets it reloaded.
   */
  onRound: (tookPart: Source[], failed: Source[]) => void
}

export interface Poller {
  /** Drops the running round and starts a full one now, e.g. after a filter change. */
  pollNow: () => void
  /** Runs a full round as soon as the running round has ended, without dropping it. */
  requestFullRound: () => void
  /** Reloads the widgets that declare this signal, once the running round has ended. */
  reload: (signal: ChangeSignal) => void
  /** Changes the time between full rounds; a full round already waiting is rescheduled. */
  setIntervalMs: (intervalMs: number) => void
}

/**
 * Runs one round at a time. A full round reloads every widget and schedules the next full round; a
 * signal round reloads only the widgets of the signals collected meanwhile and leaves that timer
 * alone. Requests that arrive while a round runs wait for it to end, and only a filter change drops
 * the running round.
 */
export function startPoller(options: PollerOptions): Poller {
  let round = 0
  let running = false
  let timer: number | undefined
  let controller: AbortController | undefined
  let intervalMs = options.intervalMs
  let fullRoundPending = false
  const pendingSignals = new Set<ChangeSignal>()
  // A request gives up well before the next round is due, measured against the shortest interval.
  const timeoutMs = Math.round(options.intervalMs * 0.8)

  function scheduleFullRound(): void {
    window.clearTimeout(timer)
    timer = window.setTimeout(() => {
      timer = undefined
      requestFullRound()
    }, intervalMs)
  }

  async function runRound(widgets: Widget[], full: boolean): Promise<void> {
    const current = ++round
    running = true
    if (full) {
      window.clearTimeout(timer)
      timer = undefined
      options.beforeFullRound?.()
    }
    controller?.abort()
    controller = new AbortController()
    const context: LoadContext = { buildingId: options.getBuildingId(), signal: controller.signal, timeoutMs }
    const results = await Promise.allSettled(widgets.map((widget) => widget.load(context)))
    if (current !== round) {
      // A newer round started meanwhile (filter change): its result counts, not this one.
      return
    }
    running = false
    const failed = new Set<Source>()
    results.forEach((result, index) => {
      if (result.status === 'rejected') {
        failed.add(widgets[index].source)
      }
    })
    options.onRound([...new Set(widgets.map((widget) => widget.source))], [...failed])
    if (full) {
      // The next full round is scheduled only now, so slow answers never make rounds overlap.
      scheduleFullRound()
    }
    runNext()
  }

  function runNext(): void {
    if (running) {
      return
    }
    if (fullRoundPending) {
      fullRoundPending = false
      // A full round reloads every widget, so the collected signals are covered by it.
      pendingSignals.clear()
      void runRound(options.widgets, true)
      return
    }
    if (pendingSignals.size === 0) {
      return
    }
    const signals = [...pendingSignals]
    pendingSignals.clear()
    const widgets = options.widgets.filter((widget) => widget.signals?.some((signal) => signals.includes(signal)))
    if (widgets.length > 0) {
      void runRound(widgets, false)
    }
  }

  function requestFullRound(): void {
    fullRoundPending = true
    runNext()
  }

  void runRound(options.widgets, true)
  return {
    pollNow: () => {
      fullRoundPending = false
      pendingSignals.clear()
      void runRound(options.widgets, true)
    },
    requestFullRound,
    reload: (signal) => {
      if (signal === 'rooms-changed') {
        requestFullRound()
        return
      }
      pendingSignals.add(signal)
      runNext()
    },
    setIntervalMs: (next) => {
      if (next === intervalMs) {
        return
      }
      intervalMs = next
      // Without a waiting timer a full round is running or about to; it schedules with the new interval.
      if (timer !== undefined) {
        scheduleFullRound()
      }
    },
  }
}
