# ADR-0002：通信与存储系统架构（三平面 NoC、Directory 一致性、LPDDR5X-8533、五大自主 IP 体系）

- 状态：已接受（设计决策记录）
- 日期：2026-12-16
- 关联：[`docs/specs/comm-storage.md`](../specs/comm-storage.md)（完整设计文档，30 章）、[ADR-0001](0001-xcore-x1plus.md)（X-Core / X1+ 演进）
- 适用：RoboRV-X1 基线与 RoboRV-X1+ 演进配置；带宽升级由 X1+ 流量预算驱动，基线可降速运行

## 背景

CPU/NPU/DSP 决定计算能力上限，而通信、存储、互联与数据搬运决定实际能发挥多少性能。X1+ 配置（1×X-Core + 4×P + 4×E + 4×RT + 2×Safety + 32 TOPS NPU + 多路 ISP/DSP/视频 + 128 bit LPDDR5X）下，必须回答：十几个处理器/加速器如何高效共享内存、如何保证数据正确性、NPU 满载时实时控制数据如何准时送达、100 GB/s 级带宽下如何控功耗、纳秒级时间戳与亚微秒级多设备同步、并发乱序多优先级请求处理、掉电/老化/局部错误下的数据完整性、高速接口 PHY-协议-驱动协同。

## 决策

### D1：三个逻辑独立的通信平面，而非单一 AXI 总线

256 bit @ 1 GHz 共享总线仅 32 GB/s，低于 LPDDR5X 峰值，且仲裁/布线/阻塞/扩展性均不可接受。划分：

1. **一致性计算平面**：CPU、L2、L3（Coherent NoC + Directory/Home Agent/Snoop Filter）；
2. **高带宽数据平面**：NPU、ISP、DMA、DDR、高速外设（Data NoC，AXI/Packet Router/QoS/IOMMU）；
3. **确定性实时平面**：RT-Core、传感器、工业网络、实时 SRAM（独立 RT NoC）。

三平面可部分共享物理链路，但必须有明确资源分配与延迟约束。六层系统划分：L0 核心内部存储 / L1 片上互联 / L2 内存系统 / L3 持久化存储 / L4 高速外部通信 / L5 实时与传感器通信。

### D2：NoC 采用分层 Crossbar + 2D Mesh + 独立实时互联

- 协议分层：CPU 一致性域用 TileLink-C 或 CHI 类成熟协议（CHI 许可需评估）；设备接口 AXI4/AXI5；流式 AXI4-Stream；配置 APB/AXI4-Lite；NoC 内部自定义 Flit Packet；实时互联定制确定性协议。
- 第一代路由：**确定性 XY 路由**（可预测、便于静态带宽分析；不自动解决所有协议级死锁）。
- 流控：**Credit-Based**（避免长组合反压路径；BufferDepth ≥ Rate × RTT）。
- 虚拟通道按**协议依赖图**划分（请求/探测/响应/数据返回等），不按优先级随意划分；解决队头阻塞与循环依赖。
- 仲裁混合：硬实时预留时隙（TDMA）→ 延迟敏感 CPU → 带宽保障 NPU/ISP（WRR/DRR）→ 后台流量；各级规定最小服务率与最大连续占用，防饥饿（Aging）。
- 规格：数据主干 512 bit @ 1.0～1.5 GHz（单链路 512 bit @ 1.2 GHz = 76.8 GB/s）、次级 256 bit、实时 128 bit @ 500 MHz、配置 32/64 bit；每端口 VC 4～8、每 VC 4～16 Flit 起步；Router 2～4 cycle；Cache Line 64 B；Parity/ECC。
- **链路带宽之和 ≠ 系统可用带宽；二分带宽与热点链路才是约束**，需多并行链路与分布式 DDR 接入点。

### D3：分布式 Directory-Based 一致性（MESI 类），第一代不做 MOESI

- Snoopy 广播在 9+ 应用核规模开销过大；每条 Cache Line 指定 Home Agent 管理（Tag/状态/Sharer Vector/Owner/瞬态事务状态/ECC）。
- 瞬态状态与并发冲突才是硬骨头：需 Transaction Tracker、MSHR、Probe Queue、Writeback Buffer、Retry Queue、Snoop Filter、Conflict Detector、瞬态状态机。
- 目录容量需按**非包含式 LLC + CPU 私有 Cache 覆盖范围**规划，不能只按 LLC 行数估算（16 MiB/64 B = 262144 行 × 9 bit sharer ≈ 288 KiB 仅位图）。
- **Cache Coherence ≠ Memory Consistency**：RISC-V RVWMO 需正确支持 FENCE/FENCE.I/Acquire/Release/LR/SC/AMO/Zacas/MMIO 顺序；内存屏障不能替代非一致性 DMA 所需的 Cache 清理/失效。
- 一致性协议用 Murphi/TLA+ 抽象建模 + 形式化验证。

### D4：LLC 16 MiB（可扩 32 MiB）、SRRIP/DRRIP、防污染

