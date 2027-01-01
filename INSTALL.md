# CR Tracker - Agent Installation Guide

This is the operational guide for AI agents, developers, and testers installing **CR Tracker** on an Android device through ADB. Follow it in order. Do not skip the preflight checks or the verification checklist.

For end-user documentation, see [README.md](./README.md). For build and architecture details, see [docs/SETUP.md](./docs/SETUP.md) and [docs/ARCHITECTURE.md](./docs/ARCHITECTURE.md).

## Essential Facts

Read these before running commands:

- App package: `com.crtracker.standalone`
- Main activity: `com.crtracker.standalone/.MainActivity`
- Version in this checkout: `1.0.3` (versionCode `103`)
- Minimum Android version: Android 8.0 (API 26)
- Clash Royale package: `com.supercell.clashroyale`
- Root is required: Magisk `su` must work and return `uid=0(root)`
- Overlay permission is required: `SYSTEM_ALERT_WINDOW` (`Display over other apps`)
- Supported CPU ABIs: `arm64-v8a`, `armeabi-v7a`, `x86_64`, `x86`
- APK path: `app/cr_standalone.apk` (single universal APK for all supported CPUs)
- The APK is debug-signed. Android may show an unknown-sources warning or Play Protect warning.
- The app is self-contained. Do not install Termux, Python, `tcpdump`, or `nice` on the phone. All three native helpers (`crpeek`, `crunits`, `crcapture`) are bundled in the APK.
- Clash Royale memory offsets are version-specific. If tracking stops working after a major game update, the app may need a new build.
- The app performs read-only observation only. It does not modify, patch, or inject into Clash Royale.

## Required Environment

On the phone:

1. Android 8.0 or newer.
2. Magisk installed and working.
3. Clash Royale installed.
4. USB debugging or wireless debugging enabled, with the RSA prompt accepted.

On the agent host:

1. `adb` available from Android platform-tools.
2. A connected device in `device` state.
3. Optional, only when building from source: JDK 21, Android SDK build-tools 34.0.0, and platform `android-34`.

The repository scripts default to device serial `0B261JEC217195`. If the connected phone has a different serial, set `SERIAL=<serial>` for `scripts/deploy.sh` and `ANDROID_SERIAL=<serial>` for raw `adb` commands. With multiple connected devices, always set the serial explicitly.

## Agent Workflow

Follow steps 1 through 7 in order. Stop and report the exact error if a required check fails.

### Step 1 - Select the device

Run:

```bash
adb devices
```

The selected device must show state `device`, not `unauthorized` or `offline`.

If more than one device is attached, pick the target serial and export it:

```bash
export ANDROID_SERIAL=<serial>
```

For repository scripts, also set:

```bash
export SERIAL=<serial>
```

If no device is listed, ask the user to connect the phone, enable USB debugging, authorize the RSA prompt, or start wireless debugging. Do not continue without a device.

### Step 2 - Run preflight checks on the phone

Run:

```bash
adb shell getprop ro.build.version.sdk
adb shell getprop ro.product.cpu.abi
adb shell getprop ro.product.cpu.abilist
adb shell pm path com.supercell.clashroyale
adb shell su -c id
```

Required results:

- API level is `26` or higher.
- `ro.product.cpu.abilist` contains at least one supported ABI: `arm64-v8a`, `armeabi-v7a`, `x86_64`, or `x86`.
- `pm path com.supercell.clashroyale` prints an APK path.
- `su -c id` prints `uid=0(root)`. If it fails, waits, or prints a permission error, unlock the phone and approve Magisk superuser access for `shell`, or grant root to the app after installation. On a fresh device, the app can request Magisk root itself on first launch.

Check the installed Clash Royale version if useful:

```bash
adb shell dumpsys package com.supercell.clashroyale | grep -E 'versionName|versionCode' | head -2
```

### Step 3 - Prepare the APK

Choose one path. Do not run both build flows unnecessarily.

Path A, from a repository checkout, is recommended because `scripts/deploy.sh` enforces the project test rule and configures permissions and Magisk automatically:

