"""Reads the same sources as the Hauszentrale app. No Home Assistant imports, so it can be tested alone."""

from __future__ import annotations

import asyncio
from dataclasses import asdict, dataclass, field
from datetime import date, datetime, time, timedelta
from html import unescape
import json
import re
from typing import Any
from zoneinfo import ZoneInfo

import aiohttp

ZURICH = ZoneInfo("Europe/Zurich")
HEADERS = {"User-Agent": "Hauszentrale-HomeAssistant", "Accept-Language": "de-CH,de"}
TIMEOUT = aiohttp.ClientTimeout(total=25)

ZAKU = "https://zaku.sammelkalender.ch"
METEO = "https://app-prod-ws.meteoswiss-app.ch/v1/plzDetail"
CIVIL = "https://www.alert.swiss/content/alertswiss-internet/de/home/_jcr_content/polyalert.alertswiss_alerts.actual.json"
TCS = "https://www.tcs.ch/de/tools/verkehrsinfo/paesse-in-der-schweiz.php"
BOARD = "https://transport.opendata.ch/v1/stationboard"

WARN_NAMES = {
    0: "Wind", 1: "Gewitter", 2: "Regen", 3: "Schnee", 4: "Glätte", 5: "Frost", 6: "Rutschungen",
    7: "Hitze", 8: "Lawinen", 9: "Erdbeben", 10: "Waldbrand", 11: "Hochwasser", 12: "Trockenheit",
}

# not weather: avalanches and earthquakes are left out of the MeteoSwiss warnings
NOT_WEATHER = {8, 9}


class ApiError(Exception):
    """A source did not answer as expected; the text is meant for people."""


class AuthError(ApiError):
    """The login is not accepted (any more)."""


async def _get(session: aiohttp.ClientSession, url: str, name: str, **kw: Any) -> str:
    headers = HEADERS | kw.pop("headers", {})
    try:
        async with session.get(url, headers=headers, timeout=TIMEOUT, **kw) as r:
            if r.status in (401, 403):
                raise AuthError(f"{name}: Anmeldung oder Link ungültig ({r.status})")
            if r.status == 429:
                raise ApiError(f"{name}: zu viele Abfragen, später wieder")
            if r.status != 200:
                raise ApiError(f"{name} antwortet mit {r.status}")
            return await r.text()
    except (aiohttp.ClientError, asyncio.TimeoutError) as e:
        # the address may hold a token, so it never goes into the message
        raise ApiError(f"{name} nicht erreichbar ({type(e).__name__})") from None


def _json(body: str, name: str) -> Any:
    try:
        return json.loads(body)
    except ValueError:
        raise ApiError(f"{name}: unerwartete Antwort") from None


def clean(s: str | None) -> str:
    """HTML to plain text."""
    t = re.sub(r"<[^>]+>", "", re.sub(r"<br\s*/?>", "\n", s or ""))
    return unescape(t).replace("\xa0", " ").strip()


# --- collections (ZAKU Sammelkalender, canton of Uri) ---------------------------------------------------------------


@dataclass
class Pickup:
    date: date
    kinds: list[str]


async def waste_areas(session: aiohttp.ClientSession) -> dict[str, str]:
    """All collection areas: id to "place · area"."""
    year = date.today().year
    base = f"{ZAKU}/kunden_WANN_auswahl_form.php"
    places = _json(await _get(session, base, "Sammelkalender", params={"optGem": "GEM", "Jahr": year}), "Sammelkalender")

    async def of(p: dict) -> list[tuple[str, str]]:
        try:
            body = await _get(session, base, "Sammelkalender", params={"optGem": p["GEMid"], "fuerSage": 1, "Jahr": year})
            out = []
            for a in _json(body, "Sammelkalender"):
                if not a.get("SAGEid") or not a.get("SAGEname"):
                    continue
                place, name = str(p["GEMname"]).strip(), a["SAGEname"].strip()
                out.append((str(a["SAGEid"]), name if name.startswith(place) else f"{place} · {name}"))
            return out
        except ApiError:
            return []

    lists = await asyncio.gather(*(of(p) for p in places if p.get("GEMid") and p.get("GEMname")))
    found: dict[str, str] = {}
    for key, name in sorted((x for one in lists for x in one), key=lambda x: x[1]):
        found.setdefault(key, name)
    return found


