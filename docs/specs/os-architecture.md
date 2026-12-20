# RoboRV-X1+ 操作系统架构规格（OS Architecture）

> 版本：v0.1（2026-12-20）｜ 状态：设计提案，待评审冻结
> 适用配置：**RoboRV-X1+ 全配置**（1X + 4P + 4E + 4RT + 2Safety，15 物理核 / 14 逻辑上下文，30 W 典型预算，ADR-0004）。
> 基线 X1（14 核、无 X-Core）的差异在 §1.3 单独说明。
> 上游依据：`README.md` 总体方案、`docs/specs/compute-cores.md`（计算核心工作说明书）、`docs/specs/comm-storage.md`（通信与存储）、`docs/specs/xcore.md`（X-Core）、ADR-0001/0002/0004。
> 关键决策记录：`docs/adr/0006-os-amp-architecture.md`。
> 等级标记沿用项目惯例：**M** = 强制约束；**T** = 目标/可调参数（评审后冻结）；**O** = 可选。

---

## 第一章 文档定位与范围

### 1.1 回答的问题

本规格回答「在这颗 SoC 上运行的操作系统如何设计」的五个核心问题：

1. **核心分配**：15 个物理核（14 个逻辑上下文）各归哪个 OS 域、承担什么职责（§3）。
2. **进程与线程**：Linux 侧进程/调度模型，RT 侧静态线程模型，Safety 侧循环执行体（§5、§6）。
3. **内存空间管理**：物理地址分区、Linux 虚拟内存/IOMMU、RT TCM/PMP、Safety 独立 SRAM、跨域共享内存协议（§7）。
4. **总线设置**：三平面 NoC 是硬件拓扑，OS 的职责是 RMU QoS/带宽预留/中断路由/IOMMU 上下文的配置权划分（§8）。
5. **中断处理**：应用域 AIA、实时域专用快速中断、安全域独立中断路径、跨域 Mailbox 门铃（§9）。

并补充启动流程（§4）、跨域通信（§10）、设备归属（§11）、实时性保障（§12）、功能安全（§13）、功耗协调（§14）、软件栈映射（§15）、验证计划（§16）、开放问题（§17）。

### 1.2 设计立场

- **异构分治，而非单一 OS 覆盖全芯片**。ISA 分域是硬约束：X/P/E 为 RV64GCV 且应用 ISA 互相兼容（compute-cores §3/4/5），RT-Core 为 RV64IMAFDC **无 V**（compute-cores §6.4），Safety-Core 为 **RV32IMAC** 双核锁步（compute-cores §7）。一个 Linux SMP 镜像最多覆盖 X+P+E 9 核；RT/Safety 必然独立固件/RTOS。
- **硬实时不依赖 Linux**。compute-cores §6.6 明令：控制周期内不动态申请内存、不产生未处理缺页、不等待 Linux 消息服务、不直接依赖 NPU 推理完成、共享数据固定大小缓冲、所有共享资源阻塞时间有界。这排除了「单一 PREEMPT_RT Linux + isolcpus」方案作为硬实时载体（ADR-0006 D1）。
- **安全域独立运行**。Safety-Core 具有独立 SRAM 与独立运行资源（RRV-S-REL-001），其监控功能不得依赖 Linux/RTOS 存活；PMU 不具有覆盖安全域独立管理要求的权限（compute-cores §14）。
- **OS 不改变总线拓扑**。三平面 NoC（一致性平面 / IO 平面 / 确定性实时平面，comm-storage §2）是硬件定的；OS 侧「总线设置」= 启动期与运行期对 RMU QoS、DDR 调度类、IOMMU 上下文、中断路由表的配置（§8）。

### 1.3 基线 X1 差异

| 项目 | X1+（本规格主体） | 基线 X1 |
|---|---|---|
| 应用域 Linux SMP | 9 核（1X+4P+4E） | 8 核（4P+4E），无 X-Core |
| 串行关键路径 | X-Core 专核（SCHED_DEADLINE/FIFO + cpuset） | P-Core 中指定一核承担，容量不对称调度退化 |
| 内存 | LPDDR5X-8533 优先（ADR-0002） | 可降速 6400（利用率 97.7%，无裕量，ADR-0004） |
| RT/Safety 域 | 不变 | 不变 |
| 功耗预算 | 30 W 典型（ADR-0004） | 15～25 W |

---

## 第二章 总体拓扑：三域 AMP

```text
┌─────────────────────────────────────────────────────────────────────┐
│                        RoboRV-X1+ SoC                               │
│                                                                     │
│  ┌───────────────────────────┐  ┌──────────────────┐  ┌──────────┐ │
│  │ 应用域 Application        │  │ 实时域 Real-Time │  │ 安全域   │ │
│  │ Linux SMP (RV64GCV)       │  │ Zephyr ×4 (AMP)  │  │ Safety   │ │
│  │ hart0 X-Core 3.0GHz       │  │ RV64IMAFDC 600MHz│  │ 监控固件 │ │
│  │ hart1-4 P-Core            │  │ RT0 中央控制链   │  │ RV32IMAC │ │
│  │ hart5-8 E-Core            │  │ RT1 实时通信     │  │ 双核锁步 │ │
│  │ OpenSBI(M) → Linux(S)     │  │ RT2 高频估计     │  │ 独立SRAM │ │
│  │ ROS 2 / 感知 / 规划       │  │ RT3 冗余/并行    │  │ 独立运行 │ │
│  └─────────────┬─────────────┘  └────────┬─────────┘  └────┬─────┘ │
│                │ Coherent NoC            │ RT NoC          │管理总线│
│                │ (Directory 一致性)      │ (显式管理)      │(独立)  │
│  ┌─────────────┴─────────────────────────┴─────────────────┴─────┐ │
│  │ 共享层：Mailbox + Shared SRAM（rpmsg 环）/ 全局时间(ns) /      │ │
│  │         RMU QoS / RISC-V IOMMU / LLC / LPDDR5X                │ │
│  └───────────────────────────────────────────────────────────────┘ │
│  加速器（Linux 驱动 owns）：NPU / DSP / ISP / IPE / VCU / RMU       │
│  控制器固件：RCE（RT NoC，EtherCAT/TSN/CAN FD）/ PMU（管理总线）    │
└─────────────────────────────────────────────────────────────────────┘
```

| 域 | OS/固件 | 核 | ISA | 一致性 | 内存载体 | 失效语义 |
|---|---|---|---|---|---|---|
| 应用域 | OpenSBI + Linux SMP（可选 PREEMPT_RT 软实时补丁） | 1X+4P+4E | RV64GCV | 硬件一致（Coherent NoC + Directory LLC） | LPDDR5X（Sv39/Sv48）+ CMA + IOMMU | 崩溃不影响 RT/Safety 存活；看门狗复位本域 |
| 实时域 | Zephyr ×4 实例（每核一实例，AMP 非 SMP） | 4×RT-Core | RV64IMAFDC | 显式管理（RT NoC 不在应用一致性域） | I/D-TCM + 4 MiB 共享 RT SRAM；PMP 静态分区 | 周期超时→本地降级/安全态请求；不等待 Linux |
| 安全与管理域 | 独立监控固件（裸机循环执行体） | 2×Safety 锁步（1 逻辑上下文） | RV32IMAC | 独立管理总线 | 独立 SRAM（ECC） | 锁步失配/FTTI 到期→直接安全态，不经过任何 OS |
| 控制器 | RCE 固件 / PMU 固件 | 各自嵌入式控制器 | RV32/64IMAC | RT NoC / 管理总线 | 私有 SRAM | 由 Safety 域监控 |

