// 在 Termux 中填入你的 iStoreOS OpenClash 地址与 Dashboard Secret
export default {
  baseUrl: 'http://192.168.1.156:9090',
  secret: 'C5ZyCWGl',
  // 预设常用策略组（避免一次性拉取 1400+ 节点的全量 /proxies，保证手环秒开）
  groups: [
    '🚀 节点选择',
    'GLOBAL',
    '🤖 AI平台',
    'YouTube',
    'Netflix',
    'Disney+',
    'Telegram',
    'GitHub'
  ]
}
