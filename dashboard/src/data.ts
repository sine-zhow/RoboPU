// ---------------------------------------------------------------------------
// 数据快照：2026-12-16，提交 304c41c
// 来源：progress/STATUS.md、progress/ROADMAP.md、根 README.md、
//       docs/specs/comm-storage.md、docs/specs/xcore.md
// 更新方式：仓库文档变更后同步修改本文件（静态快照，非运行时解析）。
// ---------------------------------------------------------------------------

export type MilestoneStatus = "done" | "active" | "pending";
export type ModuleStatus = "done" | "skeleton" | "todo";

export interface Milestone {
  id: string;
  name: string;
  scope: string;
  status: MilestoneStatus;
  deps: string;
}

export interface ResearchTrack {
  id: string;
  name: string;
  content: string;
  criterion: string;
}

export interface ModuleRow {
  name: string;
  status: ModuleStatus;
  note: string;
}

export interface CoreGroup {
  key: string;
  label: string;
  count: number;
  color: string;
  desc: string;
}

export interface BandwidthRow {
  label: string;
  theoretical: number;
  effective: number;
  utilization: number;
  tone: "warn" | "ok";
}

export interface Commit {
  hash: string;
  subject: string;
}

export const snapshot = {
  date: "2026-12-16",
  commit: "304c41c",
  project: "RoboRV-X1",
  tagline: "机器人专属异构处理芯片 · 14 核基线 + X1+ 演进探索",
};

export const kpis = [
  { value: "14", unit: "核", label: "异构计算核心", sub: "4P + 4E + 4RT + 2Safety" },
  { value: "32", unit: "TOPS", label: "NPU INT8 峰值算力", sub: "Tensor / Vector / Scalar 三引擎" },
  { value: "136.5", unit: "GB/s", label: "LPDDR5X-8533 带宽", sub: "128-bit · 设计目标（基线可降速）" },
  { value: "≤25", unit: "W", label: "典型功耗约束", sub: "整芯片动态功耗预算管理" },
  { value: "256", unit: "bit", label: "RVV 1.0 向量宽度", sub: "P-Core · VLEN 256 / DLEN 128" },
  { value: "3", unit: "平面", label: "RoboLink NoC", sub: "一致性 / 数据 / 实时" },
];

export const cores: CoreGroup[] = [
  { key: "p", label: "P-Core ×4", count: 4, color: "#60a5fa", desc: "RV64GCV 乱序 · RVV 256-bit · 高性能计算" },
  { key: "e", label: "E-Core ×4", count: 4, color: "#34d399", desc: "RV64IMAC 顺序 · 高能效背景任务" },
  { key: "rt", label: "RT-Core ×4", count: 4, color: "#fbbf24", desc: "确定性实时 · TCM 驻留 · 控制回路" },
  { key: "safety", label: "Safety ×2", count: 2, color: "#f87171", desc: "Safety Island · 双核锁步 · 功能安全" },
];

export const bandwidth = {
  demand: 67, // X1+ 高负载流量模型合计 GB/s
  efficiency: 0.7,
  scaleMax: 140,
  rows: [
    { label: "LPDDR5X-6400", theoretical: 102.4, effective: 71.68, utilization: 93.47, tone: "warn" },
    { label: "LPDDR5X-8533", theoretical: 136.53, effective: 95.57, utilization: 70.1, tone: "ok" },
  ] as BandwidthRow[],
};

export const power = {
  baseline: { label: "X1 基线（14 核）", watts: 25, note: "典型功耗约束 ≤25 W" },
  x1plus: { label: "X1+（+1 X-Core）", min: 26.2, max: 30.3, note: "25 W 约束下推荐 1X + 3P + 4E + 4RT + 2Safety" },
  scaleMax: 35,
};

export const nocPlanes = [
  { name: "一致性计算平面", spec: "Directory MESI 类 · TileLink-C / CHI 类接口 · Snoop Filter", color: "#60a5fa", width: "CPU 簇互联" },
  { name: "高带宽数据平面", spec: "512-bit @ 1.0～1.5 GHz · XY 路由 + Credit 流控 + VC · QoS（TDMA/WRR/DRR/Aging）", color: "#34d399", width: "512 bit" },
  { name: "确定性实时平面", spec: "128-bit @ 500 MHz · TDMA 时隙预留 · WCET 可分析", color: "#fbbf24", width: "128 bit" },
];

export const x1plus = {
  title: "X1+ 演进探索：X-Core（RoboRV-XC1）",
  points: [
    "8 宽乱序 · 双 256-bit RVV · RV64GCV，面向运动规划 / MPC / SLAM 等串行关键路径",
    "15 核配置（1X + 4P + 4E + 4RT + 2Safety），不改变 X1 基线规格",
    "规格为设计目标，待 R2 微架构 DSE 与 R1 数值建模验证后决定是否立项 RTL",
  ],
  links: [
    { text: "docs/specs/xcore.md", href: "../docs/specs/xcore.md" },
    { text: "ADR-0001", href: "../docs/adr/0001-xcore-x1plus.md" },
  ],
};

