package hardware.cores.ecore

import chisel3._
import chisel3.util._

// ============================================================================
// E-Core（RoboRV-EC1）RTL —— Stage0～Stage3：单周期 RV64IMAC
// ----------------------------------------------------------------------------
// 已实现（回归证据见 docs/adr/0003、docs/specs/ecore.md）：
//   Stage0  RV64I 基础整数（单周期）
//   Stage1  RV64M 乘除（OP / OP-32，funct7=0x01）
//   Stage2  RV64A 原子（LR/SC + 9 种 AMO 的 .W/.D）
//   Stage3  RV64C 压缩指令（16 位就地展开为 32 位；无 F/D）
// 未实现（compute-cores §5 目标 RV64GCV 的差距）：
//   F/D、V、CSR/特权级/陷阱/中断、流水线、同步 SRAM/TileLink/AXI、Cache/TCM、
//   多核一致性与内存顺序模型、时钟/电源门控。详见 docs/specs/ecore.md。
//
// 微架构约定（单周期基线，非目标频率实现）：
//   * ECoreControl 为纯组合译码（解压后的 32 位指令 → 控制信号）；
//     ECoreDatapath 持有 PC、寄存器堆与 LR/SC 预约状态并完成执行/访存/写回；
//     两者通过 CtlToDatIo / DatToCtlIo 显式交互，接口对齐后续流水线寄存器边界。
//   * 存储模型为异步读（组合读出）：testbench 在每个周期低电平相驱动 imem/dmem
//     的 rdata；dmem 写由 testbench 在时钟上升沿前按 io.dmem.wen/addr/wdata/size 执行。
//     RTL 自身不存数据存储器，只输出访问请求。
//   * M 扩展乘除为单周期组合逻辑（除法为 Chisel `/` `%` 生成硬件除法器），仅服务功能
//     验证；真实频率/面积目标下需改为多周期迭代单元。
//   * A 扩展的"异步读旧值 → 组合算新值 → 同周期写回"依赖上述异步存储模型；流水化或
//     同步 SRAM 下必须拆成 load-modify-store 多周期或加前递。
//   * 非法指令/保留编码统一由控制通路置 halt：PC 冻结，commit 仍逐周期有效（由顶层
//     观察 halted）；不产生异常/陷阱（陷阱机制未实现）。
//   * 架构寄存器 x0 恒 0（读端显式 Mux 屏蔽，写端 rfWenEff 门控，不依赖 rf(0) 复位值）。
//   * aq/rl 位在当前顺序单周期模型中无额外语义，直接忽略。
//
// 相关文档：docs/specs/ecore.md、docs/adr/0003-ecore-stage0-single-cycle.md、
//           docs/adr/0005-rv64ui-regression-env.md、docs/conventions.md
// 验证入口：verification/verilator/ecore/（run.sh 定向迹差分；run_rvtests.sh 官方套件）
// ============================================================================

// 指令取指接口：地址输出 + 组合读出的 32 位原始指令（RVC 时低 16 位有效）
class IMemIO extends Bundle {
  val addr  = Output(UInt(64.W)) // 字节地址（2 字节对齐即可，RVC 允许 16 位对齐）
  val rdata = Input(UInt(32.W))  // 异步组合读：testbench 按 addr 给出的 32 位原始码
}

// 数据访存接口：单周期异步读 + 上升沿写模型
// 约定：
//   * size 编码 00=byte 01=half 10=word 11=double；
//   * 读数据 rdata 由 testbench 把目标字节移到 LSB 并零扩展（核内按 funct3 做符号扩展）；
//   * 非对齐访问由 testbench 的理想字节粒度存储吸收（RTL 未实现对齐检查/拆分）。
class DMemIO extends Bundle {
  val addr  = Output(UInt(64.W))
  val wdata = Output(UInt(64.W)) // 待写入原始值（AMO 为计算后的新值）
  val wen   = Output(Bool())     // 写使能：在时钟上升沿前生效
  val ren   = Output(Bool())     // 读使能（语义仅供 testbench/将来总线使用）
  val size  = Output(UInt(2.W))  // 00=byte 01=half 10=word 11=double
  val rdata = Input(UInt(64.W))  // 异步组合读
}

// 提交流水迹接口：每周期一条已执行指令，用于 ISS/QEMU 差分
// 约定：
//   * valid 恒为 1（停机周期的最后一条指令仍会提交；halted 标志另行输出）；
//   * RVC 指令：instr 上报零扩展的 16 位原始码（便于差分对齐），pc 为实际 2 字节对齐地址；
//   * 不写 rd 的指令：rd=0、wen=false、wdata=0；
//   * 写回值 wdata 为符号/零扩展后的 64 位结果（SC 为 0/1，AMO.LR 为旧值）。
class CommitIO extends Bundle {
  val valid = Output(Bool())
  val pc    = Output(UInt(64.W))
  val instr = Output(UInt(32.W))
  val rd    = Output(UInt(5.W))
  val wen   = Output(Bool())
  val wdata = Output(UInt(64.W))
}

// E-Core 顶层 IO：分离的取指/数据访存端口 + commit 迹 + halted 标志
class ECoreIO extends Bundle {
  val imem   = new IMemIO
  val dmem   = new DMemIO
  val commit = new CommitIO
  val halted = Output(Bool()) // ebreak / ecall / 非法指令停机（PC 冻结）
}

