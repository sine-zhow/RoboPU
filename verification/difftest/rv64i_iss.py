#!/usr/bin/env python3
"""RV64I 单周期参考模型（ISS），用作 E-Core Stage0 的差分基准。

语义严格对齐 hardware/cores/ecore/ECore.scala 与 verification/verilator/ecore/tb_ecore.cpp：
  - imem 16384 字 @0x80000000（字索引）；dmem 4096 个 64 位字 @0x10000000（字节可寻址）。
  - 每条指令都 commit；rd/wen/wdata 仅在 rfWen && rd!=0 时有效，否则 rd=0/wen=0/wdata=0。
  - load 的符号/零扩展在核内按 funct3 完成；tb/ISS 的 dmem 读出是"移到 LSB 的零扩展原始位"。
  - ebreak/ecall(SYSTEM)、M 扩展(funct7=01)、非法 opcode 停机；停机指令本身仍 commit。

用法:
  uv run rv64i_iss.py program.hex            # 打印期望 commit 迹到 stdout
  uv run rv64i_iss.py program.hex -o e.trace # 写入文件
  uv run rv64i_iss.py program.hex --disasm   # 额外把反汇编打到 stderr 供人工核对
"""
import sys
import argparse

MASK64 = (1 << 64) - 1
IMEM_BASE = 0x80000000
IMEM_WORDS = 16384
DMEM_BASE = 0x10000000
DMEM_WORDS = 4096


def sext(val, bits):
    val &= (1 << bits) - 1
    if val & (1 << (bits - 1)):
        val -= 1 << bits
    return val & MASK64


def sext32(x):
    return sext(x, 32)


def s64(x):
    x &= MASK64
    return x - (1 << 64) if x & (1 << 63) else x


def s32(x):
    x &= 0xFFFFFFFF
    return x - (1 << 32) if x & 0x80000000 else x


def bits(inst, hi, lo):
    return (inst >> lo) & ((1 << (hi - lo + 1)) - 1)


def load_hex(path):
    words = []
    try:
        with open(path, "r", encoding="utf-8") as f:
            for line in f:
                line = line.strip()
                if not line or line.startswith("#"):
                    continue
                words.append(int(line, 16) & 0xFFFFFFFF)
    except OSError as e:
        print(f"error: cannot read hex '{path}': {e}", file=sys.stderr)
        sys.exit(2)
    except ValueError as e:
        print(f"error: bad hex line in '{path}': {e}", file=sys.stderr)
        sys.exit(2)
    if len(words) > IMEM_WORDS:
        print(f"error: hex too large ({len(words)} > {IMEM_WORDS} words)", file=sys.stderr)
        sys.exit(2)
    return words


