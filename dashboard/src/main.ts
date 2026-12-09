import './style.css'
import { renderBanner } from './banner.ts'
import { applyChartDefaults, readPalette } from './charts.ts'
import { loadConfig } from './config.ts'
import { createBuildingFilter } from './filter.ts'
import { formatTime, greeting } from './format.ts'
import { createLiveStream } from './live.ts'
import { type Source, type Widget, startPoller } from './poller.ts'
import { setUpSidebar } from './sidebar.ts'
import { bookedVsUsed } from './widgets/booked-vs-used.ts'
import { bookingsOverTime } from './widgets/bookings-over-time.ts'
import { kpiTiles } from './widgets/kpis.ts'
import { liveOccupancy } from './widgets/occupancy.ts'
import { recentBookings, roomsCatalog } from './widgets/recent-bookings.ts'
import { topRooms } from './widgets/top-rooms.ts'

function element<T extends HTMLElement>(id: string): T {
  const found = document.getElementById(id)
  if (found === null) {
    throw new Error(`index.html has no element #${id}`)
  }
  return found as T
}

async function start(): Promise<void> {
  setUpSidebar()
  const banner = element('banner')
  let config
  try {
    config = await loadConfig()
  } catch (error) {
    banner.hidden = false
    banner.textContent = `The dashboard could not load its configuration. ${String(error)}`
    return
  }
  const { campusTimezone, refreshMs, staleAfterMs, liveUpdatesEnabled, liveRefreshMs } = config
  const refreshSeconds = refreshMs / 1000
  const refreshNote = element('refresh-note')
  element('greeting').textContent = greeting(new Date(), campusTimezone)
  refreshNote.textContent = `Refreshes every ${refreshSeconds} s`
  element('timezone-note').textContent = `Times in ${campusTimezone}`

  const lastUpdated = element('last-updated')
  const roomsContext = element('kpi-rooms-sub')
  let lastSuccess: string | null = null
  const filter = createBuildingFilter(
    () => poller.pollNow(),
    () => redrawOccupancy(),
    () => bookings.rerender(),
  )
  const occupancy = liveOccupancy({
    getRoomStatus: filter.getRoomStatus,
    staleAfterMs,
    timeZone: campusTimezone,
    // What the page loads anyway for the filter and for Recent Bookings.
    getBuilding: filter.getBuilding,
    getRoom: (roomId) => catalog.getRoom(roomId),
    getBookings: () => bookings.getBookings(),
  })
  const catalog = roomsCatalog(() => {
    bookings.rerender()
    occupancy.rerender()
  })
  const bookings = recentBookings({
    timeZone: campusTimezone,
    getBookingStatus: filter.getBookingStatus,
    hasRoomsLoaded: catalog.hasLoaded,
    getRoom: catalog.getRoom,
    onChange: () => occupancy.rerender(),
  })
  const palette = readPalette()
  applyChartDefaults(palette)
  const widgets: Widget[] = [
    filter.widget,
    catalog.widget,
    kpiTiles(filter.describeSelection),
    occupancy.widget,
    bookingsOverTime(palette),
    bookedVsUsed(palette),
    topRooms(),
    bookings.widget,
  ]
  // The banner names failed services in the order their widgets appear on the page.
  const sourceOrder = [...new Set(widgets.map((widget) => widget.source))]
  // Services whose last round failed. A signal round reloads only some widgets, so it may only
  // change the state of the services that took part (docs/services/live-updates.md, "Rounds").
  const failedSources = new Set<Source>()

  const stream = liveUpdatesEnabled
    ? createLiveStream({
        onConnected: () => {
          refreshNote.textContent = 'Live updates'
          poller.setIntervalMs(liveRefreshMs)
          // Catch up on everything that changed while the stream was closed.
          poller.requestFullRound()
        },
        onLost: () => {
          // No banner of its own: if analytics is down, the failing poll shows it.
          refreshNote.textContent = `Refreshes every ${refreshSeconds} s`
          poller.setIntervalMs(refreshMs)
        },
        onSignal: (signal) => poller.reload(signal),
      })
    : undefined

  // Draws Live Occupancy from its last data. A room whose state changed without new data (a reading
  // aged into No Signal) also reloads the KPI tiles while the stream is connected; without the stream
  // the 5 s poll keeps them in step. Every redraw path goes through here, so none can use up the
  // change without the KPI reload.
  function redrawOccupancy(): void {
    if (occupancy.rerender() && stream?.isConnected()) {
      poller.reload('occupancy-changed')
    }
  }

  const poller = startPoller({
    widgets,
    intervalMs: refreshMs,
    getBuildingId: filter.getBuildingId,
    // The browser does not retry a stream that got an HTTP error, so every full round reopens it.
    beforeFullRound: stream?.ensureOpen,
    onRound: (tookPart, failed) => {
      for (const source of tookPart) {
        if (failed.includes(source)) {
          failedSources.add(source)
        } else {
          failedSources.delete(source)
        }
      }
      // The time belongs to the analytics data on screen; an outage of another service must not freeze it.
      if (tookPart.includes('analytics') && !failed.includes('analytics')) {
        lastSuccess = formatTime(new Date(), campusTimezone)
        lastUpdated.textContent = lastSuccess
      }
      // The building list and the key figures load side by side, so in the first round the Rooms
      // tile cannot say yet how many buildings it covers; fill that in once the round is over.
      roomsContext.textContent = filter.describeSelection()
      const retrySeconds = stream?.isConnected() ? liveRefreshMs / 1000 : refreshSeconds
      renderBanner(banner, sourceOrder.filter((source) => failedSources.has(source)), retrySeconds, lastSuccess)
    },
  })

  if (stream !== undefined) {
    // While the stream is connected, Live Occupancy reloads only on signals and slow full rounds. Draw
    // it again from its last data once it has not been drawn for a refresh interval, so a room still
    // turns No Signal on time when readings stop. If that changed a room's state, reload the KPI
    // tiles with it, so Rooms Occupied keeps matching the list's Occupied counter. Without the stream
    // the poll redraws it anyway, and a redraw right after a data redraw would cut the rows' motion.
    const redrawCheckMs = refreshMs / 5
    window.setInterval(() => {
      if (stream.isConnected() && occupancy.sinceLastDraw() >= refreshMs) {
        redrawOccupancy()
      }
    }, redrawCheckMs)
    // A hidden tab drops its stream and polls as without it; becoming visible reopens the stream,
    // and the full round on connecting catches up.
    document.addEventListener('visibilitychange', () => {
      if (document.hidden) {
        stream.close()
      } else {
        stream.ensureOpen()
      }
    })
  }
}

void start()
