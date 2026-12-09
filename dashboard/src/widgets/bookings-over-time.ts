import type { Plugin } from 'chart.js'
import { getJson } from '../api.ts'
import { CHART_FONT, Chart, type Palette, withAlpha } from '../charts.ts'
import type { LoadContext, Widget } from '../poller.ts'
import type { BookingsPerDay } from '../types.ts'
import { withStaleMark } from './stale.ts'

// The work package fixes this element to the bookings created per day over the last 14 days.
const DAYS = 14

const WEEKDAYS = ['Sun', 'Mon', 'Tue', 'Wed', 'Thu', 'Fri', 'Sat']
const MONTHS = ['Jan', 'Feb', 'Mar', 'Apr', 'May', 'Jun', 'Jul', 'Aug', 'Sep', 'Oct', 'Nov', 'Dec']

interface Day {
  count: number
  /** e.g. 'Wed' */
  weekday: string
  /** e.g. '9 Dec' */
  label: string
  weekend: boolean
}

/**
 * Analytics already put each booking on its calendar day in the campus time zone, so the date is
 * read as written. Parsing 'YYYY-MM-DD' as a local Date would shift the day in some time zones.
 */
function toDay(entry: BookingsPerDay): Day {
  const [year, month, day] = entry.date.split('-').map(Number)
  const weekday = new Date(Date.UTC(year, month - 1, day)).getUTCDay()
  return {
    count: entry.count,
    weekday: WEEKDAYS[weekday],
    label: `${day} ${MONTHS[month - 1]}`,
    weekend: weekday === 0 || weekday === 6,
  }
}

function sum(values: number[]): number {
  return values.reduce((total, value) => total + value, 0)
}

function byId(id: string): HTMLElement {
  return document.getElementById(id) as HTMLElement
}

