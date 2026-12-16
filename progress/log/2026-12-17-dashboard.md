# 2026-12-17 设计目标与项目进展可视化看板（第 4 篇）

## 本次完成

- 新增 `dashboard/`：Vite + 原生 TypeScript 单页看板，无运行时依赖（dev 依赖仅 vite、typescript，安装已获用户批准）。
- 设计目标区：KPI 卡片 ×6、14 核组成环形图（P4/E4/RT4/Safety2）、6400→8533 带宽决策图（67 GB/s 需求线、93.47% vs 70.1% 利用率）、RoboLink 三平面 NoC 示意、功耗预算对比（25 W vs 26.2～30.3 W）、X1+ 演进卡片。
- 项目进展区：M0～M6 里程碑时间线（M0 进行中）、R1～R4 支线卡片、模块状态矩阵（10 行）、阻塞项 ×2、最近提交 ×5。
- 数据为**静态快照**（2026-12-16 / 304c41c），集中于 `dashboard/src/data.ts`；维护方式见 `dashboard/README.md`（文档变更后手工同步 data.ts 并重建）。
- `.gitignore` 追加 `node_modules/`、`dist/`。

## 关键决策

- **技术栈选 Vite + 原生 TS**（经 ask_user_question 批准）：图表手写 SVG/CSS，避免 React/图表库运行时依赖；构建产物 JS 15 KB / CSS 9.8 KB（gzip 6.5/2.8 KB）。
- **静态快照而非运行时解析 Markdown**：浏览器端解析 progress/ 文档需要额外依赖与部署路径约定，快照方案零依赖且数据可审；代价是文档更新后需手工同步 data.ts（已在 README 与 STATUS 注明）。
- **渲染不用 innerHTML**：pi-lens XSS 规则要求；内容全为编译期常量，改用 `createContextualFragment` + `replaceChildren`。

## 验证证据

- `tsc --noEmit && vite build` 通过（vite 7.3.8，6 模块）。
- 受管 Edge（chrome-devtools MCP，isolated profile）实测 `vite preview :4173`：
  - DOM 断言全过：KPI 6、时间线 7（active 1）、带宽条 2（动画后宽度 293/390 px）、功耗条 2、环形图 4 段、NoC 3 平面、模块表 10 行、阻塞 2、提交 5、支线 4。
  - 修复两处实测缺陷：h1 重复渲染 "RoboRV-X1X1"（hero 模板拼接错误）；favicon 404（补内联 SVG data URI）。修复后控制台零错误零警告。
  - 移动端 420×900 模拟：无横向溢出，带宽图单列堆叠。
  - 截图：`tmp/dashboard-full.png`（桌面整页）、`tmp/dashboard-mobile.png`（移动端整页）。
- 验证后已停止 preview 进程（PID 55660）并关闭受管页面。

## 提交

- `3ee1fec` feat(dashboard): 可视化看板（11 文件，+2014 行；含新建 package-lock.json，为批准安装的正常产物）。
- 本篇日志与 STATUS 更新随后续 docs(progress) 提交入库。

## 下一步

1. M0 剩余规格：ecore → rtcore → pcore → npu。
2. M1 准备：hardware/lib/ 接口草案 + mill 构建定义。
3. R1：Wolfram/uv 复核 67 GB/s 流量模型与 8533 结论。
4. 看板数据随仓库文档演进同步更新（当前快照落后于本提交，属预期：快照记录的是设计数据而非提交流水）。

## 备注

- 同一看板需求在会话中被重复投递多次，仅实现一次。
- markdownlint MD060 为 advisory，与仓库既有表格风格一致，未处理。