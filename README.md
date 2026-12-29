# LinHua —— ImageJ 工具集合插件

基于 Maven 的 ImageJ1 插件组。顶层菜单为 `Plugins>LinHua`，下设 `Plot`（作图 / 激光测量）、
`Gaus`（高斯光束 / ABCD 光路计算）与 `Trade`（K 线 / 交易标记作图）三个子菜单，每个工具放在各自的子目录下。

> **⚠ 强制阅读（AI 会话）**：读完本 README 后，**必须立即继续阅读并严格遵守** [`VERIFICATION.md`](./VERIFICATION.md)（验证分层、强制机械化测试、领域规则由人确认）。凡改动 `com.linhua.*` 前，须先读完本文件与 `VERIFICATION.md` 并遵守其全部约定；**不得仅凭本 README 开工**。
>
> 读完上述两份文件后，继续阅读 [`AI_ONBOARDING.md`](./AI_ONBOARDING.md)：它记录从代码里读不出来的产品意图、领域约定来源、当前缺口与待确认项。
>
> **AI 会话协作协议**：先回答问题、讨论清楚后再动手；任何代码或文档改动前必须得到用户明确确认。正文见 `VERIFICATION.md` §8.1。

## 目录结构

```
linhua_imj/
├── pom.xml                      # 依赖 net.imagej:ij 1.53t，Java 8
├── deploy.ps1                   # 一键部署脚本（见下方「构建与部署」）
├── run.bat / run.sh             # 本地编译并运行（需 Maven）
└── src/main/
    ├── java/com/linhua/
    │   ├── plot/                # 画图模块：通用自绘图表库 + 各 Plot 类功能
    │   │   ├── Plot.java          #   通用画图库（复原/缩放/平移/导出 PNG·SVG，matplotlib 风格；含 K 线蜡烛图、B/S 交易标记、自定义刻度位置等 API）
    │   │   ├── SvgGraphics.java    #   Graphics2D -> SVG 桥接（Plot 内部使用）
    │   │   ├── PlotUtil.java       #   配色/标记分配、刻度数字格式、统一风格应用、统一文件选择（多选对话框）
    │   │   ├── AxisScale.java      #   通用「整齐刻度步长决定单位」引擎（候选步长表 + 单位档 + 小数位/刻度步长；内置 ELAPSED 与 PULSE）
    │   │   ├── TimeScale.java      #   时间轴换算入口：forSpan（s/min/h/d）与 forPulseSpan（fs/ps/ns），委托 AxisScale
    │   │   ├── BeamPointing_.java  #   功能：Beam Pointing 单次测量（X–Y 散点标 RMS 圈；右上角可输入传播距离转 μrad）
    │   │   ├── BeamPointingXY_.java #   功能：新 CCD x.csv/y.csv 分开导出格式（时间戳配对、质心归零、t 从 0 起；单次作图 + 多激光器对比）
    │   │   ├── BeamPointingCompare_.java #   功能：Beam Pointing 多文件对比（多选对话框，按相对时间叠加，可切换对齐中心、输入传播距离将 X/Y 转 μrad；散点半透明异形、每 run 标 RMS 圈；散点图图例附带 RMS 抖动值，单位随坐标轴动态显示 um/urad）
    │   │   ├── BeamPointingDiff_.java #   功能：Beam Pointing 差分（参考臂−测量臂共模抑制）：自动时间对齐（裁剪较长文件到共同区间）+ 中间缺口跳过（缺口置 NaN 不插值伪造）+ 增益恒为 k=1 直接逐点相减（不做最小二乘增益拟合）+ 逐点差分；两臂相关性诊断（corr<0.3 告警）；时间轨迹断线、散点/RMS 仅基于有效点
    │   │   ├── BeamPointingCore.java #   共用：CSV 解析（含日期的绝对秒，跨午夜单调递增，单跑/对比/差分共用）+ 数据载体
    │   │   ├── M2_.java            #   功能：M2 光束质量因子
    │   │   ├── Multiline1_.java    #   功能：多线图（同 X，多选对话框）
    │   │   ├── Multiline2_.java    #   功能：多线图（异 X，多选对话框）
    │   │   ├── Multifitting1_.java #   功能：多组拟合（同 X，gaussian/sech2/small_G）
    │   │   ├── Multifitting2_.java #   功能：多组拟合（异 X）
    │   │   ├── OutputPower_.java   #   功能：输出功率曲线
    │   │   ├── PulseDuration_.java #   功能：脉冲时长（归一化轨迹）
    │   │   ├── PulseDuration1_.java#   功能：脉冲时长（含 gaussian/sech2 拟合 + FWHM）
    │   │   ├── PowerStability_.java#   功能：功率稳定性（RMS 抖动标注）
    │   │   ├── Spectrum_.java      #   功能：光谱（min-max 归一化）
    │   │   ├── Absorption_.java    #   功能：吸收效率/吸收功率密度 + 写回 x4、π偏+σ偏
    │   │   └── Pabs_lnG_.java      #   功能：吸收截面/荧光寿命拟合 + 写回 Pabs/G/lnG
    │   ├── kline/                # K 线 / 交易标记模块（菜单 Plugins>LinHua>Trade，详见「KLine 模块」）
    │   │   ├── KLineTrade_.java    #   功能：读 Excel 操作记录 + 多源抓日K + 蜡烛图/MA/B 标记作图（带抓取进度框）
    │   │   ├── QuoteFetcher.java   #   多数据源抓数：东方财富 → Yahoo → Python 通道 → 本地缓存；按年份段缓存
    │   │   └── KLineCore.java      #   纯逻辑核心：Excel 日期序列号、操作/K线解析、均线(带预热)、月份刻度、日期匹配
    │   ├── fit/                  # 曲线拟合
    │   │   ├── CurveFitter.java    #   通用 Levenberg–Marquardt 非线性最小二乘
    │   │   └── Models.java         #   gaussian / sech2 / small_G / Pabs_lnG 模型
    │   ├── gaus/                # 高斯光束 / ABCD 矩阵光路（菜单 Plugins>LinHua>Gaus，详见「Gaus 模块」）
    │   │   ├── GausCore.java      #   纯 Java 计算内核：复 q 参数、ABCD 元件/级联、稳定性判据、腰斑/曲率反解
    │   │   ├── GausUtil.java      #   稳定区间、求根等共用工具
    │   │   ├── abcd1-5 / abcdx / abcd_compose      #   各腔型 ABCD 矩阵扫描与组合（腰斑 w0、稳定区、焦距）
    │   │   ├── collimate / propagate / propagate1 / transform   #   准直、自由传播、透镜变换
    │   │   ├── lens_eq / lens_eq1 / lens_eq2      #   等效透镜/反射镜求解 Z1、Z2
    │   │   ├── matching / matching1               #   模匹配四解（含随焦距 F 的变化）
    │   │   └── multipass / multipass1             #   多程腔：单程矩阵 N 次幂逐程解 q
    │   ├── io/                   # 文件读写（纯 JDK，无第三方依赖）
    │   │   ├── XlsxReader.java     #   极简 xlsx 读取器
    │   │   ├── XlsxWriter.java     #   极简 xlsx 写出器（写回计算列）
    │   │   └── Table.java          #   XlsxReader 结果的列访问封装
    │   └── <yourtool>/          # 今后新增工具：在此加子目录
    │       └── Xxx_.java
    └── resources/
        └── plugins.config        # 菜单清单（Plugins>LinHua>Plot / Gaus / Trade）
```

