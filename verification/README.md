# verification — 验证

**工具链**：WSL 侧 Verilator 5.032 + g++ 15（x86 仿真宿主）；差分测试参考模型用 QEMU（Windows scoop 版或 WSL apt 版 qemu-system-riscv 10.2.1）。

## 子目录

| 目录 | 内容 |
|---|---|
| `benches/` | 分模块 testbench（C++ / SystemVerilog），与 `hardware/` 子目录对应 |
| `difftest/` | RTL vs QEMU 差分测试框架（参考 ysyx difftest 思路，自研适配） |
| `riscv-tests/` | 预留骨架。官方测试源现克隆于 `reference/riscv-tests`（gitignored，与参考核同模式），经 `verilator/ecore/run_rvtests.sh` 运行，见 ADR-0005 |
| `riscv-tests-env/` | 最小 CSR-free 测试环境（riscv_test.h + link.ld），适配官方 rv64ui/rv64um/rv64ua/rv64uc 测试体到 Stage0（无 M 态/CSR/陷阱） |
| `formal/` | 形式化验证（实时域有界延迟等性质） |

## E-Core 指令集回归（WSL 侧）

```bash
# 前置：reference/riscv-tests 克隆（含 env 子模块）+ riscv64-unknown-elf-gcc
git clone --depth 1 https://github.com/riscv-software-src/riscv-tests reference/riscv-tests
git -C reference/riscv-tests submodule update --init env

mill hardware.runMain hardware.Elaborate build          # 生成 build/ECore.sv
bash verification/verilator/ecore/run_rvtests.sh        # 全量 rv64ui（55 测试）
SUITE=rv64um bash verification/verilator/ecore/run_rvtests.sh  # 全量 rv64um（13 测试，M 扩展）
SUITE=rv64ua bash verification/verilator/ecore/run_rvtests.sh  # 全量 rv64ua（19 测试，A 扩展）
SUITE=rv64uc bash verification/verilator/ecore/run_rvtests.sh  # 全量 rv64uc（1 测试，C 扩展）
bash verification/verilator/ecore/run_rvtests.sh add sw # 只跑指定测试
bash verification/verilator/ecore/run.sh verification/tests/ecore/smoke_rv64i.hex verification/tests/ecore/smoke_rv64i.trace
```

判定语义：官方测试体自检后 store 到 tohost（1=PASS，(testnum<<1)|1=FAIL），tb 监视判决；
统一字节粒度存储模型吸收非对齐访问（RTL  misaligned 硬件支持另行验收，见 ADR-0005 D4）。
取指为字节粒度 4 字节读取，支持 RVC 的 2 字节对齐 PC 与跨字边界取指。

## 约定

- 仿真中间产物（obj_dir、波形 .vcd/.fst）一律输出到仓库根 `build/`。
- 每个 testbench 必须有明确通过/失败判据与超时，禁止无断言测试。
- 实时性验收不能只报平均/P99 延迟，需最坏情况分析（见 README 第十五章）。
