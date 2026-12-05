/**
 * Waiting prompts while a turn is running.
 * Ordinary sends append in order. Edit changes the text that later runs.
 * Discard removes one text and leaves the others. Hned is not stored here.
 */

export function createWaitQueue({ nextId } = {}) {
  let items = []
  let localNext = 1
  const takeId = () => String(typeof nextId === 'function' ? nextId() : localNext++)
  return {
    list() {
      return items.map((item) => ({ id: item.id, text: item.text }))
    },
    append(text, extra = {}) {
      const body = String(text ?? '').trim()
      if (!body) return null
      const item = { id: takeId(), text: body, ...extra, text: body }
      items = [...items, item]
      return this.list()
    },
    edit(id, text) {
      const body = String(text ?? '').trim()
      if (!body) return null
      let found = false
      items = items.map((item) => {
        if (item.id !== String(id)) return item
        found = true
        return { ...item, text: body, blocks: [{ type: 'text', text: body }] }
      })
      return found ? this.list() : null
    },
    discard(id) {
      const next = items.filter((item) => item.id !== String(id))
      if (next.length === items.length) return null
      items = next
      return this.list()
    },
    /** Remove one stored text and return it, including the blocks that will run. */
    take(id) {
      const index = items.findIndex((item) => item.id === String(id))
      if (index < 0) return null
      const item = items[index]
      items = items.filter((row) => row.id !== String(id))
      return { ...item }
    },
    shift() {
      if (!items.length) return null
      const [head, ...rest] = items
      items = rest
      return { ...head }
    },
    clear() {
      items = []
      return this.list()
    },
  }
}

/**
 * Hned cancels and runs now, and is not stored.
 * An ordinary send while a turn is running waits and does not cancel.
 * An ordinary send while idle runs now.
 */
export function classifySend({ busy, immediate, text }) {
  const body = String(text ?? '').trim()
  if (immediate === true) return { store: false, cancel: true, text: body }
  if (busy === true) return { store: true, cancel: false, text: body }
  return { store: false, cancel: false, text: body }
}
