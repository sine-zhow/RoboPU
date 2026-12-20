# 2026-12-20 操作系统三域 AMP 架构规格成文（第 8 篇）

## 本次完成

- 回答用户五问（核心分配/进程线程/内存管理/总线设置/中断处理），产出完整 OS 架构规格并入库：
  - `docs/specs/os-architecture.md`：18 章 + 五问速查（v0.1 设计提案，T 级参数待评审冻结）。
  - `docs/adr/0006-os-amp-architecture.md`：D1～D8 关键决策（含备选被否理由）。
  - `README.md` 附录 D：三域拓扑 / 五问速查 / 启动与失效 / 现状声明；目录与 specs 树同步。

## 关键决策（用户拍板）

- **Linux SMP + RTOS AMP**（否单一 PREEMPT_RT Linux / seL4 / 全自研）：应用域 Linux SMP 覆盖 X+P+E 9 hart；实时域 Zephyr ×4 每核一实例（AMP 非 SMP）；Safety 裸机循环执行体（RV32IMAC 锁步，不跑通用 OS）。
- **RT 基座选 Zephyr**（否 FreeRTOS / 自研）：RISC-V 支持成熟、DT 驱动模型、OpenAMP/rpmsg、EtherCAT/TSN 生态；代价是 I-TCM 128 KiB footprint 需裁剪审计（OS-006）。
- Linux 容量不对称调度：cpuset 四分区（critical=X 专核 / performance / general / housekeeping=E）+ EAS + SCHED_DEADLINE；VLEN 统一 256（ADR-0001）保证向量线程可迁移。
- 跨域协议：non-cacheable 无锁环 + mailbox 门铃 + 统一数据交换头（compute-cores §21.4）；RT/Safety 不在应用一致性域。
- 总线配置权：OS 配置 RMU QoS/DDR 调度类/IOMMU/中断路由；RT/Safety 最小预留不可被 Linux 削减；DT 单源基线。
- 中断分域：应用 AIA（APLIC+IMSIC）/ RT 专用 <1 μs / Safety NMI 独立；门铃默认路由 E-Core。
- 启动 Safety 先行、Linux 最后；Linux DT 仅 9 hart，RT/Safety 为 reserved-memory + mailbox 节点；Linux 崩溃重启不重置 RT 域。

## 与既有规格衔接

- ISA 分域依据 compute-cores §4/§5/§6/§7（X/P/E RV64GCV 兼容、RT RV64IMAFDC 无 V、Safety RV32IMAC）；硬实时规范 §6.6（零动态分配/零缺页/不等 Linux）直接转化为 RT 域设计铁律。
- 三平面 NoC/一致性域划分依据 comm-storage §2/§9 与 ADR-0002；IOMMU、Mailbox+Shared SRAM、LLC QoS 均引用既有条款。
- ISSUE-013（应用核 ISA 与 OS 调度兼容，P0）与 ISSUE-004（RT WCET，P0）列为 OS-001/OS-002 前置门槛。

## 诚实声明

- 本篇为**设计提案**，非已实现系统：当前 RTL 仅 E-Core Stage0 RV64I（rv64ui 55/55，ADR-0003/0005），X/P/RT/Safety RTL 未开始，Linux SMP/AMP 启动尚不可运行。规格 §15.3 与附录 D.4 均明示。
- 验证路径 V0 QEMU AMP 模型 → V1 Verilator 最小 SoC → V2 域隔离/故障注入 → V3 WCET/抖动实测 → V4 FPGA/硅后；未执行任何运行验证（本篇无代码改动）。

## 提交

- 本篇日志与 STATUS/ROADMAP 更新、规格/ADR/README 随同一 docs 提交入库。

## 阻塞与下一步

- OS 落地前置：E-Core ISA 达标（M/A/C/V，todo#24）、X/P/RT/Safety RTL、SoC 中断架构 ADR（OS-003）、物理地址映射冻结（OS-004）。
- 近期主线不变：E-Core M/A/C 扩展 + rv64um/ua/uc 回归；QEMU commit 迹差分框架。