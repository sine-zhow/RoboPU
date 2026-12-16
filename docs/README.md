# docs — 设计文档

- `adr/`：架构决策记录（Architecture Decision Records）。重要取舍（如"不采用 SMT""双 NoC 隔离"）在此留痕，格式：背景 → 决策 → 理由 → 后果。
- `specs/`：分模块详细规格（ISA 配置、NoC 协议、NPU 微架构、GTU 寄存器定义等），与 `hardware/` 子目录一一对应。
- `references/`：外部参考资料笔记（RISC-V 规范、RVA23、TSN 标准等），只放笔记与链接，不放大体积原文。

顶层架构方案见仓库根 `README.md`。
