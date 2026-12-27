// Dashboard of the Hauszentrale integration: one card per module, cards for lamps, calendars, phones, Proxmox, Synology and
// the router from the integrations of Home Assistant, and a dashboard strategy that puts them together.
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
  ha-card{display:block;height:100%;box-sizing:border-box;overflow:hidden;container-type:inline-size;color:var(--primary-text-color);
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
    if (html === this._html || this._hold) return;
    this._html = html;
    if (!this.shadowRoot) {
      this.attachShadow({ mode: "open" }).addEventListener("click", (e) => {
        const lamp = e.target.closest?.("button[data-lamp]");
        if (lamp) return this.act(lamp);
        const id = e.target.closest?.("[data-id]")?.dataset.id;
        if (id) this.dispatchEvent(new CustomEvent("hass-more-info", { detail: { entityId: id }, bubbles: true, composed: true }));
      });
      // no redraw while a slider is being moved
      this.shadowRoot.addEventListener("input", (e) => {
        e.target.style.setProperty("--v", `${e.target.value}%`);
        e.target.parentElement.querySelector(".m").textContent = `${e.target.value} %`;
        this._hold = true; clearTimeout(this._free);
        this._free = setTimeout(() => { this._hold = false; this._html = null; this._draw(); }, 2000);
      });
      this.shadowRoot.addEventListener("change", (e) => { if (e.target.dataset.lamp) this.act(e.target); });
      this.shadowRoot.innerHTML = `<style>${BASE}${this.constructor.css ?? ""}</style><ha-card></ha-card>`;
    }
    const card = this.shadowRoot.querySelector("ha-card");
    const f = this.shadowRoot.activeElement, d = f && Object.keys(f.dataset)[0];
    card.innerHTML = html;
    if (d) [...card.querySelectorAll(`${f.localName}[data-${d}]`)].find((x) => x.dataset[d] === f.dataset[d])?.focus();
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
    .pic{display:flex;align-items:center;gap:11px}.pic img{width:60px;height:60px;flex:none;border-radius:12px;object-fit:cover}.pic .abbr{display:none}
    .pic+.num{margin:11px 0 0}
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
    const big = [0, 1].map((i) => {
      const s = on(i), label = `<small class="m">${i ? "Morgen" : "Heute"}</small>`, name = `<div class="num">${esc(s?.name ?? "Frei")}</div>`, time = `<small>${s ? hours(h, s) : "keine Schicht"}</small>`;
      return `<div class="d" style="--c:${hue(s?.color)}">${s?.image ? `<div class="pic"><img src="${esc(s.image)}" alt="" referrerpolicy="no-referrer"><div>${label}${time}</div></div>${name}` : label + name + time}</div>`;
    }).join("");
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

// --- other integrations of Home Assistant: found by platform and translation key, not by (translated) entity ids ----

const num = (s) => (s && !NONE.has(s.state) && Number.isFinite(+s.state) ? +s.state : null);
const de = (v, digits = 0) => v.toLocaleString("de-CH", { minimumFractionDigits: digits, maximumFractionDigits: digits });
const visible = (h, id) => !h.entities?.[id]?.hidden;
const idsOf = (h, domain) => Object.keys(h.states).filter((k) => k.startsWith(`${domain}.`) && visible(h, k)).sort();

/** The devices of an integration with their entities; `t` by translation key, `c` by device class (where there is no key). */
const cache = new Map();
function devicesOf(h, platform) {
  const old = cache.get(platform);
  if (old?.e === h.entities && old.d === h.devices) return old.list;
  const by = new Map();
  for (const e of Object.values(h.entities ?? {})) {
    if (e.platform !== platform || !e.device_id) continue;
    const d = h.devices?.[e.device_id];
    if (!d) continue;
    if (!by.has(d.id)) by.set(d.id, { id: d.id, name: d.name_by_user || d.name || "", model: d.model, via: d.via_device_id, ids: [] });
    by.get(d.id).ids.push(e.entity_id);
  }
  const list = [...by.values()].sort((a, b) => a.name.localeCompare(b.name, "de", { numeric: true }));
  cache.set(platform, { e: h.entities, d: h.devices, list });
  return list;
}
const key = (h, d, k, domain = "sensor") => h.states[d.ids.find((i) => i.startsWith(`${domain}.`) && h.entities[i].translation_key === k)];
const cls = (h, d, c) => h.states[d.ids.find((i) => i.startsWith("sensor.") && !h.entities[i].translation_key && at(h, i).device_class === c)];
const inner = (name) => name.match(/\(([^()]*)\)\s*$/)?.[1] ?? name;

/** "seit 12 Tagen" from the moment of the start. */
function since(s) {
  const t = s && !NONE.has(s.state) ? Date.parse(s.state) : NaN;
  if (Number.isNaN(t)) return "";
  const m = Math.max(0, (Date.now() - t) / 6e4);
  if (m < 60) return `seit ${Math.floor(m)} min`;
  if (m < 2880) return `seit ${Math.floor(m / 60)} h`;
  return `seit ${de(Math.floor(m / 1440))} Tagen`;
}
const METER = `
  .mt{display:grid;grid-template-columns:auto 1fr;gap:4px 10px;font-size:14px;line-height:19px}
  .mt b{text-align:right;font-weight:600;font-variant-numeric:tabular-nums}
  .mt i{grid-column:1/-1;height:6px;border-radius:3px;background:var(--line);overflow:hidden}
  .mt i::before{content:"";display:block;height:100%;width:var(--v);background:var(--c);border-radius:3px}
  .st{display:inline-flex;align-items:center;gap:7px}
  .st::before{content:"";flex:none;width:9px;height:9px;border-radius:50%;background:var(--c)}`;
const meter = (label, v, text) => (v == null ? "" : `<div class="mt" style="--v:${Math.min(100, Math.max(0, v))}%;--c:${v >= 90 ? "var(--bad)" : v >= 80 ? "var(--mid)" : "var(--ok)"}"><span>${esc(label)}</span><b>${text ?? `${Math.round(v)} %`}</b><i></i></div>`);
const state = (ok, text) => `<span class="st" style="--c:var(--${ok === null ? "line" : ok ? "ok" : "bad"})">${esc(text)}</span>`;

// --- lamps ----------------------------------------------------------------------------------------------------------

class Lamps extends HzCard {
  static css = `
    .l{display:grid;grid-template-columns:44px minmax(0,1fr) auto;gap:2px 13px;align-items:center;padding:9px 0;border-top:1px solid var(--line);font-size:14px;line-height:19px}
    .l:first-of-type{border:0;padding-top:0}
    .bulb{width:44px;height:44px;border-radius:12px;display:grid;place-items:center;background:var(--soft);color:var(--secondary-text-color);transition:background .15s}
    .bulb ha-icon{--mdc-icon-size:24px}
    .on .bulb{background:var(--c);color:#231a05}.gone{opacity:.55}
    .n{overflow:hidden;text-overflow:ellipsis;white-space:nowrap}
    input{grid-column:2/-1;width:100%;margin:4px 0 0;height:22px;appearance:none;background:none;cursor:pointer}
    input::-webkit-slider-runnable-track{height:6px;border-radius:3px;background:linear-gradient(90deg,#d9951e var(--v),var(--line) var(--v))}
    input::-moz-range-track{height:6px;border-radius:3px;background:linear-gradient(90deg,#d9951e var(--v),var(--line) var(--v))}
    input::-webkit-slider-thumb{appearance:none;width:18px;height:18px;margin-top:-6px;border-radius:50%;background:#d9951e}
    input::-moz-range-thumb{width:18px;height:18px;border:0;border-radius:50%;background:#d9951e}
    input:focus-visible{outline:2px solid var(--primary-color);border-radius:8px}
    .all{padding:3px 10px;font-weight:500;color:var(--primary-color)}`;
  static ids(h, c = {}) {
    return c.entities ?? idsOf(h, "light").filter((id) => !at(h, id).entity_id && h.entities?.[id]?.platform !== "group");
  }
  watch(h) { return Lamps.ids(h, this._config); }
  act(el) {
    const id = el.dataset.lamp;
    if (el.localName === "input") this._hass.callService("light", "turn_on", { entity_id: id, brightness_pct: +el.value });
    else if (id === "all") this._hass.callService("light", "turn_off", { entity_id: this.watch(this._hass).filter((x) => this._hass.states[x]?.state === "on") });
    else this._hass.callService("light", this._hass.states[id].state === "on" ? "turn_off" : "turn_on", { entity_id: id });
  }
  render(h) {
    const ids = Lamps.ids(h, this._config).filter((id) => has(h, id));
    if (!ids.length) return `<div class="in">${head("mdi:lightbulb-group-outline", "Lampen")}<div class="empty">In Home Assistant gibt es noch keine Lampen.</div></div>`;
    const lit = ids.filter((id) => h.states[id].state === "on").length;
    const rows = ids.map((id) => {
      const s = h.states[id], a = s.attributes, on = s.state === "on", gone = s.state === "unavailable", name = a.friendly_name ?? id;
      const pct = on && a.brightness != null ? Math.max(1, Math.round(a.brightness / 2.55)) : null, dim = (a.supported_color_modes ?? []).some((m) => m !== "onoff" && m !== "unknown");
      const c = a.color_mode !== "color_temp" && a.rgb_color ? `rgb(${a.rgb_color.map(Number).join()})` : "#ffc64d";
      return `<div class="l${on ? " on" : ""}${gone ? " gone" : ""}" style="--c:${c}"><button class="bulb" data-lamp="${esc(id)}" aria-pressed="${on}" aria-label="${esc(name)} ${on ? "ausschalten" : "einschalten"}"${gone ? " disabled" : ""}><ha-icon icon="${on ? "mdi:lightbulb-on" : "mdi:lightbulb-outline"}"></ha-icon></button>
        <button class="n" data-id="${esc(id)}">${esc(name)}</button><span class="m">${gone ? "nicht erreichbar" : on ? (pct == null ? "an" : `${pct} %`) : "aus"}</span>
        ${on && dim && pct != null ? `<input type="range" style="--v:${pct}%" min="1" max="100" value="${pct}" data-lamp="${esc(id)}" aria-label="Helligkeit ${esc(name)}">` : ""}</div>`;
    }).join("");
    return `<div class="in">${head("mdi:lightbulb-group-outline", "Lampen", lit > 1 ? `<button class="all" data-lamp="all">Alle aus</button>` : lit ? "1 an" : "alle aus")}${rows}</div>`;
  }
}

// --- calendars ------------------------------------------------------------------------------------------------------

const TINT = ["#2f7fc1", "#c2571a", "#2e8f63", "#8a55b5", "#b98a00", "#c23b63"];
class Agenda extends HzCard {
  static css = `
    .day{display:grid;grid-template-columns:46px minmax(0,1fr);gap:0 14px;padding:10px 0;border-top:1px solid var(--line)}
    .day:first-of-type{border:0;padding-top:0}
    .dt{text-align:center;font-size:12px;line-height:15px}.dt .num{font-size:32px;margin-top:5px}
    .today .dt{color:var(--primary-color)}
    .ev{display:grid;grid-template-columns:4px minmax(0,1fr);gap:10px;font-size:14px;line-height:19px;padding:2px 0}
    .ev::before{content:"";border-radius:2px;background:var(--c)}
    .ev+.ev{margin-top:6px}`;
  static ids(h, c = {}) { return c.entities ?? idsOf(h, "calendar").filter((id) => h.entities?.[id]?.platform !== "hauszentrale"); }
  watch(h) { return Agenda.ids(h, this._config); }
  set hass(h) {
    const old = this._hass, ids = this._config ? Agenda.ids(h, this._config) : [];
    super.hass = h;
    if (!this._at || Date.now() - this._at > 6e5 || ids.some((id) => old?.states[id] !== h.states[id])) this.ready = this._load(ids).catch(() => {});
  }
  async _load(ids) {
    this._at = Date.now();
    const run = (this._run = (this._run ?? 0) + 1), h = this._hass, start = new Date(), end = new Date(+start + (this._config.days ?? 14) * 864e5);
    const got = await Promise.all(ids.map((id, i) => h.callApi("GET", `calendars/${id}?start=${start.toISOString()}&end=${end.toISOString()}`)
      .then((l) => l.map((e) => ({ ...e, i })), () => null)));
    if (run !== this._run) return;
    this._failed = got.filter((x) => !x).length;
    this._events = got.flatMap((x) => x ?? []);
    this._draw();
  }
  render(h) {
    const top = head("mdi:calendar-month-outline", "Termine"), now = Date.now(), today = local(h).day;
    if (!Agenda.ids(h, this._config).length) return `<div class="in">${top}<div class="empty">In Home Assistant gibt es noch keinen Kalender.</div></div>`;
    if (!this._events) return `<div class="in">${top}<div class="empty">Termine werden geladen …</div></div>`;
    const list = this._events.map((e) => {
      const all = !e.start.dateTime, first = all ? e.start.date : local(h, e.start.dateTime).day;
      const last = all ? new Date(+utc(e.end.date) - 864e5).toISOString().slice(0, 10) : local(h, e.end.dateTime).day;
      return { ...e, all, last, first, day: first < today ? today : first, sort: all ? "" : local(h, e.start.dateTime).time };
    }).filter((e) => (e.all ? e.last >= today : +new Date(e.end.dateTime) > now))
      .sort((a, b) => (a.day + a.sort).localeCompare(b.day + b.sort)).slice(0, this._config.rows ?? 8);
    const days = Map.groupBy ? Map.groupBy(list, (e) => e.day) : list.reduce((m, e) => m.set(e.day, [...(m.get(e.day) ?? []), e]), new Map());
    const html = [...days].map(([d, es]) => `<div class="day${d === today ? " today" : ""}"><div class="dt">${d === today ? "heute" : wd(d)}<div class="num" title="${dmy(d)}">${+d.slice(8)}</div></div><div>${es.map((e) => {
      const time = e.all ? (e.last > e.day ? `bis ${wd(e.last)} ${dmy(e.last)}` : "ganzer Tag") : e.first < e.day ? `bis ${local(h, e.end.dateTime).time}` : `${e.sort}${e.last === e.first && e.end.dateTime !== e.start.dateTime ? `–${local(h, e.end.dateTime).time}` : ""}`;
      return `<div class="ev" style="--c:${TINT[e.i % TINT.length]}"><div>${esc(e.summary || "Termin")}<div class="m">${esc([time, e.location].filter(Boolean).join(", "))}</div></div></div>`;
    }).join("")}</div></div>`).join("");
    return `<div class="in">${top}${html || (this._failed ? "" : `<div class="empty">In den nächsten ${this._config.days ?? 14} Tagen steht nichts an.</div>`)}${this._failed ? `<div class="empty">Ein Kalender antwortet gerade nicht.</div>` : ""}</div>`;
  }
}

// --- people and phones ----------------------------------------------------------------------------------------------

class Phones extends HzCard {
  static css = `${METER}
    .who{display:flex;flex-wrap:wrap;gap:8px 20px;font-size:14px;line-height:20px;margin-bottom:14px}
    .ph{display:block;width:100%;margin-top:11px}`;
  static phones(h) { return devicesOf(h, "mobile_app").map((d) => ({ d, s: h.states[d.ids.find((i) => i.startsWith("sensor.") && at(h, i).device_class === "battery")] })).filter((x) => num(x.s) != null); }
  static people(h) { return idsOf(h, "person").map((id) => h.states[id]).filter((s) => !NONE.has(s.state)); }
  static any(h) { return Phones.phones(h).length > 0 || Phones.people(h).length > 0; }
  watch(h) { return [...idsOf(h, "person"), ...devicesOf(h, "mobile_app").flatMap((d) => d.ids.filter((i) => /battery/.test(i)))]; }
  render(h) {
    const who = Phones.people(h).map((s) => `<button data-id="${esc(s.entity_id)}">${state(s.state === "home" ? true : null, `${s.attributes.friendly_name}: ${s.state === "home" ? "zu Hause" : s.state === "not_home" ? "unterwegs" : s.state}`)}</button>`).join("");
    const rows = Phones.phones(h).map(({ d, s }) => {
      const v = num(s), st = h.states[d.ids.find((i) => /battery_state$/.test(i))]?.state, load = st === "charging";
      const c = load ? "#2f7fc1" : v <= 15 ? "var(--bad)" : v <= 30 ? "var(--mid)" : "var(--ok)";
      return `<button class="ph" data-id="${esc(s.entity_id)}"><span class="mt" style="--v:${v}%;--c:${c}"><span>${esc(d.name)}</span><b>${load ? `<span class="m" style="font-weight:400">lädt</span> ` : ""}${Math.round(v)} %</b><i></i></span></button>`;
    }).join("");
    return `<div class="in">${head("mdi:cellphone", "Personen und Handys")}${who ? `<div class="who">${who}</div>` : ""}${rows}${who || rows ? "" : `<div class="empty">Kein Handy mit der Home-Assistant-App verbunden.</div>`}</div>`;
  }
}

// --- Proxmox VE -----------------------------------------------------------------------------------------------------

class Proxmox extends HzCard {
  static css = `${METER}
    .node+.node{margin-top:18px;padding-top:16px;border-top:1px solid var(--line)}
    .hd{display:flex;align-items:baseline;flex-wrap:wrap;gap:6px 12px;margin-bottom:12px;font-size:14px}
    .hd .num{font-size:30px}.hd .m{margin-left:auto;white-space:nowrap}
    .ms{display:grid;grid-template-columns:repeat(auto-fit,minmax(150px,1fr));gap:12px 22px;margin-bottom:14px}
    .gs{display:grid;grid-template-columns:repeat(auto-fill,minmax(210px,1fr));gap:0 22px}
    .g{display:grid;grid-template-columns:minmax(0,1fr) auto;gap:10px;padding:7px 0;border-top:1px solid var(--line);font-size:14px;line-height:19px}
    .g .st{min-width:0}.g .st span{overflow:hidden;text-overflow:ellipsis;white-space:nowrap}
    .g .m{white-space:nowrap;font-size:13px;font-variant-numeric:tabular-nums}`;
  watch(h) { return devicesOf(h, "proxmoxve").flatMap((d) => d.ids); }
  render(h) {
    const all = devicesOf(h, "proxmoxve"), nodes = all.filter((d) => d.model === "Node");
    if (!nodes.length) return `<div class="in">${head("mdi:server", "Proxmox")}<div class="empty">Die Integration «Proxmox VE» ist in Home Assistant noch nicht eingerichtet.</div></div>`;
    const pc = (d, a) => num(key(h, d, a)), guests = all.filter((d) => d.model === "VM" || d.model === "Container");
    const run = (d) => key(h, d, d.model === "VM" ? "vm_status" : "container_status")?.state;
    const html = nodes.map((n) => {
      const s = key(h, n, "node_status")?.state ?? { on: "online", off: "offline" }[key(h, n, "status", "binary_sensor")?.state], up = s === "online";
      const mine = guests.filter((g) => g.via === n.id).sort((a, b) => (run(b) === "running") - (run(a) === "running"));
      const disks = all.filter((d) => d.model === "Storage" && d.via === n.id).map((d) => meter(inner(d.name), pc(d, "storage_used_percentage"))).join("");
      const rows = mine.map((g) => {
        const p = g.model === "VM" ? "vm" : "container", r = run(g), on = r === "running", cpu = pc(g, `${p}_cpu`), mem = pc(g, `${p}_memory_percentage`);
        const word = { stopped: "aus", suspended: "angehalten", paused: "angehalten" }[r] ?? "unbekannt";
        return `<div class="g"><span class="st" style="--c:var(--${on ? "ok" : "line"})"><span title="${g.model}">${esc(g.name)}</span></span><span class="m">${on ? [cpu != null && `CPU ${Math.round(cpu)} %`, mem != null && `RAM ${Math.round(mem)} %`].filter(Boolean).join(" · ") || "läuft" : word}</span></div>`;
      }).join("");
      const bad = key(h, n, "node_backup_status", "binary_sensor")?.state === "on";
      return `<div class="node"><div class="hd"><span class="num">${esc(n.name)}</span>${state(up, up ? "online" : s === "offline" ? "offline" : "keine Antwort")}${bad ? state(false, "letztes Backup fehlgeschlagen") : ""}<span class="m">${up ? since(cls(h, n, "uptime") ?? cls(h, n, "timestamp")) : ""}</span></div>
        <div class="ms">${meter("CPU", pc(n, "node_cpu"))}${meter("RAM", pc(n, "node_memory_percentage"))}${disks}</div>${rows ? `<div class="gs">${rows}</div>` : ""}</div>`;
    }).join("");
    return `<div class="in">${head("mdi:server", "Proxmox", guests.length ? `${guests.filter((g) => run(g) === "running").length} von ${guests.length} laufen` : "")}${html}</div>`;
  }
}

// --- Synology -------------------------------------------------------------------------------------------------------

class Synology extends HzCard {
  static css = `${METER}
    .nas+.nas{margin-top:18px;padding-top:16px;border-top:1px solid var(--line)}
    .hd{display:flex;align-items:baseline;gap:12px;margin-bottom:12px;font-size:14px}
    .hd .num{font-size:30px;overflow-wrap:anywhere}.hd .m{margin-left:auto;white-space:nowrap}
    .ms{display:grid;gap:11px;margin-bottom:12px}
    .rw{display:flex;justify-content:space-between;gap:12px;padding:7px 0;border-top:1px solid var(--line);font-size:14px;line-height:19px}`;
  watch(h) { return devicesOf(h, "synology_dsm").flatMap((d) => d.ids); }
  render(h) {
    const all = devicesOf(h, "synology_dsm"), nas = all.filter((d) => key(h, d, "cpu_total_load") || key(h, d, "memory_real_usage"));
    if (!nas.length) return `<div class="in">${head("mdi:nas", "Synology")}<div class="empty">Die Integration «Synology DSM» ist in Home Assistant noch nicht eingerichtet.</div></div>`;
    const good = (s) => (!s || NONE.has(s.state) ? null : s.state === "normal");
    const temp = (s) => (num(s) == null ? "" : `${Math.round(num(s))} ${esc(s.attributes.unit_of_measurement ?? "°C")}`);
    const html = nas.map((n) => {
      const parts = all.filter((d) => d.via === n.id), safe = key(h, n, "status", "binary_sensor")?.state;
      const down = key(h, n, "cpu_total_load")?.state === "unavailable";
      const vol = parts.map((d) => {
        const v = num(key(h, d, "volume_percentage_used")) ?? num(key(h, d, "partition_percentage_used")), ok = good(key(h, d, "volume_status"));
        return meter(inner(d.name), v) + (ok === false ? state(false, `${inner(d.name)}: ${key(h, d, "volume_status").state}`) : "");
      }).join("");
      const disks = parts.filter((d) => key(h, d, "disk_status")).map((d) => { const s = key(h, d, "disk_status"), ok = good(s); return `<div class="rw">${state(ok, inner(d.name) + (ok === false ? `: ${s.state}` : ""))}<span class="m">${temp(cls(h, d, "temperature"))}</span></div>`; }).join("");
      const updates = all.filter((d) => d.id === n.id || d.via === n.id).flatMap((d) => d.ids).filter((i) => i.startsWith("update.") && h.states[i]?.state === "on").length;
      return `<div class="nas"><div class="hd"><span class="num">${esc(n.name)}</span><span class="m">${temp(cls(h, n, "temperature"))}</span></div>
        ${down ? `<div class="empty">Die Synology antwortet gerade nicht.</div>` : `<div class="ms">${meter("CPU", num(key(h, n, "cpu_total_load")))}${meter("RAM", num(key(h, n, "memory_real_usage")))}${vol}</div>${disks}
        ${safe === "on" || safe === "off" ? `<div class="rw">${state(safe === "off", safe === "off" ? "Sicherheit in Ordnung" : "Sicherheitsberater meldet etwas")}</div>` : ""}
        ${updates ? `<div class="rw"><span>Updates verfügbar</span><b>${updates}</b></div>` : ""}`}</div>`;
    }).join("");
    return `<div class="in">${head("mdi:nas", "Synology")}${html}</div>`;
  }
}

// --- internet (FRITZ!Box) -------------------------------------------------------------------------------------------

const MBIT = { "kB/s": 0.008, "KiB/s": 0.008192, "MB/s": 8, "MiB/s": 8.388608, "GB/s": 8000, "B/s": 8e-6, "bit/s": 1e-6, "kbit/s": 0.001, "Mbit/s": 1, "Gbit/s": 1000 };
const mbit = (s) => (num(s) == null || !MBIT[s.attributes.unit_of_measurement] ? null : num(s) * MBIT[s.attributes.unit_of_measurement]);
class Internet extends HzCard {
  static css = `${METER}
    .two{display:grid;grid-template-columns:1fr 1fr;gap:18px;margin-bottom:14px;font-size:13px;line-height:17px}
    .two .num{font-size:38px;margin:9px 0 2px}.two small{font:400 13px/1 var(--ha-font-family-body,sans-serif);color:var(--secondary-text-color);margin-left:4px}
    .rw{display:flex;justify-content:space-between;gap:12px;padding:7px 0;border-top:1px solid var(--line);font-size:14px;line-height:19px}`;
  static box(h) { return devicesOf(h, "fritz").find((d) => key(h, d, "kb_s_received") || key(h, d, "is_connected", "binary_sensor")); }
  watch(h) { return Internet.box(h)?.ids ?? []; }
  render(h) {
    const d = Internet.box(h), top = (r = "") => head("mdi:router-wireless", "Internet", r);
    if (!d) return `<div class="in">${top()}<div class="empty">Die Integration «FRITZ!Box Tools» ist in Home Assistant noch nicht eingerichtet.</div></div>`;
    const on = key(h, d, "is_connected", "binary_sensor")?.state ?? key(h, d, "is_linked", "binary_sensor")?.state;
    const rate = (label, s, max) => { const v = mbit(s), m = mbit(max); return v == null ? "" : `<div><span class="m">${label}</span><div class="num">${de(v, v < 10 ? 1 : 0)}<small>Mbit/s</small></div>${m ? `<span class="m">von ${de(Math.round(m))}</span>` : ""}</div>`; };
    const line = (label, v) => (v ? `<div class="rw"><span class="m">${label}</span><span>${v}</span></div>` : "");
    const sum = (s) => (num(s) == null ? "" : `${de(num(s))} ${esc(s.attributes.unit_of_measurement ?? "GB")}`), cpu = num(key(h, d, "cpu_temperature"));
    return `<div class="in">${top(on === "on" || on === "off" ? state(on === "on", on === "on" ? "verbunden" : "getrennt") : "keine Antwort")}
      <div class="two">${rate("Download", key(h, d, "kb_s_received"), key(h, d, "max_kb_s_received"))}${rate("Upload", key(h, d, "kb_s_sent"), key(h, d, "max_kb_s_sent"))}</div>
      ${line("Verbindung", since(key(h, d, "connection_uptime")))}${line("Empfangen", sum(key(h, d, "gb_received")))}${line("Gesendet", sum(key(h, d, "gb_sent")))}${line("Temperatur Router", cpu == null ? "" : `${Math.round(cpu)} °C`)}</div>`;
  }
}

// --- registration ---------------------------------------------------------------------------------------------------

const CARDS = [["panorama", Panorama, "Panorama", "Uhr, Wetter und Pässe"], ["abfuhr", Waste, "Abfuhr", "Nächste Termine"], ["schicht", Shift, "Schichtplan", "Heute, morgen und die Woche"],
  ["warnungen", Warnings, "Warnungen", "MeteoSchweiz und Alertswiss"], ["abfahrten", Departures, "Abfahrten", "Eine Haltestelle"], ["hockey", Hockey, "Hockey", "Spiel, Rang und Tabelle"],
  ["lampen", Lamps, "Lampen", "Schalten und dimmen"], ["termine", Agenda, "Termine", "Alle Kalender zusammen"], ["handys", Phones, "Personen und Handys", "Wer ist da, Akkus"],
  ["proxmox", Proxmox, "Proxmox", "Server, VMs und Container"], ["synology", Synology, "Synology", "Auslastung, Volumes und Platten"], ["internet", Internet, "Internet", "FRITZ!Box"]];
window.customCards ??= [];
for (const [key, cls, name, description] of CARDS) {
  if (customElements.get(`hauszentrale-${key}`)) continue;
  customElements.define(`hauszentrale-${key}`, cls);
  window.customCards.push({ type: `hauszentrale-${key}`, name: `Hauszentrale: ${name}`, description, preview: true });
}

/** Columns the sections view has room for; the limits are a little high, as one too many would wrap. */
function columnsFor(h) {
  const w = window.innerWidth - (h.dockedSidebar === "docked" && window.innerWidth > 870 ? 256 : 0);
  return w >= 1450 ? 4 : w >= 1100 ? 3 : w >= 750 ? 2 : 1;
}

/** Real heights of the cards at the width of a column. */
async function measure(h, cards, width) {
  const box = document.createElement("div");
  box.style.cssText = `position:absolute;visibility:hidden;left:-9999px;top:0;width:${width}px`;
  document.body.append(box);
  try {
    const els = cards.map((c) => {
      const el = document.createElement(c.type.slice(7));
      el.style.height = "auto";
      el.setConfig(c);
      el.hass = h;
      box.append(el);
      return el;
    });
    // the calendar card asks for its events first
    await Promise.race([Promise.all(els.map((el) => el.ready)), new Promise((ok) => setTimeout(ok, 2500))]);
    return els.map((el) => el.offsetHeight || 300);
  } finally { box.remove(); }
}

/** Spreads the cards so that the columns end at about the same height; the first ones stay on top. */
function spread(cards, heights, n) {
  const GAP = 8, order = cards.map((_, i) => i), top = order.slice(0, n), rest = order.slice(n).sort((x, y) => heights[y] - heights[x]);
  const sums = top.map((i) => heights[i]), at = new Array(cards.length);
  top.forEach((i, c) => { at[i] = c; });
  let best = Infinity, found = null, tries = 0;
  const go = (k) => {
    if (tries++ > 200000) return;
    if (k === rest.length) {
      const cost = sums.reduce((t, v) => t + v * v, 0);
      if (cost < best) { best = cost; found = [...at]; }
      return;
    }
    // shortest column first: a good answer comes early, even if not everything can be tried
    for (const c of sums.map((_, c) => c).sort((x, y) => sums[x] - sums[y])) {
      sums[c] += heights[rest[k]] + GAP; at[rest[k]] = c;
      go(k + 1);
      sums[c] -= heights[rest[k]] + GAP;
    }
  };
  go(0);
  return top.map((_, c) => cards.filter((_, i) => found[i] === c));
}

/** `strategy: {type: custom:hauszentrale}`: the whole dashboard from what is set up. */
class Dashboard extends HTMLElement {
  static async generate(config, h) {
    const hide = new Set(config.hide ?? []);
    const boards = Object.keys(h.states).filter((k) => k.startsWith(BOARD)).sort().map((entity) => ["abfahrten", true, { entity, rows: 5 }]);
    // by importance: the first ones are at the top of the columns
    const cards = [
      ["schicht", has(h, ID.shift)], ["termine", Agenda.ids(h).length], ["hockey", has(h, ID.game)], ...boards.slice(0, 1), ["abfuhr", has(h, ID.waste)],
      ["lampen", Lamps.ids(h).length], ...boards.slice(1), ["warnungen", has(h, ID.level) || has(h, ID.civil)], ["handys", Phones.any(h)],
      ["proxmox", devicesOf(h, "proxmoxve").length], ["synology", devicesOf(h, "synology_dsm").length], ["internet", Internet.box(h)],
    ].filter(([key, there]) => there && !hide.has(key)).map(([key, , more]) => ({ type: `custom:hauszentrale-${key}`, ...more }));
    const fit = columnsFor(h), n = Math.max(1, Math.min(fit, config.columns ?? 4, cards.length));
    const width = Math.min(500, (window.innerWidth - (h.dockedSidebar === "docked" ? 256 : 0) - 32 * (n + 1)) / n);
    const columns = n === 1 ? [cards] : spread(cards, await measure(h, cards, width), n);
    const sections = columns.filter((c) => c.length).map((c) => ({ type: "grid", cards: c }));
    if (!hide.has("panorama")) sections.unshift({ type: "grid", column_span: n, cards: [{ type: "custom:hauszentrale-panorama", ...(config.weather ? { weather: config.weather } : {}) }] });
    return { title: "Hauszentrale", views: [{ title: "Hauszentrale", path: "hauszentrale", type: "sections", max_columns: n, sections }] };
  }
}
if (!customElements.get("ll-strategy-dashboard-hauszentrale")) {
  customElements.define("ll-strategy-dashboard-hauszentrale", Dashboard);
  (window.customStrategies ??= []).push({ type: "hauszentrale", strategyType: "dashboard", name: "Hauszentrale", description: "Panorama mit Pässen, Abfuhr, Hockey, Abfahrten, Warnungen und Schichtplan" });
}
