# Mod Hot Reload

在不退出游戏进程的情况下重新加载 Mindustry 的全部 Mod。主菜单的「模组」对话框和本地单人游戏的暂停菜单里都有一个「重载全部 Mod」按钮；在游戏内重载前会先保存当前状态，重载完成后自动读档回到地图。

> 这是实验性功能。它通过替换整个游戏类加载器来重建 `mindustry.*` 的静态状态，依赖未公开的游戏内部实现，游戏版本升级后可能需要调整。

## 功能概览

- **主菜单重载**：在「模组」对话框点按钮即可重新扫描 `mods/`，包括启用/禁用的变化。
- **游戏内重载**：本地单人游戏中按 ESC 打开暂停菜单，点位于「保存退出」上方的「重载全部 Mod」。重载完成后自动恢复地图、玩家位置和相机缩放。
- **存档恢复**：星球战役恢复当前 sector 和玩家坐标；普通地图恢复完整地图状态、玩家坐标、单位和建筑。
- **重载画面**：显示实时进度、当前加载步骤和实时日志；游戏内保存/恢复期间也保持显示，直到地图恢复完成才移除。
- **仍是纯客户端 Mod**：`mod.hjson` 设置了 `hidden: true`，不会触发服务器的 Mod 同步检查；因此也不注册新内容。

## 使用

### 主菜单

在 Mods 对话框底部点击「重载全部 Mod」。重载后会回到主菜单，新实例重新加载所有 Mod。

在 Mods 对话框里切换 Mod 启用状态后关闭对话框，也会直接走进程内重载，而不是原版的退出提示。新导入的 Mod 如果仍有缺失依赖，会继续交给原版的依赖检查/下载流程。

### 本地单人游戏

按 ESC 打开暂停菜单，在「保存退出」上方点击「重载全部 Mod」。适用于：

- 普通单独地图；
- 星球战役的当前 sector。

限制：

- 只支持**本地单人游戏**；`net.active()` 为真、多人服务器或编辑器里不会显示该按钮，手动触发也会被拒绝。
- 不保留星球界面、暂停菜单、其他对话框等纯 UI 状态；重载后会直接回到保存时的地图/sector。
- 仅支持**桌面版**，依赖 `SdlApplication` 和 `DesktopLauncher`。

存档恢复细节：

- 普通地图：重载前用原版 `SaveIO` 写到 `tmp/hotreload-resume.msav`，重载后自动加载。地图状态、玩家坐标、单位和建筑都来自游戏原生存档。
- 战役 sector：重载前用原版 `saveSector` 保存当前 sector，重载后按星球名和 sector id 定位并调用 `playSector`。
- 相机缩放：读取 `Vars.renderer.getScale()` 保存，地图恢复完成后用 `setScale()` 写回。
- 单独地图的恢复存档不会出现在「载入游戏」列表里；继续玩时原版的自动存档仍会写入这个临时槽。需要长期保留请手动存档。

## 原理简述

这是“假重启”，不是原生卸载 Mod：

1. 触发 `DisposeEvent`，调用旧游戏模块和 Mod 的 `ApplicationListener.dispose()`。
2. 关闭旧 Mod 的 `URLClassLoader`，释放 `Core.assets`、`Core.atlas`、`Core.batch` 等资源。
3. 清理共享的 Arc 状态：事件、`Time`、`Timer`、输入处理器、待执行的 `Core.app.post` 任务。
4. 创建 child-first 的 `GameClassLoader`，重新加载 `mindustry.*`（以及 MindustryX 单 jar 桌面版的 `mindustryX.*`）；共享层（`arc.*`、Steam、JDK、Rhino 等）沿用旧实例实际使用的父类加载器。
5. 构造新的 `DesktopLauncher`，重新走原版的 `ClientLauncher` 启动流程：扫描 Mod、读取设置、加载内容、初始化 UI。
6. 旧实例的静态引用在切换后清空，避免旧 Content/UI 被永久持有。
7. 给 `Core.app` 安装动态代理，按类加载器过滤旧世代的 `post()` 回调，并清掉待执行和当前批次中的旧任务。
8. 释放旧 Rhino 引擎、更新线程上下文类加载器，使 JS Mod 能从磁盘重新执行并解析到新游戏类。
9. 在构造新 launcher 前换上新世代的 `JsonIO.json`，避免新实例从 `Core.settings` 反序列化 `player-data` 等数据时得到旧类对象。

`Core.settings` 会在新实例加载设置时重新从磁盘读取，所以重载前会先 `forceSave()`；写 sector 元数据会修改设置，因此必须在 `saveSector` 之后保存。

## 兼容性

- **Mindustry**：当前主要验证版本是 **160.8** 桌面版；`mod.hjson` 的 `minGameVersion` 目前仍为 160.7。
- **Steam**：保留旧 Steam 会话，跳过新 launcher 的 `SteamAPI.restartAppIfNecessary()`，再用 `initSteam` 挂回新实例。160.8 实机确认过基础重载。
- **MindustryX**：只处理了单 jar 桌面版的启动崩溃兼容，`mindustry.*` 与 `mindustryX.*` 会一起重新加载。MindustryX Loader 版不支持；MindustryX 自身功能在重载后是否完全正常未做完整验证。
- **JS Mod**：脚本会在新实例中重新执行；没有单独验证脚本注册内容或贴图替换。
- **输入**：重载后保留 `KeyboardDevice`，否则世界内移动/点击/建造会失效。

