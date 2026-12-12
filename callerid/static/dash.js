"use strict";
const LABEL = { spam: "spam", suspicious: "mistænkelig", unknown: "ukendt", safe: "ok" };
const ORDER = ["spam", "suspicious", "unknown", "safe"];
const ASSESS = {
  "first call": "Første opkald fra nummeret.",
  "burst": "Har ringet mange gange på kort tid.",
  "earlier spam": "Er tidligere vurderet som spam.",
  "regular caller": "Ringer jævnligt (mindst 3 forskellige dage).",
  "seen before": "Har ringet før.",
};
const REASON = [
  [/^on allowlist$/, "På din tilladt-liste"],
  [/^on blocklist$/, "På din blokeret-liste"],
  [/^Danish series is assigned$/, "Dansk nummerserie er tildelt en udbyder"],
  [/^Danish series not assigned \((.+)\): likely spoofed$/, "Dansk nummerserie er ikke tildelt ($1): sandsynligvis falsk"],
  [/^invalid Danish number$/, "Ugyldigt dansk nummer"],
  [/^series not in Nummerregister$/, "Serien findes ikke i Nummerregistret"],
  [/^foreign number$/, "Udenlandsk nummer"],
  [/^high-risk country code (.+)$/, "Højrisiko-landekode $1"],
  [/^called (\d+)x in 1 h \/ (\d+)x in 24 h$/, "Ringet $1 gange på 1 time / $2 på 24 timer"],
  [/^could not parse number$/, "Kunne ikke læse nummeret"],
];
const KIND = { mobile: "mobil", fixed_line: "fastnet", service: "servicenummer", m2m: "M2M", voip: "IP-telefoni",
               fixed_line_or_mobile: "fastnet eller mobil", unknown: "ukendt" };

const $ = (id) => document.getElementById(id);
const el = (tag, props = {}, ...kids) => {
  const e = Object.assign(document.createElement(tag), props);
  for (const k of kids) e.append(k);
  return e;
};
const reason = (r) => { if (!r) return ""; for (const [re, da] of REASON) if (re.test(r)) return r.replace(re, da); return r; };
const verdict = (v) => el("span", { className: `mark v-${v}`, textContent: LABEL[v] || v });
const fmtTime = (iso) => new Date(iso).toLocaleString("da-DK", { day: "numeric", month: "short", hour: "2-digit", minute: "2-digit" });
const fmtDate = (iso) => new Date(iso).toLocaleDateString("da-DK", { day: "numeric", month: "short", year: "numeric" });
const pretty = (e164) => {
  if (!e164) return "";
  const m = /^\+45(\d{2})(\d{2})(\d{2})(\d{2})$/.exec(e164);
  return m ? `+45 ${m[1]} ${m[2]} ${m[3]} ${m[4]}` : e164;
};

async function api(path, opts = {}) {
  const r = await fetch(`/dash/api/${path}`, { credentials: "same-origin", ...opts });
    if (!r.ok) throw new Error((await r.json().catch(() => ({}))).detail || r.statusText);
  return r.json();
}

/* ---------- overview ---------- */
let days = 30;

async function loadStats() {
  const s = await api(`stats?days=${days}`);
  const by = Object.fromEntries(s.totals.map((t) => [t.verdict, t]));
  const total = s.totals.reduce((a, t) => a + t.n, 0);
  const nums = new Set();
  const sentence = $("sentence");
  sentence.replaceChildren();
  if (!total) {
    sentence.textContent = `Ingen opkald de seneste ${days} dage.`;
  } else {
    const parts = [`${total} opkald de seneste ${days} dage.`];
    if (by.spam) parts.push(`${by.spam.n} afvist som spam.`);
    if (by.suspicious) parts.push(`${by.suspicious.n} mistænkelige.`);
    sentence.textContent = parts.join(" ");
  }
  $("retention").textContent = `Opkald gemmes i ${s.retention_days} dage` +
    (s.oldest ? `, ældste er fra ${fmtDate(s.oldest)}.` : ".");
  drawChart($("chart"), $("legend"), s.per_day, days, (d) => setFilter({ since: d, until: d }));
  const top = $("top");
  top.replaceChildren(...s.top.map((t) => el("li", {},
    el("a", { href: `#n=${encodeURIComponent(t.e164)}`, className: `num v-${t.verdict}`, textContent: pretty(t.e164) }),
    el("span", { className: "muted", textContent: `${t.n}×` }))));
  if (!s.top.length) top.append(el("li", { className: "muted", textContent: "Ingen endnu." }));
}


