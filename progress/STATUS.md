# 当前状态（STATUS）

> 更新日期：2026-12-21 ｜ 当前阶段：**M0 架构与规格冻结（进行中）；E-Core Stage0 RV64I → Stage1 RV64M → Stage2 RV64A → Stage3 RV64C 已实现（rv64ui 55/55 + rv64um 13/13 + rv64ua 19/19 + rv64uc 1/1，M1 前置）；ecore.md 实现规格 v0.1 与注释规范 conventions.md 已成文**
> 维护协议见 `README.md`；本文件就地覆盖更新，历史见 `log/`。

## 里程碑进度

- 主线：M0 进行中（总体方案、X-Core、通信与存储、计算核心工作说明书、OS 架构规格、E-Core 实现规格 ecore.md 已成文；rtcore/pcore/npu 详细微架构规格未开始），M1～M6 未开始。**E-Core Stage0 RV64I 冒烟 PASS（f3a3518）+ rv64ui 55/55（09c3c1a）；Stage1 M 扩展：rv64um 13/13（2ab5b9c）；Stage2 A 扩展：rv64ua 19/19（0fb09ee）；Stage3 C 扩展：rv64uc 1/1（d4f5b5c）**，RV64IMAC 四阶段齐备；注释规范化（0b0dc59）后全套回归无退化。
- 支线：R1～R4 未开始。

## 模块状态

| 模块 | 状态 | 备注 |
|---|---|---|
| 总体设计方案（根 README.md） | 完成 | 18 章 + 附录 A（X-Core）+ 附录 B（通信与存储）+ 附录 C（计算核心），提交 c3c12cb / 493b68d / 76da1f6 / ba042d0 |
| docs/specs/xcore.md + ADR-0001 | 完成 | X-Core 规格为设计目标，待 R2 DSE 验证 |
| docs/specs/comm-storage.md + ADR-0002 | 完成 | 30 章：三平面 NoC、Directory 一致性、LLC、LPDDR5X-8533、DMA/IOMMU、TSN/GTU、ECC/CDC、五大自主 IP；带宽与一致性参数待 R1 建模复核 |
| docs/specs/compute-cores.md + ADR-0004 | 完成 | 29 章 18 模块工作说明书：七域异构、M/T/O/R 指标分级、接口规范、任务矩阵、30W 功耗（落定 ADR-0001）、内存维持 8533（ADR-0002）；待 R1 复核功耗/带宽口径 |
| docs/specs/os-architecture.md + ADR-0006 | 完成 | 18 章三域 AMP：Linux SMP 9 hart（cpuset/EAS/SCHED_DEADLINE）+ Zephyr×4 每核一实例 + Safety 裸机；跨域无锁环协议、中断分域、总线配置权、启动顺序；设计提案 v0.1，T 级参数待冻结，OS-001～010 开放 |
| docs/specs/ecore.md | 完成（实现规格 v0.1） | 当前单周期 RV64IMAC 实现规格：ISA/微架构/接口编码/指令细节/验证证据/EC-GAP-01~15 差距/演进路线/需求追溯（0b0dc59）；与 compute-cores §5 目标规格的差距已明列 |
| docs/conventions.md | 完成 | RTL/testbench/脚本注释规范 v0.1（四层注释结构、审校清单）；Stage0～3 RTL/tb/脚本注释已规范化（仅注释改动，0b0dc59） |
| docs/specs/ 其余模块规格 | 部分 | 系统级 compute-cores.md 已覆盖全部计算模块；E-Core 实现规格 ecore.md v0.1 已成文；详细微架构规格 M0 剩余：rtcore / pcore / npu |
| hardware/（子目录） | 部分 RTL | noc/memory/peripherals/media/lib 五域骨架 + 分域 README（76da1f6）；**cores/ecore 有 Stage0 单周期 RV64I RTL + Stage1 M + Stage2 A + Stage3 C 扩展（RV64IMAC）**（f3a3518/2ab5b9c/0fb09ee/d4f5b5c）；Stage0～3 RTL 注释已按 conventions.md 规范化（仅注释改动，0b0dc59）；mill 构建链已通（build.mill + Chisel 7.17.0） |
| verification/（含 benches/xcore） | 部分建成 | verilator/ecore 冒烟 PASS(11)；difftest ISS 差分 PASS(94)；riscv-tests rv64ui 55/55 + rv64um 13/13 + rv64ua 19/19 + rv64uc 1/1 PASS（最小 CSR-free env + tohost tb + 字节粒度取指，ADR-0005）；注释规范化后四套件+冒烟+ISS 定向全套复跑同结果（0b0dc59）；QEMU 差分/formal 待建 |
| software/ | 骨架 | 交叉编译器已装（gcc-riscv64-unknown-elf 14.2.0，2026-12-19）；bootrom/firmware 未开始 |
| models/ | 骨架 | Wolfram/uv 可用；CUDA 待装 |
| scripts/、third_party/ | 骨架 | 按需填充 |
| progress/ 进展记录体系 | 完成 | 协议 + ROADMAP + STATUS + 日志；README/AGENTS.md 已挂接 |
| dashboard/ 可视化看板 | 完成 | Vite + 原生 TS 静态快照看板（3ee1fec）；数据源为本目录与设计文档，文档变更后需同步 `dashboard/src/data.ts` |