## 已知限制

- 依赖游戏内部实现（`SdlApplication.listeners`、`DesktopLauncher`、`ClientLauncher` 等），版本升级后必须重新测试。
- 只过滤 `Core.app.post()` 路径；旧 Mod 如果通过 `Time.run`/`Timer` 在重载后继续投递任务，仍可能残留。
- Mod 自己创建的非守护线程、native 库、JVM shutdown hook，或没有在 `dispose()`/`DisposeEvent` 中清理的资源可能残留。
- 重载画面依赖 `sprites/logo.png` 和 `fonts/font.woff`；如果未来版本改路径导致画面创建失败，会退回游戏原本的加载画面。
- 未验证：真实 Steam 会话里的游戏内地图/sector 恢复、多人/服务器和编辑器路径、带缺失依赖的 Mod 导入/下载流程、不同操作系统、贴图实际替换。
- 自动测试里的按钮点击是程序化 `Element.fireClick()`，没有做真实鼠标点击验证。

## 构建

需要 JDK 17+（源码按 Java 8 兼容写，编译产物 major version 52）。构建脚本首次会下载 160.7 的 `dependencies.jar` 并解出 class 到 `cache/mindustry-classes/`。

```bash
./scripts/build.sh
```

产物：

```text
build/mod-hot-reload.jar
```

把 jar 放进 Mindustry 的 `mods/` 目录并启用即可。

## 发布

仓库带有 `.github/workflows/release.yml`，需要手动触发：

```bash
gh workflow run release.yml -f game_version=160.8
```

流程会构建 `build/mod-hot-reload.jar`，然后按 `mod.hjson` 里的 `version` 创建同名 tag 的 GitHub Release，标题为 `Mod Hot Reload <version> [v<game_version>]`。正式发布前记得先递增 `mod.hjson` 的 `version`；否则浏览器更新检查不会认为有新版本。

## 测试

Mod 内置调试参数：

```text
-Dhotreload.autotest=1
```

第一次进入主菜单后会自动重载一次，新实例启动后记录日志并退出。

```text
-Dhotreload.overlay.hold=5000
```

把“重载完成 100%”画面的停留时间延长到 5 秒，方便截图/调试。

测试辅助 Mod 位于 `test/`，可用以下脚本构建：

```bash
./scripts/build-testmods.sh
./scripts/build-testwrapper.sh
```

- `test/testgame/`：游戏内保存/恢复自动测试。把主 Mod 和 `hotreload-testgame.jar` 放进测试数据目录的 `mods/`，启动时加 `-Dhotreload.testgame.mode=map` 或 `-Dhotreload.testgame.mode=sector`。测试会自动进入地图、设置测试标记、从暂停菜单点击重载，并在恢复后校验状态。
- `test/testbutton/`、`test/testtoggle/`、`test/testjs/` 等：主菜单按钮、启用/禁用、脚本等重载回归测试。
- 测试辅助 Mod 不会打进交付 jar。

## 已验证

当前主要验证环境：Linux + Xvfb + 软件 OpenGL（llvmpipe），隔离 `XDG_DATA_HOME`，Mindustry **160.8**。

- 主菜单和暂停菜单的按钮都能完成重载；重载后按钮仍存在并可再次触发。
- 连续多次重载成功，旧 Mod 收到 `DisposeEvent`，新实例重新扫描 `mods/`。
- 模组对话框切换 Mod 启用状态后关闭会触发进程内重载；Mod 列表显示正常。
- 输入处理器列表在重载前后一致，`KeyboardDevice`、`Scene`、`InputHandler` 保留。
- JS Mod 脚本在重载后重新执行，`ClientLoadEvent` 静态计数重新开始。
- 旧后台线程的 `Core.app.post` 回调以及同一批旧任务会被丢弃。
- 普通地图从暂停菜单重载后恢复：地图名、波次、放置的 router、玩家坐标、相机缩放都正确。
- 战役 sector（Serpulo / groundZero，sector 170）重载后恢复：sector、波次、router、玩家坐标、相机缩放都正确。
- 游戏内恢复期间 `ReloadOverlay` 保持在最上层，地图恢复完成后自动移除。
- Steam 160.8 上基础重载曾经实机确认；模拟 Steam 构建验证过不会再次走退出路径。
- Steam 分发版把游戏类放在独立 `URLClassLoader` 的测试环境里，修复共享层父加载器后可正常重载。
- MindustryX 2026.12.X39 单 jar 桌面版：重载后不再因 `InternalMods` 的 `Vars.modDirectory` 空指针崩溃。
- 设置中存在 `player-data` 时（用临时测试 Mod 写入 `PlayerInfo`）：Mindustry 160.8 和 MindustryX X39 都能完成重载，不再出现新旧 `Administration$PlayerInfo` 的 `ClassCastException`。

完整测试记录和测试 Mod 的断言可在仓库的 `test/` 与提交历史中查看。

## 作者与致谢

- **作者**：DeepSeek x yancat
- **需求、功能设计、实现思路和测试方向**：yan-cat
- **代码实现**：DeepSeek
- 这个项目的想法由 yan-cat 提出，全部代码由 DeepSeek 按照这些思路编写。
