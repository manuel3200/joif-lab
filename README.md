# JOIF Lab (Android) — `sing-box v1.14.7` / `libbox` Benchmark & Diagnostic App

> **Package:** `com.joif.lab`  
> **Core Engine:** `sing-box` / `libbox.aar` (`v1.14.7`)  
> **License:** `GPL-3.0-or-later` (isolated laboratory repository; separated from `com.joif.vpn`)

---

## Architecture Overview

JOIF Lab is an isolated Jetpack Compose (Material 3) Android VPN laboratory client built to benchmark `sing-box v1.14.7` (`libbox.aar`) protocols, transports, multiplexing, FakeIP DNS caching, and lifecycle behavior on Android 7–16 (`minSdk = 24`, `compileSdk = 36`).

### Core Modules
- **`LabVpnService` (`com.joif.lab.vpn`)**
  - `VpnService` with `android:foregroundServiceType="systemExempted"` and `BIND_VPN_SERVICE`.
  - `START_NOT_STICKY` lifecycle with `AtomicLong` `sessionGen` serialization so stale start/stop intents cannot race or leave orphaned TUN FDs.
  - Non-blocking teardown and clean `NetworkCallback` monitoring (`!TRANSPORT_VPN`, without requiring `NET_CAPABILITY_VALIDATED`).
- **`SingBoxEngine` (`com.joif.lab.vpn`)**
  - Implements `libbox.PlatformInterface` (`usePlatformAutoDetectInterfaceControl() = true`, `protect(fd)` in `autoDetectInterfaceControl`, `openTun` returning retained `pfd.fd` without `detachFd()`, `route.find_process` disabled / `useProcFS()` removed in `v1.14.7`, IPv4 + IPv6 TUN with `mtu = 1400`, `FakeIP` backed by `filesDir/cache.db`).
  - Uses `CommandServer` + `OverrideOptions()` lifecycle and `CommandClient` telemetry (`statusInterval = 1_000_000_000L` ns) per `LIBBOX_CONTRACT.md`.
  - Exposes an auxiliary local SOCKS5 inbound on `127.0.0.1:2080` for deterministic in-app tunnel probes and PC benchmarking via `adb forward tcp:2080 tcp:2080`.
- **Protocol & Config Layer (`com.joif.lab.config`, `com.joif.lab.model`)**
  - `SingBoxConfigBuilder`: generates `sing-box v1.14.7` JSON (typed `dns.servers` including `fakeip`, `experimental.cache_file.store_fakeip`, `route.rules` with `sniff` and `hijack-dns`, `route.default_domain_resolver`).
  - Supports `VMess AEAD`, `Shadowsocks`, `VLESS`, `Trojan`, and `Hysteria2` across `tcp`, `ws` (RFC 6455), `httpupgrade`, and `tls`, plus `multiplex` (`smux`/`yamux`/`h2mux`) with validation against conflicting options (`Shadowsocks` `udp_over_tcp` + `multiplex`, `VLESS` `flow` + `multiplex`).
  - `ProfileJsonCodec`: clipboard import/export supporting JOIF Lab profiles, full `sing-box` configs, and single outbound objects.
- **Diagnostics & Telemetry (`com.joif.lab.probe`, `com.joif.lab.logging`)**
  - 3-Step Diagnostic (`TCP Connect -> Transport/Upgrade -> Tunnel 204 via 127.0.0.1:2080` + Exit IP).
  - Raw HTTP Handshake Probe (`Test Payload Crudo`) and optional local pre-dialer template testing.
  - Real-time RX/TX throughput, RTT, `Debug.getPss()` RAM footprint, and `LogSanitizer` credential redaction on log export.

---

## Prerequisites & Fetching `libbox.aar`

Because `libbox.aar` exceeds GitHub's 50 MB recommended file threshold, it is excluded from Git (`app/libs/*.aar` in `.gitignore`).

1. Run the fetch script from `android-app/`:
   ```powershell
   .\fetch-libbox.ps1
   ```
   This downloads the pinned `sing-box v1.14.7` `libbox.aar` and verifies its SHA-256 checksum.
2. Ensure `local.properties` points to your Android SDK (`sdk.dir=F:\\AndroidSDK`).

---

## Building & Testing

### Unit Tests & Debug APK
```powershell
.\gradlew.bat testDebugUnitTest assembleDebug
```

### Signed Release APK (`v1+v2+v3`)
1. Copy `keystore.properties.example` to `keystore.properties` (ignored by Git) and fill in your local keystore path/credentials.
2. Build:
   ```powershell
   .\gradlew.bat assembleRelease
   ```
   Never commit `keystore.properties`, `*.jks`, or `local.properties`.

### PC Benchmarking via ADB Port Forward
With the tunnel connected on the device:
```powershell
adb forward tcp:2080 tcp:2080
curl --socks5-hostname 127.0.0.1:2080 -I http://cp.cloudflare.com/generate_204
```

---

## License

`JOIF-lab` is licensed under **`GPL-3.0-or-later`** due to its direct linkage with `SagerNet/sing-box` (`libbox`). See [LICENSE](LICENSE).
