#!/bin/bash
# build-apk.sh [NAME=VALUE ...]: the development APK, built and installed on the phone (adb on port 5038)
R=$(cd $(dirname $0)/..; pwd); export ANDROID_ADB_SERVER_PORT=${ANDROID_ADB_SERVER_PORT:-5038}; cd $R/nativ; mkdir -p ../apk/dev ../work; e=(); for v in "$@"; do e+=(--env "$v"); done
JOBS=${JOBS:-2} ../tools/lim.sh ./vitarecomp export-apk PCSE00769 ../apk/dev/SuperMeatBoy-dev.apk --abi arm64 --data own "${e[@]}" > ../work/export.log 2>&1 || { grep -m5 -A3 error ../work/export.log || tail -5 ../work/export.log; exit 1; }
adb install -r ../apk/dev/SuperMeatBoy-dev.apk | tail -1
