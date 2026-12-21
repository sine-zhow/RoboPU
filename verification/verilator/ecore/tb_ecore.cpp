// E-Core 定向测试 testbench（commit 迹逐条比对；当前用例覆盖 Stage0 RV64I）
// 被测：hardware/cores/ecore/ECore.scala 的 commit 迹接口（RVC 指令 instr 为 16 位原始码）
// 存储模型：分离异步存储 —— imem 64KiB @0x80000000（32 位字寻址，不支持 RVC 2 字节对齐取指），
//   dmem 32KiB @0x10000000（字节粒度读写，理想存储吸收非对齐，见 ADR-0005 D4）。
// dmem 基址选 bit31=0 的 0x10000000：RV64 LUI 符号扩展，单条 LUI 即可得到正地址。
// 判决：逐条比对 pc/instr/rd/wen/wdata（wen=false 时忽略 wdata），且必须 halted 且条数恰好匹配；
//   超时（10000 周期）算 FAIL。
// 时序契约：低电平相两次 eval() 收敛异步读；dmem 写在上升沿前生效；上升沿更新 PC/RF/预约状态。
// 用法: ecore_sim <program.hex> <expected.trace>
// 退出码: 0=PASS 1=FAIL 2=输入错误。超时上限 10000 周期（防死循环）。
// RVC 目标用例请改用 tb_ecore_rvtests.cpp（字节粒度取指）。
#include "VECore.h"
#include "verilated.h"
#include <cstdint>
#include <cstdio>
#include <cstdlib>
#include <vector>

static constexpr uint64_t IMEM_BASE = 0x80000000ULL; // 取指基址（与 resetVector 一致）
static constexpr size_t IMEM_WORDS = 16384;          // 64 KiB / 4（按 32 位字索引）
static constexpr uint64_t DMEM_BASE = 0x10000000ULL; // 数据区基址（bit31=0，便于 LUI）
static constexpr size_t DMEM_WORDS = 4096;           // 32 KiB / 8（64 位字数组）
static uint32_t imem[IMEM_WORDS];                    // 取指镜像（.hex 逐行 32 位）
static uint64_t dmem[DMEM_WORDS];                    // 数据存储（小端，理想非对齐吸收）

// commit 迹一行：{pc, instr, rd, wen, wdata}；wen=false 时不比较 wdata
struct Commit {
  uint64_t pc, wdata;
  uint32_t instr, rd;
  bool wen;
};

// 逐行读取 32 位十六进制指令镜像（# 开头为注释；行缓冲 512B 容纳长 CJK 注释）
static bool load_hex(const char* path) {
  FILE* f = fopen(path, "r");
  if (!f) { fprintf(stderr, "cannot open hex: %s\n", path); return false; }
  char line[512]; // 足够容纳长 CJK 注释行；过短会把注释截断成"数据行"污染 imem[0]
  size_t i = 0;
  while (fgets(line, sizeof line, f)) {
    if (line[0] == '#' || line[0] == '\n' || line[0] == '\r') continue;
    if (i >= IMEM_WORDS) { fprintf(stderr, "hex too large\n"); fclose(f); return false; }
    imem[i++] = (uint32_t)strtoul(line, nullptr, 16);
  }
  fclose(f);
  return true;
}

static bool load_trace(const char* path, std::vector<Commit>& out) {
  FILE* f = fopen(path, "r");
  if (!f) { fprintf(stderr, "cannot open trace: %s\n", path); return false; }
  char line[512];
  while (fgets(line, sizeof line, f)) {
    if (line[0] == '#' || line[0] == '\n' || line[0] == '\r') continue;
    Commit c{};
    unsigned wen = 0;
    if (sscanf(line, "%llx %x %u %u %llx",
               (unsigned long long*)&c.pc, &c.instr, &c.rd, &wen,
               (unsigned long long*)&c.wdata) != 5) {
      fprintf(stderr, "bad trace line: %s\n", line);
      fclose(f);
      return false;
    }
    c.wen = wen != 0;
    out.push_back(c);
  }
  fclose(f);
  return true;
}

// 取指读：按 32 位字寻址（addr>>2）；越界返回 0。局限：2 字节对齐 PC 会错位，RVC 用例不适用。
static uint32_t imem_read(uint64_t addr) {
  if (addr < IMEM_BASE) return 0;
  size_t idx = (size_t)((addr - IMEM_BASE) >> 2);
  return idx < IMEM_WORDS ? imem[idx] : 0;
}