export const milestones: Milestone[] = [
  { id: "M0", name: "架构与规格冻结", scope: "总体方案 ✓ · X-Core 规格 ✓ · 通信与存储规格 ✓；剩余 ecore / rtcore / pcore / npu 分模块规格", status: "active", deps: "—" },
  { id: "M1", name: "基础设施", scope: "hardware/lib 总线接口 + mill 构建 + Verilator harness + QEMU difftest + riscv-tests", status: "pending", deps: "M0 · 交叉编译器" },
  { id: "M2", name: "最小可启动系统", scope: "E-Core + 最小 SoC + bootrom + TCM；riscv-tests 经 difftest 全过", status: "pending", deps: "M1" },
  { id: "M3", name: "实时域", scope: "RT-Core + 隔离 RT NoC + TCM + PWM/QEI/CAN FD/EtherCAT 骨架；控制周期预算达标", status: "pending", deps: "M2" },
  { id: "M4", name: "P-Core 与向量", scope: "乱序 P-Core + RVV 256 + RVV 优化库；difftest + benchmark 数据", status: "pending", deps: "M2" },
  { id: "M5", name: "NPU 与媒体", scope: "32 TOPS NPU + ISP/视频引擎；算子级测试对照数值模型", status: "pending", deps: "M1 · 数值模型" },
  { id: "M6", name: "全芯片集成与生态", scope: "X1 顶层集成 + Linux/RTOS + 机器人 benchmark + 功耗/功能安全验证", status: "pending", deps: "M3/M4/M5" },
];

export const research: ResearchTrack[] = [
  { id: "R1", name: "数值建模", content: "Amdahl / Roofline / 峰值算力 / 功耗预算 / 67 GB/s 流量模型复核（Wolfram + uv）", criterion: "模型脚本可复跑，结论写入规格" },
  { id: "R2", name: "微架构 DSE", content: "gem5 / ChampSim / BOOM / Ara 参数探索（ROB、解码宽度、L2、VLEN/DLEN、RMU）", criterion: "DSE 报告 + 推荐设计点，更新 xcore.md 与 ADR-0001" },
  { id: "R3", name: "机器人 benchmark", content: "小矩阵 FP64 / 四元数 / Eigen / OSQP / GTSAM 等", criterion: "可复现数据，支撑 RMU 与功耗取舍" },
  { id: "R4", name: "X1+ 规格收敛", content: "依据 R1～R3 决定是否立项 X1+ RTL", criterion: "新 ADR（立项或否决）" },
];

export const modules: ModuleRow[] = [
  { name: "总体设计方案（根 README.md）", status: "done", note: "18 章 + 附录 A（X-Core）+ 附录 B（通信与存储）" },
  { name: "docs/specs/xcore.md + ADR-0001", status: "done", note: "设计目标，待 R2 DSE 验证" },
  { name: "docs/specs/comm-storage.md + ADR-0002", status: "done", note: "30 章 · 五大自主 IP · 8533 带宽决策，待 R1 复核" },
  { name: "docs/specs/ 其余模块规格", status: "todo", note: "M0 剩余：ecore / rtcore / pcore / npu" },
  { name: "hardware/（全部子目录）", status: "skeleton", note: "五域子目录 + 分域 README 就位，无 RTL" },
  { name: "verification/（含 benches/xcore）", status: "skeleton", note: "difftest / riscv-tests / formal 待建" },
  { name: "software/", status: "skeleton", note: "交叉编译器未装，编译类工作阻塞" },
  { name: "models/", status: "skeleton", note: "Wolfram / uv 可用；CUDA 待装" },
  { name: "scripts/、third_party/", status: "skeleton", note: "按需填充" },
  { name: "progress/ 进展记录体系", status: "done", note: "协议 + ROADMAP + STATUS + 日志" },
];

export const blockers = [
  { name: "RISC-V 交叉编译器未安装", impact: "M1 difftest、M2 软件测试", unlock: "用户批准安装（AGENTS.md 待安装清单）" },
  { name: "CUDA Toolkit 未安装", impact: "models/cuda 实验", unlock: "用户批准安装" },
];

export const commits: Commit[] = [
  { hash: "304c41c", subject: "docs(progress): 通信与存储系统入库记录（STATUS 更新 + 第 3 篇日志）" },
  { hash: "76da1f6", subject: "docs: 通信与存储系统架构规格（RoboLink/RoboMem/RoboDMA/RoboTime/RoboNet）" },
  { hash: "108c929", subject: "docs(progress): 建立 progress/ 开发进展记录体系" },
  { hash: "493b68d", subject: "X-Core 规格 + ADR-0001 + README 附录 A + xcore 目录骨架" },
  { hash: "c3c12cb", subject: "项目初始化：设计方案 README + 全仓库骨架 + .gitignore" },
];