# KIKE FLY – Android project

Android application starter for powered paragliding (paramotor), supporting foot-launch and trike.

## Implemented
- Native Android UI in Croatian.
- GPS flight recording in a location foreground service (continues while the app is backgrounded, subject to Android permissions and device settings).
- Live GPS speed, GPS altitude, estimated vertical speed, elapsed time and accumulated distance.
- Flight type selection: foot-launch / trike.
- Local flight log stored on the device.
- Metric units.
- Live OpenStreetMap map with current GPS marker and recorded flight track (internet required for map tiles).
- Flight track points are stored locally on the device while recording.

## Build
1. Install Android Studio (current stable) and Android SDK Platform 35.
2. Open this folder (`kike_fly`) in Android Studio.
3. Allow Gradle to sync and install the required Android Gradle Plugin.
4. Connect an Android phone with GPS and USB debugging enabled, or use an emulator with location simulation.
5. Press Run.

The project uses Android Gradle Plugin 8.7.3 and Java 17+ (Java 21 is also fine).

## First launch
- Grant **precise location** permission.
- Enable device Location/GPS.
- Choose foot-launch or trike and tap **ZAPOČNI LET**.
- Tap **ZAVRŠI LET I SPREMI** to save the session to the local flight log.

## Important limitations
- This is a first functional GPS logger build, not a certified flight instrument.
- Altitude is the phone's GPS altitude and can be inaccurate; vertical speed is calculated from changes in GPS altitude and may be noisy.
- Speed uses GPS speed when supplied by the device; otherwise it is estimated from successive positions.
- Distance is accumulated from GPS position fixes and can drift.
- The log is local to the phone; reinstalling/clearing app data can erase it.
- Offline maps, weather, airspace database, terrain clearance, collision avoidance, live tracking, and IGC/GPX export are not included yet.
- Do not use this app as the sole source for navigation, airspace awareness, weather decisions, engine/flight monitoring, or emergency response. Keep using suitable dedicated aviation instruments and follow local rules.
