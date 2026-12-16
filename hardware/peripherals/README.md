# peripherals — 外设与实时通信（RoboTime + RoboNet）

规格见 [`docs/specs/comm-storage.md`](../../docs/specs/comm-storage.md) §14～21，决策见 [ADR-0002](../../docs/adr/0002-comm-storage-architecture.md)。

| 子目录 | 内容 |
|---|---|
| `time/` | **GTU**（250 MHz、64 bit ns + 32 bit 小数、Frequency/Phase Adjustment）、16～32 Capture/Compare 通道、时间戳 FIFO、硬件触发分发、PTP 硬件时间戳单元 |
| `network/` | Ethernet MAC（多队列 DMA、CRC-32 64 bit 并行、RSS/Checksum Offload）、**TSN**（Qbv Gate/GCL 双缓冲、Qav CBS、Qbu 抢占、Qci）、PTP 捕获、EtherCAT 主站硬件辅助（周期 DMA + 帧时间戳）、CAN FD 控制器集成（IP 采购优先） |
| `storage/` | OSPI NOR Controller（自研，XIP + 读缓存 + SFDP）、PCIe 4.0 AXI/NoC Bridge（Controller + PHY 采购）、UFS Host 集成（可选） |
| `serial/` | SPI（**定时触发 + 自动 DMA + 硬件时间戳**）、I²C、I3C（DAA/IBI）、UART |
| `mailbox/` | 核间 Mailbox + Ring Buffer + Shared SRAM 接口 |
| `control/` | PWM、QEI、GPIO、Timer 等电机控制外设 |

约定：所有采样/发送时间戳在硬件捕获点打戳（GTU 统一时基）；EtherCAT DC 与 GTU 关联；10GbE PCS/SerDes、MIPI PHY、USB 3.2 采购，不在本目录自研。
