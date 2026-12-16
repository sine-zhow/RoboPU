# cores/xcore — X-Core 超高性能核（RoboRV-XC1）

> **状态：架构探索（X1+ 演进方案）**，尚无 RTL。完整微架构规格见
> [`docs/specs/xcore.md`](../../../docs/specs/xcore.md)，决策记录见
> [`docs/adr/0001-xcore-x1plus.md`](../../../docs/adr/0001-xcore-x1plus.md)，
> 产品定位见根 [`README.md`](../../../README.md) 附录 A。

## 定位

机器人系统的**低延迟通用计算中心**：运动规划、运动学/动力学、MPC/QP、
非线性优化、稀疏矩阵、SLAM 图优化等难以大规模并行化的串行关键路径。
不取代 NPU（密集并行），也不取代 RT-Core（硬实时截止）。

## 关键设计点（XC1）

| 项 | 值 |
|---|---|
| ISA | RV64GCV + H，RVA23S64 兼容性目标 |
| 执行 | 8 宽解码/提交，乱序，ROB 384～512，无 SMT |
| 主频 | 持续 3.0 GHz / 短时 3.5 GHz（5/6 nm） |
| 浮点 | 2×FP64 FMA + DIV/SQRT，严格 IEEE 754 |
| 向量 | RVV 1.0，VLEN 256，2×256-bit FMA + Permute + Reduction |
| 访存 | 3 Load / 2 Store，LQ 160 / SQ 96 |
| Cache | L1I/L1D 64 KiB，私有 L2 2 MiB（探索 4 MiB），共享 L3 16～32 MiB |
| 模式 | Performance / Low-Latency / Energy（不声称硬实时） |
| 预算 | 持续 4～7 W，面积 8～15 mm²（含私有 L2，早期估算） |

## 子目录

| 目录 | 内容 |
|---|---|
| `frontend/` | 取指、分支预测（TAGE-SC-L 类）、解码、uop cache |
| `backend/` | 重命名/分派、ROB、分布式调度器、发射、提交 |
| `fpu/` | 标量 FP64/FP32 FMA、DIV/SQRT、Convert/Compare |
| `vector/` | RVV 执行：双 256-bit FMA、Permute、Gather/Slide/Reduction |
| `lsu/` | Load/Store 管线、LQ/SQ、MSHR、预取 |
| `l2/` | 私有 L2（Way Partition / Locking / ECC） |
| `rmu/` | 小矩阵协处理器接口（预留，Benchmark 确认后再实现） |

## 约定

- 遵循 `hardware/README.md` 的模块约定：独立可综合单元，接口走 `lib/`。
- 设计空间探索（gem5/ChampSim/BOOM 等）与 benchmark 结果落位
  `models/` 与 `verification/benches/xcore/`，RTL 结论以 DSE 数据为准。
