# AGENT.md

项目相关的约定与踩坑记录，给 AI 编码助手参考。

## kr-script 配置（app/src/main/assets/kr-script/*.xml）

### 下拉选择（select）参数必须用 `<option>` 子标签，不能用 `values`/`labels` 属性

**踩坑**：`<param>` 的 `values` 和 `labels` 属性**不被解析**，写了也会被忽略。
- `PageConfigReader.parseActionParamAttrs` 只解析 `name/label/title/desc/value/type/suffix/required/readonly/...`，没有 `values`/`labels`。
- 静态选项只能用 `<option>` 子标签，`PageConfigReader.tagStartInAction` / `tagStartInPicker` 才会把 `<option>` 填进 `info.options`。
- `info.options` 经 `ActionListFragment.getParamOptions` 合并后赋给 `optionsFromShell`，`ParamsSingleSelect` 只读 `optionsFromShell`。若为空，渲染会退化成 EditText 输入框（手填），不是下拉框。

**正确写法**（下拉框，≤5 项走原生 Spinner，>5 项走弹窗 DialogItemChooser）：

```xml
<param name="target" type="select" title="切换目标" value="opp" required="true"
       desc="选择要切换到的槽位">
    <option val="opp">对位槽 (自动判断另一槽)</option>
    <option val="slot_a">A 槽 (_a)</option>
    <option val="slot_b">B 槽 (_b)</option>
</param>
```

- `<option>` 的 `val` 属性（或 `value`）是传给脚本的实际值；标签文本是 UI 显示内容。
- `val` 缺省时回退为标签文本本身作为值。

### `<nav>` / `<resource>` / `<menu>` 用法

- `<nav>` 顶层可直接放 `<resource file="file:///android_asset/...">`，会把脚本解压到私有目录（`ExtractAssets.extractResource`）。menu handler 执行前需确保脚本已解压，否则找不到文件。
- `<menu>` 内部**只识别** `option` / `menu` / `handler` 三种子标签，放 `<resource>` 会被忽略（无害，脚本在 nav 顶层已声明即可）。
- menu 的 `<handler>` 内容存到 `config.pageHandlerSh`，执行时由 `ScriptEnvironment` 注入 `START_DIR`（指向 app 私有目录根），所以 handler 里可写 `sh "$START_DIR/kr-script/slot/swab.sh" ...`。

### 子页面挂载

- 主页 `home.xml` 通过 `<page config="slot/slot.xml" title="...">` 挂子页面；`<page>` 内部可放 `<resource>` 声明该页需要的脚本。
- 脚本资源相对路径在解压后保持原相对结构，即 `file:///android_asset/kr-script/slot/swab.sh` 解压到 `$START_DIR/kr-script/slot/swab.sh`。

## kr-script 配置常见错误 → 规范对照表

以下错误均为组件库（PageConfigReader / ActionListFragment / Params*）的确定性约定违反，曾在 `ota.xml` 等文件实际出现，已修复。**新增或修改 XML 配置时对照本表自检。**

| # | 错误写法 | 后果 | 正确规范 |
|---|----------|------|----------|
| 1 | `<param type="select" values="a\|b" />`（用 `values`/`labels` 属性） | 属性被 `parseActionParamAttrs` 忽略，`optionsFromShell` 为空，下拉框退化为 EditText 手填框，取值无约束 | 静态选项一律用 `<option>` 子标签（见上「下拉选择」节） |
| 2 | `<param name="x" type="bool" />` | `type="bool"` 不是组件库识别的开关类型，`ParamsSwitchRender` 不渲染，退化为 EditText，用户需手填 `true/false` | 开关用 `type="switch"`（与 `slot.xml` 一致） |
| 3 | `<set>sh $START_DIR/kr-script/xxx.sh</set>`（路径无引号） | `$START_DIR` 若含空格会断词，脚本找不到 | `<set>sh "$START_DIR/kr-script/xxx.sh"</set>`（路径加双引号） |
| 4 | 在 `<menu>` 内部放 `<resource>` | 被忽略，脚本不会被解压 | `<resource>` 放 `<nav>` 顶层或 `<page>` 内声明即可 |
| 5 | 暗码 `tel:` 手写 URL 编码漏字符（如 `*#06#` 写成 `tel:%2A06%23` 漏开头 `#`；`*#*#2288#*#*` 写成 `tel:%2A%232288%23%2A%23%2A` 漏开头第二对 `*#`） | 拨号器收到错误暗码无法触发，实测 `*#*#2288#*#*` 变成 `*#2288#*#*` | `*`→`%2A`、`#`→`%23` 必须逐字符对应；模板见下「电话暗码 tel: 编码」节；**改完必须用脚本解码全量核对** |