// ---- 控制/数据通路交互 Bundle（字段无方向，使用处再包 Input/Output）----
// 控制通路 → 数据通路：所有译码结果。编码为内部 ABI，修改必须同步 EConst 与规格 §4。
class CtlToDatIo extends Bundle {
  // nextPC 选择：0=顺序 pc+len（RVC 2 / 非 RVC 4）
  //                1=pc+imm（BRANCH taken / JAL）
  //                2=jalr（(rs1+imm) & ~1）
  val pcSel     = UInt(2.W)
  // ALU 第一操作数：0=rs1 1=pc（AUIPC/JALR 不用） 2=zero（LUI）
  val op1Sel    = UInt(2.W)
  // ALU 第二操作数：0=rs2 1=imm
  val op2Sel    = UInt(1.W)
  // ALU 功能码（见 EConst.ALU_*；Stage0 为 0..14，Stage1 扩到 15..27）
  val aluFun    = UInt(5.W)
  // 写回源选择：0=aluOut 1=loadData 2=pc+len（JAL/JALR 链接） 3=scResult（SC 成功 0/失败 1）
  val wbSel     = UInt(2.W)
  val rfWen     = Bool()         // 寄存器堆写使能（rd=x0 时数据通路再门控）
  val memRen    = Bool()         // 读内存请求（与 wbSel=1 配合）
  val memWen    = Bool()         // 写内存请求（STORE/AMO/SC；SC 失败由数据通路门控）
  val memSize   = UInt(2.W)      // 访存宽度：00=byte 01=half 10=word 11=double
  val immSel    = UInt(3.W)      // 立即数格式选择（见 EConst.IMM_*）
  val halt      = Bool()         // 非法/停机指令：PC 不再推进
  // A 扩展（Stage2）：0=无 1=AMO 2=LR 3=SC；amoFun 为指令 funct5
  val amoKind   = UInt(2.W)
  val amoFun    = UInt(5.W)
}

// 数据通路 → 控制通路：译码所需数据（指令已完成 RVC 解压）+ 分支比较结果
class DatToCtlIo extends Bundle {
  val inst  = UInt(32.W) // 32 位规范指令（RVC 已展开）
  val brEq  = Bool()     // rs1 == rs2
  val brLt  = Bool()     // rs1 < rs2（有符号）
  val brLtu = Bool()     // rs1 < rs2（无符号）
}

// 内部常量：ALU 功能码 / 立即数格式码。
// 注意：这些数值只在本核 Control↔Datapath 之间约定，不对外暴露；改动需同步规格文档。
private object EConst {
  // ALU 操作编码（Stage0，0..14）
  val ALU_ADD  = 0.U(5.W);  val ALU_SUB  = 1.U(5.W)
  val ALU_SLL  = 2.U(5.W);  val ALU_SLT  = 3.U(5.W)
  val ALU_SLTU = 4.U(5.W);  val ALU_XOR  = 5.U(5.W)
  val ALU_SRL  = 6.U(5.W);  val ALU_SRA  = 7.U(5.W)
  val ALU_OR   = 8.U(5.W);  val ALU_AND  = 9.U(5.W)
  val ALU_ADDW = 10.U(5.W); val ALU_SUBW = 11.U(5.W)
  val ALU_SLLW = 12.U(5.W); val ALU_SRLW = 13.U(5.W)
  val ALU_SRAW = 14.U(5.W)
  // M 扩展（Stage1，15..27）：64 位乘除、乘高、W 变体
  val ALU_MUL    = 15.U(5.W); val ALU_MULH   = 16.U(5.W)
  val ALU_MULHSU = 17.U(5.W); val ALU_MULHU  = 18.U(5.W)
  val ALU_DIV    = 19.U(5.W); val ALU_DIVU   = 20.U(5.W)
  val ALU_REM    = 21.U(5.W); val ALU_REMU   = 22.U(5.W)
  val ALU_MULW   = 23.U(5.W); val ALU_DIVW   = 24.U(5.W)
  val ALU_DIVUW  = 25.U(5.W); val ALU_REMW   = 26.U(5.W)
  val ALU_REMUW  = 27.U(5.W)
  // 立即数选择（3 bit，0..7）
  val IMM_I = 0.U(3.W); val IMM_S = 1.U(3.W); val IMM_B = 2.U(3.W)
  val IMM_U = 3.U(3.W); val IMM_J = 4.U(3.W); val IMM_SH = 5.U(3.W)
  val IMM_SH32 = 6.U(3.W) // RV64 32 位移位量（5 bit，来自 inst[24:20]）
  val IMM_ZERO = 7.U(3.W) // 常数 0（A 扩展地址=rs1，无偏移）
}

// ---- 控制通路：纯组合译码 ----
// 输入为已完成 RVC 展开的 32 位指令与分支比较结果；输出默认值即"无副作用"NOP 倾向，
// 各 opcode 分支只覆盖所需控制信号。任何未识别 opcode/保留编码最终置 halt。
class ECoreControl extends Module {
  import EConst._
  val io = IO(new Bundle {
    val fromDat = Input(new DatToCtlIo)
    val toDat   = Output(new CtlToDatIo)
  })
  val inst   = io.fromDat.inst
  val opcode = inst(6, 0)
  val funct3 = inst(14, 12)
  val funct7 = inst(31, 25)
  val c      = io.toDat

  // 默认值（NOP 倾向）：全部控制信号先置中性值，各分支按需覆盖
  c.pcSel   := 0.U
  c.op1Sel  := 0.U
  c.op2Sel  := 0.U
  c.aluFun  := ALU_ADD
  c.wbSel   := 0.U
  c.rfWen   := false.B
  c.memRen  := false.B
  c.memWen  := false.B
  c.memSize := 0.U
  c.immSel  := IMM_I
  c.halt    := false.B
  c.amoKind := 0.U
  c.amoFun  := 0.U

  // ALU 功能译码：sub 位对寄存器操作取 funct7[5]，对立即数移位取 inst[30]
  // （OP-IMM-32 的 SRAIW 用 inst[30]；寄存器 OP 的 SUB/SRA 用 funct7[5]）。
  // isW=true 时把基础运算映射到对应的 W 变体（结果在数据通路 sext32）。
  def aluDec(isImm: Bool, isW: Bool): UInt = {
    val sub = Mux(isImm, inst(30), funct7(5))
    val base = MuxLookup(funct3, ALU_ADD)(Seq(
      0.U -> Mux(sub === 1.U && !isImm, ALU_SUB, ALU_ADD),
      1.U -> ALU_SLL,
      2.U -> ALU_SLT,
      3.U -> ALU_SLTU,
      4.U -> ALU_XOR,
      5.U -> Mux(sub === 1.U, ALU_SRA, ALU_SRL),
      6.U -> ALU_OR,
      7.U -> ALU_AND))
    val wmap = MuxLookup(base, base)(Seq(
      ALU_ADD -> ALU_ADDW, ALU_SUB -> ALU_SUBW, ALU_SLL -> ALU_SLLW,
      ALU_SRL -> ALU_SRLW, ALU_SRA -> ALU_SRAW))
    Mux(isW, wmap, base)
  }