## 作图插件 UI 规范（Plot 风格）

所有基于 `plot/Plot.java` 自绘图表的插件，应遵循统一的界面与作图约定，保证多工具之间视觉一致、专业。
以下规范来自 `BeamPointing_` / `BeamPointingCompare_` 的实际实现，新作图插件请直接参考复用。

### 1. 图标工具栏（主工具栏）

- **固定四个图标按钮**，顺序为：`复原(Home)` → `缩放(Zoom)` → `平移(Pan)` → 〔分隔线〕 → `存储图形(Save)`。
- 图标全部用**代码矢量绘制**（见 `Plot.makeIcon` + `drawHome/drawZoom/drawPan/drawSave`），不放图片文件；四个按钮等大同高，外观统一。
- 每个按钮必须配 `setToolTipText(...)`。
- 工具栏 `setFloatable(false)`；`Zoom/Pan` 这类开关按钮用 `Plot.setButtonSelected(b, sel)` 高亮激活态（背景 `#CFE8FF`）。
- 仿照 `Plot.buildToolBar()` 的实现即可。

### 2. 选项控件放「第二条工具条」，不要挤进图标栏

- 可交互选项（如 `对齐中心` 复选框、`传播距离` 输入框）应放在**图标工具栏下方的独立一行**（`Plot.addBottomControl`，内部用 glue 右对齐），而不是塞进图标栏。
- 这样图标行高度不被撑高，两条工具条都是整齐单行，视觉分层清晰。

