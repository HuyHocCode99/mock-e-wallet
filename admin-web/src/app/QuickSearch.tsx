import { useEffect, useRef, useState, type FormEvent } from 'react'
import { useNavigate } from 'react-router'
import { IconCommand } from '../components/icons'
import { ApiError, api } from '../lib/apiClient'
import { isUuid } from '../lib/format'

/**
 * One box to jump anywhere: a phone number (or its prefix) opens the user search, a UUID is
 * resolved as a transaction, then a user, then a wallet (the first that exists wins).
 * Press "/" anywhere to focus it.
 */
export function QuickSearch() {
  const navigate = useNavigate()
  const input = useRef<HTMLInputElement>(null)
  const [value, setValue] = useState('')
  const [state, setState] = useState<'idle' | 'busy' | 'missing' | 'invalid' | 'error'>('idle')

  useEffect(() => {
    const onKey = (e: KeyboardEvent) => {
      const t = e.target as HTMLElement | null
      const typing = t && (t.tagName === 'INPUT' || t.tagName === 'TEXTAREA' || t.tagName === 'SELECT' || t.isContentEditable)
      if (e.key === '/' && !typing && !e.metaKey && !e.ctrlKey) {
        e.preventDefault()
        input.current?.focus()
      }
    }
    window.addEventListener('keydown', onKey)
    return () => window.removeEventListener('keydown', onKey)
  }, [])

  async function exists(path: string): Promise<boolean> {
    try {
      await api(path)
      return true
    } catch (e) {
      if (e instanceof ApiError && (e.status === 404 || e.status === 400)) return false
      throw e
    }
  }

  async function submit(e: FormEvent) {
    e.preventDefault()
    const q = value.trim()
    if (!q) return
    if (/^\+?\d{2,15}$/.test(q)) {
      setState('idle')
      navigate(`/users?phone=${encodeURIComponent(q)}`)
      return
    }
    if (!isUuid(q)) {
      setState('invalid')
      return
    }
    setState('busy')
    try {
      const id = encodeURIComponent(q.toLowerCase())
      for (const [probe, page] of [
        [`/api/v1/admin/transactions/${id}`, `/transactions/${id}`],
        [`/api/v1/admin/users/${id}`, `/users/${id}`],
        [`/api/v1/admin/wallets/${id}`, `/wallets/${id}`],
      ] as const) {
        if (await exists(probe)) {
          setState('idle')
          setValue('')
          input.current?.blur()
          navigate(page)
          return
        }
      }
      setState('missing')
    } catch {
      // Network, 403 or 5xx: we do not know whether the id exists, so do not say it does not.
      setState('error')
    }
  }

  const hint = state === 'missing' ? 'Không có giao dịch, người dùng hay ví nào có mã này'
    : state === 'invalid' ? 'Nhập số điện thoại hoặc một UUID đầy đủ'
    : state === 'error' ? 'Không tra cứu được lúc này (lỗi kết nối hoặc máy chủ), thử lại sau' : null

  return (
    <form onSubmit={submit} className="relative w-full max-w-md" role="search">
      <IconCommand className="pointer-events-none absolute left-3 top-1/2 size-4 -translate-y-1/2 text-stone-400" />
      <input ref={input} className="input h-9 rounded-full border-stone-300/80 bg-white/80 pl-9 pr-12" value={value}
        aria-label="Tra cứu nhanh theo số điện thoại hoặc mã" aria-describedby={hint ? 'qs-hint' : undefined}
        placeholder="Tra cứu SĐT, mã giao dịch, người dùng, ví…"
        onChange={e => { setValue(e.target.value); setState('idle') }} />
      <span className="pointer-events-none absolute right-3 top-1/2 -translate-y-1/2">
        {state === 'busy'
          ? <span className="block size-4 animate-spin rounded-full border-2 border-stone-200 border-t-ink-900" />
          : <kbd className="rounded border border-stone-300 bg-stone-50 px-1.5 font-mono text-[11px] text-stone-500">/</kbd>}
      </span>
      {hint && (
        <p id="qs-hint" role="status" className="absolute left-0 top-full z-30 mt-1.5 rounded-lg bg-ink-900 px-3 py-2 text-xs text-white shadow-pop">{hint}</p>
      )}
    </form>
  )
}