**域间关系铁律（M）**：
1. RT 域与 Safety 域的存活不依赖应用域；应用域崩溃/重启不得中断 RT 控制链与安全监控。
2. Safety 域对全域有最高优先级的故障处置权（安全态请求），PMU/Linux 不得覆盖。
3. 跨域共享数据一律固定大小缓冲 + 时间戳 + 有效期（compute-cores §21.4），禁止跨域动态内存语义。
4. Linux 只看到 9 个 hart；RT/Safety/RCE/PMU 的 hart 不出现在 Linux 设备树中（由固件保留，§4.4）。

---

## 第三章 核心分配与职责

### 3.1 分配总表

| 物理核 | 逻辑 hart | 域 | OS | 主职责 | 调度语义 |
|---|---|---|---|---|---|
| X-Core ×1 | hart0（boot hart） | 应用 | Linux | 串行关键路径：运动规划、动力学、MPC/QP、非线性优化、SLAM 图优化；Linux 启动与域间协调 | SCHED_DEADLINE/FIFO + 专属 cpuset；容量最高 |
| P-Core ×4 | hart1–4 | 应用 | Linux | 多线程吞吐：感知预处理、ROS 2 计算节点、数值库、NPU 前后处理 | EAS 容量不对称调度；SCHED_OTHER 为主 |
| E-Core ×4 | hart5–8 | 应用 | Linux | 能效背景：日志、遥测、DDS 发现、 housekeeping、中断下半部、低优先级服务 | EAS 低容量；cpuset housekeeping |
| RT-Core ×4 | rt0–3（Linux 不可见） | 实时 | Zephyr ×4 | 见 §3.3 | 静态线程 + 时间触发调度表；优先级抢占 |
| Safety ×2（锁步） | safety0（1 上下文） | 安全 | 监控固件 | 系统健康、故障收集、FTTI 响应、安全态、独立看门狗 | 固定循环执行体（cyclic executive） |
| RCE 控制器 | — | 实时 | RCE 固件 | EtherCAT/TSN/CAN FD 协议引擎、时间戳、定时发送 | 硬件状态机/可编程引擎 |
| PMU 控制器 | — | 管理 | PMU 固件 | 电压/频率/电源域、温度保护；向 Linux 提供 DVFS 服务 | 固件主循环 |

### 3.2 应用域：Linux SMP 的容量不对称调度

- **VLEN 统一 256（ADR-0001 方案 A）是 SMP 前提（M）**：带活动向量状态的线程可在 X/P/E 间合法迁移。E-Core 物理 DLEN=128（X/P 为 2×256），迁移合法但吞吐不对称——调度器用容量权重表达，不禁止迁移。
- **容量建模（T）**：设备树 `capacity-dmips-mhz` 按微架构实测标定（X-Core 8-wide 3.0 GHz ≫ P-Core ≫ E-Core 顺序核）；EAS/schedutil 据此放置任务。标定方法：Dhrystone/CoreMark + 向量基准，M1 阶段冻结数值。
- **X-Core 专核化（T，推荐默认）**：cgroup v2 cpuset 将 hart0 划为 `critical` 分区，仅运行 SCHED_DEADLINE（MPC/规划周期任务，带带宽预留）与少量 SCHED_FIFO 串行优化线程；禁止普通 SCHED_OTHER 任务迁入（避免 OoO 大核被背景任务污染缓存/ROB）。
- **E-Core housekeeping（T）**：hart5–8 承担内核 housekeeping（workqueue、RCU、软中断、DDS 发现/日志），`nohz_full` 覆盖 hart0–4 以减少 tick 干扰。
- **向量亲和提示（O）**：DLEN 差异导致向量重任务在 E-Core 上吞吐减半以上；用 hwprobe + 调度亲和提示（非硬绑定）把向量密集线程导向 X/P。
- **ISA 兼容性门槛（M，ISSUE-013）**：Linux SMP 要求 9 核共同 ISA 基线 ≥ RV64IMAFDCV_Zicsr_Zifencei + 一致的厂商扩展集合。E-Core 当前 RTL 仅 Stage0 RV64I 子集（ADR-0003/0005），**在 E-Core 达到 RV64GCV 之前，Linux SMP 只能先在 X/P 上验证**；本规格按架构目标定义，不假设当前 RTL 已满足。

### 3.3 实时域：4×RT-Core 职责划分（T，评审后冻结）

| 实例 | 核 | 职责 | 周期/事件 | 依据 |
|---|---|---|---|---|
| Zephyr-RT0 | rt0 | 中央 1 kHz 控制链：输入快照→状态估计→运动学/动力学→控制输出→一致性检查 | 1 kHz 时间触发，阶段预算见 §12.2 | compute-cores §6.5 |
| Zephyr-RT1 | rt1 | 实时通信与时间同步：EtherCAT 主站（经 RCE）、TSN 门控、CAN FD、全局时间维护 | 通信周期事件 + 1 kHz 同步 | compute-cores §12（RCE） |
| Zephyr-RT2 | rt2 | 高频估计与传感预处理：IMU/振动/力矩高频滤波、关节侧高频本地控制（经负载验证） | 1～8 kHz（按传感器） | compute-cores §6.3：高频电流环原则上由分布式驱动控制器承担，中央 RT 不未经负载验证集中处理全部关节 |
| Zephyr-RT3 | rt3 | 冗余/并行：RT0 控制链热备或动力学并行分片；故障时接管 | 与 RT0 同周期或事件 | 可靠性设计（T） |

- **每核一实例（AMP）而非 Zephyr SMP（M，本规格选择）**：静态任务→核绑定使 WCET 分析、TCM 分区、中断路由都按核封闭；SMP 共享就绪队列会引入跨核锁与迁移抖动，与 §6.6 运行规范冲突。ADR-0006 D3 记录备选。
- **TCM 预算（M）**：每核 I-TCM 128 KiB + D-TCM 256 KiB（SECDED）。Zephyr 内核 + 驱动 + 应用必须裁剪进该预算；超预算代码放 4 MiB 共享 RT SRAM（访问延迟有上界但高于 TCM），关键路径代码/数据必须驻 TCM。footprint 审计是 M2 验收项（§16）。
- **RT 域不使用 V 扩展（M）**：RV64IMAFDC 无 V；控制算法用 FP32/FP64 硬件（§6.4），矩阵密集部分若需向量加速必须卸载到应用域/NPU，且不得阻塞控制周期（§6.6）。

### 3.4 安全域：锁步监控固件

- 双核锁步对外呈 1 个逻辑上下文；固件为**裸机循环执行体**（固定调度表，无动态任务），或经认证的小型内核（O，按产品安全等级选择）。
- 职责：周期性自检（锁步比较器状态、ECC 错误计数、电压/温度/时钟监控）、故障收集（来自 TCM/SRAM/LLC/DDR ECC、NoC 超时、RT 周期超时报告）、FTTI 内安全态决策、独立看门狗喂狗策略（监督 Linux/RTOS 心跳）。
- **不运行 Linux/Zephyr（M）**：RV32IMAC + 独立 SRAM + 独立运行资源（RRV-S-REL-001）；其正确性论证路径是固件级验证/认证，不是通用 OS。
- 安全态动作（T，按产品风险分析）：切断执行器使能、通知 RT 域进入受控停止、向 Linux 发故障事件（尽力而为，不依赖其响应）。

