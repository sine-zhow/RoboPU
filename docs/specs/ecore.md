# RoboRV-EC1：E-Core 微架构规格（Stage0～Stage3 单周期 RV64IMAC）

> 本文档描述 RoboRV-X1 / X1+ 中 E-Core（Efficiency Core，型号 **RoboRV-EC1**）的**当前 RTL 实现规格**。
> 状态：**实现规格 v0.1**（2026-12-21，对应 Stage3 C 扩展完成后的状态）。
> 关键区分：**已实现**（有回归证据，§七）与**目标规格**（`compute-cores.md` §5 定义的 RV64GCV 双发射/流水线目标）分别标注；
> 仿真通过只代表所述功能子集通过，不等于目标架构达标。差距清单见 §八，演进路线见 §九。
>
> 相关文件：
> - RTL：[`hardware/cores/ecore/ECore.scala`](../../hardware/cores/ecore/ECore.scala)
> - 验证：[`verification/verilator/ecore/`](../../verification/verilator/ecore/)
> - 决策：[ADR-0003](../adr/0003-ecore-stage0-single-cycle.md)、[ADR-0005](../adr/0005-rv64ui-regression-env.md)、[ADR-0006](../adr/0006-os-amp-architecture.md)
> - 系统目标：[`compute-cores.md`](compute-cores.md) §5、[`os-architecture.md`](os-architecture.md)
> - 注释规范：[`../conventions.md`](../conventions.md)

---

## 目录

