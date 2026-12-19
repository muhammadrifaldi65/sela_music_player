// Throwaway desktop audit: drives real DOM actions and reports runtime failures.
const list = await (await fetch('http://127.0.0.1:9222/json/list')).json()
const page = list.find(p => p.type === 'page' && !p.url.includes('view=island'))
const ws = new WebSocket(page.webSocketDebuggerUrl)
await new Promise((resolve, reject) => {
  ws.onopen = resolve
  ws.onerror = reject
})
let nextId = 1
const pending = new Map()
const failures = []
ws.onmessage = event => {
  const message = JSON.parse(event.data)
  if (message.id && pending.has(message.id)) {
    const { resolve, reject } = pending.get(message.id)
    pending.delete(message.id)
    message.error ? reject(new Error(JSON.stringify(message.error))) : resolve(message.result)
    return
  }
  if (message.method === 'Runtime.exceptionThrown') {
    failures.push(`exception: ${message.params.exceptionDetails.text} ${message.params.exceptionDetails.exception?.description ?? ''}`)
  }
  if (message.method === 'Runtime.consoleAPICalled' && message.params.type === 'error') {
    failures.push(`console: ${message.params.args.map(a => a.value ?? a.description).join(' ')}`)
  }
  if (message.method === 'Log.entryAdded' && message.params.entry.level === 'error') {
    failures.push(`log: ${message.params.entry.text}`)
  }
}
function send(method, params = {}) {
  const id = nextId++
  ws.send(JSON.stringify({ id, method, params }))
  return new Promise((resolve, reject) => pending.set(id, { resolve, reject }))
}
async function evaluate(expression) {
  const result = await send('Runtime.evaluate', { expression, awaitPromise: true, returnByValue: true })
  if (result.exceptionDetails) failures.push(`eval: ${result.exceptionDetails.exception?.description}`)
  return result.result?.value
}
await send('Runtime.enable')
await send('Log.enable')
const steps = []
const clickLabel = label => evaluate(`(()=>{const e=[...document.querySelectorAll('[aria-label]')].find(x=>x.getAttribute('aria-label')===${JSON.stringify(label)});if(!e)return false;e.click();return true})()`)
const clickText = text => evaluate(`(()=>{const d=document.querySelector('dialog[open]');const e=[...document.querySelectorAll('button')].find(x=>x.innerText.trim()===${JSON.stringify(text)} && (!d || d.contains(x)));if(!e)return false;e.click();return true})()`)

steps.push(['next', await clickLabel('Lagu berikutnya')])
await new Promise(r => setTimeout(r, 800))
steps.push(['previous', await clickLabel('Lagu sebelumnya')])
await new Promise(r => setTimeout(r, 500))
steps.push(['pause', await clickLabel('Jeda')])
await new Promise(r => setTimeout(r, 400))
steps.push(['play', await clickLabel('Putar')])
await new Promise(r => setTimeout(r, 400))
steps.push(['eq-open', await clickLabel('Equalizer & Audio')])
await new Promise(r => setTimeout(r, 500))
steps.push(['eq-close', await clickText('Tutup')])
await new Promise(r => setTimeout(r, 300))
steps.push(['queue-open', await clickLabel('Lihat antrean')])
await new Promise(r => setTimeout(r, 500))
steps.push(['queue-close', await clickText('Tutup')])
await new Promise(r => setTimeout(r, 300))
steps.push(['lyrics-open', await clickLabel('Buka artwork dan lirik')])
await new Promise(r => setTimeout(r, 800))
steps.push(['lyrics-fullscreen', await clickLabel('Layar Penuh Lirik')])
await new Promise(r => setTimeout(r, 800))
steps.push(['lyrics-close', await clickLabel('Tutup')])
await new Promise(r => setTimeout(r, 400))
steps.push(['nowplaying-close', await clickLabel('Tutup')])
await new Promise(r => setTimeout(r, 800))

const state = await evaluate(`JSON.stringify({title:document.querySelector('footer')?.innerText.split('\\n').slice(2,4),open:[...document.querySelectorAll('dialog[open]')].map(d=>d.className)})`)
console.log(JSON.stringify({ steps, state: JSON.parse(state), failures: [...new Set(failures)] }, null, 2))
ws.close()