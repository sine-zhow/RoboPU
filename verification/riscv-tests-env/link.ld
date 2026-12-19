/* Minimal linker script for E-Core Stage0 riscv-tests (CSR-free env).
 * 布局与官方 env/p/link.ld 一致：.text.init @0x80000000，.tohost @0x80001000。
 * 末尾追加栈空间并定义 _stack_top（最小环境启动用）。 */
OUTPUT_ARCH( "riscv" )
ENTRY(_start)

SECTIONS
{
  . = 0x80000000;
  .text.init : { *(.text.init) }
  . = ALIGN(0x1000);
  .tohost : { *(.tohost) }
  . = ALIGN(0x1000);
  .text : { *(.text) }
  . = ALIGN(0x1000);
  .data : { *(.data) }
  .bss : { *(.bss) }
  . = ALIGN(16);
  . += 0x2000;
  _stack_top = .;
  _end = .;
}