def parse_waste(raw: str) -> list[Pickup]:
    end = raw.rfind("]")
    rows = _json(raw[: end + 1], "Sammelkalender")
    out = []
    for r in rows:
        kinds = [m[1] for m in re.findall(r"£([A-Z]{2})£([^£]+)£(#[0-9a-fA-F]{6})£", r.get("SA_onlyAbar") or "")]
        if kinds:
            out.append(Pickup(date.fromisoformat(r["DATUM"]), kinds))
    return sorted(out, key=lambda p: p.date)


async def waste(session: aiohttp.ClientSession, area: str, today: date) -> list[Pickup]:
    async def year(y: int) -> list[Pickup]:
        q = {"nGem": "null", "nAbar": "null", "nSage": area, "nStr": "null", "sDatum": "null", "delsel": "null", "jahr1": y}
        return parse_waste(await _get(session, f"{ZAKU}/kunden_sammlung_ausw_cont.php", "Sammelkalender", params=q))

    this = await year(today.year)
    try:
        following = await year(today.year + 1)
    except ApiError:
        following = []  # not published yet
    return this + following


# --- weather warnings (MeteoSwiss) and Alertswiss -------------------------------------------------------------------


@dataclass
class Warning:
    type: int
    name: str
    level: int
    start: datetime | None
    end: datetime | None
    outlook: bool
    text: str

    def relevant(self, now: datetime, level: int = 3) -> bool:
        """In force now or within 12 hours, as on the start page of the app."""
        return (
            not self.outlook and self.level >= level
            and (self.start is None or self.start < now + timedelta(hours=12)) and (self.end is None or self.end > now)
        )


def _ms(v: Any) -> datetime | None:
    return datetime.fromtimestamp(v / 1000, ZURICH) if isinstance(v, (int, float)) and v > 0 else None


def parse_warnings(body: str) -> list[Warning]:
    out = []
    for w in _json(body, "MeteoSchweiz").get("warnings") or []:
        if w.get("warnType") is None:
            continue
        kind = int(w["warnType"])
        if kind in NOT_WEATHER:
            continue
        out.append(Warning(
            kind, WARN_NAMES.get(kind, "Warnung"), int(w.get("warnLevel") or 0), _ms(w.get("validFrom")), _ms(w.get("validTo")),
            w.get("outlook") is True, clean(w.get("htmlText")),
        ))
    return sorted(out, key=lambda w: -w.level)


async def warnings(session: aiohttp.ClientSession, plz: str) -> list[Warning]:
    return parse_warnings(await _get(session, METEO, "MeteoSchweiz", params={"plz": f"{plz}00"}))


@dataclass
class CivilAlert:
    id: str
    title: str
    text: str
    publisher: str | None
    area: str
    severity: str
    all_clear: bool
    instructions: list[str]
    sent: str | None


def parse_civil(body: str, cantons: set[str]) -> list[CivilAlert]:
    out = []
    for o in _json(body, "Alertswiss").get("alerts") or []:
        key = o.get("identifier")
        if not key or key.startswith("TEST") or o.get("testAlert") is True or o.get("technicalTestAlert") is True:
            continue
        areas = o.get("areas") or []
        regions = {r.get("region") for a in areas for r in a.get("regions") or []}
        if o.get("nationWide") is not True and not regions & cantons:
            continue
        out.append(CivilAlert(
            key, clean((o.get("title") or {}).get("title")) or o.get("event") or "Meldung",
            clean((o.get("description") or {}).get("description")), o.get("publisherName"),
            ", ".join(d for a in areas if (d := (a.get("description") or {}).get("description"))),
            o.get("severity") or "", o.get("allClear") is True,
            [t for i in o.get("instructions") or [] if (t := clean(i.get("text")))], o.get("sent"),
        ))
    return out


