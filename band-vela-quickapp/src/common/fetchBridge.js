import interconnect from '@system.interconnect'

/**
 * 适配 AstroBox 官方「网桥 FetchBridge」(AstroBox-NG-Plugin-MiWear-InterconnectFetch)
 * v1.3.3：兼容 resp/response 嵌套响应结构、v3 分片头与累计 fetch-ack，
 *         并在遇到未知字段时直接显示顶层 key 便于秒级定位
 */
export function createFetchBridge(onStatus) {
  const conn = interconnect.instance()
  let reqCounter = 1
  const pending = {} // id -> { resolve, reject, timer, status, ok, total, chunks, ackedUpto, encoding }

  function setStatus(s) {
    if (onStatus) onStatus(s)
  }

  function decodeHexUtf8(hexStr) {
    try {
      const clean = String(hexStr).replace(/\s+/g, '')
      let pct = ''
      for (let i = 0; i + 1 < clean.length; i += 2) {
        pct += '%' + clean.substr(i, 2)
      }
      return decodeURIComponent(pct)
    } catch (e) {
      return hexStr
    }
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
        encodings: ['text', 'hex'],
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
    let finalBody = bodyText
    if (entry.encoding === 'hex' && typeof finalBody === 'string') {
      finalBody = decodeHexUtf8(finalBody)
    }
    entry.resolve({
      ok: entry.ok,
      status: entry.status,
      body: finalBody
    })
  }

  function pickNumber() {
    for (let i = 0; i < arguments.length; i++) {
      if (typeof arguments[i] === 'number') return arguments[i]
    }
    return undefined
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

    const id = String(msg.id !== undefined ? msg.id : '')
    const entry = pending[id]
    if (!entry) return

    // 2. fetch 响应（兼容 v1 单帧 与 v3 分片响应头，兼容 resp/response 嵌套）
    if (msg.tag === 'fetch') {
      const meta = (msg.resp && typeof msg.resp === 'object')
        ? msg.resp
        : ((msg.response && typeof msg.response === 'object') ? msg.response : msg)

      const status = pickNumber(meta.status, meta.statusCode, msg.status, msg.statusCode)
      const safeStatus = status !== undefined ? status : 0
      const ok = meta.ok !== undefined
        ? Boolean(meta.ok)
        : (msg.ok !== undefined ? Boolean(msg.ok) : (safeStatus >= 200 && safeStatus < 300))

      const total = pickNumber(
        meta.total, meta.totalChunks, meta.chunks,
        msg.total, msg.totalChunks, msg.chunks
      ) || 0

      const encoding = meta.bodyEncoding || msg.bodyEncoding || 'text'
      entry.encoding = encoding

      const rawBody = meta.body !== undefined
        ? meta.body
        : (meta.data !== undefined ? meta.data : (msg.body !== undefined ? msg.body : msg.data))
      const hasBody = rawBody !== undefined && rawBody !== null && rawBody !== ''

      const isChunked = total > 0 ||
        meta.chunked === true ||
        msg.chunked === true ||
        meta.mode === 'chunk' ||
        msg.mode === 'chunk'

      if (isChunked && !hasBody) {
        entry.status = safeStatus
        entry.ok = ok
        entry.total = total
        entry.chunks = {}
        entry.ackedUpto = 0
        setStatus('接收分片 ' + (total > 0 ? '0/' + total : '...'))
        return
      }

      // 诊断兜底：如果既没拿到 status 也没拿到 body，直接打印收到消息的字段名
      if (safeStatus === 0 && !hasBody) {
        const k = Object.keys(msg).join(',')
        const mk = (meta !== msg) ? ' r:' + Object.keys(meta).join(',') : ''
        setStatus('未知回包 ' + k + mk)
        clearTimeout(entry.timer)
        delete pending[id]
        entry.resolve({ ok: false, status: 0, body: '' })
        return
      }

      entry.status = safeStatus
      entry.ok = ok
      const bodyText = rawBody !== undefined && rawBody !== null
        ? (typeof rawBody === 'string' ? rawBody : JSON.stringify(rawBody))
        : ''
      finishPending(id, bodyText)
      return
    }

    // 3. v3 分片数据帧 + 累计 ACK（重复帧也必须回 ACK 防死锁）
    if (msg.tag === 'fetch-chunk') {
      const seq = pickNumber(msg.seq, msg.index, msg.chunkIndex) || 0
      const chunkTotal = pickNumber(msg.total, msg.totalChunks) || 0
      if (chunkTotal > 0) {
        entry.total = chunkTotal
      }
      const chunkData = msg.data !== undefined
        ? msg.data
        : (msg.chunk !== undefined ? msg.chunk : msg.body)
      if (chunkData !== undefined) {
        entry.chunks[seq] = String(chunkData)
      }
      const ack = computeAck(entry)
      sendJson({
        tag: 'fetch-ack',
        id: id,
        ack: ack
      })
      if (entry.total > 0) {
        setStatus('接收分片 ' + ack + '/' + entry.total)
      }
      if ((entry.total > 0 && ack >= entry.total) || msg.final === true || msg.done === true) {
        const count = entry.total > 0 ? entry.total : ack
        let joined = ''
        for (let i = 0; i < count; i++) {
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
          ackedUpto: 0,
          encoding: 'text'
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
