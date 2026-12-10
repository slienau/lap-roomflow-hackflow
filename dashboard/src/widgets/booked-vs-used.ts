import { getJson } from '../api.ts'
import { Chart, type Palette } from '../charts.ts'
import type { LoadContext, Widget } from '../poller.ts'
import type { BookedVsUsed, TopRoom } from '../types.ts'
import { withStaleMark } from './stale.ts'

// The work package fixes this element to the last 7 days.
const DAYS = 7
// Utilisation per room comes from the top-rooms endpoint; 100 is the largest limit it accepts.
const ALL_ROOMS = 100

function byId(id: string): HTMLElement {
  return document.getElementById(id) as HTMLElement
}

/** Hours with at most one decimal, e.g. '31 h' or '24.5 h'. */
function formatHours(hours: number): string {
  return `${Number(hours.toFixed(1))} h`
}

/**
 * The label under a room's bars. Room names start with a code such as 'A-101'; the bars are too
 * narrow for the whole name, which the tooltip shows instead.
 */
function shortName(roomName: string): string {
  const code = roomName.split(' ')[0]
  return /\d/.test(code) ? code : roomName
}

/**
 * The Booked vs Used card: grouped bars per room of GET /analytics/booked-vs-used, and four
 * figures; the two about unused booked time also need each room's utilisation from
 * GET /analytics/top-rooms. Booked hours and used hours are defined in GLOSSARY.md.
 */
export function bookedVsUsed(palette: Palette): Widget {
  const card = byId('booked-vs-used')
  const canvas = byId('usage-chart') as HTMLCanvasElement
  const note = byId('usage-note')
  const infoButton = byId('usage-info-button')
  const infoPanel = byId('usage-info')
  let rooms: BookedVsUsed[] = []
  let chart: Chart<'bar'> | undefined

  infoButton.addEventListener('click', () => {
    const open = infoPanel.hasAttribute('hidden')
    infoPanel.hidden = !open
    infoButton.setAttribute('aria-expanded', String(open))
  })

  function createChart(): Chart<'bar'> {
    const bar = { borderRadius: { topLeft: 4, topRight: 4 }, maxBarThickness: 22, categoryPercentage: 0.62, barPercentage: 0.92 }
    return new Chart(canvas, {
      type: 'bar',
      data: {
        labels: [],
        datasets: [
          { label: 'Booked Hours', data: [], backgroundColor: palette.slate, ...bar },
          // The outline keeps the light cyan bars readable on the white card.
          { label: 'Used Hours', data: [], backgroundColor: palette.cyan, borderColor: palette.slate, borderWidth: 1, ...bar },
        ],
      },
      options: {
        interaction: { mode: 'index', intersect: false },
        scales: {
          x: {
            grid: { display: false },
            border: { color: palette.mist },
            // Every bar keeps its name (no autoSkip). With many rooms the names no longer fit side
            // by side, so Chart.js tilts them as far as needed; the axis height stops it at about 70°.
            // When the chart is less than 14 px wide per room (canvas width / rooms, y axis
            // included), even tilted names would touch, so they get a smaller font.
            ticks: {
              color: palette.charcoal,
              minRotation: 0,
              maxRotation: 90,
              autoSkip: false,
              font: (context) => ({ size: context.chart.width / Math.max(rooms.length, 1) < 14 ? 9 : 11 }),
            },
          },
          y: {
            beginAtZero: true,
            suggestedMax: 4,
            border: { display: false },
            grid: { color: palette.mist },
            // Only the top tick carries the unit, as in the design.
            ticks: {
              maxTicksLimit: 5,
              font: { size: 11 },
              callback: (value, index, ticks) => (index === ticks.length - 1 ? `${value} h` : String(value)),
            },
          },
        },
        plugins: {
          tooltip: {
            callbacks: {
              title: (items) => rooms[items[0].dataIndex].roomName,
              label: (item) => `${item.dataset.label}: ${formatHours(item.parsed.y ?? 0)}`,
            },
          },
        },
      },
    })
  }

  function render(rows: BookedVsUsed[], utilisation: TopRoom[]): void {
    // From the most booked room to the least, so the chart reads left to right.
    rooms = [...rows].sort((a, b) => b.bookedHours - a.bookedHours || b.usedHours - a.usedHours)
    const booked = rooms.reduce((total, room) => total + room.bookedHours, 0)
    const used = rooms.reduce((total, room) => total + room.usedHours, 0)
    byId('usage-booked').textContent = formatHours(booked)
    byId('usage-used').textContent = formatHours(used)
    // Booked but unused hours (GLOSSARY.md) come from utilisation, which only counts occupancy inside
    // bookings. Booked minus used hours would be too low: occupancy outside a booking would cancel
    // out a no-show in the same room.
    const unusedByRoom = utilisation
      .filter((room) => room.utilisation !== null)
      .map((room) => ({ roomName: room.roomName, hours: room.bookedHours * (1 - Math.min(room.utilisation ?? 0, 1)) }))
    const unused = unusedByRoom.reduce((total, room) => total + room.hours, 0)
    byId('usage-unused').textContent = formatHours(unused)

    const gap = unusedByRoom.reduce<{ roomName: string; hours: number } | undefined>(
      (widest, room) => (room.hours > (widest ? widest.hours : 0) ? room : widest),
      undefined,
    )
    byId('usage-gap').textContent = gap ? formatHours(gap.hours) : '–'
    byId('usage-gap-label').textContent = gap ? `Most Unused: ${gap.roomName}` : 'Most Unused'

    note.hidden = booked > 0 || used > 0
    note.textContent = `No room was booked or used in the last ${DAYS} days. Bars appear as soon as bookings and readings come in.`

    chart ??= createChart()
    chart.data.labels = rooms.map((room) => shortName(room.roomName))
    chart.data.datasets[0].data = rooms.map((room) => room.bookedHours)
    chart.data.datasets[1].data = rooms.map((room) => room.usedHours)
    chart.update('none')
  }

  return {
    source: 'analytics',
    // Not on occupancy-changed: one reading moves a 7-day figure by a few seconds.
    signals: ['bookings-changed'],
    load: (context: LoadContext) =>
      withStaleMark(card, context, async () => {
        const params: Record<string, string> = { days: String(DAYS) }
        if (context.buildingId) {
          params.buildingId = context.buildingId
        }
        const options = { signal: context.signal, timeoutMs: context.timeoutMs }
        const [rows, utilisation] = await Promise.all([
          getJson<BookedVsUsed[]>('/api/analytics/booked-vs-used', { ...options, params }),
          getJson<TopRoom[]>('/api/analytics/top-rooms', { ...options, params: { ...params, limit: String(ALL_ROOMS) } }),
        ])
        render(rows, utilisation)
      }),
  }
}
