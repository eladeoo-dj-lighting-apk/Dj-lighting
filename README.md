# DJ Lighting

DJ Lighting turns an Android phone into a simple party-light display. Choose
colored dance-floor spots, sweeping beams, or a strobe; music sync uses the
microphone to react to nearby music. Fullscreen beams include eight colors,
per-beam random colors, a continuously cycling rainbow, and a manual
single-flash control. With music sync on, six beams randomly switch on each
detected beat, beam movement follows the estimated BPM, and colored shapes
light up across the floor. The optional phone-flash strobe follows detected
beats while music sync is on.

The app visualizes the effects on the phone screen; it does not control
external DMX, Bluetooth, or Wi-Fi lighting equipment. Music sync listens to
sound through the microphone rather than reading audio from other apps.

## Safety

The camera-flash and on-screen strobe are capped at two flashes per second,
including music-synced and manual flashes. Flashing lights can trigger seizures
or discomfort, including for people who have not previously experienced them.
Use the flash only with care and stop it if anyone feels unwell.

## Build

Build a debug APK with Android SDK Platform 35, JDK 17, and Gradle 8.9:

```sh
gradle :app:assembleDebug
```

The APK is written to `app/build/outputs/apk/debug/app-debug.apk`. The
`Build Android APK` GitHub Actions workflow builds the same APK on pushes to
`main` and uploads it as the `dj-lighting-debug-apk` workflow artifact.