```bash
cd /home/motrax/agy/revers/hra/cr_live_tracker
export SERIAL=<serial>   # only if the phone is not 0B261JEC217195
scripts/deploy.sh --start
```

Useful variants:

```bash
scripts/deploy.sh                 # test + build + install + permissions + Magisk policy
scripts/deploy.sh --no-build      # install existing app/cr_standalone.apk
scripts/deploy.sh --start         # also open MainActivity after installing
ALLOW_DOWNGRADE=1 scripts/deploy.sh   # allow installing an older versionCode
```

Path B, if an APK is already available or the repository is not available, follow Steps 4 through 6 manually.

If building manually from the checkout:

```bash
cd /home/motrax/agy/revers/hra/cr_live_tracker
scripts/test.sh
scripts/build.sh
```

`scripts/test.sh` must exit with code `0` and zero failures. `scripts/build.sh` also runs the tests automatically and must exit with code `0`.

Use `app/cr_standalone.apk`. It is the single universal APK: it contains helper sets for all four ABIs and the app selects the matching set at runtime from the phone's `ro.product.cpu.abilist`.

### Step 4 - Install the APK manually

Skip this step if `scripts/deploy.sh` already completed successfully.

Install the universal APK:

```bash
adb install -r app/cr_standalone.apk
```

If Android reports `INSTALL_FAILED_UPDATE_INCOMPATIBLE`, the existing installation has a different signing key. Uninstall it, accept that app preferences will be cleared, and install again:

```bash
adb uninstall com.crtracker.standalone
adb install app/cr_standalone.apk
```

If Android reports `INSTALL_FAILED_VERSION_DOWNGRADE`, install with downgrade allowed:

```bash
adb install -r -d app/cr_standalone.apk
```

### Step 5 - Grant overlay and root permissions manually

Skip this step if `scripts/deploy.sh` already completed successfully.

Grant and verify the overlay permission:

```bash
adb shell appops set com.crtracker.standalone SYSTEM_ALERT_WINDOW allow
adb shell appops get com.crtracker.standalone SYSTEM_ALERT_WINDOW
```

The app can also self-grant this permission through root on first launch. If root is denied, the user can enable it in Android Settings > Apps > CR Tracker > Display over other apps.

Grant a permanent Magisk allow policy from a root ADB shell:

```bash
UID_APP=$(adb shell "dumpsys package com.crtracker.standalone | grep -m1 'userId=' | cut -d= -f2" | tr -d '[:space:]')
adb shell "su -c 'magisk --sqlite \"INSERT OR REPLACE INTO policies (uid,policy,until,logging,notification) VALUES ($UID_APP,2,0,1,1);\"'"
```

In the Magisk policy row, `policy=2` means allow and `until=0` means permanently. Verify the policy and root access:

```bash
adb shell "su -c 'magisk --sqlite \"SELECT * FROM policies;\"'"
adb shell "su -c id"
```

Alternatively, launch the app and approve the Magisk prompt on the phone by choosing **Forever**.

### Step 6 - Start the app

```bash
adb shell am start -n com.crtracker.standalone/.MainActivity
```

Opening the app starts its foreground tracker service automatically. If the app UI shows `START TRACKER` and the service did not start automatically, the user must tap it in the app UI. The service can work while Clash Royale is in the main menu; a battle does not need to be active for startup verification.

### Step 7 - Verify the installation

Run:

```bash
adb shell dumpsys package com.crtracker.standalone | grep -E 'versionName|versionCode' | head -3
adb shell appops get com.crtracker.standalone SYSTEM_ALERT_WINDOW
adb shell pidof com.crtracker.standalone
adb shell "su -c 'ls -l /data/local/tmp/crt_capture /data/local/tmp/crt_crpeek /data/local/tmp/crt_crunits'"
adb logcat -d -s CRTracker:* | tail -30
```

Success criteria:

- The installed version is `1.0.3` and versionCode is `103`.
- The overlay app-op is `allow`.
- The app process is running and `pidof` prints a PID.
- Helper binaries exist in `/data/local/tmp` after the service starts.
- Logs contain `service onCreate`, `root check: code=0` with `uid=0(root)`, `using helper ABI: <abi>`, and `snapshot ok`.
- Once Clash Royale is open, the service reports the game PID and `libg` base address.