### 3. 选项组样式（`PlotUtil.buildOptionsPanel`）

- 选项整体包在一个**单行 `JPanel`** 里，外面加一圈**灰色实线边框**（`LineBorder #999999`）+ 内边距，像一个有意为之的"控制组"，呼应左侧图标按钮的灰色边框。
- 子选项之间用一条 **1px 灰色竖直分隔线**（`JSeparator`，`foreground #999999`）隔开（如 `对齐中心 | 传播距离`）。
  - ⚠️ Metal 风格下 `JSeparator` 默认宽度远大于 1px，必须强制 `setPreferredSize(1,1)` + `setMaximumSize(1, Integer.MAX_VALUE)`，否则会凭空多出空白。
- 间距紧凑对称：元素间用 `Box.createHorizontalStrut(4)`。
- **数值输入框**：宽度用**固定像素**锁死（`minimum/preferred/maximum` 三个 size 都设为同一个 `Dimension`，例如 50px），文字**右对齐**（`JTextField.RIGHT`）。
  - 不要用 `setColumns` 做百分比/列数换算去"凑宽度"，直接定像素最可控。

### 4. 坐标轴标题

- 格式：`Offset X / urad` 或 `Offset X / um`——**单位直接写在标题里**；时间轴同理用 `Time / s`、`Time / min` 等（见 §11）。
- 不要额外追加冗余词（如 `(pointing)`）；标题尽量短。

### 5. 配色

- 多曲线/多 run 用 `PlotUtil.viridis(t)` 色表区分（暗紫 → 蓝绿 → 黄），颜色/标记分配走 `PlotUtil` 的共用辅助方法，不要各自硬编码。

### 6. 指向(Beam Pointing)类指标口径（领域标准，供同类插件沿用）

- **标准孔径指向公式**：`pointing[urad] = 空间RMS[μm] × 1000 / L[mm]`，即 μm→μrad 换算系数为 `1000/L`（L 单位 mm）。
- `mean offset` = 质心偏移 `hypot(meanX, meanY)`（单位 μm）。
- **单跑 RMS 圈以质心为中心**（不是原点）。
- 结果用 **ImageJ 标准 `ResultsTable`** 展示：数值列在前、`File` 文字列在后（ResultsTable 惯例），数值列右对齐，支持 `Save As CSV`。

### 7. 图例标注 RMS 抖动值（随单位动态显示）

- **指向类散点图**的每个 run 图例文字格式为 `文件名 (数值 单位)`，例如 `run01 (3.4 um)` / `run01 (12.3 urad)`，
  可直接从图上读出该 run 的 RMS 抖动，无需再对照结果表。
- **数值与单位必须跟随当前换算系数 `factor`，不要写死 `urad`**：
  - 未输入传播距离（`factor = 1`，μm 模式）：显示 `crms`（绕质心的空间 RMS 半径），单位 `um`；
  - 输入传播距离（`factor = 1000 / L[mm]`，μrad 模式）：显示 `crms × factor`，单位 `urad`，此时才是真正的指向角。
- 该数值**与同色 RMS 圈半径完全一致**（圈半径同为 `crms × factor`），也与 `ResultsTable` 的 `Pointing/urad` / `RMS/um` 列一致。
- 图例文字每次由 `renderScatter` 重新生成（`clearSeriesData` → `addScatter(label)` → `refresh`），
  切换「对齐中心」或修改传播距离时自动刷新；**不要在初始化时把数值写死**。
- 只加在 X–Y 散点图；**时间轨迹图恒为 μm**，加 μrad 后缀会与坐标轴矛盾。
- 参考实现：`BeamPointingCompare_.renderScatter`（`String.format("%.1f %s", crms[i]*factor, unit)`）。

> 以上约定若后续调整，请同步更新本节，保持"规范"与代码一致。

### 7b. Plot.java 扩展绘图 API（K 线插件引入，可供复用）

`Plot.java` 在通用折线/散点/矩形/圆之外，新增以下 API（均由 `KLineTrade_` 使用，细节见「KLine 模块」）：