async def civil(session: aiohttp.ClientSession, cantons: set[str]) -> list[CivilAlert]:
    return parse_civil(await _get(session, CIVIL, "Alertswiss"), cantons)


# --- mountain passes (TCS) ------------------------------------------------------------------------------------------


@dataclass
class Pass:
    key: str
    status: str | None  # open, restricted, closed
    text: str
    info: str | None


def parse_passes(html: str, keys: list[str]) -> dict[str, Pass]:
    items = {p.split('"', 1)[0]: p for p in html.split('<li class="item" data-search="')[1:]}

    def flat(s: str) -> str:
        return re.sub(r"\s+", " ", clean(s)).strip()

    out = {}
    for k in keys:
        if not (part := items.get(k)):
            continue
        m = re.search(r'title="Status"[^>]*/>\s*([^<]+?)\s*</div>', part)
        st = flat(m[1]) if m else ""
        low = st.lower()
        code = "closed" if low.startswith("geschlossen") else "restricted" if "einschränk" in low else "open" if low.startswith("offen") else None
        i = re.search(r'status-additional-info">(.*?)(</br>|<br|<span)', part, re.S)
        out[k] = Pass(k, code, st or "unbekannt", (flat(i[1]) or None) if i else None)
    if not out:
        raise ApiError("Pässe: keine Angabe (hat sich die TCS-Seite geändert?)")
    return out


async def passes(session: aiohttp.ClientSession, keys: list[str]) -> dict[str, Pass]:
    return parse_passes(await _get(session, TCS, "TCS"), keys)


# --- departures (transport.opendata.ch) -----------------------------------------------------------------------------


@dataclass
class Departure:
    planned: datetime
    delay: int
    line: str
    to: str
    platform: str | None
    cancelled: bool

    @property
    def real(self) -> datetime:
        return self.planned + timedelta(minutes=self.delay)


def parse_board(body: str) -> list[Departure]:
    out = []
    for d in _json(body, "Fahrplan").get("stationboard") or []:
        stop = d.get("stop") or {}
        if not (ts := stop.get("departureTimestamp")):
            continue
        cat, num = d.get("category") or "", d.get("number") or ""
        if cat in ("B", "BUS"):
            line = f"Bus {num}".strip()
        elif not num or num.startswith(cat):
            line = num or cat
        else:
            line = f"{cat}{num}" if cat in ("S", "SN") else f"{cat} {num}"
        out.append(Departure(
            datetime.fromtimestamp(ts, ZURICH), int(stop.get("delay") or 0), line, d.get("to") or "",
            (stop.get("prognosis") or {}).get("platform") or stop.get("platform"),
            stop.get("cancelled") is True or d.get("cancelled") is True,
        ))
    return sorted(out, key=lambda x: x.real)


async def board(session: aiohttp.ClientSession, station: str) -> list[Departure]:
    return parse_board(await _get(session, BOARD, "Fahrplan", params={"station": station, "limit": 16}))


# --- shift plan (Schichtklar widget link, read only) ----------------------------------------------------------------


@dataclass
class Shift:
    date: date
    name: str
    code: str | None
    start: datetime | None  # None: whole day
    end: datetime | None
    color: str | None
    image: str | None = None


def shift_link(text: str) -> str | None:
    """The data link from what was pasted: the link, the Scriptable script (BASE and TOKEN) or the token alone."""
    s = text.strip()
    if m := re.search(r"https://[^\s\"']+/api/widget/data\?token=[A-Za-z0-9._~%-]{20,}", s):
        return m[0]
    base = re.search(r'BASE\s*=\s*"(https://[^"]+)"', s)
    token = re.search(r'TOKEN\s*=\s*"([A-Za-z0-9._~-]{20,})"', s)
    if base and token:
        return f"{base[1].rstrip('/')}/api/widget/data?token={token[1]}"
    if re.fullmatch(r"[A-Za-z0-9._~-]{20,}", s):
        return f"https://schichten.rolfwalker.ch/api/widget/data?token={s}"
    return None


