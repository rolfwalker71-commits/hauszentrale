"""On/off facts for automations."""

from __future__ import annotations

from datetime import timedelta
from typing import Any

from homeassistant.components.binary_sensor import BinarySensorDeviceClass, BinarySensorEntity
from homeassistant.core import HomeAssistant
from homeassistant.helpers.entity_platform import AddConfigEntryEntitiesCallback
from homeassistant.util import dt as dt_util

from . import api
from .coordinator import HauszentraleEntry, HockeySource, Source
from .entity import HzEntity


async def async_setup_entry(hass: HomeAssistant, entry: HauszentraleEntry, add: AddConfigEntryEntitiesCallback) -> None:
    s = entry.runtime_data
    out: list[BinarySensorEntity] = []
    if s.waste:
        out.append(WasteTomorrow(s.waste))
    if s.warnings:
        out.append(SevereWeather(s.warnings))
    if s.civil:
        out.append(Civil(s.civil))
    if s.hockey:
        out.append(HockeyLive(s.hockey))
    add(out)


class WasteTomorrow(HzEntity[Source[list[api.Pickup]]], BinarySensorEntity):
    def __init__(self, source: Source) -> None:
        super().__init__(source, "waste", "Abfuhr", "pickup_tomorrow")

    def _pickup(self) -> api.Pickup | None:
        day = dt_util.now().date() + timedelta(days=1)
        return next((p for p in self.coordinator.data or [] if p.date == day), None)

    @property
    def is_on(self) -> bool:
        return self._pickup() is not None

    @property
    def extra_state_attributes(self) -> dict[str, Any]:
        p = self._pickup()
        return {"kinds": p.kinds if p else []}


class SevereWeather(HzEntity[Source[list[api.Warning]]], BinarySensorEntity):
    """Level 3 or higher, in force now or within 12 hours."""

    _attr_device_class = BinarySensorDeviceClass.SAFETY

    def __init__(self, source: Source) -> None:
        super().__init__(source, "warnings", "Unwetter", "severe_weather")

    @property
    def is_on(self) -> bool:
        return any(w.relevant(dt_util.now()) for w in self.coordinator.data or [])


class Civil(HzEntity[Source[list[api.CivilAlert]]], BinarySensorEntity):
    _attr_device_class = BinarySensorDeviceClass.SAFETY
    _unrecorded_attributes = frozenset({"alerts"})

    def __init__(self, source: Source) -> None:
        super().__init__(source, "civil", "Alertswiss", "civil_alert")

    @property
    def is_on(self) -> bool:
        return any(not a.all_clear for a in self.coordinator.data or [])

    @property
    def extra_state_attributes(self) -> dict[str, Any]:
        d = self.coordinator.data or []
        return {"title": next((a.title for a in d if not a.all_clear), None), "alerts": [api.plain(a) for a in d]}


class HockeyLive(HzEntity[HockeySource], BinarySensorEntity):
    _attr_device_class = BinarySensorDeviceClass.RUNNING

    def __init__(self, source: HockeySource) -> None:
        super().__init__(source, "hockey", "Hockey", "live")

    @property
    def is_on(self) -> bool | None:
        return self.coordinator.data.live if self.coordinator.data else None
