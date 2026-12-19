// Throwaway CDP driver for the desktop WebView2 page.
const list = await (await fetch('http://127.0.0.1:9222/json/list')).json()
const page = list.find(p => p.type === 'page' && !p.url.includes('view=island'))
if (!page) throw new Error('page not found')
const ws = new WebSocket(page.webSocketDebuggerUrl)
await new Promise((resolve, reject) => {
  ws.onopen = resolve
  ws.onerror = reject
})
let nextId = 1
const pending = new Map()
ws.onmessage = event => {
  const message = JSON.parse(event.data)
  if (message.id && pending.has(message.id)) {
    const { resolve, reject } = pending.get(message.id)
    pending.delete(message.id)
    if (message.error) reject(new Error(JSON.stringify(message.error)))
    else resolve(message.result)
  }
}
function send(method, params = {}) {
  const id = nextId++
  ws.send(JSON.stringify({ id, method, params }))
  return new Promise((resolve, reject) => pending.set(id, { resolve, reject }))
}
const expression = process.argv[2] ?? 'document.body.innerText'
const result = await send('Runtime.evaluate', {
  expression,
  awaitPromise: true,
  returnByValue: true,
})
if (result.exceptionDetails) {
  console.error(JSON.stringify(result.exceptionDetails, null, 2))
  process.exitCode = 1
} else {
  console.log(typeof result.result.value === 'string' ? result.result.value : JSON.stringify(result.result.value, null, 2))
}
ws.close()