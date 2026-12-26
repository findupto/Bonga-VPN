# Bonga VPN

Bonga is being converted into a standalone Android VPN. It embeds the Tor client and a native TUN-to-SOCKS5 bridge inside the Bonga APK; **Orbot is not required**.

## Current implementation

- Android `VpnService` full-device tunnel with IPv4 and IPv6 default routes.
- Embedded Tor client from Guardian Project's `tor-android` artifact.
- Embedded `hev-socks5-tunnel` native bridge, built from its MIT-licensed source.
- Tunnel is established before Tor starts. Until Tor is ready, traffic is blocked inside the tunnel (fail-closed).
- A watchdog checks the Tor process, SOCKS5 health and TUN bridge, then restarts failed components without dropping the VPN interface.
- TCP is routed through Tor. UDP is intentionally dropped; UDP-dependent apps may not work.

## Automatic recovery, countries and alternatives

The app displays Tor bootstrap progress, uses bounded startup attempts and stops with an explicit failure status when all available routes fail, and keeps the tunnel fail-closed during recovery. The country selector includes Auto plus selected exit countries (US, UK, Germany, Netherlands, France, Switzerland, Sweden, Canada, Singapore, Japan and Australia). A selected country is requested through Tor's ExitNodes rule; it is not guaranteed to have a working relay. Auto lets Tor select its own route. The app does not benchmark every country's live exit speed. AUTO delegates exit selection to Tor. If a requested country fails, Bonga now retries with Tor's automatic exit selection.

The connection engine now tries a normal Tor route first and automatically falls back to the embedded Snowflake pluggable transport if direct Tor bootstrap fails. Snowflake is supplied by IPtProxy and runs inside the Bonga app; no second app is required. The fallback keeps the VPN interface active and fail-closed while the alternate route bootstraps. Startup progress is published to the app and notification, and initial failure stops the service rather than looping forever.

Obfs4 and WebTunnel are not yet enabled because they require valid bridge lines obtained from the Tor Project; Bonga does not hard-code stale/private bridge credentials. Bonga accepts up to six manually supplied obfs4 and WebTunnel bridge lines, starts the corresponding embedded IPtProxy transport, and tests them in order, rotating to the next saved line when bootstrap fails. The app links to the Tor Project bridge distribution page; obtaining bridges may require the Tor Project verification/CAPTCHA flow and is intentionally completed there rather than bypassing it. Bonga does not fabricate bridge credentials or automatically fetch Rdsys bridges. Country selection remains best-effort; automatic live fastest-country benchmarking is not implemented. Tor chooses circuits dynamically, and a selected exit country remains best-effort. Snowflake and the direct route still need testing on real Android networks, including networks that block Tor.


## Public server directory (0.8.0) and protocol expansion (0.9.0)

Bonga can retrieve the live VPN Gate public relay directory over HTTPS, search by country/IP, sort the cached list by directory-reported ping or throughput, and save a selected relay's published OpenVPN profile locally. The parser skips profiles that request interactive credentials or verification challenges (including `auth-user-pass`, `askpass`, `static-challenge` and `auth-retry interact`). An in-app **Auto Select Best No-Login Server** action selects the lowest directory-reported ping relay (speed breaks ties); users can still select any eligible relay manually from the list. This is directory-based ranking, not a live phone latency test, and selection does not connect because Bonga's native OpenVPN engine is not integrated. The app loads up to 5,000 validated VPN Gate relays from the live feed (subject to current directory availability), with 50 results shown per page and country/IP search across the loaded set. The app also links to the official VPN Gate directory and the ip8 live/validated VPN Gate directory as alternative discovery interfaces; ip8 requires sign-in to pull some profiles. These are external directories, not additional in-app feeds. Selected VPN Gate profiles can be exported as `.ovpn` files for import into a separate compatible OpenVPN client. These are volunteer-operated servers; reported speed and ping are not measurements from the phone and do not guarantee availability, privacy, or performance. Do not use untrusted public relays for sensitive activity.

**Important:** this release adds server discovery and profile selection only. The selected VPN Gate OpenVPN profile is not yet connected by Bonga. The current built-in connection engine remains Tor. A real OpenVPN client engine and an authenticated WireGuard server source are separate integration tasks; a public IP list alone cannot provide working WireGuard peers or cryptographic keys. No fake endpoints are shown as connectable.

## Additional protocol support (0.9.0 development)

- **WireGuard:** Bonga embeds the official WireGuard Android userspace tunnel library. Import a provider-issued `.conf` file in the app; the profile is read with a strict 64 KB streaming limit, checked for valid UTF-8, parsed before use, and decrypted profile bytes are cleared after parsing; saved credentials are encrypted at rest with an Android Keystore AES-GCM key. A real server endpoint, peer public key, and private key are required. No public WireGuard IP-only list is fabricated.
- **Free WireGuard source:** Proton VPN documents downloadable WireGuard profiles for third-party clients; free-plan configuration choices/features are restricted by Proton. See https://protonvpn.com/support/wireguard-configurations and https://protonvpn.com/free-vpn/download.
- **Other free protocol provider:** Windscribe's free tier includes WireGuard, OpenVPN, IKEv2, Stealth and WStunnel, with monthly data/location limits; provider-issued credentials and service app are required for its managed connections. See https://windscribe.com/features/windows.
- **OpenVPN:** VPN Gate relay discovery and profile selection remain available, but Bonga's OpenVPN engine is not integrated yet. Selecting OpenVPN therefore reports that it is not connectable rather than pretending to establish a tunnel.
- **Tor transports:** the existing embedded Tor path includes Snowflake plus custom obfs4 and WebTunnel bridge support. Bridge lines are credentials, not general-purpose VPN server IPs. Use the official Tor bridge distribution page to obtain current lines.

