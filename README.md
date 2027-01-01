<div align="center">
  <a href="https://motrax.dev/clashroyale">
    <img src="./docs/media/motrax-dev-banner.svg" alt="MOTRAX.DEV - Clash Royale Tracker for Android (Read-Only Live Overlay)" width="100%" />
  </a>
</div>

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

# Clash Royale Tracker (Android Live Overlay)

Free, standalone **Clash Royale Tracker for Android** running **100% on-device** - no PC, no Python, no ADB at runtime. Full demos & overview: **[motrax.dev/clashroyale](https://motrax.dev/clashroyale)**.

Unlike modified APKs or injectors, this app works purely as a **passive, read-only live overlay** (reads process memory and local UDP `9339` traffic without modifying game files, patching, or injecting code) - **zero ban risk**.

### Features
- **Live Opponent Elixir Counter** - real-time elixir estimate synced to the match clock with 5 customizable bar styles.
- **Deck & Hand Cycle Tracker** - tracks all revealed cards, highlights the opponent's active 4-card hand, and dims cycled cards.
- **Card Placement Ghosts** - tick-synced pre-spawn markers showing card position, icon, and elixir cost before landing.
- **Live Unit HP Overlay** - real-time friendly (blue) and enemy (red) unit health labels read directly from memory.
- **Built-In Overlay Editor** - toggle element visibility, drag, resize, and adjust brightness/styles over a live match preview.

## Project Structure

```text
clash-royale-tracker/
├── app/
│   ├── AndroidManifest.xml
│   ├── assets/
│   │   ├── crcapture                  # bundled static ARM64 port-9339 capture helper
│   │   ├── crpeek                     # bundled static ARM64 memory snapshot helper
│   │   ├── crunits                    # bundled static ARM64 unit-HP helper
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
│   └── crpeek.c                       # source for the memory snapshot helper
├── scripts/
│   ├── build.sh                       # test + compile resources/Java/DEX + sign APK
│   ├── deploy.sh                      # build/install + overlay permission + Magisk policy
│   ├── gen_data.py                    # generate CardsData.java from app/data/cards.json
│   └── test.sh                        # host-side unit/regression tests
├── tests/com/crtracker/standalone/
│   ├── CryptoTest.java
│   ├── DistributionAssetsTest.java
│   ├── ElixirModelTest.java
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
│       ├── game_play.avif
│       └── motrax-dev-banner.svg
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
| `app/assets/` | Card/evolution/hero/unit sprites, battle preview, bundled static ARM64 helpers (`crpeek`, `crunits`, `crcapture`) |
| `app/data/cards.json` | Card metadata (IDs, elixir costs, types, asset keys) |
| `app/AndroidManifest.xml` | App manifest, foreground service, overlay & boot permissions |
| `native/crpeek.c` | ARM64 `process_vm_readv` memory reader for Clash Royale (`libg.so`) |
| `native/crcapture.c` | Self-contained `AF_PACKET` + BPF port-9339 pcap capture helper source |
| `scripts/build.sh` | Runs tests, compiles resources/Java/DEX, zipaligns & signs `app/cr_standalone.apk` (no Gradle) |
| `scripts/deploy.sh` | Runs tests, builds, installs via ADB, grants overlay permission & Magisk root policy |
| `scripts/gen_data.py` | Generates `CardsData.java` from `app/data/cards.json` |
| `scripts/test.sh` | Host-side unit/regression test suite (crypto, parsers, HP labels, elixir, resolution scaling, bundled assets) |
| `tests/` | Test sources (12 test groups, 1309+ assertions) |
| `docs/ARCHITECTURE.md` | Reverse-engineering & protocol/memory architecture write-up |
| `docs/SETUP.md` | Detailed build, root, and troubleshooting guide |
| `docs/media/` | Banner SVG and animated gameplay/app demos |

## Requirements

- **ARM64 Android 8.0+ phone with Magisk root** - tested on a Google Pixel 4a with Android 13. 32-bit/x86 devices show an error.
- **Clash Royale installed** - tested with client `17.456.261206` plus live content update `17.456.270104` (including Hero Zappies and Evo Sparky form artwork); offsets may need updating after a major game update.
- **No PC, ADB, Termux, or Python needed at runtime** - a PC is only optional for sideloading or building from source.

## Installation (clean rooted phone)

1. **Install the APK** - download `cr_standalone.apk` from [Releases](https://github.com/motraxx/clash-royale-tracker/releases) and install it. Allow installation from unknown sources; the APK is debug-signed, so Play Protect may show a warning.
2. **Open the app and approve root** - the app asks Magisk for root to grant its own overlay permission (`appops set ... SYSTEM_ALERT_WINDOW allow`). Confirm the Magisk prompt (choose **Forever** so automatic start works after reboot). If root is denied, the app opens Android's overlay settings instead; enable **Display over other apps** manually.
3. **Helpers are prepared automatically** - the foreground service extracts its three static ARM64 helpers to `/data/local/tmp` and cleans up old helper processes: `crt_capture` (port 9339 capture, replaces `tcpdump`), `crt_crpeek` (reads encryption keys from game memory), and `crt_crunits` (reads unit HP). No `/system/bin/tcpdump`, `/system/bin/nice`, PC, ADB, Termux, or Python is required.
4. **Start a battle** - the service waits for `com.supercell.clashroyale`, locates `libg.so`, and starts `crt_capture` (`AF_PACKET` + BPF filter for IPv4 TCP/UDP port 9339). It retries reading keys via `crpeek` while the game loads, then decrypts traffic after `UdpConnectionInfo` to track elixir, deck, card predictions, and positions.
5. **Overlay** - all layers run in one transparent touch-through overlay window. Its size follows the real display and rescales automatically when resolution, orientation, or density changes. The HP helper runs only during an active battle and stops when the battle ends or HP labels are disabled. **Opponent HP only** is enabled by default.
6. **Restarts and next battles** - when the game closes or restarts, the service waits and reconnects automatically. After a phone reboot or APK update it restarts automatically if it was running before and root is permanently granted. Stop it with **STOP** in the app or notification.

**Manual steps:** install the APK, approve the Magisk root prompt once (**Forever** recommended), and have a supported Clash Royale version installed on an ARM64 phone. On some OEM ROMs (MIUI, EMUI, ColorOS, ...) you may also need to allow autostart / display over other apps manually; stock Pixel with Magisk works automatically.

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

For full build & architecture details, see [docs/SETUP.md](./docs/SETUP.md) and [docs/ARCHITECTURE.md](./docs/ARCHITECTURE.md).
