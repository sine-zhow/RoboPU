#!/usr/bin/env python3
"""生成覆盖全部 RV64I 指令的 directed test（hex），期望迹由 rv64i_iss.py 计算。

不依赖交叉编译器：用编码 helper 直接产出指令字，避免手工编码错误。
结构：寄存器装载 -> R 型 -> I 型 ALU -> W 变体 -> store/load 各宽度 ->
      auipc/jal/jalr -> 6 种分支 taken/not-taken -> ebreak。
分支/jal 采用"跳过一条 trap 指令"的形式：taken 则 trap 不执行（ISS/RTL 均跳过），
若 RTL 分支错误地 not-taken，trap 会执行 -> 与 ISS 迹不符而被捕获。

用法: uv run gen_rv64i_test.py -o program.hex
"""
import argparse

R = lambda op, f3, f7, rd, rs1, rs2: (
    ((f7 & 0x7F) << 25) | ((rs2 & 31) << 20) | ((rs1 & 31) << 15)
    | ((f3 & 7) << 12) | ((rd & 31) << 7) | (op & 0x7F))
I = lambda op, f3, rd, rs1, imm: (
    ((imm & 0xFFF) << 20) | ((rs1 & 31) << 15) | ((f3 & 7) << 12)
    | ((rd & 31) << 7) | (op & 0x7F))
S = lambda op, f3, rs1, rs2, imm: (
    (((imm >> 5) & 0x7F) << 25) | ((rs2 & 31) << 20) | ((rs1 & 31) << 15)
    | ((f3 & 7) << 12) | ((imm & 31) << 7) | (op & 0x7F))
B = lambda op, f3, rs1, rs2, imm: (
    (((imm >> 12) & 1) << 31) | (((imm >> 5) & 0x3F) << 25)
    | ((rs2 & 31) << 20) | ((rs1 & 31) << 15) | ((f3 & 7) << 12)
    | (((imm >> 1) & 0xF) << 8) | (((imm >> 11) & 1) << 7) | (op & 0x7F))
U = lambda op, rd, imm20: (((imm20 & 0xFFFFF) << 12) | ((rd & 31) << 7) | (op & 0x7F))
J = lambda op, rd, imm: (
    (((imm >> 20) & 1) << 31) | (((imm >> 1) & 0x3FF) << 21)
    | (((imm >> 11) & 1) << 20) | (((imm >> 12) & 0xFF) << 12)
    | ((rd & 31) << 7) | (op & 0x7F))

OP = 0x33; OPIMM = 0x13; OP32 = 0x3B; OPIMM32 = 0x1B
LOAD = 0x03; STORE = 0x23; BR = 0x63; LUI = 0x37; AUIPC = 0x17
JAL = 0x6F; JALR = 0x67; SYS = 0x73; FENCE = 0x0F


class Prog:
    def __init__(self):
        self.w = []

    def emit(self, word):
        self.w.append(word & 0xFFFFFFFF)
        return len(self.w) - 1

    def li32(self, rd, val):
        """装载 32 位常量（符号扩展到 64），lui+addi 标准序列。"""
        val &= 0xFFFFFFFF
        hi = (val + 0x800) >> 12
        lo = val - (hi << 12)
        if lo >= 0x800:
            lo -= 0x1000
        if hi & 0xFFFFF:
            self.emit(U(LUI, rd, hi))
            if lo:
                self.emit(I(OPIMM, 0, rd, rd, lo))
        else:
            self.emit(I(OPIMM, 0, rd, 0, lo))

    def trap(self):
        """被 taken 分支/jal 跳过的哨兵：addi x28,x0,-123。若执行则迹中出现。"""
        self.emit(I(OPIMM, 0, 28, 0, -123))