  // 主 opcode 译码：每个分支只覆盖必要控制信号
  // 注意：并非所有非法子编码都被拦截（例如 LOAD/STORE 的 funct3=4..7、JALR 的 funct3
  // 未检查），这是当前实现的已知差距，记于 docs/specs/ecore.md §8，不要据此宣称完整合规。
  switch(opcode) {
    is("h37".U) { // LUI：rd = immU（op1=zero, op2=imm）
      c.op1Sel := 2.U; c.op2Sel := 1.U; c.immSel := IMM_U
      c.aluFun := ALU_ADD; c.wbSel := 0.U; c.rfWen := true.B
    }
    is("h17".U) { // AUIPC：rd = pc + immU
      c.op1Sel := 1.U; c.op2Sel := 1.U; c.immSel := IMM_U
      c.aluFun := ALU_ADD; c.wbSel := 0.U; c.rfWen := true.B
    }
    is("h6f".U) { // JAL：链接值 = pc+len（wbSel=2），目标 = pc+immJ
      c.pcSel := 1.U; c.immSel := IMM_J; c.wbSel := 2.U; c.rfWen := true.B
    }
    is("h67".U) { // JALR：目标 = (rs1+immI)&~1；链接值 = pc+len（RVC 指令链接 pc+2）
      c.pcSel := 2.U; c.op2Sel := 1.U; c.immSel := IMM_I
      c.aluFun := ALU_ADD; c.wbSel := 2.U; c.rfWen := true.B
    }
    is("h63".U) { // BRANCH：比较结果来自数据通路（brEq/brLt/brLtu），taken 时 pcSel=1
      c.immSel := IMM_B
      val taken = MuxLookup(funct3, false.B)(Seq(
        0.U -> io.fromDat.brEq,
        1.U -> !io.fromDat.brEq,
        4.U -> io.fromDat.brLt,
        5.U -> !io.fromDat.brLt,
        6.U -> io.fromDat.brLtu,
        7.U -> !io.fromDat.brLtu))
      c.pcSel := Mux(taken, 1.U, 0.U)
    }
    is("h03".U) { // LOAD：地址 = rs1+immI，宽度由 funct3[1:0] 决定，数据通路做符号/零扩展
      c.op2Sel := 1.U; c.immSel := IMM_I
      c.aluFun := ALU_ADD; c.wbSel := 1.U; c.rfWen := true.B
      c.memRen := true.B; c.memSize := funct3(1, 0)
    }
    is("h23".U) { // STORE：地址 = rs1+immS，写数据 = rs2
      c.op2Sel := 1.U; c.immSel := IMM_S
      c.aluFun := ALU_ADD; c.memWen := true.B; c.memSize := funct3(1, 0)
    }
    is("h13".U) { // OP-IMM：移位用 6 位 shamt（RV64），其余用 immI
      c.op2Sel := 1.U; c.wbSel := 0.U; c.rfWen := true.B
      c.immSel := Mux(funct3 === 1.U || funct3 === 5.U, IMM_SH, IMM_I)
      c.aluFun := aluDec(isImm = true.B, isW = false.B)
    }
    is("h33".U) { // OP：funct7=0x01 走 M 扩展，否则走基础 ALU
      c.wbSel := 0.U; c.rfWen := true.B
      when(funct7 === "h01".U) { // M 扩展（Stage1）
        c.aluFun := MuxLookup(funct3, ALU_MUL)(Seq(
          0.U -> ALU_MUL, 1.U -> ALU_MULH, 2.U -> ALU_MULHSU, 3.U -> ALU_MULHU,
          4.U -> ALU_DIV, 5.U -> ALU_DIVU, 6.U -> ALU_REM, 7.U -> ALU_REMU))
      }.otherwise {
        c.aluFun := aluDec(isImm = false.B, isW = false.B)
      }
    }
    is("h1b".U) { // OP-IMM-32：shamt=inst[24:20]（5 位），其余 immI
      c.op2Sel := 1.U; c.wbSel := 0.U; c.rfWen := true.B
      c.immSel := Mux(funct3 === 1.U || funct3 === 5.U, IMM_SH32, IMM_I)
      c.aluFun := aluDec(isImm = true.B, isW = true.B)
    }
    is("h3b".U) { // OP-32：funct7=0x01 为 M 扩展的 W 变体
      c.wbSel := 0.U; c.rfWen := true.B
      when(funct7 === "h01".U) { // M 扩展（Stage1）
        // OP-32 funct3=1/2/3（MULH* 等）在 RV64M 无定义：非法指令停机
        c.aluFun := MuxLookup(funct3, ALU_ADD)(Seq(
          0.U -> ALU_MULW, 4.U -> ALU_DIVW, 5.U -> ALU_DIVUW,
          6.U -> ALU_REMW, 7.U -> ALU_REMUW))
        c.halt := !(funct3 === 0.U || funct3 === 4.U || funct3 === 5.U ||
                    funct3 === 6.U || funct3 === 7.U)
      }.otherwise {
        c.aluFun := aluDec(isImm = false.B, isW = true.B)
      }
    }
    is("h2f".U) { // AMO / LR / SC（A 扩展，Stage2）
      // 合法形式：funct3=2 (.W) / 3 (.D)；funct5=LR(0x02)/SC(0x03)/9 种 AMO。
      // 地址 = rs1（无偏移）：op1=rs1, op2=imm 0（IMM_ZERO）。
      // aq/rl 位（inst[26:25]）在单周期顺序模型中忽略；非法 funct5/funct3 → halt。
      val funct5 = inst(31, 27)
      val f3Ok = funct3 === 2.U || funct3 === 3.U
      val isLr = funct5 === "h02".U
      val isSc = funct5 === "h03".U
      val isAmo = Seq("h00", "h01", "h04", "h08", "h0c", "h10", "h14", "h18", "h1c")
        .map(_.U(5.W) === funct5).reduce(_ || _)
      c.op1Sel := 0.U; c.op2Sel := 1.U; c.immSel := IMM_ZERO
      c.aluFun := ALU_ADD; c.memSize := funct3(1, 0)
      c.rfWen := true.B; c.memRen := true.B; c.amoFun := funct5
      when(isLr) {
        c.amoKind := 2.U; c.wbSel := 1.U
      }.elsewhen(isSc) {
        c.amoKind := 3.U; c.wbSel := 3.U; c.memWen := true.B
      }.elsewhen(isAmo) {
        c.amoKind := 1.U; c.wbSel := 1.U; c.memWen := true.B
      }.otherwise {
        c.halt := true.B
      }
      when(!f3Ok) { c.halt := true.B }
    }
    is("h73".U) { // SYSTEM：ebreak/ecall 停机（Stage0；无 CSR/特权级实现）
      c.halt := true.B
    }
    is("h0f".U) { // FENCE：nop（单周期无缓存/乱序；fence.i 依赖共享存储 testbench）
    }
  }

