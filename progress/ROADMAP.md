# 开发路线图（ROADMAP）

> 依据根 `README.md` 设计方案（RoboRV-X1 基线）、`docs/specs/xcore.md`（X1+ 探索）、`docs/specs/comm-storage.md`（通信与存储系统，ADR-0002）与 `docs/specs/compute-cores.md`（计算核心工作说明书，ADR-0004）。
> 里程碑的「完成判据」全部要求可复查证据；状态快照见 `STATUS.md`，逐次记录见 `log/`。
> 计划变更须写明原因；重大取舍另立 `docs/adr/`。

## 主线：RoboRV-X1 基线

| 里程碑 | 范围 | 完成判据（证据） | 依赖 | 状态 |
|---|---|---|---|---|
| **M0 架构与规格冻结** | 总体方案（已有）；分模块规格 `docs/specs/`（pcore/ecore/rtcore/npu/noc/memory）；ISA 扩展清单冻结 | 各模块规格成文并经评审；关键取舍有 ADR | — | 进行中 |
| **M1 基础设施** | `hardware/lib/` 总线接口与公共组件（总线选型先立 ADR）；mill 构建定义；Verilator 仿真 harness；QEMU 差分测试骨架；riscv-tests submodule | 空模块可 elaborate + Verilator 仿真；difftest 跑通最小程序 | M0（总线/接口规格）；RISC-V 交叉编译器安装 | 未开始 |
| **M2 最小可启动系统** | E-Core（RV64IMAC 顺序核）+ 最小 SoC + bootrom + TCM | riscv-tests 在 E-Core 上经 difftest 全过；bootrom 在 Verilator 启动 | M1 | 未开始 |
| **M3 实时域** | RT-Core + 隔离 RT NoC + TCM + 基础外设（PWM/QEI/CAN FD/EtherCAT 骨架） | 中断延迟/控制周期预算达标（README §5.2）；确定性测试报告 | M2 | 未开始 |
| **M4 P-Core 与向量** | 乱序 P-Core + RVV 256 + `software/libs/` RVV 优化库 | riscv-tests + RVV 测试经 difftest；关键库 benchmark 数据 | M2 | 未开始 |
| **M5 NPU 与媒体** | 32 TOPS NPU + ISP/视频引擎；算子覆盖按 README §7.5 | 算子级测试对照 `models/` 数值模型通过 | M1；数值模型 | 未开始 |
| **M6 全芯片集成与生态** | X1 顶层集成（`hardware/soc/`）；Linux/RTOS 适配；机器人 benchmark 套件；功耗/功能安全验证 | 系统级 difftest；benchmark 报告；安全机制验证记录 | M3/M4/M5 | 未开始 |

## 研究支线：X1+ / X-Core 探索（与主线并行，不阻塞主线）

| 条目 | 内容 | 完成判据 | 状态 |
|---|---|---|---|
| R1 数值建模 | Amdahl/Roofline/峰值算力/功耗预算复核 → `models/wolfram/`、`models/python/` | 模型脚本可复跑，结论写入规格 | 未开始 |
| R2 微架构 DSE | gem5/ChampSim/BOOM/Ara 参数探索（ROB、解码宽度、L2、VLEN/DLEN、RMU） | DSE 报告 + 推荐设计点，更新 `docs/specs/xcore.md` 与 ADR-0001 | 未开始 |
| R3 机器人 benchmark | 小矩阵 FP64/四元数/Eigen/OSQP/GTSAM 等 → `software/benchmarks/`、`verification/benches/xcore/` | 可复现的 benchmark 数据，支撑 RMU 与功耗取舍 | 未开始 |
| R4 X1+ 规格收敛 | 依据 R1～R3 决定是否立项 X1+ RTL | 新 ADR（立项或否决） | 未开始 |

## 横切关注点（贯穿各里程碑）