for (const b of document.querySelectorAll(".range button")) {
  b.addEventListener("click", () => {
    days = +b.dataset.days;
    for (const o of document.querySelectorAll(".range button")) o.setAttribute("aria-pressed", o === b);
    loadStats();
  });
}

/* ---------- call log ---------- */
let offset = 0;
const PAGE = 100;

function filterParams() {
  const f = $("filters");
  const v = [...f.querySelectorAll("input[name=v]:checked")].map((i) => i.value);
  const p = new URLSearchParams({ src: f.src.value, limit: PAGE, offset });
  if (v.length < 4) p.set("verdict", v.join(",") || "none");
  if (f.since.value) p.set("since", f.since.value);
  if (f.until.value) p.set("until", f.until.value);
  const q = $("q").value.replace(/\D/g, "");
  if (q) p.set("q", q);
  return p;
}

function setFilter({ since, until }) {
  const f = $("filters");
  f.since.value = since || "";
  f.until.value = until || "";
  loadCalls(true);
  $("filters").scrollIntoView({ behavior: "smooth", block: "start" });
}

async function loadCalls(reset) {
  if (reset) offset = 0;
  const p = filterParams();
  if (p.get("verdict") === "none") { renderRows({ total: 0, rows: [] }, true); return; }
  const data = await api(`calls?${p}`);
  renderRows(data, reset);
}

function renderRows(data, reset) {
  const body = $("rows");
  if (reset) body.replaceChildren();
  for (const r of data.rows) {
    const changed = r.verdict !== r.base_verdict
      ? el("div", { className: "changed", textContent: `(var ${LABEL[r.base_verdict]})` }) : "";
    const tr = el("tr", {},
      el("td", { className: "when", textContent: fmtTime(r.ts) }),
      el("td", { className: "num", textContent: pretty(r.e164) || r.raw }),
      el("td", {}, verdict(r.verdict), changed),
      el("td", { className: "hide-s", textContent: reason(r.reason) }));
    tr.dataset.n = r.e164 || "";
    if (r.e164) tr.addEventListener("click", () => { location.hash = `n=${encodeURIComponent(r.e164)}`; });
    body.append(tr);
  }
  offset += data.rows.length;
  const shown = body.children.length;
  $("count").textContent = data.total
    ? `${data.total} ${data.total === 1 ? "opslag" : "opslag"}${shown < data.total ? `, viser ${shown}` : ""}`
    : "Ingen opslag matcher.";
  $("more").hidden = shown >= data.total;
  markSelected();
}

$("filters").addEventListener("change", () => loadCalls(true));
$("more").addEventListener("click", () => loadCalls(false));
let qTimer;
$("q").addEventListener("input", () => { clearTimeout(qTimer); qTimer = setTimeout(() => loadCalls(true), 250); });
$("search").addEventListener("submit", (e) => {
  e.preventDefault();
  const q = $("q").value.trim();
  if (q.replace(/\D/g, "").length >= 8) location.hash = `n=${encodeURIComponent(q)}`;
});

/* ---------- number detail ---------- */
function selected() {
  const m = /^#n=(.+)$/.exec(location.hash);
  return m ? decodeURIComponent(m[1]) : null;
}

function markSelected() {
  const n = $("detail").dataset.e164;
  for (const tr of $("rows").children) tr.classList.toggle("sel", !!n && tr.dataset.n === n);
}

function extLinks(e164) {
  const dk = e164.startsWith("+45") ? e164.slice(3) : null;
  const intl = e164.replace("+", "00");
  const links = [];
  if (dk) {
    links.push(["tellows.dk (brugeranmeldelser)", `https://www.tellows.dk/num/${dk}`]);
    links.push(["Krak", `https://www.krak.dk/${dk}/s%C3%B8g.cs`]);
    links.push(["De Gule Sider", `https://www.degulesider.dk/${dk}/s%C3%B8g.cs`]);
  } else {
    links.push(["tellows (brugeranmeldelser)", `https://www.tellows.dk/num/${intl}`]);
  }
  links.push(["Google", `https://www.google.com/search?q=${encodeURIComponent(`"${dk || e164}"`)}`]);
  return links.map(([t, u]) => el("li", {}, el("a", { href: u, target: "_blank", rel: "noopener noreferrer", textContent: t })));
}