**参数类型速查**（组件库识别的 `type` 值）：
- 文本：`text`；下拉：`select`（配 `<option>`）；开关：`switch`；文件：`file`（可配 `suffix`/`mime`）；文件夹：`folder`；包名：`package`。

**动态选项与多选**（`flash_image/flash_image.xml` 实装验证）：

- `<param>` 支持 `options-sh`（也接受 `option-sh` / `options-su`，见 `PageConfigReader.kt:328`）。属性值是一段 shell，**以 Root 在页面加载时执行**，输出按行解析成选项：每行 `值|显示名`，不含 `|` 的整行既当值也当显示名（`ActionListFragment.getParamOptions`，`ActionListFragment.kt:503-535`）。
  - XML 属性里嵌引号要写实体：`options-sh="sh &quot;$START_DIR/kr-script/xxx.sh&quot; list"`。
  - 生成结果在**页面加载时**固化。脚本执行后产生的新条目（如刚备份出来的镜像）需要退出页面再进来才会出现，这点要写进 `desc` 告诉用户。
- 同一时刻只能用一种来源：`options-sh` 非空且脚本有输出时，**静态 `<option>` 会被整体忽略**（`else if` 分支）。
- 多选：`type="select"` + `multiple="true"` → 渲染 `ParamsMultipleSelect`（`ActionParamsLayoutRender.kt:96-99`）。
  - 多个值用 `separator` 拼接，默认 **`\n`**（`ActionParamInfo.kt:40`），shell 侧按行拆分。
  - 多选弹窗**固定带「全选」按钮**（`dialog_item_chooser.xml` + `DialogItemChooser.kt:44-65`，`multiple` 是硬编码 `true`），组件库**不支持禁用单个 option**。所以「全选」会带来危险组合时（例如把上百 GB 的 `userdata` 一起选中），只能在 shell 侧拦截。

**自检清单**（改完 XML 后）：
- [ ] `options-sh` 生成的选项是否会因「全选」产生危险组合？需要在脚本侧预检并拒绝（大小/路径/黑名单）？
- [ ] `type="select"` 的 `<param>` 是否都带 `<option>` 子标签（而非 `values` 属性）？
- [ ] 所有开关是否用 `type="switch"`（无 `bool`）？
- [ ] 所有 `sh $START_DIR/...` 路径是否已加双引号？
- [ ] 脚本 `<resource>` 是否在 `<nav>` 顶层或对应 `<page>` 内声明？
- [ ] 所有 `tel:` 暗码是否用 `urllib.parse.unquote` 解码核对过（解码结果必须等于原暗码，逐字符）？
- [ ] 长耗时脚本的执行前提示是否写在 `desc`（`warning` 在有 `<param>` 的 action 上不生效）？是否说明当前仅剩『退出』（会杀脚本、无隐藏，需保持前台）？长耗时/后台脚本是否加了 `exit-confirm="true"`（运行中点『退出』先弹二次确认，防误触丢日志）？
- [ ] 新增日志行是否避开"成功/完成"等词（否则警告行会被 `paint_line` 染成绿色）？

### 暗码 link 必须用 ACTION_DIAL（2026-11-25 真机定位）

`<page link="tel:...">` 点击后打不开对应界面、但手动在拨号盘输入可以 —— 根因是启动 intent 的 action。

`core/util/LinkIntent.kt` 的 `linkIntent()` 按 scheme 选 action：`tel:` → `ACTION_DIAL`，其余保持 `ACTION_VIEW`。三处调用点（`ActionListFragment.onPageClick`、`ListItemText` 的 ClickableSpan、`ActionPage`）统一走它，**不要在调用点各自 new Intent(ACTION_VIEW, ...)**。