/** The Bookings Over Time card: three figures and a line chart of GET /analytics/bookings-per-day. */
export function bookingsOverTime(palette: Palette): Widget {
  const card = byId('bookings-per-day')
  const canvas = byId('bookings-chart') as HTMLCanvasElement
  const trend = byId('bookings-trend')
  const note = byId('bookings-note')
  let days: Day[] = []
  let average = 0
  let chart: Chart<'line'> | undefined

  // Draws what Chart.js has no element for: shaded weekends, the average line and the Today marker.
  const extras: Plugin<'line'> = {
    id: 'roomflowBookingsExtras',
    beforeDatasetsDraw(current) {
      const { ctx, chartArea, scales } = current
      const step = days.length > 1 ? scales.x.getPixelForValue(1) - scales.x.getPixelForValue(0) : chartArea.width
      ctx.save()
      ctx.fillStyle = palette.porcelain
      let firstWeekendX: number | undefined
      days.forEach((day, index) => {
        if (!day.weekend) {
          return
        }
        const center = scales.x.getPixelForValue(index)
        const left = Math.max(chartArea.left, center - step / 2)
        const right = Math.min(chartArea.right, center + step / 2)
        ctx.fillRect(left, chartArea.top, right - left, chartArea.height)
        firstWeekendX ??= center
      })
      if (average > 0) {
        const y = scales.y.getPixelForValue(average)
        ctx.strokeStyle = palette.graphite
        ctx.lineWidth = 1.2
        ctx.setLineDash([2, 4])
        ctx.beginPath()
        ctx.moveTo(chartArea.left, y)
        ctx.lineTo(chartArea.right, y)
        ctx.stroke()
        ctx.setLineDash([])
        // The label sits over the first weekend, where the line is usually low.
        ctx.font = `500 11px ${CHART_FONT}`
        ctx.textAlign = 'center'
        ctx.textBaseline = 'bottom'
        ctx.lineWidth = 3
        ctx.strokeStyle = palette.porcelain
        const labelX = firstWeekendX ?? chartArea.left + 28
        ctx.strokeText(`Avg ${average.toFixed(1)}`, labelX, y - 4)
        ctx.fillStyle = palette.graphite
        ctx.fillText(`Avg ${average.toFixed(1)}`, labelX, y - 4)
      }
      ctx.restore()
    },
    afterDatasetsDraw(current) {
      const points = current.getDatasetMeta(0).data
      const today = points[points.length - 1]
      if (today === undefined || days.length === 0) {
        return
      }
      const { ctx, chartArea } = current
      const { x, y } = today.getProps(['x', 'y'], true)
      ctx.save()
      // A dashed guide down to the axis shows which day the marker belongs to.
      ctx.strokeStyle = palette.slate
      ctx.lineWidth = 1.2
      ctx.setLineDash([2, 3])
      ctx.beginPath()
      ctx.moveTo(x, y + 8)
      ctx.lineTo(x, chartArea.bottom)
      ctx.stroke()
      ctx.setLineDash([])
      ctx.fillStyle = withAlpha(palette.cyan, 0.55)
      ctx.beginPath()
      ctx.arc(x, y, 11, 0, Math.PI * 2)
      ctx.fill()
      ctx.fillStyle = palette.white
      ctx.strokeStyle = palette.charcoal
      ctx.lineWidth = 2.5
      ctx.beginPath()
      ctx.arc(x, y, 6, 0, Math.PI * 2)
      ctx.fill()
      ctx.stroke()
      // The pill sits up and to the left of the point, inside the canvas.
      const text = `Today · ${days[days.length - 1].count}`
      ctx.font = `700 11.5px ${CHART_FONT}`
      const width = ctx.measureText(text).width + 20
      const height = 20
      const left = Math.max(chartArea.left, x - 16 - width)
      const top = Math.max(2, y - 12 - height)
      ctx.fillStyle = palette.charcoal
      ctx.beginPath()
      ctx.roundRect(left, top, width, height, height / 2)
      ctx.fill()
      ctx.fillStyle = palette.white
      ctx.textAlign = 'center'
      ctx.textBaseline = 'middle'
      ctx.fillText(text, left + width / 2, top + height / 2 + 0.5)
      ctx.restore()
    },
  }

  function createChart(): Chart<'line'> {
    const isToday = (index: number): boolean => index === days.length - 1
    return new Chart(canvas, {
      type: 'line',
      data: {
        labels: [],
        datasets: [
          {
            data: [],
            borderColor: palette.slate,
            borderWidth: 2.25,
            cubicInterpolationMode: 'monotone',
            fill: true,
            // The design's cyan at half strength, as in the mockup.
            backgroundColor: withAlpha(palette.cyan, 0.5),
            pointBackgroundColor: palette.white,
            pointBorderColor: palette.slate,
            pointBorderWidth: 1.5,
            // Today's point is drawn by the plugin above.
            pointRadius: (context) => (isToday(context.dataIndex) ? 0 : 3),
            pointHoverRadius: 5,
          },
        ],
      },
      options: {
        layout: { padding: { top: 30, right: 14 } },
        interaction: { mode: 'index', intersect: false },
        scales: {
          x: {
            grid: { display: false },
            border: { color: palette.mist },
            ticks: {
              autoSkip: false,
              maxRotation: 0,
              color: (context) => (isToday(context.index) ? palette.charcoal : palette.graphite),
              font: (context) => ({ size: 11, weight: isToday(context.index) ? 700 : 400 }),
              // Weekday initial for every day, and the date under the first, the middle and the last one.
              callback: (_value, index) => {
                const day = days[index]
                if (day === undefined) {
                  return ''
                }
                const dated = index === 0 || index === Math.floor((days.length - 1) / 2)
                const second = isToday(index) ? 'Today' : dated ? day.label : ''
                return [day.weekday.charAt(0), second]
              },
            },
          },
          y: {
            beginAtZero: true,
            suggestedMax: 4,
            border: { display: false, dash: [3, 4] },
            grid: { color: palette.mist },
            ticks: { precision: 0, maxTicksLimit: 4, font: { size: 11 } },
          },
        },
        plugins: {
          tooltip: {
            callbacks: {
              title: (items) => {
                const day = days[items[0].dataIndex]
                return `${day.weekday} ${day.label}`
              },
              label: (item) => `${item.parsed.y} ${item.parsed.y === 1 ? 'booking' : 'bookings'} created`,
            },
          },
        },
      },
      plugins: [extras],
    })
  }

  function render(entries: BookingsPerDay[]): void {
    days = entries.map(toDay)
    const counts = days.map((day) => day.count)
    const total = sum(counts)
    average = days.length > 0 ? total / days.length : 0
    byId('bookings-total').textContent = String(total)
    byId('bookings-average').textContent = average.toFixed(1)

    // The last seven days against the seven before them.
    const lastWeek = sum(counts.slice(-7))
    const weekBefore = sum(counts.slice(-14, -7))
    const change = weekBefore > 0 ? Math.round(((lastWeek - weekBefore) / weekBefore) * 100) : null
    byId('bookings-trend-value').textContent = change === null ? '–' : `${change >= 0 ? '+' : '−'}${Math.abs(change)} %`
    trend.classList.toggle('is-up', change !== null && change > 0)
    trend.classList.toggle('is-down', change !== null && change < 0)

    // A flat line needs an explanation: say since when there are bookings in this period.
    const first = days.findIndex((day) => day.count > 0)
    note.hidden = first === 0
    if (first === -1) {
      note.textContent = `No bookings were created in the last ${DAYS} days. New ones appear here within one refresh.`
    } else if (first > 0) {
      const since = first === days.length - 1 ? 'today' : `on ${days[first].label}`
      note.textContent = `The first booking in this period was created ${since}, so the earlier days are empty.`
    }

    chart ??= createChart()
    chart.data.labels = days.map((day) => day.label)
    chart.data.datasets[0].data = counts
    chart.update('none')
  }

  return {
    source: 'analytics',
    signals: ['bookings-changed'],
    load: (context: LoadContext) =>
      withStaleMark(card, context, async () => {
        const params: Record<string, string> = { days: String(DAYS) }
        if (context.buildingId) {
          params.buildingId = context.buildingId
        }
        const entries = await getJson<BookingsPerDay[]>('/api/analytics/bookings-per-day', {
          params,
          signal: context.signal,
          timeoutMs: context.timeoutMs,
        })
        render(entries)
      }),
  }
}
