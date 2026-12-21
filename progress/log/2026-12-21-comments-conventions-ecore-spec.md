# 2026-12-21 注释规范建立 + E-Core 注释重构 + 实现规格 `docs/specs/ecore.md` v0.1（第 12 篇）

## 目标

- 回答用户对代码注释风格与规范的要求：先把注释规范落成文档，并把已有 E-Core RTL/testbench/脚本注释按规范补齐，方便理解与审校。
- 在注释补齐后，编写 E-Core 分模块规格 `docs/specs/ecore.md`（对应 compute-cores.md §5 的目标规格之外的**当前实现规格**），并更新文档索引与进展记录。

## 改动

- **新增 `docs/conventions.md`（注释规范 v0.1）**：
  - 总体原则（写契约与 why、接口注释、Stage 标签、边界显式、注释与代码同步、中文 + 英文术语）；
  - RTL 四层注释结构（文件头块、接口声明、分区/块注释、why 注记）与禁止事项；
  - testbench / 验证脚本头注释要求（模型、判决、超时、限制、用法、退出码）；
  - 审校检查清单。
- **`hardware/cores/ecore/ECore.scala` 仅注释重构（代码行为零变化）**：
  - 文件头块列出 Stage0～3 已实现范围、未实现差距、微架构/异步存储/单周期/非法 halt/x0/aq-rl 约定；
  - 全部接口信号与内部 Bundle 字段补充语义/编码/位宽注释；EConst 分组注释；
  - `ECoreControl` 默认值、`aluDec`、各 opcode 分支、`legalOp` 注释，并显式记录未拦截的非法子编码（LOAD/STORE funct3=4..7、JALR funct3、OP/OP-IMM funct7）与 halt 同周期未门控写使能风险；
  - `RvcDecompress` 四象限展开、非法映射（无 F/D → 0x1F）注释；
  - `ECoreDatapath` 取指→解压→RF→立即数→ALU/M→PC→访存/装载→A 扩展预约→写回→commit 全流程注释。
  - 验证：剥除 `//` 注释后与 HEAD 对比 `CODE-IDENTICAL`（仅注释改动）。
- **testbench / 脚本注释**：
  - `verification/verilator/ecore/tb_ecore_rvtests.cpp`：头注释（四套件、字节寻址统一存储、时序契约、限制）、`MEM_BASE`/globals/load_bin/tohost 监视/主循环注释；删除一次误复制造成的重复 `MEM_BASE` 行（已恢复与 HEAD 代码一致）与旧重复注释。
  - `verification/verilator/ecore/tb_ecore.cpp`：头注释（定向 trace tb、分离异步存储、imem 32 位字寻址不支持 RVC、判决/时序/超时）、存储常量、`Commit`/`load_hex`/`imem_read`/主循环注释。
  - `verification/verilator/ecore/run_rvtests.sh`：头注释（四套件、CSR-free env、tohost 判决、用法/前置/超时/退出码/SUITE→march 映射）。
  - `verification/verilator/ecore/run.sh`：头注释与两阶段（elaborate/build）注释。
  - 修改后重新回归全部通过（见下）。
- **新增 `docs/specs/ecore.md`（实现规格 v0.1）**：11 章——定位与范围、ISA 配置（已实现 RV64IMAC 与未实现差距）、单周期微架构与数据流、接口与内部编码（ECoreIO / CtlToDatIo / EConst / DatToCtlIo）、各扩展指令实现细节与非法/停机语义、复位/时钟/异步存储契约、验证方案与证据、15 项 EC-GAP 差距清单、9 步演进路线、compute-cores §5 需求追溯、参考与修订记录。
- **文档索引/引用**：
  - `docs/README.md`：`specs/` 行补列已入库规格（含 `ecore.md`）；新增 `conventions.md` 条目。
  - `docs/specs/compute-cores.md` §5 进展注更新为 Stage0～3 RV64IMAC 证据并指向 `ecore.md`。

## 验证证据

注释改动后（2026-12-21 22:34）在 WSL 重新运行：

- `mill hardware.runMain hardware.Elaborate build2` → SUCCESS（`build/ECore.sv` 生成）
- `SUITE=rv64ui bash verification/verilator/ecore/run_rvtests.sh` → **PASS=55 FAIL=0**
- `SUITE=rv64um ...` → **PASS=13 FAIL=0**
- `SUITE=rv64ua ...` → **PASS=19 FAIL=0**
- `SUITE=rv64uc ...` → **PASS=1 FAIL=0**
- `bash verification/verilator/ecore/run.sh .../smoke_rv64i.hex .../smoke_rv64i.trace` → **PASS (11 commits)**
- `bash verification/verilator/ecore/run.sh .../rv64i_full.hex .../rv64i_full.trace` → **PASS (94 commits)**
- 代码等价性：去注释后与 HEAD 对比 `CODE-IDENTICAL`。

pi-lens 对 `obj_dir_rv/VECore*.h/.cpp` 的 blocker 仍为 Verilator 生成产物缺 `-I obj_dir` 的误报（ADR-0003 已声明）；实际 Verilator 构建运行通过，不修改生成文件。

## 偏差与决策

- **区分「实现规格」与「目标规格」**：`ecore.md` 明确记录当前单周期 RV64IMAC 实现状态，不把回归通过表述为目标架构（compute-cores §5 的流水线/双发射/RV64GCV/L1/L2/低功耗）达标。
- 注释重构过程中发现两处值得记录的隐患，已写入 `ecore.md` EC-GAP-07/08 而未在本轮修代码（遵守最小改动与只做注释/文档的范围）：
  1. 部分非法子编码（LOAD/STORE funct3=4..7、JALR funct3、BRANCH funct3=2/3、OP funct7 非法组合）未拦截；
  2. `halt` 同周期其余控制字段可能已置位（如 OP-32 非法 funct3 时 `rfWen=1`），非法指令停机同周期可能有 RF/内存写副作用，后续需 `!halt` 门控写使能。
- `verify` 之后的规格评审、流水线化、QEMU 差分框架不在本轮范围。

## 提交

- 代码/文档/日志同批提交：`0b0dc59` `docs(ecore): 建立注释规范、规范化 E-Core 注释并补充实现规格 ecore.md v0.1`；进展记录随 `docs(progress)` 提交推送。

## 下一步

1. E-Core 译码合规收口（EC-GAP-07/08）：补非法子编码检查与 `!halt` 写门控，并加负面测试（红→绿）。
2. QEMU commit 迹差分框架骨架（利用现有 `CommitIO` 与 `run_rvtests.sh` 回归环境）。
3. E-Core 流水线化/总线选型评估（先立 ADR）。
