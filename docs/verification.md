# Mini T 遥控 0.4.1 验证记录

2026-12-18，在隔离的 Android 9 x86_64 模拟器上测试。调试 APK 的 v2 签名验证通过，证书与 0.4.0 一致。

GitHub Releases 中的 `MiniT-Remote-0.4.1.apk` 由 `assembleRelease` 构建，已关闭调试，使用独立发布证书。发布包通过了签名、对齐检查和 Android 9 模拟器安装启动测试。以下仪器测试使用调试构建。

- Android 仪器测试最终通过 614 项断言。回环收包次数会影响总数。测试覆盖三种驾驶方式、俯仰方向反转、松手停止、旧布局名称迁移和保存、四档信号边界及未连接状态。
- UDP 回环测试覆盖车端正常响应、启动时无回执、运行中失去回执和界面停止更新。未收到启动回执时只发送中立指令，随后断开。
- 在模拟器中保存 0.4.0 的默认布局，再覆盖安装新版，核对炮塔标签、连接设置及编辑界面。信号颜色使用模拟读数验证。
- 18 组 Python 测试通过，覆盖三档转换、增强模块生成、重复安装检查、通信握手、肩键控制、实体接管、断流停车及实验性十通道桥接。另用本地原车入口验证安装文件生成。
- 未写入接收板或进行实车测试。俯仰方向与行程、实体遥控器共存、实际信号强度和断流停车仍需在本车验证。

## 复现

按[构建说明](../README.md#构建与验证)生成应用和测试包。在仅启动一台模拟器时运行以下命令。

```sh
adb -e install -r build/outputs/apk/debug/MiniT-Plus-debug.apk
adb -e install -t -r build/outputs/apk/androidTest/debug/MiniT-Plus-debug-androidTest.apk
adb -e shell am instrument -w io.github.treadpad.test/io.github.treadpad.PadTests
python -m unittest discover -s tests -v
```

应用和测试 APK 必须使用相同签名。可选的本机配置样本在 `build/fixtures/`，本轮未使用。不要分发含私人样本的测试 APK。