- `addCandlestick(x, open, close, high, low, upColor, downColor, bodyWidthRatio, label)`：蜡烛图，影线+实体，宽度按相邻间距自适应。
- `addTradeMarker(x, y, text, bg, fg)`：圆角方块(文字)+下方向倒三角，三角尖端精确指向数据点 (x,y)；用于 B/S 买卖点。
- `setXTicks(double[])` / `setXTickLabels(Map)` / `setXEndLabel(String)`：自定义 X 刻度位置与标签（如每月开头、跨年带年份），末端标签独立指定并做边界钳制。
- `setLeftMargin(int)` / `setTopMargin(int)`：刻度/标题字号较大时增大边距避免裁切。
- `setSaveName(String)`：保存对话框默认文件名（默认 `figure`），各插件可覆盖。
- `setXTickLabels` 的标签查找走 `lookupXTickLabel`（取整+最近邻钳制），避免浮点刻度匹配不上导致显示数值而非标签。

> 以上 API 的渲染逻辑归 UI 层（按 `VERIFICATION.md` §7 豁免单测），但其数据准备（月份刻度、均线预热等）
> 必须是 `KLineCore` 中的纯函数并配合成数据单测；**不得把计算塞进渲染代码**。

### 8. Beam Pointing Differential —— 时间对齐与缺口处理

`BeamPointingDiff_` 取「参考臂（无器件）」与「测量臂（含被测元件）」两组同步采集的 CSV，
做共模抑制差分 `D(t) = meas(t) − k·ref(t)`。两文件时间未必严格一致，插件按以下规则处理：

- **时间对齐（时长不一致自动裁剪）**：先比较两文件测试时长，差值超过 `ALIGN_TOL`(默认 1 ms)
  即判定不一致；把**较长**文件裁剪到共同时间区间 `[max(起始), min(结束)]`（闭区间），丢弃区间外
  采样点并重算 RMS。裁剪说明写进 Log 窗口（含裁了哪个文件、多少秒、多少点）。
- **数据缺口（中间段丢失）**：重采样时若某相邻采样间隔超过「名义步长 × `GAP_FACTOR`(默认 3.0)」
  即判为缺失段，该区间**置 NaN、绝不线性插值伪造**；差分 `D(t)` 只在两臂都有真实数据的时刻计算，
  缺口处同样置 NaN。由此：
  - 时间轨迹图（ΔX/ΔY/Δ 合成）在缺口处**自动断线**（Plot 遇到 NaN 坐标不绘制）；
  - 坐标轴范围自动忽略 NaN，不受影响；
  - X–Y 散点与 RMS 圈、Log 统计**只基于有效点**（`validSamples`），缺口不参与；
  - 若重叠时段内两臂均无共同有效点，给出明确错误而非算出 NaN 结果。
- **日志诊断**：检测到缺口时，Log 报告哪一臂有缺口、排除了多少个网格点，例如
  `【数据缺口】测量臂 xxx: 37 / 300 个网格点位于缺口，已排除`。

> ⚠️ **物理限制**：差分本质是共模抑制，**缺口处参考臂没有数据就无法减除共模**，该时段只能跳过、
> 不能"补"出来。若需要覆盖整个测量窗口的差分，必须保证参考臂在对应时段也有数据。只想看测量臂
> 自身的原始指向漂移时，用 `BeamPointing_` 单文件作图即可（同样跨午夜安全）。

> **调参**：`ALIGN_TOL`、`GAP_FACTOR` 为 `BeamPointingDiff_` 内 `private static final` 常量；
> 若正常采样抖动很大（间隔偶尔到 2 至 3 倍均值），把 `GAP_FACTOR` 调大（如 5）可避免误判缺口。

### 9. CSV 时间戳解析（含日期、可跨午夜）

`BeamPointingCore.parseSample` 解析的时间字段形如 `"2026-11-05, 21:51:00.037"`
（`"YYYY-MM-DD, HH:MM:SS.mmm"`）。解析时**同时取日期与时刻**，换算为**含日期的绝对秒**
（`ymdToDays(Y,M,D)×86400 + 当日秒`），因此：

- 时间 `t` **跨午夜单调递增**（不再因"当天秒数"在 23:59→00:00 回绕而变负/乱序）；
- 单文件 `BeamPointing_` 与多文件 `BeamPointingCompare_` / `BeamPointingDiff_` 的作图、对齐、
  差分对**跨午夜的测量**（如从当晚 21:51 连测到次晨 09:02）都正确。

此前只用"当天秒数"、忽略日期，跨午夜文件会被错误判定为"时间不重叠"。该改动对所有依赖
`BeamPointingCore` 的插件同时生效。

### 10. 新 CCD 的 x.csv / y.csv 分开导出格式

