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
