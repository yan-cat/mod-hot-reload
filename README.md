# Mod Hot Reload

在 Mindustry 主菜单的「模组」对话框和**本地单人游戏的暂停菜单**里增加一个 **重载全部 Mod** 按钮，点击后在**不退出游戏进程**的情况下重新加载全部 Mod。游戏内重载会先保存当前地图状态，重载完成后自动读档并回到地图。

> 这是实验性功能。它通过替换整个游戏类加载器来重建 `mindustry.*` 的静态状态，属于底层技巧；依赖未公开内部实现，游戏升级后可能需要调整。

这是纯客户端 Mod：`mod.hjson` 里设置了 `hidden: true`，不会参与服务器的 Mod 同步检查，进入多人服务器时不会因为这个 Mod 提示模组不同步。代价是 Mod 列表会把它显示为多人兼容项，且 Mindustry 不会为 `hidden` Mod 加载 `loadContent()` 注册的新内容；本 Mod 只做客户端 UI/重载，不需要注册内容。

## 它做了什么

1. 触发 `DisposeEvent`，并调用游戏模块和 Mod 注册的 `ApplicationListener.dispose()`。
2. 关闭旧 Mod 的 `URLClassLoader`，释放旧 Mod 图标和 `Core.assets/Core.atlas/Core.batch`。
3. 清空共享 Arc 状态：事件监听、`Time` 队列、`Timer`、输入处理器和待执行的 `Core.app.post`。
4. 用一个 child-first 的 `GameClassLoader` 重新加载全部 `mindustry.*` 类；共享层（`arc.*`、`steamworks.*`、JDK、Rhino 等）以上一局游戏实际使用的类加载器为父加载器，而不是固定用 JVM 系统类加载器。然后把新实例挂回原来的 `SdlApplication`，重新走一遍 `ClientLauncher` 的正常启动流程（扫描 `mods/`、读取启用状态、加载内容、初始化 UI）。
5. 在新游戏实例上方绘制类似 Minecraft 的重载画面：顶部是游戏主菜单的 MINDUSTRY logo，下面是进度条、当前步骤文字和实时日志。进度百分比来自 `Core.assets.getProgress()`，当前步骤来自 `Core.assets.getCurrentLoading()` 的当前资源/阶段，不是按百分比阈值推断的；日志居中显示在步骤下方，最新日志在最上面、旧日志往下并逐行变淡。重载期间临时包一层 `Log.logger` 收集日志，结束时恢复原 logger；重载完成后停留约半秒再自动撤掉画面。
6. 旧游戏实例的静态引用会被清空，避免第一次重载时旧 `Content`/UI 被应用类加载器永久持有。
7. 替换模组对话框的关闭回调：启用/禁用 Mod 后关闭对话框会直接走进程内重载，不再显示退出提示或关闭游戏。新导入的 Mod 如果还有缺失依赖，仍交给原版的依赖检查/下载流程。
8. 给 `Core.app` 套一层代理，按类加载器过滤 `Core.app.post()` 回调：旧游戏/旧 Mod 的后台线程在重载后投递的任务会被丢弃，不会用已关闭的类加载器或已清空的旧静态字段运行。同时清掉重载前已排队和与重载回调同一批的旧任务。
9. 释放旧 Rhino 脚本引擎，并把主线程的上下文类加载器切到新游戏类加载器：JS Mod 脚本会重新从磁盘执行，并使用新实例的 `Vars`/`Content` 类。
10. 本地单人游戏内也可以从暂停菜单触发重载。星球战役用原版 `saveSector` 保存当前 sector，重载后按星球名和 sector id 自动 `playSector`；其他单独地图把完整存档写到临时目录的 `hotreload-resume.msav`，重载后自动加载该存档。这两种方式都使用游戏自己的存档格式，因此地图状态、玩家坐标、单位和建筑都会一起恢复；相机缩放等级会另外记录，并在新实例把地图恢复完成后用 `Renderer.setScale` 恢复，星球全局进度则留在设置里。重载画面会一直显示到新实例把地图恢复完成，然后才撤掉。

因此启用/禁用 Mod、导入/删除 Mod 后，点这个按钮会重新扫描 `mods/` 并生效；脚本和贴图也会随新实例重新读取（脚本/贴图热替换未单独实测）。

