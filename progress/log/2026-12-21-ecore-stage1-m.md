# 2026-12-21 E-Core Stage1：M 扩展（RV64M 乘除）+ rv64um 13/13（第 9 篇）

## 本次完成

- **Stage1 M 扩展**（`hardware/cores/ecore/ECore.scala`）：
  - OP（funct7=0x01）：`mul/mulh/mulhsu/mulhu/div/divu/rem/remu`；OP-32：`mulw/divw/divuw/remw/remuw`；OP-32 funct3=1/2/3（MULH*）按无定义非法指令停机。
  - ALU 功能码 4 bit → 5 bit，新增 ALU_MUL～ALU_REMUW（15～27）。
  - 语义按 RISC-V 规范：有符号除零商=-1、余数=被除数；无符号除零商=全 1；`INT_MIN / -1` 商=`INT_MIN`、余数=0；W 变体低 32 位运算后 `sext32`；乘高位用全积切片（mulhsu = 64-bit 有符号 × 65-bit 非负）。
  - 除零/溢出在送除法器前用 Mux 消毒（避免 Verilator C++ 除法 UB）；组合除法器仅服务功能验证，不作为频率/面积目标（流水化时改迭代式/多周期）。
- **回归脚本泛化**（`verification/verilator/ecore/run_rvtests.sh`）：`SUITE` 环境变量选择套件（默认 rv64ui，可选 rv64um，rv64um 用 `-march=rv64im`），输出目录按套件分 `build/rvtests/$SUITE`。
- **文档**：ADR-0003 增补「Stage1 M 扩展」；`verification/README.md` 增补 rv64um 用法。

## 验证证据（红→绿）

- 先红：修改前 `SUITE=rv64um ... run_rvtests.sh mul div` → `FAIL: ebreak/halted without tohost`（funct7=0x01 原按未实现停机）。
- 后绿：`SUITE=rv64um ... run_rvtests.sh` → **rv64um 13/13 PASS**（div/divu/divuw/divw/mul/mulh/mulhsu/mulhu/mulw/rem/remu/remuw/remw）。
- 无退化：rv64ui **55/55 PASS**；smoke 11 commits PASS；directed `rv64i_full` 94 commits PASS。
- mill elaborate SUCCESS（build/ECore.sv 重新生成）；Verilator 构建通过。

## 关键决策

- M 扩展直接加入单周期 ALU 组合实现，保持 Stage1 功能验证优先；乘除时序/面积留待流水化 Stage 重新设计。
- 除零/溢出语义显式 Mux 消毒，而非依赖 Verilog `/` 未定义行为。

## 提交

- 代码 + 回归脚本 + ADR-0003 增补 + verification/README + 本篇日志 + STATUS/ROADMAP 同批入库，哈希见 STATUS。

## 阻塞与下一步

- Stage2 A 扩展（rv64ua）与 Stage3 C 扩展（rv64uc）未做；QEMU commit 迹差分框架仍未建。
- ecore 分模块规格（docs/specs/ecore.md）仍待成文；M0 剩余 ecore/rtcore/pcore/npu。
- pi-lens 对 `obj_dir_rv/VECore*.h/.cpp` 的 blocker 为 Verilator 生成产物误报（ADR-0003 已声明），不改生成文件。