菜单 `Plugins>LinHua>Plot>"Beam Pointing (X/Y files)"`（`BeamPointingXY_`）。两种模式共用一次多选 CSV：
按首行表头区分 X/Y，按「同目录 + 文件名去轴标记后的键」自动配对
（`x.csv`/`y.csv`、`run01_x.csv`/`run01_y.csv`、`x_run01.csv`/`y_run01.csv` 等均可），
也支持同目录唯一 X/Y 或跨目录同键配对；无法唯一配对的文件在 Log 中列出。
图例名直接从 x 文件名去掉 `_x`/`_y` 得到（如 `261120_革德2号9%直出_x.csv` → `261120_革德2号9%直出`），
裸 `x.csv`/`y.csv` 则回退到父目录名，两种模式都不再弹出「这次测量的名称」对话框。
单次模式取第一对作图；多激光器对比叠加所有配对。两种模式都不弹窗询问传播距离：
单次在散点图右上角单一输入框填写，对比在散点图右上角控制组逐组填写。

**画图前的 CSV 规范化**（配对前执行，`BeamPointingCore.normalizeXyCsv`）：
- 合法 UTF-8 但**无 BOM**的文件补加 BOM——这正是 CCD 导出的中文表头在 Excel（按 GBK 打开）里变成
  `鏃堕棿,璐ㄥ績X杞村潗鏍?渭m` 的原因；真正的 GB18030 文件转码为带 BOM 的 UTF-8。
- 时间列加前导文本标记 `'`（如 `'16:26:57.756`），让 Excel 按文本原样显示完整 `HH:MM:SS.mmm`，
  不再截成 `26:57.7`；解析时自动忽略该标记，计算不受影响。
- 删除文件末尾的空行 / `,,` 占位行（在 Excel 里删尾部数据常留下，否则会报「时间格式不符:」或行数不一致）；
  解析端也会兜底跳过这类行，但 x/y 行数仍需配对。

只在首行确认含「质心」时才**同名覆盖**原文件（原子替换，不生成 `.bak`，与本次需求一致）；
无法可靠判断或信息已丢失（如 `??`）的乱码只写 Log、不猜测修改。
解析由 `BeamPointingCore.loadXY(x, y)` 完成，两文件表头为 `Date,时间,质心X轴坐标 μm` /
`Date,时间,质心Y轴坐标 μm`，按时间戳逐行配对（毫秒整数运算，严格一致，重复帧按正常数据处理）。
X/Y 各减自身质心得到相对偏移，`t` 以本次测量首帧为 0 秒，因此**先后测量的不同激光器可直接叠加
在同一相对时间轴上比较**。对比功能复用 `BeamPointingCompareRender`（叠加轨迹 + RMS），
**不复用 Differential 的逐点差分**——共模抑制的前提是同步采集，先后测量不成立。
无时间戳的合并格式（表头 `Scale` / `单位`）暂不接入该链路。

对比模式下每组数据单独填写传播距离（直接在散点图右上角控制组逐组输入，无需弹窗），
散点按各自 `1000/L` 换算为 μrad，结果表含 `Pointing/urad` 与 `L/mm` 两列；
距离必须全填或全空，避免散点纵轴混用 μm/μrad。此逐组距离接口仅 X/Y 插件调用，
其他对比插件仍使用原来的单一传播距离输入框。

### 11. 时间轴自动单位（AxisScale / TimeScale）

时间轨迹图的横轴**不再固定为秒**：按全量数据跨度自动选择便于阅读的时间单位，
标题统一 `Time / <unit>`（`s` / `min` / `h` / `d`；超短脉冲为 `fs` / `ps` / `ns`），与 `Offset / um` 同风格。

- **算法（nice-step 驱动，非固定时长阈值）**：`AxisScale` 从候选步长表
  （长时程为 1/2/5/10/15/30 秒及其 60 倍进阶；脉冲为 1/2/5 × 10ⁿ 秒）中选出使刻度数落在
  3–8 之间的**最大**步长，再由该步长决定显示单位、换算因子、刻度步长与小数位（0–2 位）。
  单位切换是「刻度数字可读性」的结果，避免 `0/1/2 min` 过粗或 `0/120/240 s` 难读。
- **入口**：`TimeScale.forSpan(spanSeconds)`（s/min/h/d）与 `TimeScale.forPulseSpan(spanSeconds)`
  （fs/ps/ns），均为纯函数、委托 `AxisScale`；非法或零跨度回落为最小档。
  新插件若要自动单位，调用入口后用 `ts.scale(t)` 换算横坐标，并同步
  `setXLabel(ts.axisLabel())`、`setXTicksDecimals(ts.decimals)`、`setXTickStep(ts.tickStep)`。