def build():
    p = Prog()
    e = p.emit
    # ---- 寄存器装载 ----
    e(I(OPIMM, 0, 1, 0, 5))          # x1 = 5
    e(I(OPIMM, 0, 2, 0, 7))          # x2 = 7
    e(I(OPIMM, 0, 3, 0, -1))         # x3 = -1
    p.li32(6, 0x10000000)            # x6 = 数据基址 0x10000000
    e(I(OPIMM, 0, 8, 0, 1))          # x8 = 1
    e(I(OPIMM, 0, 4, 0, -1))         # x4 = -1
    e(I(OPIMM, 5, 4, 4, 1))          # x4 = -1 >>1 (srli) = 0x7fffffffffffffff
    e(I(OPIMM, 0, 5, 0, 1))          # x5 = 1
    e(I(OPIMM, 1, 5, 5, 63))         # x5 = 1 <<63 = 0x8000000000000000
    e(I(OPIMM, 0, 9, 0, -1))         # x9 = -1
    e(I(OPIMM, 1, 9, 9, 32))         # x9 <<=32
    e(I(OPIMM, 5, 9, 9, 32))         # x9 >>=32 (srli) = 0xffffffff
    e(U(LUI, 10, 0x80000))           # x10 = 0xffffffff80000000 (bit31=1)
    e(I(OPIMM, 0, 11, 0, 0))         # x11 = 0
    e(I(OPIMM, 0, 12, 0, 31))        # x12 = 31
    e(I(OPIMM, 0, 13, 0, 32))        # x13 = 32
    e(I(OPIMM, 0, 14, 0, 63))        # x14 = 63

    # ---- R 型（rd=x15..x27 复用）----
    e(R(OP, 0, 0x00, 15, 1, 2))      # add  x15=x1+x2=12
    e(R(OP, 0, 0x20, 16, 2, 1))      # sub  x16=x2-x1=2
    e(R(OP, 0, 0x20, 17, 1, 2))      # sub  x17=5-7=-2
    e(R(OP, 1, 0x00, 18, 8, 12))     # sll  x18=1<<31
    e(R(OP, 1, 0x00, 19, 3, 14))     # sll  x19=-1<<63
    e(R(OP, 2, 0x00, 20, 3, 1))      # slt  x20=(-1<5)=1
    e(R(OP, 2, 0x00, 21, 1, 3))      # slt  x21=(5<-1)=0
    e(R(OP, 3, 0x00, 22, 3, 1))      # sltu x22=(0xffff..<5)=0
    e(R(OP, 3, 0x00, 23, 1, 3))      # sltu x23=(5<0xffff..)=1
    e(R(OP, 4, 0x00, 24, 1, 2))      # xor  x24=5^7=2
    e(R(OP, 5, 0x00, 25, 5, 8))      # srl  x25=0x8000..>>1=0x4000..
    e(R(OP, 5, 0x20, 26, 5, 8))      # sra  x26=0x8000..>>1=0xc000..
    e(R(OP, 5, 0x20, 27, 3, 14))     # sra  x27=-1>>63=-1
    e(R(OP, 6, 0x00, 15, 1, 2))      # or   x15=5|7=7
    e(R(OP, 7, 0x00, 16, 1, 2))      # and  x16=5&7=5
    e(R(OP, 0, 0x00, 17, 4, 8))      # add  x17=maxpos+1 溢出
    e(R(OP, 5, 0x00, 18, 4, 14))     # srl  x18=maxpos>>63=0
    e(R(OP, 1, 0x00, 19, 1, 13))     # sll  x19=5<<32

    # ---- I 型 ALU ----
    e(I(OPIMM, 0, 20, 1, -3))        # addi x20=5-3=2
    e(I(OPIMM, 2, 21, 3, 5))         # slti x21=(-1<5)=1
    e(I(OPIMM, 3, 22, 3, 5))         # sltiu x22=(0xffff..<5)=0
    e(I(OPIMM, 4, 23, 1, 0x0F))      # xori x23=5^15=10
    e(I(OPIMM, 6, 24, 1, 0x08))      # ori  x24=5|8=13
    e(I(OPIMM, 7, 25, 1, 0x03))      # andi x25=5&3=1
    e(I(OPIMM, 1, 26, 8, 63))        # slli x26=1<<63
    e(I(OPIMM, 5, 27, 5, 63))        # srli x27=0x8000..>>63=1
    e(I(OPIMM, 5, 15, 5, 63))        # srai x15=0x8000..>>63=-1 (inst30=1)
    # srai 需 inst[30]=1：funct7=0x20 -> imm 字段含 0x400
    p.w[-1] = I(OPIMM, 5, 15, 5, 0x400 | 63)  # 修正上一条为 srai
    e(I(OPIMM, 0, 16, 0, -2048))     # addi x16=-2048 (最小 imm)
    e(I(OPIMM, 0, 17, 0, 2047))      # addi x17=2047 (最大 imm)

    # ---- W 变体（32 位运算后符号扩展）----
    e(R(OP32, 0, 0x00, 18, 9, 8))    # addw x18=0xffffffff+1 -> 0 (sext32)
    e(R(OP32, 0, 0x20, 19, 11, 8))   # subw x19=0-1=-1
    e(R(OP32, 1, 0x00, 20, 8, 12))   # sllw x20=1<<31 -> sext32=0xffffffff80000000
    e(R(OP32, 5, 0x00, 21, 10, 8))   # srlw x21=(0x80000000)>>1=0x40000000
    e(R(OP32, 5, 0x20, 22, 10, 8))   # sraw x22=(0x80000000)>>1=0xffffffffc0000000
    e(I(OPIMM32, 0, 23, 9, 1))       # addiw x23=0xffffffff+1=0
    e(I(OPIMM32, 1, 24, 8, 31))      # slliw x24=1<<31=0xffffffff80000000
    e(I(OPIMM32, 5, 25, 10, 1))      # srliw x25=0x80000000>>1=0x40000000
    p.w[-1] = I(OPIMM32, 5, 25, 10, 0x400 | 1)  # sraiw (inst30=1)
    e(I(OPIMM32, 0, 26, 4, 0))       # addiw x26=sext32(0xffffffff)=-1 (x4=maxpos 低32=0xffffffff)

    # ---- store 各宽度（基址 x6=0x10000000）----
    e(I(OPIMM, 0, 7, 0, 0x5A5))      # x7 = 0x5a5
    e(S(STORE, 0, 6, 7, 0))          # sb  [x6+0] = 0xa5
    e(S(STORE, 1, 6, 7, 8))          # sh  [x6+8] = 0x05a5
    e(S(STORE, 2, 6, 7, 16))         # sw  [x6+16] = 0x000005a5
    e(S(STORE, 3, 6, 3, 24))         # sd  [x6+24] = -1 (0xffffffffffffffff)
    e(S(STORE, 2, 6, 10, 32))        # sw  [x6+32] = 0x80000000 (x10 低32)
    e(S(STORE, 0, 6, 3, 40))         # sb  [x6+40] = 0xff
    e(S(STORE, 1, 6, 3, 48))         # sh  [x6+48] = 0xffff

    # ---- load 各宽度 + 符号/零扩展 ----
    e(I(LOAD, 0, 15, 6, 0))          # lb  x15=sext8(0xa5)=-91
    e(I(LOAD, 4, 16, 6, 0))          # lbu x16=0xa5=165
    e(I(LOAD, 1, 17, 6, 8))          # lh  x17=sext16(0x05a5)=1445
    e(I(LOAD, 5, 18, 6, 48))         # lhu x18=0xffff=65535
    e(I(LOAD, 1, 19, 6, 48))         # lh  x19=sext16(0xffff)=-1
    e(I(LOAD, 2, 20, 6, 16))         # lw  x20=sext32(0x5a5)=1445
    e(I(LOAD, 6, 21, 6, 32))         # lwu x21=0x80000000=2147483648
    e(I(LOAD, 2, 22, 6, 32))         # lw  x22=sext32(0x80000000)=-2147483648
    e(I(LOAD, 3, 23, 6, 24))         # ld  x23=-1
    e(I(LOAD, 0, 24, 6, 40))         # lb  x24=sext8(0xff)=-1
    e(I(LOAD, 4, 25, 6, 40))         # lbu x25=0xff=255

    # ---- auipc / fence ----
    e(U(AUIPC, 26, 0))               # auipc x26 = pc
    e(U(AUIPC, 27, 1))               # auipc x27 = pc + 0x1000
    e(I(FENCE, 0, 0, 0, 0))          # fence (nop)

    # ---- jal：跳过 trap ----
    b = len(p.w)
    e(J(JAL, 29, 8))                 # jal x29,+8 -> 仅跳过 trap(b+1)，落点 auipc(b+2)，x29=pc+4
    p.trap()                         # (被跳过)
    # 落点 = b+2

    # ---- jalr：auipc 取 pc，跳过 trap ----
    a = len(p.w)
    e(U(AUIPC, 31, 0))               # x31 = pc(auipc)（不污染分支操作数 x2）
    e(I(JALR, 0, 30, 31, 12))        # jalr x30,12(x31) -> target=auipc_pc+12，x30=jalr_pc+4（不污染 x3）
    p.trap()                         # a+2 (被跳过)
    # 落点 = a+3

    # ---- 6 种分支 taken（各跳过一条 trap）----
    def taken(f3, rs1, rs2):
        e(B(BR, f3, rs1, rs2, 8))    # +8 跳过 trap
        p.trap()
    taken(0, 1, 1)                   # beq  x1==x1 taken
    taken(1, 1, 2)                   # bne  5!=7 taken
    taken(4, 3, 1)                   # blt  -1<5 taken
    taken(5, 1, 3)                   # bge  5>=-1 taken
    taken(6, 1, 3)                   # bltu 5<0xffff.. taken
    taken(7, 3, 1)                   # bgeu 0xffff..>=5 taken

    # ---- 6 种分支 not-taken（顺序执行，无 trap）----
    e(B(BR, 0, 1, 2, 8))             # beq  5==7 false
    e(B(BR, 1, 1, 1, 8))             # bne  5!=5 false
    e(B(BR, 4, 1, 3, 8))             # blt  5<-1 false
    e(B(BR, 5, 3, 1, 8))             # bge  -1>=5 false
    e(B(BR, 6, 3, 1, 8))             # bltu 0xffff..<5 false
    e(B(BR, 7, 1, 3, 8))             # bgeu 5>=0xffff.. false
    e(I(OPIMM, 0, 15, 0, 99))        # not-taken 后正常执行 addi x15=99

    # ---- 收尾 ----
    e(I(SYS, 0, 0, 0, 1))            # ebreak -> halt
    return p.w


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("-o", "--out", required=True)
    args = ap.parse_args()
    words = build()
    try:
        with open(args.out, "w", encoding="utf-8") as f:
            f.write("# RV64I 全指令 directed test（gen_rv64i_test.py 生成）\n")
            for w in words:
                f.write(f"{w:08x}\n")
    except OSError as ex:
        raise SystemExit(f"error: cannot write '{args.out}': {ex}")
    print(f"wrote {len(words)} instructions to {args.out}")


if __name__ == "__main__":
    main()