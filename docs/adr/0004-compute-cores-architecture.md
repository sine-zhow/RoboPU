# ADR-0004：计算核心模块架构（七域异构 18 模块、M/T/O/R 指标分级、30 W 全配置、内存维持 8533）

- 状态：已接受（设计决策记录）
- 日期：2026-12-19
- 关联：[`docs/specs/compute-cores.md`](../specs/compute-cores.md)（完整工作说明书，29 章）、[ADR-0001](0001-xcore-x1plus.md)（X-Core / X1+ 演进、VLEN 方案 A、25 W 推荐配置）、[ADR-0002](0002-comm-storage-architecture.md)（通信存储、LPDDR5X-8533）
- 适用：RoboRV-X1+ 演进配置（15 物理核 / 14 逻辑上下文）；多数原则同样适用基线 X1

## 背景

X1+ 在基线 14 核之外引入 X-Core，并形成高性能通用、实时、安全与管理、AI、感知、专用数学、图形（可选）七个计算域共 18 个计算/加速/控制模块。必须回答：各模块到底为谁服务、用什么指标验收（不是所有模块都追求最高主频/IPC/算力）、模块间如何交换任务与数据、实时与安全域如何不被高性能域干扰、整芯片功耗/带宽/面积如何闭合、哪些自研哪些采购、可选模块何时裁剪。本 ADR 记录工作说明书（RRV-X1P-ARCH-COMPUTE-001 V0.1）集成时的关键取舍，并衔接 ADR-0001/0002 已有决策。

## 决策

### D1：指标按 M/T/O/R 分级，各核主验收指标不同

所有计算模块的设计指标必须服务于模块的实际工作目的。指标四级：**M** 必须实现（不满足不能验收）、**T** 设计目标（可经评审调整）、**O** 可选、**R** 研究（实验验证收益后再定）；并区分 **Peak / Sustained / Worst-Case** 性能，不以峰值冒充持续性能。各核主验收指标不同：

- X-Core：单线程复杂任务完成时间（非峰值 IPC）；
- P-Core：多线程持续吞吐；
- E-Core：单位任务能耗；
- RT-Core：最坏执行时间 WCET + Blocking + Interference ≤ Deadline；
- NPU：实际模型推理性能（Batch=1 优先，非峰值 TOPS）；
- Safety-Core：可靠性与故障响应时间（按 FTTI）。

**本文所有频率/面积/功耗/延迟均为架构阶段目标或预算，非流片验证数据。**

### D2：七计算域 18 模块，15 物理核 / 14 逻辑上下文

| 计算域 | 模块（数量 / 状态） |
|---|---|
| 高性能通用计算 | CPU-X(1,M)、CPU-P(4,M)、CPU-E(4,M) |
| 实时计算 | CPU-RT(4,M) |
| 安全与管理 | CPU-S(2 物理核锁步,M)、CTRL-PMU(1,M) |
| 人工智能 | ACC-NPU(1 集群 4 子阵列,M)、CTRL-AIC(1,M，属 NPU) |
| 感知 | ACC-ISP(2,M)、ACC-IPE(1,M)、ACC-DSP(1,T)、ACC-VCU(1,T) |
| 专用数学 | ACC-RMU(1,R)、ACC-MFU(1,O) |
| 图形（可选） | ACC-GPU(0～1,O) |

ACC-VPU 属 CPU 内部执行单元；CTRL-RCE（实时通信）、CTRL-DMA（多通道数据搬运）为通信/搬运引擎。基准 **15 个主要 CPU 物理核心**（1X+4P+4E+4RT+2Safety），Safety 双核锁步提供 **14 个独立逻辑执行上下文**。PMU 等管理微控制器不计入对外公布核心数，但面积/功耗计入整芯片预算。

### D3：各核一句话定位与关键指标

- **X-Core**：最短时间完成最复杂串行计算。RV64GCV 乱序 8-wide，3.0 GHz，ROB 384～512，RVV 2×256，L2 2～4 MiB，4～7 W。详见 [ADR-0001](0001-xcore-x1plus.md) 与 `docs/specs/xcore.md`。
- **P-Core**：高持续吞吐完成并行通用计算。乱序 4～6-wide，2.0～2.5 GHz，RVV 2×256，L2 1 MiB/核，集群 5 W。
- **E-Core**：最低合理能耗维持系统运行。双发射顺序，1.2～1.5 GHz，VLEN 256/DLEN 128，共享 L2 2 MiB，集群 1.5 W。Stage0 单周期 RV64I 已跑通（[ADR-0003](0003-ecore-stage0-single-cycle.md)）。
- **RT-Core**：关键周期计算在截止时间前完成。RV64IMAFDC 顺序，600 MHz 固定，TCM 128+256 KiB/核 SECDED，共享 4 MiB RT SRAM。
- **Safety-Core**：独立承担系统健康与故障管理。RV32IMAC 双核锁步，独立 Boot ROM/SRAM/时钟/电源/复位域。
- **NPU**：高能效完成大规模 AI 推理。4×64×64 INT8 @1 GHz，32 TOPS 级，16 MiB SRAM，Batch=1 优先，5.5 W。
- **VPU**：高效通用向量/数值计算。RVV 1.0，VLEN 256/ELEN 64，X/P 2×256、E 1×128；应用核合计 FP64 232 / FP32 464 GFLOPS。

### D4：X1+ 典型综合功耗目标 30 W，落定 ADR-0001 条件分支

