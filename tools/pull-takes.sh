#!/bin/sh
# Copies the debug recordings from the phone into takes/ (which git ignores). They stay on the phone too.
set -e
cd "$(dirname "$0")/.."
adb=${ADB:-$HOME/Android/Sdk/platform-tools/adb}
mkdir -p takes
"$adb" exec-out run-as tuner.piano tar -C no_backup/takes -cf - . | tar -xf - -C takes
ls -l takes
