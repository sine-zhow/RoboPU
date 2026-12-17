# 2026-12-18 E-Core Stage0 单周期 RV64I 核跑通（第 5 篇）

## 本次完成

- **参考源码克隆**：5 个开源 RISC-V 核（sodor、cva6、boom、rocket-chip、XiangShan）以 shallow+partial+sparse clone 到 `reference/`（已 gitignore，不提交）；三个 Explore 代理研究设计思想，采纳 Sodor 的 cpath/dpath 分离用于 E-Core。
- **mill 构建链打通**：`build.mill`（mill 1.1.10）+ Chisel 7.17.0 + chisel-plugin（依赖安装已获用户批准）；`hardware/soc/Elaborate.scala` 生成 `build/ECore.sv`。
- **E-Core Stage0 RTL**：`hardware/cores/ecore/ECore.scala`，单周期 RV64I 子集，Sodor cpath/dpath 分离，commit-trace 差分接口（pc/instr/rd/wen/wdata + halted）。
- **Verilator 冒烟测试**：`verification/verilator/ecore/`（tb_ecore.cpp + run.sh）+ 手工汇编 `smoke_rv64i.hex/.trace`，不依赖尚未安装的交叉编译器。
- **ADR-0003**：Stage0 设计决策 + 两处调试缺陷记录。

## 验证证据（红→绿）

- 红：不驱动 commit 的 stub → `FAIL: halted=0 matched=0/11`，exit 1（预期失败）。
- 绿：`mill hardware.runMain hardware.Elaborate build` SUCCESS；`run.sh smoke_rv64i.hex .trace` → **PASS (11 commits)**，覆盖 addi/add/slli/lui/sw/lw/ld/beq(taken)/jal/ebreak。

## 关键决策与缺陷修复

- **RV64 LUI 符号扩展**：原夹具 `lui x5,0x80100` 期望 `0x80100000` 与 RV64 规范冲突（应符号扩展）。改夹具数据区基址为 bit31=0 的 `0x10000000`，保持核语义正确（才能过 riscv-tests），不迁就错误夹具。
- **缺陷1**：tb `load_hex` 行缓冲 64B 过短，长 CJK 注释被 fgets 截断、续段误当数据行污染 `imem[0]` → 改 `char line[512]`。
- **缺陷2**：B 型指令 `inst[11:7]` 是立即数非 rd，commit 误报 rd=8 → `commit.rd := Mux(rfWenEff, rdAddr, 0.U)`（wdata 同理）。

## 提交

- `f3a3518` feat(ecore): Stage0 单周期 RV64I 核 + Verilator 冒烟测试通过（11 文件）。
- 本篇日志与 STATUS 更新随后续 docs(progress) 提交入库。

## 阻塞与下一步

- **阻塞**：rv64ui 全量回归（todo#23）需 RISC-V 交叉编译器，仍未安装（AGENTS.md 待安装清单，需用户批准）。
- 下一步：M/A/C 扩展（todo#24）；ecore 规格成文；流水线化；toolchain 解除后跑 riscv-tests 回归 + QEMU 差分。

## 备注（需用户知悉）

- **遗留临时文件 `build.mill.tmp`**：本会话早期误创建的构建定义副本（内容同 build.sc 指引），未纳入提交。按破坏性操作红线未擅自删除，待用户批准后清理。
- pi-lens 对 tb_ecore.cpp 的 clang 阻断项为误报（独立分析缺 Verilator 生成头 `VECore.h` 的 include 路径），实际 verilator 编译通过，未改动 testbench。