  // 非法 opcode 停机，避免跑飞；legalOp 必须与上面 switch 分支保持同步
  val legalOp = Seq("h37", "h17", "h6f", "h67", "h63", "h03", "h23",
    "h13", "h33", "h1b", "h3b", "h73", "h0f", "h2f")
    .map(_.U(7.W) === opcode).reduce(_ || _)
  when(!legalOp) { c.halt := true.B }
}

// ---- RVC 解压（Stage3）：把 16 位压缩指令展开为等价 32 位指令 ----
// 输入 x：imem.rdata 低 16 位（调用方保证 x(1,0) =/= 3）；输出：32 位规范指令。
// 仅实现 RV64C（无 F/D）：
//   * C.FLD/FSD/FLDSP/FSDSP 以及保留编码映射为非法 opcode 0x1F（控制通路不认识 → halt）；
//   * RV64C 无 C.JAL，该槽位按规范解为 C.ADDIW（见 Quadrant1 is(1)）；
//   * C.JR/C.MV/C.JALR/C.ADD/C.EBREAK 由 rd/rs2 是否为零区分；
//   * 立即数拼接严格按 RVC 规范位段（参考 rocket-chip RVC.scala 的 RV64xLen 逻辑，
//     仅参考不引入依赖）。
// 注意：解压输出必须是合法 32 位指令或 0x1F；除 0x1F 外不依赖控制通路的额外校验。
private object RvcDecompress {
  def apply(x: UInt): UInt = {
    val rd = x(11, 7)                       // 全寄存器索引（5 bit）
    val rs2 = x(6, 2)                       // 全寄存器索引（5 bit）
    val rs1p = Cat(1.U(2.W), x(9, 7))       // x8..x15（压缩 3 bit 索引）
    val rs2p = Cat(1.U(2.W), x(4, 2))       // x8..x15
    // ---- 各类立即数拼装 ----
    val addi4spnImm = Cat(x(10, 7), x(12, 11), x(5), x(6), 0.U(2.W))
    val lwImm   = Cat(x(5), x(12, 10), x(6), 0.U(2.W))
    val ldImm   = Cat(x(6, 5), x(12, 10), 0.U(3.W))
    val lwspImm = Cat(x(3, 2), x(12), x(6, 4), 0.U(2.W))
    val ldspImm = Cat(x(4, 2), x(12), x(6, 5), 0.U(3.W))
    val swspImm = Cat(x(8, 7), x(12, 9), 0.U(2.W))
    val sdspImm = Cat(x(9, 7), x(12, 10), 0.U(3.W))
    val luiImm  = Cat(Fill(15, x(12)), x(6, 2), 0.U(12.W))
    val addi16spImm = Cat(Fill(3, x(12)), x(4, 3), x(5), x(2), x(6), 0.U(4.W))
    val addiImm = Cat(Fill(7, x(12)), x(6, 2))
    val jImm = Cat(Fill(10, x(12)), x(8), x(10, 9), x(6), x(7), x(2), x(11), x(5, 3), 0.U(1.W))
    val bImm = Cat(Fill(5, x(12)), x(6, 5), x(2), x(11, 10), x(4, 3), 0.U(1.W))
    val shamt = Cat(x(12), x(6, 2))         // C.SRLI/SRAI/ANDI 与 C.SLLI 的 6 位 shamt
    val x0 = 0.U(5.W); val ra = 1.U(5.W); val sp = 2.U(5.W)
    val ill = "h1F".U(32.W) // 非法 opcode：控制通路不识别 → halt

    // 默认 0（全 0 是非法指令）；各合法分支覆盖 out
    val out = WireDefault(0.U(32.W))
    switch(x(1, 0)) {
      is(0.U) { // Quadrant 0：C.ADDI4SPN / 访存 / 栈指针立即数
        switch(x(15, 13)) {
          is(0.U) { // C.ADDI4SPN（nzuimm=0 非法）
            val opc = Mux(x(12, 5).orR, "h13".U(7.W), "h1F".U(7.W))
            out := Cat(addi4spnImm, sp, 0.U(3.W), rs2p, opc)
          }
          is(1.U) { out := ill } // C.FLD（无 D 扩展）
          is(2.U) { out := Cat(lwImm, rs1p, 2.U(3.W), rs2p, "h03".U(7.W)) } // C.LW
          is(3.U) { out := Cat(ldImm, rs1p, 3.U(3.W), rs2p, "h03".U(7.W)) } // C.LD
          is(5.U) { out := ill } // C.FSD（无 D 扩展）
          is(6.U) { // C.SW：S 型 imm 位段重排（高位在 lwImm[7:5]，低位在 lwImm[4:0]）
            val hi = Cat(0.U(5.W), lwImm(6, 5))
            out := Cat(hi, rs2p, rs1p, 2.U(3.W), lwImm(4, 0), "h23".U(7.W))
          }
          is(7.U) { // C.SD
            val hi = Cat(0.U(4.W), ldImm(7, 5))
            out := Cat(hi, rs2p, rs1p, 3.U(3.W), ldImm(4, 0), "h23".U(7.W))
          }
          is(4.U) { out := ill } // 保留编码
        }
      }
      is(1.U) { // Quadrant 1：算术/立即数/控制流
        switch(x(15, 13)) {
          is(0.U) { // C.ADDI / C.NOP
            out := Cat(addiImm, rd, 0.U(3.W), rd, "h13".U(7.W))
          }
          is(1.U) { // C.ADDIW（rd=0 非法；RV64C 无 C.JAL，此槽位即 C.ADDIW）
            val opc = Mux(rd.orR, "h1B".U(7.W), "h1F".U(7.W))
            out := Cat(addiImm, rd, 0.U(3.W), rd, opc)
          }
          is(2.U) { // C.LI
            out := Cat(addiImm, x0, 0.U(3.W), rd, "h13".U(7.W))
          }
          is(3.U) { // C.ADDI16SP（rd=2/0）或 C.LUI
            val nz = x(12) || x(6, 2).orR
            val isSp = rd === 0.U || rd === sp
            val me = Cat(luiImm(31, 12), rd, Mux(nz, "h37".U(7.W), "h1F".U(7.W)))
            val addiSp = Cat(addi16spImm, rd, 0.U(3.W), rd, Mux(nz, "h13".U(7.W), "h1F".U(7.W)))
            out := Mux(isSp, addiSp, me)
          }
          is(4.U) { // C.SRLI / C.SRAI / C.ANDI / 寄存器运算
            switch(x(11, 10)) {
              is(0.U) { out := Cat(shamt, rs1p, 5.U(3.W), rs1p, "h13".U(7.W)) } // C.SRLI
              is(1.U) { out := (Cat(shamt, rs1p, 5.U(3.W), rs1p, "h13".U(7.W)).pad(32) | "h40000000".U(32.W)) } // C.SRAI（置 funct7[5]）
              is(2.U) { out := Cat(addiImm, rs1p, 7.U(3.W), rs1p, "h13".U(7.W)) } // C.ANDI
              is(3.U) { // C.SUB / XOR / OR / AND / SUBW / ADDW
                // idx = {x12, x6, x5} 选择运算：{0,1,2,3}=SUB/XOR/OR/AND，{4,5}=SUBW/ADDW；
                // x12=1 选择 OP-32（0x3B），x(6,5)==0 置 funct7[5] 表示减法；
                // x12=1 且 x6=1（idx 6/7）为 C.SLLW/SRLW 保留编码 → 非法。
                val idx = Cat(x(12), x(6, 5))
                val funct = MuxLookup(idx, 0.U(3.W))(Seq(
                  1.U -> 4.U(3.W), 2.U -> 6.U(3.W), 3.U -> 7.U(3.W),
                  4.U -> 0.U(3.W), 5.U -> 0.U(3.W), 6.U -> 2.U(3.W), 7.U -> 3.U(3.W)))
                val sub = Mux(x(6, 5) === 0.U, "h40000000".U(32.W), 0.U(32.W))
                val opc = Mux(x(12), "h3B".U(7.W), "h33".U(7.W))
                val rtype = Cat(rs2p, rs1p, funct, rs1p, opc).pad(32) | sub
                out := Mux(x(12) && x(6), ill, rtype) // C.SLLW/SRLW 保留编码
              }
            }
          }
          is(5.U) { // C.J
            out := Cat(jImm(20), jImm(10, 1), jImm(11), jImm(19, 12), x0, "h6F".U(7.W))
          }
          is(6.U) { // C.BEQZ
            out := Cat(bImm(12), bImm(10, 5), x0, rs1p, 0.U(3.W), bImm(4, 1), bImm(11), "h63".U(7.W))
          }
          is(7.U) { // C.BNEZ
            out := Cat(bImm(12), bImm(10, 5), x0, rs1p, 1.U(3.W), bImm(4, 1), bImm(11), "h63".U(7.W))
          }
        }
      }
      is(2.U) { // Quadrant 2：栈/寄存器访存、跳转/算术
        val loadOpc = Mux(rd.orR, "h03".U(7.W), "h1F".U(7.W))
        switch(x(15, 13)) {
          is(0.U) { // C.SLLI
            out := Cat(shamt, rd, 1.U(3.W), rd, "h13".U(7.W))
          }
          is(1.U) { out := ill } // C.FLDSP（无 D 扩展）
          is(2.U) { // C.LWSP（rd=0 非法）
            out := Cat(lwspImm, sp, 2.U(3.W), rd, loadOpc)
          }
          is(3.U) { // C.LDSP（rd=0 非法）
            out := Cat(ldspImm, sp, 3.U(3.W), rd, loadOpc)
          }
          is(4.U) { // C.JR / C.MV / C.EBREAK / C.JALR / C.ADD
            // x12=0：rs2!=0 → C.MV；rs2==0 且 rd!=0 → C.JR；rs2==0 且 rd==0 → 保留（非法）
            // x12=1：rs2!=0 → C.ADD；rs2==0 且 rd!=0 → C.JALR（链接 ra）；rs2==0 且 rd==0 → C.EBREAK
            val mv = Cat(rs2, x0, 0.U(3.W), rd, "h33".U(7.W))
            val add = Cat(rs2, rd, 0.U(3.W), rd, "h33".U(7.W))
            val jr = Cat(rs2, rd, 0.U(3.W), x0, "h67".U(7.W))
            val jrMv = Mux(rs2.orR, mv, Mux(rd.orR, jr, ill))
            val jalr = Cat(rs2, rd, 0.U(3.W), ra, "h67".U(7.W))
            val jalrAdd = Mux(rs2.orR, add, Mux(rd.orR, jalr, "h00100073".U(32.W))) // EBREAK
            out := Mux(x(12), jalrAdd, jrMv)
          }
          is(5.U) { out := ill } // C.FSDSP（无 D 扩展）
          is(6.U) { // C.SWSP
            val hi = Cat(0.U(4.W), swspImm(7, 5))
            out := Cat(hi, rs2, sp, 2.U(3.W), swspImm(4, 0), "h23".U(7.W))
          }
          is(7.U) { // C.SDSP
            val hi = Cat(0.U(3.W), sdspImm(8, 5))
            out := Cat(hi, rs2, sp, 3.U(3.W), sdspImm(4, 0), "h23".U(7.W))
          }
        }
      }
      is(3.U) { out := x } // 非压缩象限 3（32 位指令）不应进入解压器，直接透传
    }
    out
  }
}

