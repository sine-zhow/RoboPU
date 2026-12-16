# 2026-12-16 项目初始化与 X-Core 设计规划

## 目标

建立项目仓库与开发环境档案；将 RoboRV-X1 设计方案与 X-Core（X1+ 演进探索）
规格整合入库（对应 M0 的总体方案部分）。

## 改动

- 本机环境核查（WSL Chisel/mill/sbt、Verilator 5.032、QEMU、uv、Wolfram Engine 15、
  RTX 5070 Ti），写入本地 `AGENTS.md`（gitignored，不入库）；确认 RISC-V 交叉
  编译器与 CUDA Toolkit 未安装，列入待安装清单。
- `.gitignore`：忽略 AGENTS.md、构建产物（build/、tmp/、out/、obj_dir/ 等）。
- 提交 **c3c12cb**：润色后的 18 章设计方案 README + 全仓库目录骨架
  （hardware/verification/software/models/docs/scripts/third_party）+ 各目录 README。
- 提交 **493b68d**：`docs/specs/xcore.md`（21 章 X-Core 微架构规格）、
  `docs/adr/0001-xcore-x1plus.md`（VLEN 方案 A、25W 下 1X+3P+4E、RMU 预留、
  无 SMT、不声称硬实时）、README 附录 A、`hardware/cores/xcore/` 七子目录骨架、
  `verification/benches/xcore/`。

## 验证证据

- 两次提交均推送成功（c3c12cb、c3c12cb..493b68d main -> main）。
- `git check-ignore AGENTS.md` 确认隐私文件被忽略，未入库。
- 文档链接相对路径逐一核对；pi-lens 仅表格风格类 advisory，无阻塞项。
- 无 RTL/测试运行（本阶段纯文档与骨架）。

## 偏差与决策

- X-Core 不改动基线 X1（14 核）规格，以「X1+ 演进探索」独立成篇，所有数值标注
  为设计目标——避免未验证数字污染基线。
- 开放决策按推荐项落定并记入 ADR-0001（详见该文件）。

## 下一步

见 `STATUS.md`：M0 分模块规格 → M1 基础设施；R1 数值复核可并行。