## 阻塞项

| 阻塞 | 影响 | 解除条件 |
|---|---|---|
| ~~RISC-V 交叉编译器未安装~~ | — | 已解除（2026-12-19 用户 apt 安装 gcc-riscv64-unknown-elf 14.2.0） |
| CUDA Toolkit 未安装 | models/cuda 实验 | 用户批准安装 |

## 下一步（按优先级）

1. E-Core：Stage0/1/2/3（RV64IMAC）与实现规格 ecore.md 已成文；下一步译码合规收口（EC-GAP-07/08 非法子编码检查 + `!halt` 写门控 + 负面测试）、QEMU commit 迹差分框架、流水线化/总线选型评估（先立 ADR）。
2. M1 准备：`hardware/lib/` 接口草案（fifo/arbiter/ecc/cdc/crc/bus 子目录已就位）+ mill 构建定义；内部总线选型（TileLink vs AXI）如需偏离 comm-storage 约定另立 ADR。
3. R1：用 Wolfram/uv 复核 X-Core 峰值算力/功耗预算，以及 comm-storage 的 67 GB/s 流量模型与 8533 带宽结论。

## 最近提交

| 提交 | 内容 |
|---|---|
| 0b0dc59 | 注释规范 conventions.md + E-Core Stage0～3 注释规范化（仅注释）+ `docs/specs/ecore.md` 实现规格 v0.1 |
| d4f5b5c | E-Core Stage3 C 扩展（RV64C 压缩指令）+ rv64uc 1/1 PASS + ADR-0003 增补 |
| 0fb09ee | E-Core Stage2 A 扩展（RV64A 22 条）+ rv64ua 19/19 PASS + ADR-0003 增补 |
| 2ab5b9c | E-Core Stage1 M 扩展（RV64M 13 条）+ rv64um 13/13 PASS + ADR-0003 增补 |
| 72c1157 | OS 三域 AMP 架构规格（os-architecture.md 18 章 + ADR-0006 + README 附录 D + 第 8 篇日志） |
| 09c3c1a | riscv-tests rv64ui 全量回归 55/55 PASS（最小 CSR-free env + tohost tb + 存储模型修复）+ ADR-0005 |
| ba042d0 | 计算核心模块设计工作说明书（29 章 18 模块）+ ADR-0004 + README 附录 C |
| 19a1019 | 修复 W 扩展 sext32 缺陷 + RV64I 全指令 ISS 差分覆盖（PASS 94）+ ADR-0003 增补 |
| f3a3518 | E-Core Stage0 单周期 RV64I 核 + Verilator 冒烟测试通过 + ADR-0003 + mill 构建链 |
| 3ee1fec | dashboard 可视化看板（设计目标 + 项目进展，Vite + 原生 TS，11 文件 +2014 行） |
| 304c41c | progress：通信存储收尾 STATUS 更新 + 第 3 篇日志 |
| 76da1f6 | 通信与存储系统规格 + ADR-0002 + README 附录 B + hardware 五域子目录骨架 |
| 108c929 | progress 进展记录体系（协议 + ROADMAP + STATUS + 日志） |
| 493b68d | X-Core 规格 + ADR-0001 + README 附录 A + xcore 目录骨架 |
| c3c12cb | 项目初始化：设计方案 README + 全仓库骨架 + .gitignore |