# 2026-12-16 建立 progress/ 开发进展记录体系（同日第 2 篇）

## 目标

按用户要求建立开发进展记录文件夹，使 Agent 能依据开发计划与进展自主维护
（不属于 ROADMAP 里程碑，属项目基础设施）。

## 改动

- 新增 `progress/README.md`：维护协议（文件分工、工作循环、日志模板、
  诚实性红线、状态词汇）。
- 新增 `progress/ROADMAP.md`：主线 M0～M6（规格冻结 → 基础设施 → 最小系统 →
  实时域 → P-Core/向量 → NPU/媒体 → 全芯片集成）+ 研究支线 R1～R4（X-Core
  数值建模/DSE/benchmark/规格收敛）+ 横切关注点与变更记录表。
- 新增 `progress/STATUS.md`：当前快照（M0 进行中、各模块骨架状态、
  交叉编译器/CUDA 两项阻塞、下一步优先级）。
- 新增 `progress/log/2026-12-16-project-init.md`：补记初始化与 X-Core 两次
  提交（c3c12cb、493b68d）作为首篇日志。
- 根 `README.md`：仓库结构树加入 progress/ 块；约定新增第 6 条「进展留痕」。
- 本地 `AGENTS.md`（gitignored）：新增第 5 节「开发进展记录（必须自主维护）」，
  保证后续会话开工即读、收工即更新。
- 提交：`docs(progress): 建立 progress/ 开发进展记录体系`（哈希见 git log，
  推送状态下次日志补记）。

## 验证证据

- 4 个新文件写入成功；README 两处插入与 AGENTS.md 一节插入的 diff 已核对。
- 本会话即按新协议执行：收工前刷新 STATUS（新增 progress/ 行）并追加本篇日志。
- pi-lens 仅 MD060 表格风格 advisory，无阻塞项。

## 偏差与决策

- 日志命名沿用协议：同日多会话加序号，本篇为 `-2`。
- ROADMAP 里程碑判据全部要求可复查证据，与协议「完成必须有证据」红线一致；
  工具链未安装项显式标阻塞，不静默跳过。

## 下一步

见 `STATUS.md`：M0 分模块规格（ecore 优先）→ M1 基础设施；R1 数值复核可并行。