8～16 Bank、64 B Line、16 Way、SECDED、XOR Hash 地址映射、非严格包含式优先探索。替换选 SRRIP（2 bit RRPV，抗扫描污染，适合运动规划/点云/图像/模型混合负载）。污染控制：Cache Bypass、No-Allocate Read、Write Combining、Way Partition、每 Master MSHR 配额；NPU 大模型顺序流量走 DMA + 本地 SRAM，不默认经过 CPU Cache。

### D5：内存升级为 LPDDR5X-8533 128 bit（X1+ 流量预算驱动）

高负载 Traffic Model 合计 67 GB/s（X-Core 5 + 4P 10 + 4E 3 + NPU 25 + ISP 12 + 视频 3 + NVMe 3 + Ethernet 2 + USB 1 + DSP 2 + 其他 1；避免同阶段重复计数）：

- LPDDR5X-6400：峰值 102.4 GB/s，70% 有效 = 71.68 GB/s → 利用率 93.47%，无裕量，排队延迟恶化；
- LPDDR5X-8533：峰值 136.53 GB/s，70% 有效 = 95.57 GB/s → 70.1%，预留突发空间。

**优先设计支持 8533，允许低成本产品降速运行**（与基线 README §13.3 一致）。调度：QoS-Aware FR-FCFS（Timing Ready → Deadline/预留 → Aging → Row Hit → Oldest）；硬实时任务驻留 TCM/实时 SRAM，不依赖 LPDDR 调度保障截止时间。时序引擎覆盖 tRCD/tRP/tRAS/tRC/tRRD/tFAW/tCCD/tRFC/tREFI/tWR/tWTR/tRTP；地址映射 Channel/Bank 交织 + XOR Hash（粒度需负载仿真权衡 Row Buffer 局部性）。**Controller + PHY 第一代采购硅验证组合，不自研 LPDDR5X PHY。**

### D6：异构 DMA 体系（RoboDMA）

Memory/Peripheral 互搬、Scatter-Gather、Linked List、2D/3D/Stride、Circular/Ping-Pong、Packing/Byte Swap/格式转换、CRC、硬件时间戳。描述符固定 64 B Cache Line 对齐（需规定字节序/对齐/所有权/完成语义）。硬骨头：Outstanding 追踪、AXI ID 重组、4 KiB 边界拆分、非对齐 Byte Enable、位宽转换、Cache 同步、IOMMU 翻译、取消/复位在途事务。通道配置：通用 8～16、实时 8、NPU 独立 4～8、ISP 独立、Ethernet 每端口独立队列、PCIe 独立/共享。

### D7：RISC-V IOMMU

设备上下文 + IOTLB + 多并发 Page Walker + 权限检查 + 错误上报。高带宽设备优先 2 MiB 大页、独立/分组 IOTLB；实时缓冲区预分配固定映射，实时路径避免运行时缺页。

### D8：持久化存储分层 + PCIe 4.0 采购

Boot ROM → OSPI NOR（自研，含 XIP，早期能力建设练手项目）→ UFS 3.1/4.0（可选，采购 Host IP）→ PCIe NVMe（主机侧 = PCIe RC + Linux NVMe 驱动 + IOMMU + DMA-Coherent Buffer，不自研 SSD 控制器/FTL/LDPC）。PCIe 4.0 8～12 Lane（NVMe ×4 + 外部 AI 扩展 ×4 + 其他），RC 为主、部分端口可选 EP；单 Lane 16 GT/s 128b/130b ≈ 1.969 GB/s，×4 ≈ 7.88 GB/s。**Controller + PHY 采购，自研 AXI/NoC Bridge、地址映射、DMA、QoS、驱动。**

### D9：确定性通信（RoboNet）与全局时间（RoboTime）为自研重点

- Ethernet：1×10GbE + 2×2.5GbE + 2～4×1GbE TSN + EtherCAT 专用主站资源；MAC 自研或采购，10GbE PCS/SerDes 采购。CRC-32（0x04C11DB7）需 64 bit 并行 XOR 网络（XGMII 64 bit × 156.25 MHz），GF(2) 矩阵展开。
- TSN：802.1AS/Qbv 必须，Qav/Qbu/802.3br/Qci 高优先，CB/Qcr 可选（注意并入 802.1Q 的版本）。Qbv 8 队列 Gate + GCL SRAM + 双缓冲时间表 + Guard Band/帧抢占 + 帧长可行性判断（1500 B @ 1 Gbps ≈ 12 μs）；Qav 有符号定点 Credit 累加器，难点在与 Qbv/严格优先级/抢占组合的正确性。
- PTP/GTU：硬件时间戳必须在采样点捕获（软件收包打戳混入 DMA/中断/调度延迟）。GTU：250 MHz（4 ns 原始周期）、64 bit ns + 32 bit 小数、16～32 Capture/Compare 通道、Frequency/Phase Adjustment、独立单调时间、外部 PPS。**4 ns 分辨率 ≠ 4 ns 同步精度**。Offset = ((t2−t1)−(t4−t3))/2，需补偿链路不对称/PHY 延迟/频偏。DPLL/PI 伺服：硬件提供高精度累加与捕获，协议栈与伺服算法留软件。
- EtherCAT：主站定位（RT-Core + 商业协议栈 + 硬件调度 DMA + 专用 MAC），DC 时间与 GTU 关联；注意 ETG 许可。
- CAN FD 6～8 通道（仲裁 1 Mbps / 数据 8 Mbps 目标 / 64 B / GTU 时间戳 / Message RAM ECC）：优先采购 IP，自研投入集中在 DMA/时间戳/实时 SRAM/调度。
- MIPI CSI-2：PHY 采购；CSI→ISP 保持紧凑 RAW 格式（RAW10 展开 16 bit 容器带宽 +60%），计算单元附近再转换；8 路 1080P60 RAW12 ≈ 1.493 GB/s，RGB888 ≈ 2.986 GB/s，全链路多次读写可达 10～30 GB/s——**关键在后端数据通路**。
- SPI 差异化：**定时触发 SPI + 自动 DMA + 硬件时间戳**（IMU 采样零 CPU 介入）；I3C 2～4 通道（DAA/IBI/开漏推挽切换）。

