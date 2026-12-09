/** Clock time such as 19:58:12 in the campus time zone. */
export function formatTime(date: Date, timeZone: string): string {
  return new Intl.DateTimeFormat('en-GB', { timeZone, hour: '2-digit', minute: '2-digit', second: '2-digit' }).format(date)
}

/** Greeting for the time of day in the campus time zone. */
export function greeting(date: Date, timeZone: string): string {
  const hour = Number(new Intl.DateTimeFormat('en-GB', { timeZone, hour: 'numeric', hourCycle: 'h23' }).format(date))
  // The small hours still belong to the evening before.
  if (hour >= 5 && hour < 12) {
    return 'Good Morning'
  }
  return hour >= 12 && hour < 18 ? 'Good Afternoon' : 'Good Evening'
}

/** A fraction 0.0–1.0 as a whole percentage such as '13 %'; '–' when there is no value. */
export function formatPercent(fraction: number | null): string {
  return fraction === null ? '–' : `${Math.round(fraction * 100)} %`
}

export interface BookingWindow {
  /** Start and end clock times, such as '14:00–15:30'. */
  time: string
  /** '' when the booking starts and ends today; otherwise its day, such as '10 Dec' or '9 Dec – 10 Dec'. */
  date: string
}

/** Splits [startIso, endIso) into clock times and, unless both instants fall on today, the day, in the campus time zone. */
export function formatBookingWindow(startIso: string, endIso: string, timeZone: string, now = new Date()): BookingWindow {
  const start = new Date(startIso)
  const end = new Date(endIso)
  const dateFmt = new Intl.DateTimeFormat('en-GB', { timeZone, year: 'numeric', month: '2-digit', day: '2-digit' })
  const shortDateFmt = new Intl.DateTimeFormat('en-GB', { timeZone, day: 'numeric', month: 'short' })
  const hmFmt = new Intl.DateTimeFormat('en-GB', { timeZone, hour: '2-digit', minute: '2-digit', hourCycle: 'h23' })

  const todayKey = dateFmt.format(now)
  const startKey = dateFmt.format(start)
  const endKey = dateFmt.format(end)
  const time = `${hmFmt.format(start)}–${hmFmt.format(end)}`

  if (startKey === todayKey && endKey === todayKey) {
    return { time, date: '' }
  }
  if (startKey === endKey) {
    return { time, date: shortDateFmt.format(start) }
  }
  return { time, date: `${shortDateFmt.format(start)} – ${shortDateFmt.format(end)}` }
}