真机对比（PD2419）：
- `ACTION_VIEW` + `tel:%2A%2309%23` → 只停在 `TwelveKeyDialer` 拨号盘
- `ACTION_DIAL` + `tel:%2A%2309%23` → 拉起 `com.vos.user.vit/.ImageImeiInfo`
- `ACTION_DIAL` + `tel:%2A%23%2A%234636%23%2A%23%2A` → 拉起 `Settings$TestingSettingsActivity`

两种 action 解析到的是同一个拨号器组件（`com.android.contacts/.dialer.TwelveKeyDialer`），差别只在拨号器对 action 的处理。历史背景：`859033a` 把暗码从 `<action><script>am start -a DIAL ...</script></action>` 改成 `<page link>` 时用了 `ACTION_VIEW`，导致暗码失效。

**验证注意**：用 `cmd activity start` 从 shell 测 tel: 暗码时，拨号器残留的 singleTask 旧 task 会干扰结果 —— 每次必须先 `cmd activity force-stop com.android.contacts` 再测，否则新 intent 可能被旧 task 吸收、看到的是上一次的 intent，导致误判。

**不要在此处解码 URI**：暗码里的 `%2A/%23` 必须由拨号器按 intent data 解码，提前解码会让 `#` 变成 fragment 分隔符而截断暗码。

### 电话暗码 tel: 编码（反复踩坑，务必照模板）

`*` 和 `#` 都要 URL 编码：`*`→`%2A`，`#`→`%23`。**手写替换极不可靠，已连续两次漏字符**，必须改完用脚本复核。

正确模板：
- `*#XXXX#`        → `tel:%2A%23XXXX%23`
- `*#*#XXXX#*#*`   → `tel:%2A%23%2A%23XXXX%23%2A%23%2A`

复核方法（改完跑一次，确认解码 == 原暗码再提交/构建）：
```python
import re, urllib.parse
t = open("app/src/main/assets/kr-script/secret_codes/secret_codes.xml", encoding="utf-8").read()
for title, d in re.findall(r'<page title="([^"]+)".*?link="([^"]+)"', t):
    got = urllib.parse.unquote(d)
    expect = re.search(r'\(([^)]+)\)', title).group(1)
    print(f'{"OK" if got == "tel:"+expect else "MISMATCH"}  {expect} => {got}')
```

### 执行界面：只有『退出』，没有『隐藏』(强制前台, DialogLogFragment)

长耗时脚本（OTA 安装等）必须知道用户在日志界面上能做什么：

- `DialogLogFragment` 的 `isCancelable = false`（`ActionListFragment.kt` 里设置），**返回键关不掉**界面。
- **已去掉『隐藏』按钮**（`btn_hide` 从 `kr_dialog_log.xml` 删除）：后台运行时用户看不到日志，不如强制保持前台。界面只保留『复制输出』和『退出』。
- **『退出』按钮 = 真杀脚本**：`btnExit` 先跑 `forceStopRunnable` 再关界面，`ShellExecutor.killProcess` 递归收集带 `kr_<uuid>` 的 executor.sh 包装壳及其**全部后代进程**后 `kill -s 1`（`core/.../executor/ShellExecutor.kt`）。

  **踩坑（2026-12-17 实机日志）**：旧实现只 `kill -s 1 $(pgrep -f kr_<uuid>)`，而 action 的 `<set>` 是 `sh "$START_DIR/..."` 起的**子进程**（如 `sh vivo_ota.sh`），argv 不含 tag 匹配不到 → 点『退出』只杀掉 executor.sh 包装壳（界面显示"脚本运行结束"），真正的脚本成孤儿继续在后台把安装跑完，且 EXIT 清理不执行。现 `killProcess` 递归收集后代一并发信号；`vivo_ota.sh` 另加 `trap 'exit 1' HUP TERM INT` 确保信号终止也走 EXIT 清理（还原 patched update_engine / 释放安装锁）。