- **缩放行为**：按全量范围**锁定一次**，交互缩放/平移不切换单位（避免拖框时坐标跳变及显示与导出不一致）；
  `Plot.setXTickStep` 保证自定义步长在缩放/平移时仍动态生成刻度与网格。
- **仅作用于绘图层**：底层数据、时间对齐、缺口处理、Log 与 `ResultsTable` 一律保持秒制，
  不改变既有领域口径。
- **适用范围**：Beam Pointing 全系列（单次 / XY / Compare / Diff / PhaseCompare / PhaseDiff / PPT）、
  `PowerStability_`、`PulseDuration_` / `PulseDuration1_`。PPT 一键生成的多阶段图各阶段独立 Auto。
- **测试**：`TimeScaleTest` 与 `AxisScaleTest`（见 `VERIFICATION.md` §5）；调整步长表或单位档须同步补测。

## Gaus 模块（高斯光束 / ABCD 光路）

菜单 `Plugins>LinHua>Gaus`，共 18 个命令，由同名 Python 脚本（`.py`）移植而来；类名沿用脚本名
（小写、无 `_` 后缀），全部实现 `ij.plugin.PlugIn`。输入用 ImageJ `GenericDialog`，
作图复用 `plot/Plot.java` + `PlotUtil`，因此同样遵循上方「作图插件 UI 规范」。

- **单位约定**：几何长度、焦距、曲率半径一律 **mm**；波长在 GUI 中以 **nm** 输入，内部乘 `1e-6` 转 mm
  （默认 2060 nm = 0.00206 mm）。
- **分层**：`GausCore.java` 是纯 Java 计算内核（不依赖第三方库）：轻量复数 `Cx`、ABCD 元件矩阵与级联、
  环形矩阵 `(A+D)/2` 稳定性判据、基模腰斑 `w0 = sqrt(2λ|B|/(π√(4-(A+D)²)))`、复 q 参数
  `q2=(A·q1+B)/(C·q1+D)` 及其腰斑/曲率反解；`GausUtil.java` 提供稳定区间、求根等共用工具；其余为命令类。
- **命令分组**：
  - `abcd1`–`abcd5` / `abcdx` / `abcd_compose`：各腔型 ABCD 矩阵扫描（腰斑 w0、稳定区间、焦距），
    `abcd_compose` 为可交互组合矩阵；
  - `propagate` / `propagate1` / `collimate` / `transform`：自由空间传播、准直、透镜变换；
  - `lens_eq` / `lens_eq1` / `lens_eq2`：等效透镜/反射镜求解 Z1、Z2；
  - `matching` / `matching1`：模匹配四解（含随焦距 F 的变化曲线）；
  - `multipass` / `multipass1`：多程腔（单程矩阵 N 次幂，逐程解 q）。
- 新增命令时记得在 `plugins.config` 加一行，格式见下节。

## KLine 模块（K 线 / 交易标记作图）

菜单 `Plugins>LinHua>Trade>K-Line Trades`（`com.linhua.kline.KLineTrade_`）。读取 Excel 操作记录，
联网抓取标的日 K，绘制蜡烛图 + MA5/10/20/60 + 买入点 B 标记，复用 `plot/Plot.java` 的工具栏
（复原/缩放/平移/导出 PNG·SVG）。

### 输入约定

- **Excel 列顺序**（第一行为表头，空行自动跳过）：`日期 | 股票名称 | 单价 | 股数 | 金额`。
  日期为 **Excel 序列号**（如 46255 = 2026-08-21），`KLineCore.excelSerialToIso` 用 1899-12-30 基准换算；
  serial 1 至 59 因 Excel 闰年 bug 与该基准差一天，本项目数据均在 serial>60，不受影响。
- **方向**：当前表格无方向列，21 笔记录**全部按买入**处理，图上标 `B`。若要支持卖出需扩展表格加方向列。
- **对话框**：股票代码（默认 MSTR）、起止日期 `yyyyMMdd`、「仅用缓存(断网)」复选框。

### 数据源与缓存（重要）

- 多源 fallback 顺序：**东方财富**（secid=105.美股，fqt=0 不复权）→ **Yahoo Finance chart API**
  → **Python 通道**（调本机 `python` 标准库 urllib，应对 Java 直连在代理/VPN 下被拒）→ **本地缓存**。