class ISS:
    def __init__(self, imem):
        self.imem = imem
        self.rf = [0] * 32
        self.dmem = [0] * DMEM_WORDS
        self.pc = IMEM_BASE
        self.halted = False

    def imem_read(self, addr):
        if addr < IMEM_BASE:
            return 0
        idx = (addr - IMEM_BASE) >> 2
        return self.imem[idx] if idx < len(self.imem) else 0

    def dmem_read(self, addr, size):
        if addr < DMEM_BASE:
            return 0
        off = addr - DMEM_BASE
        idx = off >> 3
        if idx >= DMEM_WORDS:
            return 0
        word = self.dmem[idx]
        bo = off & 7
        if size == 0:
            return (word >> (8 * bo)) & 0xFF
        if size == 1:
            return (word >> (8 * bo)) & 0xFFFF
        if size == 2:
            return (word >> (8 * bo)) & 0xFFFFFFFF
        return word

    def dmem_write(self, addr, wdata, size):
        if addr < DMEM_BASE:
            return
        off = addr - DMEM_BASE
        idx = off >> 3
        if idx >= DMEM_WORDS:
            return
        bo = off & 7
        if size == 0:
            mask = 0xFF << (8 * bo)
        elif size == 1:
            mask = 0xFFFF << (8 * bo)
        elif size == 2:
            mask = 0xFFFFFFFF << (8 * bo)
        else:
            mask = MASK64
        self.dmem[idx] = (self.dmem[idx] & ~mask) | (wdata & mask)

    def step(self):
        """执行一条指令，返回 (commit_tuple, disasm_str)。commit=(pc,instr,rd,wen,wdata)。"""
        pc = self.pc
        inst = self.imem_read(pc)
        opcode = bits(inst, 6, 0)
        funct3 = bits(inst, 14, 12)
        funct7 = bits(inst, 31, 25)
        rs1a = bits(inst, 19, 15)
        rs2a = bits(inst, 24, 20)
        rda = bits(inst, 11, 7)
        rs1 = self.rf[rs1a] if rs1a else 0
        rs2 = self.rf[rs2a] if rs2a else 0

        # 默认（NOP 倾向）
        pcSel, op1Sel, op2Sel = 0, 0, 0
        aluFun = "ADD"
        wbSel, rfWen = 0, False
        memRen = memWen = False
        memSize = 0
        immSel = "I"
        halt = False
        mnem = "illegal"

        def alu_dec(is_imm, is_w):
            sub = bits(inst, 30, 30) if is_imm else bits(funct7, 5, 5)
            base = {
                0: ("SUB" if (sub == 1 and not is_imm) else "ADD"),
                1: "SLL", 2: "SLT", 3: "SLTU", 4: "XOR",
                5: ("SRA" if sub == 1 else "SRL"), 6: "OR", 7: "AND",
            }[funct3]
            if is_w:
                base = {"ADD": "ADDW", "SUB": "SUBW", "SLL": "SLLW",
                        "SRL": "SRLW", "SRA": "SRAW"}.get(base, base)
            return base

        if opcode == 0x37:  # LUI
            op1Sel, op2Sel, immSel, rfWen = 2, 1, "U", True
            mnem = f"lui x{rda},0x{bits(inst,31,12):x}"
        elif opcode == 0x17:  # AUIPC
            op1Sel, op2Sel, immSel, rfWen = 1, 1, "U", True
            mnem = f"auipc x{rda},0x{bits(inst,31,12):x}"
        elif opcode == 0x6F:  # JAL
            pcSel, immSel, wbSel, rfWen = 1, "J", 2, True
            mnem = f"jal x{rda}"
        elif opcode == 0x67:  # JALR
            pcSel, op2Sel, immSel, wbSel, rfWen = 2, 1, "I", 2, True
            mnem = f"jalr x{rda},x{rs1a}"
        elif opcode == 0x63:  # BRANCH
            immSel = "B"
            cond = {0: rs1 == rs2, 1: rs1 != rs2,
                    4: s64(rs1) < s64(rs2), 5: s64(rs1) >= s64(rs2),
                    6: rs1 < rs2, 7: rs1 >= rs2}.get(funct3, False)
            pcSel = 1 if cond else 0
            mnem = f"branch f3={funct3} taken={cond}"
        elif opcode == 0x03:  # LOAD
            op2Sel, immSel, wbSel, rfWen, memRen = 1, "I", 1, True, True
            memSize = funct3 & 3
            mnem = f"load f3={funct3} x{rda}"
        elif opcode == 0x23:  # STORE
            op2Sel, immSel, memWen = 1, "S", True
            memSize = funct3 & 3
            mnem = f"store f3={funct3}"
        elif opcode == 0x13:  # OP-IMM
            op2Sel, wbSel, rfWen = 1, 0, True
            immSel = "SH" if funct3 in (1, 5) else "I"
            aluFun = alu_dec(True, False)
            mnem = f"opimm {aluFun} x{rda},x{rs1a}"
        elif opcode == 0x33:  # OP
            wbSel, rfWen = 0, True
            aluFun = alu_dec(False, False)
            halt = funct7 == 0x01
            mnem = f"op {aluFun} x{rda},x{rs1a},x{rs2a}"
        elif opcode == 0x1B:  # OP-IMM-32
            op2Sel, wbSel, rfWen = 1, 0, True
            immSel = "SH32" if funct3 in (1, 5) else "I"
            aluFun = alu_dec(True, True)
            mnem = f"opimm32 {aluFun} x{rda},x{rs1a}"
        elif opcode == 0x3B:  # OP-32
            wbSel, rfWen = 0, True
            aluFun = alu_dec(False, True)
            halt = funct7 == 0x01
            mnem = f"op32 {aluFun} x{rda},x{rs1a},x{rs2a}"
        elif opcode == 0x73:  # SYSTEM
            halt = True
            mnem = "ebreak/ecall"
        elif opcode == 0x0F:  # FENCE
            mnem = "fence"
        else:
            halt = True

        # 立即数
        if immSel == "I":
            imm = sext(bits(inst, 31, 20), 12)
        elif immSel == "S":
            imm = sext((bits(inst, 31, 25) << 5) | bits(inst, 11, 7), 12)
        elif immSel == "B":
            imm = sext((bits(inst, 31, 31) << 12) | (bits(inst, 7, 7) << 11)
                       | (bits(inst, 30, 25) << 5) | (bits(inst, 11, 8) << 1), 13)
        elif immSel == "U":
            imm = sext32(bits(inst, 31, 12) << 12)
        elif immSel == "J":
            imm = sext((bits(inst, 31, 31) << 20) | (bits(inst, 19, 12) << 12)
                       | (bits(inst, 20, 20) << 11) | (bits(inst, 30, 21) << 1), 21)
        elif immSel == "SH":
            imm = bits(inst, 25, 20)
        else:  # SH32
            imm = bits(inst, 24, 20)

        op1 = {0: rs1, 1: pc, 2: 0}[op1Sel]
        op2 = rs2 if op2Sel == 0 else imm
        shamt = op2 & 0x3F
        shamtW = op2 & 0x1F

        if aluFun == "ADD":
            alu = (op1 + op2) & MASK64
        elif aluFun == "SUB":
            alu = (op1 - op2) & MASK64
        elif aluFun == "SLL":
            alu = (op1 << shamt) & MASK64
        elif aluFun == "SLT":
            alu = 1 if s64(op1) < s64(op2) else 0
        elif aluFun == "SLTU":
            alu = 1 if op1 < op2 else 0
        elif aluFun == "XOR":
            alu = op1 ^ op2
        elif aluFun == "SRL":
            alu = op1 >> shamt
        elif aluFun == "SRA":
            alu = s64(op1) >> shamt & MASK64
        elif aluFun == "OR":
            alu = op1 | op2
        elif aluFun == "AND":
            alu = op1 & op2
        elif aluFun == "ADDW":
            alu = sext32((op1 & 0xFFFFFFFF) + (op2 & 0xFFFFFFFF))
        elif aluFun == "SUBW":
            alu = sext32((op1 & 0xFFFFFFFF) - (op2 & 0xFFFFFFFF))
        elif aluFun == "SLLW":
            alu = sext32((op1 & 0xFFFFFFFF) << shamtW)
        elif aluFun == "SRLW":
            alu = sext32((op1 & 0xFFFFFFFF) >> shamtW)
        elif aluFun == "SRAW":
            alu = sext32(s32(op1 & 0xFFFFFFFF) >> shamtW)
        else:
            alu = 0

        pcPlus4 = (pc + 4) & MASK64
        if pcSel == 1:
            nextPC = (pc + imm) & MASK64
        elif pcSel == 2:
            nextPC = alu & ~1 & MASK64
        else:
            nextPC = pcPlus4

        # 访存
        daddr = alu
        loadData = 0
        if memRen:
            raw = self.dmem_read(daddr, memSize)
            if funct3 == 0:
                loadData = sext(raw, 8)
            elif funct3 == 1:
                loadData = sext(raw, 16)
            elif funct3 == 2:
                loadData = sext(raw, 32)
            elif funct3 == 3:
                loadData = raw
            elif funct3 == 4:
                loadData = raw & 0xFF
            elif funct3 == 5:
                loadData = raw & 0xFFFF
            elif funct3 == 6:
                loadData = raw & 0xFFFFFFFF
            else:
                loadData = raw
        if memWen:
            self.dmem_write(daddr, rs2, memSize)

        wbData = {0: alu, 1: loadData, 2: pcPlus4}[wbSel]
        rfWenEff = rfWen and rda != 0
        if rfWenEff:
            self.rf[rda] = wbData

        crd = rda if rfWenEff else 0
        cwen = 1 if rfWenEff else 0
        cwdata = wbData if rfWenEff else 0
        commit = (pc, inst, crd, cwen, cwdata)

        if not halt:
            self.pc = nextPC
        self.halted = halt
        return commit, mnem

    def run(self, max_cycles=10000):
        trace = []
        disasm = []
        for _ in range(max_cycles):
            commit, mnem = self.step()
            trace.append(commit)
            disasm.append(f"{commit[0]:08x} {commit[1]:08x}  {mnem}")
            if self.halted:
                break
        return trace, disasm, self.halted


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("hex")
    ap.add_argument("-o", "--out")
    ap.add_argument("--disasm", action="store_true")
    args = ap.parse_args()

    imem = load_hex(args.hex)
    iss = ISS(imem)
    trace, disasm, halted = iss.run()
    if args.disasm:
        for line in disasm:
            print(line, file=sys.stderr)
        if not halted:
            print("WARNING: timeout (no halt)", file=sys.stderr)

    lines = ["# 期望 commit 迹: pc instr rd wen wdata（hex hex dec dec hex）"]
    for pc, inst, rd, wen, wdata in trace:
        lines.append(f"{pc:08x} {inst:08x} {rd} {wen} {wdata:x}")
    text = "\n".join(lines) + "\n"
    if args.out:
        try:
            with open(args.out, "w", encoding="utf-8") as f:
                f.write(text)
        except OSError as e:
            print(f"error: cannot write '{args.out}': {e}", file=sys.stderr)
            sys.exit(2)
    else:
        sys.stdout.write(text)


if __name__ == "__main__":
    main()