# ADR-0005：rv64ui 回归环境（最小 CSR-free env + tohost 判决 + 理想存储模型）

- **状态**：已接受（Accepted）
- **日期**：2026-12-19
- **关联**：ADR-0003（E-Core Stage0 单周期核）；`verification/riscv-tests-env/`、`verification/verilator/ecore/run_rvtests.sh`
- **适用**：E-Core Stage0 的 RV64I 指令集回归；后续 Stage 引入 M 态/CSR/陷阱后需复审 D2/D4

## 背景

用户已在 WSL 安装 `gcc-riscv64-unknown-elf` 14.2.0（apt，bare-metal newlib），解除 riscv-tests 回归阻塞。
官方 riscv-tests 的 `env/p` 启动与通过/失败路径依赖 M 态 CSR（mcause/mtvec/mstatus/PMP/satp/mepc）与
ecall/mret 陷阱；Stage0 单周期核无 CSR/陷阱支持，直接跑官方 env 不可行。需要一条不改动官方测试体、
又能如实反映 Stage0 能力边界的回归路径。

## 决策

### D1：测试源用 reference/ 克隆，不入库、不手工复制

官方 `riscv-software-src/riscv-tests` 浅克隆到 `reference/riscv-tests`（gitignored，与 5 个参考核同模式）；
env 子模块经 `git submodule update --init env` 获取（注意：riscv-test-env 仓库在 github.com/**riscv** 组织，
不是 riscv-software-src——错误组织 URL 曾导致克隆超时）。`verification/riscv-tests/` 骨架保留，
未来如需固定版本可转 submodule。理由：遵守 verification/README「勿手工复制源码」约定；测试源可追溯上游。

### D2：最小 CSR-free 环境适配官方测试体

`verification/riscv-tests-env/riscv_test.h + link.ld`：
- 启动仅 INIT_XREG + 栈指针（_stack_top，link.ld 末尾 0x2000 栈区）+ TESTNUM=0，顺序落入测试体；
- RVTEST_PASS/FAIL 直接 store 到 tohost（1=PASS；(testnum<<1)|1=FAIL）后自旋，无 ecall/CSR；
- 布局与官方 env/p/link.ld 一致：.text.init@0x80000000 → .tohost（页对齐，通常 0x80001000）→ .text/.data/.bss；
  tohost 实际地址以 nm 为准传入 tb；
- 官方测试体（isa/rv64ui/*.S）与宏（isa/macros/scalar/test_macros.h）原样使用，零改动。
引入 M 态/CSR/陷阱后切回官方 env/p，届时本最小环境退役。

### D3：统一存储 tohost 判决 tb

`tb_ecore_rvtests.cpp`：2 MiB 统一字节可寻址存储 @0x80000000（imem/dmem 同一数组），
天然支持 fence.i 自修改代码；监视覆盖 tohost 低 32 位的非零 store 判决；1,000,000 周期超时；
`--trace` 输出 commit 迹辅助调试。与 commit 迹差分 tb（tb_ecore.cpp）互补。

### D4：理想存储模型吸收非对齐访问（能力边界声明）

dmem 读写改为字节粒度、可跨 64 位字边界。这是 **dmem 接口契约之下的测试台能力**：
RTL 只负责发出正确 addr/size，非对齐拆分由模型吸收。**ma_data 通过不代表 RTL 具备非对齐硬件支持**；
真实 LSU 拆分或陷阱仿真在后续 Stage 实现后必须重新验收 ma_data。理由：Stage0 单周期单访存口
无法一拍完成跨字访问，而 RV64I 回归不应被存储模型的字对齐假设卡住。

### D5：编译配方

`-march=rv64i -mabi=lp64 -static -mcmodel=medany -fvisibility=hidden -nostdlib -nostartfiles`；
fence_i 单独用 `-march=rv64i_zifencei`（fence.i 属 Zifencei 扩展，rv64i 不含）。

## 后果

- **验证证据（2026-12-19）**：rv64ui 全量 **55/55 PASS**（run_rvtests.sh）；smoke 11 commits PASS；
  directed full 94 commits PASS（tb_ecore.cpp 存储模型同步修改后复跑）。
- **RTL 零改动**：首轮 48/55，7 个失败全部定位为测试基础设施缺陷——
  ① 两个 tb 的 dmem_write 均未把 LSB 对齐的 wdata 移入字节道（bo≠0 时写错/写零，smoke 仅测 bo=0 故潜伏）；
  ② 字粒度读模型无法跨 64 位字边界（ma_data ld 跨界）；③ fence.i 缺 zifencei 编译标志。
- 正面：官方自检语义 + 统一存储给出可重复的全量 RV64I 回归；为 M/A/C 扩展（rv64um/ua/uc）铺路。
- 负面/风险：最小环境与官方 env 行为有差异（陷阱路径未测）；ma_data 的通过依赖 D4 模型假设，
  存在「测试台能力被误读为硬件能力」的风险，已在 tb 注释与本 ADR 显式声明；
  rv64mi（M 态机器模式测试）在 Stage0 不可跑，需 CSR/陷阱支持。