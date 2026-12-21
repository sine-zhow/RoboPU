# 2026-12-21 E-Core Stage3：C 扩展（RV64C 压缩指令）+ rv64uc 1/1（第 11 篇）

## 本次完成

- **Stage3 C 扩展**（`hardware/cores/ecore/ECore.scala`）：
  - 新增纯组合 `RvcDecompress` 对象：RV64C 16 位压缩指令全表展开为等价 32 位指令（C.ADDI4SPN/ADDI/LI/ADDIW/ADDI16SP/LUI/SRLI/SRAI/ANDI/SUB/XOR/OR/AND/SUBW/ADDW/SLLI/J/JR/JALR/BEQZ/BNEZ/MV/ADD/EBREAK 与 C.LW/LD/SW/SD/LWSP/LDSP/SWSP/SDSP）；无 F/D：C.FLD/FSD/FLDSP/FSDSP 及保留编码映射为非法 opcode 0x1F → halt；RV64 下 C.JAL 槽位解为 C.ADDIW。
  - 数据通路取指判别 `isRvc = rawInst(1,0) =/= 3`，压缩码展开后送控制译码；顺序 PC 与 JAL/JALR 链接值改为 `pc + Mux(isRvc, 2, 4)`；`commit.instr` 对压缩指令上报零扩展 16 位原始码。
  - 译码表参照 `reference/rocket-chip` 的 `RVC.scala`（仅参考，不引入依赖）。
- **testbench**（`verification/verilator/ecore/tb_ecore_rvtests.cpp`）：`imem_read` 由 4 字节对齐读取改为字节粒度 4 字节读取，支持 2 字节对齐 PC 与跨 64 位字边界取指（rv64uc test 2 要求跨页取 4 字节指令）。
- **回归脚本**（`verification/verilator/ecore/run_rvtests.sh`）：SUITE 增加 `rv64uc` → `-march=rv64imac`。
- **文档**：ADR-0003 增补「Stage3 C 扩展」；`verification/README.md` 增补 rv64uc 用法与取指粒度说明。

## 验证证据（红→绿）

- 先红：修改前 `SUITE=rv64uc ... run_rvtests.sh` → `rv64uc-p-rvc FAIL: ebreak/halted without tohost (commits=1 cyc=0)`（首条压缩指令无法译码）。
- 编译期小修：Chisel `switch` 不支持 `default`，补齐 `is(4.U)` 保留编码与 `is(3.U)` 顶层透传象限。
- 后绿：`SUITE=rv64uc ... run_rvtests.sh` → **rv64uc 1/1 PASS**（rvc 261 commits, 260 cycles）。
- 无退化：rv64ui **55/55 PASS**；rv64um **13/13 PASS**；rv64ua **19/19 PASS**；smoke 11 commits PASS；directed `rv64i_full` 94 commits PASS。
- mill elaborate SUCCESS + Verilator 重建通过。

## 关键决策

- 压缩指令在单周期核内**就地解压**后复用现有控制/数据通路，不新增执行级；`commit.instr` 保留 16 位原始码以便后续差分对齐。
- 无 F/D，C.FLD/FSD/FLDSP/FSDSP 显式映射非法，避免静默执行错误语义。
- 预约/原子语义不变；C 扩展仅影响取指长度与 PC 步进。

## 提交

- 代码 + 回归脚本 + ADR-0003 增补 + verification/README + 本篇日志 + STATUS/ROADMAP 同批入库，哈希见 STATUS。

## 阻塞与下一步

- E-Core RV64IMAC 四个阶段（Stage0/1/2/3）全部完成；下一步：ecore 分模块规格成文（docs/specs/ecore.md）、QEMU commit 迹差分框架、流水线化评估。
- pi-lens 对 `obj_dir_rv/VECore*.h/.cpp` 的 blocker 为 Verilator 生成产物误报（ADR-0003 已声明），不改生成文件。
