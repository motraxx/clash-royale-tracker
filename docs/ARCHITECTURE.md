# CR Tracker: A Real-Time Battle Companion That Runs Entirely on Your Phone

CR Tracker is a standalone Android application that acts as a live companion for Clash Royale. It reads the game's own network traffic and a small amount of read-only memory data, then draws a transparent overlay on top of the match showing the opponent's estimated elixir, the cards they have revealed, transparent card-placement predictions, and the current hit points of every deployed unit.

What makes the project unusual is where it runs. There is no PC, no Python process, no ADB connection, and no external dashboard. Everything - packet capture, decryption, battle-state parsing, memory reading, the overlay renderer, and a full visual design editor - lives inside a single Android app installed directly on a rooted phone. After the phone restarts, the app can bring itself back up, find the game again at its new memory addresses, and continue working.

The project was built as a practical reverse-engineering exercise: figuring out what the game client already knows, how its messages are structured, where its live unit data sits in memory, and how to present all of that without getting in the way of the game's touch controls.

---

## At a Glance

| | |
|---|---|
| **App name** | CR Tracker |
| **Package** | `com.crtracker.standalone` |
| **Platform** | Android 8.0+ (developed and tested on a Google Pixel 4a running Android 13) |
| **Target game** | Clash Royale on Android (version-specific memory offsets) |
| **Written in** | Java, with three small statically linked native helpers bundled for `arm64-v8a`, `armeabi-v7a`, `x86_64`, and `x86` |
| **PC required at runtime** | No |
| **Root required** | Yes (Magisk / `su`) |
| **Extra permissions** | Display over other apps (overlay) |
| **Packet capture** | Bundled static `crcapture` helper (`AF_PACKET` -> pcap stream) filtering IPv4 TCP/UDP port 9339 |
| **UI language** | English |
| **Design storage** | Android `SharedPreferences` (`cr_overlay_design`) |

---

## What CR Tracker Shows

The overlay is made of four visual layers that share one transparent, touch-through window:

- **Opponent elixir** - a live estimate of how much elixir the opponent currently has, updated as cards are played and as elixir regenerates. It can be displayed in five different visual styles: Classic, Centered, Neon, Segmented, and Number only.
- **Opponent deck and hand** - the eight cards the opponent has revealed so far, with the cards currently in hand highlighted and cards in the cycle dimmed. Cards that have not been seen yet appear as question marks. The deck can be shown as a 2×4 grid, a 2×4 grid with a background panel, a single 1×8 row, or just the four-card hand.
- **Card-placement predictions** - a short-lived ghost marker that appears where the opponent has just played a card, before the card visually lands on the arena. It uses the card's icon or character artwork, its cost badge, and a countdown-style marker that fades away as the real card appears.
- **Live HP labels** - small numeric labels drawn above deployed units. Friendly units are blue and enemy units are red. The numbers update as units take damage.

All of these elements are fully customizable from inside the app, with an interactive preview drawn on top of a real battle screenshot.

---

## What You Need

To run CR Tracker on a phone, you need:

1. **A rooted Android device** with working `su` access (Magisk was used during development).
2. **Overlay permission** - "Display over other apps" must be enabled for CR Tracker.
3. **Bundled capture helper** (`app/assets/helpers/<abi>/crcapture`, built from `native/crcapture.c`). The service picks the set matching the phone's CPU ABI and extracts it to `/data/local/tmp/crt_capture` via root, so no external `tcpdump` binary is needed.
4. **Clash Royale installed** on the same device.

That is the complete runtime list. The app contains its own native helpers, card database, icons, and overlay engine, so no companion computer is needed while playing. An initial install can be done by sideloading the APK; during development, a small deployment script was used to build the APK, install it over ADB, grant overlay permission, and store the root policy in Magisk so the app does not have to ask for root again after updates.

The app runs as a foreground service with a persistent notification. It asks for root once, starts its capture and memory helpers, and is designed to survive the game being restarted or the phone being rebooted.

---

## How It Works

### 1. Finding the Game and Reading Memory Safely

Android randomizes the memory layout of every process each time it starts. Hard-coding absolute addresses would stop working after a reboot or a game restart. Instead, CR Tracker locates the game process at runtime, reads `/proc/<pid>/maps`, and finds the loaded `libg.so` library. Everything else is calculated relative to that library's base address.

Two small static memory helpers are bundled for every supported Android ABI (`arm64-v8a`, `armeabi-v7a`, `x86_64`, `x86`) and executed through root:

- **`crpeek`** reads the game's current encryption state from its own process memory using `process_vm_readv`.
- **`crunits`** scans the game's memory for live unit health objects. The app passes it the process ID and the current health-component vtable address, which is itself calculated as `libg` base plus a version-specific offset.

Both helpers only read memory. They never write to the game process, change game files, or inject code.

Because the base address is discovered fresh every time, reboots do not break the tracker. The same applies to the game process restarting: the service watches the PID and library base and restarts the units helper whenever they change.

### 2. Reading the Game's Own Network Traffic

The game communicates with its servers over UDP port 9339. CR Tracker launches:

```
crcapture  # bundled static helper, AF_PACKET -> pcap on stdout
```

and streams the captured packets directly into the app.

The `--immediate-mode` flag matters. Without it, libpcap can batch packets for roughly a second before handing them to the reader, which delays every prediction and makes the overlay feel late. Immediate mode delivers each packet as soon as it arrives.

The captured data is not plain text. The app contains Java implementations of the encryption layers used by the game's messages, including the TCP SecretBox construction (HChaCha10, ChaCha8, and Poly1305) and the UDP RC4 stream. The current session keys and nonces come from the read-only snapshot taken from the game's memory. The app reassembles TCP streams and then parses game messages such as `UdpConnectionInfo`, `SectorCommand`, and `SectorHeartbeat`.

From those messages it learns when a battle starts, what the game's 20 Hz tick counter is doing, and what cards each side plays. The session is refreshed automatically if the game reconnects or the snapshot changes.

### 3. Rebuilding the Opponent's Elixir and Deck

Elixir is not sent as one single "current elixir" value. The tracker maintains a model instead. In the game data for the supported version, a battle starts at 6 elixir and a full elixir bar takes 28 seconds to fill - 2.8 seconds per elixir point. The model starts from that value at the battle-start wall-clock time taken from `UdpConnectionInfo`, then adds regeneration continuously and subtracts the cost of every card the opponent plays.

Keeping the model tied to the battle clock - rather than waiting for the first heartbeat - removes the delay that an event-driven model would otherwise show at the start of a match. It also required fixing a subtle early-game bug: before the tracker has identified "my own" player ID, the very first card play could be classified as the local player's. Treating that unknown-ID case correctly keeps the opponent's hand accurate from the first seconds of the battle.

The deck panel is a record of what has actually been observed. Each played card is added to the opponent's known deck and moved through the hand/cycle tracking. Unseen cards remain question marks, so the panel never invents information - it simply organizes what has already happened.

### 4. Predicting Card Placement

When the opponent plays a card, the game client receives the placement command before the card's animation finishes and the unit appears on the arena. CR Tracker uses that gap.

For each opponent play, the app creates a temporary ghost marker at the card's target coordinates. Its lifetime is capped by a short duration (about 1.55 seconds) and by the remaining time until the card should actually spawn according to the game's tick counter. If the card should already be visible by the time the message is processed, the ghost is not shown at all. The marker's shape and size depend on the card type: spells get a large circular reticle, small troops get a small character silhouette, heavy troops get a larger one, and buildings get a building-shaped marker. A cost badge and the card icon help identify the play at a glance.

On the rendering side, only the active ghosts are animated. When there are no predictions, nothing is redrawn.

### 5. Reading Live HP from Memory

The HP system is the most "native" part of the project. Network messages tell the tracker which cards were played, but they do not provide a continuous list of every unit's current health. That information exists in the game's own memory as health components attached to each live unit.

The `crunits` helper scans readable regions of the game process for objects whose first pointer matches the health-component vtable. For each matching object it reads the current HP, maximum HP, world position, team, and level, and prints a compact record. The app receives these records continuously while a battle is active.

Turning those raw values into labels above the right characters requires a few coordinate transformations:

- The game's battlefield uses a canonical world space of 18000 × 32000 units. The app maps that space onto the screen using the measured arena bounds: left 2.13%, top 15.77%, width 95.37%, height 58.38% of the display.
- When the game flips the camera 180 degrees (depending on which side the local player is defending), unit coordinates are mirrored with `x' = 18000 − x` and `y' = 32000 − y`, and the team interpretation is adjusted to match.
- Towers are filtered out using both maximum-HP and known tower-position checks, so the screen is not covered with huge labels on the King and Princess Towers. Deployed units get labels instead.
- Each label is positioned above the unit, centered horizontally, with a small scale-dependent lift. Friendly labels are drawn first in blue; enemy labels are drawn on top in red, so an enemy label is never hidden behind a friendly one when units overlap.

The labels are rendered on a transparent full-screen layer. Every update simply redraws the current set of labels with the latest HP values. Because the overlay window is marked `FLAG_NOT_TOUCHABLE`, those labels never intercept taps or card drags meant for the game.

---

## Drawing Overlays Without Breaking the Game

This turned out to be one of the trickiest Android-specific parts of the project.

On Android 12 and newer, the system protects users from "untrusted touches": when a touch passes through an overlay from another app, the combined opacity of the overlaying windows is evaluated. If it exceeds the platform's maximum obscuring opacity (0.8), the touch is dropped. The original design had several overlapping transparent overlay windows - one for the deck, one for the elixir bar, one for card ghosts, and one for HP labels. Even though each window had `FLAG_NOT_TOUCHABLE`, two overlapping full-screen windows at 0.8 opacity combine to 0.96, which is above the limit. The result was that touches outside the app - including in the launcher - could be silently swallowed.

The fix was to stop creating multiple overlay windows. All four layers now live as child views inside a **single full-screen overlay window**. Its effective obscuring opacity stays within the allowed limit, and touches pass through normally.