重载画面效果见 [screenshots/reload-progress.png](screenshots/reload-progress.png) 和 [screenshots/reload-complete.png](screenshots/reload-complete.png)。

## 限制

- 主菜单和**本地单人游戏**（无服务器、非编辑器）可以使用；联机、服务器或编辑器里按钮会被隐藏/拒绝执行。
- 只支持**桌面版**（需要 `arc.backend.sdl.SdlApplication` 和 `mindustry.desktop.DesktopLauncher`）。
- 这是一个“假重启”：窗口和 OpenGL 上下文复用，但游戏实例会全部重建。本地单人游戏会通过原生存档恢复当前地图/sector，不保留星球界面、菜单和对话等纯 UI 状态。
- 单独地图的恢复存档放在 `tmp/hotreload-resume.msav`，不会出现在「载入游戏」列表里；恢复后继续玩时原版自动存档仍会写入这个临时槽。需要长期保留时请自己手动存档。星球 sector 使用的是原版 sector 存档，继续玩时正常自动存档。
- 重载画面依赖游戏的 `sprites/logo.png` 和 `fonts/font.woff`；如果未来版本改路径导致画面创建失败，会退回游戏原本的加载画面，不影响重载本身。
- Mod 如果自己启动了非守护线程、加载了 native 库、注册了 JVM shutdown hook，或持有无法由 `dispose()`/`DisposeEvent` 清理的外部资源，这些资源可能残留。
- Steam 版：旧实现重载时会再次走 `DesktopLauncher` 的 Steam 初始化并触发 `SteamAPI.restartAppIfNecessary()` 的退出路径，表现为点重载直接退出。现在会跳过新实例的 Steam 初始化/重启检查，保留旧 Steam 会话，再把新实例的 Steam 辅助对象挂回去。Steam 分发版还会把游戏类放在独立的 `URLClassLoader` 里加载，共享层父加载器已改为取当前 `arc.*` 的类加载器，避免出现第二份 `arc.ApplicationListener` 和 `steamworks` native 包装类。已在 Steam 160.8 实机确认可以正常重载。
- MindustryX：只对单 jar 桌面版做了防崩溃兼容，`mindustry.*` 和 `mindustryX.*` 会一起重新加载，避免新版 `Mods.load` 调用到仍引用旧 `Vars` 的旧 `mindustryX` 类。已验证 X39 桌面版重载后不再崩溃；MDTX 自身功能在重载后是否完全正常未验证，Loader 版也未处理。

## 构建

需要 JDK 17+（源码按 Java 8 兼容写，产物 major version 52）：

```bash
./scripts/build.sh
```

产物在 `build/mod-hot-reload.jar`。把它放进 Mindustry 的 `mods/` 目录并启用即可。

构建脚本首次会下载 160.7 的 `dependencies.jar` 到 `lib/`，并解出 class 到 `cache/mindustry-classes/`。

## 调试钩子

启动参数加 `-Dhotreload.autotest=1` 后，Mod 会在第一次主菜单就绪后自动重载一次，新游戏实例就绪后记录日志并退出。用于验证重载流程，不影响正常使用。

截图或调试重载画面时可以加 `-Dhotreload.overlay.hold=5000`，把“重载完成 100%”画面的停留时间延长到 5 秒。

游戏内保存/恢复的自动测试辅助 Mod 在 `test/testgame/`，可用 `./scripts/build-testmods.sh` 构建。把主 Mod 和 `hotreload-testgame.jar` 放进测试数据目录的 `mods/`，启动时加 `-Dhotreload.testgame.mode=map` 或 `-Dhotreload.testgame.mode=sector`，就会自动进入地图、设置测试标记、从暂停菜单点击重载，并在恢复后校验地图/sector、波次、建筑、玩家坐标和重载画面是否已移除，然后退出。它只用于测试，不进入交付 jar。

## 已验证

当前功能在 Linux + Xvfb + 软件 OpenGL（llvmpipe）环境下用 **160.8** 客户端实测过（使用隔离的 `XDG_DATA_HOME`）：

