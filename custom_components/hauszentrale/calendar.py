"""Calendars: collections and the shift plan."""

from __future__ import annotations

from datetime import datetime, timedelta

from homeassistant.components.calendar import CalendarEntity, CalendarEvent
from homeassistant.core import HomeAssistant
from homeassistant.helpers.entity_platform import AddConfigEntryEntitiesCallback
from homeassistant.util import dt as dt_util

from . import api
from .const import CONF_SHIFT_NAME
from .coordinator import HauszentraleEntry, Source
from .entity import HzEntity


async def async_setup_entry(hass: HomeAssistant, entry: HauszentraleEntry, add: AddConfigEntryEntitiesCallback) -> None:
    s = entry.runtime_data
    out: list[CalendarEntity] = []
    if s.waste:
        out.append(WasteCalendar(s.waste, "waste", "Abfuhr", "pickups"))
    if s.shifts:
        out.append(ShiftCalendar(s.shifts, "shifts", entry.data.get(CONF_SHIFT_NAME) or "Schichtplan", "shifts"))
    add(out)


class _Calendar[S: Source](HzEntity[S], CalendarEntity):
    def _events(self) -> list[CalendarEvent]:
        raise NotImplementedError

    @property
    def event(self) -> CalendarEvent | None:
        now = dt_util.now()
        return min((e for e in self._events() if e.end_datetime_local > now), key=lambda e: e.start_datetime_local, default=None)

    async def async_get_events(self, hass: HomeAssistant, start_date: datetime, end_date: datetime) -> list[CalendarEvent]:
        return [e for e in self._events() if e.end_datetime_local > start_date and e.start_datetime_local < end_date]


class WasteCalendar(_Calendar[Source[list[api.Pickup]]]):
    def _events(self) -> list[CalendarEvent]:
        return [CalendarEvent(p.date, p.date + timedelta(days=1), ", ".join(p.kinds)) for p in self.coordinator.data or []]


class ShiftCalendar(_Calendar[Source[list[api.Shift]]]):
    def _events(self) -> list[CalendarEvent]:
        return [CalendarEvent(s.start or s.date, s.end or s.date + timedelta(days=1), s.name, description=s.code) for s in self.coordinator.data or []]
