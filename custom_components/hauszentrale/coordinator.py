"""One coordinator per source, so a source that is down does not take the others with it."""

from __future__ import annotations

from collections.abc import Awaitable, Callable
from dataclasses import dataclass, field
from datetime import timedelta
import logging
import time
from typing import Any

from homeassistant.config_entries import ConfigEntry
from homeassistant.core import HomeAssistant
from homeassistant.helpers.aiohttp_client import async_create_clientsession
from homeassistant.helpers.update_coordinator import DataUpdateCoordinator, UpdateFailed
from homeassistant.util import dt as dt_util

from . import api
from .const import (
    CONF_CANTONS, CONF_HOCKEY_DEVICE, CONF_HOCKEY_TEAM, CONF_HOCKEY_URL, CONF_PASSES, CONF_PLZ,
    CONF_SHIFT_LINK, CONF_STATIONS, CONF_WASTE_AREA, DOMAIN, PASSES,
)

_LOGGER = logging.getLogger(__name__)


class Source[T](DataUpdateCoordinator[T]):
    """Polls one source."""

    def __init__(self, hass: HomeAssistant, entry: ConfigEntry, name: str, every: timedelta, load: Callable[[], Awaitable[T]]) -> None:
        super().__init__(hass, _LOGGER, config_entry=entry, name=f"{DOMAIN} {name}", update_interval=every)
        self._load = load

    async def _async_update_data(self) -> T:
        try:
            return await self._load()
        except api.ApiError as e:
            raise UpdateFailed(str(e)) from None
        except (KeyError, TypeError, ValueError, AttributeError) as e:
            raise UpdateFailed(f"Unerwartete Antwort ({type(e).__name__})") from None


class HockeySource(Source[api.Hockey]):
    """Every 5 minutes, every 30 seconds around a game; table and next games every 10 minutes."""

    extras: Callable[[], Awaitable[tuple[list, list]]] | None = None
    _table: list = []
    _next: list = []
    _extras_at: float = 0

    async def _async_update_data(self) -> api.Hockey:
        data = await super()._async_update_data()
        if self.extras and time.monotonic() >= self._extras_at:
            table, following = await self.extras()
            self._table, self._next = table or self._table, following or self._next
            self._extras_at = time.monotonic() + 595
        data.standings = data.standings or self._table
        # the gameday list may hold the game of the day only
        if not any(g.get("id") != (data.game or {}).get("id") and g.get("status") == "scheduled" for g in data.games):
            data.games = data.games + [g for g in self._next if g["id"] not in {x.get("id") for x in data.games}]
        self.update_interval = timedelta(seconds=30 if data.hot else 300)
        return data


@dataclass
class Sources:
    """What is configured; None: this module is off."""

    waste: Source[list[api.Pickup]] | None
    warnings: Source[list[api.Warning]] | None
    civil: Source[list[api.CivilAlert]] | None
    passes: Source[dict[str, api.Pass]] | None
    boards: dict[str, Source[list[api.Departure]]]
    shifts: Source[list[api.Shift]] | None
    hockey: HockeySource | None
    ids: set[str] = field(default_factory=set)  # unique ids of the entities in use

    @property
    def all(self) -> list[Source]:
        single = [self.waste, self.warnings, self.civil, self.passes, self.shifts, self.hockey]
        return [s for s in single if s] + list(self.boards.values())


type HauszentraleEntry = ConfigEntry[Sources]


def build(hass: HomeAssistant, entry: HauszentraleEntry) -> Sources:
    c: dict[str, Any] = dict(entry.data)
    s = async_create_clientsession(hass)

    def src(name: str, minutes: int, load: Callable[[], Awaitable[Any]]) -> Source:
        return Source(hass, entry, name, timedelta(minutes=minutes), load)

    def board(station: str) -> Source:
        return src(station, 5, lambda: api.board(s, station))

    area, plz, cantons, link, device = (c.get(k) for k in (CONF_WASTE_AREA, CONF_PLZ, CONF_CANTONS, CONF_SHIFT_LINK, CONF_HOCKEY_DEVICE))
    ice = HockeySource(
        hass, entry, "Hockey", timedelta(minutes=5), lambda: api.hockey(s, c[CONF_HOCKEY_URL], c[CONF_HOCKEY_TEAM], device),
    ) if device else None
    if ice:
        ice.extras = lambda: api.hockey_extras(s, c[CONF_HOCKEY_URL], c[CONF_HOCKEY_TEAM], device)
    return Sources(
        waste=src("Abfuhr", 360, lambda: api.waste(s, area, dt_util.now().date())) if area else None,
        warnings=src("Unwetter", 15, lambda: api.warnings(s, plz)) if plz else None,
        civil=src("Alertswiss", 5, lambda: api.civil(s, set(cantons))) if cantons else None,
        passes=src("Pässe", 30, lambda: api.passes(s, list(PASSES))) if c.get(CONF_PASSES) else None,
        boards={st: board(st) for st in c.get(CONF_STATIONS) or []},
        shifts=src("Schichtplan", 30, lambda: api.shifts(s, link)) if link else None,
        hockey=ice,
    )
