"use strict";
/* Shared by dashboard and public page: verdict labels, helpers, per-day stacked bar chart. */
function drawChart(svg, legend, perDay, days, onDay) {
  const W = svg.clientWidth || 600, H = 150, pad = { l: 26, b: 18, t: 6 };
  const byDay = new Map();
  for (const r of perDay) {
    const d = byDay.get(r.day) || {};
    d[r.verdict] = r.n;
    byDay.set(r.day, d);
  }
  const daysList = [];
  const today = new Date();
  for (let i = days - 1; i >= 0; i--) {
    const d = new Date(today.getFullYear(), today.getMonth(), today.getDate() - i);
    daysList.push(`${d.getFullYear()}-${String(d.getMonth() + 1).padStart(2, "0")}-${String(d.getDate()).padStart(2, "0")}`);
  }
  const max = Math.max(1, ...daysList.map((d) => ORDER.reduce((a, v) => a + ((byDay.get(d) || {})[v] || 0), 0)));
  const step = Math.max(1, Math.ceil(max / 4));
  const yMax = step * Math.ceil(max / step);
  const bw = (W - pad.l) / daysList.length;
  const y = (n) => H - pad.b - (n / yMax) * (H - pad.b - pad.t);
  const NS = "http://www.w3.org/2000/svg";
  const mk = (tag, attrs, text) => {
    const e = document.createElementNS(NS, tag);
    for (const [k, v] of Object.entries(attrs)) e.setAttribute(k, v);
    if (text != null) e.textContent = text;
    return e;
  };
  svg.setAttribute("viewBox", `0 0 ${W} ${H}`);
  svg.replaceChildren();
  for (let n = 0; n <= yMax; n += step) {
    svg.append(mk("line", { x1: pad.l, x2: W, y1: y(n), y2: y(n) }));
    svg.append(mk("text", { x: pad.l - 6, y: y(n) + 4, "text-anchor": "end", class: "axis" }, n));
  }
  const css = getComputedStyle(document.documentElement);
  daysList.forEach((d, i) => {
    let acc = 0;
    const counts = byDay.get(d) || {};
    for (const v of ORDER) {
      const n = counts[v] || 0;
      if (!n) continue;
      const r = mk("rect", {
        x: pad.l + i * bw + bw * 0.15, width: Math.max(1, bw * 0.7),
        y: y(acc + n), height: y(acc) - y(acc + n), fill: css.getPropertyValue(`--${v}`).trim(),
      });
      r.append(mk("title", {}, `${fmtDate(d + "T12:00")}: ${n} ${LABEL[v]}`));
      if (onDay) r.addEventListener("click", () => onDay(d));
      svg.append(r);
      acc += n;
    }
    const every = days <= 7 ? 1 : days <= 30 ? 7 : days <= 90 ? 14 : 30;
    if ((daysList.length - 1 - i) % every === 0) {
      const last = i === daysList.length - 1;
      svg.append(mk("text", { x: last ? W : pad.l + i * bw + bw / 2, y: H - 4, "text-anchor": last ? "end" : "middle", class: "axis" },
        new Date(d + "T12:00").toLocaleDateString("da-DK", { day: "numeric", month: "short" })));
    }
  });
  legend.replaceChildren(...ORDER.map((v) => verdict(v)));
}
