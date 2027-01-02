# endpix - end Pixel editor

像素画与瓦片地图编辑器 **endpix** 的原生 Android 重写版。UI 使用 Kotlin + Jetpack Compose，画布/地图渲染与图像处理使用 C++20 / NEON / OpenGL ES 3.0，目标平台为 arm64-v8a Android（minSdk 26）。界面支持中文、English、Bahasa Indonesia、Русский。

> **仅限非商业使用，不收取费用。** 源码以 [PolyForm Noncommercial 1.0.0](LICENSE) 发布：个人学习、研究、爱好项目、教育/慈善/政府等非商业用途可免费使用，**禁止商业使用**。第三方组件与资源见 [NOTICE.md](NOTICE.md)。仓库已移除线上代理节点、第三方二进制和授权不明确的字体。

## 下载

- GitHub Releases：[最新版本](https://github.com/rtjmjs-a11y/endpix-native/releases/latest)
- 发布附件固定为单个 `endpix_native_latest.apk`，适用于 Android 8.0+ arm64 设备
- 也可以通过下方「构建」从源码自行编译

## 功能

### 像素画布

- 画笔 / 橡皮 / 油漆桶 / 形状 / 文字等工具；笔刷预设支持形状、硬度、间距、散射、长宽比、角度、流量
- 图层：正常、平铺、剪切蒙版、2.5D 叠层，支持透明度 / 混合模式 / 锁定 / 显隐 / 图层属性
- 选区：矩形 / 套索 / 魔棒、浮层移动、拉伸旋转、四角透视变形、裁剪 / 复制 / 粘贴 / 翻转、透明叠加
- 渐变：方形 / 圆形多方向渐变与实时预览
- 动画：多帧、时间轴、洋葱皮、播放、帧编辑与帧标签
- 过程回放：在项目画布内播放，支持步骤模式与轨迹模式
- 导出：PNG / WebP / GIF / PSD / 精灵表 / 逐帧 / 2.5D 叠层，带水印、实时预览与背景底色切换；支持 Base64 图像导入与导出
- 调色板：6–60 色、槽位编辑、预设导入导出、HSV 调色盘、取色器、两色混合
- 大画布：上限 16834×16834（受设备内存限制）
- 标签页、自动保存 / 快照恢复、缓存项目、模板、参考图、小地图、背景板、坐标标尺、灰度观看
- 外观与声明：调整设置 → 软件声明提供「应用图标切换」——默认图标 / 更轻量动漫场景「动漫魔女版」（侧脸朝右、手持画笔与地图、灰调浅色）通过系统 activity-alias 真实切换桌面与应用列表图标；任意自定义图像因 Android 限制仍以桌面快捷方式呈现；致谢名单显示制作者 ANE^3(析夜雨)、致谢赞助 cost、额外参考 Nottiled（原作者 WandsMire）与非贡献仅列名 屑路人（XLRmmp）

### 瓦片地图编辑器

- 独立地图标签页多开；原生 GLES3 实例化渲染、稀疏分块、EPM1 原子存写与强杀恢复
- 图层管理：增加 / 删除 / 移动 / 改名 / 透明度 / 显隐 / 锁定、图层属性模板；瓦片层不透明度实时生效
- 地图工具：画笔 / 橡皮 / 油漆桶 / 形状 / 框选（矩形、套索）/ 复制 / 裁剪 / 粘贴 / 触发器；支持 2 对称 / 4 对称与自定义角度绘制
- 选区操作面板：复制、裁剪、删除、取消、粘贴确认 / 取消；每张地图独立剪贴板与「上次裁剪」
- 触发器：对象层与多层触发区、标签 / 属性显示、选中脉冲与 8 手柄缩放；仅显示当前触发层的触发区
- 地块集：多图集页、源瓦片集分块总览、瓦片属性与追加瓦片、地块集自动元数据、地块集库、地块集合并与组装块
- Base64 地块：支持从 `.tmx` 地图文件导入 Base64 地块；地块集总览中可进入画布编辑，完成后写回图像/Base64 代码并刷新地图
- 地图导入：Rusted Warfare APK 内置 TMX（多图集拼合 / trans 键控 / 多图层）、LDtk 项目、单个 TMX / ZIP / 文件夹 / APK；优先加载 TMX，缺少 `_map.png` 时实时渲染轻量预览
- 地图导出：导出面板可勾选 `.emap` / 自包含 `.tmx` / RW 风格 `_map.png` 小地图（队伍基地编号标记），多选时打包 ZIP
- 平铺化 / 组装块工作区：13 块自动平铺衔接（中间地块、外八、内四）、平铺衔接对象、AUTO 标记、地形生成（RTS 地形 / 水域比例 / 种子）
- 辅助功能：Ground 未满区域统计与聚焦闪烁、地图小地图 / 参考图 / 背景板 / 标尺 / 棋盘格 / 网格线 / 地图边界、地图缩放平移与竖屏锁
- 撤销 / 重做针对地图工具步骤与触发器操作，图层切换等非绘制操作不进入撤销历史

### 内置工具

- 可选网络与阅读工具：内置浏览器（广告过滤）、PDF、翻译、代理面板（可选 Xray 内核）、蓝奏云直链、Pinterest 登录助手
- SAM 复古语音合成（本地离线音素语音）
- 应用内更新检查：发现新版本时在不打扰编辑的前提下提示，支持断点续传下载与安装；也可完全关闭自动检查

## 工程结构

```
app/src/main/java/com/endpix/nativeapp/
  MainActivity.kt          SurfaceView + 触摸路由 + JNI + 偏好持久化
  ui/                      Compose UI（画布、地图编辑器、面板、对话框、回放、导入导出等）
  audio/                   音频相关 Kotlin 代码
app/src/main/cpp/
  canvas/                  稀疏 tile 画布、mip、裁剪 / 移动 / 撤销记录
  raster/                  NEON 混合、笔刷 stamp、洪水填充、蒙版合成
  display/                 EGL + AHardwareBuffer + GLES3 主渲染
  engine/                  渲染线程、输入队列、选区、导出、回放、JNI 桥
  map/                     瓦片地图文档、稀疏分块、GLES3 地图渲染、EPM 存取
  sam/                     SAM 复古语音合成（C）
  bench/                   画布 / 魔棒基准
app/src/main/assets/       默认设置、模板、字体与可选资源配置
```

## 构建

环境：

- JDK 17+
- Android SDK Platform 36 / Build-Tools 36.0.0
- Android NDK 27.2.12479018
- CMake 3.22.1
- Gradle Wrapper 8.13（仓库自带）

```bash
git clone https://github.com/rtjmjs-a11y/endpix-native.git
cd endpix-native

# 创建 local.properties，写入本机 SDK 路径（不要提交）
# sdk.dir=C:/Users/you/AppData/Local/Android/Sdk

./gradlew assembleDebug
# APK: app/build/outputs/apk/debug/app-debug.apk
```

只构建 `arm64-v8a`。真机或支持 arm64 的模拟器均可运行。

构建 release 需要自行准备签名文件并在仓库根目录放置 `keystore.properties`（含 `storeFile`、`storePassword`、`keyAlias`、`keyPassword`，均不要提交）：

```bash
./gradlew assembleRelease
# APK: app/build/outputs/apk/release/app-release.apk
```

## 可选资源（不随仓库分发）

以下文件因凭据、体积或授权原因未提交，缺失时应用会降级运行：

| 文件 | 用途 | 说明 |
| --- | --- | --- |
| `app/src/main/jniLibs/arm64-v8a/libxray.so` | 代理内核 | Xray-core，MPL-2.0；需自行编译或获取，重命名为 `libxray.so` |
| `app/src/main/assets/default_proxy_good.txt` | 默认代理节点 | 含真实节点凭据，未提交；缺失时代理面板为空 |
| `app/src/main/assets/default_proxy_auto_sources.txt` | 代理订阅源 | 未提交，可自行添加公开订阅 |
| `app/src/main/assets/adhosts.txt` | 浏览器广告域名表 | 未提交，缺失时不启用内置规则 |
| `app/src/main/assets/fonts/DingMao9.ttf` 等 | 三套像素字体 | 授权不明确，未提交；缺失时文字工具回退系统字体 |

`fonts/ArkPixel12.otf` 以 SIL Open Font License 1.1 分发，已包含。

## 隐私与网络

- 仓库不包含任何 API Key、代理节点密码、签名证书或账号凭据。
- 应用内的浏览器、代理、Pinterest 登录助手、更新检查等功能会产生网络访问；请自行确认所在地区法律与第三方服务条款。
- 应用不上传画布或地图内容；录制、缓存和导出默认写入应用私有目录或用户选择的文件。

## 贡献

见 [CONTRIBUTING.md](CONTRIBUTING.md)。提交前请确认没有把 `local.properties`、keystore、代理节点或 API Key 带进 diff。

## 许可证

代码以 [PolyForm Noncommercial 1.0.0](LICENSE) 发布：允许个人学习、研究、实验、爱好项目，以及教育、慈善、公共研究、公共安全/健康、环保和政府机构等非商业用途；**不允许商业使用**。第三方组件与资源的许可证见 [NOTICE.md](NOTICE.md)。

> 由于禁止商业使用，本仓库属于 **source-available（源码公开）**，不是 OSI 定义的开源许可证。
