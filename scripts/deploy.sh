#!/usr/bin/env bash
# Builds and deploys the standalone application to the phone.
# Automatically: build → install/update → overlay permission → Magisk root policy →
# (optional --start) launch the application.
set -euo pipefail
SCRIPT_DIR="$(cd "$(dirname "$0")" && pwd)"
APP_DIR="$(cd "$SCRIPT_DIR/../app" && pwd)"

SERIAL="${SERIAL:-0B261JEC217195}"
PKG="com.crtracker.standalone"
APK="$APP_DIR/cr_standalone.apk"
START=0
BUILD=1
for arg in "$@"; do
    case "$arg" in
        --no-build) BUILD=0 ;;
        --start) START=1 ;;
        *) echo "Unknown option: $arg (use --no-build, --start)"; exit 2 ;;
    esac
done

# Project rule: always pass tests before installing/deploying.
"$SCRIPT_DIR/test.sh"
if [ "$BUILD" = "1" ]; then
    "$SCRIPT_DIR/build.sh"
fi

ADB=(adb -s "$SERIAL")
INSTALL_ARGS=(-r)
if [ "${ALLOW_DOWNGRADE:-0}" = "1" ]; then
    INSTALL_ARGS+=(-d)
fi
"${ADB[@]}" install "${INSTALL_ARGS[@]}" "$APK"
"${ADB[@]}" shell appops set "$PKG" SYSTEM_ALERT_WINDOW allow

# The app UID can change after uninstall / clean install - always query the current one.
UID_APP=$("${ADB[@]}" shell "dumpsys package $PKG | grep -m1 'userId=' | cut -d= -f2" | tr -d '[:space:]')
if [[ "$UID_APP" =~ ^[0-9]+$ ]]; then
    # Magisk DB: on this Magisk version policy=2 means "allow" (1 = deny, 0 = ask).
    # Writing via magisk --sqlite works without opening the Magisk UI and survives app updates.
    if "${ADB[@]}" shell "su -c 'magisk --sqlite \"INSERT OR REPLACE INTO policies (uid,policy,until,logging,notification) VALUES ($UID_APP,2,0,1,1);\"'" >/dev/null 2>&1; then
        echo "[ok] Root access automatically granted for $PKG (uid $UID_APP)."
    else
        echo "[warn] Failed to write Magisk root policy automatically; grant root manually in Magisk."
    fi
else
    echo "[warn] Failed to determine the UID of $PKG."
fi

if [ "$START" = "1" ]; then
    "${ADB[@]}" shell am start -n "$PKG/.MainActivity" >/dev/null
fi

echo "[ok] Installed: $PKG (overlay permission granted)."
echo "     To start: open the CR Tracker app (or run scripts/deploy.sh --start)."
