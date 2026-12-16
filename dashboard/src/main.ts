import "./style.css";
import {
  snapshot,
  kpis,
  cores,
  bandwidth,
  power,
  nocPlanes,
  x1plus,
  milestones,
  research,
  modules,
  blockers,
  commits,
} from "./data";
import { donutSVG } from "./charts";

const pct = (n: number): string => `${n.toFixed(1)}%`;
const w = (n: number, max: number): string => `${((n / max) * 100).toFixed(2)}%`;

const moduleStatusLabel: Record<string, string> = {
  done: "完成",
  skeleton: "骨架",
  todo: "未开始",
};

const milestoneStatusLabel: Record<string, string> = {
  done: "完成",
  active: "进行中",
  pending: "未开始",
};

function hero(): string {
  return `<header class="hero">
    <div class="hero-badge">机器人专属处理芯片 · 研究项目</div>
    <h1>${snapshot.project.slice(0, -2)}<span class="hero-x">${snapshot.project.slice(-2)}</span></h1>
    <p class="tagline">${snapshot.tagline}</p>
    <div class="hero-meta">
      <span class="meta-chip">数据快照 ${snapshot.date}</span>
      <span class="meta-chip">提交 <code>${snapshot.commit}</code></span>
      <span class="meta-chip stage">当前阶段：M0 架构与规格冻结</span>
    </div>
  </header>`;
}

function nav(): string {
  return `<nav class="topnav">
    <a href="#goals">设计目标</a>
    <a href="#progress">项目进展</a>
    <a href="#blockers">阻塞项</a>
    <a href="#commits">最近提交</a>
  </nav>`;
}

function kpiCards(): string {
  return `<div class="kpis">${kpis
    .map(
      (k) => `<div class="card kpi">
        <div class="kpi-value">${k.value}<span class="kpi-unit">${k.unit}</span></div>
        <div class="kpi-label">${k.label}</div>
        <div class="kpi-sub">${k.sub}</div>
      </div>`,
    )
    .join("")}</div>`;
}

function coreComposition(): string {
  const legend = cores
    .map(
      (g) => `<li>
        <span class="dot" style="background:${g.color}"></span>
        <div><b>${g.label}</b><span class="legend-desc">${g.desc}</span></div>
      </li>`,
    )
    .join("");
  return `<div class="card split">
    <div class="donut-wrap">${donutSVG(cores, "14", "异构核心")}</div>
    <div class="legend-col">
      <h3>基线核心组成（X1）</h3>
      <ul class="legend">${legend}</ul>
      <p class="footnote">X1+ 演进配置另加 1×X-Core（15 核），见下方演进卡片；基线规格不变。</p>
    </div>
  </div>`;
}

function bandwidthChart(): string {
  const demandLeft = w(bandwidth.demand, bandwidth.scaleMax);
  const rows = bandwidth.rows
    .map(
      (r) => `<div class="bw-row">
        <div class="bw-label">${r.label}<span>理论 ${r.theoretical.toFixed(1)} GB/s</span></div>
        <div class="bw-track">
          <div class="bw-bar ghost" style="--w:${w(r.theoretical, bandwidth.scaleMax)}"></div>
          <div class="bw-bar ${r.tone}" style="--w:${w(r.effective, bandwidth.scaleMax)}"></div>
          <div class="bw-demand-line" style="left:${demandLeft}"></div>
        </div>
        <div class="bw-meta">
          <b>${r.effective.toFixed(2)}</b> GB/s 有效
          <span class="util ${r.tone}">利用率 ${pct(r.utilization)}</span>
        </div>
      </div>`,
    )
    .join("");
  return `<div class="card">
    <h3>内存带宽决策：6400 → 8533 <span class="h3-sub">ADR-0002 D5</span></h3>
    <p class="card-desc">X1+ 高负载流量模型合计约 <b>${bandwidth.demand} GB/s</b>；有效带宽按 ${Math.round(bandwidth.efficiency * 100)}% 效率估算。6400 利用率 93.47% 无裕量，8533 降至约 70.1%。</p>
    <div class="bw-chart">${rows}</div>
    <div class="bw-legend">
      <span><i class="sw ghost"></i>理论带宽</span>
      <span><i class="sw ok"></i>有效带宽（@70%）</span>
      <span><i class="sw demand"></i>${bandwidth.demand} GB/s 流量需求</span>
    </div>
  </div>`;
}

function nocDiagram(): string {
  const lanes = nocPlanes
    .map(
      (p) => `<div class="noc-lane" style="--lane:${p.color}">
        <div class="noc-name">${p.name}<span class="noc-width">${p.width}</span></div>
        <div class="noc-spec">${p.spec}</div>
      </div>`,
    )
    .join("");
  return `<div class="card">
    <h3>RoboLink 三平面 NoC</h3>
    <div class="noc">${lanes}
      <div class="noc-backbone">共享后端：LLC 16 MiB（SRRIP · Way Partition）→ LPDDR5X-8533 · RoboDMA / RISC-V IOMMU</div>
    </div>
  </div>`;
}

