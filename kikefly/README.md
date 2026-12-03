# KikeFly 2 – flight computer for paramotor and paraglider

Native Android app (Java, no Google services needed), Croatian UI.

## Flight page (LET)
Ground speed · altitude (barometric when the phone has a pressure sensor, otherwise GPS) with QNH ·
vario with climb/sink bar · height above take-off · track and compass direction · wind direction and speed
(estimated from GPS while turning) with airspeed · glide ratio (L/D) · distance, bearing, arrow and ETA to
take-off · go-to waypoint · flight time · distance flown · fuel time to reserve · sunset time and countdown ·
GPS accuracy, satellites, battery, clock · red alarm banner.

## Map (KARTA)
OpenStreetMap, track-up rotation or north-up, follow mode, flight track, take-off point, waypoints
(long-press the map, or +WP at your position), "fly to" line, scale bar, replay of saved flights.
Viewed map areas stay cached and work offline.

## In the air
- Audio vario (works with the screen off): beeps rise in pitch and speed with lift, low tone for strong sink.
- Automatic start when ground speed passes a set value, automatic save after a minute on the ground.
- Alarms (vibration + notification): altitude ceiling, fuel reserve, sunset, GPS lost.
- Recording survives screen off and app switching (foreground service, wake lock); the track is written every second.

## Flight log (DNEVNIK)
All flights with statistics (duration, distance, max altitude/height above take-off, max speed, climb, sink),
totals, replay on the map, share as **IGC** (XContest, Leonardo), **GPX** or **KML** (Google Earth).

## Settings (POSTAVKE)
Pilot, wing/motor, flight type (foot launch, trike, free flight), QNH and auto-QNH, audio vario volume and
thresholds, auto start/stop, tank and consumption, alarms, keep screen on, map rotation, big numbers,
feet / mph. **DEMO LET** runs a 6-minute simulated flight to try every screen on the ground.

## Limits
Not a certified instrument. GPS/baro altitude, vario, wind and fuel are estimates. No airspace database,
weather or live tracking yet. Do not use as the only source for navigation, airspace or safety decisions.

## Build
Push to GitHub: `.github/workflows/kikefly.yml` builds a signed APK and publishes a `kikefly-v…` release.
