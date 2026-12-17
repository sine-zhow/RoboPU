#!/usr/bin/env bash
# E-Core Stage0 仿真运行脚本（WSL 侧执行）
# 用法: bash run.sh <hex相对仓库根路径> <trace相对仓库根路径>
# 例:   bash run.sh verification/tests/ecore/smoke_rv64i.hex verification/tests/ecore/smoke_rv64i.trace
set -euo pipefail
cd "$(dirname "$0")"
ROOT=../../..

if [ ! -f "$ROOT/build/ECore.sv" ]; then
  echo "缺少 build/ECore.sv —— 先在仓库根执行:" >&2
  echo "  mill hardware.runMain hardware.Elaborate build" >&2
  exit 2
fi

timeout 120 verilator --cc --exe --build -j 0 --top-module ECore \
  -Mdir obj_dir -Wno-fatal -I"$ROOT/build" \
  "$ROOT/build/ECore.sv" tb_ecore.cpp -o ecore_sim >&2

timeout 30 ./obj_dir/ecore_sim "$ROOT/$1" "$ROOT/$2"