function powerCard(): string {
  const b = power.baseline;
  const x = power.x1plus;
  return `<div class="card">
    <h3>功耗预算</h3>
    <div class="power-row">
      <div class="power-label">${b.label}<span>${b.note}</span></div>
      <div class="power-track"><div class="power-bar ok" style="--w:${w(b.watts, power.scaleMax)}"></div></div>
      <div class="power-val">≤${b.watts} W</div>
    </div>
    <div class="power-row">
      <div class="power-label">${x.label}<span>${x.min}～${x.max} W 典型预算</span></div>
      <div class="power-track">
        <div class="power-bar warn" style="--w:${w(x.max, power.scaleMax)}"></div>
        <div class="power-mark" style="left:${w(25, power.scaleMax)}"></div>
      </div>
      <div class="power-val">${x.min}–${x.max} W</div>
    </div>
    <p class="footnote">${x.note}；若散热允许 30 W 左右可保留完整 1X + 4P + 4E。</p>
  </div>`;
}

function x1plusCard(): string {
  return `<div class="card evolution">
    <h3>${x1plus.title}<span class="chip active">探索中</span></h3>
    <ul class="points">${x1plus.points.map((p) => `<li>${p}</li>`).join("")}</ul>
    <div class="links">${x1plus.links.map((l) => `<a href="${l.href}">${l.text} ↗</a>`).join("")}</div>
  </div>`;
}

function timeline(): string {
  const items = milestones
    .map(
      (m) => `<li class="tl-item ${m.status}">
        <div class="tl-dot"></div>
        <div class="tl-body">
          <div class="tl-head"><b>${m.id} · ${m.name}</b><span class="chip ${m.status}">${milestoneStatusLabel[m.status]}</span></div>
          <p>${m.scope}</p>
          <span class="tl-deps">依赖：${m.deps}</span>
        </div>
      </li>`,
    )
    .join("");
  return `<div class="card">
    <h3>主线里程碑 M0～M6</h3>
    <ul class="timeline">${items}</ul>
  </div>`;
}

function researchGrid(): string {
  const cards = research
    .map(
      (r) => `<div class="card research">
        <div class="tl-head"><b>${r.id} · ${r.name}</b><span class="chip pending">未开始</span></div>
        <p>${r.content}</p>
        <span class="tl-deps">判据：${r.criterion}</span>
      </div>`,
    )
    .join("");
  return `<div class="research-grid">${cards}</div>`;
}

function moduleTable(): string {
  const rows = modules
    .map(
      (m) => `<tr>
        <td>${m.name}</td>
        <td><span class="chip ${m.status}">${moduleStatusLabel[m.status]}</span></td>
        <td class="note">${m.note}</td>
      </tr>`,
    )
    .join("");
  return `<div class="card">
    <h3>模块状态矩阵</h3>
    <table class="modules">
      <thead><tr><th>模块</th><th>状态</th><th>备注</th></tr></thead>
      <tbody>${rows}</tbody>
    </table>
  </div>`;
}

function blockerCards(): string {
  return `<div class="blocker-grid">${blockers
    .map(
      (b) => `<div class="card blocker">
        <div class="blocker-icon">⚠</div>
        <div>
          <b>${b.name}</b>
          <p>影响：${b.impact}</p>
          <span class="tl-deps">解除：${b.unlock}</span>
        </div>
      </div>`,
    )
    .join("")}</div>`;
}

function commitList(): string {
  return `<div class="card">
    <h3>最近提交</h3>
    <ul class="commits">${commits
      .map((c) => `<li><code>${c.hash}</code><span>${c.subject}</span></li>`)
      .join("")}</ul>
  </div>`;
}

function footer(): string {
  return `<footer>
    <p>数据来源：<code>progress/STATUS.md</code> · <code>progress/ROADMAP.md</code> · 根 <code>README.md</code> · <code>docs/specs/</code>（静态快照 ${snapshot.date}，提交 ${snapshot.commit}）</p>
    <p>更新方式：仓库文档变更后同步修改 <code>dashboard/src/data.ts</code> 并重新构建。</p>
  </footer>`;
}

const app = document.querySelector<HTMLDivElement>("#app");
if (!app) throw new Error("#app not found");

// 内容全部来自 data.ts 的编译期静态常量，无任何外部/用户输入；
// 用 createContextualFragment 渲染，避免 innerHTML 直接赋值。
const pageFragment = document.createRange().createContextualFragment(`
  ${hero()}
  ${nav()}
  <main>
    <section id="goals">
      <h2><span class="sec-no">01</span>设计目标</h2>
      ${kpiCards()}
      <div class="grid-2">
        ${coreComposition()}
        ${powerCard()}
      </div>
      ${bandwidthChart()}
      <div class="grid-2">
        ${nocDiagram()}
        ${x1plusCard()}
      </div>
    </section>
    <section id="progress">
      <h2><span class="sec-no">02</span>项目进展</h2>
      ${timeline()}
      <h3 class="sub-h">研究支线 R1～R4（与主线并行，不阻塞主线）</h3>
      ${researchGrid()}
      ${moduleTable()}
    </section>
    <section id="blockers">
      <h2><span class="sec-no">03</span>阻塞项</h2>
      ${blockerCards()}
    </section>
    <section id="commits">
      <h2><span class="sec-no">04</span>最近提交</h2>
      ${commitList()}
    </section>
  </main>
  ${footer()}
`);
app.replaceChildren(pageFragment);

// 入场后再置 ready，触发条形图宽度过渡动画
requestAnimationFrame(() => requestAnimationFrame(() => document.body.classList.add("ready")));