# 2026-12-19 计算核心模块设计工作说明书集成（第 6 篇）

## 本次完成

- **docs/specs/compute-cores.md**：将用户提交的《RoboRV-X1+ 智能机器人 SoC 计算核心模块设计工作说明书》（RRV-X1P-ARCH-COMPUTE-001 V0.1，29 章 18 模块）全文润色入库。覆盖七计算域全部模块（CPU-X/P/E/RT/S、VPU/NPU/DSP/ISP/IPE/VCU/RMU/MFU/GPU、AIC/RCE/PMU/DMA）的职责、M/T/O/R 指标分级、接口规范、任务分配矩阵、功耗/带宽/面积预算、交付与评审要求、ISSUE-001～014。
- **docs/adr/0004-compute-cores-architecture.md**：记录关键决策 D1～D8（指标分级原则、七域 18 模块、各核定位、30W 功耗落定、内存维持 8533、VLEN 统一、RT/Safety 隔离、自研 vs 采购）。
- **README.md 附录 C**：计算核心工作说明书决策摘要（C.1～C.6），与附录 A（X-Core 微架构）、附录 B（通信存储）互补；同步目录与仓库结构树。

## 与既有 ADR 的衔接（关键取舍）

- **功耗（D4）**：本文 §24.1 定 X1+ 典型综合功耗约 **30 W**（28.1 分配 + 1.9 预留），落定 ADR-0001 的条件分支——散热允许 30 W 保留完整 1X+4P+4E+4RT+2Safety；若仍约束 25 W 则按 ADR-0001 用 1X+3P+4E。RMU/MFU/GPU 未计入，可选模块进入正式设计须重审功耗。
- **内存（D5）**：本文原始稿 §24.2 以 LPDDR5X-6400（102.4 GB/s）为基准，70 GB/s 预算下利用率约 97.7% 无裕量。**按用户决策维持 ADR-0002 选定的 LPDDR5X-8533**（136.53 peak / 95.57 eff，70 GB/s→73.2%），6400 作基线 X1/低成本降速档；已在 §24.2 与附录 C.4 注明集成时上调。
- **VLEN（D6）**：应用核统一架构 VLEN 256（E-Core 物理 DLEN 128），与 ADR-0001 方案 A 一致。

## 验证证据

- 文档类交付，无 RTL 改动。compute-cores.md 全 29 章结构完整；ADR-0004 与 README 附录 C 交叉引用一致（spec §24.2 / ADR-0002 / ADR-0001）。
- 数值核对：70/95.57≈73.2%（8533）、70/71.68≈97.7%（6400）；功耗 28.1+1.9=30.0 W；应用核 FP64 232 / FP32 464 GFLOPS 与 xcore.md 一致。

## 提交

- `ba042d0` docs: compute-cores.md（29 章）+ ADR-0004 + README 附录 C（3 文件 +1807 行）。
- STATUS/ROADMAP/本篇日志随后续 `docs(progress):` 提交入库。

## 阻塞与下一步

- 阻塞不变：RISC-V 交叉编译器（sudo 需用户执行）、CUDA Toolkit 待安装；build.mill.tmp 待批准清理。
- 下一步：compute-cores 各模块详细微架构规格（ecore/rtcore/pcore/npu 优先）；R1 用 Wolfram/uv 复核 30W 功耗与 70 GB/s 带宽预算；P0 问题（ISSUE-001/002/004/005/009/010/011/012/013）须主架构冻结前解决。