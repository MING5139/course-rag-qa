const FOCUSABLE_SELECTOR = [
  'a[href]',
  'button:not([disabled])',
  'input:not([disabled])',
  'select:not([disabled])',
  'textarea:not([disabled])',
  '[tabindex]:not([tabindex="-1"])',
].join(', ')

export function focusableElements(container: HTMLElement | null): HTMLElement[] {
  if (!container) return []
  return Array.from(container.querySelectorAll<HTMLElement>(FOCUSABLE_SELECTOR))
}

/**
 * Keeps Tab / Shift+Tab inside the given container while a modal dialog is open.
 * Returns true when the event was handled and the default browser behaviour must be skipped.
 */
export function trapFocus(event: KeyboardEvent, container: HTMLElement | null): boolean {
  if (event.key?.toLowerCase() !== 'tab') return false
  const elements = focusableElements(container)
  if (!elements.length) return false
  const first = elements[0]
  const last = elements[elements.length - 1]
  const active = document.activeElement as HTMLElement | null
  const inside = Boolean(active && container?.contains(active))
  if (event.shiftKey) {
    if (!inside || active === first) {
      event.preventDefault()
      last.focus()
      return true
    }
    return false
  }
  if (!inside || active === last) {
    event.preventDefault()
    first.focus()
    return true
  }
  return false
}

export function focusFirstElement(container: HTMLElement | null): void {
  focusableElements(container)[0]?.focus()
}

export function rememberActiveElement(): HTMLElement | null {
  return document.activeElement instanceof HTMLElement ? document.activeElement : null
}

export function restoreFocus(element: HTMLElement | null): void {
  element?.focus?.()
}
