# 当前状态（STATUS）

> 更新日期：2026-12-16 ｜ 当前阶段：**M0 架构与规格冻结（进行中）**
> 维护协议见 `README.md`；本文件就地覆盖更新，历史见 `log/`。

## 里程碑进度

- 主线：M0 进行中（总体方案与 X-Core 规格已成文；分模块规格未开始），M1～M6 未开始。
- 支线：R1～R4 未开始。

## 模块状态

| 模块 | 状态 | 备注 |
|---|---|---|
| 总体设计方案（根 README.md） | 完成 | 18 章 + 附录 A，提交 c3c12cb / 493b68d |
| docs/specs/xcore.md + ADR-0001 | 完成 | X-Core 规格为设计目标，待 R2 DSE 验证 |
| docs/specs/ 其余模块规格 | 未开始 | M0 剩余工作 |
| hardware/（全部子目录） | 骨架 | 仅目录与 README，无 RTL |
| verification/（含 benches/xcore） | 骨架 | difftest/riscv-tests/formal 待建 |
| software/ | 骨架 | 交叉编译器未装，编译类工作阻塞 |
| models/ | 骨架 | Wolfram/uv 可用；CUDA 待装 |
| scripts/、third_party/ | 骨架 | 按需填充 |
| progress/ 进展记录体系 | 完成 | 协议 + ROADMAP + STATUS + 首篇日志；README/AGENTS.md 已挂接（本次 docs(progress) 提交） |

## 阻塞项

| 阻塞 | 影响 | 解除条件 |
|---|---|---|
| RISC-V 交叉编译器未安装 | M1 difftest、M2 软件测试 | 用户批准安装（AGENTS.md 待安装清单） |
| CUDA Toolkit 未安装 | models/cuda 实验 | 用户批准安装 |

## 下一步（按优先级）

1. M0：编写 `docs/specs/` 分模块规格（建议顺序：ecore → rtcore → noc/总线选型 ADR → pcore → npu → memory）。
2. M1 准备：`hardware/lib/` 接口草案 + mill 构建定义（不依赖交叉编译器的部分可先行）。
3. R1：用 Wolfram/uv 复核 X-Core 峰值算力与功耗预算数字。

## 最近提交

| 提交 | 内容 |
|---|---|
| 493b68d | X-Core 规格 + ADR-0001 + README 附录 A + xcore 目录骨架 |
| c3c12cb | 项目初始化：设计方案 README + 全仓库骨架 + .gitignore |