A second touch issue came from window churn. Earlier versions added and removed a separate window for every prediction ghost, and attached the HP window only when the first unit appeared. On Android, adding or removing windows while a finger is down can send `ACTION_CANCEL` to the app underneath. In Clash Royale that looked like a card suddenly snapping back to the hand while it was being dragged. Now the overlay window is created once when the service starts and stays attached for its entire lifetime. During a battle, only view content and child state change - no windows are added or removed, and every overlay window is non-focusable and non-touchable.

---

## The Built-In Design Editor

The overlay is meant to be adjusted without rebuilding the APK, so the app includes a full visual editor. Its preview is drawn over a real 1080×2340 battle screenshot and uses the same renderers as the real overlay, so what you see in the preview is what appears over the game.

The preview is interactive:

- **Tap the elixir bar** to cycle through the five elixir styles.
- **Drag the elixir body** to move it, or **drag a corner dot** to resize it.
- **Tap the cards** to cycle through the four deck variants.
- **Drag the cards body** to move the deck independently, or **drag a corner dot** to resize it.
- **Tap a sample HP label** to cycle its size.

Below the preview are sliders and cycle buttons for exact adjustments: elixir size and brightness, elixir style and position (including custom X/Y), card size and brightness, deck variant and position, and HP-label size and brightness. Elixir and cards are completely independent elements - they can be positioned, resized, and styled separately.

Settings are stored in `SharedPreferences` under `cr_overlay_design`. Changes are applied with a short debounce and sent to the running service as a reload action, so the live overlay updates immediately without restarting the tracker. The cycle buttons always read the current value from the stored settings, which keeps them consistent even when the same setting is also changed by tapping or dragging directly in the preview.

A reset button returns everything to the default design.

---

## Reliability: Reboots, Updates, and Game Restarts

CR Tracker is built to behave like a background system utility rather than a one-off script.

- It keeps a `running` flag in preferences. A broadcast receiver listens for `BOOT_COMPLETED` and `MY_PACKAGE_REPLACED`; if the tracker was running, the service starts again automatically.
- Opening the main activity while the service is stopped starts the service for the user.
- The worker loop finds the game again if Clash Royale restarts, detects a changed PID or `libg` base address, and restarts the memory helper with the correct vtable address.
- Root commands have timeouts and failures fall back to a reconnect loop instead of crashing the service.
- The capture session cleans up its `crcapture` process and helper processes when stopped or restarted.

The main screen shows the live tracker status and a single START/STOP button. Everything else is handled in the background.

---

## Engineering Challenges and Workarounds

Most of the work was not in drawing the overlay, but in making it accurate and well-behaved. The main problems that had to be solved were:

- **Address randomization and reboots** - never storing absolute addresses; resolving the game library base at runtime and passing the calculated health vtable to the native helper.
- **Packet batching delay** - the bundled `crcapture` helper writes each pcap record immediately over an unbuffered pipe instead of libpcap TPACKET_V3 ~1 s batches.
- **Encrypted protocols** - implementing the game's TCP and UDP message encryption in plain Java and refreshing session keys from read-only memory snapshots.
- **Elixir timing** - starting from the correct initial elixir value, using the battle start timestamp, and calibrating regeneration against the game's own timing data.
- **First-card misclassification** - handling the period before the local player's ID is known so the opponent's early plays are assigned to the right side.
- **Prediction timing** - tying ghost lifetimes to the game's tick clock so a prediction never lingers after the real card has already appeared.
- **Camera flips** - mirroring world coordinates and adjusting team order when the battlefield is rotated 180 degrees.
- **Android touch security** - merging all overlay layers into one non-touchable window so the system's opacity threshold is never exceeded.
- **Overlay window churn** - keeping a single persistent window for the whole service lifetime so card drags are not interrupted by `ACTION_CANCEL`.
- **No build system dependency bloat** - a plain Java Android project with statically linked per-ABI helpers, packaged and signed without Gradle.

---

## Scope and Limitations

CR Tracker is deliberately a **passive observer**. It does not modify, delay, inject, or drop game packets, and it does not control the game or automate taps. It shows a local overlay based on information that is already reaching the phone and on read-only values from the game's own memory.

Two practical limitations are worth knowing:

- The internal offsets used to locate the encryption object and the health component are tied to a specific game version. The app handles ASLR, reboots, and game restarts automatically, but a major game update can change the native layout and require those offsets to be recalibrated.
- Card forms are handled generically: descriptor `form=1` uses `assets/evocards/<key>.webp` (e.g. Evo Sparky) and `form=2/3` uses `assets/herocards/<key>.webp` (e.g. Hero Zappies), falling back to the base card icon if artwork is unavailable.
- The app requires root (Magisk); all native helpers are bundled for `arm64-v8a`, `armeabi-v7a`, `x86_64`, and `x86` and the matching set is selected automatically. The memory offsets are calibrated for the current 64-bit Clash Royale client. Running continuous packet capture and memory polling has a battery and thermal cost, so the tracker is intended to run while playing rather than all day.

Used responsibly, it is an interesting example of how much can be built directly on a phone: a self-contained tool that combines network protocol analysis, memory reading, a real-time overlay renderer, and a visual design editor in one Android package.
