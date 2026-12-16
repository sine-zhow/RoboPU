import type { CoreGroup } from "./data";

/** 环形图：核心组成（纯 SVG，无第三方图表库） */
export function donutSVG(groups: CoreGroup[], centerTop: string, centerSub: string): string {
  const total = groups.reduce((s, g) => s + g.count, 0);
  const r = 54;
  const c = 2 * Math.PI * r;
  const gap = 3; // 段间留白（弧长单位）
  let acc = 0;
  const segs = groups
    .map((g) => {
      const len = (g.count / total) * c;
      const seg = `<circle cx="70" cy="70" r="${r}" fill="none" stroke="${g.color}" stroke-width="15"
        stroke-dasharray="${Math.max(len - gap, 0.1).toFixed(2)} ${(c - len + gap).toFixed(2)}"
        stroke-dashoffset="${(-acc).toFixed(2)}" stroke-linecap="butt" />`;
      acc += len;
      return seg;
    })
    .join("");
  return `<svg viewBox="0 0 140 140" class="donut" role="img" aria-label="核心组成环形图">
    <g transform="rotate(-90 70 70)">${segs}</g>
    <text x="70" y="66" text-anchor="middle" class="donut-top">${centerTop}</text>
    <text x="70" y="84" text-anchor="middle" class="donut-sub">${centerSub}</text>
  </svg>`;
}