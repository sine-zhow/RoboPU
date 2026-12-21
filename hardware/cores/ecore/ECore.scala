package hardware.cores.ecore

import chisel3._
import chisel3.util._

// E-Core Stage0：单周期 RV64I（最简形态）。
// 设计思想参考 Sodor rv32_1stage：控制通路（ECoreControl，纯组合译码）与数据通路
// （ECoreDatapath，PC/寄存器堆/ALU/访存）分离，经显式 Bundle 交互，为后续流水化铺路。
// 存储器按异步读建模（testbench 侧组合读出）；演进到流水线时改为同步 SRAM 端口。
// commit 迹供 QEMU gdbstub 差分测试逐指令比对。

class IMemIO extends Bundle {
  val addr  = Output(UInt(64.W))
  val rdata = Input(UInt(32.W))
}

class DMemIO extends Bundle {
  val addr  = Output(UInt(64.W))
  val wdata = Output(UInt(64.W))
  val wen   = Output(Bool())
  val ren   = Output(Bool())
  val size  = Output(UInt(2.W)) // 00=byte 01=half 10=word 11=double
  val rdata = Input(UInt(64.W))
}

class CommitIO extends Bundle {
  val valid = Output(Bool())
  val pc    = Output(UInt(64.W))
  val instr = Output(UInt(32.W))
  val rd    = Output(UInt(5.W))
  val wen   = Output(Bool())
  val wdata = Output(UInt(64.W))
}

class ECoreIO extends Bundle {
  val imem   = new IMemIO
  val dmem   = new DMemIO
  val commit = new CommitIO
  val halted = Output(Bool()) // ebreak / 非法指令停机
}

// ---- 控制/数据通路交互 Bundle（字段无方向，使用处再包 Input/Output）----
class CtlToDatIo extends Bundle {
  val pcSel     = UInt(2.W) // 0=pc+len(4/2) 1=pc+imm(branch/jal) 2=jalr(alu&~1)
  val op1Sel    = UInt(2.W) // 0=rs1 1=pc 2=zero
  val op2Sel    = UInt(1.W) // 0=rs2 1=imm
  val aluFun    = UInt(5.W)
  val wbSel     = UInt(2.W) // 0=alu 1=mem 2=pc+len 3=sc 结果
  val rfWen     = Bool()
  val memRen    = Bool()
  val memWen    = Bool()
  val memSize   = UInt(2.W)
  val immSel    = UInt(3.W)
  val halt      = Bool()
  // A 扩展（Stage2）：0=无 1=AMO 2=LR 3=SC；amoFun 为指令 funct5
  val amoKind   = UInt(2.W)
  val amoFun    = UInt(5.W)
}

class DatToCtlIo extends Bundle {
  val inst  = UInt(32.W)
  val brEq  = Bool()
  val brLt  = Bool()
  val brLtu = Bool()
}

private object EConst {
  // ALU 操作编码
  val ALU_ADD  = 0.U(5.W);  val ALU_SUB  = 1.U(5.W)
  val ALU_SLL  = 2.U(5.W);  val ALU_SLT  = 3.U(5.W)
  val ALU_SLTU = 4.U(5.W);  val ALU_XOR  = 5.U(5.W)
  val ALU_SRL  = 6.U(5.W);  val ALU_SRA  = 7.U(5.W)
  val ALU_OR   = 8.U(5.W);  val ALU_AND  = 9.U(5.W)
  val ALU_ADDW = 10.U(5.W); val ALU_SUBW = 11.U(5.W)
  val ALU_SLLW = 12.U(5.W); val ALU_SRLW = 13.U(5.W)
  val ALU_SRAW = 14.U(5.W)
  // M 扩展（Stage1）
  val ALU_MUL    = 15.U(5.W); val ALU_MULH   = 16.U(5.W)
  val ALU_MULHSU = 17.U(5.W); val ALU_MULHU  = 18.U(5.W)
  val ALU_DIV    = 19.U(5.W); val ALU_DIVU   = 20.U(5.W)
  val ALU_REM    = 21.U(5.W); val ALU_REMU   = 22.U(5.W)
  val ALU_MULW   = 23.U(5.W); val ALU_DIVW   = 24.U(5.W)
  val ALU_DIVUW  = 25.U(5.W); val ALU_REMW   = 26.U(5.W)
  val ALU_REMUW  = 27.U(5.W)
  // 立即数选择
  val IMM_I = 0.U(3.W); val IMM_S = 1.U(3.W); val IMM_B = 2.U(3.W)
  val IMM_U = 3.U(3.W); val IMM_J = 4.U(3.W); val IMM_SH = 5.U(3.W)
  val IMM_SH32 = 6.U(3.W)
  val IMM_ZERO = 7.U(3.W)
}