---

## 第四章 启动流程

### 4.1 启动顺序（M：Safety 先行，Linux 最后）

```text
上电/复位
  │
  ├─ BootROM（所有 hart 入口，片上掩膜 ROM）
  │    最小初始化 → 读 boot strap → 校验并加载各域首级固件
  │
  ├─ ① Safety 监控固件（独立 SRAM，不依赖 DRAM）
  │    自检 → 建立看门狗/故障收集 → 释放其他域复位许可
  │
  ├─ ② PMU 固件（管理总线）
  │    电源轨/时钟/频率域建立 → DDR PHY 训练（LPDDR5X）
  │
  ├─ ③ RT Zephyr ×4（TCM/RT SRAM 装载，不依赖 DRAM 存活）
  │    静态线程初始化 → 控制任务进入安全空闲态（等待使能）
  │
  ├─ ④ RCE 固件（RT NoC）
  │    协议引擎初始化 → 时间同步基准
  │
  └─ ⑤ 应用域：OpenSBI(M-mode, hart0=X-Core) → U-Boot → Linux
       DRAM 已由 PMU 固件就绪 → Linux 接管 9 hart（SBI HSM 拉起 P/E）
       → rpmsg 端点建立 → ROS 2 栈启动 → 向 RT 域发「使能」命令
```

### 4.2 各阶段约束

| 阶段 | 约束 | 等级 |
|---|---|---|
| BootROM | 只读掩膜 ROM；固件镜像签名校验（安全启动链）；失败→Safety 域接管 | M |
| Safety 先行 | Safety 固件不依赖 DRAM/Linux；其他域复位释放受 Safety 许可门控 | M |
| DDR 训练 | 由 PMU/BootROM 级固件完成，Linux 不负责 PHY 训练；训练失败→降级频率档（8533→6400，ADR-0002）并上报 | M |
| RT 先于 Linux | RT 控制链在 Linux 启动期间已可运行（安全空闲态）；Linux 崩溃重启不重置 RT 域 | M |
| Linux 启动 | OpenSBI 仅管理应用域 9 hart；RT/Safety hart 不出现在 SBI/Linux 视图 | M |
| 使能握手 | Linux 就绪后显式向 RT 发使能；RT 未收到使能前保持安全空闲 | M |

### 4.3 启动介质（T）

- 首级固件（Safety/PMU/RT/RCE/OpenSBI/U-Boot）：SPI NOR（QSPI），A/B 双槽 + 回滚。
- Linux rootfs：NVMe（PCIe，首代购买 Controller+PHY IP，comm-storage §12）；降级 SKU 可 eMMC/SD（O）。
- 固件更新：Linux 侧更新代理写 A/B 槽，Safety 域监督更新过程完整性。

### 4.4 hart 视图隔离（M）

- Linux 设备树 `cpus` 节点仅含 hart0–8（X/P/E）；RT/Safety/RCE/PMU 的执行单元在 DT 中表现为**保留内存区 + mailbox 设备 + 固件节点**，不是 CPU。
- OpenSBI 平台代码按域过滤 hart；SBI HSM 只对应用域 hart 提供 start/stop。
- 防止 Linux 误操作他域：PMP（M-mode）+ IOMMU + NoC 访问控制三重隔离（§7.5）。

---

## 第五章 应用域：Linux 进程与线程模型

### 5.1 进程划分（T，机器人栈参考布局）

| 进程类 | 示例 | 调度类 | cpuset | 说明 |
|---|---|---|---|---|
| 串行关键路径 | MPC/QP 求解、运动规划、SLAM 图优化 | SCHED_DEADLINE（周期任务）/ SCHED_FIFO（事件驱动优化） | critical（hart0 X-Core） | 周期任务带 runtime/period 预留；超时→降级而非阻塞 |
| 感知流水线 | 相机驱动→ISP 后处理→NPU 推理→融合 | SCHED_DEADLINE（软实时流水线）或 FIFO | performance（hart1–4 P-Core） | 与 NPU/ISP 命令队列协同；帧级 deadline |
| ROS 2 通用节点 | 行为树、任务调度、UI 桥接 | SCHED_OTHER + EAS | general（hart1–4） | DDS 发现/日志放 housekeeping |
| 系统服务 | 日志、遥测、网络管理、更新代理 | SCHED_OTHER | housekeeping（hart5–8 E-Core） | nohz_full 覆盖 critical/performance |
| 内核线程 | workqueue/RCU/软中断 | 内核默认 | housekeeping 亲和 | 避免在 X-Core 上堆积 |

### 5.2 调度与隔离机制（M/T）

- **cgroup v2 cpuset 分区（M）**：critical/performance/general/housekeeping 四分区；`sched_load_balance` 按分区关闭跨区均衡。
- **SCHED_DEADLINE 带宽预留（M）**：关键周期任务用 deadline 调度（runtime ≤ period，全局带宽 ≤ 准入上限）；准入失败→上报而非静默降级。
- **PREEMPT_RT 补丁（T，推荐开启）**：降低 Linux 内最坏抢占延迟，服务软实时流水线；**硬实时仍在 RT 域**，PREEMPT_RT 不改变 §1.2 立场。
- **nohz_full + irqaffinity（T）**：hart0–4 无 tick；设备中断默认亲和 housekeeping，NPU/ISP 完成中断按流水线亲和到 performance 分区。
- **向量状态迁移（M）**：VLEN 统一 256 → 迁移合法；内核 hwprobe 暴露 VLEN/DLEN 差异，用户态按亲和提示优化（§3.2）。
- **CPU 热插拔与 DVFS**：cpufreq 按容量域调频（X/P/E 独立频率域，T）；E-Core 可热插拔省电（O）；**任何频率调整不得影响 RT 域**（RT 600 MHz 固定独立频率域，§14）。

### 5.3 线程模型指引（T）

- 数值库（BLAS/优化求解器）线程数按 cpuset 核数配置，禁止跨分区绑核。
- NPU 推理提交线程与等待线程分离：提交异步（统一任务描述符，compute-cores §21.2），等待用 completion/epoll，不忙等。
- ROS 2 executor 回调组与 cpuset 对齐；DDS 共享内存传输（iceoryx 类）用于大数据零拷贝（O）。

---

## 第六章 实时域与安全域：线程模型

### 6.1 Zephyr 静态线程模型（M）

- **全部线程静态定义**（`K_THREAD_DEFINE` / 静态初始化段）；控制路径禁止 `k_thread_create` 动态创建、禁止 `k_malloc`（堆仅允许初始化阶段，控制周期内零动态分配，§6.6 运行规范）。
- **优先级布局（T）**：

| 优先级带 | 线程 | 抢占语义 |
|---|---|---|
| 最高（协作式带内） | 1 kHz 控制链阶段线程（RT0） | 时间触发调度表驱动；阶段间顺序执行，预算见 §12.2 |
| 高（抢占） | 通信 ISR 下半部、时间同步、安全事件响应 | 抢占控制链但 WCET 有界；嵌套深度受限 |
| 中 | 高频估计（RT2）、传感预处理 | 按周期抢占 |
| 低 | 日志、统计、rpmsg 服务 | 不阻塞上述任何线程；共享资源阻塞有界 |