- `interruptable="false"`（或 `interruptible="false"`）隐藏唯一的『退出』按钮，**用户失去中止手段且界面永远关不掉**，慎用。
- 结论：安装期间强制前台，提示文案写"保持本界面在前台/请勿退出"，并说明『退出』会终止脚本。
- **运行中点『退出』加二次确认**：给 action 配 `exit-confirm="true"`（`RunnableNode.exitConfirm`，`PageConfigReader.readRunnableNode` 解析），`DialogLogFragment` 在 `running && exitConfirm` 时先弹确认再杀脚本。OTA『开始强制安装』已启用。只在脚本运行期间弹；脚本已结束时点退出不弹。

### `warning` 属性在有参数的 action 上不生效，执行前提示要写在 `desc`

- `ActionListFragment.onActionClick` 只在 `item.confirm` 为真、或 **`warning` 非空且 `params` 为空** 时才弹确认框（`ActionListFragment.kt:351-363`）。带 `<param>` 的 action（如『开始强制安装』）写 `warning` **永远不会被弹出来**。
- 正确做法：`confirm="true"` + `desc="..."`。`desc` 一箭双雕 —— 既是确认弹窗的 message，也是日志界面顶部常驻文本（`DialogLogFragment` 的 `binding.desc`）。
- 别用 `desc-sh` 做动态提示：它在**页面加载时**就被 `executeResultRootCached` 求值（`PageConfigReader.kt:613-621`），拿不到用户之后才选的参数（如 OTA 包路径）。动态内容只能用脚本内 `log`/`echo`。

### 日志着色：paint_line 关键词有优先级，"成功"压过"警告"

`vivo_ota.sh` 的 `paint_line` 按 error → success → warn → 默认 的顺序判定，**先命中即返回**：

- 含 `error/fail/失败/错误/fatal/denied` → 红
- 含 `success/done/成功/完成/okay/applied` → **绿**
- 含 `warn/warning/⚠/警告` → 黄

坑：一条**警告**行里只要出现"成功/完成"（如"⚠ LK 写入成功不代表刷机包刷入成功"），就会被染成绿色。写警告文案时要避开这些词（改用"刷入失败"走红、用 ⚠ 且不含"成功"走黄），或者直接改 `paint_line` 的判定顺序（会影响既有日志配色，谨慎）。

## OTA 强刷脚本（kr-script/ota/）

### 脚本结构与共用库（2026-10-25 收拢）

`ota_common.sh` 存放 5 个脚本共用的 PATH / 颜色 / `paint_line` / `is_key_line` / `filter_stream` / `color_stream` / `log` / `die` / `boot_hal_svc` / `UE_LOG_DIR`。各脚本以

```sh
OTA_SELF_DIR=$(cd "$(dirname "$0")" 2>/dev/null && pwd)
. "$OTA_SELF_DIR/ota_common.sh"
```

引入。**修共用逻辑只改 `ota_common.sh`**，别再往各脚本里复制一份 —— 36cd919 修「服务名取错列」时就是因为有 5 份副本而漏改复发过。

- `OTA_HAL_STRICT=1` 让 `boot_hal_svc` 在"行在但格式没认出"时不兜底猜服务名（`vivo_ota_cancel.sh` 用这个模式）。
- `vivo_ota_ctrl.sh` 保留自己的 `color_stream`：它的 `put` 用 `printf '%b'`，与共用库的逐行 case 着色语义不同。

### 日志着色：ANSI 由 Kotlin 侧解析（2026-10-25 前完全无效）

脚本用 `printf '\033[31m...'` 着色，但 `ShellHandlerBase` 原先只按 stdout/stderr 整行染色，**不解析转义序列** —— 控制字符原样进 TextView，红色告警不会变红。现 `ShellHandlerBase.ansiToSpanned()` 解析 SGR（30-37/90-97 设前景色，39/0 复位，其余码丢弃），`DialogLogFragment.MyShellHandler.updateLog` 优先走它；整行无 SGR 时回退原逻辑，行为不变。

注意 `paint_line` 的判定顺序是 error → success → warn，**先命中即返回**：警告文案里出现"成功/完成"会被染绿。

