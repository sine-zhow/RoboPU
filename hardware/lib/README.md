# lib — 共享 Chisel 基础库

全芯片复用的基础 IP，规格见 [`docs/specs/comm-storage.md`](../../docs/specs/comm-storage.md) §21～23。模块学习顺序的第一批（FIFO/Arbiter/CRC）从这里起步。

| 子目录 | 内容 |
|---|---|
| `fifo/` | 同步 FIFO、**Async FIFO**（Gray Code 指针 + 多级同步器 + 复位协调）、Async Width Converter |
| `arbiter/` | Fixed Priority / Round Robin / WRR / DRR / Oldest First / EDF / TDMA 仲裁器族 |
| `ecc/` | Parity、Hamming、**SECDED**（64+8 / 128+9）、Syndrome 解码、Scrubbing 控制 |
| `cdc/` | 多级同步器、Toggle/Pulse Handshake、Req/Ack、Reset Synchronizer、跨域时间戳 Snapshot |
| `crc/` | CRC-32（0x04C11DB7）串行 LFSR 与 **64 bit 并行 XOR 网络**（GF(2) 矩阵展开生成）、CRC-16/8 可配置 |
| `bus/` | AXI4/AXI5、AXI4-Stream、AXI4-Lite、APB、TileLink 标准接口定义与公共组件 |

约定：基础库模块必须带单元测试与形式化属性（FIFO 不溢出/不读空、Arbiter 无饥饿、Credit 计数守恒、ECC 单纠双检）；CDC 模块附偏斜约束说明，供后端 CDC 检查。
