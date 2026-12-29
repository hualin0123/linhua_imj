# AI 上手说明（LinHua ImageJ 工具集合）

> 本文只记录**从代码里读不出来**的内容：产品意图、领域约定来源、故意不做的范围、当前缺口与待确认项。
> 实现细节看源码与测试，规则正文看 `VERIFICATION.md`。本文不替代那两份文件。
> 本仓库没有独立的路线图问答存档；已固化的经验随 README「构建与部署」与 `VERIFICATION.md` §6 内嵌。

## 1. 这个工具集合是做什么的

`linhua_imj` 是一组 ImageJ 1.x 插件，顶层菜单 `Plugins>LinHua`，下设 `Plot`、`Gaus`、`Trade` 三个子菜单。
它不是单一实验链路，而是把常用测量与作图工具收在同一个仓库里，共用自绘图表库 `plot/Plot.java` 与极简 `io/` 读写层。

- **Plot**：通用图表库 `Plot.java` 加各测量命令，包括 Beam Pointing 单次 / 多文件对比 / 差分、M²、多线与多组拟合、输出功率、脉冲时长、功率稳定性、光谱、吸收效率与吸收截面等。
- **Gaus**：18 个 ABCD 光路命令，由同名 Python 脚本移植，纯计算内核 `GausCore.java` 负责复 q 参数、元件级联、稳定性判据与腰斑 / 曲率反解。
- **Trade / KLine**：读 Excel 操作记录，联网抓日 K，画蜡烛图 + MA5/10/20/60 + 买入标记，复用 `Plot.java` 的工具栏。
- 支撑层：`fit/` 曲线拟合，`io/` xlsx/csv 读写，均为不依赖第三方库的纯 Java 实现。

## 2. 新 AI 对话的阅读顺序

### 2.0 AI 协作协议（最高优先级）

- 协作协议正文见 `VERIFICATION.md` §8.1；部署流程正文见 `README.md`「构建与部署（标准方法）」及其中的 `deploy.ps1` 防御经验。本文不重复协议与部署细节。

1. `README.md`：目录结构、作图 UI 规范、三个模块的领域约定、部署流程。**顶部强制链式指向 `VERIFICATION.md`**。
2. `VERIFICATION.md`：规则正文。重点关注 §3 固化领域规则、§4 真实数据验收、§6 案例复盘、§7 强度分级、§9 旧代码存量。
3. 本文：意图、领域约定来源、当前缺口与待确认项。
4. 按改动范围读测试：`src/test/java/com/linhua/{plot,kline}/`。测试是规则被写成断言的地方，比实现代码更能说明哪些行为是故意的。
5. 最后才读具体实现。不要反过来：先读实现容易把现状误认成设计。

## 3. 用户工作流（数据怎么流动）

- **Beam Pointing**：用户选 CSV（旧合并格式或新 CCD `x.csv` / `y.csv` 分开导出），`BeamPointingCore` 统一解析含日期的时间戳并保证跨午夜单调递增。单次作图输出 X–Y 散点与 RMS 圈；对比模式按相对时间叠加，可逐组输入传播距离换算 μrad；差分模式先做时间对齐，再逐点相减。
- **Gaus**：用户在 `GenericDialog` 输入几何长度 / 焦距 / 曲率半径（mm）与波长（nm，内部乘 `1e-6` 转 mm），`GausCore` 算 q 参数与 ABCD 级联，命令类复用 `Plot.java` 作图。
- **KLine**：Excel 第一行为表头，列序 `日期 | 股票名称 | 单价 | 股数 | 金额`，日期取 Excel 序列号；`QuoteFetcher` 按东方财富 → Yahoo → Python 通道 → 本地缓存的顺序抓日 K，缓存按年份段落 `~/.linhua/kline/`；`KLineCore` 做日期换算、带预热均线、月份刻度与日期过滤；最终画蜡烛图 + B 标记。

## 4. 已固化的决策与“不要做”清单

