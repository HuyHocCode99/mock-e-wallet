import { useSyncExternalStore } from 'react'

/**
 * Dark is the default; light is an explicit choice remembered per browser (a viewer convenience,
 * nothing else is stored). Applied in main.tsx before the first render: the CSP forbids an inline
 * script in index.html, so this is the earliest point.
 */
export type Theme = 'dark' | 'light'

const KEY = 'admin-theme'
const listeners = new Set<() => void>()

function stored(): Theme {
  try {
    return localStorage.getItem(KEY) === 'light' ? 'light' : 'dark'
  } catch {
    return 'dark' // storage blocked (private mode, policy): fall back to the default
  }
}

export function applyStoredTheme(): void {
  document.documentElement.dataset.theme = stored()
}

export function setTheme(theme: Theme): void {
  document.documentElement.dataset.theme = theme
  try {
    localStorage.setItem(KEY, theme)
  } catch {
    // not remembered, still applied for this page
  }
  listeners.forEach(l => l())
}

export function useTheme(): Theme {
  return useSyncExternalStore(
    cb => { listeners.add(cb); return () => listeners.delete(cb) },
    () => (document.documentElement.dataset.theme === 'light' ? 'light' : 'dark'),
  )
}
