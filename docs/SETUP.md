# CR Tracker - Standalone Android Application

A native Android application (`com.crtracker.standalone`) that runs the entire live tracker directly on the phone - **no PC, no ADB, no Termux, and no Python required**.

## Features

- Uses root to launch the bundled static `crcapture` helper (`AF_PACKET`, immediate pcap records) and stream traffic on port 9339 without any external `tcpdump` dependency.
- A bundled static `crpeek` helper reads the game's encryption keys from memory.
- Decrypts TCP SecretBox (HChaCha10 + ChaCha8 + Poly1305) and UDP RC4 in Java.
- Parses `UdpConnectionInfo`, `SectorCommand`, and `SectorHeartbeat` to track elixir, cards, and battle state.
- Draws the overlay directly over the game:
  - **Opponent elixir** - a live estimate of the opponent's elixir with five visual styles and independent position, size, and brightness controls.
  - **Card predictor** - transparent markers showing where the opponent has just played a card, including character artwork and a cost badge.
  - **Opponent deck / hand** - the opponent's cards shown as a 2×4 grid, a 2×4 grid with a panel, a 1×8 row, or a hand-only view:
    - cards currently in the opponent's hand are highlighted with a gold frame,
    - cards in the cycle (the last 4 played cards) are dimmed,
    - cards not revealed yet appear as `?` card backs.
  - **Live HP labels** - current hit points of deployed units drawn above them: friendly units in blue, enemy units in red, with enemy labels layered on top.
- Includes an interactive **Overlay Design** editor with a live preview on a real battle screenshot.

### Card Predictor

- The marker appears immediately after the opponent's play command is received (no HTTP polling; state goes straight to the overlay layer).
- Timing is based on the game tick (`cmdTick`, 20 Hz) and a calibrated offset against the battle wall-clock time:
  - if the tick indicates the card should already have spawned, the ghost is **not shown at all** (no prediction of an already visible card),
  - otherwise the ghost only lives for the remaining time until the expected spawn (up to ~1.55 s), so it does not linger over the real card.
- Different cards use different marker sizes:
  - area spells (e.g. **Arrows**) get a large circle,
  - small units (e.g. **Princess**, Skeletons, Goblins…) get a small marker,
  - heavy units (Giant, Golem, P.E.K.K.A…) get a large marker,
  - buildings get a medium marker.
- Silhouette shape depends on the card type: Troop = character, Building = house, Spell = crosshair.

### Live HP Labels

- A bundled read-only `crunits` helper scans the game process for unit health components using the version-specific health vtable address.
- It reports current HP, max HP, world position, team, and level; tower objects are filtered out so labels are shown only for deployed units.
- World coordinates (18000 × 32000) are mapped to screen pixels, including the 180° camera flip (`x' = 18000 − x`, `y' = 32000 − y`).
- Friendly labels are drawn first in blue; enemy labels are drawn on top in red.

### Performance

- The overlay redraws only when something actually changes:
  - the elixir widget only when the displayed number changes (~10×/s depending on the battle phase),
  - prediction ghosts animate at ~25 fps only during their lifetime,
  - outside a battle the overlay does not redraw at all.
- Only the affected area is invalidated (`invalidate(rect)`), not the whole screen.
- Overlay state for the renderer is lightweight - it does not copy the entire event history every 40 ms.
- All overlay layers live inside a single persistent, touch-through window, so adding or removing prediction ghosts during a battle never interrupts touches in the game.

## Deployment / Update (Automatic)

```bash
cd /home/motrax/agy/revers/hra/cr_live_tracker
scripts/deploy.sh                # build + install -r + overlay permission + Magisk root policy
scripts/deploy.sh --no-build     # install existing APK only + permission + root
scripts/deploy.sh --start        # open the app right after deployment
```

After installation, `deploy.sh` looks up the app's current UID and writes it to the Magisk database (`magisk --sqlite`, `policy=2` = allow, `until=0` = permanently), so root access does not need to be confirmed manually again after an update or reinstall. In addition, after an APK update (`MY_PACKAGE_REPLACED`) the app restarts the tracker by itself if it was running before.

The phone must be connected over ADB and have working root (`su`). The default serial is `0B261JEC217195`; it can be changed with `SERIAL=...`.

## Manual Build

```bash
scripts/build.sh
```

This creates the single universal `app/cr_standalone.apk` supporting `arm64-v8a`, `armeabi-v7a`, `x86_64`, and `x86` (without Gradle, using Android SDK build-tools 34.0.0 and JDK 21). The APK bundles `assets/helpers/<abi>/{crpeek,crunits,crcapture}` (static musl binaries) for all four ABIs and the service selects the one matching `Build.SUPPORTED_ABIS`. `app/gen/.../CardsData.java` is generated from `app/data/cards.json` during the build.