- AI 不得违背的领域规则，见 `VERIFICATION.md` §3：共模抑制增益恒为 `k=1`、直接逐点相减，不做最小二乘增益拟合；`corr < 0.3` 必须告警；缺口一律置 `NaN`，不插值伪造；时间戳含日期且跨午夜单调递增。
- KLine 的口径：日 K 取不复权（`fqt=0`）；当前 21 笔操作记录无方向列，全部按买入标 `B`；MA5/10/20/60 必须在含前一年的完整历史上预热，再截取显示窗口；B 标记尖端指向成交价而非当日最低价；缓存只抓所选年份及前一年，不抓 1990 至 2099 全量。
- 作图 UI：`Plot.java` 自绘图表统一由 `PlotUtil` 配色与标记；图标工具栏只放图标，选项控件放第二条工具条；RMS 抖动值写在图例里并随坐标轴单位动态显示 `um` / `urad`。
- 时间轴自动单位：由 `AxisScale` / `TimeScale` 的 nice-step 算法按全量跨度决定 `s / min / h / d`（脉冲为 `fs / ps / ns`），**不按固定时长阈值硬切、不随交互缩放跳变**；标题统一 `Time / <unit>`；换算只在绘图层，底层秒制与差分/缺口/统计口径不变。详见 README「作图插件 UI 规范」§11。
- Gaus 的单位约定与命令分组见 README「Gaus 模块」；新命令要在 `plugins.config` 注册。
- `deploy.ps1` 的五条防御经验不得回头：注释只用 ASCII 或改成 UTF-8 with BOM；`javac` 输出必须走管道消费；源码清单用 `@文件` 传入；脚本目录用 `$PSCommandPath` 解析；打包前校验 class 数量不为 0。这些来自一次空 jar 事故，详见 README「构建与部署」。

## 5. 当前已知缺口与待你确认

- 真实数据抽看无法自动化，`VERIFICATION.md` §4 要求人确认 Compare 两曲线之差是否等于 Differential 曲线。
- 凡涉及“期望值”的断言，按 `VERIFICATION.md` §3 须由领域负责人审阅确认；AI 测试的盲区在这里。
- KLine 成交价与日 K 高低价的口径：21 笔中 20 笔落在当日区间内，1 笔越界按盘前盘后 / 源差异处理并告警；若数据源复权方式改变，须重新确认（README「KLine 模块」）。
- 本规范向前约束，不回溯为现有 44 个类补测试；但旧代码被改动或出现 bug 时须顺带补合成数据测试（`VERIFICATION.md` §9）。

## 6. 路线图资料（已内嵌）

本仓库没有独立的路线图问答存档。已固化的实施经验随 README「构建与部署」的 `deploy.ps1` 事故复盘与 `VERIFICATION.md` §6 的 2026-11 增益 bug 案例进入仓库，不再依赖仓库外文档。

## 7. 基线、快照与部署约定

- 本仓库没有能力矩阵或黄金快照；回归手段是 `mvn test` 与 `VERIFICATION.md` §5 列出的测试文件（含 `TimeScaleTest` / `AxisScaleTest` 对时间轴自动单位的覆盖）。
- 改动 `com.linhua.*` 后：`mvn test` 必须通过、静态检查 0 error；打包与部署按 `README.md`「构建与部署（标准方法）」执行，一键脚本为 `deploy.ps1`，本文不重复。
- 改动 `deploy.ps1` 时须逐条核对 §4 的五条防御经验；部署后确认菜单 `Plugins>LinHua>Plot` / `Gaus` 出现。

## 8. 让本文真正生效

`VERIFICATION.md` §8 已指出文件不会自己被读。README 顶部已把阅读顺序串为 README → VERIFICATION → 本文；最可靠的方式仍是在 CodeBuddy 里配置工作区规则：

> 改动 `com.linhua.*` 前，先读 `README.md`、`VERIFICATION.md` 与 `AI_ONBOARDING.md`，遵守其中的验证约定与领域规则。

没有这条规则时，新对话仍可能只凭代码现状开工，从而违背已固化的约定。
