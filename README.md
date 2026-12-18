# 小米手环 11 NFC × OpenClash (GitHub Actions 纯手机云编译版)

无需电脑！把本目录内容上传到你的 GitHub 仓库后，云端会自动构建出可安装到手环的 **`.rpk`**。

## 纯安卓手机操作步骤

### 第一步：上传到 GitHub 并触发云端编译
1. 手机浏览器打开 [GitHub](https://github.com)，登录并新建一个**私有仓库**（例如 `openclash-band11`）。
2. 把解压后的所有文件（**务必包含隐藏目录 `.github/workflows/build-rpk.yml`**）上传到仓库根目录。
   - 如果手机文件管理器看不到 `.github`，也可以在 GitHub 网页点 **Add file → Create new file**，文件名直接输入 `.github/workflows/build-rpk.yml`，粘贴该文件内容提交即可。
3. 上传完成后，切到仓库顶部的 **Actions** 标签页，点 **Build Vela RPK** → 等待绿勾完成（或点 **Run workflow** 手动触发）。
4. 点进完成的运行记录，在底部 **Artifacts** 下载 **`openclash-band11-rpk`**（解压得到 `.rpk` 文件）。

### 第二步：手机直接安装到手环
1. 在安卓手机上安装 **AstroBox** 或 **表盘自定义工具**。
2. 同步手环的 AuthKey 后，直接选择刚才下载的 `.rpk` 推送安装到小米手环 11 NFC。

### 第三步：配置手机端中转与 OpenClash
- 因为小米手环 11 NFC 无 Wi-Fi 且不支持 `@system.fetch`，手环需要通过蓝牙 `interconnect` 与手机端中转通信。
- `android-bridge/` 中已包含直连 `http://192.168.1.156:9090` 的完整 Kotlin 核心代码（`OpenClashApiClient.kt` 与 `BandCommandHandler.kt`）及明文 HTTP 放行配置 `network_security_config.xml`。
- **注意**：安卓中转 APK 需要引入小米穿戴 **Interconnect Android SDK**（`.aar` 需从小米 IoT 开发者平台获取），且 **包名与签名证书必须与手环端 `.rpk` 保持一致**。
- 如果 OpenClash 开启了管理密钥，请在 `OpenClashApiClient(secret = "你的密钥")` 中填入。