// ---- 数据通路：PC / 寄存器堆 / ALU / 立即数 / 访存 / 写回 ----
// 单周期数据流（每周期一个时钟上升沿更新 PC/RF/预约状态）：
//   异步 imem 读 → 判 RVC 并解压 → 读寄存器堆 → 立即数/ALU/M/A 计算
//   → 异步 dmem 读 → 装载扩展/AMO 旧值/SC 判定 → 组合 nextPC、写回值、commit 输出
//   → testbench 在上升沿前写 dmem；上升沿更新 PC/RF/预约状态。
class ECoreDatapath(resetVector: BigInt) extends Module {
  import EConst._
  val io = IO(new Bundle {
    val fromCtl = Input(new CtlToDatIo)
    val toCtl   = Output(new DatToCtlIo)
    val imem    = new IMemIO
    val dmem    = new DMemIO
    val commit  = new CommitIO
    val halted  = Output(Bool())
  })
  val c = io.fromCtl

  // PC 与寄存器堆（32×64；x0 的读/写均在逻辑上屏蔽，rf(0) 复位为 0 仅作双保险）
  val pc = RegInit(resetVector.U(64.W))
  val rf = RegInit(VecInit(Seq.fill(32)(0.U(64.W))))

  // ---- 取指与 RVC 解压 ----
  // rawInst 为 imem 原始 32 位；isRvc 判低两位是否为 3（RVC 为 0/1/2 象限）。
  // inst 统一解压为 32 位供控制通路译码；commit.instr 对 RVC 保留 16 位原始码。
  io.imem.addr := pc
  val rawInst = io.imem.rdata
  val isRvc   = rawInst(1, 0) =/= 3.U
  val inst    = Mux(isRvc, RvcDecompress(rawInst), rawInst)
  io.toCtl.inst := inst

