import { getJson } from './api.ts'
import type { LoadContext, Widget } from './poller.ts'
import type { BookingStatus, Building } from './types.ts'
import type { RoomStatus } from './widgets/occupancy.ts'

const QUERY_PARAMETER = 'buildingId'

const ROOM_STATUSES: [RoomStatus, string][] = [
  ['', 'All'],
  ['occupied', 'Occupied'],
  ['free', 'Free'],
  ['no-signal', 'No Signal'],
]

export type BookingStatusFilter = '' | BookingStatus

const BOOKING_STATUSES: [BookingStatusFilter, string][] = [
  ['', 'All'],
  ['CONFIRMED', 'Confirmed'],
  ['CHECKED_IN', 'Checked In'],
  ['NO_SHOW', 'No-Show'],
  ['CANCELLED', 'Cancelled'],
]

export interface BuildingFilter {
  /** Reloads the building list every round, so a building created meanwhile appears by itself. */
  widget: Widget
  /** Selected building id, or '' for all buildings. */
  getBuildingId: () => string
  /** A building of the last list; undefined while the list is unknown or the building is gone. */
  getBuilding: (buildingId: string) => Building | undefined
  /** The selection in words, e.g. 'In Main Building' or 'Across 2 buildings'; '' while the list is unknown. */
  describeSelection: () => string
  /** Room Status choice for the Live Occupancy list; filtered in the browser, not kept in the URL. */
  getRoomStatus: () => RoomStatus
  /** Booking Status choice for the Recent Bookings list; filtered in the browser, not kept in the URL. */
  getBookingStatus: () => BookingStatusFilter
}

/**
 * The Filter button and its panel. The selected building lives in the URL query, so a reload or a
 * shared link keeps it, and it is passed to every analytics call.
 */
export function createBuildingFilter(
  onChange: () => void,
  onRoomStatusChange: () => void,
  onBookingStatusChange: () => void,
): BuildingFilter {
  const button = document.getElementById('filter-button') as HTMLButtonElement
  const panel = document.getElementById('filter-panel') as HTMLElement
  const choices = document.getElementById('building-choices') as HTMLElement
  const roomChoices = document.getElementById('room-status-choices') as HTMLElement
  const bookingChoices = document.getElementById('booking-status-choices') as HTMLElement
  const summary = document.getElementById('filter-summary') as HTMLElement
  const count = document.getElementById('filter-count') as HTMLElement

  let buildings: Building[] = []
  let selected = new URLSearchParams(window.location.search).get(QUERY_PARAMETER) ?? ''
  let roomStatus: RoomStatus = ''
  let bookingStatus: BookingStatusFilter = ''

  function select(buildingId: string): void {
    if (buildingId === selected) {
      return
    }
    selected = buildingId
    const url = new URL(window.location.href)
    if (buildingId) {
      url.searchParams.set(QUERY_PARAMETER, buildingId)
    } else {
      url.searchParams.delete(QUERY_PARAMETER)
    }
    window.history.replaceState(null, '', url)
    render()
    onChange()
  }

  function selectRoomStatus(status: RoomStatus): void {
    roomStatus = status
    render()
    onRoomStatusChange()
  }

  function selectBookingStatus(status: BookingStatusFilter): void {
    bookingStatus = status
    render()
    onBookingStatusChange()
  }

  function chip(label: string, pressed: boolean, onClick: () => void): HTMLButtonElement {
    const element = document.createElement('button')
    element.type = 'button'
    element.className = 'chip'
    element.textContent = label
    element.setAttribute('aria-pressed', String(pressed))
    element.addEventListener('click', onClick)
    return element
  }

  function render(): void {
    choices.replaceChildren(
      chip('All Buildings', selected === '', () => select('')),
      ...buildings.map((building) => chip(building.name, building.id === selected, () => select(building.id))),
    )
    roomChoices.replaceChildren(
      ...ROOM_STATUSES.map(([status, label]) => chip(label, status === roomStatus, () => selectRoomStatus(status))),
    )
    bookingChoices.replaceChildren(
      ...BOOKING_STATUSES.map(([status, label]) =>
        chip(label, status === bookingStatus, () => selectBookingStatus(status)),
      ),
    )
    const current = buildings.find((building) => building.id === selected)
    const active = [selected === '' ? 'All Buildings' : (current?.name ?? 'One Building')]
    if (roomStatus !== '') {
      active.push(ROOM_STATUSES.find(([status]) => status === roomStatus)?.[1] ?? '')
    }
    if (bookingStatus !== '') {
      active.push(BOOKING_STATUSES.find(([status]) => status === bookingStatus)?.[1] ?? '')
    }
    summary.textContent = active.join(' · ')
    const activeCount = (selected === '' ? 0 : 1) + (roomStatus === '' ? 0 : 1) + (bookingStatus === '' ? 0 : 1)
    count.hidden = activeCount === 0
    count.textContent = String(activeCount)
  }

  function setOpen(open: boolean): void {
    panel.hidden = !open
    button.setAttribute('aria-expanded', String(open))
  }

  button.addEventListener('click', () => setOpen(panel.hasAttribute('hidden')))
  document.getElementById('filter-done')?.addEventListener('click', () => setOpen(false))
  document.getElementById('filter-reset')?.addEventListener('click', () => {
    selectRoomStatus('')
    selectBookingStatus('')
    select('')
  })
  panel.addEventListener('keydown', (event) => {
    if (event.key === 'Escape') {
      setOpen(false)
      button.focus()
    }
  })
  render()

  return {
    getBuildingId: () => selected,
    getBuilding: (buildingId: string) => buildings.find((building) => building.id === buildingId),
    getRoomStatus: () => roomStatus,
    getBookingStatus: () => bookingStatus,
    describeSelection: () => {
      const current = buildings.find((building) => building.id === selected)
      if (current) {
        return `In ${current.name}`
      }
      return selected === '' && buildings.length > 0 ? `Across ${buildings.length} buildings` : ''
    },
    widget: {
      source: 'catalog',
      async load(context: LoadContext): Promise<void> {
        // A failed load keeps the list and the selection as they are.
        buildings = await getJson<Building[]>('/api/buildings', { signal: context.signal, timeoutMs: context.timeoutMs })
        render()
      },
    },
  }
}
