import type { ReactNode } from 'react'

/** Toast store (no React state library): toast() can be called from anywhere, <Toaster/> renders the list. */
export type ToastTone = 'success' | 'error' | 'info'
export interface ToastItem { id: number; tone: ToastTone; title: string; text?: ReactNode }

let toasts: ToastItem[] = []
let toastSeq = 0
const listeners = new Set<() => void>()
const emit = () => listeners.forEach(l => l())

export function subscribeToasts(cb: () => void): () => void {
  listeners.add(cb)
  return () => { listeners.delete(cb) }
}

export function getToasts(): ToastItem[] {
  return toasts
}

export function dismissToast(id: number): void {
  toasts = toasts.filter(t => t.id !== id)
  emit()
}

/** Short confirmation after a write ("Đã khóa tài khoản…"). Errors stay inline, next to the form. */
export function toast(tone: ToastTone, title: string, text?: ReactNode): void {
  const id = ++toastSeq
  toasts = [...toasts.slice(-3), { id, tone, title, text }]
  emit()
  if (tone !== 'error') setTimeout(() => dismissToast(id), 5000) // an error stays until it is read
}
