// Minimal CSR-free test environment for E-Core Stage0 (single-cycle RV64I).
// 适配官方 riscv-tests 的 rv64ui 测试体（isa/rv64ui/*.S + isa/macros/scalar/test_macros.h）。
// 官方 env/p 的启动/通过-失败路径依赖 CSR（mcause/mtvec/mstatus/PMP/satp）、ecall/mret 陷阱，
// Stage0 尚无 M 态/CSR/陷阱支持，故用本最小环境替换：
//   - 启动仅初始化寄存器与栈指针，顺序落入测试体；
//   - RVTEST_PASS/FAIL 直接 store 到 tohost（1=通过，(testnum<<1)|1=失败），随后自旋；
//   - testbench 监视 tohost 写入判定 PASS/FAIL（见 tb_ecore_rvtests.cpp）。
// 待 Stage 引入 M 态/CSR/陷阱后，可切回官方 env/p 跑完整 riscv-tests。
#ifndef ENV_MINIMAL_RV64I_H
#define ENV_MINIMAL_RV64I_H

#define TESTNUM gp

// 各 RVTEST_RV*U 变体：init 宏置空（无 FP/Vector/CSR 使能）。
#define RVTEST_RV64U   .macro init; .endm
#define RVTEST_RV32U   .macro init; .endm
#define RVTEST_RV64UF  .macro init; .endm
#define RVTEST_RV32UF  .macro init; .endm
#define RVTEST_RV64UV  .macro init; .endm
#define RVTEST_RV64UVX .macro init; .endm
#define RVTEST_RV64M   .macro init; .endm
#define RVTEST_RV64S   .macro init; .endm
#define RVTEST_RV32M   .macro init; .endm
#define RVTEST_RV32S   .macro init; .endm

#define INIT_XREG \
  li x1, 0;  li x2, 0;  li x3, 0;  li x4, 0;  li x5, 0;  li x6, 0;  \
  li x7, 0;  li x8, 0;  li x9, 0;  li x10, 0; li x11, 0; li x12, 0; \
  li x13, 0; li x14, 0; li x15, 0; li x16, 0; li x17, 0; li x18, 0; \
  li x19, 0; li x20, 0; li x21, 0; li x22, 0; li x23, 0; li x24, 0; \
  li x25, 0; li x26, 0; li x27, 0; li x28, 0; li x29, 0; li x30, 0; \
  li x31, 0;

#define RVTEST_CODE_BEGIN \
  .section .text.init;      \
  .align 6;                 \
  .globl _start;            \
_start:                     \
  j reset_vector;           \
  .align 2;                 \
reset_vector:               \
  INIT_XREG;                \
  la sp, _stack_top;        \
  li TESTNUM, 0;            \
  init;                     \
  /* 顺序落入紧随其后的测试体（同处 .text.init 段） */

#define RVTEST_CODE_END \
  j .   /* 不可达：TEST_PASSFAIL 已以 PASS/FAIL 自旋收尾 */

#define RVTEST_PASS \
  fence;                 \
  li TESTNUM, 1;         \
  la t0, tohost;         \
  li t1, 1;              \
  sw t1, 0(t0);          \
  sw zero, 4(t0);        \
1: j 1b

#define RVTEST_FAIL \
  fence;                 \
1: beqz TESTNUM, 1b;     \
  sll TESTNUM, TESTNUM, 1; \
  or TESTNUM, TESTNUM, 1;  \
  la t0, tohost;           \
  sw TESTNUM, 0(t0);       \
  sw zero, 4(t0);          \
2: j 2b

#define EXTRA_DATA
#define RVTEST_DATA_BEGIN \
  EXTRA_DATA                                          \
  .pushsection .tohost,"aw",@progbits;                \
  .align 6; .global tohost; tohost: .dword 0; .size tohost, 8;     \
  .align 6; .global fromhost; fromhost: .dword 0; .size fromhost, 8; \
  .popsection;                                        \
  .align 4; .global begin_signature; begin_signature:

#define RVTEST_DATA_END .align 4; .global end_signature; end_signature:

#endif