  // 寄存器索引与读端口（rs=x0 强制读 0，避免依赖复位值/写抑制的交互）
  val rs1Addr = inst(19, 15)
  val rs2Addr = inst(24, 20)
  val rdAddr  = inst(11, 7)
  val funct3  = inst(14, 12)
  val rs1Data = Mux(rs1Addr === 0.U, 0.U(64.W), rf(rs1Addr))
  val rs2Data = Mux(rs2Addr === 0.U, 0.U(64.W), rf(rs2Addr))

  // 分支比较（送控制通路决定 pcSel；有符号/无符号并行算）
  io.toCtl.brEq  := rs1Data === rs2Data
  io.toCtl.brLt  := rs1Data.asSInt < rs2Data.asSInt
  io.toCtl.brLtu := rs1Data < rs2Data

  // 立即数生成（全部 64 位；I/S/B/U/J 符号位均取 inst(31)）
  // immSh/immSh32：移位量零扩展（6 bit / 5 bit）；IMM_ZERO 供 A 扩展地址计算。
  val immI   = Cat(Fill(52, inst(31)), inst(31, 20))
  val immS   = Cat(Fill(52, inst(31)), inst(31, 25), inst(11, 7))
  val immB   = Cat(Fill(51, inst(31)), inst(31), inst(7), inst(30, 25), inst(11, 8), 0.U(1.W))
  val immU   = Cat(Fill(32, inst(31)), inst(31, 12), 0.U(12.W))
  val immJ   = Cat(Fill(43, inst(31)), inst(31), inst(19, 12), inst(20), inst(30, 21), 0.U(1.W))
  val immSh  = Cat(0.U(58.W), inst(25, 20))
  val immSh32 = Cat(0.U(59.W), inst(24, 20))
  val imm = MuxLookup(c.immSel, immI)(Seq(
    IMM_I -> immI, IMM_S -> immS, IMM_B -> immB, IMM_U -> immU,
    IMM_J -> immJ, IMM_SH -> immSh, IMM_SH32 -> immSh32, IMM_ZERO -> 0.U(64.W)))

  // ALU 操作数选择：op1 ∈ {rs1, pc, 0}；op2 ∈ {rs2, imm}
  val op1 = MuxLookup(c.op1Sel, rs1Data)(Seq(0.U -> rs1Data, 1.U -> pc, 2.U -> 0.U(64.W)))
  val op2 = Mux(c.op2Sel === 0.U, rs2Data, imm)

  // ---- ALU 与 M 扩展 ----
  // sext32：取低 32 位再符号扩展；必须先截低 32 位，因 W 运算中间结果可能宽于 32 位
  // （如 op1(31,0) << shamtW 可达 63 位，直接符号扩展会错位）。
  def sext32(x: UInt): UInt = Cat(Fill(32, x(31)), x(31, 0))
  val shamt  = op2(5, 0)  // RV64 移位量低 6 位
  val shamtW = op2(4, 0)  // RV64 W 变体移位量低 5 位
  val aluOut = WireDefault(0.U(64.W))

  // M 扩展（Stage1）组合乘除：操作数经消毒后再送除法器，规避除零/溢出的未定义行为
  // 乘法：全积按位宽切片；mulhsu = 64-bit 有符号 × 65-bit 非负（op2 高位补 0）。
  val prodUU = op1 * op2                              // 128 bit
  val prodSS = op1.asSInt * op2.asSInt
  val prodSU = op1.asSInt * Cat(0.U(1.W), op2).asSInt // 64-bit 有符号 × 65-bit 正数
  val prod32 = op1(31, 0) * op2(31, 0)

  // 有符号 64 位除法：RISC-V 规定除零 → 商全 1、余数=被除数；INT_MIN / -1 → 商=INT_MIN、余数=0。
  // 这里先检测并消毒分母（1），再在结果端 Mux 选择规范值，避免除零/溢出直达 Verilator C++。
  val minS64  = "h8000000000000000".U(64.W)
  val neg1_64 = "hFFFFFFFFFFFFFFFF".U(64.W)
  val divZero64 = op2 === 0.U
  val ovf64 = (op1 === minS64) && (op2 === neg1_64)
  val divDen64 = Mux(divZero64 || ovf64, 1.U(64.W), op2)
  val divS64Q = Mux(divZero64, neg1_64, (op1.asSInt / divDen64.asSInt).asUInt)
  val remS64R = Mux(divZero64, op1, (op1.asSInt % divDen64.asSInt).asUInt)
  val divU64Q = Mux(divZero64, neg1_64, op1 / Mux(divZero64, 1.U(64.W), op2))
  val remU64R = Mux(divZero64, op1, op1 % Mux(divZero64, 1.U(64.W), op2))