### `is_key_line` 的关键词不能过宽

曾用裸 `*payload*` / `*bytes*` / `*action*`，而 update_engine 的日志模块名就叫 `payload_consumer` / `payload_verifier` / `delta_performer`，几乎每行都含 `payload` —— 等于不过滤。现改为 `payload.bin` / `payload_metadata` / `additional payloads` / `payloadverificationerror` 等具体串。

### `spoof_append_header` 必须按行首精确匹配键名

曾用 `case "$HEADERS" in *"$1"*)` 做"是否已存在"判定。标准 Android 的 `payload_properties.txt` 通常已带 `POWERWASH=0`，于是勾了『恢复出厂』却**静默不生效**（数据安全问题）。现改为按行首 `KEY=` 匹配；第三参数 `replace` 覆盖为新值（POWERWASH 需要 0→1），缺省 `append` 保留包内原生值（SPF 属性不该覆盖）。

### 槽位属性读不到时不得猜目标槽

`getprop` 对不存在的属性返回**空串且 rc=0**，所以 `getprop ... || echo "_a"` 的 `||` 分支永不触发。原写法下 `CUR_SLOT` 为空、`TARGET_SLOT` 被算成 `_a`；若设备实际跑在 `_b`，目标槽等于当前槽 → 切槽切到当前槽、LK 刷到当前运行侧（硬砖场景）。现 `CUR_SLOT` 为空时 `TARGET_SLOT` 留空，按非 A/B 处理；此时若勾了『刷入 LK』又没有 `LK_DEV`，直接 die（无后缀的 `lk` 探测在 A/B 机型上可能正是当前槽）。

### 安装锁的 trap 只删自己持有的锁

`_release_install_lock` 先校验 pid 文件内容是否为 `$$` 再 `rm -rf`。原实现无条件删，会让"接管失败但仍在运行"的后来者删掉存活实例的锁，导致下一次安装并发并互相 pkill 打断写入。ota89 包装器的清理也挂在同一个 EXIT trap 上（`attempt_install` 内部的 `die` 会 `exit 1`，原先写在调用之后的 cleanup 永远执行不到）。

### Boot Control HAL 事务码（PD2419 真机实测，2026-09-06）

`service call android.hardware.boot.IBootControl/default <txn>`：

| txn | 方法 | 说明 |
|-----|------|------|
| 1 | getActiveBootSlot | 待生效槽（0=A, 1=B） |
| 2 | getCurrentSlot | 当前运行槽 |
| 4 | getSnapshotMergeStatus | 0=none 干净；非 0=有 pending 快照 |
| 7 | isSlotMarkedSuccessful | 查询当前槽是否已标记成功 |
| 8 | markBootSuccessful | **幂等**，解锁 CleanupPreviousUpdateAction 卡死的唯一开关 |
| 9 | setActiveBootSlot | 切槽（`i32 <0|1>`）；swab.sh 同款，实测可用 |

**不要用 txn 3**（getNumberSlots，只读）做切槽 —— vivo_ota.sh/vivo_ota_ctrl.sh 曾因此切槽从未真正下发。

### ⚠ 探测服务名必须取「名字」列，不能取序号列（2026-09-13 定位，波及 5 处调用）

`service list` 的行格式是 `<序号>\t<服务名>: [<接口名>]`：

```
29	android.hardware.boot.IBootControl/default: [android.hardware.boot.IBootControl]
```

曾用 `awk '{print $1}' | tr -d ':'` 提取，拿到的是**序号** `29`，于是 `service call 29 9 i32 1` 报服务不存在、静默无效。后果链：

1. `setActiveBootSlot` 从未真正下发，却因回读为空被解读成「HAL 拒绝：目标槽可能无有效镜像」——**把排查引向完全错误的方向**
2. `getActiveBootSlot` 回读恒为空 → 槽位复查恒失败 → 误判「刷入失败」
3. `markBootSuccessful`（txn 8）从未下发 → 引擎卡 CleanupPreviousUpdateAction 时本脚本的解锁动作无效
4. `getSnapshotMergeStatus`（txn 4）调用失败后被兜底成 `ms=0` → **恒判定「干净」，launch 前的 IDLE 闸形同虚设**

