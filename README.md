# Bonga VPN

Bonga VPN is an Android companion app for free, serverless international traffic routing through the Tor network.

## Important architecture note

This first release is a lightweight Android client that helps users install and open **Orbot** (the Tor Project's Android app). Orbot provides the actual Android VPN tunnel and Tor exit routing. Bonga VPN does **not** operate VPN servers, does not create WireGuard endpoints, and cannot guarantee a requested exit country. Tor exit availability is best-effort and performance may be slower than a conventional VPN.

Orbot must be installed separately. Bonga VPN does not silently control Orbot or bypass Android's VPN consent screen. Users select the exit location and start VPN mode inside Orbot.

## Build

Open this repository in AndroidIDE, or build with Gradle 8.9 and JDK 17:

```bash
gradle assembleDebug
```

APK output:

```
app/build/outputs/apk/debug/app-debug.apk
```

A GitHub Actions workflow builds the debug APK on pushes and pull requests to `main`.

## Install and use

1. Install Bonga VPN.
2. Install Orbot from the official Tor Project website: https://orbot.app/
3. Open Bonga VPN and tap **Open Orbot**.
4. In Orbot, choose an available exit location and enable VPN mode.
5. Start Orbot and approve Android's VPN permission prompt.
6. Verify the exit IP using a reputable IP-checking website.

## Privacy

Bonga VPN does not collect accounts, browsing history, or traffic contents. The app only opens the Orbot app or its official website. Orbot and the Tor network have their own privacy properties and limitations. Do not treat Tor as a guarantee of anonymity.

## Roadmap

- [x] Android starter application
- [x] Orbot companion launch flow
- [x] Country-selection guidance
- [x] Automated debug APK build
- [ ] Device testing on multiple Android versions
- [ ] Evaluate a supported, documented integration for in-app Tor controls
- [ ] Release signing and reproducible release builds

## License

The Bonga VPN starter application is provided under the MIT License. Orbot and Tor are separate projects with their own licenses.