  // 32 位除法（W 变体）：同样的消毒与规范结果；结果在写回前 sext32。
  val minS32  = "h80000000".U(32.W)
  val neg1_32 = "hFFFFFFFF".U(32.W)
  val a32 = op1(31, 0)
  val b32 = op2(31, 0)
  val divZero32 = b32 === 0.U
  val ovf32 = (a32 === minS32) && (b32 === neg1_32)
  val divDen32 = Mux(divZero32 || ovf32, 1.U(32.W), b32)
  val divS32Q = Mux(divZero32, neg1_32, (a32.asSInt / divDen32.asSInt).asUInt)
  val remS32R = Mux(divZero32, a32, (a32.asSInt % divDen32.asSInt).asUInt)
  val divU32Q = Mux(divZero32, neg1_32, a32 / Mux(divZero32, 1.U(32.W), b32))
  val remU32R = Mux(divZero32, a32, a32 % Mux(divZero32, 1.U(32.W), b32))

  // ALU 功能选择：基础/W 变体结果为 64 位；M 变体按上表语义切片或 sext32
  switch(c.aluFun) {
    is(ALU_ADD)  { aluOut := op1 + op2 }
    is(ALU_SUB)  { aluOut := op1 - op2 }
    is(ALU_SLL)  { aluOut := op1 << shamt }
    is(ALU_SLT)  { aluOut := (op1.asSInt < op2.asSInt).asUInt }
    is(ALU_SLTU) { aluOut := (op1 < op2).asUInt }
    is(ALU_XOR)  { aluOut := op1 ^ op2 }
    is(ALU_SRL)  { aluOut := op1 >> shamt }
    is(ALU_SRA)  { aluOut := (op1.asSInt >> shamt).asUInt }
    is(ALU_OR)   { aluOut := op1 | op2 }
    is(ALU_AND)  { aluOut := op1 & op2 }
    is(ALU_ADDW) { aluOut := sext32(op1(31, 0) + op2(31, 0)) }
    is(ALU_SUBW) { aluOut := sext32(op1(31, 0) - op2(31, 0)) }
    is(ALU_SLLW) { aluOut := sext32(op1(31, 0) << shamtW) }
    is(ALU_SRLW) { aluOut := sext32(op1(31, 0) >> shamtW) }
    is(ALU_SRAW) { aluOut := sext32((op1(31, 0).asSInt >> shamtW).asUInt) }
    is(ALU_MUL)    { aluOut := prodUU(63, 0) }
    is(ALU_MULH)   { aluOut := prodSS.asUInt(127, 64) }
    is(ALU_MULHSU) { aluOut := prodSU.asUInt(127, 64) }
    is(ALU_MULHU)  { aluOut := prodUU(127, 64) }
    is(ALU_DIV)    { aluOut := divS64Q }
    is(ALU_DIVU)   { aluOut := divU64Q }
    is(ALU_REM)    { aluOut := remS64R }
    is(ALU_REMU)   { aluOut := remU64R }
    is(ALU_MULW)   { aluOut := sext32(prod32(31, 0)) }
    is(ALU_DIVW)   { aluOut := sext32(divS32Q) }
    is(ALU_DIVUW)  { aluOut := sext32(divU32Q) }
    is(ALU_REMW)   { aluOut := sext32(remS32R) }
    is(ALU_REMUW)  { aluOut := sext32(remU32R) }
  }

  // ---- 下一 PC ----
  // 顺序步进按指令长度：RVC=2 字节，非 RVC=4 字节；JAL/JALR 链接值也使用 pc+len。
  // JALR 目标按规范清最低位（(rs1+imm)&~1）。halt 时 PC 冻结。
  val pcPlusNext = pc + Mux(isRvc, 2.U(64.W), 4.U(64.W))
  val pcTarget = pc + imm
  val jalrTarget = aluOut & (~1.U(64.W))
  val nextPC = MuxLookup(c.pcSel, pcPlusNext)(Seq(
    0.U -> pcPlusNext, 1.U -> pcTarget, 2.U -> jalrTarget))
  when(!c.halt) { pc := nextPC }

  // ---- 访存公共部分 ----
  // 地址统一为 ALU 结果（LOAD/STORE = rs1+imm；AMO/LR/SC = rs1+0）。
  // 内存写（wdata/wen）在下方 A 扩展逻辑中统一生成；读为异步组合读。
  io.dmem.addr  := aluOut
  io.dmem.ren   := c.memRen
  io.dmem.size  := c.memSize

  // ---- 装载符号/零扩展 ----
  // 约定：dmem.rdata 已把目标字节移到 LSB 并零扩展（testbench 契约），核内按 funct3 扩展。
  // funct3 编码：0=LB 1=LH 2=LW 3=LD 4=LBU 5=LHU 6=LWU；其他值（7）走默认 loadRaw。
  val loadRaw = io.dmem.rdata
  val loadData = MuxLookup(funct3, loadRaw)(Seq(
    0.U -> Cat(Fill(56, loadRaw(7)), loadRaw(7, 0)),    // lb
    1.U -> Cat(Fill(48, loadRaw(15)), loadRaw(15, 0)),  // lh
    2.U -> Cat(Fill(32, loadRaw(31)), loadRaw(31, 0)),  // lw
    3.U -> loadRaw,                                     // ld
    4.U -> Cat(0.U(56.W), loadRaw(7, 0)),               // lbu
    5.U -> Cat(0.U(48.W), loadRaw(15, 0)),              // lhu
    6.U -> Cat(0.U(32.W), loadRaw(31, 0))))             // lwu

