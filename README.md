# MiniT-Plus

MiniT-Plus 是 **CyberBrick Mini T（遥控迷你坦克）** 的非官方软件改进套件。原作者 **DDWMAKER** 设计了这辆能转动炮塔、发射飞盘的 3D 打印履带车。我们给它加上了 Android 手机遥控和三种驾驶模式，保留了原有的实体遥控功能。

**MakerWorld 原版模型**　[中国站 · CyberBrick Mini T（遥控迷你坦克）](https://makerworld.com.cn/zh/models/1523135) · [国际站 · CyberBrick Mini T (Remote-Controlled Mini Tank)](https://makerworld.com/en/models/1734120-cyberbrick-mini-t-remote-controlled-mini-tank) · [拓竹官方实车演示](https://www.youtube.com/watch?v=szuWZm312Fo)

还没做车？先去原作页面下载打印文件、查看装配说明和原版遥控配置。已经装好车？按下表选择改装方式。安装 TP1 增强模块后，手机还能控制炮塔和飞盘发射，并接收车端回执。

![Mini T 遥控器分控模式](docs/controller.png)

## 先看你的车装了什么

| 当前状态 | 怎么开始 |
| --- | --- |
| 之前已安装 Mini T 跟随用的 USB V7RC 车端 | 退出跟随 APP，连接原热点，直接用手机驾驶。需要炮塔和发射时再升级 TP1 |
| 原厂 Mini T，只有实体遥控器 | 先备份并按[车端安装指南](receiver/README.md)生成、安装 TP1 或 V7RC。仅安装 APK 无法直接和原厂接收板配对 |
| 只想改实体遥控器 | 用[三档配置生成器](receiver/README.md#实体遥控器三档驾驶)转换自己的 Mini T 原版 JSON，无需安装手机遥控模块 |
| 手边没有车 | 打开 APP 即可离线试控和编辑 |

本项目保留 CyberBrick 底层固件。车端改动在 MicroPython 应用层，仓库提供入口补丁生成器及完整扩展源码。手机通过 Wi-Fi 发送 UDP，默认目标为 `192.168.4.1:6188`。无需改热点名。TP1 已完成软件测试，仍需实车验证。跟随 APP 是独立项目，本仓库包含它使用的车端程序。

## 手机遥控

1. 先取出飞盘，架空履带，确保炮塔四周留空。关闭跟随 APP 和实体遥控器，只保留一个手机控制端。
2. 打开「Mini T 遥控」，点「连接 Wi-Fi」，选车端专用热点并保留无互联网的连接。初次安装默认使用「Mini T 增强 · TP1 自动识别」。升级会保留之前手动选择的协议，通过右上角设置里的「车端连接」切换。
3. 在设置中核对动力上限和舵机角度。可导入本车 JSON 或 `rc_config`，按已有配置读取炮塔速度、按下和释放角度以及初始驾驶方式。手机不会执行 CODE 或写入车端。默认按下 150°、释放 86°，请以实际机构的校准值为准。
4. 点「开启遥控」，摇杆从中心起手，松开回中。先低速核实方向，再测试实体接管和断流停车。急停、进入设置或编辑、切后台和失焦都会结束手机控制。

| 驾驶模式 | 左摇杆 | 右摇杆 |
| --- | --- | --- |
| 单摇杆 | 前后和转向 | 停用 |
| 分控 | 前进、后退 | 左转、右转 |
| 双履带 | 左履带 | 右履带 |

左肩控制飞盘发射，右肩控制炮塔旋转。TP1 会回报肩键是否可用，实体遥控器在线时锁定手机肩键。顶部显示手机电量、手机测得的 Wi-Fi 信号和连接状态。车端电压和电量均不显示。

- **Wi-Fi 就绪**表示网络匹配。**车端已确认**表示收到回执，实际动作仍需观察。
- **V7RC · 仅履带**表示手机单向发包，无法确认车端是否收到。启动探测未得到 TP1 回执会进入此模式。增强会话建立后丢失回执会停控。
- 协议没有独立的身份认证，仅限私人加密热点。保留物理断电手段。软件急停无法撤销实体遥控器或独立脚本的动作。

## 编辑与兼容

![Mini T 编辑界面](docs/editor.png)

点右上角「编辑」可改名、隐藏肩键、调节摇杆尺寸，左右拖动可交换摇杆或肩键。默认摇杆说明随模式变化，自定义名称优先。保存后配置留在本机。

保留旧版 V7RC 四通道和实验性 CB1 十通道选项，供已安装相应接收程序的用户使用。随附的 Mini T V7RC 仅驱动履带。CB1 与 TP1 需要不同的车端入口，不能同时安装。详见[车端程序、协议与回退](receiver/README.md)。

## 构建与验证

Android 9 及以上。开发环境使用 JDK 17 或兼容新版本、Android SDK Platform 37、Build Tools 36.0.0，设置 ANDROID_HOME。车端生成器只依赖 Python 3.9+ 标准库。

```sh
./gradlew assembleDebug assembleDebugAndroidTest
python -m unittest discover -s tests -v
```

Windows 使用 `gradlew.bat`。调试包位于 `build/outputs/apk/debug/MiniT-Plus-debug.apk`。保留应用 ID `io.github.treadpad`，同签名可覆盖安装。

[测试记录与复现方法](docs/verification.md) · [车端源码](receiver/) · [三档配置生成器](receiver/three_modes.py)
