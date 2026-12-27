"""Setup in the user interface: the open sources, the shift plan and hockey; later each of them on its own."""

from __future__ import annotations

from typing import Any

import voluptuous as vol

from homeassistant.config_entries import SOURCE_RECONFIGURE, ConfigFlow, ConfigFlowResult
from homeassistant.helpers.aiohttp_client import async_create_clientsession
from homeassistant.helpers.selector import (
    BooleanSelector, SelectOptionDict, SelectSelector, SelectSelectorConfig, SelectSelectorMode,
    TextSelector, TextSelectorConfig, TextSelectorType,
)

from . import api
from .const import (
    CANTONS, CONF_CANTONS, CONF_HOCKEY_DEVICE, CONF_HOCKEY_TEAM, CONF_HOCKEY_URL, CONF_PASSES, CONF_PLZ,
    CONF_SHIFT_LINK, CONF_SHIFT_NAME, CONF_STATIONS, CONF_WASTE_AREA, DOMAIN,
)

SECRET = TextSelector(TextSelectorConfig(type=TextSelectorType.PASSWORD))
TEXT = TextSelector()


class HauszentraleFlow(ConfigFlow, domain=DOMAIN):
    VERSION = 1

    def __init__(self) -> None:
        self._data: dict[str, Any] = {}
        self._areas: dict[str, str] | None = None

    async def async_step_user(self, user_input: dict[str, Any] | None = None) -> ConfigFlowResult:
        errors: dict[str, str] = {}
        session = async_create_clientsession(self.hass)
        if self._areas is None:
            try:
                self._areas = await api.waste_areas(session)
            except (api.ApiError, KeyError, TypeError):
                self._areas = {}
        if user_input is not None:
            plz = user_input.get(CONF_PLZ, "").strip()
            stations = [s.strip() for s in user_input.get(CONF_STATIONS, []) if s.strip()]
            if plz and not (len(plz) == 4 and plz.isdigit()):
                errors[CONF_PLZ] = "invalid_plz"
            for st in stations:
                try:
                    if not await api.board(session, st):
                        errors[CONF_STATIONS] = "unknown_station"
                except api.ApiError:
                    pass  # the timetable being down is no reason to refuse the name
            if not errors:
                self._data |= {
                    CONF_WASTE_AREA: user_input.get(CONF_WASTE_AREA), CONF_PLZ: plz or None, CONF_CANTONS: user_input.get(CONF_CANTONS, []),
                    CONF_PASSES: user_input.get(CONF_PASSES, False), CONF_STATIONS: list(dict.fromkeys(stations)),
                }
                return await self._done("shift")
        d = self._data or {
            CONF_WASTE_AREA: "295" if "295" in self._areas else None, CONF_PLZ: "6460", CONF_CANTONS: ["UR"], CONF_PASSES: True,
            CONF_STATIONS: ["Altdorf UR", "Altdorf UR, hl. Kreuz/Spital"],  # as in the app
        }
        areas = dict(self._areas)
        if (cur := d.get(CONF_WASTE_AREA)) and cur not in areas:
            areas[cur] = cur  # the calendar is down: keep what was chosen
        schema = vol.Schema({
            vol.Optional(CONF_WASTE_AREA): SelectSelector(SelectSelectorConfig(
                options=[SelectOptionDict(value=k, label=v) for k, v in areas.items()], mode=SelectSelectorMode.DROPDOWN)),
            vol.Optional(CONF_PLZ): TEXT,
            vol.Optional(CONF_CANTONS): SelectSelector(SelectSelectorConfig(options=CANTONS, multiple=True, mode=SelectSelectorMode.DROPDOWN)),
            vol.Optional(CONF_PASSES, default=False): BooleanSelector(),
            vol.Optional(CONF_STATIONS): TextSelector(TextSelectorConfig(multiple=True)),
        })
        filled = user_input if user_input is not None else {k: v for k, v in d.items() if v is not None}
        return self.async_show_form(step_id="user", data_schema=self.add_suggested_values_to_schema(schema, filled), errors=errors)

    async def _done(self, following: str) -> ConfigFlowResult:
        """Reconfiguring saves after the one step that was chosen; the first setup goes on."""
        if self.source == SOURCE_RECONFIGURE:
            return self.async_update_reload_and_abort(self._get_reconfigure_entry(), data=self._data)
        if following == "end":
            return self.async_create_entry(title="Hauszentrale", data=self._data)
        return await getattr(self, f"async_step_{following}")()

    async def async_step_shift(self, user_input: dict[str, Any] | None = None) -> ConfigFlowResult:
        errors: dict[str, str] = {}
        d = self._data
        if user_input is not None:
            new: dict[str, Any] = {CONF_SHIFT_NAME: user_input.get(CONF_SHIFT_NAME, "").strip()}
            if user_input.get("remove_shift"):
                new[CONF_SHIFT_LINK] = None
            elif text := user_input.get(CONF_SHIFT_LINK, "").strip():
                if link := api.shift_link(text):
                    try:
                        await api.shifts(async_create_clientsession(self.hass), link)
                        new[CONF_SHIFT_LINK] = link
                    except api.AuthError:
                        errors[CONF_SHIFT_LINK] = "invalid_link"
                    except api.ApiError:
                        errors[CONF_SHIFT_LINK] = "cannot_connect"
                else:
                    errors[CONF_SHIFT_LINK] = "invalid_link"
            if not errors:
                self._data |= new
                return await self._done("hockey")
        fields: dict[Any, Any] = {vol.Optional(CONF_SHIFT_LINK): SECRET, vol.Optional(CONF_SHIFT_NAME): TEXT}
        if d.get(CONF_SHIFT_LINK):
            fields[vol.Optional("remove_shift", default=False)] = BooleanSelector()
        filled = user_input if user_input is not None else {CONF_SHIFT_NAME: d.get(CONF_SHIFT_NAME) or ""}
        filled = {k: v for k, v in filled.items() if k != CONF_SHIFT_LINK}  # secrets are never shown again
        return self.async_show_form(step_id="shift", data_schema=self.add_suggested_values_to_schema(vol.Schema(fields), filled), errors=errors)

    async def async_step_hockey(self, user_input: dict[str, Any] | None = None) -> ConfigFlowResult:
        errors: dict[str, str] = {}
        d = self._data
        if user_input is not None:
            session = async_create_clientsession(self.hass)
            base = user_input.get(CONF_HOCKEY_URL, "").strip().rstrip("/")
            team = user_input.get(CONF_HOCKEY_TEAM, "").strip()
            new: dict[str, Any] = {CONF_HOCKEY_URL: base, CONF_HOCKEY_TEAM: team}
            name, pin = user_input.get("hockey_name", "").strip(), user_input.get("hockey_pin", "").strip()
            if user_input.get("remove_hockey"):
                new[CONF_HOCKEY_DEVICE] = None
            elif name or pin:
                if not base.startswith("https://"):
                    errors[CONF_HOCKEY_URL] = "https_only"
                elif not (name and pin and team):
                    errors["base"] = "hockey_incomplete"
                else:  # each login adds a device on the server, so only when the rest is fine
                    try:
                        device = await api.hockey_login(session, base, name, pin)
                        await api.hockey(session, base, team, device)
                        new[CONF_HOCKEY_DEVICE] = device
                    except api.AuthError:
                        errors["hockey_pin"] = "invalid_auth"
                    except api.ApiError:
                        errors[CONF_HOCKEY_URL] = "cannot_connect"
            elif d.get(CONF_HOCKEY_DEVICE) and base != d.get(CONF_HOCKEY_URL):
                errors[CONF_HOCKEY_URL] = "login_again"  # the login must not go to another server
            if not errors:
                self._data |= new
                return await self._done("end")
        fields: dict[Any, Any] = {
            vol.Optional("hockey_name"): TextSelector(TextSelectorConfig(autocomplete="off")), vol.Optional("hockey_pin"): SECRET,
            vol.Optional(CONF_HOCKEY_URL): TEXT, vol.Optional(CONF_HOCKEY_TEAM): TEXT,
        }
        if d.get(CONF_HOCKEY_DEVICE):
            fields[vol.Optional("remove_hockey", default=False)] = BooleanSelector()
        filled = user_input if user_input is not None else {
            CONF_HOCKEY_URL: d.get(CONF_HOCKEY_URL) or "https://hockeyapp.rolfwalker.ch", CONF_HOCKEY_TEAM: d.get(CONF_HOCKEY_TEAM) or "101152",
        }
        filled = {k: v for k, v in filled.items() if k != "hockey_pin"}
        return self.async_show_form(step_id="hockey", data_schema=self.add_suggested_values_to_schema(vol.Schema(fields), filled), errors=errors)

    async def async_step_reconfigure(self, user_input: dict[str, Any] | None = None) -> ConfigFlowResult:
        self._data = dict(self._get_reconfigure_entry().data)
        return self.async_show_menu(step_id="reconfigure", menu_options=["shift", "hockey", "user"])