工作说明书 §24.1 给出 X1+ 典型综合功耗约 **30 W**（已分配 28.1 W + 预留 1.9 W）。这落定 ADR-0001 的条件分支：

- 散热系统允许 ~30 W：保留完整 **1X + 4P + 4E + 4RT + 2Safety**；
- 若整芯片仍约束 25 W：按 ADR-0001 推荐 **1X + 3P + 4E + 4RT + 2Safety**，并实施整芯片动态功耗预算管理（CPU/NPU/其他计算域联合调节）。

RMU/MFU/GPU 未计入 30 W 预算；可选模块进入正式设计须重新评审功耗。30 W 为架构预算，须 R1 数值建模 + 热仿真闭合（ISSUE-009 P0）。

### D5：内存维持 ADR-0002 的 LPDDR5X-8533，6400 作基线/降速档

工作说明书原始稿 §24.2 以 LPDDR5X-6400 128 bit（峰值 102.4 GB/s）为基准，70 GB/s 综合预算下利用率约 97.7%，无裕量。**集成时按用户决策维持 ADR-0002 选定的 LPDDR5X-8533 128 bit**：

- LPDDR5X-8533：峰值 136.53 GB/s，70% 有效 95.57 GB/s → 70 GB/s 利用率约 **73.2%**，预留突发空间；
- LPDDR5X-6400：峰值 102.4 GB/s，70% 有效 71.68 GB/s → 70 GB/s 利用率约 **97.7%**，作基线 X1 / 低成本降速档。

与 ADR-0002 D5「优先设计支持 8533，允许低成本产品降速运行」一致。已在 compute-cores.md §24.2 与 README 附录 C.4 注明原稿 6400 集成时上调。70 GB/s 为本工作说明书综合预算口径，与 ADR-0002 的 67 GB/s 高负载 Traffic Model 为不同统计口径，须 R1 统一复核。

### D6：应用核统一架构 VLEN 256（E-Core 物理 DLEN 128）

与 ADR-0001 方案 A 一致：X-Core/P-Core VLEN 256 / DLEN 2×256，E-Core 架构 VLEN 256 / 物理 DLEN 128。统一 VLEN 简化 OS 调度与软件生态（RISC-V 不允许活动向量状态线程在不同 VLEN 核心间无条件迁移）。代价：E-Core 向量面积/功耗略增（ISSUE-010 P1 复核）。

### D7：RT/Safety 域物理隔离 + 统一计算接口

- **RT-Core** 不依赖共享 DRAM 带宽预算与 Linux/NPU 调度；硬实时任务驻留 TCM/实时 SRAM，独立 RT NoC（TDMA/固定优先级，WCET 可分析）。高层计算结果须带时间戳与有效期，RT 按预定义行为处理数据未更新。
- **Safety-Core** 独立 Boot ROM/SRAM/时钟/电源/复位域，双核锁步，按 FTTI 定故障响应。
- **统一接口**：任务描述符 14 字段（地址须明确 PA/VA/IOVA）；统一任务状态机 CREATED→QUEUED→READY→RUNNING→COMPLETED/ERROR/TIMEOUT/CANCELLED；统一数据交换 12 字段（**原始采集时间 ≠ 算法完成时间**）；统一单位/坐标系/内存排列。任务分配矩阵以 ◎○△— 标注首选/辅助/可执行/不建议。

### D8：自研聚焦差异化，可选模块按收益裁剪，P0 问题先解决

- **自研重点**：X/P/E/RT/Safety 核微架构、NPU 数据通路与 AIC、ISP/IPE 后端、RMU 数学单元、统一任务/数据接口、Performance Monitor。**采购**：LPDDR5X PHY+Controller、PCIe/USB/UFS/MIPI PHY、CAN FD IP、SRAM Compiler、PLL 等（与 ADR-0002 自研/采购分界一致）。
- **裁剪顺序**（功耗/面积超预算时）：GPU(O) → MFU(O) → DSP(T，评估低功耗 RVV 替代) → VCU(T) → RMU(R，先验证端到端收益)；M 级模块不可裁剪。
- **P0 问题**（主架构冻结前解决，ISSUE-001/002/004/005/009/010/011/012/013）：8-wide XC1 收益、P-Core 双 256 FMA 与 5 W 预算、RT 600 MHz 真实 WCET、32 TOPS NPU 与 128 bit 内存匹配、多摄像头/AI/存储带宽竞争、30 W 热闭合、实时域与高性能域最大干扰、安全域独立性与功能安全指标、应用核 ISA 与 OS 调度兼容。

## 后果

- 正面：各模块职责与验收指标清晰，避免「唯峰值论」；RT/Safety 隔离保障确定性；功耗/内存与 ADR-0001/0002 衔接一致；可选模块裁剪路径明确。
- 负面/风险：30 W 全配置热闭合与 >50 MiB 片上存储面积/漏电需专门分析；70 GB/s 与 67 GB/s 两套带宽口径须统一；8-wide X-Core 与双 256 FMA P-Core 的收益/功耗须 DSE 验证；多模块统一接口的实现与验证复杂度高。
- 后续工作：各模块详细微架构规格（ecore/rtcore/pcore/npu 优先）；R1 用 Wolfram/uv 复核 30 W 功耗与 70 GB/s 带宽预算并统一口径；R2 DSE 验证 X-Core/P-Core 设计点；P0 问题逐项闭环；与 ADR-0001/0002 联合评估 X1+ 立项（R4）。