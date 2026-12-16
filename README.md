# 安账（anzhang）

安账是一款 Android 消费记账应用。你可以手动记录支出，也可以授权应用读取微信支付和支付宝的付款通知，自动生成账单。账单默认保存在手机的 SQLite 数据库里，离线也能记账。

## 界面截图

<p align="center">
  <a href="docs/screenshots/home.jpg"><img src="docs/screenshots/home.jpg" width="170" alt="账单首页" /></a>
  <a href="docs/screenshots/trends.jpg"><img src="docs/screenshots/trends.jpg" width="170" alt="消费趋势" /></a>
  <a href="docs/screenshots/appearance.jpg"><img src="docs/screenshots/appearance.jpg" width="170" alt="外观与图片" /></a>
  <a href="docs/screenshots/database.jpg"><img src="docs/screenshots/database.jpg" width="170" alt="数据连接" /></a>
</p>

## 下载源码

```bash
git clone https://github.com/LoveAiOhto/anzhang.git
cd anzhang
```

## 本地运行

### 预览 Vue 界面

安装 Node.js 20.19 或更高的 20.x 版本，或者 Node.js 22.12 及以上版本。在项目根目录执行下列命令。

```bash
cd app/web
npm ci
npm run dev
```

在浏览器打开 `http://127.0.0.1:5173`。预览使用示例账单。

### 构建并安装 APK

本地打包需要 JDK 17、Maven 3.9、上述版本的 Node.js，以及 Android SDK Platform 35 和 Build Tools 34.0.0。使用 SDK 命令行工具即可，Android Studio 和模拟器可省略。

将 `JAVA_HOME` 指向 JDK 目录，`ANDROID_HOME` 指向 SDK 目录，然后在项目根目录执行。

```bash
mvn -pl app -am package
```

使用 IDEA 时，导入根目录的 `pom.xml` 后执行同一条 Maven 命令。构建会将 Vue 界面打包进 `app/target/anzuo.apk`，可将 APK 传到 Android 8.0 及以上版本的手机直接安装。

也可以开启手机的 USB 调试，连接电脑后使用 Android SDK Platform Tools 提供的 `adb` 安装。

```bash
adb install -r app/target/anzuo.apk
```

要开启付款通知记账，请在 **设置 → 提醒与限额 → 管理通知访问** 中授权 **安账 · 支付通知监听**。

## 目录结构

| 路径 | 内容 |
| --- | --- |
| [app/](app/) | Android 应用源码和 APK 构建配置 |
| [app/web/](app/web/) | Vue 3 界面，使用 Vant 和 ECharts |
| [backend/](backend/) | Spring Boot 账单同步服务 |
| [api/](api/) | 同步接口的 OpenAPI 定义 |
| [postman/](postman/) | 同步接口的调试请求 |
| [docs/screenshots/](docs/screenshots/) | README 界面截图 |

## 许可证

安账采用 MIT 许可证。个人和商业用途均可免费使用、修改和分发。软件副本或实质性部分须保留原版权声明和 MIT 许可证文本，版权声明中注明了作者和原仓库地址。 [许可证全文](LICENSE)

第三方依赖适用各自的许可证。
