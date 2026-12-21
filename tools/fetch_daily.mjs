// Fetch daily PM2.5 means for a set of station-months from the keyless OpenAQ
// archive and write one CSV row per station-day. Used once to build the
// committed training file.
//
//   node tools/fetch_daily.mjs   (writes data/daily.csv)
//
// The archive is keyless and public: no key, no account, no private data. A
// missing day file is a gap in the archive and is skipped, which is why a
// station can have fewer rows than the month has days.
const BUCKET = 'https://openaq-data-archive.s3.amazonaws.com';
const TARGETS = [
  ['5631', '2026-08'], ['5631', '2026-09'], ['5631', '2026-10'], ['5631', '2026-11'], ['5631', '2026-12'],
  ['10537', '2026-08'], ['10537', '2026-09'], ['10537', '2026-10'], ['10537', '2026-11'], ['10537', '2026-12'],
  ['5607', '2026-08'], ['5607', '2026-09'], ['5607', '2026-10'], ['5607', '2026-11'], ['5607', '2026-12'],
  ['3409377', '2026-08'], ['3409377', '2026-09'], ['3409377', '2026-10'], ['3409377', '2026-11'], ['3409377', '2026-12'],
  ['225671', '2026-09'], ['225671', '2026-10'], ['225671', '2026-12'],
  ['2960641', '2026-09'], ['2960641', '2026-10'], ['2960641', '2026-12'],
];

function parseCsv(text) {
  const rows = []; let field = ''; let row = []; let q = false;
  for (let i = 0; i < text.length; i++) {
    const c = text[i];
    if (q) { if (c === '"') { if (text[i + 1] === '"') { field += '"'; i++; } else q = false; } else field += c; continue; }
    if (c === '"') { q = true; continue; }
    if (c === ',') { row.push(field); field = ''; continue; }
    if (c === '\n') { row.push(field); rows.push(row); row = []; field = ''; continue; }
    if (c !== '\r') field += c;
  }
  if (field || row.length) { row.push(field); rows.push(row); }
  const header = rows.shift().map((h) => h.trim());
  return rows.filter((r) => r.length === header.length).map((r) => Object.fromEntries(header.map((h, i) => [h, r[i]])));
}

async function fetchDay(id, y, m, d) {
  const key = `records/csv.gz/locationid=${id}/year=${y}/month=${m}/location-${id}-${y}${m}${String(d).padStart(2, '0')}.csv.gz`;
  const res = await fetch(`${BUCKET}/${key}`);
  if (res.status === 404) return null;
  if (!res.ok) throw new Error(`${res.status} ${key}`);
  const buf = Buffer.from(await res.arrayBuffer());
  return (await import('node:zlib')).gunzipSync(buf).toString('utf8');
}

const out = [];
for (const [id, month] of TARGETS) {
  const [y, m] = month.split('-');
  const last = new Date(Date.UTC(Number(y), Number(m), 0)).getUTCDate();
  const days = Array.from({ length: last }, (_, i) => i + 1);
  const results = await Promise.all(days.map((d) => fetchDay(id, y, m, d).catch(() => null)));
  const byDate = new Map();
  for (const text of results) {
    if (!text) continue;
    for (const r of parseCsv(text)) {
      if (r.parameter !== 'pm25') continue;
      const value = Number(r.value);
      const ts = r.datetime;
      if (!Number.isFinite(value) || !ts) continue;
      const date = ts.slice(0, 10);
      if (!byDate.has(date)) byDate.set(date, new Map());
      const m2 = byDate.get(date);
      if (!m2.has(ts)) m2.set(ts, []);
      m2.get(ts).push(value);
    }
  }
  for (const [date, byTs] of [...byDate.entries()].sort()) {
    const means = [...byTs.values()].map((vs) => vs.reduce((a, b) => a + b, 0) / vs.length);
    const mean = means.reduce((a, b) => a + b, 0) / means.length;
    out.push({ station: id, date, mean: mean.toFixed(2), samples: byTs.size });
  }
  process.stderr.write(`${id} ${month}: ${byDate.size} days\n`);
}
out.sort((a, b) => a.station.localeCompare(b.station) || a.date.localeCompare(b.date));
const lines = ['station,date,mean,samples'];
for (const r of out) lines.push(`${r.station},${r.date},${r.mean},${r.samples}`);
(await import('node:fs')).writeFileSync('data/daily.csv', lines.join('\n') + '\n');
console.log(JSON.stringify({ rows: out.length }));
