"""Sensors."""

from __future__ import annotations

from datetime import date, datetime, timedelta
from typing import Any

from homeassistant.components.sensor import SensorDeviceClass, SensorEntity, SensorStateClass
from homeassistant.core import HomeAssistant
from homeassistant.helpers.entity_platform import AddConfigEntryEntitiesCallback
from homeassistant.util import dt as dt_util, slugify

from . import api
from .const import CONF_SHIFT_NAME, PASSES
from .coordinator import HauszentraleEntry, HockeySource, Source
from .entity import HzEntity


async def async_setup_entry(hass: HomeAssistant, entry: HauszentraleEntry, add: AddConfigEntryEntitiesCallback) -> None:
    s = entry.runtime_data
    out: list[SensorEntity] = []
    if s.waste:
        out.append(NextWaste(s.waste))
    if s.warnings:
        out.append(WarningLevel(s.warnings))
    if s.passes:
        out += [PassStatus(s.passes, k) for k in PASSES]
    out += [NextDeparture(src, st) for st, src in s.boards.items()]
    if s.shifts:
        name = entry.data.get(CONF_SHIFT_NAME) or "Schichtplan"
        out += [ShiftOn(s.shifts, name, "shift_today", 0), ShiftOn(s.shifts, name, "shift_tomorrow", 1)]
    if s.hockey:
        out += [HockeyStatus(s.hockey), HockeyScore(s.hockey), HockeyNext(s.hockey), HockeyNumber(s.hockey, "rank"), HockeyNumber(s.hockey, "points")]
    add(out)


class NextWaste(HzEntity[Source[list[api.Pickup]]], SensorEntity):
    _attr_device_class = SensorDeviceClass.DATE
    _unrecorded_attributes = frozenset({"upcoming"})

    def __init__(self, source: Source) -> None:
        super().__init__(source, "waste", "Abfuhr", "next_pickup")

    def _upcoming(self) -> list[api.Pickup]:
        today = dt_util.now().date()
        return [p for p in self.coordinator.data or [] if p.date >= today]

    @property
    def native_value(self) -> date | None:
        return next((p.date for p in self._upcoming()), None)

    @property
    def extra_state_attributes(self) -> dict[str, Any]:
        up = self._upcoming()
        return {
            "kinds": up[0].kinds if up else [], "days": (up[0].date - dt_util.now().date()).days if up else None,
            "upcoming": [api.plain(p) for p in up[:12]],
        }


class WarningLevel(HzEntity[Source[list[api.Warning]]], SensorEntity):
    _attr_state_class = SensorStateClass.MEASUREMENT
    _unrecorded_attributes = frozenset({"warnings"})

    def __init__(self, source: Source) -> None:
        super().__init__(source, "warnings", "Unwetter", "warning_level")

    def _now(self) -> list[api.Warning]:
        return [w for w in self.coordinator.data or [] if w.relevant(dt_util.now(), 1)]

    @property
    def native_value(self) -> int:
        """Highest level in force now or within 12 hours; 0: none."""
        return max((w.level for w in self._now()), default=0)

    @property
    def extra_state_attributes(self) -> dict[str, Any]:
        top = max(self._now(), key=lambda w: w.level, default=None)
        return {"kind": top.name if top else None, "warnings": [api.plain(w) for w in self.coordinator.data or []]}


class PassStatus(HzEntity[Source[dict[str, api.Pass]]], SensorEntity):
    _attr_device_class = SensorDeviceClass.ENUM
    _attr_options = ["open", "restricted", "closed"]

    def __init__(self, source: Source, key: str) -> None:
        super().__init__(source, "passes", "Pässe", key)
        self._key = key
        self._attr_translation_key = "mountain_pass"
        self._attr_translation_placeholders = {"name": PASSES[key]}

    @property
    def native_value(self) -> str | None:
        p = (self.coordinator.data or {}).get(self._key)
        return p.status if p else None

    @property
    def extra_state_attributes(self) -> dict[str, Any]:
        p = (self.coordinator.data or {}).get(self._key)
        return {"text": p.text, "info": p.info} if p else {}