- **ISR 策略（M）**：ISR 只做最小工作（取数据/打时间戳/释放信号量），计算放线程；中断响应 <1 μs 目标（compute-cores §6.4）；优先级嵌套深度上限静态配置（WCET 分析输入）。
- **时间触发调度表（T）**：RT0 的 1 kHz 链用调度表（cyclic executive 风格）而非纯优先级抢占，阶段窗口与 §12.2 预算表一一对应；Zephyr 实现为最高优先级协作线程 + 定时激活。
- **每核封闭（M）**：线程/ISR/内存/中断按核静态绑定（§3.3 AMP 选择）；跨核仅经固定大小共享缓冲 + mailbox（§10）。

### 6.2 Safety 循环执行体（M）

- 固定调度表裸机循环：自检周期（T，如 10 ms）、故障扫描周期（T，如 1 ms）、心跳监督周期（T，如 100 ms）。
- 无动态任务、无堆、无阻塞等待外部域；所有输入带超时默认值（失效安全）。
- 锁步失配由硬件比较器触发 NMI 级故障路径，固件在 FTTI 内执行安全态（§13）。

### 6.3 跨域线程交互禁令（M，来自 compute-cores §6.6）

1. RT 控制周期内不等待 Linux 消息服务（rpmsg 请求只能异步投递 + 有效期丢弃）。
2. RT 不直接依赖 NPU 推理完成（需要 AI 结果时用上一周期有效值 + 过期标记）。
3. 共享数据固定大小缓冲；所有共享资源阻塞时间有界（ mailbox 满→丢弃/覆盖策略，不无限等待）。
4. 长延迟数学指令（div/sqrt/FP）必须有最大周期说明并纳入 WCET。
5. 关键任务输入数据必须携带时间戳与有效期（compute-cores §21.4 统一数据交换头）。


---

## 第七章 内存空间管理

### 7.1 物理地址分区（T：地址数值待 SoC 地址映射 ADR 冻结，分区原则为 M）

| 区域 | 载体 | 归属域 | Linux 可见性 | 一致性 |
|---|---|---|---|---|
| BootROM | 片上掩膜 ROM | 全域入口 | reserved（不映射为普通内存） | — |
| I-TCM / D-TCM ×4 | 每 RT 核 128+256 KiB，SECDED | RT 各核私有 | reserved-memory，Linux 永不映射 | 非一致（RT NoC 显式管理） |
| 共享实时 SRAM | 4 MiB，SECDED | RT 域共享 + 跨域控制数据交换 | reserved-memory；仅经 rpmsg 驱动受控访问 | 非一致 |
| Safety SRAM | 独立 SRAM（ECC） | Safety 私有 | **不可见**（NoC 访问控制隔离） | 独立 |
| 共享 SRAM（Mailbox/rpmsg） | 片上 SRAM | 跨域 | reserved-memory + mailbox 驱动 | 非一致，显式维护 |
| 加速器私有 SRAM/FIFO | NPU/ISP/VCU/DSP 内部 | 各加速器 | 设备 MMIO/私有 | 按模块（分级一致性） |
| DRAM | LPDDR5X-8533 128 bit（可降速 6400） | 应用域主内存 | 正常内存（buddy）+ CMA + reserved 固件区 | 硬件一致（Directory LLC） |
| 外设 MMIO | UART/SPI/I2C/GPIO/PCIe/USB/Ethernet 等 | 按设备归属（§11） | ioremap | 设备序 |

**分区铁律（M）**：
1. RT/Safety/TCM/固件保留区在 Linux 设备树 `reserved-memory` 中声明，`no-map`；Linux 伙伴系统不得纳入。
2. Safety SRAM 对应用域/RT 域**硬件隔离**（NoC 访问控制 + PMP），不是仅靠软件约定。
3. 跨域共享缓冲只落在共享 SRAM/RT SRAM 的专用窗口，**不在 DRAM 中开辟跨域控制数据交换区**（RT 不依赖 DRAM 存活与 QoS，ADR-0002）。
4. 所有地址在接口文档中明确物理/虚拟/IOVA 语义（compute-cores §21.2 要求）。

### 7.2 应用域：Linux 虚拟内存

- **页表模式（M）**：Sv39 默认（xcore.md §内存管理）；大内存 SKU 用 Sv48（T，按 DRAM 容量定）。
- **DRAM 管理**：buddy + slab 常规路径；**CMA 区**为 NPU/ISP/VCU 大 DMA 缓冲预留（T：容量按模型/分辨率预算，M2 冻结）；NPU 张量缓冲用 2 MiB 大页降低 TLB 压力（T）。
- **IOMMU（M，comm-storage §9）**：所有 DMA 主设备（NPU/ISP/VCU/DSP/PCIe/USB/Ethernet）经 RISC-V IOMMU 翻译，IOVA 由 Linux DMA-API 管理；每设备独立页表上下文；禁止设备直用物理地址。IOMMU 故障（翻译失败/权限越界）上报 Safety 域。
- **固件保留区**：OpenSBI/U-Boot/各域固件镜像在 DRAM 中的驻留区 reserved；Linux 不得复用。
- **内存压力策略（O）**：zram/zswap 用于低内存 SKU；OOM 优先级保护 critical/performance cpuset 内进程（oom_score_adj）。
- **ECC 错误路径**：DRAM/LLC 可纠正错误→EDAC 驱动计数上报；不可纠正→Safety 域故障路径（§13），Linux 收到通知后尽力隔离页（memory_failure）。

### 7.3 实时域：TCM + PMP 静态分区（M）

- **无_demand paging**：Zephyr 运行于 MPU/PMP 模式（RT-Core PMP 支持，compute-cores §6.4），**不启用 MMU 缺页语义**；所有映射启动期静态建立，控制周期内零缺页（§6.6）。
- **TCM 驻留规则**：关键路径代码（控制链阶段函数、ISR、调度器核心）与关键数据（状态估计变量、控制缓冲）链接进 I/D-TCM 段；链接脚本显式分段，footprint 超预算即构建失败（M，CI 检查）。
- **RT SRAM 4 MiB 用途**：非关键代码/只读表、跨核共享控制数据、rpmsg 环、日志缓冲。访问延迟有可证明上界（§6.4 访存延迟可分析）。
- **PMP 分区（T）**：每线程栈/数据区 PMP 保护（Zephyr userspace 可选，O）；内核/TCM 区 M-mode 锁定；跨域共享窗口只读/读写权限按生产者-消费者角色静态配置。
- **Cache 策略（M）**：RT-Core cache 可选/可锁定（§6.4）。若配置 cache：关键路径要么锁定关键 line，要么关闭 cache 走 TCM（WCET 可分析优先）；**RT 域访问跨域共享窗口一律 non-cacheable 或显式 flush/invalidate**（§7.5）。

### 7.4 安全域：独立 SRAM（M）

- 全部代码/数据/栈驻独立 SRAM；不访问 DRAM（核心监控功能不依赖 DRAM 存活）。
- ECC SECDED；双核锁步比较器覆盖执行流；SRAM 自检（ march 类测试）纳入启动自检与周期自检。
- 故障记录区掉电保持（O：电池-backed 或写 NVMe 经安全通道，按产品需求）。

### 7.5 跨域共享内存协议（M）

RT/Safety/RCE 不在应用一致性域（compute-cores §21.1：CPU-RT 显式管理、CPU-S 独立管理），共享数据必须遵守：

