# NAS Anywhere

Android app (10+) to browse a home NAS over SMB 2/3: open files, save them to the phone,
upload and create folders. Written for a first-generation WD My Cloud, whose cloud access
WD ended in April 2022.

## Access away from home

The app connects directly to the NAS address, so the phone needs a VPN into the home network.
With Tailscale, run a subnet router on an always-on device at home that advertises the home
network (for example `192.168.0.0/24`). Don't forward NAS ports on the router.

## Build

Needs the Android SDK and a JDK (Android Studio's bundled one works; set `JAVA_HOME` to it).

    ./gradlew assembleRelease

The APK is written to `app/build/outputs/apk/release/`. It is signed with the building PC's
debug key, so a phone only accepts updates built on the same PC.

## Status

- Tested on Android 11: connect as guest, browse, create a folder, save a file to the phone.
- Not yet confirmed: uploading, signing in with a password, access through a VPN.
- Keep the app open during transfers.
