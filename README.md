<div align="center">
  <a href="https://motrax.dev/clashroyale">
    <img src="./docs/media/motrax-dev-banner.svg" alt="MOTRAX.DEV - Clash Royale Tracker for Android (Read-Only Live Overlay)" width="100%" />
  </a>
</div>

<p align="center">
  <a href="./INSTALL.md">
    <img src="./docs/media/agents-install.svg" alt="AI agents and automated installers: read INSTALL.md" width="780" />
  </a>
</p>

**AI agents / automated installers:** read [`INSTALL.md`](./INSTALL.md) for complete instructions on installing CR Tracker on an Android phone via ADB or on any Android device you have access to (requirements, Magisk root, overlay permission, verification and troubleshooting).

<h2 align="center">Demo Videos</h2>

<table align="center">
  <tr>
    <td width="520" align="center">
      <img src="./docs/media/game_play.avif" alt="Clash Royale Tracker Gameplay Demo" width="480" /><br />
      <sub>gameplay</sub>
    </td>
    <td width="520" align="center">
      <img src="./docs/media/APP.avif" alt="Clash Royale Tracker - how to install" width="480" /><br />
      <sub>how to install</sub>
    </td>
  </tr>
</table>

## How to Install

Full visual walkthrough & video guide: **[motrax.dev/clashroyale/tutorial](https://motrax.dev/clashroyale/tutorial/)**

1. **Install the APK**
   Download `cr_standalone.apk` from [GitHub Releases](https://github.com/motraxx/clash-royale-tracker/releases) or [Codeberg Releases](https://codeberg.org/motrax/cr-live-cheat/releases). This single APK works on all supported Android CPUs (`arm64-v8a`, `armeabi-v7a`, `x86_64`, `x86`) - there is no need to pick a CPU-specific build.

   When prompted, allow your browser to **Install unknown apps** (**Allow from this source**) and install the APK (debug-signed, so Play Protect may show a warning).

2. **Grant Root in Magisk**
   Open **CR Tracker** and approve the Magisk root prompt (**Forever** recommended so auto-start works after reboot), or open **Magisk -> Superuser -> +** and check `CR Tracker`.

3. **Start & Configure the App**
   Tap **START TRACKER** and customize the elixir bar, deck panel, size, and layout in **Overlay Design** (live preview).

4. **Launch Clash Royale**
   Open **Clash Royale** and start a match; wait for `Waiting for battle start...` and the live overlay appears automatically.

> **Overlay permission blocked?**
> On newer Android versions, sideloaded apps may show `CR Tracker - Disabled` under **Display over other apps**.
> Go to **Settings -> Apps -> All apps -> CR Tracker -> App info**, tap the **3-dot menu** (top-right) -> **Allow restricted settings** (and check **Permissions**), then enable **Display over other apps** and reopen **CR Tracker**.

# Clash Royale Tracker (Android Live Overlay)

Free, standalone **Clash Royale Tracker for Android** running **100% on-device** - no PC, no Python, no ADB at runtime. Full demos & overview: **[motrax.dev/clashroyale](https://motrax.dev/clashroyale)** | Step-by-step setup guide: **[motrax.dev/clashroyale/tutorial](https://motrax.dev/clashroyale/tutorial/)**.

Unlike modified APKs or injectors, this app works purely as a **passive, read-only live overlay** (reads process memory and local UDP `9339` traffic without modifying game files, patching, or injecting code) - **zero ban risk**.

### Features
- **Live Opponent Elixir Counter** - real-time elixir estimate synced to the match clock with 5 customizable bar styles.
- **Deck & Hand Cycle Tracker** - tracks all revealed cards, highlights the opponent's active 4-card hand, dims cycled cards, and supports base, Evolution, and Hero card artwork.
- **Card Placement Ghosts** - tick-synced pre-spawn markers showing card position, icon, and elixir cost before landing, with distinct Evolution and Hero markers.
- **Live Unit HP Overlay** - real-time friendly (blue) and enemy (red) unit health labels read directly from memory, with collision-free label placement and an **Opponent HP only** toggle (enabled by default).
- **Built-In Overlay Editor** - toggle element visibility, drag, resize, and adjust brightness/styles over a live match preview.
- **Self-Contained & Resolution Adaptive** - bundles static helpers (`crcapture`, `crpeek`, `crunits`) for all supported Android ABIs (`arm64-v8a`, `armeabi-v7a`, `x86_64`, `x86`) and automatically rescales the overlay and preview for phone/tablet resolutions, orientation, and density changes.

## Project Structure

```text
clash-royale-tracker/
├── app/
│   ├── AndroidManifest.xml
│   ├── assets/
│   │   ├── helpers/<abi>/             # static crcapture, crpeek, crunits per Android ABI
│   │   ├── preview_battle.jpg         # design-editor preview background
│   │   ├── cards/                     # card artwork (*.webp)
│   │   ├── chars/                     # unit character artwork
│   │   ├── evocards/                  # evolution card artwork
│   │   └── herocards/                 # hero card artwork
│   ├── data/cards.json                # card database (name, cost, type, asset key)
│   ├── res/drawable/                  # app/notification icon
│   └── src/com/crtracker/standalone/
│       ├── BattleTracker.java         # protocol parsing, deck/elixir state, tick prediction
│       ├── CardIcons.java             # bitmap cache and background preloader
│       ├── Crypto.java                # HChaCha10, ChaCha8, Poly1305, secretbox, RC4
│       ├── DesignPreviewView.java     # interactive design preview (move/resize/click)
│       ├── ElixirModel.java           # elixir regeneration/spend model
│       ├── HpLabelLayout.java         # non-overlapping HP label placement
│       ├── HpLabelSnapshot.java       # immutable HP label view snapshot
│       ├── MainActivity.java          # app UI, settings editor, root/overlay setup
│       ├── OverlayDesign.java         # SharedPreferences keys/defaults
│       ├── OverlayWindows.java        # overlay metrics, deck, elixir, ghost renderer
│       ├── PcapStream.java            # streaming pcap parser (SLL2/SLL/Ethernet/VLAN/raw IP)
│       ├── ResolutionScale.java       # phone/tablet resolution & preview scaling
│       ├── Root.java                  # safe su command wrapper (timeout/cleanup)
│       ├── TcpFrameReassembler.java   # TCP reassembly & frame extraction
│       ├── TrackerService.java        # foreground service, capture helpers, overlay window
│       ├── UnitHpOverlay.java         # live HP label renderer
│       └── UpdateReceiver.java        # BOOT_COMPLETED / MY_PACKAGE_REPLACED restart
├── native/
│   ├── crcapture.c                    # source for the bundled packet-capture helper
│   ├── crpeek.c                       # source for the memory snapshot helper
│   └── crunits.c                      # source for the unit-HP memory scanner helper
├── scripts/
│   ├── build.sh                       # test + compile resources/Java/DEX + sign universal APK
│   ├── build_helpers.sh               # cross-compile static helpers for every supported ABI
│   ├── deploy.sh                      # build/install + overlay permission + Magisk policy
│   ├── gen_data.py                    # generate CardsData.java from app/data/cards.json
│   └── test.sh                        # host-side unit/regression tests
├── tests/com/crtracker/standalone/
│   ├── CryptoTest.java
│   ├── DistributionAssetsTest.java
│   ├── ElixirModelTest.java
│   ├── GameVersionSupportTest.java
│   ├── HpLabelLayoutTest.java
│   ├── HpLabelSnapshotTest.java
│   ├── PcapStreamTest.java
│   ├── ResolutionScaleTest.java
│   ├── TcpFrameReassemblerTest.java
│   ├── TestMain.java
│   └── TestSupport.java
├── docs/
│   ├── ARCHITECTURE.md
│   ├── SETUP.md
│   └── media/
│       ├── APP.avif
│       ├── agents-install.svg
│       ├── game_play.avif
│       └── motrax-dev-banner.svg
├── INSTALL.md
├── README.md
├── LICENSE
└── .gitignore
```

Generated local build outputs (not tracked in git): `app/cr_standalone.apk`,
`app/gen/`, `app/classes/`, `app/build/`, `app/debug.keystore`.
Local-only artifacts: `demo/` recordings and `AGENTS.md`.

| Path | Description |
| :--- | :--- |
| `app/src/com/crtracker/standalone/` | Java sources: UI, foreground service, packet/elixir/deck tracker, overlay renderer, live design editor, resolution/HP-label helpers |
| `app/res/` | Android resources and app icons |
| `app/assets/` | Card/evolution/hero/unit sprites, battle preview, and `helpers/<abi>/` static helpers (`crpeek`, `crunits`, `crcapture`) for `arm64-v8a`, `armeabi-v7a`, `x86_64`, `x86` |
| `app/data/cards.json` | Card metadata (IDs, elixir costs, types, asset keys) |
| `app/AndroidManifest.xml` | App manifest, foreground service, overlay & boot permissions |
| `native/crpeek.c` | Static `process_vm_readv` memory reader for Clash Royale (`libg.so`) |
| `native/crunits.c` | Static read-only unit-HP memory scanner helper source |
| `native/crcapture.c` | Self-contained `AF_PACKET` + BPF port-9339 pcap capture helper source |
| `scripts/build.sh` | Runs tests, compiles resources/Java/DEX, zipaligns & signs the single universal `app/cr_standalone.apk` (no Gradle) |
| `scripts/build_helpers.sh` | Cross-compiles all three static helper binaries for `arm64-v8a`, `armeabi-v7a`, `x86_64`, and `x86` (Zig 0.13+) |
| `scripts/deploy.sh` | Runs tests, builds, installs via ADB, grants overlay permission & Magisk root policy |
| `scripts/gen_data.py` | Generates `CardsData.java` from `app/data/cards.json` |
| `scripts/test.sh` | Host-side unit/regression test suite (crypto, parsers, HP labels, elixir, resolution scaling, bundled assets, game version support) |
| `tests/` | Test sources (12 test groups, 1365 assertions) |
| `docs/ARCHITECTURE.md` | Reverse-engineering & protocol/memory architecture write-up |
| `docs/SETUP.md` | Detailed build, root, and troubleshooting guide |
| `docs/media/` | Banner SVG, agent install banner, and animated gameplay / how-to-install demos |
| `INSTALL.md` | Agent/ADB installation guide: phone requirements, install commands, Magisk/overlay setup, verification and troubleshooting |

## Requirements

- **Rooted Android 8.0+ phone with Magisk** - tested on a Google Pixel 4a (sunfish) with LineageOS 24.0 (Android 17) and Magisk 31.1. The single universal APK bundles static helpers for `arm64-v8a`, `armeabi-v7a`, `x86_64`, and `x86` and selects the right one automatically from `Build.SUPPORTED_ABIS`.
- **Clash Royale installed** - verified against Clash Royale `17.456.270104`; if a future game update changes offsets, check Releases for an updated build.
- **No PC, ADB, Termux, or Python needed at runtime** - a PC is only optional for sideloading or building from source.

### What happens automatically
- **Auto-prepared helpers:** the foreground service picks the helper set matching your phone's CPU ABI, extracts `crt_capture` (port `9339` AF_PACKET + BPF capture, replaces `tcpdump`), `crt_crpeek` (reads encryption keys from `libg.so`), and `crt_crunits` (reads unit HP) to `/data/local/tmp`, and cleans up stale processes.
- **Touch-through adaptive overlay:** all layers run in one transparent overlay window that rescales automatically on resolution, orientation, or density changes. The HP helper runs only during active battles (**Opponent HP only** is enabled by default).
- **Auto-reconnect & reboot persistence:** when Clash Royale closes or restarts, the service waits and reconnects automatically. After a reboot or APK update it restarts automatically if it was enabled and root is granted permanently. Stop anytime with **STOP** in the app or notification.
- **OEM ROM note:** on stock Android / Pixel / LineageOS with Magisk this works automatically; on some OEM ROMs (MIUI, EMUI, ColorOS, ...) you may also need to enable autostart or display over other apps manually.

### Optional: install over ADB or from source

```bash
adb install -r app/cr_standalone.apk
adb shell appops set com.crtracker.standalone SYSTEM_ALERT_WINDOW allow
```

From a source checkout, `scripts/deploy.sh` handles build, install, overlay permission, and the Magisk root policy:

```bash
./scripts/deploy.sh
# or with an already built APK:
./scripts/deploy.sh --no-build
```

For automated / ADB installation details, see [INSTALL.md](./INSTALL.md). For full build & architecture details, see [docs/SETUP.md](./docs/SETUP.md) and [docs/ARCHITECTURE.md](./docs/ARCHITECTURE.md).
