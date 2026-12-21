#!/usr/bin/env bash
# riscv-tests 回归（WSL 侧执行）：SUITE 选择套件（rv64ui / rv64um / rv64ua / rv64uc）
# 官方测试体（reference/riscv-tests/isa/$SUITE/*.S）+ 最小 CSR-free 环境
# （verification/riscv-tests-env/：riscv_test.h + link.ld，无 M 态/CSR/陷阱）
# 判定：Verilator 统一存储 tb（tb_ecore_rvtests.cpp）监视 tohost store：
#   低 32 位==1 → PASS；== (testnum<<1)|1 → FAIL(testnum)。
# 前置：reference/riscv-tests 已克隆并初始化 env 子模块；riscv64-unknown-elf-gcc 可用。
# 用法: bash run_rvtests.sh                 # 全量 rv64ui（55 测试）
#       bash run_rvtests.sh add addi        # 只跑指定测试
#       SUITE=rv64um bash run_rvtests.sh    # 跑 M 扩展套件（13 测试，march=rv64im）
#       SUITE=rv64ua bash run_rvtests.sh    # 跑 A 扩展套件（19 测试，march=rv64ima）
#       SUITE=rv64uc bash run_rvtests.sh    # 跑 C 扩展套件（1 测试，march=rv64imac）
# 超时：mill elaborate 300s、Verilator 构建 180s、单测试编译 60s、单测试仿真 60s。
# 退出码：0=全部通过；非 0=存在 FAIL/COMPILE-FAIL/NO-TOSHOST。
set -euo pipefail
cd "$(dirname "$0")"
ROOT=../../..
SUITE="${SUITE:-rv64ui}"
TESTS_SRC="$ROOT/reference/riscv-tests/isa/$SUITE"
ENV_DIR="$ROOT/verification/riscv-tests-env"
MACROS="$ROOT/reference/riscv-tests/isa/macros/scalar"
OUT="$ROOT/build/rvtests/$SUITE"
mkdir -p "$OUT"

GCC=riscv64-unknown-elf-gcc
OBJCOPY=riscv64-unknown-elf-objcopy
NM=riscv64-unknown-elf-nm

# 1. elaborate（ECore.sv 缺失或 RTL 更新时）
if [ ! -f "$ROOT/build/ECore.sv" ] || [ "$ROOT/hardware/cores/ecore/ECore.scala" -nt "$ROOT/build/ECore.sv" ]; then
  echo "== mill elaborate ==" >&2
  (cd "$ROOT" && timeout 300 mill hardware.runMain hardware.Elaborate build) >&2
fi

# 2. Verilator 构建 rvtests tb（源码更新时重建）
if [ ! -x obj_dir_rv/ecore_rv_sim ] || [ tb_ecore_rvtests.cpp -nt obj_dir_rv/ecore_rv_sim ] || [ "$ROOT/build/ECore.sv" -nt obj_dir_rv/ecore_rv_sim ]; then
  echo "== verilator build ==" >&2
  timeout 180 verilator --cc --exe --build -j 0 --top-module ECore \
    -Mdir obj_dir_rv -Wno-fatal -I"$ROOT/build" \
    "$ROOT/build/ECore.sv" tb_ecore_rvtests.cpp -o ecore_rv_sim >&2
fi

# 3. 测试列表：参数指定或全量
if [ "$#" -gt 0 ]; then
  names=("$@")
else
  names=()
  for src in "$TESTS_SRC"/*.S; do names+=("$(basename "$src" .S)"); done
fi

pass=0; fail=0; failed=""
for name in "${names[@]}"; do
  src="$TESTS_SRC/$name.S"
  if [ ! -f "$src" ]; then echo "SKIP $name (no source)"; continue; fi
  elf="$OUT/$SUITE-p-$name"
  case "$SUITE" in
    rv64um) march=rv64im ;;
    rv64ua) march=rv64ima ;;
    rv64uc) march=rv64imac ;;
    *)      march=rv64i ;;
  esac
  [ "$name" = fence_i ] && march=rv64i_zifencei  # fence.i 属 Zifencei 扩展
  if ! timeout 60 $GCC -march=$march -mabi=lp64 -static -mcmodel=medany -fvisibility=hidden \
      -nostdlib -nostartfiles -I"$ENV_DIR" -I"$MACROS" -T"$ENV_DIR/link.ld" \
      "$src" -o "$elf" 2>"$OUT/$name.compile.log"; then
    echo "COMPILE-FAIL $SUITE-p-$name (see $OUT/$name.compile.log)"
    fail=$((fail+1)); failed="$failed $name(compile)"; continue
  fi
  $OBJCOPY -O binary "$elf" "$elf.bin"
  tohost=$($NM "$elf" | awk '$3=="tohost"{print $1}')
  if [ -z "$tohost" ]; then echo "NO-TOSHOST $SUITE-p-$name"; fail=$((fail+1)); failed="$failed $name(tohost)"; continue; fi
  printf '%-16s ' "$SUITE-p-$name"
  if timeout 60 ./obj_dir_rv/ecore_rv_sim "$elf.bin" "$tohost"; then
    pass=$((pass+1))
  else
    fail=$((fail+1)); failed="$failed $name"
  fi
done

echo "== $SUITE: PASS=$pass FAIL=$fail =="
if [ -n "$failed" ]; then echo "failed:$failed"; fi
[ "$fail" -eq 0 ]