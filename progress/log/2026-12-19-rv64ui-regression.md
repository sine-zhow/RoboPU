# 2026-12-19 rv64ui 全量回归 55/55 通过（第 7 篇）

## 本次完成

- **工具链解除阻塞**：用户已在 WSL 安装 `gcc-riscv64-unknown-elf` 14.2.0（apt）；todo#26 完成。
- **测试源就位**：`reference/riscv-tests` 浅克隆（riscv-software-src，新版布局 isa/rv64ui/*.S）；env 子模块经 `git submodule update --init env` 获取（6de71edb）。教训：riscv-test-env 在 github.com/riscv 组织，错误组织 URL 曾致两次克隆超时；残留垃圾目录 reference/riscv-test-env（2 文件 28B）已按授权三步校验后删除。
- **最小 CSR-free 环境**：`verification/riscv-tests-env/riscv_test.h + link.ld`——官方 env/p 依赖 M 态 CSR/ecall/mret，Stage0 不支持；最小环境仅初始化寄存器/栈后落入测试体，PASS/FAIL 直接 store tohost。官方测试体零改动。
- **回归 tb + 脚本**：`verification/verilator/ecore/tb_ecore_rvtests.cpp`（2 MiB 统一字节粒度存储、tohost 判决、1M 周期超时、--trace）+ `run_rvtests.sh`（elaborate→verilator→编译 55 测试→逐个运行，支持子集参数）。
- **ADR-0005** 成文（D1 reference 克隆 / D2 最小环境 / D3 tohost tb / D4 理想存储吸收非对齐的能力边界声明 / D5 编译配方）；verification/README.md 增补回归用法。

## 验证证据（红→绿）

- 首轮全量：**48 PASS / 7 FAIL**（fence_i 编译失败；ld_st/ma_data/sb/sh/st_ld/sw 运行失败）。
- 修复后复跑失败子集：6/7 通过，仅余 ma_data（跨字边界 ld）。
- 存储模型改字节粒度后全量：**rv64ui 55/55 PASS**；smoke 复跑 PASS (11 commits)；directed full 复跑 PASS (94 commits)。
- **RTL 零改动**——7 个失败全部是测试基础设施缺陷：
  1. 两个 tb 的 dmem_write 未把 LSB 对齐 wdata 移入字节道（bo≠0 写错/写零；smoke 仅测 bo=0 故潜伏至今）；
  2. 字粒度读模型无法跨 64 位字边界（ma_data test#9 ld 跨界）；
  3. fence.i 需 `-march=rv64i_zifencei`。

## 关键决策

- **ma_data 通过 ≠ RTL 具备非对齐硬件支持**：非对齐由 tb 理想存储模型吸收（dmem 接口契约之下）；真实 LSU 拆分/陷阱仿真后续 Stage 实现后须重新验收（ADR-0005 D4 显式声明，防误读）。
- 测试源不入库不手工复制（reference/ gitignored 克隆，与 5 参考核同模式）；verification/riscv-tests/ 骨架保留待未来 submodule。
- `.gitignore` 增 `obj_dir_rv/`（新 Verilator 产物目录）。

## 提交

- 代码+文档提交（tb/env/脚本/ADR-0005/README/.gitignore）与本篇进展记录同批入库，哈希见 STATUS。

## 阻塞与下一步

- rv64um/rv64ua/rv64uc 回归待 M/A/C 扩展（todo#24）；rv64mi 待 CSR/陷阱。
- QEMU 差分（commit 迹对拍）仍未建，当前回归靠官方测试自检语义。
- 下一步建议：M 扩展（Stage1）或先建 QEMU 差分框架。