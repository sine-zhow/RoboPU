# models — 算法与数值模型（RTL 之前）

先建模验证算法与数值，再落 RTL。三个子目录绑定不同工具，互不混用：

| 目录 | 工具 | 用途 |
|---|---|---|
| `wolfram/` | Windows Wolfram Engine 15（`wolframscript -file`） | 数值计算验证：动力学、滤波、CORDIC 精度、 Roofline 分析 |
| `python/` | Windows `uv run`（脚本内联依赖声明） | 算法建模、数据可视化、仿真结果分析 |
| `cuda/` | CUDA（**Toolkit 待安装**；GPU 为 RTX 5070 Ti） | GPU 加速实验：大规模并行算法原型 |

## 约定

- Python 脚本用 uv 内联元数据声明依赖，不建全局环境；新增第三方依赖先经用户批准。
- 模型输出（图、数据）放仓库根 `build/` 或 `tmp/`，不入本目录。
- 模型结论若影响架构决策，写入 `docs/adr/`。