1. **缓冲位置**：共享 SRAM/RT SRAM 专用窗口，固定大小、静态分配、按 cache line 对齐（避免伪共享）。
2. **所有权协议**：单生产者-单消费者环；生产者写入→显式 cache flush（若 cacheable）→更新写索引→mailbox 门铃；消费者收门铃→invalidate→读→更新读索引。**索引与数据分离 cache line**。
3. **非一致映射优先**：跨域窗口默认 non-cacheable（简化协议、WCET 友好）；大块只读数据（如标定表）可 cacheable + 版本号失效协议（T）。
4. **数据头**：统一数据交换头（Sequence ID/Timestamp/Publish Time/Source/Validity/Expiration/Quality/Version，compute-cores §21.4）；消费者必须检查 Expiration，过期数据按失效安全策略处理。
5. **禁止**：跨域指针传递（地址语义不同）、跨域动态分配、跨域锁（用无锁环 + 门铃）。
6. **应用域内部**（X/P/E 之间）：硬件一致，正常共享内存 + 原子操作即可，不走本协议。

### 7.6 隔离三重奏（M）

| 层 | 机制 | 防什么 |
|---|---|---|
| M-mode | PMP（OpenSBI 配置） | Linux(S-mode) 越权访问固件/他域内存 |
| 设备 | RISC-V IOMMU 每设备页表 | DMA 主设备越界读写 |
| 互联 | NoC 访问控制（Safety SRAM 硬隔离、RT 窗口权限） | 任何主设备绕过前两层 |

---

## 第八章 总线与互联配置（OS 侧职责）

### 8.1 职责边界（M）

三平面 NoC 拓扑、路由、物理链路是硬件设计（comm-storage §2/§5），**OS 不改变拓扑**。OS/固件的「总线设置」是以下配置权：

| 配置对象 | 配置者 | 时机 | 接口 |
|---|---|---|---|
| RMU QoS：每主设备带宽 token、QoS 类、deadline、最小预留 | 固件启动期静态基线 + Linux RMU 驱动运行期调整 | 启动/负载变化 | RMU 寄存器（MMIO） |
| DDR 调度类映射（QoS class → FR-FCFS 优先级/预留） | 固件基线；Linux 经 RMU 驱动调整 | 启动/模式切换 | RMU/DDR 控制器寄存器 |
| IOMMU 上下文（每设备页表基址、权限） | Linux DMA-API/IOMMU 驱动 | 设备 probe/运行时 | RISC-V IOMMU 寄存器 |
| 中断路由表（设备 IRQ → 域/hart） | 固件静态基线（§9） | 启动 | 中断控制器寄存器 |
| NoC 访问控制窗口（Safety 隔离、RT 窗口） | 固件（Safety 许可下） | 启动，运行期不可被 Linux 放宽 | 安全寄存器（M-mode/Security 域锁定） |
| DMA 通道分配 | Linux DMAengine 驱动（通用）/ RT 静态绑定（实时 DMA） | probe/静态 | DMA 控制器寄存器 |

### 8.2 QoS 策略（T，数值待流量仿真冻结）

- **RT 平面**：RT-Core/RCE/实时 DMA 的带宽 token 静态预留，**不依赖 LPDDR 调度保障截止时间**（ADR-0002：硬实时驻 TCM/RT SRAM）；RT 平面访问 DRAM 仅限非关键路径（日志/统计），best-effort。
- **一致性平面**：NPU/ISP/VCU 高带宽主设备给带宽预留 + deadline 提示；CPU 应用域 best-effort + 老化防饿死；LLC QoS（SRRIP + 分区，comm-storage §6）按域分配 way/容量（T：分区粒度待 LLC 规格冻结）。
- **IO 平面**：PCIe/NVMe/USB/Ethernet 按设备类分配；存储 IO 与相机流隔离令牌桶。
- **运行期调整规则（M）**：Linux RMU 驱动调整 QoS 必须校验 RT 预留不被削减；调整接口拒绝任何降低 RT/Safety 最小预留的请求；PMU 降频/降带宽前经 RMU 驱动复核利用率（ADR-0002：6400 档 97.7% 无裕量，降速档禁止再叠加高负载模式）。

### 8.3 设备树表达（T）

- NoC/RMU/IOMMU/DDR 控制器作为平台设备节点；QoS 基线参数以 DT property 表达（固件与 Linux 共享同一份基线描述，避免双写漂移）。
- `dma-ranges`/`iommus`/`interrupts`/`interrupt-parent` 按域归属填写；跨域 mailbox 节点带共享内存 phandle。

---

## 第九章 中断架构

### 9.1 分域中断控制器（M）

| 域 | 控制器 | 模式 | 依据 |
|---|---|---|---|
| 应用域（X/P/E 9 hart） | **AIA：APLIC + IMSIC**（X-Core 规格已定 AIA，xcore.md §中断） | S-mode 外部中断经 IMSIC（MSI 直投 hart）；有线中断经 APLIC 转 MSI 或直投 | xcore.md:334 |
| 实时域（RT ×4） | **专用快速中断控制器**（快速中断、优先级嵌套，compute-cores §6.4） | 确定性路由、<1 μs 响应目标；不与 Linux 共享中断路径 | xcore.md §13.1 RT 列「中断路由：专用」 |
| 安全域 | 独立中断路径（NMI 级故障信号） | 锁步失配/ECC 双比特/看门狗/电压温度故障直达 Safety 固件 | RRV-S-REL-001 |
| 控制器（RCE/PMU） | 私有中断 + mailbox 门铃 | 固件自管理 | §21.1 |

**待冻结（T，开放问题 §17）**：E-Core/RT-Core 的具体中断控制器规格（AIA 子集 vs 专用 PLIC 类）需 SoC 中断架构 ADR 统一；本规格按「应用域 AIA、RT 域专用」的架构意图定义接口行为，不假设具体寄存器布局。

### 9.2 中断路由与亲和（T）

| 中断源 | 目标 | 理由 |
|---|---|---|
| NPU/ISP/VCU 完成 | Linux performance 分区（hart1–4） | 感知流水线亲和 |
| NVMe/PCIe/USB/Ethernet | Linux housekeeping（hart5–8）默认，可 irqbalance 受限调整 | 不干扰 critical |
| EtherCAT/TSN/CAN FD 同步与收发 | RCE 固件 → RT1（mailbox/专用 IRQ） | 实时通信确定性 |
| 高频传感器（IMU/力矩） | RT2 专用 IRQ | 高频估计周期 |
| 1 kHz 控制定时器 | RT0 专用定时器（per-hart mtimecmp） | 时间触发调度表基准 |
| 全局时间同步（PTP/TSN） | RT1 + RCE 硬件时间戳 | 全局 ns 时间基准 |
| ECC 双比特/锁步失配/看门狗/电压温度 | Safety NMI 级 | FTTI 故障路径 |
| 跨域 mailbox 门铃 | 目标域指定 hart（Linux 侧默认 E-Core） | 不干扰 X-Core 关键路径 |

### 9.3 定时器架构（M）

- 全局 `mtime` 计数器跨域同步（PTP/TSN 全局时间，comm-storage 时间同步章节）；各 hart `mtimecmp` 本地比较。
- RT 域 1 kHz tick 用专用定时器路径，启动抖动 <1 μs 目标（compute-cores §6.7）；Linux tick/nohz_full 不覆盖 RT hart。
- 时间戳语义：原始采集时间 vs 计算完成时间严格分离（compute-cores §21.4 重点要求）。

