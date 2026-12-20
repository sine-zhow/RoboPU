# ADR-0006：操作系统三域 AMP 架构（Linux SMP + Zephyr ×4 + 独立 Safety 监控）

- 状态：已采纳（设计提案 v0.1，T 级参数待评审冻结）
- 日期：2026-12-20
- 关联：`docs/specs/os-architecture.md`（完整规格 18 章）；上游 ADR-0001/0002/0004；compute-cores §6/§7/§21；comm-storage §2/§9；xcore.md §中断/内存管理
- 触发：用户提问「在这个 SoC 上运行的操作系统如何分配核心、设置进程线程、管理内存、设置总线、处理中断」；用户拍板 Linux SMP + RTOS AMP、Zephyr、规格文档交付。

## 背景

X1+ 为 15 物理核 / 14 逻辑上下文异构 SoC：X/P/E 均 RV64GCV 且应用 ISA 兼容（VLEN 统一 256，ADR-0001 方案 A）；RT-Core RV64IMAFDC 无 V、600 MHz 固定、每核 I-TCM 128 KiB + D-TCM 256 KiB、共享 RT SRAM 4 MiB；Safety RV32IMAC 双核锁步、独立 SRAM。硬实时运行规范（compute-cores §6.6）禁止控制周期内动态内存/缺页/等待 Linux/依赖 NPU 完成。三平面 NoC 中 RT/Safety 不在应用一致性域。

## 决策

### D1：三域 AMP，而非单一 OS 覆盖全芯片

应用域 Linux SMP（X+P+E 9 hart）+ 实时域 Zephyr ×4（每核一实例）+ 安全域独立裸机监控固件；RCE/PMU 各自固件。
**理由**：ISA 分域是硬约束（RV32 Safety 不可能跑 Linux；RT 无 V 且硬实时规范与 Linux 调度/缺页/锁语义冲突）。
**备选被否**：单一 PREEMPT_RT Linux + isolcpus（WCET 难证明，违反 §6.6）；seL4 微内核（驱动/生态成本极高，RT/Safety 仍需独立固件）；全自研 OS（工程量最大，生态从零）。

### D2：Linux SMP 覆盖 X/P/E，容量不对称调度

VLEN 统一 256 → 向量状态线程可合法迁移；EAS + capacity-dmips-mhz 表达 X≫P≫E 容量差；cgroup v2 cpuset 四分区（critical=X-Core 专核 / performance=P / general=P / housekeeping=E）；SCHED_DEADLINE 带宽预留承载 MPC/规划周期任务；PREEMPT_RT 仅作软实时补充。
**理由**：机器人生态（ROS 2/DDS）需要 Linux；X-Core 串行关键路径专核化避免 OoO 大核被背景任务污染。
**门槛**：E-Core 达到 RV64GCV 前 SMP 只能先在 X/P 验证（ISSUE-013，当前 RTL 仅 Stage0 RV64I）。

### D3：RT 每核一 Zephyr 实例（AMP），非 Zephyr SMP

静态任务→核绑定；WCET/TCM 分区/中断路由按核封闭。Zephyr 选型理由：RISC-V 支持成熟、DT 驱动模型、OpenAMP/rpmsg 现成、EtherCAT/TSN 生态。
**备选被否**：Zephyr SMP（共享就绪队列引入跨核锁与迁移抖动）；FreeRTOS（AMP 通信/设备模型需自建）；自研 RT 内核（正确性/WCET 论证从零）。
**代价**：Zephyr footprint 需裁剪进 I-TCM 128 KiB（OS-006，M2 审计）。

### D4：Safety 域裸机循环执行体，不跑通用 OS

固定调度表、无动态任务/堆/阻塞等待；独立 SRAM/电源/时钟/复位/中断路径；FTTI 内安全态不经过任何 OS。
**理由**：RV32IMAC + 独立运行资源（RRV-S-REL-001）；安全论证路径是固件级验证/认证，不是通用 OS。锁步不自动满足任何 SIL/ASIL/PL。

### D5：跨域共享内存协议——non-cacheable 优先 + 无锁环 + 门铃

RT/Safety/RCE 不在应用一致性域（compute-cores §21.1 显式/独立管理）；共享缓冲只落共享 SRAM/RT SRAM 专用窗口（不在 DRAM）；单生产者单消费者环 + cache line 对齐 + 索引数据分离；默认 non-cacheable，cacheable 需显式 flush/invalidate + 版本号；统一数据交换头（时间戳/有效期/质量）；禁止跨域指针/动态分配/锁。
**理由**：WCET 友好、失效语义明确（满→丢弃+计数，过期→失效安全默认值）；RT 不依赖 DRAM 存活与 QoS（ADR-0002）。

### D6：中断分域——应用 AIA / RT 专用 / Safety 独立

应用域 AIA（APLIC+IMSIC，xcore.md 已定）；RT 专用快速中断控制器（<1 μs 响应、优先级嵌套静态上限）；Safety NMI 级故障路径不可屏蔽；mailbox 门铃跨域（Linux 侧默认 E-Core，不扰 X-Core）；全局 mtime 跨域同步。
**待冻结**：E/RT 具体控制器规格需 SoC 中断架构 ADR（OS-003）。

### D7：OS 侧总线配置权划分

NoC 拓扑硬件定；OS/固件配置 RMU QoS（带宽 token/deadline/最小预留）、DDR 调度类、IOMMU 上下文、中断路由、NoC 访问控制窗口；**RT/Safety 最小预留不可被 Linux 运行期削减**；NoC 安全窗口运行期不可被 Linux 放宽；DT 单源基线避免固件/Linux 双写漂移。
**理由**：ADR-0002 QoS 机制（Request Age/Master ID/QoS Class/Deadline/Bandwidth Token）需要明确的软件配置权与不可削减约束。

### D8：启动顺序 Safety 先行、Linux 最后；hart 视图隔离

BootROM → Safety（自检+看门狗+复位许可门控）→ PMU（电源/时钟/DDR 训练）→ RT Zephyr（TCM 装载，安全空闲态）→ RCE → OpenSBI/U-Boot/Linux（9 hart）→ rpmsg → 使能握手。Linux DT 仅含 hart0–8；RT/Safety 表现为 reserved-memory + mailbox + 固件节点；PMP+IOMMU+NoC 三重隔离。
**理由**：RT/Safety 存活不依赖 Linux；Linux 崩溃重启不重置 RT 域；DDR 训练失败降级 8533→6400（ADR-0002）。

## 后果

- 正面：硬实时/功能安全/通用生态三者解耦；各域失效语义明确；与既有 ADR-0001/0002/0004 及 compute-cores §6/§21 逐条衔接；OS 设计先行冻结接口，RTL 按规格实现。
- 负面/风险：跨域协议（缓存维护/有效期/丢弃策略）验证复杂；Zephyr TCM footprint 风险（OS-006）；E/RT 中断控制器与物理地址映射未冻结（OS-003/004）；当前 RTL 与架构目标差距大（E-Core 仅 RV64I Stage0，X/P/RT/Safety 未开始），本 ADR 不宣称系统已可运行。
- 验证路径：V0 QEMU AMP 模型 → V1 Verilator 最小 SoC → V2 域隔离/故障注入 → V3 WCET/抖动实测 → V4 FPGA/硅后（os-architecture §16）。
- 开放问题 OS-001～OS-010 见 os-architecture §17；P0：E-Core ISA 达标（ISSUE-013）、RT WCET 证明（ISSUE-004）。