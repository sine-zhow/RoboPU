# hardware — RTL 源码（Chisel）

**工具链**：WSL Ubuntu-26.04 侧 mill（优先）/ sbt（SDKMAN，需交互式 shell 或显式 source）+ JDK 25。
构建产物（elaborated Verilog 等）输出到仓库根 `build/`，不入本目录。

## 子目录

| 目录 | 内容 |
|---|---|
| `cores/xcore/` | 超高性能核（X1+ 演进探索）：RV64GCV 8 宽乱序，双 256-bit RVV，规格见 [`docs/specs/xcore.md`](../docs/specs/xcore.md) |
| `lib/` | 共享 Chisel 基础库：fifo/arbiter/ecc/cdc/crc/bus（Async FIFO、SECDED、CRC-32 并行网络等），见 [`lib/README.md`](lib/README.md) |
| `cores/pcore/` | 高性能核：RV64GCV 乱序，RVV 256-bit |
| `cores/ecore/` | 高能效核：RV64GCV 顺序，RVV 128-bit |
| `cores/rtcore/` | 实时核：RV64IMAFDC 顺序 + TCM 接口 |
| `cores/safety/` | 安全核：RV32IMAC 双核锁步 |
| `npu/` | AI 加速器（Tensor/Vector/Scalar + 本地 SRAM） |
| `noc/` | 三平面 NoC（RoboLink）：coherent/（Directory 一致性）、data/（512 bit Mesh）、realtime/（TDMA）、adapters/，规格见 [`docs/specs/comm-storage.md`](../docs/specs/comm-storage.md) |
| `memory/` | 存储系统（RoboMem + RoboDMA）：cache/、llc/、sram/、dram/（LPDDR5X-8533 集成）、iommu/、dma/ |
| `peripherals/` | RoboTime + RoboNet：time/（GTU/PTP）、network/（Ethernet/TSN/EtherCAT/CAN FD）、storage/（OSPI/PCIe Bridge）、serial/、mailbox/、control/（PWM/QEI） |
| `media/` | csi/（MIPI CSI-2 协议层）、isp/、video/、image/（2D 引擎） |
| `soc/` | 顶层集成、参数化配置、产品裁剪（Lite / X1 / Pro / X1+ 探索） |

## 约定

- 每个子目录是独立可综合单元；模块间只通过 `lib/` 定义的标准接口连接。
- Chisel 单元测试随模块放置（`<module>/src/test/`）；跨模块验证放 `verification/`。
- 产品裁剪只改 `soc/` 的配置参数，不改模块源码。
- 构建定义（build.mill / build.sbt）待首个模块落地时引入，避免空骨架绑定构建工具版本。