// 返回零扩展原始位（已移到 LSB）；符号扩展由核内按 funct3 完成。
// 字节粒度读：可跨 64 位字边界（与 tb_ecore_rvtests.cpp 同一存储契约）。
static uint64_t dmem_read(uint64_t addr, uint32_t size) {
  if (addr < DMEM_BASE) return 0;
  uint64_t off = addr - DMEM_BASE;
  unsigned width = 1u << size; // 0=byte 1=half 2=word 3=dword
  if (off + width > DMEM_WORDS * 8) return 0;
  uint64_t v = 0;
  for (unsigned i = 0; i < width; i++) {
    uint64_t b = off + i;
    v |= (uint64_t)((dmem[b >> 3] >> (8 * (b & 7))) & 0xFF) << (8 * i);
  }
  return v;
}
static void dmem_write(uint64_t addr, uint64_t wdata, uint32_t size) {
  if (addr < DMEM_BASE) return;
  uint64_t off = addr - DMEM_BASE;
  unsigned width = 1u << size;
  if (off + width > DMEM_WORDS * 8) return;
  for (unsigned i = 0; i < width; i++) {
    uint64_t b = off + i;
    size_t idx = (size_t)(b >> 3);
    unsigned bo = (unsigned)(b & 7);
    uint64_t byte = (wdata >> (8 * i)) & 0xFF;
    dmem[idx] = (dmem[idx] & ~(0xFFULL << (8 * bo))) | (byte << (8 * bo));
  }
}
int main(int argc, char** argv) {
  if (argc < 3) {
    fprintf(stderr, "usage: %s <program.hex> <expected.trace>\n", argv[0]);
    return 2;
  }
  Verilated::commandArgs(argc, argv);
  if (!load_hex(argv[1])) return 2;
  std::vector<Commit> expect;
  if (!load_trace(argv[2], expect)) return 2;

  auto dut = new VECore;
  dut->clock = 0;
  dut->reset = 1;
  dut->io_imem_rdata = 0;
  dut->io_dmem_rdata = 0;
  dut->eval();
  dut->clock = 1; dut->eval();
  dut->clock = 0; dut->reset = 0; dut->eval();

  // 主循环（每个迭代 = 1 个周期）：低电平相两次 eval() 收敛组合读；
  // 采样 commit 并与期望迹逐条比较；上升沿前执行 dmem 写；上升沿更新 RTL 状态。
  size_t matched = 0;
  bool halted = false;
  for (int cyc = 0; cyc < 10000; cyc++) {
    // 低电平相：异步存储器组合读出，两次 eval 收敛
    for (int s = 0; s < 2; s++) {
      dut->io_imem_rdata = imem_read(dut->io_imem_addr);
      dut->io_dmem_rdata = dmem_read(dut->io_dmem_addr, dut->io_dmem_size);
      dut->eval();
    }
    if (dut->io_commit_valid) {
      Commit c{dut->io_commit_pc, dut->io_commit_wdata, dut->io_commit_instr,
               dut->io_commit_rd, (bool)dut->io_commit_wen};
      if (matched >= expect.size()) {
        fprintf(stderr, "FAIL: extra commit #%zu pc=%08llx instr=%08x\n",
                matched, (unsigned long long)c.pc, c.instr);
        delete dut;
        return 1;
      }
      const Commit& e = expect[matched];
      if (c.pc != e.pc || c.instr != e.instr || c.rd != e.rd || c.wen != e.wen ||
          (c.wen && c.wdata != e.wdata)) {
        fprintf(stderr,
                "FAIL at commit #%zu:\n  got  pc=%08llx instr=%08x rd=%u wen=%u wdata=%016llx\n"
                "  want pc=%08llx instr=%08x rd=%u wen=%u wdata=%016llx\n",
                matched,
                (unsigned long long)c.pc, c.instr, c.rd, (unsigned)c.wen,
                (unsigned long long)c.wdata,
                (unsigned long long)e.pc, e.instr, e.rd, (unsigned)e.wen,
                (unsigned long long)e.wdata);
        delete dut;
        return 1;
      }
      matched++;
    }
    if (dut->io_halted) { halted = true; break; }
    // 上升沿：数据存储器写入生效
    if (dut->io_dmem_wen)
      dmem_write(dut->io_dmem_addr, dut->io_dmem_wdata, dut->io_dmem_size);
    dut->clock = 1; dut->eval();
    dut->clock = 0; dut->eval();
  }

  bool pass = halted && matched == expect.size();
  if (pass) {
    printf("PASS (%zu commits)\n", matched);
  } else {
    fprintf(stderr, "FAIL: halted=%d matched=%zu/%zu%s\n", (int)halted, matched,
            expect.size(), halted ? "" : " (timeout 10000 cycles)");
  }
  delete dut;
  return pass ? 0 : 1;
}