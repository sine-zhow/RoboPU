# ADR-0003：E-Core Stage0 —— 单周期 RV64I 最小可验证核

- 状态：已接受（Stage0 已实现并通过冒烟测试）
- 日期：2026-12-18
- 关联：`hardware/cores/ecore/ECore.scala`、`verification/verilator/ecore/`、`docs/specs/`（ecore 规格待成文）

## 背景

RoboRV-X1 的 E-Core 目标为 RV64IMAC 能效核。直接实现完整 ISA + 流水线风险高、难定位错误。
需要一个**最小、可独立验证**的起点，先建立「RTL → 仿真 → 差分对比」的闭环，再逐步扩展 ISA 与微架构。
参考 UC Berkeley Sodor（riscv-boom/sodor）的教学核组织方式。

## 决策

1. **Stage0 = 单周期 RV64I 子集**。每周期取指→译码→执行→访存→写回一次完成；不含 M/A/C、不含流水线。
   后续 Stage1 加 M（乘除）、Stage2 加 A（原子）、Stage3 加 C（压缩）与流水线化。
2. **采用 Sodor 的 cpath/dpath 分离**：`ECoreControl` 为纯组合译码（指令→控制信号），
   `ECoreDatapath` 持有 PC/寄存器堆等时序状态并做计算/访存/写回；两者经 `CtlToDatIo`/`DatToCtlIo` Bundle 交互。
   好处：译码可独立推理、便于后续把控制信号打拍插入流水线。
3. **异步读存储器模型**（imem/dmem 组合读）用于 Stage0，简化时序；
   接入 SoC 时演进为同步读 + TileLink/AXI（见 comm-storage 约定，如需偏离另立 ADR）。
4. **commit-trace 差分接口**：每提交一条指令输出 `{pc, instr, rd, wen, wdata}` + `halted`。
   这是后续与 QEMU/Spike 做差分测试的锚点；非写回指令的 `rd/wdata` 归零以匹配期望迹。
5. **LUI 按 RV64 规范符号扩展**（`lui x5,0x10000` → `0x0000000010000000`）。
   夹具数据区基址选 bit31=0 的 `0x10000000`，避免与符号扩展冲突；不为迁就错误夹具而改核语义。
6. **验证用手工汇编 hex + 期望迹**（`smoke_rv64i.hex/.trace`），不依赖尚未安装的交叉编译器；
   Verilator 5.032 编译运行，testbench 逐条比对 commit。

## 后果

- 正面：最小闭环跑通，错误可精确定位到单条指令；为 riscv-tests 回归与 QEMU 差分打好接口基础。
- 代价：单周期不代表目标频率/性能；异步存储模型不可直接综合进 SoC；RV64I 覆盖仍有限（见验证证据）。
- 待办：M/A/C 扩展、rv64ui 全量回归（需交叉编译器，当前阻塞）、流水线化、ecore 规格成文。

## 验证证据（2026-12-18 实测）

- `mill hardware.runMain hardware.Elaborate build` → SUCCESS（生成 `build/ECore.sv`）。
- `bash verification/verilator/ecore/run.sh verification/tests/ecore/smoke_rv64i.hex ...trace`
  → **PASS (11 commits)**，覆盖 addi/add/slli/lui/sw/lw/ld/beq(taken)/jal/ebreak。
- 红→绿：先以不驱动 commit 的 stub 确认 FAIL，再实现至 PASS。

## 调试中修复的两个缺陷（记录以防回归）

1. testbench `load_hex` 行缓冲过短（64B），长 CJK 注释被 `fgets` 截断、续段被误当数据行，
   污染 `imem[0]`。已改 `char line[512]` 并加注释。
2. B 型指令 `inst[11:7]` 是立即数而非 rd，commit 误报 rd。已改
   `commit.rd := Mux(rfWenEff, rdAddr, 0.U)`（wdata 同理）。

## 备注

- pi-lens 对 `tb_ecore.cpp` 报的 clang 阻断项（`VECore.h` 找不到等）为**误报**：
  独立 clang 分析缺少 Verilator 生成头文件的 include 路径；实际 `verilator --exe --build` 编译通过。
  不应为消除该误报而改动 testbench。

## 增补（2026-12-18 第 6 篇）：ISS 差分基准 + W 扩展缺陷修复

- 新增 Python RV64I 参考模型 `verification/difftest/rv64i_iss.py`（先对 smoke 金迹验证逐条一致）+ 全指令 directed test 生成器 `gen_rv64i_test.py`。
- `rv64i_full`（102 指令 / 94 commits）差分 **PASS**，覆盖 RV64I 全指令（含 W 变体、全宽度访存符号/零扩展、6 分支 taken/not-taken、jal/jalr/auipc）。
- **缺陷3（差分捕获）**：`sext32(x)` 原为 `Cat(Fill(32,x(31)), x)`，W 运算中间结果宽于 32 位（如 `op1(31,0)<<shamtW` 达 63 位）时符号扩展错位——`sllw 1<<31` 得 `0x8000000080000000`。改为 `Cat(Fill(32,x(31)), x(31,0))` 先取低 32 位，一处修复覆盖全部 W 运算。