正确取法（`vivo_ota.sh` 的 `boot_hal_svc()`；`vivo_ota_ctrl.sh` / `vivo_ota_cancel.sh` 内联同款）：

```sh
s=$(service list 2>/dev/null | grep -i 'IBootControl' | head -n1 \
    | grep -oE '[A-Za-z0-9_.]+/[A-Za-z0-9_.]+' | head -n1)
case "$s" in *[!0-9]*) ;; *) s="" ;; esac   # 纯数字 = 又抓成序号了
```

服务行**不存在**时必须返回空（让调用方走「非 A/B 设备，跳过」分支），**不要**无条件兜底成标准服务名 —— 那会把「设备不支持」变成「service call 服务不存在」，同样被误读成「HAL 拒绝」。

> 这条失效路径推翻了此前部分结论（「HAL 拒绝切槽」「引擎卡死解不开」可能都只是没调到服务）。txn 表本身来自 swab.sh（写死全名）的真机验证，仍然有效；但修好后上述场景需要重新实测。

### 等待超时 ≠ 成功（第三次同类假成功，2026-10-25 修复）

`wait_engine_done` 超时分支曾 `return 0` 并打印"未判定失败"，但下游把 0 当成功：段7 置 `INSTALL_WRITTEN=1` → 切槽，段8.6 → 刷 LK。于是"引擎可能还在写"被报成"包已写入目标槽，重启即可生效"，重启后引擎回滚清空，而 LK 已是新版本、系统还是旧的。

现改为超时返回 **124**（独立码，不在 FAIL_CODES 也不在成功集），段7 跳过切槽、段9 按"状态未知"提示，让用户去『查看安装进度』确认后再手动切槽。默认超时 1800s。

**同类教训序列**：248 不是 UPDATED_NEED_REBOOT → HAL 查不到不能当"干净" → 超时不能当成功。**凡是"状态未知"，都不得被下游当作某个确定结果。**

### 返回码 248 的双重语义（曾致假成功）

`update_engine_client` 的**退出码** 248 = binder `Status(-8)` 失败（错误 54 "CleanupPreviousUpdateAction is running"、错误 65 "Already processing" 等），**不是** UPDATED_NEED_REBOOT。引擎真正接受安装时 launch 退出 0；"已应用待重启"只能由 `wait_engine_done` 从引擎日志终态判定（UPDATED_NEED_REBOOT / SendPayloadApplicationComplete [0]）。客户端任何非 0 退出码一律按失败处理（归一为 66，已列入 FAIL_CODES）。

### CleanupPreviousUpdateAction 卡死（VAB 收尾死锁）

引擎带未完成收尾启动时会卡在 `Boot completed, waiting on markBootSuccessful()`：当前槽未被标记 boot successful（正常由 update_verifier/framework 开机后调用）。此时 `--cancel`（错误 54）、`--reset_status`、强清 prefs、ctl.restart 全都解不开（重启后重进同一状态）。唯一解法：`service call android.hardware.boot.IBootControl/default 8`（markBootSuccessful，幂等）+ `update_engine_client --merge` 让收尾跑完，回 merge=none 的干净 IDLE 后才能提交新安装。推不动时补一次 `ctl.restart update_engine` 让它重排 cleanup（此时槽已 successful，会立即通过）。

**因此**：安装脚本在 `sys.boot_completed!=1` 时不得停 com.bbk.updater / 杀引擎（它参与 markBootSuccessful 链路）；launch 前必须过 IDLE 闸（`ue_wait_idle`）；成功切槽/刷 LK 只能发生在引擎日志确认写入成功之后 —— 顺序反了（包被 741 拒收却去切槽+刷 lk）是变砖前提。

## 在线更新（app/.../update/）

### 代理节点远端可配 + HEAD 探测（2026-11-26）

国内直连 GitHub 常不可达，检测与下载都走代理。两层配置：

