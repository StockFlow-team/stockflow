import { useEffect, useRef, useState } from 'react'
import { ApiError } from '@stockflow/api-client'
import { errorMessage } from './presentation'

const interval = 15000
const listeners = new Set<() => void>()
let timer: number | undefined

function tick() {
  if (document.visibilityState === 'visible') listeners.forEach(listener => listener())
}

// One clock for every live request, so the alert count and the open list agree.
function onTick(listener: () => void) {
  if (!listeners.size) {
    timer = window.setInterval(tick, interval)
    document.addEventListener('visibilitychange', tick)
  }
  listeners.add(listener)
  return () => {
    listeners.delete(listener)
    if (!listeners.size) {
      window.clearInterval(timer)
      document.removeEventListener('visibilitychange', tick)
    }
  }
}

/**
 * Loads when the request or the version changes. A live request also repeats in the background
 * while the page is visible. The data stays until newer data of the same request replaces it.
 */
export function useLatest<T>(request: (() => Promise<T>) | undefined, version: string, live = false) {
  const [result, setResult] = useState<{ request: () => Promise<T>, data?: T, error?: string }>()
  useEffect(() => {
    if (!request) return
    const load = request
    let active = true
    let running = false

    async function refresh(background: boolean) {
      if (running) return
      running = true
      try {
        const data = await load()
        if (active) setResult({ request: load, data })
      } catch (error) {
        if (active) setResult(current => {
          const data = current?.request === load ? current.data : undefined
          return background && data !== undefined ? current : { request: load, data, error: errorMessage(error) }
        })
      } finally {
        running = false
      }
    }

    void refresh(false)
    const stop = live ? onTick(() => void refresh(true)) : undefined
    return () => {
      active = false
      stop?.()
    }
  }, [request, version, live])
  return result?.request === request ? result : undefined
}

export interface Notice {
  severity: 'success' | 'warning' | 'error'
  text: string
}

/** Runs one change at a time and describes its result. */
export function useAction() {
  const [busy, setBusy] = useState(false)
  const [notice, setNotice] = useState<Notice>()
  const lock = useRef(false)

  // Returns whether the visible data is outdated.
  async function run(action: () => Promise<unknown>, success: string, conflict?: string) {
    if (lock.current) return false
    lock.current = true
    setBusy(true)
    setNotice(undefined)
    try {
      await action()
      setNotice({ severity: 'success', text: success })
      return true
    } catch (error) {
      const changed = conflict !== undefined && error instanceof ApiError && error.status === 409
      setNotice(changed ? { severity: 'warning', text: conflict } : { severity: 'error', text: errorMessage(error) })
      return changed
    } finally {
      lock.current = false
      setBusy(false)
    }
  }

  return { busy, notice, setNotice, run }
}
