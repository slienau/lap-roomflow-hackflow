import type { ChangeSignal } from './poller.ts'

// Through Nginx's unbuffered location (nginx/default.conf.template) and the gateway to analytics.
const STREAM_URL = '/api/analytics/stream'

const SIGNALS: ChangeSignal[] = ['rooms-changed', 'bookings-changed', 'occupancy-changed']

export interface LiveStreamOptions {
  /** The stream connected: the caller catches up on what it missed with one full round. */
  onConnected: () => void
  /** A connected stream was lost (analytics stopped, network). */
  onLost: () => void
  onSignal: (signal: ChangeSignal) => void
}

export interface LiveStream {
  /** Opens the stream unless it is open or connecting. Called before every full round. */
  ensureOpen: () => void
  isConnected: () => boolean
}

/**
 * The dashboard's one EventSource on analytics' change-signal stream (docs/services/live-updates.md).
 * The browser gives up reconnecting after an HTTP error such as the gateway's 503 while analytics is
 * down, so this client never relies on the browser's retry: on any error it closes the stream, and
 * the next full round opens a new one.
 */
export function createLiveStream(options: LiveStreamOptions): LiveStream {
  let source: EventSource | undefined
  let connected = false

  function ensureOpen(): void {
    if (source !== undefined) {
      return
    }
    const current = new EventSource(STREAM_URL)
    source = current
    current.addEventListener('open', () => {
      if (source !== current || connected) {
        return
      }
      connected = true
      options.onConnected()
    })
    current.addEventListener('error', () => {
      if (source !== current) {
        return
      }
      current.close()
      source = undefined
      if (connected) {
        connected = false
        options.onLost()
      }
    })
    for (const signal of SIGNALS) {
      current.addEventListener(signal, () => {
        if (source === current) {
          options.onSignal(signal)
        }
      })
    }
  }

  return { ensureOpen, isConnected: () => connected }
}
