// The choice survives a reload in local storage. The inline script in index.html reads the same key
// and sets the attribute before the first paint, so a collapsed sidebar does not flash open.
const STORAGE_KEY = 'roomflow.sidebar'
const COLLAPSED = 'collapsed'

// A section counts as reached once its top is this close to the top of the window, so at the top of
// the page Overview stays current although the first cards are already in view.
const REACHED_OFFSET_PX = 80

interface Entry {
  link: HTMLAnchorElement
  target: HTMLElement
}

/** The sidebar: its entries follow the section in view, and a button collapses it. */
export function setUpSidebar(): void {
  const refresh = trackCurrentSection()
  setUpToggle(refresh)
}

/**
 * Highlights the entry of the section in view. A click on an entry (or a hash in the URL) highlights
 * that entry even when the page cannot scroll its section to the top, until the user scrolls on.
 * Returns a function that re-evaluates after the layout changed.
 */
function trackCurrentSection(): () => void {
  const entries = [...document.querySelectorAll<HTMLAnchorElement>('.nav-link')].flatMap((link) => {
    const target = document.getElementById(decodeURIComponent(link.hash.slice(1)))
    return target === null ? [] : [{ link, target }]
  })
  if (entries.length === 0) {
    return () => {}
  }
  let current = entries[0]
  // After a jump, the section in view at the end of the jump is the baseline; the highlight stays on
  // the chosen entry until scrolling brings a different section into view.
  let pinned = false
  let baseline: Entry | null = null

  function render(): void {
    for (const entry of entries) {
      const isCurrent = entry === current
      entry.link.classList.toggle('is-current', isCurrent)
      if (isCurrent) {
        entry.link.setAttribute('aria-current', 'location')
      } else {
        entry.link.removeAttribute('aria-current')
      }
    }
  }

  /** The last section whose top has been reached; side by side sections share a top. */
  function inView(): Entry {
    const tops = entries.map((entry) => entry.target.getBoundingClientRect().top)
    const scrolledToEnd =
      window.scrollY > 0 && window.scrollY + window.innerHeight >= document.documentElement.scrollHeight - 2
    // At the end of the page the last sections cannot scroll any higher, so they count as reached.
    const reached = scrolledToEnd ? tops : tops.filter((top) => top <= REACHED_OFFSET_PX)
    if (reached.length === 0) {
      return entries[0]
    }
    const best = Math.max(...reached)
    const candidates = entries.filter((_, index) => Math.abs(tops[index] - best) < 1)
    return candidates.includes(current) ? current : candidates[0]
  }

  function follow(): void {
    const seen = inView()
    if (pinned) {
      if (baseline === null) {
        baseline = seen
        return
      }
      if (seen === baseline) {
        return
      }
      pinned = false
    }
    if (seen !== current) {
      current = seen
      render()
    }
  }

  function pin(entry: Entry): void {
    if (pinned && entry === current) {
      return
    }
    current = entry
    pinned = true
    baseline = null
    render()
    // The browser jumps to the section right after the click, so the next frame sees where the jump
    // landed. Waiting for a scroll event instead would miss a jump that does not move the page.
    requestAnimationFrame(() => {
      if (pinned && baseline === null) {
        baseline = inView()
      }
    })
  }

  function fromHash(): Entry | undefined {
    return entries.find((entry) => entry.link.hash === window.location.hash)
  }

  let scheduled = false
  function schedule(): void {
    if (scheduled) {
      return
    }
    scheduled = true
    requestAnimationFrame(() => {
      scheduled = false
      follow()
    })
  }

  for (const entry of entries) {
    entry.link.addEventListener('click', () => pin(entry))
  }
  window.addEventListener('hashchange', () => {
    const entry = fromHash()
    if (entry !== undefined) {
      pin(entry)
    }
  })
  window.addEventListener('scroll', schedule, { passive: true })
  window.addEventListener('resize', schedule)

  const initial = fromHash()
  if (initial !== undefined) {
    pin(initial)
  } else {
    current = inView()
    render()
  }
  return schedule
}

/** The button in the sidebar's header; collapsed, only the brand mark and the button stay. */
function setUpToggle(onToggle: () => void): void {
  const button = document.getElementById('sidebar-toggle') as HTMLButtonElement
  const root = document.documentElement

  function render(): void {
    const collapsed = root.dataset.sidebar === COLLAPSED
    button.setAttribute('aria-expanded', String(!collapsed))
    button.title = collapsed ? 'Expand Sidebar' : 'Collapse Sidebar'
  }

  button.addEventListener('click', () => {
    const collapse = root.dataset.sidebar !== COLLAPSED
    if (collapse) {
      root.dataset.sidebar = COLLAPSED
    } else {
      delete root.dataset.sidebar
    }
    try {
      localStorage.setItem(STORAGE_KEY, collapse ? COLLAPSED : 'expanded')
    } catch {
      // Storage blocked (private mode, policy): the choice lasts until the page is left.
    }
    render()
    onToggle()
  })
  render()
}
