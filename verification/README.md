# verification — 验证

**工具链**：WSL 侧 Verilator 5.032 + g++ 15（x86 仿真宿主）；差分测试参考模型用 QEMU（Windows scoop 版或 WSL apt 版 qemu-system-riscv 10.2.1）。

## 子目录

| 目录 | 内容 |
|---|---|
| `benches/` | 分模块 testbench（C++ / SystemVerilog），与 `hardware/` 子目录对应 |
| `difftest/` | RTL vs QEMU 差分测试框架（参考 ysyx difftest 思路，自研适配） |
| `riscv-tests/` | 标准指令集测试，后续以 git submodule 引入，勿手工复制源码 |
| `formal/` | 形式化验证（实时域有界延迟等性质） |

## 约定

- 仿真中间产物（obj_dir、波形 .vcd/.fst）一律输出到仓库根 `build/`。
- 每个 testbench 必须有明确通过/失败判据与超时，禁止无断言测试。
- 实时性验收不能只报平均/P99 延迟，需最坏情况分析（见 README 第十五章）。
