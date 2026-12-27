// Dashboard of the Hauszentrale integration: one card per module and a dashboard strategy that puts them together.
// No build step and no other cards needed. Modules that are not set up are left out.

const P = "sensor.hauszentrale_";
const ID = {
  waste: P + "next_pickup", shift: P + "shift_today", level: P + "warning_level", civil: "binary_sensor.hauszentrale_civil_alert",
  game: P + "hockey_game_status", score: P + "hockey_score", next: P + "hockey_next_game", rank: P + "hockey_rank", points: P + "hockey_points",
};
const BOARD = P + "departures_";
// west to east; saddle: height in the picture, by the real altitude
const PASSES = [
  { id: P + "passes_furkapass", name: "Furka", alt: 2429, x: 100 },
  { id: P + "passes_sustenpass", name: "Susten", alt: 2224, x: 300 },
  { id: P + "passes_gotthardpass", name: "Gotthard", alt: 2106, x: 500 },
  { id: P + "passes_oberalppass", name: "Oberalp", alt: 2044, x: 700 },
  { id: P + "passes_klausenpass", name: "Klausen", alt: 1948, x: 900 },
];

const DAYS = ["So", "Mo", "Di", "Mi", "Do", "Fr", "Sa"];
const LONG = ["Sonntag", "Montag", "Dienstag", "Mittwoch", "Donnerstag", "Freitag", "Samstag"];
const NONE = new Set(["unknown", "unavailable", "none", ""]);