def parse_shifts(body: str, origin: str = "") -> list[Shift]:
    days = _json(body, "Schichtklar").get("days")
    if not isinstance(days, list):
        raise ApiError("Schichtklar: unerwartete Antwort")

    def hm(v: Any) -> time | None:
        try:
            return time.fromisoformat(v)
        except (TypeError, ValueError):
            return None

    def picture(sh: dict[str, Any]) -> str | None:
        p = sh.get("thumb") or sh.get("image")
        if not isinstance(p, str) or not p:
            return None
        return origin + p if p.startswith("/") else p if p.startswith(("https://", "http://")) else None

    out = []
    for d in days:
        sh = d.get("shift")
        if not isinstance(sh, dict):
            continue
        try:
            day = date.fromisoformat(d.get("date"))
        except (TypeError, ValueError):
            continue
        a, b = hm(sh.get("start")), hm(sh.get("end"))
        code = (sh.get("code") or "").strip() or None
        start = end = None
        if a and b and sh.get("allDay") is not True:
            start = datetime.combine(day, a, ZURICH)
            end = datetime.combine(day + timedelta(days=b <= a), b, ZURICH)
        out.append(Shift(day, (sh.get("name") or "").strip() or code or "Schicht", code, start, end, sh.get("color"), picture(sh)))
    return sorted(out, key=lambda s: s.date)


async def shifts(session: aiohttp.ClientSession, link: str) -> list[Shift]:
    return parse_shifts(await _get(session, link, "Schichtklar"), "/".join(link.split("/", 3)[:3]))


# --- hockey (own hockey app, «gameday» view) ------------------------------------------------------------------------

COOKIE = "hk_device"


@dataclass
class Hockey:
    mode: str | None
    team: str | None
    logo: str | None
    game: dict[str, Any] | None
    games: list[dict[str, Any]] = field(default_factory=list)
    rank: int | None = None
    points: int | None = None
    standings: list[dict[str, Any]] = field(default_factory=list)
    form: list[str] = field(default_factory=list)

    @property
    def status(self) -> str:
        """none, scheduled, live, intermission or finished."""
        s = (self.game or {}).get("status")
        if s is None:
            return "none"
        return s if s in ("live", "intermission", "finished") else "scheduled"

    @property
    def live(self) -> bool:
        return self.status in ("live", "intermission")

    @property
    def hot(self) -> bool:
        return self.live or self.mode in ("live", "pregame")

    @property
    def score(self) -> str | None:
        g = self.game or {}
        h, a = (g.get("home") or {}).get("score"), (g.get("away") or {}).get("score")
        return f"{h}:{a}" if h is not None and a is not None else None

    @property
    def next_start(self) -> datetime | None:
        """Face-off of the next game (today's one until it starts)."""
        rows = [self.game] if self.game and self.status == "scheduled" else []
        rows += [g for g in self.games if g.get("status") == "scheduled"]
        times = [t for g in rows if (t := game_time(g))]
        return min(times) if times else None


def game_time(g: dict[str, Any]) -> datetime | None:
    try:
        if g.get("startAt"):
            t = datetime.fromisoformat(g["startAt"].replace("Z", "+00:00"))
            return t if t.tzinfo else t.replace(tzinfo=ZURICH)
        return datetime.combine(date.fromisoformat(g["date"]), time.fromisoformat(g["time"]), ZURICH)
    except (KeyError, TypeError, ValueError):
        return None


def parse_hockey(body: str) -> Hockey:
    o = _json(body, "Hockey")
    team = o.get("team") or {}
    return Hockey(
        o.get("mode"), team.get("name"), team.get("logo"), o.get("game"), o.get("games") or [], o.get("rank"), o.get("points"),
        o.get("standings") or [], o.get("form") or [],
    )