### 9.4 中断延迟预算（T，WCET 分析输入）

| 路径 | 目标 | 说明 |
|---|---|---|
| RT 专用 IRQ → ISR 入口 | <1 μs | compute-cores §6.4 |
| RT ISR → 控制线程激活 | 有界（调度表窗口内） | 嵌套深度静态上限 |
| Safety 故障信号 → 安全态动作 | ≤ FTTI（产品风险分析定） | 不经过任何 OS 调度 |
| Linux MSI → 驱动 ISR | 软实时预算（PREEMPT_RT 下测） | M2 实测冻结 |
| mailbox 门铃 → rpmsg 处理 | RT 侧有界；Linux 侧 best-effort | RT 不等待 Linux |

### 9.5 嵌套与屏蔽规则（M）

- RT 域优先级嵌套深度静态配置上限；WCET 分析按最坏嵌套路径计算。
- 控制链关键窗口内屏蔽低优先级中断（Zephyr irq_lock 区间有界且列入 WCET）。
- Safety NMI 不可被任何域屏蔽。
- Linux 侧 irqaffinity 不得把设备中断路由到 RT/Safety hart（硬件路由表隔离 + DT 不暴露）。

---

## 第十章 跨域通信

### 10.1 通道矩阵（M：固定大小缓冲 + 门铃，无跨域锁）

| 通道 | 方向 | 载体 | 协议 | 失效语义 |
|---|---|---|---|---|
| Linux ↔ Zephyr-RT0/1/2/3 | 双向 | 共享 SRAM rpmsg 环 + mailbox | OpenAMP/rpmsg（virtio 环）；控制命令/状态遥测 | RT 侧满→丢弃+计数，不阻塞；Linux 侧超时重试 |
| RT ↔ RT（核间） | 双向 | RT SRAM 固定缓冲 + 门铃 | 单生产者单消费者环（§7.5） | 有效期过期→失效安全默认值 |
| RT ↔ RCE | 双向 | RT NoC 实时共享内存 | 命令队列 + 时间戳 | RCE 故障→RT1 降级通信模式 |
| Safety → 全域 | 单向广播 | 状态寄存器 + mailbox | 故障事件/安全态命令 | 最高优先级，接收方必须响应 |
| 各域 → Safety | 单向 | 状态寄存器/心跳 | 心跳 + 故障上报 | 心跳丢失→Safety 按 FTTI 处置 |
| Linux ↔ PMU | 双向 | 管理总线 mailbox | DVFS/电源状态请求-确认（SCMI 类，T） | PMU 拒绝违反 RT/Safety 约束的请求 |
| Linux ↔ NPU/ISP/VCU/DSP/RMU | 命令 | DRAM 命令队列 + DMA | 统一任务描述符（compute-cores §21.2）+ 统一状态机（§21.3） | 超时→TIMEOUT 状态 + 资源归属规则 |

### 10.2 rpmsg/OpenAMP 布局（T）

- 每 RT 实例一对 virtio 环（tx/rx）+ 共享缓冲池，静态分配于共享 SRAM；环大小按最坏消息速率 × 最大消息长静态定容。
- 消息头携带统一数据交换字段（§21.4）；控制命令带 deadline，过期命令 RT 侧拒绝执行并回报。
- Linux 侧 rpmsg 字符设备/总线驱动；用户态 ROS 2 节点经专用桥接节点访问 RT 服务（不让每个 ROS 节点直连 rpmsg）。
- **RT 侧 rpmsg 服务线程为低优先级**（§6.1），处理不阻塞控制链；Linux 崩溃时 RT 继续运行（使能状态保持或按安全策略降级，T）。

### 10.3 大数据路径（M）

- 图像/张量/点云等大块数据**不走 rpmsg 环**：Linux 侧 CMA/DMA-buf 分配 → IOMMU 映射 → 加速器 DMA 直取；RT 域需要感知结果时只接收**固定大小摘要**（状态向量/目标列表），不接收原始大数据。
- NPU 推理结果供 RT 使用时经「上一有效值 + 过期标记」模式（§6.3 禁令 2）。

---

## 第十一章 设备归属与驱动模型

### 11.1 归属表（M：每设备唯一归属域，跨域访问经属主转发）

| 设备/加速器 | 属主 | 驱动位置 | 备注 |
|---|---|---|---|
| NPU / DSP / ISP / IPE / VCU / RMU | Linux | `software/linux/drivers/` | 统一任务描述符 + DMAengine + IOMMU |
| PCIe/NVMe/USB/Ethernet（普通） | Linux | 内核标准驱动 | 首代 PCIe Controller+PHY 购买 IP |
| EtherCAT/TSN/CAN FD | RT 域（经 RCE） | Zephyr 驱动 + RCE 固件 | Linux 侧仅经 rpmsg 看遥测 |
| 高频传感器（IMU/力矩/编码器） | RT 域 | Zephyr 驱动 | 时间戳硬件打标 |
| 低速传感器/外设（I2C/SPI/UART/GPIO/PWM） | 按关键性拆分（T） | Linux 或 Zephyr | 安全相关 GPIO（使能/急停）归 Safety/RT |
| PMU | PMU 固件 + Linux 代理驱动 | `software/firmware/pmu/` + Linux cpufreq/SCMI 类 | Safety 不可被覆盖 |
| 看门狗/故障收集/锁步比较器 | Safety | `software/firmware/safety/` | 独立 |
| Mailbox/共享 SRAM | 各域自有驱动 | 共享 DT 描述 | 窗口权限固件锁定 |
| DDR/LLC/IOMMU/RMU | 固件基线 + Linux 驱动 | Linux memory/QoS 驱动 | RT 预留不可削减 |

### 11.2 驱动模型约定（T）

- Linux 侧：标准平台驱动 + DT；加速器驱动实现统一任务描述符提交/完成/超时/取消语义（compute-cores §21.2/21.3），取消粒度按硬件能力声明。
- Zephyr 侧：设备驱动静态实例化；ISR 最小化；驱动缓冲静态分配。
- 固件侧：RCE/PMU/Safety 固件接口文档化（寄存器/命令/状态机），纳入 `docs/specs/` 后续分模块规格。
- 所有驱动必须声明：DMA 地址语义（IOVA）、缓存维护责任、错误上报路径（是否入 Safety）。


---

## 第十二章 实时性保障与 WCET

### 12.1 保障链条（M）

硬实时截止时间由以下链条共同保障，缺一环则论证失效：

1. **驻留**：关键代码/数据驻 TCM（固定或可证明上界访问延迟）；不依赖 DRAM QoS（ADR-0002）。
2. **静态**：线程/内存/中断/缓冲全静态；控制周期零动态分配、零缺页。
3. **有界**：所有共享资源阻塞有界（无锁环 + 丢弃策略）；长延迟指令最大周期已知；中断嵌套深度静态上限。
4. **隔离**：RT 独立频率域（600 MHz 固定）、独立 NoC 平面、独立中断路径；Linux DVFS/崩溃不波及。
5. **可分析**：WCET 分析覆盖最坏路径（cache 状态、嵌套、总线争用上界）；ISSUE-004（600 MHz 下真实 WCET）为 P0，算法团队必须证明预算满足（compute-cores §6.5）。

