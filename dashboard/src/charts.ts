// Chart.js setup shared by the chart widgets: only the parts the dashboard draws are registered,
// and the defaults follow the design in docs/design/README.md.
import {
  BarController,
  BarElement,
  CategoryScale,
  Chart,
  Filler,
  LinearScale,
  LineController,
  LineElement,
  PointElement,
  Tooltip,
} from 'chart.js'

Chart.register(
  BarController,
  BarElement,
  CategoryScale,
  Filler,
  LinearScale,
  LineController,
  LineElement,
  PointElement,
  Tooltip,
)

export interface Palette {
  charcoal: string
  slate: string
  graphite: string
  mist: string
  porcelain: string
  white: string
  cyan: string
}

/** The design colours as style.css defines them, so a canvas uses the same values as the page. */
export function readPalette(): Palette {
  const styles = getComputedStyle(document.documentElement)
  const color = (name: string): string => styles.getPropertyValue(name).trim()
  return {
    charcoal: color('--charcoal'),
    slate: color('--slate'),
    graphite: color('--graphite'),
    mist: color('--mist'),
    porcelain: color('--porcelain'),
    white: color('--white'),
    cyan: color('--cyan'),
  }
}

/** A palette colour ('#rrggbb') at the given opacity, for canvas fills. */
export function withAlpha(hex: string, alpha: number): string {
  const [red, green, blue] = [1, 3, 5].map((start) => Number.parseInt(hex.slice(start, start + 2), 16))
  return `rgba(${red}, ${green}, ${blue}, ${alpha})`
}

export const CHART_FONT = "'Inter Variable', Inter, system-ui, sans-serif"

/** Applies the shared look once, before the first chart is created. */
export function applyChartDefaults(palette: Palette): void {
  Chart.defaults.font.family = CHART_FONT
  Chart.defaults.font.size = 12
  Chart.defaults.color = palette.graphite
  // Data arrives every few seconds: values change in place, without a replayed animation.
  Chart.defaults.animation = false
  Chart.defaults.responsive = true
  Chart.defaults.maintainAspectRatio = false
  const tooltip = Chart.defaults.plugins.tooltip
  tooltip.backgroundColor = palette.charcoal
  tooltip.padding = 10
  tooltip.cornerRadius = 8
  tooltip.displayColors = false
  tooltip.titleFont = { weight: 600 }
}

export { Chart }
