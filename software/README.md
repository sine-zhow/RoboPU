# software — 运行在芯片上的软件

**工具链**：RISC-V 交叉工具链（**待安装**，见 AGENTS.md 待安装清单）；构建宿主在 WSL 侧。
编译产物输出到仓库根 `build/`。

## 子目录

| 目录 | 内容 |
|---|---|
| `bootrom/` | 启动 ROM 代码 |
| `firmware/` | OpenSBI / U-Boot 适配 |
| `rtos/` | RT-Core 实时应用（Zephyr / FreeRTOS / 裸机） |
| `linux/` | Linux 驱动、设备树 |
| `libs/` | RVV 优化库（BLAS / Eigen / FFT / 小矩阵 …） |
| `benchmarks/` | 机器人专属基准测试（实时抖动、控制环延迟、Batch=1 推理 …） |

## 约定

- 实时路径代码（rtos/）禁止动态内存分配、无界队列、依赖 Linux 调度的操作。
- 外部大型项目（OpenSBI、U-Boot、Zephyr 等）以 submodule 或补丁形式引入 `third_party/`，本目录只放自研与适配代码。