- 主菜单的模组对话框出现「重载全部 Mod」按钮；程序化触发按钮点击后完成重载，且在重载后的新实例里按钮仍然存在、还能再次点击重载。
- 连续多次重载成功，日志中旧 Mod 收到 `DisposeEvent`，新实例重新扫描 `mods/`，静态字段归零。
- 新的重载画面已通过实际窗口截图目检：dirt 背景、MINDUSTRY logo、进度条、当前步骤文字和 100% 完成状态都正常显示；完成停留结束后画面自动移除。
- 带自定义内容（Block）的测试 Mod 在重载后不出现重复内容错误。
- 在游戏内把测试 Mod 的启用状态改为禁用/启用后，重载能持久化设置并真正卸载/重新加载该 Mod（用测试 Mod 改设置模拟，走的是和模组对话框相同的 `mod-*-enabled` 持久化路径）。
- 在模组对话框里切换测试 Mod 的启用状态后关闭对话框，会直接触发进程内重载，没有出现原版的退出提示；160.7 和 160.8 都测过。
- 模组对话框打开后 Mod 列表正常显示；回归测试会检查对话框内容元素非空，并实际截图确认列表可见。
- 重载后输入处理器列表与重载前一致：`KeyboardDevice`、`Scene`、`InputHandler` 都在，世界内的键鼠操作不会失效。
- 用测试 Mod 模拟旧后台线程在重载后投递回调、以及与重载回调同一批的旧任务，修复后两者都没有执行，新实例保持运行。
- JS Mod 在 160.7 和 160.8 上重载后脚本重新执行，`ClientLoadEvent` 里的脚本静态计数从 1 重新开始，旧脚本监听没有残留。
- 实际窗口截图确认：加载过程中步骤会随当前资源变化（例如“正在加载贴图集...”），进度条下方显示实时日志；完成画面里最新日志在最上方，旧日志向下逐行变淡。
- 同一份 jar 在 160.8 客户端上也能完成重载。
- Steam 160.8 实机确认：多 Mod 环境下重载后所有 Mod 重新加载，不再直接退出。
- 用改了 `version.properties` 的模拟 Steam 构建包验证过重载不会再次走 Steam 的退出路径、新实例能正常启动。
- 用一个自定义 `URLClassLoader` 启动游戏的测试包装器，复现了游戏类不在 JVM 系统类加载器里的环境；修复共享层父加载器后，重载和重挂接不再出现类转换或类加载冲突。
- 在本地单人普通地图里，从暂停菜单点击「重载全部 Mod」：重载前保存地图，重载后自动恢复到同一张地图；测试设置的波次（321）、中心点放置的 router、玩家坐标（1040, 1040）都恢复成功。
- 在战役 sector（Serpulo / groundZero，sector 170）里做同样的测试：重载后自动 `playSector`，sector、波次、建筑和玩家坐标全部恢复。
- 上述两个游戏内测试都确认：恢复期间 `ReloadOverlay` 仍在游戏画面之上，地图恢复完成后重载画面已经移除；测试结束后没有残留游戏进程。
- 主菜单模组对话框的重载流程做回归测试通过（按钮点击、连续重载、自动退出）。
- MindustryX 2026.12.X39 单 jar 桌面版：用 `-Dhotreload.autotest=1` 做进程内重载，新实例正常加载、不再出现 `mindustryX.InternalMods` 的 `Vars.modDirectory` 空指针。
- 在设置里存在 `player-data`（服务器玩家数据）的情况下重载：用临时测试 Mod 写入一条 `PlayerInfo` 后，原版 160.8 和 MDTX X39 均能完成重载，不再出现新旧 `Administration$PlayerInfo` 的 `ClassCastException`。

未验证：真实 Steam 会话里的游戏内地图/sector 恢复（Steam 版基础重载此前已在 160.8 实机确认）、多人/服务器和编辑器路径、带缺失依赖的 Mod 导入/下载流程的实际交互、不同操作系统、贴图实际替换、JS Mod 注册内容/贴图的实际替换（JS 脚本重新执行已实测）；按钮是程序化触发点击，没有做真实鼠标点击验证。旧 Mod 如果通过 `Time.run` / `Timer` 而不是 `Core.app.post` 在重载后继续投递任务，仍可能残留（当前只过滤 `Core.app.post` 路径）。
