# 2026-12-18 RV64I 全指令 ISS 差分覆盖 + W 扩展缺陷修复（第 6 篇）

## 本次完成

- **Python RV64I 参考模型（ISS）**：`verification/difftest/rv64i_iss.py`，语义严格对齐 ECore.scala + tb_ecore.cpp（imem/dmem 模型、commit rd/wen/wdata 规则、load 符号/零扩展、停机）。先对 smoke 验证：**与金迹逐条一致（11 commits）**，确立可信基准。
- **全指令 directed test 生成器**：`verification/difftest/gen_rv64i_test.py`，用编码 helper 直接产指令字（免手工编码错误），覆盖 RV64I 全部指令：R 型 10 op、I 型 ALU（含 imm 边界 ±2048、移位 0/31/32/63）、W 变体（addw/subw/sllw/srlw/sraw/addiw/slliw/srliw/sraiw）、store/load 全 7 宽度（符号/零扩展）、auipc/jal/jalr、6 种分支 taken+not-taken、fence、ebreak。分支/jal 用"跳过 trap 哨兵"结构捕获误判。
- **差分跑通**：`rv64i_full.hex/.trace`（102 指令，94 commits）→ Verilator **PASS (94 commits)**；smoke 回归 **PASS (11 commits)** 无退化。

## 捕获并修复的真实缺陷（红→绿）

- **现象**：首跑 full 在 commit #48 FAIL：`sllw x20,x8,x12`（1<<31）RTL 得 `0x8000000080000000`，ISS 期望 `0xffffffff80000000`。
- **根因**：`ECore.scala` 的 `sext32(x) = Cat(Fill(32,x(31)), x)` 未把入参截到 32 位。W 运算中间结果宽于 32（如 `op1(31,0)<<shamtW` 达 63 位、加法 33 位），Cat 后超 64 位被截断，符号扩展错位。
- **修复**：`sext32(x) = Cat(Fill(32, x(31)), x(31,0))`——先取低 32 位再符号扩展，一处修复覆盖全部 W 运算。重 elaborate + 差分 → PASS。
- 这是 ISS 差分基准的价值实证：手工 smoke 未覆盖 W 变体，ISS 全指令差分立刻暴露。

## 验证证据

- ISS vs smoke 金迹：IDENTICAL (11 commits)。
- full 首跑：FAIL at commit #48（sllw，wdata 不符）——预期红。
- 修复后：`PASS (94 commits)`；smoke `PASS (11 commits)`。

## 提交

- 代码提交 `19a1019`（ECore.scala 修复 + ISS + 生成器 + full 测试 + ADR-0003 增补）；本篇记录随后续 docs(progress) 提交入库。

## 阻塞与下一步

- **工具链仍阻塞**：`sudo -n apt-get install gcc-riscv64-unknown-elf` 需密码（"interactive authentication is required"），未装成。需用户在 WSL 手动执行 sudo，或批准免 root 的 xpack 预编译。装好后跑 riscv-tests rv64ui 权威回归 + QEMU 差分。
- 下一步：M/A/C 扩展（todo#24）；ecore 规格成文；流水线化。
- 遗留 `build.mill.tmp` 待批准删除。