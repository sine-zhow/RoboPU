# ADR-0001：引入 X-Core，定义 RoboRV-X1+ 演进探索方案

- **状态**：Proposed（架构探索，未进入 RTL 实施）
- **日期**：2026-12-16
- **关联**：[`docs/specs/xcore.md`](../specs/xcore.md)、根 `README.md` 附录 A

## 背景

机器人算法中存在大量难以并行化的串行关键路径（运动规划、MPC/QP、
动力学、SLAM 图优化等）。按 Amdahl 定律，当算法 80% 可并行、20% 串行时，
8 核加速比 3.33，而「8 核 + 串行部分性能翻倍」可达 5.0（理想化示例，
未计迁移/通信开销）。增加普通核心对这类负载收益递减，专用超大核
（X-Core，RoboRV-XC1）填补 NPU 与 RT-Core 之间的低延迟通用计算空缺。

## 决策

1. **X1+ 为演进探索方案，基线 X1（14 核）规格不变**。X1+ = 15 物理核心
   （1X + 4P + 4E + 4RT + 2Safety），XC1 关键规格见 `docs/specs/xcore.md`。
2. **VLEN 采用方案 A**：应用核心（X/P/E）统一架构 VLEN = 256 bit，
   以执行通路宽度 DLEN 分级（X/P 2×256，E 128 多周期）。
   理由：RISC-V 不允许活动向量状态线程在不同 VLEN 核心间无条件迁移，
   统一 VLEN 简化 OS 调度与软件生态。代价：E-Core 向量面积/功耗略增。
   备选方案 B（E 保持 VLEN 128 + 调度域绑定）被否：软件复杂度更高。
3. **25 W 功耗约束下推荐 1X + 3P + 4E + 4RT + 2Safety**，配合整芯片
   动态功耗预算（CPU/NPU 联合调节）。直接加 XC1 的增量 4.7～8.8 W，
   X1+ 典型预算 26.2～30.3 W；散热允许 ~30 W 时可保留 1X + 4P + 4E。
4. **RMU 小矩阵协处理器只预留低延迟接口**，是否集成由机器人专属
   benchmark（小矩阵 FP64、四元数、Eigen 等）数据决定，不预先承诺。
5. **无 SMT**：单线程延迟与确定性优先，避免 SMT 带来的资源争用抖动。
6. **XC1 不声称硬实时能力**：乱序 + 推测 + Cache 本质不可静态定界；
   以 Performance / Low-Latency / Energy 三模式改善延迟稳定性，
   硬截止任务仍归 RT-Core（TCM + 隔离 RT NoC）。

## 后果

- 面积 +8～15 mm²（含私有 L2），需叠加基线 120～150 mm² 目标重新评估。
- E-Core 在 X1+ 中变为 VLEN 256 / DLEN 128，与基线「VLEN 128」表述不同，
  文档中已显式标注。
- 微架构参数（ROB、解码宽度、L2 容量等）均为设计目标，须经
  gem5/ChampSim/BOOM/Ara 等 DSE 与 Verilator RTL 验证收敛，不得视为已验证结果。
- 新增目录：`hardware/cores/xcore/`（frontend/backend/fpu/vector/lsu/l2/rmu）、
  `verification/benches/xcore/`。
