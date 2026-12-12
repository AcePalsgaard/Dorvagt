# Dashboard design (callerid/static)

A working tool, not a landing page. Leads with the data: one sentence of totals, a per-day bar chart, the call table.
- Colour only carries meaning: verdicts spam #b42318, mistænkelig #9a6700, ukendt #6e7781, ok #1a7f37 (dark mode: lighter variants). Ink #1b1f23 on white, rule #dde1e5, links #0b57d0. No other accent, no gradients, no shadows, no cards.
- Type: system UI font (no web fonts, no GDPR issue), mono for phone numbers, tabular figures. Sizes 15px base, 1.35rem h1.
- Radius 4px on controls only. Verdict marker is a small square, not a pill.
- Layout: overview row (sentence | chart | most frequent callers), then table with a sticky detail column; stacks on < 1100px.
