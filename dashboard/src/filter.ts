import { getJson } from './api.ts'
import type { LoadContext, Widget } from './poller.ts'
import type { Building } from './types.ts'

const QUERY_PARAMETER = 'buildingId'

export interface BuildingFilter {
  /** Reloads the building list every round, so a building created meanwhile appears by itself. */
  widget: Widget
  /** Selected building id, or '' for all buildings. */
  getBuildingId: () => string
  /** The selection in words, e.g. 'In Main Building' or 'Across 2 buildings'; '' while the list is unknown. */
  describeSelection: () => string
}

/**
 * The Filter button and its panel. The selected building lives in the URL query, so a reload or a
 * shared link keeps it, and it is passed to every analytics call.
 */
export function createBuildingFilter(onChange: () => void): BuildingFilter {
  const button = document.getElementById('filter-button') as HTMLButtonElement
  const panel = document.getElementById('filter-panel') as HTMLElement
  const choices = document.getElementById('building-choices') as HTMLElement
  const summary = document.getElementById('filter-summary') as HTMLElement
  const count = document.getElementById('filter-count') as HTMLElement

  let buildings: Building[] = []
  let selected = new URLSearchParams(window.location.search).get(QUERY_PARAMETER) ?? ''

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

  function chip(label: string, buildingId: string): HTMLButtonElement {
    const element = document.createElement('button')
    element.type = 'button'
    element.className = 'chip'
    element.textContent = label
    element.setAttribute('aria-pressed', String(buildingId === selected))
    element.addEventListener('click', () => select(buildingId))
    return element
  }

  function render(): void {
    choices.replaceChildren(chip('All Buildings', ''), ...buildings.map((building) => chip(building.name, building.id)))
    const current = buildings.find((building) => building.id === selected)
    summary.textContent = selected === '' ? 'All Buildings' : (current?.name ?? 'One Building')
    count.hidden = selected === ''
    count.textContent = '1'
  }

  function setOpen(open: boolean): void {
    panel.hidden = !open
    button.setAttribute('aria-expanded', String(open))
  }

  button.addEventListener('click', () => setOpen(panel.hasAttribute('hidden')))
  document.getElementById('filter-done')?.addEventListener('click', () => setOpen(false))
  document.getElementById('filter-reset')?.addEventListener('click', () => select(''))
  panel.addEventListener('keydown', (event) => {
    if (event.key === 'Escape') {
      setOpen(false)
      button.focus()
    }
  })
  render()

  return {
    getBuildingId: () => selected,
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
