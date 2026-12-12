"use strict";
const LABEL = { spam: "spam", suspicious: "mistænkelig", unknown: "ukendt", safe: "ok" };
const ORDER = ["spam", "suspicious", "unknown", "safe"];
const $ = (id) => document.getElementById(id);
const el = (tag, props = {}, ...kids) => { const e = Object.assign(document.createElement(tag), props); for (const k of kids) e.append(k); return e; };
const verdict = (v) => el("span", { className: `mark v-${v}`, textContent: LABEL[v] || v });
const fmtDate = (iso) => new Date(iso).toLocaleDateString("da-DK", { day: "numeric", month: "short", year: "numeric" });
const pretty = (e164) => { const m = /^\+45(\d{2})(\d{2})(\d{2})(\d{2})$/.exec(e164); return m ? `+45 ${m[1]} ${m[2]} ${m[3]} ${m[4]}` : e164; };
const why = (r) => /^high-risk country code (.+)$/.test(r || "") ? `Højrisiko-landekode ${r.split(" ").pop()}`
  : /^Danish series not assigned/.test(r || "") ? "Serien er ikke tildelt" : "";

let days = 30;
async function load() {
  const r = await fetch(`/public/api/stats?days=${days}`);
  if (!r.ok) { $("sentence").textContent = "Statistikken er ikke tilgængelig lige nu."; return; }
  const s = await r.json();
  const by = Object.fromEntries(s.totals.map((t) => [t.verdict, t.n]));
  const total = s.totals.reduce((a, t) => a + t.n, 0);
  $("sentence").textContent = !total ? `Ingen opkald de seneste ${days} dage.`
    : `${total} opkald fra ukendte numre de seneste ${days} dage. ${by.spam || 0} blev afvist som spam, og ${by.suspicious || 0} blev markeret som mistænkelige.`;
  drawChart($("chart"), $("legend"), s.per_day, days);
  const rows = s.spam_numbers.map((n) => el("tr", {},
    el("td", { className: "num", textContent: pretty(n.e164) }),
    el("td", { textContent: n.n }),
    el("td", { className: "hide-s when", textContent: fmtDate(n.last) }),
    el("td", { textContent: why(n.reason) })));
  $("spam").replaceChildren(...(rows.length ? rows : [el("tr", {}, el("td", { colSpan: 4, className: "muted", textContent: "Ingen i perioden." }))]));
}
for (const b of document.querySelectorAll(".range button")) {
  b.addEventListener("click", () => {
    days = +b.dataset.days;
    for (const o of document.querySelectorAll(".range button")) o.setAttribute("aria-pressed", o === b);
    load();
  });
}
window.addEventListener("resize", () => { clearTimeout(window._rz); window._rz = setTimeout(load, 200); });
load();