class NextDeparture(HzEntity[Source[list[api.Departure]]], SensorEntity):
    _attr_device_class = SensorDeviceClass.TIMESTAMP
    _unrecorded_attributes = frozenset({"departures"})

    def __init__(self, source: Source, station: str) -> None:
        super().__init__(source, "departures", "Abfahrten", slugify(station))
        self._attr_translation_key = "departure"
        self._attr_translation_placeholders = {"station": station}

    def _upcoming(self) -> list[api.Departure]:
        return [d for d in self.coordinator.data or [] if d.real > dt_util.now()]

    @property
    def native_value(self) -> datetime | None:
        return next((d.real for d in self._upcoming() if not d.cancelled), None)

    @property
    def extra_state_attributes(self) -> dict[str, Any]:
        up = self._upcoming()
        first = next((d for d in up if not d.cancelled), None)
        return {
            "line": first.line if first else None, "to": first.to if first else None,
            "platform": first.platform if first else None, "delay": first.delay if first else None,
            "departures": [api.plain(d) for d in up[:8]],
        }


class ShiftOn(HzEntity[Source[list[api.Shift]]], SensorEntity):
    _unrecorded_attributes = frozenset({"upcoming"})

    def __init__(self, source: Source, name: str, key: str, days: int) -> None:
        super().__init__(source, "shifts", name, key)
        self._days = days

    def _shift(self) -> api.Shift | None:
        day = dt_util.now().date() + timedelta(days=self._days)
        return next((s for s in self.coordinator.data or [] if s.date == day), None)

    @property
    def native_value(self) -> str | None:
        s = self._shift()
        return s.name if s else None

    @property
    def extra_state_attributes(self) -> dict[str, Any]:
        s = self._shift()
        out: dict[str, Any] = {k: v for k, v in api.plain(s).items() if k != "name"} if s else {}
        if self._days == 0:
            today = dt_util.now().date()
            out["upcoming"] = [api.plain(x) for x in self.coordinator.data or [] if x.date >= today][:14]
        return out


class _Hockey(HzEntity[HockeySource], SensorEntity):
    def __init__(self, source: HockeySource, key: str) -> None:
        super().__init__(source, "hockey", "Hockey", key)


class HockeyStatus(_Hockey):
    _attr_device_class = SensorDeviceClass.ENUM
    _attr_options = ["none", "scheduled", "live", "intermission", "finished"]
    _unrecorded_attributes = frozenset({"game", "games", "standings", "form"})

    def __init__(self, source: HockeySource) -> None:
        super().__init__(source, "game_status")

    @property
    def native_value(self) -> str | None:
        return self.coordinator.data.status if self.coordinator.data else None

    @property
    def extra_state_attributes(self) -> dict[str, Any]:
        d = self.coordinator.data
        return {"team": d.team, "game": d.game, "games": d.games[:6], "standings": d.standings, "form": d.form} if d else {}


class HockeyScore(_Hockey):
    def __init__(self, source: HockeySource) -> None:
        super().__init__(source, "score")

    @property
    def native_value(self) -> str | None:
        return self.coordinator.data.score if self.coordinator.data else None

    @property
    def extra_state_attributes(self) -> dict[str, Any]:
        g = (self.coordinator.data.game if self.coordinator.data else None) or {}
        return {
            "home": (g.get("home") or {}).get("name"), "away": (g.get("away") or {}).get("name"),
            "period": g.get("period"), "last_event": g.get("lastEvent"),
        }


class HockeyNext(_Hockey):
    _attr_device_class = SensorDeviceClass.TIMESTAMP

    def __init__(self, source: HockeySource) -> None:
        super().__init__(source, "next_game")

    @property
    def native_value(self) -> datetime | None:
        return self.coordinator.data.next_start if self.coordinator.data else None


class HockeyNumber(_Hockey):
    _attr_state_class = SensorStateClass.MEASUREMENT

    @property
    def native_value(self) -> int | None:
        return getattr(self.coordinator.data, self._attr_translation_key) if self.coordinator.data else None
