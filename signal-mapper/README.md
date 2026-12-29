# Signal Mapper

An Android app (12 or newer) that draws your floor plan as you walk around and records WiFi and mobile signal on top of it as heat maps.

- **WiFi strength** and **WiFi band** (2.4 / 5 / 6 GHz)
- **Mobile strength** and **mobile type** (5G / 4G / 3G / 2G), for the SIM used for data

Maps stay on the phone unless you share a picture.

## Tracking

| Mode | Used when | How rooms are marked |
|---|---|---|
| Camera (ARCore) | The phone supports it | Aim the + at each floor corner and tap **Mark corner**. Walls are also picked up automatically. |
| Steps + gyroscope | It doesn't, or you choose it | Stand in each corner and tap **I'm in a corner**. Hold your spot on the map to correct drift. |

## Tips

- Walk slowly: phones only refresh signal readings every 2 to 3 seconds.
- For the truest mobile map, do a second walk with WiFi off. Phones often drop to 4G while they're on WiFi.
- Make one map per floor.

## Build

Needs JDK 17+, Gradle 8.13+ and the Android SDK (platform 35). Or open this folder in Android Studio.

    gradle assembleDebug        # app/build/outputs/apk/debug/app-debug.apk
    gradle testDebugUnitTest    # also draws sample pictures in app/build/pictures