- **缓存按年份段**：抓「所选年份及前一年」（如选 2026 则抓 2025-01-01 至 2026-12-31），缓存文件位于用户主目录下的 `.linhua/kline/`，命名为 `<SYMBOL>_<year>.csv`（统一格式 `date,open,close,high,low,volume`）。
  前一年既是 MA60 的预热数据，也让同一年内任意日期范围复用同一缓存。
  ⚠️ 不要抓 1990 至 2099 全量：响应体过大在 VPN 下会被截断（`Unexpected end of file from server`）。
- 画图时 `filterBars` 按用户所选日期**本地过滤**，因此缓存与所选起止日解耦，不会出现「选了 6 月却从 8 月画」。
- 抓取期间显示**模态进度框**（SwingWorker 后台抓数），避免用户误以为卡死。

### 作图规则（与雪球 COIN 图对齐的领域约定）

- **蜡烛图**：红涨绿跌（A 股习惯），宽度按相邻 K 线间距自适应。
- **均线预热**：MA 在**完整历史（含前一年）**上计算，再截取显示窗口的 MA 值（`maWithWarmup`），
  因此 MA5/10/20/60 **从第一根 K 线就有值、布满全图**。⚠️ 切勿只在裁剪后的窗口上算均线，
  否则 MA60 前 59 根无值、曲线偏右——这是本次修复的真实 bug。
- **B 标记**：圆角方块(白字 B) + 下方倒三角，三角尖端精确指向**成交价** `t.price`（不是当日最低价）。
- **横轴刻度**：每月第一个交易日一个刻度；首月与跨年(1 月)显示 `YYYY/MM`，其余只显示 `MM`
  （`monthTicks` 纯函数，如 `2026/06, 07, 08, …, 2023/01, 02`）。
- **标题/轴**：标题为股票名，字号与轴标题一致并加粗；X 轴标签 `Date`，Y 轴 `USD` 两位小数。
- **默认保存名**：`figure`（`Plot.saveName`，各插件可 `setSaveName` 覆盖；Trade 插件统一为 `股票名称_图片名称`，前缀取 Excel 股票名称列，如 `MSTR_kline-trade`、`MSTR_price-bucket-spend`、`MSTR_price-box-plot`）。

### 纯逻辑与测试

`KLineCore.java` 是不依赖 UI / 网络 / 第三方库的纯函数集合（日期换算、表格与 K 线解析、
MA 含预热、月份刻度、日期过滤与匹配），全部按 `VERIFICATION.md` 配合成数据单测
（`KLineCoreTest`）；`Plot.java` 改动另配 `PlotTest`（刻度 `-0`、X 标签查找、保存名）。

> **领域规则需人确认**：成交价与日 K 高低价的口径（不复权 fqt=0 已验证 21 笔中 20 笔落在当日区间内，
> 1 笔越界视为盘前盘后/源差异，Log 告警但照常标记）。若数据源复权方式改变须重新确认。

## 新增一个工具

1. 在 `src/main/java/com/linhua/<yourtool>/` 下新建命令类，类名以 `_` 结尾、实现 `ij.plugin.PlugIn`，
   例如 `com.linhua.measure.Measure_.java`。
2. 在 `src/main/resources/plugins.config` 加一行：
   - 与现有命令**同级**（直接挂在 LinHua 下）：
     ```
     Plugins>LinHua, "显示名", com.linhua.<yourtool>.Xxx_
     ```
   - 或归到 LinHua 下的**子菜单**（自动生成子菜单）：
     ```
     Plugins>LinHua><yourtool>, "显示名", com.linhua.<yourtool>.Xxx_
     ```

> ⚠️ **菜单分隔符 `>` 两侧不要加空格！** ImageJ 用 `startsWith("Plugins>")` 这类判断识别子菜单，
> 写成 `Plugins > LinHua`（带空格）会被当成普通菜单名，结果工具直接挂在 `Plugins` 顶级、而 `LinHua`
> 子菜单根本不生成。正确写法一律是 **`Plugins>LinHua`（无空格）**，多级子菜单同理：`Plugins>LinHua><yourtool>`。
> 这是本项目踩过的真实坑，务必照此书写。

> 说明：类名以 `_` 结尾是 ImageJ 在 `plugins/` 目录下**自动发现**插件的约定；只要在 `plugins.config` 中
> **显式注册**，不带 `_` 的类同样可用。现有 `gaus/` 的 18 个命令即属此情况。新工具仍建议遵循 `_`
> 命名以保持风格一致。