### D10：CDC/RDC 与 ECC 基础库自研

时钟域清单见 spec §21（X-Core 3 GHz ～ AON 低频）。单比特多级同步器、脉冲 Toggle/Handshake、多比特 Req/Ack、大数据 Async FIFO（Gray = Binary ⊕ (Binary >> 1)，仍需偏斜约束/复位协调/深度匹配）、跨域时间戳 Snapshot/专用分发。跨电源域：Isolation/Level Shifter/Retention/Bus Quiesce/在途事务 Drain/UPF；**一致性核心深度关电前必须与一致性系统完成事务协调**。ECC：SECDED 为主（64+8 bit 开销 12.5%；128+9 ≈ 7.03%），分区保护表见 spec §22；LPDDR5X 系统级/Inline ECC。压缩（BDI/Delta/RLE/LZ4 等）先在 NPU DMA/日志/专用缓冲验证，**第一代不对一致性 L3 做变长压缩**。

### D11：五大自主 IP 体系为长期竞争力核心

**RoboLink**（三平面 NoC + Directory + QoS）、**RoboMem**（Cache/LLC/调度/IOMMU/ECC/SRAM/压缩）、**RoboDMA**（多维/SG/零拷贝/实时）、**RoboTime**（GTU/PTP/DC/时间戳/硬件触发）、**RoboNet**（Ethernet/TSN/EtherCAT/CAN FD/实时调度）。竞争力不押在更大 ROB/更宽向量/更高 TOPS，而在多速率多协议多时间约束模块于有限带宽/面积/功耗下正确、高效、低延迟、可预测地协同。

## 自研 vs 采购分界（摘要）

- **自研**：Cache/LLC Controller、三平面 NoC、QoS、General/Tensor/Realtime DMA、GTU、PTP 硬件、TSN Scheduler、Mailbox、SRAM Controller、ECC 基础库、SPI 定时采样引擎、Performance Monitor、OSPI NOR、CDC 基础库。
- **采购**：LPDDR5X PHY + Controller（初代）、PCIe 4.0 PHY + Controller、USB 3.2、UFS M-PHY + Host、MIPI D/C-PHY、10GbE SerDes/PCS、PLL、SRAM Compiler、CAN FD IP、一致性互联（团队经验不足时）。
- 采购 IP 不免除协议集成、功耗验证、系统仿真与物理设计。

## 研发路线

四阶段：算法级建模（C++/Python/SystemC）→ 周期级仿真（gem5/Ruby/Garnet/BookSim/Ramulator 2.0/DRAMsim3/DRAMSys/SystemC TLM/OMNeT++/ns-3/CACTI）→ RTL（Chisel/SV + 统一基础库）→ 验证（Directed/CRV/UVM/SVA/Formal/差分/CDC/RDC/Lint/STA/FPGA/Emulation/Power；FIFO/AXI Bridge/Arbiter/Credit/一致性/Directory/DDR Timing/IOMMU/DMA 描述符/TSN Gate/时间计数器重点形式化）。模块学习顺序 14 阶段（FIFO→SPI/I2C→AXI→CDC/ECC→SRAM/DMA→Cache/MSHR→Ethernet/PTP→CAN/TSN→NoC→Directory→IOMMU/DDR→高速 IP 集成→SoC 仿真→FPGA/物理）。五门理论：体系结构、排队论与网络演算、离散数学与形式化、信息论与有限域代数、DSP 与控制理论。

## 后果

- 正面：实时确定性有物理隔离保障；带宽裕量支撑 X1+ 高负载；时间系统统一可比较；自研聚焦差异化 IP，采购压缩流片风险。
- 负面/风险：三平面 + Directory 验证复杂度极高（瞬态状态组合爆炸）；8533 PHY 采购成本与工艺绑定；TSN/PTP 系统级精度受链路不对称与时钟噪声限制；NoC 二分带宽需流量矩阵仿真确认。
- 后续工作：Traffic Model 落位 `models/python/`；NoC/一致性/DDR 调度周期级模型；基础库（FIFO/Arbiter/CRC/ECC/CDC）RTL 起步；TSN Gate 与 GTU 形式化属性；与 ADR-0001 的 X1+ 功耗预算联合评估。
