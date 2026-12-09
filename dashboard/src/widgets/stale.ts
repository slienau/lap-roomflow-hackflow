import type { LoadContext } from '../poller.ts'

/**
 * Runs a widget's load and dims its card while the data is out of date: the last values stay on
 * screen, and the poller reports the failure. A round dropped on purpose (filter change) is not a
 * failure and does not dim the card.
 */
export async function withStaleMark(card: HTMLElement, context: LoadContext, load: () => Promise<void>): Promise<void> {
  try {
    await load()
    card.classList.remove('is-stale')
  } catch (error) {
    if (!context.signal.aborted) {
      card.classList.add('is-stale')
    }
    throw error
  }
}