## 构建与部署（标准方法）

> 以后说「部署」即按此流程执行：编译整个源码树 → 打 jar → 复制到 ImageJ 的 plugins 目录。

**关键路径（固定）**
- ImageJ 根目录：`C:\Users\hual\ij154-win-java8\ImageJ`
- `ij.jar`：`C:\Users\hual\ij154-win-java8\ImageJ\ij.jar`
- 部署目标：`C:\Users\hual\ij154-win-java8\ImageJ\plugins`
- 编译用 JDK：`C:\Program Files\Eclipse Adoptium\jdk-25.0.3.9-hotspot`（含 `javac` / `jar`）

**步骤（无需联网，直接对本地 ij.jar 编译）**
1. 用本机 `javac` 以 `--release 8` 递归编译 `src/main/java` 下的全部 `.java`，
   classpath 指向本地 `ij.jar`。
2. 把 `src/main/resources/plugins.config` 拷进编译输出目录（jar 根目录需要它来生成菜单）。
3. 用 `jar` 打成 `LinHua_vyyyyMMdd.jar`（日期戳为当日 `yyyyMMdd`）。
4. 将 jar 复制到 `C:\Users\hual\ij154-win-java8\ImageJ\plugins`。
5. 若 ImageJ 已在运行，重启一次以加载新 jar；菜单 `Plugins>LinHua>Plot` / `Plugins>LinHua>Gaus` 即出现。

**一键脚本**
在 `linhua_imj` 目录下执行：

```powershell
powershell -ExecutionPolicy Bypass -File deploy.ps1
```

脚本会自动完成上述 1–4 步（使用独立干净目录 `target\build`，避免混入旧 class），
并把 jar 覆盖部署到 plugins 目录。

> ⚠️ **deploy.ps1 脚本踩过的坑（务必照此维护，否则要么脚本直接解析失败，要么部署出的 jar 是空的）**：
> 这些经验来自一次真实事故——`deploy.ps1` 跑完显示「Deployed」成功，但 ImageJ 启动却报
> `ClassNotFoundException: com.linhua.plot.BeamPointingCompare_`，排查发现 jar 里**根本没有 `.class` 文件**。根因全部出在
> `powershell -File deploy.ps1` 这种非交互运行方式上，已固化为脚本内的防御代码，改动时请勿回头：
> 1. **注释只用 ASCII（英文）**：PowerShell 按系统 ANSI 代码页解析 `.ps1`，一旦写进中文等非 ASCII 注释，
>    UTF-8 字节会被错位解释，偶尔某个字节被当成字符串终结符 `"`，导致整脚本
>    `The string is missing the terminator` 解析失败。原始脚本因此全程用英文注释。若必须写中文，文件须存为
>    **UTF-8 with BOM**，否则照样乱码。
> 2. **`javac` 的输出必须走管道排出**：非交互 `-File` 下，若 javac 的 stdout/stderr 不被消费，它会
>    **静默 `exit 0` 却不产出任何 `.class`**，最终打成空 jar。调用须写成
>    `& $javac ... 2>&1 | Out-String`（或 `| Out-Null`），**不要裸调用** `& $javac ...`。
> 3. **源码清单用 javac `@文件` 传入**：非交互 `-File` 上下文中，把 PowerShell 数组直接展开给 `javac`
>    （即 `& javac ... $srcFiles`）会丢参数；应把源路径逐行写入一个临时 `@文件`，再以 `@清单` 传参。
>    写入用 `[IO.File]::WriteAllLines`（确保落盘），不要在写完后立刻让 javac 读尚未刷新的文件。
> 4. **脚本目录用 `$PSCommandPath` 或 `$MyInvocation.MyCommand.Path` 解析**，比 `$PSScriptRoot` 在
>    `-File` 下更可靠；并加回退，避免目录解析为空导致后续所有路径失效。
> 5. **打包前校验 class 数量**：编译后检查 `target\build` 下 `.class` 个数，为 0 直接中止，
>    这是上述坑的最后一道兜底防线，防止默默打包空目录。

## 本地运行（可选）

```bat
run.bat        # Windows（需 Maven + 联网拉取依赖）
./run.sh       # Linux / macOS
```

生成的 jar 位于 `target/LinHua_vyyyyMMdd.jar`，放入 ImageJ/Fiji 的 `plugins/` 目录即插即用。
