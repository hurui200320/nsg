# NSG 安卓

[English](README.md) | 中文

把你的安卓手机变成尼康 Z 相机的蓝牙 GPS 定位源，拍出来的照片会自动带上地理坐标。它会在后台安静运行，并可与 SnapBridge 共存——切换使用时无需删除任何配对记录。

## 功能

- 搜索并配对新相机，或连接已保存的相机（支持设置启动时自动连接的默认相机）。
- 自动接管相机已有的 SnapBridge 配对记录，在本应用与 SnapBridge 之间切换无需删除配对。
- 持续把 GPS 和网络定位写入相机，在后台保持连接，并在相机重新开机或回到范围内时自动重连。
- 主界面提供事件日志，方便查看连接与匹配进度。
- 跟随系统语言：中文系统显示中文，其他语言显示英文。

## 安装

从 [Releases](https://github.com/hurui200320/nsg/releases) 下载 `nsg.apk` 安装。

第一次打开时，请按提示授予以下权限：

- **位置权限**：用于获取 GPS 坐标。
- **蓝牙权限**：用于连接相机。
- **通知权限**：用于保持后台连接不被系统终止。
- **电池优化豁免**：如果手机系统对后台管理较严格（尤其是部分国产 ROM），请同时将本应用加入自启动和后台白名单。

## 配对相机

### 相机已经和 SnapBridge 配对过

这是最常见的情况。

1. 打开应用，点击「配对新相机」。
2. 在列表中选择你的相机。
3. 应用会自动匹配相机里已有的 SnapBridge 配对记录，进度会显示在日志区。
4. 完成后会自动连接，状态变为「就绪」。

*注：如果清除过 SnapBridge 的数据或重新安装了它，原有的固定设备标识将会失效。此时无需删除任何配对记录，直接点击「配对新相机」重新连接一次，应用会自动完成重新匹配。*

### 全新配对

点击「配对新相机」，选择你的相机，然后在手机弹出的蓝牙配对提示中确认即可。

## 日常使用

状态变为「就绪」后，相机屏幕会显示 GPS 图标或坐标，此时拍摄的照片 EXIF 中就会带有位置信息。

连接成功后，你可以直接切换到其他应用或锁屏。应用会在后台持续更新位置，并在相机重新可用时自动重连。

## 高级设置

点击右上角菜单进入「高级设置」，一般无需改动。

- **相机端设备名**：相机上显示的控制器名称，默认按 SnapBridge 格式自动生成。
- **固定设备标识**：完整的 16 位十六进制 SnapBridge 设备标识，自动匹配成功后会自行填入。

## 已知问题

- **Android 17 / 三星扫描失败**：Android 17 更新了蓝牙配对机制，由于手头没有 Android 17 设备，目前无法进行真机测试，但软件已经做了理论性适配。部分升级到 Android 17 / One UI 9 的三星设备可能出现扫描注册失败（`扫描失败: 2`），且往往与 SnapBridge 同时受影响；遇到时可点击应用内的「打开蓝牙设置」按钮关闭再开启蓝牙，或重启手机以恢复。欢迎 Android 17 用户通过 GitHub issue（附 `adb logcat` 日志）反馈实际表现。
- **相机屏幕坐标显示异常**：尼康相机屏幕有时会将小数分钟显示错（例如将 `51.002'` 显示成 `51.2'`）。这只是相机固件的显示问题，写入照片 EXIF 的坐标是正确的。
- **部分系统后台限制**：部分国产 ROM 对后台进程清理非常积极，需要同时开启电池优化豁免与自启动白名单才能稳定保活。

## 兼容性与当前版本

- **当前版本**：1.0.3
- **相机支持**：已在尼康 Z7 II 上实测；理论上支持所有具备 SnapBridge 蓝牙 smart-device 模式的相机（Z 卡口微单及部分带蓝牙的末代单反）。不支持仅限 Wi-Fi 连接的机型。
- **手机要求**：最低 Android 7.0（API 24）。已在华为 Mate 40 Pro 和华为 MatePad Pro 10.8 上实测。

## 构建与项目信息

本地 release 默认不签名，干净仓库无需 keystore 即可直接构建：

```bash
cd android
./gradlew assembleRelease
```

产物为 `app/build/outputs/apk/release/app-release-unsigned.apk`。

推送 `v*` tag 时，release 工作流会自动构建、签名、校验并发布签名后的 `nsg.apk`。工作流需要以下仓库 secrets：

| Secret | 含义 |
| --- | --- |
| `KEYSTORE_BASE64` | release keystore 的 Base64 |
| `KEYSTORE_PASSWORD` | keystore 密码 |
| `KEY_ALIAS` | key 别名 |
| `KEY_PASSWORD` | key 密码 |

本应用是 [hurui200320/nsg](https://github.com/hurui200320/nsg) 的安卓实现。SnapBridge 配对协议基于 [gkoh/furble](https://github.com/gkoh/furble) 的逆向成果，设备标识恢复算法见 [snapbridge-id-extractor](https://github.com/HowenXu/snapbridge-id-extractor)。

项目整体协议以仓库根目录为准，贡献者名单见 [CONTRIBUTORS.md](../CONTRIBUTORS.md)。
