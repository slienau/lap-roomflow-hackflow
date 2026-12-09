import './style.css'
import { renderBanner } from './banner.ts'
import { applyChartDefaults, readPalette } from './charts.ts'
import { loadConfig } from './config.ts'
import { createBuildingFilter } from './filter.ts'
import { formatTime, greeting } from './format.ts'
import { startPoller } from './poller.ts'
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
  const banner = element('banner')
  let config
  try {
    config = await loadConfig()
  } catch (error) {
    banner.hidden = false
    banner.textContent = `The dashboard could not load its configuration. ${String(error)}`
    return
  }
  const { campusTimezone, refreshMs, staleAfterMs } = config
  const refreshSeconds = refreshMs / 1000
  element('greeting').textContent = greeting(new Date(), campusTimezone)
  element('refresh-note').textContent = `Refreshes every ${refreshSeconds} s`
  element('timezone-note').textContent = `Times in ${campusTimezone}`

  const lastUpdated = element('last-updated')
  const roomsContext = element('kpi-rooms-sub')
  let lastSuccess: string | null = null
  const filter = createBuildingFilter(
    () => poller.pollNow(),
    () => occupancy.rerender(),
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
  const poller = startPoller({
    widgets: [
      filter.widget,
      catalog.widget,
      kpiTiles(filter.describeSelection),
      occupancy.widget,
      bookingsOverTime(palette),
      bookedVsUsed(palette),
      topRooms(),
      bookings.widget,
    ],
    intervalMs: refreshMs,
    getBuildingId: filter.getBuildingId,
    onRound: (failed) => {
      // The time belongs to the analytics data on screen; an outage of another service must not freeze it.
      if (!failed.includes('analytics')) {
        lastSuccess = formatTime(new Date(), campusTimezone)
        lastUpdated.textContent = lastSuccess
      }
      // The building list and the key figures load side by side, so in the first round the Rooms
      // tile cannot say yet how many buildings it covers; fill that in once the round is over.
      roomsContext.textContent = filter.describeSelection()
      renderBanner(banner, failed, refreshSeconds, lastSuccess)
    },
  })
}

void start()