const esc = (s) => String(s ?? "").replace(/[&<>"']/g, (c) => `&#${c.charCodeAt(0)};`);
const p2 = (n) => String(n).padStart(2, "0");
const has = (h, id) => id in h.states;
const st = (h, id) => { const s = h.states[id]; return s && !NONE.has(s.state) ? s : null; };
const at = (h, id) => h.states[id]?.attributes ?? {};

/** Wall clock in the time zone of Home Assistant, whatever the device is set to. */
function local(h, t = new Date()) {
  const o = {};
  const f = new Intl.DateTimeFormat("en-CA", {
    timeZone: h.config?.time_zone, year: "numeric", month: "2-digit", day: "2-digit", hour: "2-digit", minute: "2-digit", hourCycle: "h23",
  });
  for (const x of f.formatToParts(new Date(t))) o[x.type] = x.value;
  return { day: `${o.year}-${o.month}-${o.day}`, time: `${o.hour}:${o.minute}` };
}
const utc = (day) => new Date(`${day.slice(0, 10)}T12:00:00Z`);
const wd = (day) => DAYS[utc(day).getUTCDay()];
const dmy = (day) => `${day.slice(8, 10)}.${day.slice(5, 7)}.${day.slice(0, 4)}`;
const dist = (h, day) => Math.round((utc(day) - utc(local(h).day)) / 864e5);
const inDays = (n) => (n === 0 ? "heute" : n === 1 ? "morgen" : `in ${n} Tagen`);

document.head.appendChild(Object.assign(document.createElement("style"), {
  textContent: `@font-face{font-family:"HZ Teko";src:url("${new URL("teko.ttf", import.meta.url)}");font-weight:500;font-display:swap}`,
}));

const BASE = `
  :host{display:block;height:100%}
  ha-card{height:100%;box-sizing:border-box;overflow:hidden;container-type:inline-size;color:var(--primary-text-color);
    --soft:color-mix(in srgb,var(--primary-text-color) 7%,transparent);--line:color-mix(in srgb,var(--primary-text-color) 12%,transparent);
    --ok:#2e9e68;--bad:#d2453a;--mid:#d98a1f}
  .in{padding:16px 18px 14px}
  .num{font-family:"HZ Teko",var(--ha-font-family-body,sans-serif);font-weight:500;font-variant-numeric:tabular-nums;line-height:.82}
  h2{margin:0 0 14px;font-size:15px;font-weight:600;line-height:20px;display:flex;align-items:center;gap:8px}
  h2 ha-icon{--mdc-icon-size:20px;color:var(--secondary-text-color)}
  h2 .r{margin-left:auto;font-weight:400;font-size:13px;color:var(--secondary-text-color)}
  .m{color:var(--secondary-text-color)}
  button{all:unset;box-sizing:border-box;cursor:pointer;border-radius:8px}
  button:focus-visible{outline:2px solid var(--primary-color);outline-offset:2px}
  .empty{color:var(--secondary-text-color);font-size:14px;line-height:20px}
`;

class HzCard extends HTMLElement {
  setConfig(config) { this._config = config ?? {}; this._html = null; if (this._hass) this._draw(); }
  set hass(h) {
    const old = this._hass;
    this._hass = h;
    if (!old || this.watch(h).some((id) => old.states[id] !== h.states[id])) this._draw();
  }
  connectedCallback() { this._tick = setInterval(() => this._draw(), 10000); if (this._hass) this._draw(); }
  disconnectedCallback() { clearInterval(this._tick); }
  watch() { return []; }
  getCardSize() { return 5; }
  getGridOptions() { return { columns: "full", rows: "auto" }; }
  _draw() {
    if (!this._hass || !this._config) return;
    let html;
    try { html = this.render(this._hass); } catch (e) { console.error("Hauszentrale", e); html = `<div class="in empty">Die Daten sehen anders aus als erwartet.</div>`; }
    if (html === this._html) return;
    this._html = html;
    if (!this.shadowRoot) {
      this.attachShadow({ mode: "open" }).addEventListener("click", (e) => {
        const id = e.target.closest?.("[data-id]")?.dataset.id;
        if (id) this.dispatchEvent(new CustomEvent("hass-more-info", { detail: { entityId: id }, bubbles: true, composed: true }));
      });
      this.shadowRoot.innerHTML = `<style>${BASE}${this.constructor.css ?? ""}</style><ha-card></ha-card>`;
    }
    const card = this.shadowRoot.querySelector("ha-card");
    card.innerHTML = html;
    for (const i of card.querySelectorAll("img")) i.addEventListener("error", () => i.replaceWith(Object.assign(document.createElement("span"), { className: "abbr", textContent: i.alt })));
  }
}
const head = (icon, title, right = "") => `<h2><ha-icon icon="${icon}"></ha-icon>${esc(title)}${right ? `<span class="r">${right}</span>` : ""}</h2>`;
const missing = (what) => `<div class="in empty">${esc(what)} ist nicht eingerichtet. Einstellungen → Geräte &amp; Dienste → Hauszentrale → Neu konfigurieren.</div>`;
const down = (icon, title) => `<div class="in">${head(icon, title)}<div class="empty">Die Quelle antwortet gerade nicht. Der nächste Versuch läuft automatisch.</div></div>`;

// --- panorama: clock, weather and the passes as saddles of the ridge ------------------------------------------------

const saddle = (alt) => 226 - ((alt - 1948) / 481) * 40;

/** A jagged line through the points; the same every time. */
function ridge(points, rough, seed) {
  let s = seed;
  const rnd = () => ((s = (s * 16807) % 2147483647) / 2147483647) - 0.5;
  const split = (a, b, r, n) => {
    if (!n) return [b];
    const m = [(a[0] + b[0]) / 2 + rnd() * (b[0] - a[0]) * 0.3, (a[1] + b[1]) / 2 + rnd() * r];
    return [...split(a, m, r / 2, n - 1), ...split(m, b, r / 2, n - 1)];
  };
  const all = [points[0]];
  for (let i = 1; i < points.length; i++) all.push(...split(points[i - 1], points[i], rough, 4));
  return `M0,300L${all.map((p) => p.map((v) => v.toFixed(1)).join(",")).join("L")}L1000,300Z`;
}
const TOPS = [150, 118, 142, 128, 152, 134];
const FRONT = ridge(PASSES.flatMap((p, i) => [[i * 200, TOPS[i]], [p.x, saddle(p.alt)]]).concat([[1000, TOPS[5]]]), 26, 7);
const BACK = ridge([[0, 120], [90, 150], [170, 96], [290, 140], [370, 104], [470, 138], [560, 92], [680, 146], [770, 108], [880, 142], [1000, 100]], 30, 23);

const WEATHER = {
  "clear-night": ["mdi:weather-night", "klar"], cloudy: ["mdi:weather-cloudy", "bewölkt"], fog: ["mdi:weather-fog", "Nebel"],
  hail: ["mdi:weather-hail", "Hagel"], lightning: ["mdi:weather-lightning", "Gewitter"], "lightning-rainy": ["mdi:weather-lightning-rainy", "Gewitter"],
  partlycloudy: ["mdi:weather-partly-cloudy", "teils sonnig"], pouring: ["mdi:weather-pouring", "starker Regen"], rainy: ["mdi:weather-rainy", "Regen"],
  snowy: ["mdi:weather-snowy", "Schnee"], "snowy-rainy": ["mdi:weather-snowy-rainy", "Schneeregen"], sunny: ["mdi:weather-sunny", "sonnig"],
  windy: ["mdi:weather-windy", "windig"], "windy-variant": ["mdi:weather-windy-variant", "windig"], exceptional: ["mdi:alert-circle-outline", "aussergewöhnlich"],
};
const PASS = { open: ["offen", "#5fdca0"], restricted: ["bedingt offen", "#ffc36b"], closed: ["geschlossen", "#ff8a7d"] };

class Panorama extends HzCard {
  static css = `
    ha-card{border:0;color:#fff;background:var(--sky)}
    .p{position:relative;height:290px}
    svg{position:absolute;inset:0;width:100%;height:100%;display:block}
    .top{position:absolute;inset:0 0 auto;display:flex;justify-content:space-between;padding:22px 26px;gap:16px;text-shadow:0 1px 8px #0007}
    .clock{font-size:92px}
    .date{font-size:17px;line-height:22px;margin-top:2px}
    .wx{display:flex;gap:26px;align-items:flex-start}
    .now{display:flex;align-items:center;gap:12px;padding:0}
    .now ha-icon{--mdc-icon-size:46px}
    .now .num{font-size:64px}
    .now small{display:block;font-size:14px;line-height:18px;margin-top:2px}
    .fc{display:flex;gap:18px;text-align:center;font-size:14px;line-height:18px}
    .fc ha-icon{--mdc-icon-size:24px;display:block;margin:4px 0}
    .fc i{font-style:normal;opacity:.8}
    .chips{position:absolute;left:24px;right:24px;top:133px;display:flex;flex-wrap:wrap;gap:8px}
    .chip{display:inline-flex;align-items:center;gap:7px;padding:5px 12px 5px 9px;border-radius:16px;font-size:14px;line-height:20px;font-weight:500;background:#0b1622b8;text-shadow:none}
    .chip ha-icon{--mdc-icon-size:18px}
    .chip.hot{background:#b3261e}
    .pass{position:absolute;transform:translateX(-50%);width:20%;text-align:center;padding:0 2px 2px}
    .pass b{display:block;width:10px;height:10px;margin:-7px auto 10px;border-radius:50%;background:var(--c);border:2px solid #0f1c28}
    .pass span{display:block;font-size:15px;line-height:19px;font-weight:600}
    .pass em{display:block;font-style:normal;font-size:13px;line-height:17px;color:var(--c)}
    button:focus-visible{outline-color:#fff}
    @container (max-width:1200px){.chips{position:static;padding:4px 16px 16px;background:var(--rock)}.chip{background:#ffffff24}}
    @container (max-width:900px){.fc{display:none}}
    @container (max-width:560px){
      .top{padding:16px 16px}.clock{font-size:66px}.date{font-size:14px;line-height:19px}.now{gap:8px}.now .num{font-size:46px}.now ha-icon{--mdc-icon-size:34px}
      .now small{font-size:13px}.chip{font-size:13px;padding:3px 10px 3px 7px}.pass span{font-size:13px}.pass em{font-size:11px;line-height:14px}
    }`;
  weather(h) { return this._config.weather ?? Object.keys(h.states).find((k) => k.startsWith("weather.")); }
  watch(h) { return [this.weather(h), "sun.sun", ID.waste, ID.level, ID.civil, ID.game, ID.score, ...PASSES.map((p) => p.id)]; }
  set hass(h) { super.hass = h; this._forecast(); }
  disconnectedCallback() { super.disconnectedCallback(); this._off?.then((f) => f?.()); this._off = null; }
  _forecast() {
    const h = this._hass, id = this.weather(h);
    if (this._off || !this.isConnected || !id || !(at(h, id).supported_features & 1)) return;
    this._off = h.connection.subscribeMessage((m) => { this._fc = m.forecast; this._draw(); }, { type: "weather/subscribe_forecast", forecast_type: "daily", entity_id: id })
      .catch(() => null);
  }
  sky(h) {
    const e = at(h, "sun.sun").elevation ?? 20;
    if (e < -8) return ["#0b1424", "#1d2f4a", "#1a2a40", "#0f1c28", "#4d6480"];
    if (e < 6) return ["#27385c", "#b0715f", "#47506c", "#17242f", "#a3a5b8"];
    return ["#2a5f91", "#7fabcb", "#6288a5", "#1c313f", "#dfe9f0"];
  }
  render(h) {
    const now = local(h), [a, b, back, rock, snow] = this.sky(h);
    const month = +now.day.slice(5, 7), low = month >= 11 || month <= 4 ? 0.62 : 0.24;
    const w = h.states[this.weather(h)], [icon, word] = WEATHER[w?.state] ?? ["mdi:thermometer", ""];
    const t = w?.attributes.temperature;
    const wx = w && t != null ? `<button class="now" data-id="${esc(w.entity_id)}"><ha-icon icon="${icon}"></ha-icon><div><div class="num">${Math.round(t)}°</div><small>${word}</small></div></button>` : "";
    const days = (this._fc ?? []).map((f) => [local(h, f.datetime).day, f]).filter(([d]) => d > now.day).slice(0, 4);
    const fc = days.map(([d, f]) => `<div>${wd(d)}<ha-icon icon="${(WEATHER[f.condition] ?? ["mdi:help"])[0]}"></ha-icon>${Math.round(f.temperature)}°${f.templow != null ? ` <i>${Math.round(f.templow)}°</i>` : ""}</div>`).join("");
    const shown = PASSES.filter((p) => has(h, p.id));
    const passes = shown.map((p) => {
      const [text, color] = PASS[h.states[p.id].state] ?? ["unbekannt", "#c3ccd6"], info = at(h, p.id).info;
      return `<button class="pass" data-id="${p.id}" style="left:${p.x / 10}%;top:${(saddle(p.alt) / 3).toFixed(1)}%;--c:${color}" title="${esc(info || `${p.name}, ${p.alt} m (${Math.round(p.alt * 3.28084)} ft)`)}"><b></b><span>${p.name}</span><em>${text}</em></button>`;
    }).join("");
    return `<style>ha-card{--rock:${rock}}</style><div class="p" style="background:linear-gradient(${a},${b} 72%)">
      <svg viewBox="0 0 1000 300" preserveAspectRatio="none" aria-hidden="true">
        <defs><linearGradient id="s" gradientUnits="userSpaceOnUse" x1="0" y1="112" x2="0" y2="300"><stop offset="0" stop-color="${snow}"/><stop offset="${low}" stop-color="${rock}"/><stop offset="1" stop-color="${rock}"/></linearGradient></defs>
        <path d="${BACK}" fill="${back}" opacity=".75"/><path d="${FRONT}" fill="url(#s)"/></svg>
      <div class="top"><div><div class="num clock">${now.time}</div><div class="date">${LONG[utc(now.day).getUTCDay()]}, ${dmy(now.day)}</div></div>
        <div class="wx">${fc ? `<div class="fc">${fc}</div>` : ""}${wx}</div></div>${passes}</div>${this.chips(h, now)}`;
  }
  /** Only what matters now. */
  chips(h, now) {
    const out = [], add = (id, icon, text, hot) => out.push(`<button class="chip${hot ? " hot" : ""}" data-id="${id}"><ha-icon icon="${icon}"></ha-icon>${esc(text)}</button>`);
    if (st(h, ID.civil)?.state === "on") add(ID.civil, "mdi:bullhorn", at(h, ID.civil).title || "Alertswiss", true);
    if (+st(h, ID.level)?.state >= 3) add(ID.level, "mdi:alert", `${at(h, ID.level).kind}, Stufe ${st(h, ID.level).state}`, true);
    const p = (at(h, ID.waste).upcoming ?? []).find((x) => x.date >= now.day);
    if (p && dist(h, p.date) <= 1) add(ID.waste, "mdi:trash-can", `${dist(h, p.date) ? "Morgen" : "Heute"} ${p.kinds.join(", ")}`);
    const g = at(h, ID.game).game, s = st(h, ID.game)?.state;
    if (g && (s === "live" || s === "intermission")) add(ID.game, "mdi:hockey-puck", `${g.home?.abbr} ${g.home?.score ?? 0}:${g.away?.score ?? 0} ${g.away?.abbr}`, true);
    else if (g && s === "scheduled" && g.date === now.day) add(ID.game, "mdi:hockey-puck", `Heute ${g.time ?? ""} ${g.home?.abbr} – ${g.away?.abbr}`);
    return out.length ? `<div class="chips">${out.join("")}</div>` : "";
  }
}

// --- collections ----------------------------------------------------------------------------------------------------

const KINDS = [["kehricht", "#5d6b7a", "mdi:trash-can"], ["papier", "#2f7fc1", "mdi:newspaper-variant-outline"], ["karton", "#a9743f", "mdi:package-variant"],
  ["grün", "#4f9a3d", "mdi:leaf"], ["metall", "#7d6fb0", "mdi:nut"], ["christb", "#1f7d4f", "mdi:pine-tree"]];
const kind = (k) => KINDS.find(([w]) => k.toLowerCase().includes(w)) ?? ["", "#8a7a3c", "mdi:recycle"];

class Waste extends HzCard {
  static css = `
    .n{display:flex;align-items:center;gap:16px;width:100%;margin-bottom:12px}
    .bin{flex:none;width:60px;height:60px;border-radius:14px;display:grid;place-items:center;color:#fff;background:var(--c)}
    .bin ha-icon{--mdc-icon-size:34px}
    .n .num{font-size:40px}.n p{margin:3px 0 0;font-size:14px;line-height:19px}
    .row .m{white-space:nowrap}
    .row{display:grid;grid-template-columns:auto 1fr auto;gap:12px;align-items:center;padding:9px 0;border-top:1px solid var(--line);font-size:14px;line-height:20px}
    .row ha-icon{--mdc-icon-size:20px;color:var(--c)}`;
  watch() { return [ID.waste]; }
  render(h) {
    if (!has(h, ID.waste)) return missing("Die Abfuhr");
    if (!st(h, ID.waste)) return down("mdi:trash-can-outline", "Abfuhr");
    const today = local(h).day, up = (at(h, ID.waste).upcoming ?? []).filter((p) => p.date >= today), [n, ...rest] = up;
    if (!n) return `<div class="in">${head("mdi:trash-can-outline", "Abfuhr")}<div class="empty">Keine Termine bekannt.</div></div>`;
    const k = kind(n.kinds[0]), word = inDays(dist(h, n.date));
    return `<div class="in">${head("mdi:trash-can-outline", "Abfuhr")}
      <button class="n" data-id="${ID.waste}"><span class="bin" style="--c:${k[1]}"><ha-icon icon="${k[2]}"></ha-icon></span>
        <span><div class="num">${word[0].toUpperCase() + word.slice(1)}</div><p><b>${esc(n.kinds.join(", "))}</b> <span class="m">${wd(n.date)} ${dmy(n.date)}</span></p></span></button>
      ${rest.slice(0, this._config.rows ?? 5).map((p) => { const c = kind(p.kinds[0]); return `<div class="row"><ha-icon icon="${c[2]}" style="--c:${c[1]}"></ha-icon><span>${esc(p.kinds.join(", "))}</span><span class="m">${wd(p.date)} ${dmy(p.date)}</span></div>`; }).join("")}</div>`;
  }
}

// --- shift plan -----------------------------------------------------------------------------------------------------

const hue = (c) => (/^#[0-9a-f]{6}$/i.test(c ?? "") ? c : "#5d6b7a");
const hours = (h, s) => (s.start ? `${local(h, s.start).time}–${local(h, s.end).time}` : "ganzer Tag");

class Shift extends HzCard {
  static css = `
    .two{display:grid;grid-template-columns:1fr 1fr;gap:10px;margin-bottom:12px}
    .d{padding:11px 13px;border-radius:10px;background:color-mix(in srgb,var(--c) 18%,transparent)}
    .d .num{font-size:30px;margin:7px 0 3px;overflow-wrap:anywhere}.d small{font-size:13px;line-height:17px;display:block}
    .week{display:grid;grid-template-columns:repeat(7,1fr);gap:4px;text-align:center;font-size:12px;line-height:16px}
    .week div{padding:6px 0 7px;border-radius:8px;background:var(--soft);min-width:0}
    .week b{display:block;margin:5px auto 0;width:calc(100% - 8px);border-radius:5px;padding:2px 0;background:color-mix(in srgb,var(--c) 26%,transparent);overflow:hidden;white-space:nowrap;font-weight:600}`;
  watch() { return [ID.shift]; }
  render(h) {
    if (!has(h, ID.shift)) return missing("Der Schichtplan");
    const title = this._config.title ?? "Schichtplan";
    if (h.states[ID.shift].state === "unavailable") return down("mdi:briefcase-clock", title);
    const up = at(h, ID.shift).upcoming ?? [], base = utc(local(h).day);
    const day = (i) => new Date(+base + i * 864e5).toISOString().slice(0, 10);
    const on = (i) => up.find((s) => s.date === day(i));
    const big = [0, 1].map((i) => { const s = on(i); return `<div class="d" style="--c:${hue(s?.color)}"><small class="m">${i ? "Morgen" : "Heute"}</small><div class="num">${esc(s?.name ?? "Frei")}</div><small>${s ? hours(h, s) : "keine Schicht"}</small></div>`; }).join("");
    const week = [2, 3, 4, 5, 6, 7, 8].map((i) => { const s = on(i); return `<div title="${esc(s ? `${s.name} ${hours(h, s)}` : "frei")}"><span class="m">${wd(day(i))}</span><br>${+day(i).slice(8)}.${s ? `<b style="--c:${hue(s.color)}">${esc(s.code || s.name)}</b>` : `<b style="--c:transparent">–</b>`}</div>`; }).join("");
    return `<div class="in">${head("mdi:briefcase-clock", title)}<div class="two">${big}</div><div class="week">${week}</div></div>`;
  }
}

// --- warnings -------------------------------------------------------------------------------------------------------

const LEVEL = ["#2e9e68", "#2e9e68", "#c9a400", "#e07b00", "#d32f2f", "#8e1b3a"];
class Warnings extends HzCard {
  static css = `
    .calm{display:flex;gap:13px;align-items:center;font-size:14px;line-height:20px}
    .calm ha-icon{--mdc-icon-size:28px;color:var(--ok);flex:none}
    .w{display:grid;grid-template-columns:auto 1fr;gap:0 13px;padding:11px 0;border-top:1px solid var(--line);font-size:14px;line-height:20px}
    .w:first-of-type{border:0;padding-top:0}
    .lv{width:38px;height:38px;border-radius:9px;display:grid;place-items:center;color:#fff;background:var(--c);font-size:28px;padding-top:4px;box-sizing:border-box}
    .lv ha-icon{--mdc-icon-size:22px;margin-top:-4px}
    i{font-style:normal;white-space:nowrap}
    .w p{margin:3px 0 0;display:-webkit-box;-webkit-line-clamp:3;-webkit-box-orient:vertical;overflow:hidden}`;
  watch() { return [ID.level, ID.civil]; }
  render(h) {
    if (!has(h, ID.level) && !has(h, ID.civil)) return missing("Unwetter und Alertswiss");
    const when = (t) => { const l = local(h, t); return `${wd(l.day)} ${dmy(l.day)} ${l.time}`; };
    const now = Date.now();
    const list = (at(h, ID.level).warnings ?? []).filter((w) => !w.end || new Date(w.end) > now).map((w) =>
      `<div class="w"><span class="lv num" style="--c:${LEVEL[w.level] ?? LEVEL[5]}">${w.level}</span><div><b>${esc(w.name)}</b>${w.outlook ? ` <span class="m">Vorschau</span>` : ""}<div class="m">${w.start ? `<i>ab ${when(w.start)}</i>` : ""}${w.end ? ` <i>bis ${when(w.end)}</i>` : ""}</div>${w.text ? `<p>${esc(w.text)}</p>` : ""}</div></div>`);
    const civil = (at(h, ID.civil).alerts ?? []).map((a) =>
      `<div class="w"><span class="lv num" style="--c:${a.all_clear ? LEVEL[0] : LEVEL[4]}"><ha-icon icon="${a.all_clear ? "mdi:check" : "mdi:bullhorn"}"></ha-icon></span><div><b>${esc(a.title)}</b><div class="m">${esc([a.publisher, a.area].filter(Boolean).join(", "))}</div>${a.text ? `<p>${esc(a.text)}</p>` : ""}</div></div>`);
    const off = [[ID.level, "MeteoSchweiz"], [ID.civil, "Alertswiss"]].filter(([id]) => h.states[id]?.state === "unavailable").map((x) => x[1]);
    const note = off.length ? `<div class="empty">${off.join(" und ")}: keine Antwort, die Angaben können fehlen.</div>` : "";
    const calm = !note && !list.length && !civil.length ? `<div class="calm"><ha-icon icon="mdi:shield-check"></ha-icon><div>Keine Warnungen<div class="m">${[has(h, ID.level) && "MeteoSchweiz", has(h, ID.civil) && "Alertswiss"].filter(Boolean).join(" und ")}</div></div></div>` : "";
    return `<div class="in">${head("mdi:alert-outline", "Warnungen")}${civil.join("")}${list.join("")}${note}${calm}</div>`;
  }
}

// --- departures -----------------------------------------------------------------------------------------------------

const badge = (l) => (/^Bus/.test(l) ? ["#ffcf33", "#1c1c1c"] : /^S\d/.test(l) ? ["#1f5fa8", "#fff"] : ["#d5291d", "#fff"]);
class Departures extends HzCard {
  static css = `
    .row{display:grid;grid-template-columns:58px 58px minmax(0,1fr) auto;gap:0 11px;align-items:center;padding:8px 0;border-top:1px solid var(--line);font-size:14px;line-height:19px}
    .row:first-of-type{border:0;padding-top:0}
    .min{font-size:32px;text-align:right;padding-top:4px}.min small{font:400 12px/1 var(--ha-font-family-body,sans-serif);color:var(--secondary-text-color);margin-left:3px}
    .line{text-align:center;border-radius:5px;font-size:13px;font-weight:700;line-height:22px;background:var(--b);color:var(--f);white-space:nowrap}
    .to{overflow:hidden;text-overflow:ellipsis;white-space:nowrap}
    .late{color:var(--bad);font-weight:600}
    .pl{min-width:22px;text-align:center;font-size:13px;line-height:22px;border-radius:5px;background:var(--soft)}
    .off .to{text-decoration:line-through}.off .min{color:var(--secondary-text-color)}`;
  watch() { return [this._config.entity]; }
  static getStubConfig(h) { return { entity: Object.keys(h.states).find((k) => k.startsWith(BOARD)) }; }
  render(h) {
    const id = this._config.entity, e = h.states[id];
    if (!e) return missing("Diese Haltestelle");
    const name = (e.attributes.friendly_name ?? "").replace(/^(Abfahrten\s+)+/, "") || "Abfahrten", now = Date.now();
    const all = (e.attributes.departures ?? []).map((d) => ({ ...d, real: +new Date(d.planned) + (d.delay || 0) * 6e4 })).filter((d) => d.real > now);
    const icon = all.length && all.every((d) => /^Bus/.test(d.line)) ? "mdi:bus" : "mdi:train";
    if (e.state === "unavailable") return down(icon, name);
    const rows = all.slice(0, this._config.rows ?? 8).map((d) => {
      const [b, f] = badge(d.line), m = Math.floor((d.real - now) / 6e4), far = m >= 100;
      return `<div class="row${d.cancelled ? " off" : ""}"><span class="num min">${d.cancelled ? "–" : far ? `${Math.floor(m / 60)}<small>h</small>` : `${m}<small>min</small>`}</span>
        <span class="line" style="--b:${b};--f:${f}">${esc(d.line)}</span>
        <div><div class="to">${esc(d.to)}</div><div class="m">${local(h, d.planned).time}${d.cancelled ? ` <span class="late">fällt aus</span>` : d.delay > 0 ? ` <span class="late">+${d.delay}</span>` : ""}</div></div>
        ${d.platform ? `<span class="pl" title="${icon === "mdi:bus" ? "Kante" : "Gleis"}">${esc(d.platform)}</span>` : "<span></span>"}</div>`;
    }).join("");
    return `<div class="in">${head(icon, name)}${rows || `<div class="empty">In nächster Zeit fährt hier nichts.</div>`}</div>`;
  }
}

// --- hockey ---------------------------------------------------------------------------------------------------------

const logo = (t) => (/^https:\/\//.test(t?.logo ?? "") ? `<img src="${esc(t.logo)}" alt="${esc(t.abbr)}" loading="lazy">` : `<span class="abbr">${esc(t?.abbr ?? "?")}</span>`);
const FORM = (r) => (/^(W|OTW|SOW)/.test(r) ? ["S", "var(--ok)", "Sieg"] : ["N", "var(--bad)", "Niederlage"]);

class Hockey extends HzCard {
  static css = `
    .vs{display:grid;grid-template-columns:1fr auto 1fr;gap:10px;align-items:center;text-align:center;width:100%;font-size:14px;line-height:18px}
    .vs img{box-sizing:border-box;padding:9px;border-radius:50%;background:#fff;box-shadow:0 0 0 1px var(--line);width:68px;height:68px;object-fit:contain;display:block;margin:0 auto 7px}
    .vs .abbr{display:grid;place-items:center;width:68px;height:68px;margin:0 auto 7px;border-radius:50%;background:var(--soft);font-weight:700}
    .mid .num{font-size:58px;white-space:nowrap}.mid small{display:block;font-size:13px;line-height:17px;margin-top:3px}
    .live{display:inline-flex;align-items:center;gap:6px;color:var(--bad);font-weight:700}
    .live::before{content:"";width:8px;height:8px;border-radius:50%;background:currentColor;animation:b 1.6s ease-in-out infinite}
    @keyframes b{50%{opacity:.25}} @media (prefers-reduced-motion:reduce){.live::before{animation:none}}
    .ev{margin-top:10px;text-align:center;font-size:14px;line-height:19px}
    .facts{display:flex;align-items:flex-end;gap:22px;margin:16px 0 12px;padding-top:14px;border-top:1px solid var(--line);font-size:13px;line-height:16px}
    .facts .num{font-size:36px}
    .form{margin-left:auto;text-align:right}.form div{display:flex;gap:4px;margin-bottom:5px}
    .form b{width:20px;height:20px;border-radius:5px;display:grid;place-items:center;font-size:12px;color:#fff;background:var(--c)}
    .sub{font-size:13px;margin:12px 0 4px}
    table{border-collapse:collapse;width:100%;font-size:14px;line-height:20px}
    td{padding:5px 6px}td:first-child{padding-left:8px}td:last-child{padding-right:8px;text-align:right}
    td.m{white-space:nowrap}td.r{text-align:right;font-variant-numeric:tabular-nums}
    td img,td .abbr{width:20px;height:20px;object-fit:contain;display:block}td .abbr{width:auto}td img{box-sizing:border-box;width:24px;height:24px;padding:3px;border-radius:50%;background:#fff}
    tr.fav td{background:var(--soft);font-weight:700}tr.fav td:first-child{border-radius:7px 0 0 7px}tr.fav td:last-child{border-radius:0 7px 7px 0}`;
  watch() { return [ID.game, ID.score, ID.rank, ID.points, ID.next]; }
  render(h) {
    if (!has(h, ID.game)) return missing("Hockey");
    if (h.states[ID.game].state === "unavailable") return down("mdi:hockey-puck", "Hockey");
    const s = h.states[ID.game].state, a = at(h, ID.game), g = a.game, today = local(h).day;
    const when = (x) => { const l = x.startAt ? local(h, x.startAt) : { day: x.date, time: x.time ?? "" }; return l; };
    let top = `<div class="empty">Zurzeit ist kein Spiel angesetzt.</div>`, title = "";
    if (g?.home && g.away) {
      const live = s === "live" || s === "intermission", l = when(g);
      title = live ? `<span class="live">Live</span>` : s === "finished" ? "Schlussstand" : "Nächstes Spiel";
      const mid = s === "scheduled"
        ? `<div class="num">${esc(l.time)}</div><small class="m">${l.day === today ? "heute" : `${wd(l.day)} ${dmy(l.day)}`}</small>`
        : `<div class="num">${esc(g.home.score ?? 0)}:${esc(g.away.score ?? 0)}</div><small class="m">${live ? esc(s === "intermission" ? "Pause" : [g.period, g.clock].filter(Boolean).join(" ")) : `${wd(l.day)} ${dmy(l.day)}`}</small>`;
      const e = live && g.lastEvent;
      top = `<button class="vs" data-id="${ID.game}"><div>${logo(g.home)}${esc(g.home.name)}</div><div class="mid">${mid}</div><div>${logo(g.away)}${esc(g.away.name)}</div></button>`
        + (e?.type === "goal" ? `<div class="ev">Tor ${esc(e.team)}${e.player ? `: <b>${esc(e.player)}</b>` : ""} <span class="m">${esc(e.time)}</span></div>` : "");
    }
    const num = (id, word, dot) => (st(h, id) ? `<div><div class="num">${esc(st(h, id).state)}${dot}</div><span class="m">${word}</span></div>` : "");
    const form = (a.form ?? []).slice(-5).map((r) => { const [t, c, w] = FORM(r); return `<b style="--c:${c}" title="${w}">${t}</b>`; }).join("");
    const facts = num(ID.rank, "Rang", ".") + num(ID.points, "Punkte", "") + (form ? `<div class="form"><div>${form}</div><span class="m">Letzte Spiele</span></div>` : "");
    const table = a.standings ?? [], me = table.findIndex((t) => t.fav), from = Math.max(0, Math.min(me - 2, table.length - 5));
    const rank = me < 0 ? "" : `<div class="sub m">Tabelle</div><table>${table.slice(from, from + 5).map((t) => `<tr class="${t.fav ? "fav" : ""}"><td>${t.rank}.</td>${t.logo ? `<td>${logo(t)}</td>` : ""}<td>${esc(t.abbr)}</td><td class="r m">${t.gp} Sp</td><td class="r">${t.pts}</td></tr>`).join("")}</table>`;
    const games = (a.games ?? []).filter((x) => x.status === "scheduled" && x.id !== g?.id && x.date >= today).slice(0, this._config.games ?? 3);
    const next = games.length ? `<div class="sub m">Danach</div><table>${games.map((x) => `<tr><td>${logo(x.opp)}</td><td>${x.isHome ? "gegen" : "bei"} ${esc(x.opp?.name)}</td><td class="m">${wd(x.date)} ${dmy(x.date)}</td></tr>`).join("")}</table>` : "";
    return `<div class="in">${head("mdi:hockey-puck", a.team || "Hockey", title)}${top}${facts ? `<div class="facts">${facts}</div>` : ""}${rank}${next}</div>`;
  }
}

// --- registration ---------------------------------------------------------------------------------------------------

const CARDS = [["panorama", Panorama, "Panorama", "Uhr, Wetter und Pässe"], ["abfuhr", Waste, "Abfuhr", "Nächste Termine"], ["schicht", Shift, "Schichtplan", "Heute, morgen und die Woche"],
  ["warnungen", Warnings, "Warnungen", "MeteoSchweiz und Alertswiss"], ["abfahrten", Departures, "Abfahrten", "Eine Haltestelle"], ["hockey", Hockey, "Hockey", "Spiel, Rang und Tabelle"]];
window.customCards ??= [];
for (const [key, cls, name, description] of CARDS) {
  if (customElements.get(`hauszentrale-${key}`)) continue;
  customElements.define(`hauszentrale-${key}`, cls);
  window.customCards.push({ type: `hauszentrale-${key}`, name: `Hauszentrale: ${name}`, description, preview: true });
}

/** `strategy: {type: custom:hauszentrale}`: the whole dashboard from what is set up. */
class Dashboard extends HTMLElement {
  static async generate(config, h) {
    const card = (key, more = {}) => ({ type: `custom:hauszentrale-${key}`, ...more });
    const boards = Object.keys(h.states).filter((k) => k.startsWith(BOARD)).sort().map((entity) => card("abfahrten", { entity }));
    const first = [has(h, ID.shift) && card("schicht"), has(h, ID.waste) && card("abfuhr"), (has(h, ID.level) || has(h, ID.civil)) && card("warnungen")].filter(Boolean);
    const columns = [first, has(h, ID.game) ? [card("hockey")] : [], ...boards.map((b) => [b])].filter((c) => c.length);
    const max = Math.min(4, Math.max(1, columns.length));
    return {
      title: "Hauszentrale",
      views: [{
        title: "Hauszentrale", path: "hauszentrale", type: "sections", max_columns: max, dense_section_placement: true,
        sections: [{ type: "grid", column_span: max, cards: [card("panorama", config.weather ? { weather: config.weather } : {})] }, ...columns.map((cards) => ({ type: "grid", cards }))],
      }],
    };
  }
}
if (!customElements.get("ll-strategy-dashboard-hauszentrale")) {
  customElements.define("ll-strategy-dashboard-hauszentrale", Dashboard);
  (window.customStrategies ??= []).push({ type: "hauszentrale", strategyType: "dashboard", name: "Hauszentrale", description: "Panorama mit Pässen, Abfuhr, Hockey, Abfahrten, Warnungen und Schichtplan" });
}
