# noc — 片上互联（RoboLink）

三平面 NoC 设计，规格见 [`docs/specs/comm-storage.md`](../../docs/specs/comm-storage.md) §3～5，决策见 [ADR-0002](../../docs/adr/0002-comm-storage-architecture.md)。

| 子目录 | 内容 |
|---|---|
| `coherent/` | 一致性计算平面：Coherent NoC、Home Agent、Directory Controller/Array、Snoop Filter、Probe Engine、Transaction Tracker、瞬态状态机（MESI 类，TileLink-C / CHI 类接口） |
| `data/` | 高带宽数据平面：分层 Crossbar + 2D Mesh Router（Input Port / VC Buffer / Route Compute / VC & Switch Allocator / Crossbar / Credit Manager）、QoS（TDMA + WRR/DRR + Aging）、512 bit 主干 |
| `realtime/` | 确定性实时平面：独立 128 bit RT NoC @ 500 MHz，TDMA 时隙预留，WCET 可分析 |
| `adapters/` | 协议适配：AXI4/AXI5、AXI4-Stream、AXI4-Lite、APB、TileLink ↔ Flit Packetizer/Depacketizer |

约定：第一代确定性 XY 路由 + Credit-Based 流控；VC 按协议依赖图划分；Router 目标 2～4 cycle；Header Parity/ECC。一致性协议先用 Murphi/TLA+ 抽象建模再写 RTL。
