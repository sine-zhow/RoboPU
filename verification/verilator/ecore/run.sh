# E-Core 定向仿真运行脚本（WSL 侧执行；RV64IMAC RTL，当前定向用例为 RV64I）
# 流程：Verilator 把 build/ECore.sv + tb_ecore.cpp 编译为 obj_dir/ecore_sim，
#       再逐条比对 commit 迹（hex 镜像 + 期望 trace）。
# 前置：仓库根已执行 mill hardware.runMain hardware.Elaborate build 生成 build/ECore.sv。
# 用法: bash run.sh <hex相对仓库根路径> <trace相对仓库根路径>
# 例:   bash run.sh verification/tests/ecore/smoke_rv64i.hex verification/tests/ecore/smoke_rv64i.trace
# 超时：Verilator 构建 120s、仿真 30s；退出码取自 ecore_sim（0=PASS 1=FAIL 2=输入错误）。
set -euo pipefail
cd "$(dirname "$0")"
ROOT=../../..

if [ ! -f "$ROOT/build/ECore.sv" ]; then
  echo "缺少 build/ECore.sv —— 先在仓库根执行:" >&2
  echo "  mill hardware.runMain hardware.Elaborate build" >&2
  exit 2
fi

# 1. 编译生成 sim（每次重建；输出到 obj_dir/）
timeout 120 verilator --cc --exe --build -j 0 --top-module ECore \
  -Mdir obj_dir -Wno-fatal -I"$ROOT/build" \
  "$ROOT/build/ECore.sv" tb_ecore.cpp -o ecore_sim >&2


# 2. 运行定向迹差分（hex 与期望 trace 路径均相对仓库根）
timeout 30 ./obj_dir/ecore_sim "$ROOT/$1" "$ROOT/$2"