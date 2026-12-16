# dashboard — 设计目标与项目进展看板

RoboRV-X1 的单页可视化看板：设计目标（KPI / 核心组成 / 带宽决策 / 三平面 NoC / 功耗 / X1+ 演进）与项目进展（M0～M6 里程碑、R1～R4 支线、模块状态矩阵、阻塞项、最近提交）。

## 技术栈

- Vite + 原生 TypeScript，无运行时依赖；图表为手写 SVG / CSS。
- dev 依赖仅 `vite`、`typescript`（安装已获用户批准，2026-12-17）。

## 运行

```powershell
cd dashboard
npm install        # 首次
npm run dev        # 开发服务器（默认 http://localhost:5173）
npm run build      # tsc --noEmit 类型检查 + vite build → dist/
npm run preview    # 预览构建产物
```

`dist/` 使用相对 base，可直接静态部署或从任意子路径打开。

## 数据维护

数据为**静态快照**（非运行时解析 Markdown），集中在 `src/data.ts`：

- 来源：`progress/STATUS.md`、`progress/ROADMAP.md`、根 `README.md`、`docs/specs/`。
- 当前快照：2026-12-16，提交 `304c41c`。
- 仓库文档变更后：同步修改 `src/data.ts`（含 `snapshot.date` / `snapshot.commit`），重新构建。

## 文件

| 文件 | 职责 |
|---|---|
| `src/data.ts` | 类型定义 + 全部快照数据 |
| `src/charts.ts` | SVG 图表生成（核心组成环形图） |
| `src/main.ts` | 页面渲染（模板字符串，无框架运行时） |
| `src/style.css` | 深色主题、布局、动画、响应式 |