"""Constants of the Hauszentrale integration."""

DOMAIN = "hauszentrale"

CONF_WASTE_AREA = "waste_area"
CONF_PLZ = "plz"
CONF_CANTONS = "cantons"
CONF_PASSES = "passes"
CONF_STATIONS = "stations"
CONF_SHIFT_LINK = "shift_link"
CONF_SHIFT_NAME = "shift_name"
CONF_HOCKEY_URL = "hockey_url"
CONF_HOCKEY_TEAM = "hockey_team"
CONF_HOCKEY_DEVICE = "hockey_device"

CANTONS = [
    "AG", "AI", "AR", "BE", "BL", "BS", "FR", "GE", "GL", "GR", "JU", "LU", "NE",
    "NW", "OW", "SG", "SH", "SO", "SZ", "TG", "TI", "UR", "VD", "VS", "ZG", "ZH",
]

# keys as on the TCS page
PASSES = {
    "gotthardpass": "Gotthardpass",
    "furkapass": "Furkapass",
    "sustenpass": "Sustenpass",
    "klausenpass": "Klausenpass",
    "oberalppass": "Oberalppass",
}