- **清单源（种子源，内置）**：`UpdateChecker.MANIFEST_URLS`，4 个源并发竞速。必须内置——mirrors 配置本身就在清单里，没有种子源就拉不到远端配置。
- **下载镜像（远端可配）**：清单 `update/latest.json` 的 `mirrors` 数组，CI 在 `.github/workflows/release.yml` 的 `MIRRORS_JSON` 里写入。App 优先用清单里的列表，旧清单缺字段时回退 `DEFAULT_DOWNLOAD_MIRRORS`。

**节点失效时怎么改**（不需要发版）：改 `release.yml` 的 `MIRRORS_JSON`，并手动改一次仓库里的 `update/latest.json` 的 `mirrors`——App 下次检查更新就会拿到新列表。下次发版 CI 会用 `MIRRORS_JSON` 覆盖清单。

**下载前 HEAD 探测**：`probeFastestSource()` 对「直连 + 各镜像」并发发 HEAD，选最先返回 2xx 的源下载，避免国内直连必等 8s 连接超时。探测全失败时回退原有串行回退。注意 OkHttp 默认跟随重定向，直连的 302 会被跟到 CDN 的 200。

**清单选择必须「取 versionCode 最大」而不是「最先返回者胜」**（2026-11-26 实测）：jsDelivr 的 `@main` 缓存最长 12 小时——v0.4.9 发布后实测它仍返回 v0.4.8（code=92、无 mirrors），加 `?t=` 查询参数也穿透不了（jsDelivr 按路径缓存）。若按最先返回者胜，国内只有 jsDelivr 可达时会把新版误判成「已是最新」。现 `fetchLatestRelease()` 在 `MANIFEST_SETTLE_MS`（6s）窗口内收齐各源，取 `versionCode` 最大者，对任何源的陈旧缓存免疫。代价是检查耗时从「最快源延迟」变成「最慢源延迟（上限 6s）」，清单仅几百字节，可接受。

**已验证节点**（2026-11-26 实测，清单拉取）：`gh-proxy.com` 1.5s、`jsDelivr` 3.2s、`ghfast.top` 3.8s 均 200。**`gh-proxy.org` 不可用**——连接超时，且裸域返回 `Web-Server: gh-proxy.com`，是同一服务的别名，不构成冗余，别加。

### 清单里的 apk 字段必须是 GitHub 清洗后的真实资产名

GitHub 上传资产会把括号清洗成点（`v0.4.8(92)` → `v0.4.8.92.`）。CI 用 `tr '()' '..'` 写入清洗后的名字；App 侧仍保留 `.replace("(", ".")` 兜底以兼容旧清单。这个坑复发过三次，改清单格式时注意。

## A/B 槽位切换（slot/swab.sh）

- 脚本依赖 busybox 的 `crc32` / `xxd`，且需 root（KernelSU / Magisk），脚本内部有自检。
- 用法：`swab.sh [a|b|o] [-r] [-d] [-a a|b] [-p a|b] [-s] [-h]`
  - 无参 / `-s`：只读查看当前运行槽、待生效槽、misc 后缀、可启动性、boot_ctrl CRC-32 校验。
  - `a` / `b`：切到 A / B 槽。
  - `o`：切到对位槽（以当前运行槽为基准自动判断）。
  - `-r`：切换后重启。如 `-o -r` = 重启到另一卡槽。
  - `-d`：完整 dump boot_ctrl 元数据（移植自 abslot-tool）。
  - `-a a|b`：设置指定槽位 active（priority=15, tries=7，其他高优先级槽降级）。
  - `-p a|b`：保护模式（successful_boot=0, tries=6，防变砖兜底）。
  - `-h`：帮助。
- 旧的 `slot/switch_ab.sh` 已替换为功能更全的 `swab.sh`（额外支持 dump/active/protect 模式）。

## Agent skills

### Issue tracker

Issues and specs live as GitHub Issues for this repo (`github.com/long36708/vivo-helper-shell`), tracked via the `gh` CLI. Config lives in `docs-dev/agents/` (not `docs/agents/` — `docs/` is a published VitePress site). See `docs-dev/agents/issue-tracker.md`.

### Domain docs

Single-context layout: one `CONTEXT.md` at the repo root plus `docs/adr/`. See `docs-dev/agents/domain.md`.