Expected healthy log sequence once Clash Royale is open:

```text
service onCreate
root check: code=0 ... uid=0(root)
using helper ABI: <abi>
game pid=<pid> libg base=0x... vtable=0x...
snapshot ok @ ...
```

During a battle, healthy logs additionally show:

```text
UdpConnectionInfo decrypt OK, startBattle
battle started: ...
units helper started: pid=... healthVt=...
```

The app status reads `Waiting for battle start...` after keys are loaded and `Battle running` during an active match.

## First-Run Behavior

After the first successful root check, the app copies the helper binaries for the device's CPU ABI from the APK to `/data/local/tmp`:

- `/data/local/tmp/crt_capture` captures IPv4 TCP/UDP port 9339 traffic using `AF_PACKET` and a kernel BPF filter. No external `tcpdump` is used.
- `/data/local/tmp/crt_crpeek` performs a read-only memory snapshot of Clash Royale encryption state.
- `/data/local/tmp/crt_crunits` scans live unit HP only while a battle is active.

The service waits for `com.supercell.clashroyale`, finds `libg.so`, and loads keys. Start the tracker before beginning a battle. If a battle is already running, wait for the next match so `UdpConnectionInfo` can be captured and decrypted.

The overlay appears during a battle and shows opponent elixir, opponent deck/hand, card placement ghosts, and live unit HP labels in one touch-through window. If Clash Royale restarts, the service reconnects automatically. After a phone reboot or APK update, the service auto-starts if it was running before and root is permanently allowed. Stop it with `STOP TRACKER` in the app or the notification action.

## Common Failures and Fixes

- `adb: no devices/emulators found`
  Enable USB debugging, reconnect the cable, authorize the RSA prompt on the phone, or connect wireless ADB.

- Device state is `unauthorized`
  Unlock the phone and accept the "Allow USB debugging" prompt.

- `INSTALL_FAILED_UPDATE_INCOMPATIBLE`
  The existing app was signed with a different key. Run `adb uninstall com.crtracker.standalone`, then install again.

- `INSTALL_FAILED_VERSION_DOWNGRADE`
  Run `adb install -r -d app/cr_standalone.apk` or `ALLOW_DOWNGRADE=1 scripts/deploy.sh`.

- Root check fails or `su` is denied
  Open Magisk and grant superuser access to CR Tracker or `shell`, verify with `adb shell su -c id`, and check the Magisk policy row for the app UID.

- Overlay is missing or permission is denied
  Run `adb shell appops set com.crtracker.standalone SYSTEM_ALERT_WINDOW allow`, or enable "Display over other apps" manually in Android Settings.

- `Unsupported device: no bundled helpers for CPU ABIs ...`
  The phone uses a CPU ABI that is not bundled. Install the universal `app/cr_standalone.apk`; if the error persists, the phone's CPU ABI is unsupported.

- Status hangs at `Loading encryption keys...`
  Clash Royale is still loading, closed, or background-frozen. Open Clash Royale to the main menu and wait, or restart the game. The service retries automatically.

- Overlay does not appear during a battle
  Start the tracker before the battle begins. If the service attached mid-battle, start the next match. Check `adb logcat -d -s CRTracker:*`.

- No cards or elixir after a game update
  Memory offsets are tied to the game version. A major game update may require an updated app build.

- App stops after reboot
  Ensure the tracker was running before rebooting and Magisk root permission is permanent, then open the app or service again.

## Uninstall and Cleanup

```bash
adb shell am force-stop com.crtracker.standalone
adb uninstall com.crtracker.standalone
adb shell "su -c 'rm -f /data/local/tmp/crt_capture /data/local/tmp/crt_crpeek /data/local/tmp/crt_crunits /data/local/tmp/crt_units.pid /data/local/tmp/crt_standalone_tcpdump.pid'"
```

The cleanup command is optional. Removing the app does not remove helper binaries and PID files left in `/data/local/tmp`.

Root is needed only for packet capture, read-only memory inspection, and automatic overlay permission handling. The app is a passive read-only overlay and does not modify Clash Royale.