## Public relay discovery improvements (0.9.2)\n\n- Search cached public relays by country, country code or IP address.\n- Sort by lowest directory-reported ping or highest directory-reported throughput. These figures are supplied by the directory and are not live measurements from the phone.\n- Open the official VPN Gate directory or the ip8 live validated VPN Gate browser for another way to discover and inspect volunteer relays. The ip8 directory is an independent viewer of VPN Gate relays, not a separate operator network; pulling profiles may require an account.\n- Validate IPv4 octets and reject oversized or whitespace-containing Base64 profile fields before saving.\n- Export a selected `.ovpn` profile through Android's document picker so it can be imported into a compatible external OpenVPN client. This does not connect the profile inside Bonga; the external client owns the VPN session.\n- Bonga still does not have an embedded OpenVPN engine.\n\n## Feature status and known limitations

| Feature | Status |
|---|---|
| Tor full-device tunnel (IPv4/IPv6) | Implemented; requires real-device/network validation |
| Tor direct, Snowflake, custom obfs4/WebTunnel bridges | Implemented; bridge lines must be obtained from Tor |
| Tor exit IP verification and best-effort country lookup | Implemented |
| Tor watchdog and native bridge restart | Implemented; recovery behavior requires device testing |
| WireGuard profile import, encrypted storage, connect/disconnect, profile removal (also deletes its Keystore key) | Implemented; requires provider-issued config and device testing |
| VPN Gate public relay discovery, search, sorting and profile selection | Implemented; up to 5,000 validated results loaded, 50 per page; volunteer relays are untrusted |\n| Export VPN Gate `.ovpn` profile to external client | Implemented; external client required |\n| Alternative directory links (official VPN Gate and ip8 viewer) | External browser links; no second independent relay network |
| OpenVPN connection | Not implemented |
| Automatic fastest-server measurement | Not implemented; VPN Gate ping/speed are directory-reported values |
| UDP traffic through Tor | Not supported; UDP-only apps may fail |
| DNS/IPv6 leak certification | Not yet independently tested on physical devices |
| Per-app split tunneling, ad blocking, tracker blocking, multi-hop, kill-switch settings UI | Not implemented; Android Always-on VPN / Block connections without VPN is the recommended OS-level kill switch |

Selecting a VPN Gate relay now switches the protocol selector to OpenVPN and clearly reports that the profile is directory-only. It does not start Tor or claim an OpenVPN connection. The WireGuard profile can be removed from the app; its encrypted configuration is stored separately from ordinary preferences.

## OpenVPN profile export validation (0.9.4)

Before writing a selected VPN Gate profile, Bonga strictly decodes its Base64 payload, enforces a 512 KB size limit, checks UTF-8 text, and requires an OpenVPN client profile with a TUN device and valid host/port values for every remote endpoint. Invalid or malformed profiles are rejected before export. Profiles containing local script hooks, route hooks, custom route executables, TLS verification scripts, plugins, management interfaces, or other blocked local-execution directives are also rejected. This is input validation only: Bonga still does not contain an OpenVPN connection engine, so exported profiles must be imported into a separate compatible OpenVPN app.

## Native build

GitHub Actions checks out the pinned MIT-licensed Tor Button reference source at commit `7bc8248b32c716f5ca03272fb6ac83f528887739` and copies its vendored `hev-socks5-tunnel` sources into the build workspace.

Requirements: JDK 17, Gradle 8.9, Android SDK 35 and NDK 28.2.13676358.

```bash
gradle --no-daemon assembleDebug
```

APK output: `app/build/outputs/apk/debug/app-debug.apk`.

## Privacy and safety

Bonga does not operate its own exit servers. It uses the volunteer Tor network, so exit IP location and performance are best-effort. Tor is not a conventional high-speed VPN and does not protect UDP traffic in this configuration.

The VPN builder routes both IPv4 and IPv6 default traffic through the TUN interface and points Android DNS at the tunnel's synthetic resolver. This configuration has not yet passed an independent DNS/IPv6 leak test on physical devices; GitHub CI cannot perform that network/device validation. For the strongest system-level leak protection, enable Android's **Always-on VPN** and **Block connections without VPN** options for Bonga VPN.

## Third-party components

See `THIRD_PARTY_NOTICES.md` for pinned source details and upstream licenses.


### Automatic public relay discovery

Bonga schedules a WorkManager refresh of the VPN Gate public relay catalogue every 6 hours when a network connection is available. It also refreshes when the app opens, validates profiles and skips interactive credential/verification prompts, then atomically updates a bounded local cache (up to 5,000 entries / 16 MB). Cached relays are shown immediately while a fresh directory fetch runs. If the network is unavailable, the last saved catalogue remains available; newly discovered relays still require internet access. Directory-reported ping/speed are not active device-side reachability tests. The selected VPN Gate profile still cannot connect until a native OpenVPN engine is integrated.