The checked-in helper binaries can be rebuilt for every ABI with Zig 0.13+:

```bash
scripts/build_helpers.sh
```

Host-side unit tests (crypto, pcap/TCP parsing, HP label snapshot regression, elixir model, phone/tablet resolution scaling and bundled helper assets):

```bash
scripts/test.sh
```

Project rule: every build and deployment must pass `scripts/test.sh`; `scripts/build.sh` and `scripts/deploy.sh` run it automatically and abort on failure.

## Usage

1. Launch Clash Royale (the main menu is enough).
2. Open the **CR Tracker** app and tap **START TRACKER**.
3. On first launch, confirm root access in Magisk (after that it is permanently allowed).
4. Switch to the game and play a match. The overlay shows opponent elixir, the opponent deck/hand, card predictions on the arena, and live HP labels above units.
5. Stop it with **STOP TRACKER** in the app or the **Stop** action in the notification.

### Automatic Clash Royale Detection

- The service starts by itself when the app is opened (no need to tap Start) and also after a phone reboot (`BOOT_COMPLETED`) or an APK update.
- When Clash Royale is not running, the tracker waits and detects it automatically once the game starts (PID + `libg.so` + key snapshot).
- When the game restarts or its PID/keys change, the service does not stop: it automatically refreshes the snapshot (`crpeek`) and capture (`crcapture`) and attaches to the next battle.
- If the game is still loading and the encryption objects are not in memory yet, the app retries reading the keys until it finds them (no error screen).

## Limitations

- Requires a rooted Android device with Magisk; all native helpers (`crcapture`, `crpeek`, `crunits`) are bundled in the APK for every supported ABI (`arm64-v8a`, `armeabi-v7a`, `x86_64`, `x86`). The app grants its own overlay permission via root when possible, otherwise it opens the system overlay settings screen.
- Tied to the game version (vtable offsets `0x1C03AB0` and `0x1BE9D50` in `libg.so` for the current build); these may change after a major game update.
- Start the app before the battle begins (being in the main menu is fine). If the game restarts, the tracker starts again automatically after the service restarts.
- After a battle ends (no battle messages for more than 5 s), the tracker clears its state (elixir, deck, predictions, HP labels) and prepares for the next match. If the next match uses new encryption objects/keys, the tracker takes a fresh memory snapshot (`crpeek`) on the first `UdpConnectionInfo` and retries frame decryption - state therefore resets correctly between matches.

## Project Structure

- `app/src/com/crtracker/standalone/MainActivity.java` - simple UI (status, tracker start/stop, overlay design editor),
- `app/src/com/crtracker/standalone/TrackerService.java` - foreground service, root commands, bundled crcapture stream, crpeek/crunits helpers, single overlay window, state push,
- `app/src/com/crtracker/standalone/BattleTracker.java` - protocol port, elixir model, tick-based prediction timing,
- `app/src/com/crtracker/standalone/Crypto.java` - HChaCha10, ChaCha8, Poly1305, RC4,
- `app/src/com/crtracker/standalone/PcapStream.java`, `TcpFrameReassembler.java` - pcap stream and TCP frame parsers,
- `app/src/com/crtracker/standalone/OverlayWindows.java` - elixir bar, opponent deck, and prediction ghosts,
- `app/src/com/crtracker/standalone/UnitHpOverlay.java` - live HP label rendering,
- `app/src/com/crtracker/standalone/OverlayDesign.java`, `DesignPreviewView.java` - overlay settings and interactive design preview,
- `app/src/com/crtracker/standalone/CardIcons.java` - card icon cache and background preloading,
- `app/src/com/crtracker/standalone/Root.java`, `UpdateReceiver.java` - root command wrapper and boot/update auto-start,
- `app/assets/helpers/<abi>/crpeek`, `.../crunits`, `.../crcapture` - bundled static root helpers per Android ABI (capture, key reader, HP reader),
- `app/assets/cards/*.webp`, `assets/chars/*.webp`, `assets/evocards/*.webp`, `assets/herocards/*.webp` - card, character, evolution, and hero artwork,
- `native/crcapture.c`, `native/crpeek.c`, `native/crunits.c` - sources for the bundled static helpers,
- `scripts/build_helpers.sh` - cross-compiles the helpers for all supported Android ABIs,
- `app/data/cards.json`, `scripts/gen_data.py` - card database (name, cost, type, key),
- `tests/`, `scripts/test.sh` - host-side unit/regression tests,
- `scripts/deploy.sh`, `scripts/build.sh`.
