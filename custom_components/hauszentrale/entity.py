"""Shared base of all entities."""

from __future__ import annotations

from homeassistant.helpers.device_registry import DeviceEntryType, DeviceInfo
from homeassistant.helpers.update_coordinator import CoordinatorEntity

from .const import DOMAIN
from .coordinator import Source


class HzEntity[S: Source](CoordinatorEntity[S]):
    """An entity of one module; every module is a device of its own."""

    _attr_has_entity_name = True

    def __init__(self, source: S, module: str, title: str, key: str) -> None:
        super().__init__(source)
        # stable ids: the Hauszentrale app is to read these entities later
        self._attr_unique_id = f"{DOMAIN}_{module}_{key}"
        # the same entity ids in every language, so dashboards and the app can rely on them
        platform = type(self).__module__.rsplit(".", 1)[-1]
        short = key if module in ("waste", "warnings", "civil", "shifts") else f"{module}_{key}"
        self.entity_id = f"{platform}.{DOMAIN}_{short}"
        source.config_entry.runtime_data.ids.add(self._attr_unique_id)
        self._attr_translation_key = key
        self._attr_device_info = DeviceInfo(
            identifiers={(DOMAIN, module)}, name=title, manufacturer="Hauszentrale", entry_type=DeviceEntryType.SERVICE,
        )
