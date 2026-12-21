// E-Core riscv-tests 回归 testbench（支持 rv64ui / rv64um / rv64ua / rv64uc）
// 被测：hardware/cores/ecore/ECore.scala（Stage0~Stage3 单周期 RV64IMAC）
// 存储模型：统一字节可寻址存储 2 MiB @0x80000000，imem/dmem 共用同一数组；
//   * imem 4 字节字节粒度读：支持 RVC 2 字节对齐 PC 与跨 64 位字边界取指；
//   * dmem 字节粒度读写：理想存储吸收非对齐访问（RTL 未实现对齐拆分的验收留待后续）；
//   * fence.i 为 nop，自修改代码通过共享同一数组生效（仅 testbench 语义）。
// 判决：监视对 tohost 的 store —— 低 32 位 ==1 → PASS；==(testnum<<1)|1 → FAIL(testnum)。
// 时序契约：低电平相驱动 imem/dmem 组合读并用两次 eval() 收敛；dmem 写在本周期
//   上升沿前由 tb 执行（与 RTL 单周期/异步存储假设对应）。
// 与 tb_ecore.cpp（commit 迹差分）互补：本 tb 用官方 riscv-tests 自检语义判 PASS/FAIL。
// 用法: ecore_rv_sim <program.bin> <tohost_hex_addr> [--trace]
// 退出码: 0=PASS 1=FAIL 2=输入错误。超时上限 1,000,000 周期（防死循环）。
// 已知限制：tohost 判定只看低 32 位；内存越界读返回 0、写丢弃且不报告；无异常/CSR 模型。
#include "VECore.h"
#include "verilated.h"
#include <cstdint>
#include <cstdio>
#include <cstdlib>
#include <cstring>
#include <vector>

static constexpr uint64_t MEM_BASE = 0x80000000ULL;
static constexpr size_t MEM_WORDS = 262144; // 2 MiB / 8（64 位字数组）
static uint64_t mem[MEM_WORDS];             // imem/dmem 共享，小端字节序
static uint64_t g_tohost = 0;               // tohost 地址（来自 nm 符号，8 字节对齐）
static long g_tohost_val = -1;              // -1 = 尚未写入非零值；>0 = 已写入判决值

// 把 ELF 的 .bin 载入 mem 的低地址端（小端）；超出 2 MiB 视为输入错误。
// 注意：不解析 ELF，期望输入为 objcopy -O binary 产出的平坦镜像。
static bool load_bin(const char* path) {
  FILE* f = fopen(path, "rb");
  if (!f) { fprintf(stderr, "cannot open bin: %s\n", path); return false; }
  std::vector<uint8_t> bytes;
  uint8_t buf[4096];
  size_t n;
  while ((n = fread(buf, 1, sizeof buf, f)) > 0)
    bytes.insert(bytes.end(), buf, buf + n);
  fclose(f);
  if (bytes.size() > MEM_WORDS * 8) { fprintf(stderr, "bin too large\n"); return false; }
  for (size_t i = 0; i < bytes.size(); i++)
    mem[i >> 3] |= (uint64_t)bytes[i] << (8 * (i & 7));
  return true;
}

static uint32_t imem_read(uint64_t addr) {
  if (addr < MEM_BASE) return 0;
  uint64_t off = addr - MEM_BASE;
  if (off + 4 > MEM_WORDS * 8) return 0;
  uint32_t v = 0;
  for (unsigned i = 0; i < 4; i++) {
    uint64_t b = off + i;
    v |= (uint32_t)((mem[b >> 3] >> (8 * (b & 7))) & 0xFF) << (8 * i);
  }
  return v; // 字节粒度取指：支持 RVC 的 2 字节对齐 PC 与跨字边界
}

// 返回零扩展原始位（已移到 LSB）；符号扩展由核内按 funct3 完成。
// 字节粒度读：可跨 64 位字边界。理想存储模型吸收非对齐访问（dmem 接口契约之下），
// 真实 LSU 拆分/陷阱仿真留待后续 Stage；RTL 只保证 addr/size 正确。
static uint64_t dmem_read(uint64_t addr, uint32_t size) {
  if (addr < MEM_BASE) return 0;
  uint64_t off = addr - MEM_BASE;
  unsigned width = 1u << size; // 0=byte 1=half 2=word 3=dword
  if (off + width > MEM_WORDS * 8) return 0;
  uint64_t v = 0;
  for (unsigned i = 0; i < width; i++) {
    uint64_t b = off + i;
    v |= (uint64_t)((mem[b >> 3] >> (8 * (b & 7))) & 0xFF) << (8 * i);
  }
  return v;
}

