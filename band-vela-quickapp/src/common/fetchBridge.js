import interconnect from '@system.interconnect'

/**
 * 适配 AstroBox 官方「网桥 FetchBridge」(AstroBox-NG-Plugin-MiWear-InterconnectFetch)
 * 支持：__hs__ 双向握手、v1 单帧响应、v3 分片响应与累计 fetch-ack 流控
 * v1.3.2：修复 Vela interconnect.send data 必须为 Object（解决 202: invalid args）
 */
export function createFetchBridge(onStatus) {
  const conn = interconnect.instance()
  let reqCounter = 1
  const pending = {} // id -> { resolve, reject, timer, status, ok, total, chunks, ackedUpto }

  function setStatus(s) {
    if (onStatus) onStatus(s)
  }

  function sendJson(obj, onFail) {
    try {
      conn.send({
        data: obj,
        success: () => {},
        fail: (data, code) => {
          const msg = `发送失败(${code !== undefined ? code : '?'})${data ? ': ' + data : ''}`
          setStatus(msg)
          if (onFail) onFail(new Error(msg))
        }
      })
    } catch (e) {
      const msg = '发送异常: ' + (e && e.message ? e.message : String(e))
      setStatus(msg)
      if (onFail) onFail(new Error(msg))
    }
  }

  function sendHandshake(count) {
    sendJson({
      tag: '__hs__',
      count: count,
      caps: {
        version: 3,
        chunk: true,
        stream: false,
        maxChunkSize: 2048,
        encodings: ['text'],
        compressions: ['none'],
        ack: true,
        ackWindow: 4
      }
    })
  }

  function computeAck(entry) {
    let next = entry.ackedUpto || 0
    while (entry.chunks[next] !== undefined) {
      next++
    }
    entry.ackedUpto = next
    return next
  }

  function finishPending(id, bodyText) {
    const entry = pending[id]
    if (!entry) return
    clearTimeout(entry.timer)
    delete pending[id]
    entry.resolve({
      ok: entry.ok,
      status: entry.status,
      body: bodyText
    })
  }

  function handleMessage(raw) {
    let msg
    try {
      const payload = typeof raw === 'string' ? raw : (raw && raw.data !== undefined ? raw.data : raw)
      msg = typeof payload === 'string' ? JSON.parse(payload) : payload
    } catch (e) {
      return
    }
    if (!msg || !msg.tag) return

    // 1. 双向握手
    if (msg.tag === '__hs__') {
      const c = typeof msg.count === 'number' ? msg.count : 0
      if (c < 2) {
        sendHandshake(c + 1)
      }
      setStatus('网桥已握手')
      return
    }

    const id = String(msg.id || '')
    const entry = pending[id]
    if (!entry) return

    // 2. fetch 响应（v1 单帧 或 v3 分片响应头）
    if (msg.tag === 'fetch') {
      const status = typeof msg.status === 'number' ? msg.status : 0
      const ok = msg.ok !== undefined ? Boolean(msg.ok) : (status >= 200 && status < 300)
      const total = typeof msg.total === 'number'
        ? msg.total
        : (typeof msg.totalChunks === 'number' ? msg.totalChunks : 0)

      if (total > 0 && msg.body === undefined && msg.data === undefined) {
        entry.status = status
        entry.ok = ok
        entry.total = total
        entry.chunks = {}
        entry.ackedUpto = 0
        return
      }

      entry.status = status
      entry.ok = ok
      const bodyText = msg.body !== undefined ? msg.body : (msg.data !== undefined ? msg.data : '')
      finishPending(id, typeof bodyText === 'string' ? bodyText : JSON.stringify(bodyText))
      return
    }

    // 3. v3 分片数据帧 + 累计 ACK（重复帧也必须回 ACK 防死锁）
    if (msg.tag === 'fetch-chunk') {
      const seq = typeof msg.seq === 'number' ? msg.seq : 0
      if (typeof msg.total === 'number' && msg.total > 0) {
        entry.total = msg.total
      }
      if (msg.data !== undefined) {
        entry.chunks[seq] = String(msg.data)
      }
      const ack = computeAck(entry)
      sendJson({
        tag: 'fetch-ack',
        id: id,
        ack: ack
      })
      if (entry.total > 0 && ack >= entry.total) {
        let joined = ''
        for (let i = 0; i < entry.total; i++) {
          joined += entry.chunks[i] !== undefined ? entry.chunks[i] : ''
        }
        finishPending(id, joined)
      }
    }
  }

  conn.onmessage = (evt) => handleMessage(evt)
  conn.onopen = () => {
    setStatus('已连接，正在握手...')
    sendHandshake(0)
  }
  conn.onclose = () => {
    setStatus('网桥连接已断开')
  }
  conn.onerror = (err) => {
    const code = err && err.code !== undefined ? err.code : ''
    setStatus('网桥连接异常' + (code !== '' ? '(' + code + ')' : ''))
  }

  // 检查当前连接状态，就绪后再握手，避免刚启动就报发送失败
  if (typeof conn.getReadyState === 'function') {
    conn.getReadyState({
      success: (res) => {
        if (res && res.status === 1) {
          setStatus('网桥已就绪，握手中...')
          sendHandshake(0)
        } else {
          setStatus('等待网桥连接(' + (res ? res.status : '?') + ')')
        }
      },
      fail: (data, code) => {
        setStatus('状态未知(' + code + ')')
      }
    })
  } else {
    setTimeout(() => sendHandshake(0), 500)
  }

  return {
    fetch(url, options) {
      const opts = options || {}
      const id = String(reqCounter++)
      const timeoutMs = opts.timeout || 10000
      return new Promise((resolve, reject) => {
        const timer = setTimeout(() => {
          if (pending[id]) {
            delete pending[id]
            reject(new Error('请求超时'))
          }
        }, timeoutMs)

        pending[id] = {
          resolve,
          reject,
          timer,
          status: 0,
          ok: false,
          total: 0,
          chunks: {},
          ackedUpto: 0
        }

        sendJson({
          tag: 'fetch',
          id: id,
          url: url,
          options: {
            method: opts.method || 'GET',
            headers: opts.headers || {},
            body: opts.body || '',
            raw: false,
            stream: false,
            fixedChunks: true,
            followRedirects: true
          }
        }, (err) => {
          if (pending[id]) {
            clearTimeout(pending[id].timer)
            delete pending[id]
          }
          reject(err)
        })
      })
    },
    handshake() {
      sendHandshake(0)
    }
  }
}