// ---- 控制通路：纯组合译码 ----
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

  // 默认值（NOP 倾向）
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

  switch(opcode) {
    is("h37".U) { // LUI
      c.op1Sel := 2.U; c.op2Sel := 1.U; c.immSel := IMM_U
      c.aluFun := ALU_ADD; c.wbSel := 0.U; c.rfWen := true.B
    }
    is("h17".U) { // AUIPC
      c.op1Sel := 1.U; c.op2Sel := 1.U; c.immSel := IMM_U
      c.aluFun := ALU_ADD; c.wbSel := 0.U; c.rfWen := true.B
    }
    is("h6f".U) { // JAL
      c.pcSel := 1.U; c.immSel := IMM_J; c.wbSel := 2.U; c.rfWen := true.B
    }
    is("h67".U) { // JALR
      c.pcSel := 2.U; c.op2Sel := 1.U; c.immSel := IMM_I
      c.aluFun := ALU_ADD; c.wbSel := 2.U; c.rfWen := true.B
    }
    is("h63".U) { // BRANCH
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
    is("h03".U) { // LOAD
      c.op2Sel := 1.U; c.immSel := IMM_I
      c.aluFun := ALU_ADD; c.wbSel := 1.U; c.rfWen := true.B
      c.memRen := true.B; c.memSize := funct3(1, 0)
    }
    is("h23".U) { // STORE
      c.op2Sel := 1.U; c.immSel := IMM_S
      c.aluFun := ALU_ADD; c.memWen := true.B; c.memSize := funct3(1, 0)
    }
    is("h13".U) { // OP-IMM
      c.op2Sel := 1.U; c.wbSel := 0.U; c.rfWen := true.B
      c.immSel := Mux(funct3 === 1.U || funct3 === 5.U, IMM_SH, IMM_I)
      c.aluFun := aluDec(isImm = true.B, isW = false.B)
    }
    is("h33".U) { // OP
      c.wbSel := 0.U; c.rfWen := true.B
      when(funct7 === "h01".U) { // M 扩展（Stage1）
        c.aluFun := MuxLookup(funct3, ALU_MUL)(Seq(
          0.U -> ALU_MUL, 1.U -> ALU_MULH, 2.U -> ALU_MULHSU, 3.U -> ALU_MULHU,
          4.U -> ALU_DIV, 5.U -> ALU_DIVU, 6.U -> ALU_REM, 7.U -> ALU_REMU))
      }.otherwise {
        c.aluFun := aluDec(isImm = false.B, isW = false.B)
      }
    }
    is("h1b".U) { // OP-IMM-32
      c.op2Sel := 1.U; c.wbSel := 0.U; c.rfWen := true.B
      c.immSel := Mux(funct3 === 1.U || funct3 === 5.U, IMM_SH32, IMM_I)
      c.aluFun := aluDec(isImm = true.B, isW = true.B)
    }
    is("h3b".U) { // OP-32
      c.wbSel := 0.U; c.rfWen := true.B
      when(funct7 === "h01".U) { // M 扩展（Stage1）
        c.aluFun := MuxLookup(funct3, ALU_ADD)(Seq(
          0.U -> ALU_MULW, 4.U -> ALU_DIVW, 5.U -> ALU_DIVUW,
          6.U -> ALU_REMW, 7.U -> ALU_REMUW))
        // OP-32 的 funct3=1/2/3（MULH*）在 RV64M 无定义：非法指令停机
        c.halt := !(funct3 === 0.U || funct3 === 4.U || funct3 === 5.U ||
                    funct3 === 6.U || funct3 === 7.U)
      }.otherwise {
        c.aluFun := aluDec(isImm = false.B, isW = true.B)
      }
    }
    is("h2f".U) { // AMO / LR / SC（A 扩展，Stage2）
      val funct5 = inst(31, 27)
      val f3Ok = funct3 === 2.U || funct3 === 3.U
      val isLr = funct5 === "h02".U
      val isSc = funct5 === "h03".U
      val isAmo = Seq("h00", "h01", "h04", "h08", "h0c", "h10", "h14", "h18", "h1c")
        .map(_.U(5.W) === funct5).reduce(_ || _)
      // 地址 = rs1（无偏移）：op1=rs1, op2=imm 0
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
    is("h73".U) { // SYSTEM：ebreak/ecall 停机（Stage0）
      c.halt := true.B
    }
    is("h0f".U) { // FENCE：nop
    }
  }

  // 非法 opcode 停机，避免跑飞
  val legalOp = Seq("h37", "h17", "h6f", "h67", "h63", "h03", "h23",
    "h13", "h33", "h1b", "h3b", "h73", "h0f", "h2f")
    .map(_.U(7.W) === opcode).reduce(_ || _)
  when(!legalOp) { c.halt := true.B }
}

// ---- RVC 解压（Stage3）：把 16 位压缩指令展开为等价 32 位指令 ----
// 仅实现 RV64C（无 F/D：C.FLD/FSD/FLDSP/FSDSP 映射为非法 opcode 0x1F/0x1F）；
// 译码参照 reference/rocket-chip RVC.scala 的 RV64xLen 逻辑，不引入外部依赖。
private object RvcDecompress {
  def apply(x: UInt): UInt = {
    val rd = x(11, 7)
    val rs2 = x(6, 2)
    val rs1p = Cat(1.U(2.W), x(9, 7))
    val rs2p = Cat(1.U(2.W), x(4, 2))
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
    val shamt = Cat(x(12), x(6, 2))
    val x0 = 0.U(5.W); val ra = 1.U(5.W); val sp = 2.U(5.W)
    val ill = "h1F".U(32.W) // 非法 opcode：控制通路不识别 → halt

    val out = WireDefault(0.U(32.W))
    switch(x(1, 0)) {
      is(0.U) { // Quadrant 0
        switch(x(15, 13)) {
          is(0.U) { // C.ADDI4SPN（nzuimm=0 非法）
            val opc = Mux(x(12, 5).orR, "h13".U(7.W), "h1F".U(7.W))
            out := Cat(addi4spnImm, sp, 0.U(3.W), rs2p, opc)
          }
          is(1.U) { out := ill } // C.FLD（无 D 扩展）
          is(2.U) { out := Cat(lwImm, rs1p, 2.U(3.W), rs2p, "h03".U(7.W)) } // C.LW
          is(3.U) { out := Cat(ldImm, rs1p, 3.U(3.W), rs2p, "h03".U(7.W)) } // C.LD
          is(5.U) { out := ill } // C.FSD（无 D 扩展）
          is(6.U) { // C.SW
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
      is(1.U) { // Quadrant 1
        switch(x(15, 13)) {
          is(0.U) { // C.ADDI / C.NOP
            out := Cat(addiImm, rd, 0.U(3.W), rd, "h13".U(7.W))
          }
          is(1.U) { // C.ADDIW（rd=0 非法）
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
              is(1.U) { out := (Cat(shamt, rs1p, 5.U(3.W), rs1p, "h13".U(7.W)).pad(32) | "h40000000".U(32.W)) } // C.SRAI
              is(2.U) { out := Cat(addiImm, rs1p, 7.U(3.W), rs1p, "h13".U(7.W)) } // C.ANDI
              is(3.U) { // C.SUB / XOR / OR / AND / SUBW / ADDW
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
      is(2.U) { // Quadrant 2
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
            val mv = Cat(rs2, x0, 0.U(3.W), rd, "h33".U(7.W))
            val add = Cat(rs2, rd, 0.U(3.W), rd, "h33".U(7.W))
            val jr = Cat(rs2, rd, 0.U(3.W), x0, "h67".U(7.W))
            val jrMv = Mux(rs2.orR, mv, Mux(rd.orR, jr, ill))
            val jalr = Cat(rs2, rd, 0.U(3.W), ra, "h67".U(7.W))
            val jalrAdd = Mux(rs2.orR, add, Mux(rd.orR, jalr, "h00100073".U(32.W)))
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
      is(3.U) { out := x } // 非压缩象限 3 直接透传
    }
    out
  }
}

// ---- 数据通路：PC / 寄存器堆 / ALU / 立即数 / 访存 / 写回 ----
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

  val pc = RegInit(resetVector.U(64.W))
  val rf = RegInit(VecInit(Seq.fill(32)(0.U(64.W))))

  io.imem.addr := pc
  val rawInst = io.imem.rdata
  val isRvc   = rawInst(1, 0) =/= 3.U
  val inst    = Mux(isRvc, RvcDecompress(rawInst), rawInst)
  io.toCtl.inst := inst

  val rs1Addr = inst(19, 15)
  val rs2Addr = inst(24, 20)
  val rdAddr  = inst(11, 7)
  val funct3  = inst(14, 12)
  val rs1Data = Mux(rs1Addr === 0.U, 0.U(64.W), rf(rs1Addr))
  val rs2Data = Mux(rs2Addr === 0.U, 0.U(64.W), rf(rs2Addr))

  // 分支比较（送控制通路决定 pcSel）
  io.toCtl.brEq  := rs1Data === rs2Data
  io.toCtl.brLt  := rs1Data.asSInt < rs2Data.asSInt
  io.toCtl.brLtu := rs1Data < rs2Data

  // 立即数生成（全部 64 位）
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

  val op1 = MuxLookup(c.op1Sel, rs1Data)(Seq(0.U -> rs1Data, 1.U -> pc, 2.U -> 0.U(64.W)))
  val op2 = Mux(c.op2Sel === 0.U, rs2Data, imm)

  // ALU
  def sext32(x: UInt): UInt = Cat(Fill(32, x(31)), x(31, 0)) // 取低 32 位再符号扩展；W 运算中间结果可能宽于 32 位
  val shamt  = op2(5, 0)
  val shamtW = op2(4, 0)
  val aluOut = WireDefault(0.U(64.W))
  // M 扩展（Stage1）组合乘除：操作数经消毒后再送除法器，规避除零/溢出的未定义行为
  val prodUU = op1 * op2                              // 128 bit
  val prodSS = op1.asSInt * op2.asSInt
  val prodSU = op1.asSInt * Cat(0.U(1.W), op2).asSInt // 64-bit 有符号 × 65-bit 正数
  val prod32 = op1(31, 0) * op2(31, 0)

  val minS64  = "h8000000000000000".U(64.W)
  val neg1_64 = "hFFFFFFFFFFFFFFFF".U(64.W)
  val divZero64 = op2 === 0.U
  val ovf64 = (op1 === minS64) && (op2 === neg1_64)
  val divDen64 = Mux(divZero64 || ovf64, 1.U(64.W), op2)
  val divS64Q = Mux(divZero64, neg1_64, (op1.asSInt / divDen64.asSInt).asUInt)
  val remS64R = Mux(divZero64, op1, (op1.asSInt % divDen64.asSInt).asUInt)
  val divU64Q = Mux(divZero64, neg1_64, op1 / Mux(divZero64, 1.U(64.W), op2))
  val remU64R = Mux(divZero64, op1, op1 % Mux(divZero64, 1.U(64.W), op2))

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

  val pcPlusNext = pc + Mux(isRvc, 2.U(64.W), 4.U(64.W))
  val pcTarget = pc + imm
  val jalrTarget = aluOut & (~1.U(64.W))
  val nextPC = MuxLookup(c.pcSel, pcPlusNext)(Seq(
    0.U -> pcPlusNext, 1.U -> pcTarget, 2.U -> jalrTarget))
  when(!c.halt) { pc := nextPC }

  // 访存
  io.dmem.addr  := aluOut
  io.dmem.ren   := c.memRen
  io.dmem.size  := c.memSize

  // 装载符号/零扩展（tb 已把原始位移到 LSB 并零扩展）
  val loadRaw = io.dmem.rdata
  val loadData = MuxLookup(funct3, loadRaw)(Seq(
    0.U -> Cat(Fill(56, loadRaw(7)), loadRaw(7, 0)),    // lb
    1.U -> Cat(Fill(48, loadRaw(15)), loadRaw(15, 0)),  // lh
    2.U -> Cat(Fill(32, loadRaw(31)), loadRaw(31, 0)),  // lw
    3.U -> loadRaw,                                     // ld
    4.U -> Cat(0.U(56.W), loadRaw(7, 0)),               // lbu
    5.U -> Cat(0.U(48.W), loadRaw(15, 0)),              // lhu
    6.U -> Cat(0.U(32.W), loadRaw(31, 0))))             // lwu

  // A 扩展（Stage2）：AMO / LR / SC（单周期：异步读旧值→组合算新值→同周期写回）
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
  val resvMask = "hFFFFFFFFFFFFFFF8".U(64.W)
  val resvHit  = resvAddr === (aluOut & resvMask)
  val scOk     = resvValid && resvHit
  val scResult = Mux(scOk, 0.U(64.W), 1.U(64.W))

  val dmemWenEff = c.memWen && (!isSc || scOk)
  io.dmem.wdata := Mux(isAmo, amoWdata, rs2Data)
  io.dmem.wen   := dmemWenEff
  when(isLr) {
    resvValid := true.B
    resvAddr  := aluOut & resvMask
  }.otherwise {
    when(isSc || dmemWenEff) { resvValid := false.B }
  }

  val wbData = MuxLookup(c.wbSel, aluOut)(Seq(
    0.U -> aluOut, 1.U -> loadData, 2.U -> pcPlusNext, 3.U -> scResult))

  val rfWenEff = c.rfWen && rdAddr =/= 0.U
  when(rfWenEff) { rf(rdAddr) := wbData }

  io.commit.valid := true.B
  io.commit.pc    := pc
  io.commit.instr := Mux(isRvc, Cat(0.U(16.W), rawInst(15, 0)), rawInst)
  io.commit.rd    := Mux(rfWenEff, rdAddr, 0.U)
  io.commit.wen   := rfWenEff
  io.commit.wdata := Mux(rfWenEff, wbData, 0.U)
  io.halted       := c.halt
}

// ---- 顶层：连接控制通路与数据通路 ----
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