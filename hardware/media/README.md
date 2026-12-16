# media — 图像与视频通路

规格见 [`docs/specs/comm-storage.md`](../../docs/specs/comm-storage.md) §19（CSI-2 带宽与 RAW 格式策略），基线 ISP/视频规格见根 README §9。

| 子目录 | 内容 |
|---|---|
| `csi/` | MIPI CSI-2 协议层：Lane Merge/Alignment、Packet Parser（Header ECC/Payload CRC）、Virtual Channel Demux、RAW10/12/14 解包、Line Buffer、多传感器同步触发（D-PHY/C-PHY 采购） |
| `isp/` | ISP 流水线（多路，基线规格见根 README） |
| `video/` | 视频编解码引擎集成 |
| `image/` | 2D 图像引擎（缩放/裁剪/格式转换，配合 2D DMA） |

约定：CSI→ISP 保持紧凑 RAW 格式（RAW10 展开 16 bit 容器带宽 +60%），在需要的计算单元附近再转换；避免展开数据反复写 DRAM（8 路 1080P60 全链路可达 10～30 GB/s）。
