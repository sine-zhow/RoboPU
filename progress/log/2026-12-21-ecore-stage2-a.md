# 2026-12-21 E-Core Stage2：A 扩展（RV64A 原子操作）+ rv64ua 19/19（第 10 篇）

## 本次完成

- **Stage2 A 扩展**（`hardware/cores/ecore/ECore.scala`）：
  - opcode 0x2F 译码：LR.W/D、SC.W/D，以及 AMOSWAP/AMOADD/AMOXOR/AMOAND/AMOOR/AMOMIN/AMOMAX/AMOMINU/AMOMAXU 的 .W/.D 变体（共 22 条指令）。
  - `CtlToDatIo` 新增 `amoKind`（0=无 1=AMO 2=LR 3=SC）、`amoFun`（funct5）；新增 `IMM_ZERO`（地址=rs1 无偏移）；`wbSel=3` 输出 SC 结果（成功 0 / 失败 1）。
  - 单周期完成读改写：异步读旧值 → 组合算新值 → 同周期 dmem.wen/wdata 在上升沿写回；rd=旧值（.W 符号扩展）。AMO .W 运算按 32 位（符号/零扩展视图）计算，写内存低 32 位。
  - 预约模型（单核）：LR 建立预约（8 字节对齐粒）并写 rd=旧值；SC 需预约有效且地址命中，成功才写内存并 rd=0，失败不写并 rd=1；任何 SC 或写操作清除预约。aq/rl 位忽略（单周期顺序执行）；非法 funct5 或 funct3≠2/3 停机。
- **回归脚本**（`verification/verilator/ecore/run_rvtests.sh`）：SUITE 增加 `rv64ua` → `-march=rv64ima`。
- **文档**：ADR-0003 增补「Stage2 A 扩展」；`verification/README.md` 增补 rv64ua 用法。

## 验证证据（红→绿）

- 先红：修改前 `SUITE=rv64ua ... run_rvtests.sh amoadd_w lrsc` → `FAIL: ebreak/halted without tohost`（opcode 0x2F 非法停机）。
- 编译期小修：MuxLookup 的 ^/&/| 表达式被 Scala 优先级解析为元组运算，已加括号修复。
- 后绿：`SUITE=rv64ua ... run_rvtests.sh` → **rv64ua 19/19 PASS**（含 lrsc 6244 commits）。
- 无退化：rv64ui 55/55 PASS；rv64um 13/13 PASS；smoke 11 commits PASS；directed `rv64i_full` 94 commits PASS。
- mill elaborate SUCCESS + Verilator 构建通过。

## 关键决策

- AMO 单周期读改写实现，依赖测试台异步读 + 上升沿写模型；流水化/真实 SRAM 时序下需拆分为多周期（load→modify→store）或独占通路。
- 预约粒采用 8 字节对齐（满足 riscv-tests lrsc 语义；被禁用的跨地址测试不要求 <1KiB 粒）。
- 多核一致性监听/失效不在本阶段范围（后续 SoC 集成）。

## 提交

- 代码 + 回归脚本 + ADR-0003 增补 + verification/README + 本篇日志 + STATUS/ROADMAP 同批入库，哈希见 STATUS。

## 阻塞与下一步

- Stage3 C 扩展（rv64uc）未做；QEMU commit 迹差分框架仍未建；ecore 分模块规格（docs/specs/ecore.md）仍待成文。
- pi-lens 对 `obj_dir_rv/VECore*.h/.cpp` 的 blocker 为 Verilator 生成产物误报（ADR-0003 已声明），不改生成文件。