static void dmem_write(uint64_t addr, uint64_t wdata, uint32_t size) {
  if (addr < MEM_BASE) return;
  uint64_t off = addr - MEM_BASE;
  unsigned width = 1u << size;
  if (off + width > MEM_WORDS * 8) return;
  for (unsigned i = 0; i < width; i++) {
    uint64_t b = off + i;
    size_t idx = (size_t)(b >> 3);
    unsigned bo = (unsigned)(b & 7);
    uint64_t byte = (wdata >> (8 * i)) & 0xFF;
    mem[idx] = (mem[idx] & ~(0xFFULL << (8 * bo))) | (byte << (8 * bo));
  }
  // tohost 监视：任意写覆盖到 tohost 地址后读回其低 32 位，首次非零即锁定判决值
  // （1=PASS；其余 >1 形如 (testnum<<1)|1=FAIL）；后续写入不再改变判决。
  if (addr <= g_tohost && g_tohost < addr + width) {
    size_t tidx = (size_t)((g_tohost - MEM_BASE) >> 3);
    if (tidx < MEM_WORDS) {
      uint32_t v = (uint32_t)mem[tidx];
      if (v != 0) g_tohost_val = (long)v;
    }
  }
}

int main(int argc, char** argv) {
  if (argc < 3) {
    fprintf(stderr, "usage: %s <program.bin> <tohost_hex_addr> [--trace]\n", argv[0]);
    return 2;
  }
  bool trace = argc > 3 && strcmp(argv[3], "--trace") == 0;
  g_tohost = strtoull(argv[2], nullptr, 16);
  if (g_tohost < MEM_BASE || g_tohost >= MEM_BASE + MEM_WORDS * 8 || (g_tohost & 7)) {
    fprintf(stderr, "bad tohost addr: %s\n", argv[2]);
    return 2;
  }
  Verilated::commandArgs(argc, argv);
  if (!load_bin(argv[1])) return 2;

  auto dut = new VECore;
  dut->clock = 0;
  dut->reset = 1;
  dut->io_imem_rdata = 0;
  dut->io_dmem_rdata = 0;
  dut->eval();
  dut->clock = 1; dut->eval();
  dut->clock = 0; dut->reset = 0; dut->eval();

  size_t commits = 0;
  int cyc = 0;
  // 主循环（每个迭代 = 1 个周期）：
  //   低电平相：组合读 imem/dmem，两次 eval 让"读地址→读数据→新地址"链收敛；
  //   采样 commit（trace）；
  //   上升沿前：若 dmem.wen 则先由 tb 写入内存（模拟同步写生效）；
  //   上升沿：RTL 更新 PC/寄存器堆/预约状态。
  for (; cyc < 1000000; cyc++) {
    // 低电平相：异步存储器组合读出，两次 eval 收敛
    for (int s = 0; s < 2; s++) {
      dut->io_imem_rdata = imem_read(dut->io_imem_addr);
      dut->io_dmem_rdata = dmem_read(dut->io_dmem_addr, dut->io_dmem_size);
      dut->eval();
    }
    if (dut->io_commit_valid) {
      if (trace)
        fprintf(stderr, "[%7d] pc=%08llx instr=%08x rd=%u wen=%u wdata=%016llx\n",
                cyc, (unsigned long long)dut->io_commit_pc, dut->io_commit_instr,
                dut->io_commit_rd, (unsigned)dut->io_commit_wen,
                (unsigned long long)dut->io_commit_wdata);
      commits++;
    }
    if (g_tohost_val >= 0) break;
    if (dut->io_halted) {
      fprintf(stderr, "FAIL: ebreak/halted without tohost (commits=%zu cyc=%d)\n", commits, cyc);
      delete dut;
      return 1;
    }
    // 上升沿：数据存储器写入生效
    if (dut->io_dmem_wen)
      dmem_write(dut->io_dmem_addr, dut->io_dmem_wdata, dut->io_dmem_size);
    dut->clock = 1; dut->eval();
    dut->clock = 0; dut->eval();
  }

  int rc;
  if (g_tohost_val == 1) {
    printf("PASS (%zu commits, %d cycles)\n", commits, cyc);
    rc = 0;
  } else if (g_tohost_val > 1) {
    fprintf(stderr, "FAIL: tohost=0x%lx → test #%ld failed (commits=%zu cyc=%d)\n",
            g_tohost_val, (g_tohost_val - 1) >> 1, commits, cyc);
    rc = 1;
  } else {
    fprintf(stderr, "FAIL: timeout 1000000 cycles, no tohost write (commits=%zu)\n", commits);
    rc = 1;
  }
  delete dut;
  return rc;
}