### 12.2 1 kHz 中央控制周期预算（引自 compute-cores §6.5，OS 调度表按此布局）

| 阶段 | 窗口 | 预算 | OS 实现 |
|---|---|---:|---|
| 输入快照与通信数据接收 | 0～60 μs | 60 μs | RT0 调度表首段；RT1/RCE 数据经 RT SRAM 快照 |
| 状态估计更新 | 60～210 μs | 150 μs | RT0 阶段线程 |
| 运动学及动力学计算 | 210～610 μs | 400 μs（240000 cycles @600 MHz） | RT0 阶段线程；可 RT3 并行分片（T） |
| 控制结果生成及一致性检查 | 610～730 μs | 120 μs | RT0 阶段线程 |
| 实时通信输出 | 730～900 μs | 170 μs | RT1/RCE 定时发送 |
| 调度与时间裕量 | 900～1000 μs | 100 μs | 裕量不得被后台任务侵占 |

- 阶段可跨核并行，但窗口与预算不变；任何阶段超预算→超时检测→降级/安全态请求（§13）。
- 高频本地电流环原则上由分布式驱动控制器承担；中央 RT 集中处理全部关节前必须经计算负载验证（compute-cores §6.3）。

### 12.3 抖动与延迟验收（引自 compute-cores §6.7）

| 项 | 要求 |
|---|---|
| TCM 访问时间 | 固定或有可证明上界 |
| 中断响应 | 规定配置下满足预算（<1 μs 目标） |
| 周期任务启动抖动 | <1 μs 目标 |
| 控制周期完成率 | 规定负载下 100%（超时即故障事件） |

---

## 第十三章 功能安全与故障处理

### 13.1 故障分级与路径（M）

| 故障 | 检测者 | 路径 | 响应 |
|---|---|---|---|
| 锁步失配 | 硬件比较器 | NMI 级 → Safety 固件 | FTTI 内安全态；不经过任何 OS |
| ECC 双比特（TCM/SRAM/LLC/DDR） | ECC 逻辑 | Safety 故障寄存器 | 受影响域隔离/复位；安全态按风险分析 |
| ECC 单比特 | ECC 逻辑 | 计数上报（EDAC/Safety） | 阈值超限→预防性处置 |
| RT 周期超时 | RT 调度表监督 | RT 本地降级 + 上报 Safety | 受控停止/降级模式 |
| Linux 崩溃/心跳丢失 | Safety 看门狗监督 | Safety 独立判定 | RT/Safety 继续运行；Linux 域复位 |
| 电压/温度/时钟异常 | PMU 监控 | PMU → Safety | 降频/关断/安全态 |
| NoC 超时/IOMMU 翻译失败 | 硬件 + 驱动 | 上报 Safety | 设备隔离；故障记录 |

### 13.2 安全态与降级（T，按产品风险分析/FTTI 定）

- 安全态动作序列：执行器使能切断 → RT 受控停止 → 故障记录 → 通知 Linux（尽力而为）。
- 降级模式：单 RT 核故障→RT3 接管；通信故障→本地保持/受控停止；Linux 故障→RT 自主安全运行。
- **FTTI 由产品风险分析确定，不是任意统一数值**（compute-cores §7.7）；双核锁步不自动满足任何 SIL/ASIL/PL 等级。
- 故障注入测试（ECC 注入、锁步失配注入、心跳停发）是 M2/M6 验收项（§16）。

### 13.3 安全域独立性论证要点（M）

- 独立 SRAM/电源/时钟/复位；NoC 硬隔离；独立中断路径；不依赖 DRAM/Linux/RTOS。
- 固件验证路径：静态分析 + 单元测试 + 故障注入 + （按等级）形式化/认证证据。
- Safety 对 PMU/Linux 的安全态命令具有最高优先级，任何域不得屏蔽或延迟。

---

## 第十四章 功耗管理协调

### 14.1 职责划分（M）

| 主体 | 职责 | 边界 |
|---|---|---|
| PMU 固件 | 电压/频率/电源域/温度保护；执行 DVFS 请求 | 不得覆盖 Safety 独立管理要求；不得违反 RT 约束 |
| Linux cpufreq/cpuidle | 应用域（X/P/E）调频调闲；经 mailbox 向 PMU 请求 | 请求被 PMU 校验（RT/Safety/带宽约束）后执行 |
| RT 域 | 600 MHz 固定独立频率域；不参与 DVFS | 频率调整不得影响 RT（M） |
| Safety | 监督功耗状态异常（电压/温度故障） | 最高优先级处置 |

### 14.2 协调规则（M/T）

- **DRAM 降速/降频**（8533→6400 或更低）前必须经 RMU 驱动复核带宽利用率（ADR-0002：6400 档 97.7% 无裕量）；高负载模式禁止降速。
- **整芯片动态功耗预算**（ADR-0001：25 W 约束 SKU）：PMU 联合调节 CPU/NPU/加速器同时运行状态；RT/Safety 预留不参与削减。
- E-Core 热插拔/集群断电（O）：housekeeping 迁移后方可执行；critical/performance 分区不受影响。
- 30 W 为指定典型综合负载预算，非全单元同时峰值保证（ADR-0004）；OS 侧负载管理（NPU/ISP 并发上限）是功耗预算的软件执行手段。

---

## 第十五章 软件栈与仓库映射

### 15.1 目录映射（T）

| 仓库路径 | 内容 | 对应章节 |
|---|---|---|
| `software/bootrom/` | BootROM 级初始化/镜像校验/域复位门控 | §4 |
| `software/firmware/safety/` | Safety 监控固件（RV32 裸机循环执行体） | §3.4/§6.2/§13 |
| `software/firmware/pmu/` | PMU 固件（DVFS/电源/温度） | §14 |
| `software/firmware/rce/` | RCE 协议引擎固件（EtherCAT/TSN/CAN FD） | §3.1/§10 |
| `software/rtos/` | Zephyr ×4 实例（板级 DTS/裁剪配置/静态应用） | §3.3/§6.1/§7.3 |
| `software/linux/` | OpenSBI 平台代码/U-Boot/内核配置/驱动/DT/ROS 2 集成 | §3.2/§5/§7.2/§8/§9/§11 |
| `software/libs/` | 统一任务描述符库/数据交换头/rpmsg 桥接/数值库 | §10/§11 |
| `software/benchmarks/` | 容量标定/抖动/WCET/带宽基准 | §3.2/§12/§16 |
| `docs/specs/os-architecture.md` | 本规格 | — |
| `docs/adr/0006-os-amp-architecture.md` | 关键决策 | §18 |

### 15.2 构建与集成（T）

- Zephyr：west + 板级定义（robopu_x1plus_rt0..3）；TCM 链接脚本 + footprint CI 检查（超预算构建失败）。
- Linux：OpenSBI（平台过滤 hart）→ U-Boot → kernel（PREEMPT_RT + AIA + IOMMU + rpmsg + EAS）；DT 单源（固件与 Linux 共享基线描述）。
- 固件：各自裸机/RTOS 构建；镜像签名 + A/B 槽打包。
- 集成测试：QEMU AMP 模型先行（§16），Verilator 最小 SoC 跟进。

### 15.3 与当前 RTL 进展的差距（M：如实声明）

