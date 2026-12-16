# 2026-12-16 通信与存储系统架构入库（第 3 篇）

## 本次完成

- 将用户提供的 RoboRV-X1+ 通信/存储/互联/数据搬运设计长文整理为 `docs/specs/comm-storage.md`（30 章完整规格）。
- 新增 `docs/adr/0002-comm-storage-architecture.md`：D1～D11 关键决策，含自研 16 项 / 采购 13 项边界与四阶段研发路线。
- 根 `README.md` 追加附录 B（三平面 NoC、一致性、8533 带宽对比、DMA/IOMMU、TSN/GTU、ECC/CDC、五大自主 IP），目录与结构树挂接。
- `hardware/` 五域细化：noc/{coherent,data,realtime,adapters}、memory/{cache,llc,sram,dram,iommu,dma}、peripherals/{time,network,storage,serial,mailbox,control}、media/{isp,video,image,csi}、lib/{fifo,arbiter,ecc,cdc,crc,bus}，各域 README 含子目录职责表与规格链接。
- `progress/ROADMAP.md`：M0 范围纳入本规格；变更记录更新。

## 关键决策与数字

- **内存升级 LPDDR5X-8533**：X1+ 高负载流量模型合计约 67 GB/s；6400（102.4 GB/s 理论）按 70% 效率仅 71.68 GB/s，利用率 93.47% 无裕量；8533（136.53 GB/s）按 70% 效率 95.57 GB/s，利用率约 70.1%。基线 X1 可降速使用，8533 为设计目标（ADR-0002 D5）。
- **三平面 NoC**：一致性计算平面（Directory MESI 类，TileLink-C/CHI 类接口）+ 高带宽数据平面（512 bit @ 1.0～1.5 GHz，XY 路由 + Credit 流控 + VC）+ 确定性实时平面（128 bit @ 500 MHz，TDMA 时隙预留）。
- **LLC**：16 MiB（可扩 32 MiB）、8～16 Bank、16 Way、SRRIP/DRRIP、Way Partition + MSHR 配额防 NPU 流污染。
- **五大自主 IP**：RoboLink（NoC）、RoboMem（存储）、RoboDMA（搬运）、RoboTime（GTU 250 MHz 统一时基 + PTP）、RoboNet（TSN/EtherCAT 辅助）。
- **采购边界**：LPDDR PHY/Controller、PCIe 4.0、10GbE PCS/SerDes、MIPI D/C-PHY、USB 3.2、CAN FD 控制器等第一代采购硅验证 IP。

## 提交

- `76da1f6` docs: 通信与存储系统架构规格（36 文件，+2025 行）。
- 本篇日志与 STATUS 更新随后续 docs(progress) 提交入库。

## 下一步

1. M0 剩余规格：ecore → rtcore → pcore → npu。
2. M1 准备：hardware/lib/ 接口草案 + mill 构建定义（不依赖交叉编译器部分可先行）。
3. R1：Wolfram/uv 复核 67 GB/s 流量模型与 8533 结论、X-Core 算力/功耗数字。

## 备注

- 同一设计文档在会话中被重复投递多次，仅入库一次，未重复改写。
- markdownlint MD060（表格竖线空格风格）为 advisory，与仓库既有表格风格一致，未处理。