- **功能安全**：Safety Island 双核锁步、ECC、故障注入测试随 M3/M6 推进。
- **工具链依赖**：RISC-V 交叉编译器、CUDA Toolkit 待安装（见 `AGENTS.md` 待安装清单，
  安装须用户批准）；未安装前相关条目在 STATUS 中标「阻塞」。
- **CI**：`scripts/` 逐步沉淀构建/仿真/测试入口，里程碑判据尽量脚本化。

## 变更记录

| 日期 | 变更 | 原因 |
|---|---|---|
| 2026-12-16 | 初版：M0～M6 主线 + R1～R4 支线 | 依据已入库的设计方案与 X-Core 规格建立计划基线 |
| 2026-12-16 | M0 范围纳入通信与存储系统规格（comm-storage.md + ADR-0002）；内存设计目标升级为 LPDDR5X-8533（X1+ 流量预算 67 GB/s 驱动，基线可降速）；hardware/ 五域细化子目录骨架 | 用户补充通信/存储/互联/数据搬运设计信息；6400 在高负载下利用率 93.47% 无裕量 |
| 2026-12-19 | M0 纳入计算核心工作说明书（compute-cores.md + ADR-0004，29 章 18 模块）；X1+ 典型功耗目标落定 30W 全配置（ADR-0001 条件分支）；内存维持 ADR-0002 的 8533（原稿 6400 作基线/降速档） | 用户补充计算核心模块设计工作说明书；70 GB/s 预算下 6400 利用率 97.7% 无裕量 |
| 2026-12-19 | 交叉编译器安装完成（用户 apt）；rv64ui 全量回归 55/55 PASS（ADR-0005：reference 克隆 + 最小 CSR-free env + tohost tb，替代原「riscv-tests submodule」设想）；M1 依赖之一解除 | 官方 env/p 需 M 态 CSR/陷阱，Stage0 不支持；RTL 零改动，7 个首轮失败均为测试基础设施缺陷 |
| 2026-12-20 | M0 纳入 OS 架构规格（os-architecture.md + ADR-0006）：三域 AMP（Linux SMP + Zephyr×4 + Safety 裸机）、跨域协议/中断分域/总线配置权/启动顺序成文为设计提案 v0.1；OS 落地前置门槛挂接 ISSUE-013/ISSUE-004 | 用户提出 OS 五问（核心分配/进程线程/内存/总线/中断）；拍板 Linux SMP + RTOS AMP、Zephyr 基座 |
| 2026-12-21 | E-Core Stage1 M 扩展落地（RV64M 组合乘除 13 条）；rv64um 13/13 PASS、rv64ui 55/55 无退化 | 承接上一步主线「M/A/C 扩展」，先做 Stage1 M 并把回归脚本泛化为 SUITE 参数 |
| 2026-12-21 | E-Core Stage2 A 扩展落地（RV64A 原子操作 22 条，单周期读改写 + 单核 8 字节预约粒）；rv64ua 19/19 PASS、rv64ui/rv64um 无退化 | 承接用户「先完成 A 拓展」；C 扩展、ecore 规格与 QEMU 差分留待后续 |
| 2026-12-21 | E-Core Stage3 C 扩展落地（RV64C 压缩指令全表解压 + 2 字节对齐取指）；rv64uc 1/1 PASS、rv64ui/rv64um/rv64ua 无退化 | 承接用户「继续完成Stage3 C的拓展」；E-Core RV64IMAC 四阶段齐备，下一阶段为 ecore 规格与流水线化 |
| 2026-12-21 | 注释规范 `docs/conventions.md` v0.1 建立；E-Core Stage0～3 RTL/tb/脚本注释规范化（仅注释，回归同结果）；`docs/specs/ecore.md` 实现规格 v0.1 成文（明确与 compute-cores §5 目标规格差距，EC-GAP-01~15） | 用户要求先统一注释风格再写 E-Core 规格；为后续流水线化/差分测试提供可审校基线 |