- E-Core 当前仅 Stage0 RV64I 子集（ADR-0003/0005，rv64ui 55/55）；**本规格的 Linux SMP/AMP 启动按架构目标定义，当前 RTL 尚不支持**。
- 最小可启动系统（M2）需要：E-Core RV64IMAC + M-mode/CSR/陷阱 + MMU（或 PMP-only 方案）+ 最小 SoC（UART/定时器/中断控制器/DRAM 模型）+ OpenSBI 移植。
- X/P/RT/Safety 核 RTL 均未开始；OS 设计先行冻结接口，RTL 按规格实现。

---

## 第十六章 验证与验收计划

### 16.1 分阶段验证（T）

| 阶段 | 平台 | 内容 | 通过判据 |
|---|---|---|---|
| V0 模型级 | QEMU virt 改造（9 hart Linux + Zephyr RT 模型 + mailbox 模拟） | 启动顺序/rpmsg/cpuset/调度类布局 | Linux shell + RT 周期任务运行 + rpmsg echo |
| V1 RTL 最小系统 | Verilator 最小 SoC（E-Core + UART/定时器/中断/DRAM 模型） | OpenSBI→Linux 单核启动；RT 裸机周期任务 | bootrom 打印 + 1 kHz 任务抖动实测 |
| V2 AMP 集成 | Verilator/QEMU 混合 | Safety 先行启动/域隔离/故障注入 | Linux 崩溃 RT 存活；故障→安全态 ≤FTTI |
| V3 性能/WCET | RTL 仿真 + 基准 | 容量标定/中断延迟/周期预算/带宽 QoS | §12.3 验收表 + ISSUE-004 WCET 证明 |
| V4 系统级 | FPGA/硅后（M6） | 全栈 ROS 2 + 控制链 + 故障注入 | 产品级验收 |

### 16.2 验收红线（M）

- 每项「通过」必须附实际运行证据（项目进展协议）；仿真模型级通过不得宣称为 RTL 级通过。
- TCM footprint 超预算 = 构建失败；控制周期超时 = 故障事件（不是统计噪声）。
- 故障注入：ECC 双比特/锁步失配/心跳丢失三类必测，安全态响应 ≤FTTI。
- 隔离测试：Linux 侧故意越权访问 RT/Safety 保留区 → 必须被 PMP/IOMMU/NoC 拦截并上报。

---

## 第十七章 开放问题与风险

| 编号 | 问题 | 影响 | 优先级 | 关联 |
|---|---|---|---|---|
| OS-001 | E-Core 达到 RV64GCV 前 Linux SMP 无法全 9 核验证 | M2 路径 | P0 | ISSUE-013；ADR-0003/0005 |
| OS-002 | RT-Core 600 MHz 真实 WCET 证明（400 μs 动力学预算） | 硬实时成立性 | P0 | ISSUE-004 |
| OS-003 | E/RT 中断控制器具体规格（AIA 子集 vs 专用 PLIC 类） | §9 寄存器级设计 | P1 | 需 SoC 中断架构 ADR |
| OS-004 | SoC 物理地址映射冻结（TCM/SRAM/DRAM/MMIO 基址） | §7.1 数值 | P1 | 需地址映射 ADR |
| OS-005 | LLC QoS 分区粒度（way/容量）与 RMU 寄存器接口 | §8.2 | P1 | comm-storage §6 |
| OS-006 | Zephyr 裁剪后 I-TCM 128 KiB footprint 可行性 | §3.3 | P1 | M2 审计 |
| OS-007 | DRAM 容量 SKU 矩阵与 Sv39/Sv48 选择、CMA 容量 | §7.2 | P2 | 产品定义 |
| OS-008 | 安全等级目标（SIL/ASIL/PL）与 Safety 固件认证路径 | §13 | P1 | 产品风险分析 |
| OS-009 | PREEMPT_RT 与 AIA/EAS 在异构容量核上的实测延迟 | §5.2 | P2 | M2 实测 |
| OS-010 | RCE 实现形态（硬件状态机 vs 可编程引擎 vs 小 RT 处理器）对固件接口影响 | §10/§11 | P1 | compute-cores §12 |

**风险声明**：本规格为设计提案（v0.1），T 级参数未经仿真/实测冻结；「Linux SMP 9 核」「AMP 启动」等能力在当前 RTL 上尚不存在（§15.3），不得据此宣称系统已可运行。

---

## 第十八章 与既有 ADR/规格的衔接

| 上游决策 | 本规格承接 |
|---|---|
| ADR-0001（VLEN 统一 256 方案 A；25 W 推荐 1X+3P+4E） | §3.2 SMP 前提；§1.3/§14 功耗分支 |
| ADR-0002（三平面 NoC、Directory 一致性、LPDDR5X-8533 优先、RT 驻 TCM） | §2/§7/§8/§9 全部内存与总线设计 |
| ADR-0004（X1+ 30 W 全配置；18 模块职责） | §3 核心分配；§11 设备归属；§14 功耗 |
| ADR-0003/0005（E-Core Stage0 现状与回归边界） | §3.2 ISA 门槛；§15.3 差距声明 |
| compute-cores §6.5/6.6/6.7（周期预算/运行规范/验收） | §6/§12 逐条承接 |
| compute-cores §21（接口/任务描述符/数据交换/单位） | §7.5/§10/§11 协议设计 |
| comm-storage §9（IOMMU）/§12（PCIe 首代购买 IP） | §7.2/§4.3 |

**本规格新增决策**（详见 ADR-0006）：D1 三域 AMP 拓扑；D2 Linux SMP 覆盖 X/P/E + 容量不对称调度；D3 RT 每核一 Zephyr 实例（AMP 非 SMP）；D4 Safety 裸机循环执行体；D5 跨域共享内存协议（non-cacheable 优先 + 无锁环 + 门铃）；D6 中断分域（应用 AIA / RT 专用 / Safety 独立）；D7 OS 侧总线配置权划分（RMU QoS/IOMMU/路由，RT 预留不可削减）；D8 启动顺序 Safety 先行 Linux 最后。

---

## 附：五问速查

| 用户问题 | 答案摘要 | 章节 |
|---|---|---|
| 每个核心如何分配？ | X+P+E 9 核 Linux SMP（X 专核串行关键路径、P 吞吐、E housekeeping）；4 RT 核各跑一个 Zephyr 实例（控制链/通信/高频估计/冗余）；Safety 锁步对跑独立监控固件；RCE/PMU 各自固件 | §3 |
| 进程与线程如何设置？ | Linux：cgroup cpuset 四分区 + SCHED_DEADLINE/FIFO/OTHER + EAS 容量调度 + PREEMPT_RT（软实时）；RT：全静态线程 + 时间触发调度表 + 优先级嵌套有界；Safety：固定循环执行体 | §5/§6 |
| 内存空间如何管理？ | 物理分区（TCM/RT SRAM/Safety SRAM/共享 SRAM/DRAM）+ reserved-memory 隔离；Linux Sv39/Sv48 + CMA + IOMMU；RT PMP 静态零缺页；跨域 non-cacheable 无锁环协议；PMP+IOMMU+NoC 三重隔离 | §7 |
| 总线如何设置？ | 拓扑硬件定；OS 配置 RMU QoS/带宽 token/DDR 调度类/IOMMU 上下文/中断路由；RT 预留不可削减；DT 单源基线 | §8 |
| 中断如何处理？ | 应用域 AIA（APLIC+IMSIC）；RT 专用快速中断（<1 μs、嵌套有界）；Safety NMI 级独立路径；mailbox 门铃跨域；全局 mtime 同步 | §9 |