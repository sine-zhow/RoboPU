# scripts — 构建 / 仿真 / CI 辅助脚本

- Windows 侧 Python 脚本用 `uv run` 执行（内联依赖声明）。
- WSL 侧 shell 脚本负责 Chisel 构建、Verilator 仿真调度；从 Windows 调用时注意 SDKMAN 非交互 PATH 问题（见 AGENTS.md）。
- 脚本产生的中间文件写仓库根 `build/`，临时文件写 `tmp/`。
- 一切阻塞操作必须带超时；长任务用后台 + 日志轮询，不要同步等待。