  // ---- A 扩展（Stage2）：AMO / LR / SC ----
  // 单周期完成读改写：异步读旧值（loadRaw）→ 组合算新值 → 同周期驱动 dmem.wen/wdata，
  // 由 testbench 在上升沿前写入内存。流水化/同步 SRAM 时必须拆为多周期或加前递。
  //
  // 预约模型（仅单核）：
  //   * LR 建立预约并记录 8 字节对齐地址（resvAddr = addr & ~7），写 rd=旧值；
  //   * SC 仅当预约有效且地址命中同一 8 字节粒时成功：写内存并 rd=0；
  //     否则不写内存并 rd=1；任何 SC 或实际内存写都会清除预约；
  //   * 多核一致性监听/失效不在本阶段范围（后续 SoC 集成）。
  // AMO .W 变体按 32 位视图计算（符号/零扩展后运算，写内存低 32 位）；.D 为 64 位。
  val resvValid = RegInit(false.B)
  val resvAddr  = RegInit(0.U(64.W))
  val isAmo     = c.amoKind === 1.U
  val isLr      = c.amoKind === 2.U
  val isSc      = c.amoKind === 3.U
  val amoIsWord = funct3 === 2.U
  val amoOldS   = Mux(amoIsWord, sext32(loadRaw(31, 0)), loadRaw)
  val amoRs2S   = Mux(amoIsWord, sext32(rs2Data(31, 0)), rs2Data)
  val amoOldU   = Mux(amoIsWord, Cat(0.U(32.W), loadRaw(31, 0)), loadRaw)
  val amoRs2U   = Mux(amoIsWord, Cat(0.U(32.W), rs2Data(31, 0)), rs2Data)
  val amoSum    = amoOldU + amoRs2U
  // AMO 运算表：funct5 → 新值；AMOSWAP/ADD/XOR/AND/OR/MIN/MAX/MINU/MAXU
  val amoCalc = MuxLookup(c.amoFun, 0.U(64.W))(Seq(
    "h01".U -> amoRs2U,                                        // amoswap
    "h00".U -> amoSum,                                         // amoadd
    "h04".U -> (amoOldU ^ amoRs2U),                              // amoxor
    "h0c".U -> (amoOldU & amoRs2U),                              // amoand
    "h08".U -> (amoOldU | amoRs2U),                              // amoor
    "h10".U -> Mux(amoOldS.asSInt < amoRs2S.asSInt, amoOldU, amoRs2U), // amomin
    "h14".U -> Mux(amoOldS.asSInt > amoRs2S.asSInt, amoOldU, amoRs2U), // amomax
    "h18".U -> Mux(amoOldU < amoRs2U, amoOldU, amoRs2U),       // amominu
    "h1c".U -> Mux(amoOldU > amoRs2U, amoOldU, amoRs2U)))      // amomaxu
  val amoWdata = Mux(amoIsWord, Cat(0.U(32.W), amoCalc(31, 0)), amoCalc)
  val resvMask = "hFFFFFFFFFFFFFFF8".U(64.W) // 8 字节对齐预约粒
  val resvHit  = resvAddr === (aluOut & resvMask)
  val scOk     = resvValid && resvHit
  val scResult = Mux(scOk, 0.U(64.W), 1.U(64.W))

  // 写使能：SC 失败时抑制写；AMO 写新值，普通 STORE/SC 写 rs2Data
  val dmemWenEff = c.memWen && (!isSc || scOk)
  io.dmem.wdata := Mux(isAmo, amoWdata, rs2Data)
  io.dmem.wen   := dmemWenEff
  // 预约状态更新：LR 建立；其他情况下任何 SC 或实际内存写都会清除（防止过期预约）
  when(isLr) {
    resvValid := true.B
    resvAddr  := aluOut & resvMask
  }.otherwise {
    when(isSc || dmemWenEff) { resvValid := false.B }
  }

  // ---- 写回与提交 ----
  // wbSel：0=ALU、1=load/AMO 旧值、2=pc+len 链接值、3=SC 结果（0 成功/1 失败）
  val wbData = MuxLookup(c.wbSel, aluOut)(Seq(
    0.U -> aluOut, 1.U -> loadData, 2.U -> pcPlusNext, 3.U -> scResult))

  // rd=x0 抑制写入；写回发生在时钟上升沿。
  val rfWenEff = c.rfWen && rdAddr =/= 0.U
  when(rfWenEff) { rf(rdAddr) := wbData }

  // commit 迹：每周期输出一条（valid 恒 1），tb 在上升沿前采样。
  // RVC 指令的 instr 为零扩展的 16 位原始码；不写 rd 时 rd/wen/wdata 归零。
  io.commit.valid := true.B
  io.commit.pc    := pc
  io.commit.instr := Mux(isRvc, Cat(0.U(16.W), rawInst(15, 0)), rawInst)
  io.commit.rd    := Mux(rfWenEff, rdAddr, 0.U)
  io.commit.wen   := rfWenEff
  io.commit.wdata := Mux(rfWenEff, wbData, 0.U)
  io.halted       := c.halt
}

// ---- 顶层：连接控制通路与数据通路 ----
// resetVector 默认 0x80000000（riscv-tests link.ld 与回归 testbench 的存储基址）。
// 无握手/背压：每周期视为一次取指→提交，halted 用于告知顶层停机（无异常输出）。
class ECore(resetVector: BigInt = 0x80000000L) extends Module {
  val io  = IO(new ECoreIO)
  val ctl = Module(new ECoreControl)
  val dp  = Module(new ECoreDatapath(resetVector))

  ctl.io.fromDat := dp.io.toCtl
  dp.io.fromCtl  := ctl.io.toDat

  io.imem.addr   := dp.io.imem.addr
  dp.io.imem.rdata := io.imem.rdata
  io.dmem.addr   := dp.io.dmem.addr
  io.dmem.wdata  := dp.io.dmem.wdata
  io.dmem.wen    := dp.io.dmem.wen
  io.dmem.ren    := dp.io.dmem.ren
  io.dmem.size   := dp.io.dmem.size
  dp.io.dmem.rdata := io.dmem.rdata

  io.commit := dp.io.commit
  io.halted := dp.io.halted
}