1. [定位与范围](#一定位与范围)
2. [ISA 配置](#二isa-配置)
3. [微架构（单周期基线）](#三微架构单周期基线)
4. [接口定义与内部编码](#四接口定义与内部编码)
5. [指令实现细节](#五指令实现细节)
6. [复位、时钟与存储模型](#六复位时钟与存储模型)
7. [验证方案与证据](#七验证方案与证据)
8. [已知差距与限制](#八已知差距与限制)
9. [演进路线](#九演进路线)
10. [需求追溯](#十需求追溯)
11. [参考与修订记录](#十一参考与修订记录)

---

## 一、定位与范围

### 1.1 系统定位

E-Core 是 RoboRV-X1/X1+ 的能效核（4 个实例，运行 Linux SMP 的低优先级/后台分区），主要职责见
[`compute-cores.md`](compute-cores.md) §5：ROS 2/中间件管理、网络栈、文件系统/日志、设备管理与后台服务等。
设计目标是**单位任务能耗最低**，而非极高 IPC；典型单核功耗目标 0.3～0.5 W，4 核集群 1.5 W（均为设计目标，尚未实测）。

### 1.2 当前实现范围（本文主体）

- **ISA**：RV64IMAC（RV64I + M + A + C），单核、单周期、顺序执行。
- **微架构**：`ECoreControl` 纯组合译码 + `ECoreDatapath` 状态/执行分离；无流水线、无缓存、无 CSR/陷阱/中断。
- **存储接口**：异步组合读 `IMemIO` / `DMemIO`（无握手/背压），`dmem` 写在时钟上升沿前由外部生效。
- **验证**：Verilator 5.032，官方 riscv-tests `rv64ui` 55/55、`rv64um` 13/13、`rv64ua` 19/19、`rv64uc` 1/1；
  定向 `smoke_rv64i` 11 commits、`rv64i_full` 94 commits（ISS 差分）；证据见 §七。

### 1.3 不属于当前实现的内容

- Floating-point（F/D）、向量（V）、压缩浮点指令、多核缓存一致性、MMU/页表、PMP、中断控制器、计时器、
  CSR、特权级（M/S/U）、异常/陷阱、低功耗状态、时钟/电源门控。
- `compute-cores.md` §5 目标中的双发射、7～10 级流水线、1.2～1.5 GHz、2×INT ALU、32/32 KiB L1、2 MiB 共享 L2、
  VLEN=256（执行宽度 128）等，**均未实现**，见 §八/§十。

---

## 二、ISA 配置

### 2.1 已实现指令集（功能验证通过）

| 扩展 | 阶段 | 已实现指令/行为 | 备注 |
|---|---|---|---|
| **RV64I** | Stage0 | `lui/auipc/jal/jalr/beq/bne/blt/bge/bltu/bgeu/lb/lh/lw/ld/lbu/lhu/lwu/sb/sh/sw/sd/addi/slti/sltiu/xori/ori/andi/slli/srli/srai/add/sub/sll/slt/sltu/xor/srl/sra/or/and/addiw/slliw/srliw/sraiw/addw/subw/sllw/srlw/sraw/fence/ecall/ebreak` | 32×64 位寄存器堆；`fence` 按 nop；`ecall/ebreak` 直接停机（无陷阱） |
| **M**（RV64M） | Stage1 | `mul/mulh/mulhsu/mulhu/div/divu/rem/remu/mulw/divw/divuw/remw/remuw` | 单周期组合乘除；W 变体结果 `sext32` |
| **A**（RV64A） | Stage2 | `lr.w/d`、`sc.w/d`、`amoswap/amoadd/amoxor/amoand/amoor/amomin/amomax/amominu/amomaxu` 的 `.w/.d`（共 22 条） | 单周期读改写；单核 8 字节对齐预约粒；`aq/rl` 忽略 |
| **C**（RV64C） | Stage3 | `c.addi4spn/addi/li/addiw/addi16sp/lui/srli/srai/andi/sub/xor/or/and/subw/addw/slli/j/jr/jalr/beqz/bnez/mv/add/ebreak`、`c.lw/ld/sw/sd/lwsp/ldsp/swsp/sdsp` | 无 F/D：`c.fld/fsd/fldsp/fsdsp` 等映射非法 `0x1F`；RV64 无 `c.jal`（该槽位为 `c.addiw`） |
| **Zifencei** | Stage0/3 | `fence.i` 解码为 nop（opcode `0x0F` 统一 nop） | 无 I-Cache，顺序取指；自修改代码仅在共享存储 testbench 中生效 |

### 2.2 未实现（目标 RV64GCV 的差距）

- **F/D**：无浮点寄存器堆、无浮点指令、无压缩浮点指令（`c.fld/fsd/fldsp/fsdsp` 均为非法）。
- **V**：无向量寄存器/执行单元；目标 VLEN=256、执行宽度 128 bit 未实现。
- **Zicsr / 特权架构**：无 CSR、无 M/S/U 模式、无异常/陷阱入口、无 `mret/sret/wfi` 等；`ecall/ebreak` 直接 halt。
- **中断与 AIA**：无 APLIC/IMSIC/外部中断输入。
- **MMU/PMP/页表**：无地址翻译、无访问权限检查。
- **非对齐访问**：RTL 无对齐检查/拆分；由 testbench 理想字节存储吸收（见 §六，ADR-0005 D4）。

---

## 三、微架构（单周期基线）

### 3.1 总体结构

```text
imem ──► PC ──► rawInst ──► RvcDecompress(组合) ──► inst ──► ECoreControl(纯组合)
                                                              │ CtlToDatIo
                                                              ▼
                   ┌───────────────────────── ECoreDatapath ─────────────────────────┐
                   │ RF(32×64) → imm → ALU/M/A → aluOut → dmem 端口(异步读 / 写)      │
                   │    ▲                                   │                          │
                   │    └──────── loadData / AMO 新值 / wbData ◄──────────────────┐   │
                   │ 预约状态(resvValid/resvAddr) ←→ LR/SC/AMO                      │   │
                   │ nextPC(pc+2/4 · pc+imm · jalr) / commit 迹 / halted            │   │
                   └────────────────────────────────────────────────────────────────┘
        DatToCtlIo（brEq / brLt / brLtu）回到 ECoreControl
```

> 说明：图仅表达控制/数据通路边界；`ECoreDatapath` 内 RVC 解压为纯组合对象 `RvcDecompress`，
> 控制通路接收的是解压后的 32 位指令 `inst`。

### 3.2 组成模块

| 模块/对象 | 类型 | 职责 | 关键实现 |
|---|---|---|---|
| `ECoreControl` | `Module`（纯组合） | 32 位指令 → `CtlToDatIo` 控制信号 | 默认 NOP 倾向赋值；`switch(opcode)` 覆盖；`legalOp` 未识别 opcode 置 `halt`；`aluDec` 统一基础/W 变体译码 |
| `RvcDecompress` | `private object`（纯组合函数） | 16 位压缩码 → 32 位规范指令或 `0x1F` | 按象限 `x(1,0)` + `x(15,13)`/`x(11,10)` 展开；立即数位段重排 |
| `ECoreDatapath` | `Module` | 状态与执行：PC/RF/预约状态、立即数、ALU/M/A、访存、装载扩展、写回、commit | 单周期组合数据流；除法前消毒；AMO 异步读→组合算→同周期写；LR/SC 预约 |
| `ECore` | `Module`（顶层） | 连接 Control/Datapath，导出 `ECoreIO` | `resetVector` 默认 `0x80000000`；`commit` 与 `halted` 直通 |

### 3.3 单周期数据流（一个周期内）

1. `pc` 输出到 `imem.addr`；外部组合返回 `imem.rdata`（`rawInst`，32 位）。
2. `isRvc = rawInst(1,0) =/= 3`；若为压缩指令经 `RvcDecompress` 展开为 `inst`，否则 `inst = rawInst`。
3. `inst` 送 `ECoreControl` 译码；同时 `ECoreDatapath` 读 `rf(rs1/rs2)`（x0 读端强制 0）。
4. 数据通路计算分支比较送入控制通路（控制通路据此生成 `pcSel`）；生成立即数；选择 ALU 操作数；
   执行 ALU / M（组合乘除）或地址计算（`aluOut`）。
5. `aluOut` 送 `dmem.addr`；`dmem.size/ren` 来自控制；外部组合返回 `dmem.rdata`；
   按 `funct3` 做装载符号/零扩展；若为 A 扩展则组合计算 AMO 新值/SC 结果与写使能。
6. 组合生成 `nextPC`（`pc+2/4`、`pc+imm` 或 `jalrTarget`）、`wbData`、`dmem.wdata/wen`、`commit.*`。
7. 时钟上升沿：外部先执行 `dmem` 写（若 `wen`），随后 RTL 更新 `pc`（`!halt` 时）、寄存器堆（`rfWenEff` 时）、
   预约状态（LR 建立；SC/实际写清除）。`halt` 时 `pc` 冻结。

**约束**：上述"组合读出 → 组合计算 → 同周期写"依赖异步存储模型，不是可综合到目标频率/真实 SRAM 的最终实现；
M 扩展除法器、A 扩展读改写、RVC 解压在流水化方案中均需重新划分周期。

---

## 四、接口定义与内部编码

### 4.1 顶层 `ECoreIO`

#### IMemIO（取指）

| 信号 | 方向 | 位宽 | 语义 |
|---|---|---|---|
| `addr` | Out | 64 | 取指字节地址（RVC 下可为 2 字节对齐；默认 `pc`） |
| `rdata` | In | 32 | 异步组合读出的原始指令；RVC 时低 16 位有效 |

#### DMemIO（数据访存）

| 信号 | 方向 | 位宽 | 语义 |
|---|---|---|---|
| `addr` | Out | 64 | 字节地址（未移位；LOAD/STORE=rs1+imm，AMO/LR/SC=rs1） |
| `wdata` | Out | 64 | 写数据（在小端低字节对齐；AMO 为计算后的新值） |
| `wen` | Out | 1 | 写使能（组合，外部在上升沿前执行写） |
| `ren` | Out | 1 | 读请求（语义保留给未来总线；当前 testbench 不依赖它） |
| `size` | Out | 2 | `00=byte 01=half 10=word 11=double` |
| `rdata` | In | 64 | 异步组合读；外部把目标字节放到 LSB 并零扩展 |

**对齐/访存契约**：RTL 不做对齐检查与跨边界拆分；外部存储按 `addr/size` 做字节粒度访问（见 §六）。

#### CommitIO（提交迹，用于差分）

| 信号 | 方向 | 位宽 | 语义 |
|---|---|---|---|
| `valid` | Out | 1 | 恒 1（每周期一条；停机周期重复上报停机指令） |
| `pc` | Out | 64 | 当前指令地址（RVC 指令为 2 字节对齐） |
| `instr` | Out | 32 | 非 RVC=32 位原始码；RVC=零扩展的 16 位原始码 |
| `rd` | Out | 5 | 写回目的寄存器；不写回时为 0 |
| `wen` | Out | 1 | 是否写回（rd≠0 且控制允许） |
| `wdata` | Out | 64 | 写回值（不写回时为 0） |

#### 其他

| 信号 | 方向 | 语义 |
|---|---|---|
| `halted` | Out | 当前指令为停机指令（`ebreak/ecall`、非法/保留编码）时置 1；PC 冻结，无异常输出 |

### 4.2 内部交互 Bundle 与常量

#### CtlToDatIo（控制 → 数据通路）

| 字段 | 位宽 | 编码/语义 |
|---|---|---|
| `pcSel` | 2 | 0=`pc+len`（RVC 2 / 非 RVC 4）；1=`pc+imm`（BRANCH taken / JAL）；2=jalr（`(rs1+imm)&~1`） |
| `op1Sel` | 2 | 0=rs1；1=pc；2=0 |
| `op2Sel` | 1 | 0=rs2；1=imm |
| `aluFun` | 5 | ALU 功能码，见下表 |
| `wbSel` | 2 | 0=aluOut；1=loadData/AMO 旧值；2=pc+len（链接值）；3=scResult |
| `rfWen` | 1 | 寄存器堆写使能（rd=x0 时数据通路再门控） |
| `memRen` | 1 | 读内存请求 |
| `memWen` | 1 | 写内存请求（STORE/AMO/SC；SC 失败时数据通路门控） |
| `memSize` | 2 | 访存宽度（同 DMemIO.size） |
| `immSel` | 3 | 立即数格式，见下表 |
| `halt` | 1 | 停机：PC 不再推进 |
| `amoKind` | 2 | Stage2：0=无 1=AMO 2=LR 3=SC |
| `amoFun` | 5 | Stage2：指令 `funct5`（LR/SC/AMO 操作码） |

#### EConst 编码表（内部 ABI，改动需同步本规格）

| 常量 | 值 | 含义 |
|---|---:|---|
| `ALU_ADD/SUB/SLL/SLT/SLTU/XOR/SRL/SRA/OR/AND` | 0～9 | Stage0 基础 64 位运算 |
| `ALU_ADDW/SUBW/SLLW/SRLW/SRAW` | 10～14 | Stage0 W 变体（结果 `sext32`） |
| `ALU_MUL/MULH/MULHSU/MULHU` | 15～18 | Stage1 乘法（低 64 / 高 64 有符号/混合/无符号） |
| `ALU_DIV/DIVU/REM/REMU` | 19～22 | Stage1 64 位除/余（有符号/无符号） |
| `ALU_MULW/DIVW/DIVUW/REMW/REMUW` | 23～27 | Stage1 W 变体（结果 `sext32`） |
| `IMM_I/S/B/U/J/SH/SH32/ZERO` | 0～7 | 立即数格式：I、S、B、U、J、6 位移位量、5 位移位量、常数 0（A 扩展地址无偏移） |

#### DatToCtlIo（数据通路 → 控制）

| 字段 | 位宽 | 语义 |
|---|---|---|
| `inst` | 32 | 已完成 RVC 展开的规范指令 |
| `brEq` | 1 | `rs1 == rs2` |
| `brLt` | 1 | 有符号 `rs1 < rs2` |
| `brLtu` | 1 | 无符号 `rs1 < rs2` |

---

## 五、指令实现细节

### 5.1 控制译码（ECoreControl）

每个分支先置默认值（NOP 倾向），再按 opcode 覆盖：

| opcode | 指令组 | 关键控制 | 说明/非法条件 |
|---|---|---|---|
| `0x37` | LUI | `op1=0, op2=immU, wbSel=0` | `rd=immU`（RV64 符号扩展由 `immU` 的 Fill(32, inst[31]) 实现） |
| `0x17` | AUIPC | `op1=pc, op2=immU, wbSel=0` | `rd=pc+immU` |
| `0x6F` | JAL | `pcSel=1, immSel=J, wbSel=2` | 链接值 `pc+2/4`（按当前指令长度） |
| `0x67` | JALR | `pcSel=2, op2=immI, wbSel=2` | 目标 `(rs1+imm)&~1`；未检查 `funct3`（差距 §八） |
| `0x63` | BRANCH | `immSel=B`，taken→`pcSel=1` | `funct3` 0/1/4/5/6/7 已译码；未定义 `funct3=2/3` 默认 not-taken（差距 §八） |
| `0x03` | LOAD | `op2=immI, wbSel=1, memRen=1` | `memSize=funct3[1:0]`；`funct3=4..7` 未拦截（差距 §八） |
| `0x23` | STORE | `op2=immS, memWen=1` | `memSize=funct3[1:0]`；同样未校验非法 `funct3` |
| `0x13` | OP-IMM | `op2=imm, wbSel=0`；移位用 `IMM_SH` | `funct3=1/5` 使用 6 位 shamt（`immSh`）；其余 `immI` |
| `0x33` | OP | `funct7=0x01`→M 扩展表；否则 `aluDec` | 未校验 `funct7` 非 0x01/0x20 等非法组合（差距 §八） |
| `0x1B` | OP-IMM-32 | `IMM_SH32`（5 位 shamt） | W 变体 |
| `0x3B` | OP-32 | `funct7=0x01`→M W 变体 | M 分支 `funct3∈{0,4,5,6,7}` 合法，`1/2/3` 置 `halt` |
| `0x2F` | AMO/LR/SC | `op1=rs1, op2=0, memRen=1` | 合法 `funct3=2/3` 且 `funct5∈{LR,SC,9×AMO}`；非法置 `halt` |
| `0x73` | SYSTEM | `halt=1` | 无 CSR/特权级：所有 0x73 指令均停机 |
| `0x0F` | FENCE | nop | 无缓存/乱序；`fence.i` 同 nop |
| 其他 | — | `halt=1` | `legalOp` 守卫，防止跑飞 |

`aluDec(isImm, isW)` 的 `sub` 位：寄存器操作取 `funct7[5]`，立即数操作取 `inst[30]`（`SRAIW` 等）；`OP` 的 `sub` 仅在非立即数时区分 `SUB/SRA`；`isW` 时把基础功能映射到 `*W`。

### 5.2 M 扩展（Stage1）

- **乘法**：`mul=prodUU[63:0]`；`mulh=prodSS[127:64]`；`mulhsu=(有符号 op1 × 无符号 op2，构造 65 位正数)[127:64]`；`mulhu=prodUU[127:64]`；`mulw` 取 32 位低积后 `sext32`。
- **除法规范语义**：
  - 有符号 64/32 位：除零 → 商全 1（`-1`）、余数=被除数；`INT_MIN / -1` → 商=`INT_MIN`、余数=0。
  - 无符号：除零 → 商全 1、余数=被除数。
  - W 变体按 32 位运算后结果 `sext32`。
- **实现说明**：先检测 `divZero`/`ovf` 并把分母 Mux 消毒为 1，再执行 Chisel `/` `%`，结果端按规范 Mux；
  避免 Verilator 生成 C++ 除零/`INT_MIN/-1` 未定义行为。*该组合除法器仅用于功能验证，不是时序/面积目标。*

### 5.3 A 扩展（Stage2）

- **单周期读改写**：`dmem.rdata`（异步读旧值）→ 组合计算 `amoCalc` → 同周期 `dmem.wen/wdata` 写回（外部在上升沿前写入）。
- **AMO 操作**：`amoswap/add/xor/and/or`，`amomin/amomax`（符号比较），`amominu/amomaxu`（无符号比较）；`.W` 变体按 32 位视图运算并写低 32 位，`rd` 写旧值（装载路径 `sext32`）；`.D` 为 64 位。
- **LR/SC 预约模型（仅单核）**：
  - `LR`：建立预约并记录 `resvAddr = addr & ~7`（8 字节对齐粒），`rd = 旧值`。
  - `SC`：`scOk = resvValid && (resvAddr == (addr & ~7))`；成功 → 写内存、`rd=0`；失败 → 不写内存、`rd=1`。
  - 任何 `SC` 或实际内存写（`dmemWenEff`）清除预约；`aq/rl` 位忽略（单周期顺序执行，无重排可见性差异）。
  - 不实现多核监听/失效，不实现缓存一致性；这是单核基线，后续 SoC 集成另立设计。
- **实现约束**：依赖异步读模型；流水化/同步 SRAM 下必须拆为多周期（load→modify→store）或加前递/独占通路。

### 5.4 C 扩展（Stage3，RV64C）

- 取指判别 `isRvc = rawInst(1,0) =/= 3`；压缩指令经 `RvcDecompress` 就地展开为 32 位后复用原有译码/执行通路。
- 顺序 PC 步进 `pc + (isRvc ? 2 : 4)`；`JAL/JALR` 链接值使用同一 `pcPlusNext`（压缩指令链接 `pc+2`）。
- `commit.instr` 上报零扩展的 16 位原始码；`commit.pc` 为 2 字节对齐地址；testbench `imem_read` 按字节粒度取 4 字节支持跨字边界取指。
- **无 F/D**：`c.fld/fsd/fldsp/fsdsp` 以及保留编码（含 `C.SLLW/SRLW` 槽位）映射为非法 opcode `0x1F` → 控制通路不识别 → `halt`。
- 特殊编码处理：`C.ADDI4SPN` nzuimm=0 非法；`C.ADDIW` rd=0 非法；`C.LWSP/LDSP` rd=0 非法；`C.LUI/ADDI16SP` rd=0/2 选择；RV64 下 `C.JAL` 槽位解为 `C.ADDIW`；`C.JR/C.MV/C.JALR/C.ADD/C.EBREAK` 由 rd/rs2 零值区分。
- 来源参考 `reference/rocket-chip` 的 `RVC.scala` 的 RV64xLen 逻辑（仅参考，不引入依赖）。

### 5.5 非法指令与停机语义

- 非法 opcode、SYSTEM（`ecall/ebreak` 及所有 CSR/特权指令）、M-OP-32 的 `funct3=1/2/3`、A 扩展非法 `funct3`/`funct5` 会置 `halt`。
- 停机行为：`pc` 冻结、无异常入口、无 trap 向量，`halted=1`；`commit.valid` 仍恒为 1（停机指令重复出现在迹中）。
- **重要限制**：部分非法子编码尚未拦截（见 §八 EC-GAP-07）；且 `halt` 是组合信号，同周期其余控制字段可能已置位
  （如 OP-32 非法 funct3 时 `rfWen` 仍为 1，A 扩展非法 funct3 时 `memWen/wbSel` 可能置位），
  因此非法指令在停机同周期可能产生寄存器/内存写副作用。当前无精确异常模型，后续实现陷阱时必须先用 `!halt` 门控所有写使能。

---

## 六、复位、时钟与存储模型

### 6.1 复位与时钟

- 单时钟 `clock`、同步复位（由 Verilator 顶层 `reset` 驱动），复位后：`pc = resetVector`（默认 `0x80000000`，
  与 riscv-tests `link.ld` 一致）；`rf[0..31]=0`；`resvValid=false`、`resvAddr=0`。
- 无时钟门控、无电源门控、无低功耗状态；无扫描/DFT 逻辑。
- `x0` 恒 0：读端 `Mux(x0, 0, rf(rs))`，写端 `rfWenEff = rfWen && rd!=0`。

### 6.2 异步存储时序契约（testbench 视角）

- 每个周期低电平相：testbench 根据 `io_imem_addr` / `io_dmem_addr,size` 组合驱动 `rdata`，两次 `eval()` 收敛
  （因为 `imem 读 → 解压/译码 → rs1 → dmem.addr → dmem.rdata → 装载/AMO → commit/wdata` 为组合链）。
- 上升沿前：若 `io_dmem_wen`，testbench 先执行写（按 `addr,size,wdata` 字节写入），然后上升沿使 PC/RF/预约状态更新。
- `dmem.ren` 目前仅作请求标记输出；testbench 不做读门控。
- 理想存储：`tb_ecore_rvtests.cpp` 统一字节可寻址 2 MiB @`0x80000000`，imem/dmem 共用数组（因此自修改代码/`fence.i` 生效仅是该模型语义）；
  `tb_ecore.cpp` 为分离 imem 64 KiB @`0x80000000`（32 位字寻址，不支持 RVC 2 字节对齐取指）与 dmem 32 KiB @`0x10000000`。
- 非对齐访问由 testbench 的字节粒度存储吸收（ADR-0005 D4）；RTL 未实现对齐检查/拆分，也未实现真实 RAW/WAW 冒险或总线背压。

### 6.3 数值位宽与符号扩展

- 所有指令/地址/寄存器为 64 位；W 变体统一 `sext32`（`Cat(Fill(32, x(31)), x(31,0))`），且必须在取低 32 位之后再做扩展
  （避免 W 运算中间结果宽于 32 位导致符号扩展错位，ADR-0003 缺陷 3）。
- `immU/immI/immS/immB/immJ` 均按 RV64 规范符号扩展为 64 位；`immSh` 6 位、`immSh32` 5 位零扩展；
  `IMM_ZERO` 供 A 扩展地址计算（`op2=0`）。

---

## 七、验证方案与证据

### 7.1 验证路径与工具

| 组件 | 作用 |
|---|---|
| `verification/verilator/ecore/run.sh` + `tb_ecore.cpp` | 定向 hex 程序 + 期望 commit 迹逐条比对（`smoke_rv64i`、`rv64i_full`） |
| `verification/riscv-tests-env/` | 最小 CSR-free 环境（`riscv_test.h` + `link.ld`），适配官方测试体到无 CSR/无特权级的 E-Core |
| `verification/verilator/ecore/run_rvtests.sh` + `tb_ecore_rvtests.cpp` | 官方 riscv-tests 回归（`rv64ui/rv64um/rv64ua/rv64uc`），tohost 判决，字节粒度统一存储 |
| `verification/difftest/rv64i_iss.py` | RV64I Python ISS 参考模型（`rv64i_full` 期望迹来源） |

工具版本：WSL Ubuntu-26.04，Verilator 5.032，riscv64-unknown-elf-gcc 14.2.0，mill + Chisel 7.17.0，OpenJDK 25。

### 7.2 验证证据（2026-12-21 实测）

| 测试 | 命令 | 结果 | 备注 |
|---|---|---|---|
| mill elaborate | `mill hardware.runMain hardware.Elaborate build` | SUCCESS | 生成 `build/ECore.sv` |
| 冒烟 | `bash verification/verilator/ecore/run.sh .../smoke_rv64i.hex .../smoke_rv64i.trace` | **PASS (11 commits)** | Stage0 最小指令集 |
| ISS 定向差分 | `bash verification/verilator/ecore/run.sh .../rv64i_full.hex .../rv64i_full.trace` | **PASS (94 commits)** | RV64I 全指令定向 |
| rv64ui | `SUITE=rv64ui bash verification/verilator/ecore/run_rvtests.sh` | **55/55 PASS** | 基础整数套件 |
| rv64um | `SUITE=rv64um bash verification/verilator/ecore/run_rvtests.sh` | **13/13 PASS** | M 扩展 |
| rv64ua | `SUITE=rv64ua bash verification/verilator/ecore/run_rvtests.sh` | **19/19 PASS** | 含 `lrsc`（6244 commits） |
| rv64uc | `SUITE=rv64uc bash verification/verilator/ecore/run_rvtests.sh` | **1/1 PASS** (`rvc`, 261 commits) | RV64C 压缩指令 |
| 注释规范化后回归 | 同上全套（2026-12-21 重跑） | 全部通过（同结果） | 仅改注释，证明无行为变化 |

> 上述通过均为**功能回归通过**；不等于完整 RISC-V 合规认证，也不代表性能/功耗/时序达标。
> `rv64ui` 中依赖非对齐/CSR 行为的边界由 §六 testbench 契约与 ADR-0005 D4 说明。
> `pi-lens` 对 `obj_dir*/VECore*.h/.cpp` 与 `tb_ecore*.cpp` 找不到 `VECore.h` 的报错是 Verilator 生成头路径缺失导致的误报
> （独立 clang 分析未带 `-I obj_dir`）；实际 `verilator --exe --build` 编译与运行均通过（ADR-0003 已声明，不应据误报改生成文件）。

### 7.3 尚未建立的验证能力

- 与 QEMU 的 commit 迹/内存状态自动差分（目前只有 Python ISS 对 RV64I 定向测试）。
- 非法指令/保留编码的系统性负面测试（检查是否全部停机且无副作用）。
- 对齐/跨边界访问的 RTL 级测试（当前由 testbench 吸收，未验证硬件行为）。
- 流水化后的性能/冒险/前递测试、功耗/频率评估、形式化性质验证。

---

## 八、已知差距与限制

> 编号供后续跟踪；任何一项修复都需要新增测试用例并更新本文档与 STATUS。

| 编号 | 差距/限制 | 当前状态 | 影响/风险 | 后续方向 |
|---|---|---|---|---|
| EC-GAP-01 | F/D 浮点扩展缺失 | 无浮点指令/寄存器，`c.fld` 等非法 | 无法运行 RV64GCV/Linux 浮点代码与编译目标 | 后续 Stage 增加 F/D 与浮点寄存器堆、C 浮点压缩指令 |
| EC-GAP-02 | V 向量扩展缺失 | 未实现 VLEN=256/执行宽度 128 | 不满足目标 RV64GCV 与向量任务 | 与 P/X 共享向量 ISA 兼容要求（ADR-0001）共同设计 |
| EC-GAP-03 | 无 CSR/特权级/陷阱/中断 | `ecall/ebreak` 与 SYSTEM 全部 halt；无异常/中断入口 | 无法运行 Linux/RTOS、无法处理缺页/非法指令 | 设计 M/S/U、CSR、trap、AIA 中断接口（承接 os-architecture） |
| EC-GAP-04 | 单周期、无流水线/分支预测/双发射 | 每周期一条指令，组合译码+执行+访存 | 远未达到 1.2～1.5 GHz/7～10 级/双发射目标；关键路径含组合除法与异步访存 | 规划 7～10 级流水、握手/前递、同步 SRAM 总线（另立 ADR，总线选型 TileLink/AXI） |
| EC-GAP-05 | M 组合乘除非时序实现 | 单周期组合 `/` `%` 与乘法 | 频率/面积不可接受；仅功能验证 | 改为多周期迭代/流水乘法器，定义 stall/握手 |
| EC-GAP-06 | A 扩展单周期读改写且单核预约 | 依赖异步读；8 字节预约粒；`aq/rl` 忽略；无监听/一致性 | 流水化/多核 SoC 下内存序与原子性不成立 | 多周期 LSU 或独占通路；缓存一致性监听接入 SoC |
| EC-GAP-07 | 部分非法子编码未拦截 | LOAD/STORE `funct3=4..7` 被当作合法宽度；JALR `funct3` 未查；BRANCH `funct3=2/3` 默认 not-taken；OP/OP-IMM 的非法 `funct7` 未完整校验 | 非法指令可能静默执行而非 halt | 补全译码合法性检查与负面测试 |
| EC-GAP-08 | `halt` 同周期可能存在写副作用 | 非法指令置 `halt` 同周期 `rfWen/memWen` 未全部门控 | 停机语义不精确，后续异常模型需先门控写使能 | 用 `!halt` 门控 RF/dmem 写与预约更新；补测 |
| EC-GAP-09 | 非对齐/跨边界访问无 RTL 处理 | testbench 理想存储吸收；RTL 只输出 addr/size | 实际硬件需对齐检查/拆分/异常 | LSU 设计时明确支持或触发 misaligned trap |
| EC-GAP-10 | 无 Cache/TCM/MMU/ECC/总线接口 | imem/dmem 为理想异步端口 | 无法评估真实访存延迟、带宽、功耗；与目标 L1/L2 差距大 | 接入同步 SRAM/TileLink/AXI、i$/d$、TLB/页表、ECC（承接 comm-storage） |
| EC-GAP-11 | FENCE/FENCE.I 仅 nop | 无缓存/乱序，自修改代码只在共享存储 tb 生效 | 有缓存/流水线后不满足 fence 语义 | 流水线 + 缓存设计时实现 fence/fence.i |
| EC-GAP-12 | 无低功耗特性 | 无时钟门控/电源门控/低功耗状态；功耗未测 | 无法验证 0.3～0.5 W/核、1.5 W/集群目标 | 综合评估 + 门控策略（compute-cores §5 目标） |
| EC-GAP-13 | 无 QEMU 差分框架 | 仅有 Python RV64I ISS 与 riscv-tests 自检 | 隐藏状态/内存副作用难以自动发现 | 建 QEMU commit-trace/内存差分骨架（M1 计划） |
| EC-GAP-14 | 提交迹与停机语义简化 | `commit.valid` 恒 1；停机周期重复上报；`ecall/ebreak` 迹不可区分 | 差分工具需特判 halt 边界 | 差分协议明确停机/异常编码，或引入 retire 有效性 |
| EC-GAP-15 | 无形式化验证 | 无属性/断言证明 | 关键不变量仅靠测试 | 对 RF/x0、预约、halt、RVC 展开等加断言/形式化 |

---

## 九、演进路线

按依赖顺序（每一项重大架构变更需新 ADR/规格评审，不在本文件擅定）：

1. **译码合规收口**（短期）：补全 EC-GAP-07/08 的非法译码检查与 `!halt` 写门控；为 C/M/A 增加负面测试与 `tb_ecore.cpp`
   的 RVC 取指支持（或统一到字节粒度 tb）。
2. **流水线化**：按 compute-cores §5 目标探索 7～10 级顺序双发射（宏架构对齐 Sodor/双发射顺序核），定义取指/译码/
   发射/执行/访存/写回级间握手、停顿与前递；把组合除法和 A 扩展读改写拆为多周期执行单元。
3. **存储与总线**：异步 imem/dmem 演化为同步请求/响应与 TileLink/AXI（ADR 决策），加入 I$/D$（目标 32/32 KiB）、
   共享 L2（2 MiB/4 核）、MMU/TLB、PMP；接口对齐 comm-storage.md 的 NoC/一致性约定。
4. **特权架构与系统**：CSR、M/S/U、异常/陷阱、中断（APLIC/IMSIC 对齐 os-architecture §5）；满足 Linux SMP 启动前置；
   与 OS 规格的 cpuset/EAS/SCHED_DEADLINE 分区协同验证。
5. **浮点与向量**：F/D、RV64GCV 所需 V 扩展（架构 VLEN=256、执行宽度 128）与 C 浮点指令；
   与 X/P 的 ISA 兼容性按 ADR-0001 方案 A 对齐。
6. **低功耗与物理实现**：时钟门控/电源门控、综合评估、功耗/频率/面积（PPA）数据支撑 0.3～0.5 W/核与 1.5 W/集群目标。
7. **验证升级**：QEMU commit 迹差分、随机指令流、断言/形式化、性能 counters、系统级协同仿真（V1/V2 路径）。

---

## 十、需求追溯

对照 [`compute-cores.md`](compute-cores.md) §5.4/§5.5 目标（目标 vs 当前实现）：

| 目标项（compute-cores §5） | 目标值/等级 | 当前实现/状态 |
|---|---|---|
| ISA | RV64GCV（M） | **部分**：RV64IMAC（无 F/D/V、CSR/特权） |
| 应用 ISA 兼容 | 与 CPU-X/P 兼容（M） | 未验证（X/P 未实现；VLEN 统一方案未落地） |
| 微架构 | 双发射顺序执行（T） | 未实现：单发射单周期 |
| 主频 | 1.2～1.5 GHz（T） | 未实现/未综合，无时序数据 |
| 流水线 | 7～10 级（T） | 未实现：单周期 |
| 整数 ALU | 2 条（T） | 1 条组合 ALU |
| 浮点单元 | 1 条共享管线（M） | 未实现 |
| 架构 VLEN / 执行宽度 | 256 bit / 128 bit（M/T） | 未实现 |
| L1I/L1D | 32/32 KiB（T） | 未实现（同时无 Cache） |
| 共享 L2 | 2 MiB/4 核（T） | 未实现 |
| Cache 一致性 | 支持（M） | 未实现（单核无缓存） |
| 时钟门控 / Power Gating | 细粒度 / 支持（M/M） | 未实现 |
| 集群功耗 | 1.5 W 典型（T） | 未评估 |
| 单核典型功耗 | 0.3～0.5 W（测试目标） | 未评估 |
| 后续任务单位能耗 | ≤ CPU-P 的 60%（测试目标） | 未评估（CPU-P 未实现） |
| 四核 FP32/FP64 峰值 | 48 / 24 GFLOPS（测试目标） | 未实现（无 FP/V） |
| 轻量系统运行 | CPU-X/P 可进入低功耗（测试目标） | 未验证（无 OS/低功耗） |

当前阶段结论：E-Core **功能基线（RV64IMAC 单周期）已通过官方测试套件**，可作为后续流水线化与 SoC 集成的起点；
目标架构（§5）仍处设计/未实现状态，不得将本规格的验证结果表述为 M0 目标规格已完成或 M2 系统级通过。

---

## 十一、参考与修订记录

**参考**

- RISC-V Unprivileged ISA（RV64I/M/A/C）与 `docs/specs/compute-cores.md` §5、`docs/specs/os-architecture.md`、
  `docs/specs/xcore.md`（VLEN 方案 A）、`docs/adr/0001-xcore-x1plus.md`、`docs/adr/0003-ecore-stage0-single-cycle.md`、
  `docs/adr/0005-rv64ui-regression-env.md`、`docs/adr/0006-os-amp-architecture.md`。
- 代码注释规范：[`conventions.md`](../conventions.md)。

**修订记录**

| 日期 | 版本 | 变更 |
|---|---|---|
| 2026-12-21 | v0.1 | 首版：对应 Stage0～Stage3（RV64IMAC 单周期）实现状态；补齐接口/编码/指令细节/验证证据/差距与路线/需求追溯 |
