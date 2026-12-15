const requests = new Map()
let nextId = 0

export function connectLedger(onEvent) {
  return new Promise((resolve, reject) => {
    const timeout = setTimeout(() => {
      window.removeEventListener('message', connect)
      reject(new Error('无法连接本机账本，请检查 Android 系统 WebView'))
    }, 10000)

    function connect(event) {
      if (event.data !== 'anzuo-connect' || event.ports.length !== 1) return
      window.removeEventListener('message', connect)
      clearTimeout(timeout)
      const port = event.ports[0]
      port.onmessage = ({ data }) => {
        const reply = JSON.parse(data)
        if (reply.event) {
          onEvent(reply.event)
          return
        }
        const request = requests.get(reply.id)
        if (!request) return
        requests.delete(reply.id)
        clearTimeout(request.timeout)
        if (reply.error) request.reject(new Error(reply.error))
        else request.resolve(reply.data)
      }
      resolve((action, input = {}) => new Promise((resolve, reject) => {
        const id = ++nextId
        const timeout = setTimeout(() => {
          requests.delete(id)
          reject(new Error('本机操作超时，请重试'))
        }, action === 'saveRemoteDatabase' || action === 'disconnectRemoteDatabase' ? 120000 : 12000)
        requests.set(id, { resolve, reject, timeout })
        port.postMessage(JSON.stringify({ id, action, input }))
      }))
    }

    window.addEventListener('message', connect)
  })
}
