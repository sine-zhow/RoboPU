# memory — 存储系统（RoboMem + RoboDMA）

规格见 [`docs/specs/comm-storage.md`](../../docs/specs/comm-storage.md) §5～9、22～24，决策见 [ADR-0002](../../docs/adr/0002-comm-storage-architecture.md)。

| 子目录 | 内容 |
|---|---|
| `cache/` | CPU L1/L2 Cache Controller、MSHR、Writeback Buffer、Tree-PLRU、预取接口 |
| `llc/` | 系统级 L3：16 MiB（可扩 32 MiB）、8～16 Bank、16 Way、SRRIP/DRRIP、Way Partition、MSHR 配额、XOR Hash 地址映射、SECDED |
| `sram/` | 片上 SRAM Controller（Bank 仲裁 + ECC）、RT TCM / Safety SRAM 接口 |
| `dram/` | LPDDR5X-8533 128 bit 控制器**集成与适配**（Controller + PHY 第一代采购硅验证 IP）：DFI/AXI 桥、QoS-Aware FR-FCFS 调度研究模型、地址交织配置、刷新/低功耗管理适配 |
| `iommu/` | RISC-V IOMMU：设备上下文、IOTLB、多并发 Page Walker、权限检查、失效同步 |
| `dma/` | General DMA（8～16 ch）/ Tensor DMA（NPU 4～8 ch）/ Realtime DMA（8 ch）：2D/3D/Stride、Scatter-Gather、64 B 描述符、CRC、硬件时间戳 |

约定：硬实时数据驻留 TCM/实时 SRAM；NPU 大模型顺序流量走 DMA + 本地 SRAM，不默认经过 CPU Cache；非一致性 DMA 必须配套 Cache 清理/失效软件约定。
