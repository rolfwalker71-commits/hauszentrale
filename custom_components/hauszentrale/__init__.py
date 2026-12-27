"""Hauszentrale: collections, warnings, passes, departures, shift plan and hockey as Home Assistant entities."""

from __future__ import annotations

import asyncio
from datetime import datetime
from pathlib import Path

from homeassistant.components.frontend import add_extra_js_url
from homeassistant.components.http import StaticPathConfig
from homeassistant.const import Platform
from homeassistant.core import HomeAssistant, callback
from homeassistant.helpers import config_validation as cv, device_registry as dr, entity_registry as er
from homeassistant.helpers.event import async_track_time_change
from homeassistant.helpers.typing import ConfigType
from homeassistant.loader import async_get_integration

from .const import DOMAIN
from .coordinator import HauszentraleEntry, build

PLATFORMS = [Platform.BINARY_SENSOR, Platform.CALENDAR, Platform.SENSOR]
CONFIG_SCHEMA = cv.config_entry_only_config_schema(DOMAIN)


async def async_setup(hass: HomeAssistant, config: ConfigType) -> bool:
    """Serves the dashboard cards; the version in the address gets browsers to load a new one after an update."""
    url = f"/{DOMAIN}_frontend"
    await hass.http.async_register_static_paths([StaticPathConfig(url, str(Path(__file__).parent / "frontend"), True)])
    add_extra_js_url(hass, f"{url}/hauszentrale.js?v={(await async_get_integration(hass, DOMAIN)).version}")
    return True


async def async_setup_entry(hass: HomeAssistant, entry: HauszentraleEntry) -> bool:
    entry.runtime_data = build(hass, entry)
    # a source that is down must not block the rest: its entities stay unavailable until it answers
    await asyncio.gather(*(s.async_refresh() for s in entry.runtime_data.all))
    await hass.config_entries.async_forward_entry_setups(entry, PLATFORMS)
    _remove_leftovers(hass, entry)

    @callback
    def minute(now: datetime) -> None:
        """«Today», «tomorrow» and the next departure move on without new data."""
        for s in entry.runtime_data.all:
            s.async_update_listeners()

    entry.async_on_unload(async_track_time_change(hass, minute, second=1))
    return True


def _remove_leftovers(hass: HomeAssistant, entry: HauszentraleEntry) -> None:
    """Entities and devices of modules that were switched off."""
    entities, devices = er.async_get(hass), dr.async_get(hass)
    for e in er.async_entries_for_config_entry(entities, entry.entry_id):
        if e.unique_id not in entry.runtime_data.ids:
            entities.async_remove(e.entity_id)
    for d in dr.async_entries_for_config_entry(devices, entry.entry_id):
        if not er.async_entries_for_device(entities, d.id, include_disabled_entities=True):
            devices.async_remove_device(d.id)


async def async_unload_entry(hass: HomeAssistant, entry: HauszentraleEntry) -> bool:
    return await hass.config_entries.async_unload_platforms(entry, PLATFORMS)