async function showDetail() {
  const n = selected();
  const box = $("detail");
  if (!n) { box.hidden = true; box.dataset.e164 = ""; markSelected(); return; }
  let d;
  try {
    d = await api(`number/${encodeURIComponent(n)}`);
  } catch (err) {
    box.hidden = false;
    $("d-num").textContent = n;
    $("d-verdict").textContent = `Kunne ikke hente nummeret: ${err.message}`;
    for (const id of ["d-facts", "d-actions", "d-links", "d-calls"]) $(id).replaceChildren();
    $("d-assess").textContent = "";
    return;
  }
  const i = d.info, s = d.summary;
  box.hidden = false;
  box.dataset.e164 = i.e164;
  $("d-num").textContent = pretty(i.e164);
  $("d-verdict").replaceChildren(verdict(i.verdict), " ", el("span", { className: "muted", textContent: reason(i.reasons[0]) }));
  const facts = [
    ["Land", i.country || "ukendt"],
    ["Type", KIND[i.number_type] || i.number_type],
    ["Udbyder", i.operator ? `${i.operator} (ejer serien)` : "ukendt"],
    ["Serie", i.range ? `${i.range}, ${i.range_status}` : "ikke i registret"],
    ["Opkald", s.calls ? `${s.calls} i alt, ${s.calls_7d} sidste 7 dage, ${s.days_seen} forskellige dage` : "ingen"],
  ];
  if (s.first_seen) facts.push(["Første / seneste", `${fmtDate(s.first_seen)} / ${fmtTime(s.last_seen)}`]);
  if (d.lists.blocklist) facts.push(["Blokeret", fmtDate(d.lists.blocklist.added.replace(" ", "T") + "Z")]);
  if (d.lists.allowlist) facts.push(["Tilladt", fmtDate(d.lists.allowlist.added.replace(" ", "T") + "Z")]);
  $("d-facts").replaceChildren(...facts.flatMap(([k, v]) => [el("dt", { textContent: k }), el("dd", { textContent: v })]));
  $("d-assess").textContent = s.calls ? ASSESS[s.assessment] || "" : "";

  const act = $("d-actions");
  act.replaceChildren();
  const btn = (label, cls, action) => {
    const b = el("button", { className: cls, textContent: label });
    b.addEventListener("click", async () => {
      b.disabled = true;
      try {
        await api(`list/${action}/${encodeURIComponent(i.e164)}`, { method: "POST", headers: { "X-Requested-With": "callerid" } });
      } catch (err) { alert(err.message); }
      showDetail();
    });
    return b;
  };
  if (!d.lists.blocklist) act.append(btn("Bloker", "block", "block"));
  if (!d.lists.allowlist) act.append(btn("Tillad altid", "allow", "allow"));
  if (d.lists.blocklist || d.lists.allowlist) act.append(btn("Fjern fra liste", "plain", "clear"));

  $("d-links").replaceChildren(...extLinks(i.e164));
  const rows = d.calls.map((c) => el("tr", {},
    el("td", { className: "when", textContent: fmtTime(c.ts) }),
    el("td", {}, verdict(c.verdict)),
    el("td", { className: "muted", textContent: c.src === "manual" ? "manuelt opslag" : "" })));
  $("d-calls").replaceChildren(...(rows.length ? rows : [el("tr", {}, el("td", { className: "muted", textContent: "Ingen opslag gemt." }))]));
  markSelected();
  if (matchMedia("(max-width: 1100px)").matches) box.scrollIntoView({ behavior: "smooth" });
}

$("d-close").addEventListener("click", () => { history.replaceState(null, "", location.pathname); showDetail(); });
window.addEventListener("hashchange", showDetail);
window.addEventListener("resize", () => { clearTimeout(window._rz); window._rz = setTimeout(loadStats, 200); });

loadStats();
loadCalls(true);
showDetail();
