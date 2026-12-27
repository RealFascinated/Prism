# Map attribution

The country map in the Minecraft Players page draws its outlines from a boundary file bundled with the frontend: `frontend/src/lib/games/countries.geo.json`. The page makes no requests to a map service.

## Source

- Dataset: Natural Earth, Admin 0 – Countries, 1:110m scale (`ne_110m_admin_0_countries`).
- Obtained from: https://github.com/nvkelso/natural-earth-vector (`geojson/ne_110m_admin_0_countries.geojson`), downloaded 2026-12-17.
- Licence: public domain. Natural Earth states that its data needs no permission to use; credit is appreciated but not required.
- Project: https://www.naturalearthdata.com

## Processing

The bundled file is derived from the source by a one-off script that:

1. Keeps each country with a two-letter ISO 3166 alpha-2 code: `ISO_A2`, or `ISO_A2_EH` where `ISO_A2` is `-99` (France, Norway, Kosovo). Countries without a code (such as Somaliland and Northern Cyprus) are dropped, because the map joins on codes.
2. Drops Antarctica (`AQ`), which no visitor country maps to and which would stretch the map.
3. Keeps only two properties per country: `iso2` (the code) and `name` (the source's `NAME`).
4. Rounds coordinates to two decimal places (about 1 km), sorts countries by code and writes compact JSON.

No geometry is simplified beyond the source's own 1:110m generalisation, and no other changes are made.