async def hockey(session: aiohttp.ClientSession, base: str, team: str, device: str) -> Hockey:
    url = f"{base.rstrip('/')}/api/widget/team/{team}/gameday"
    return parse_hockey(await _get(session, url, "Hockey", params={"v": "2"}, headers={"Cookie": f"{COOKIE}={device}"}))


def parse_table(body: str, base: str, team: str) -> list[dict[str, Any]]:
    """The league table in the shape of the gameday view."""
    out = []
    for r in ((_json(body, "Hockey").get("data") or {}).get("rows")) or []:
        t = r.get("team") or {}
        logo = t.get("logo")
        out.append({
            "rank": r.get("rank"), "id": str(r.get("teamId")), "abbr": t.get("abbreviation") or t.get("abbr") or "",
            "logo": base + logo if logo and logo.startswith("/") else logo,
            "gp": r.get("gamesPlayed") or 0, "pts": r.get("points") or 0, "fav": str(r.get("teamId")) == team,
        })
    return out


def parse_next(body: str, base: str, team: str) -> list[dict[str, Any]]:
    """The next games in the shape of the gameday view."""
    out = []
    for g in _json(body, "Hockey").get("data") or []:
        if g.get("status") == "finished":
            continue
        home, away = g.get("home") or {}, g.get("away") or {}
        is_home = str(home.get("id") or g.get("homeTeamId")) == team
        opp = away if is_home else home
        logo = opp.get("logo")
        out.append({
            "id": g.get("id"), "date": g.get("date"), "time": g.get("time"), "isHome": is_home, "status": g.get("status") or "scheduled",
            "opp": {"abbr": opp.get("abbreviation") or opp.get("abbr") or "", "name": opp.get("name") or "", "logo": base + logo if logo and logo.startswith("/") else logo},
        })
    return sorted(out, key=lambda g: f"{g['date']}{g['time'] or ''}")


async def hockey_extras(session: aiohttp.ClientSession, base: str, team: str, device: str) -> tuple[list[dict[str, Any]], list[dict[str, Any]]]:
    """Table and next games; the gameday view often leaves them empty. What does not answer stays empty."""
    base = base.rstrip("/")

    async def one(path: str, parse: Any, **params: Any) -> list[dict[str, Any]]:
        try:
            return parse(await _get(session, base + path, "Hockey", params=params, headers={"Cookie": f"{COOKIE}={device}"}), base, team)
        except (ApiError, AttributeError, KeyError, TypeError, ValueError):
            return []

    table, following = await asyncio.gather(one("/api/standings", parse_table), one("/api/games/next", parse_next, team=team, limit=6))
    return table, following


async def hockey_login(session: aiohttp.ClientSession, base: str, name: str, pin: str) -> str:
    """Signs in with name and PIN; only the device cookie that comes back is kept."""
    try:
        async with session.post(
            f"{base.rstrip('/')}/api/auth/login", json={"name": name.strip(), "pin": pin.strip()}, headers=HEADERS, timeout=TIMEOUT,
        ) as r:
            if r.status >= 500 or r.status == 404:
                raise ApiError(f"Hockey antwortet mit {r.status}")
            if r.status != 200:
                raise AuthError("Name oder PIN falsch")
            c = r.cookies.get(COOKIE)
    except (aiohttp.ClientError, asyncio.TimeoutError) as e:
        raise ApiError(f"Hockey nicht erreichbar ({type(e).__name__})") from None
    if not c or not c.value:
        raise AuthError("Anmeldung ohne Geräte-Cookie")
    return c.value


def plain(o: Any) -> dict[str, Any]:
    """Dataclass to JSON values for attributes."""
    return {k: v.isoformat() if isinstance(v, (date, datetime)) else v for k, v in asdict(o).items()}
