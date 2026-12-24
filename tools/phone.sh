#!/bin/bash
# phone.sh start [NAME=VALUE ...] | press <mask[:ms][@lx,ly]>|w<s> ... | fps [s] | shot <png> | stop     (the buttons come from a file: RECOMP_INPUT_LIVE)
export ANDROID_ADB_SERVER_PORT=${ANDROID_ADB_SERVER_PORT:-5038}; P=io.github.belmantegu.smbvita; F=/sdcard/Android/data/$P/files; c=$1; shift
case $c in
start) adb shell "am force-stop $P; rm -f $F/perflog/*.csv; echo 0 128 128 > $F/in.txt; printf '%s\n' RECOMP_PERF_LOG=1 RECOMP_GPU_FENCE_STATS=1 RECOMP_INPUT_LIVE=$F/in.txt $* > $F/env.txt; input keyevent KEYCODE_WAKEUP; am start -n $P/org.projectnativ.app.LauncherActivity" >/dev/null; sleep 4; adb shell input tap 1500 ${PLAY_Y:-404};;
press) s=""; for a; do case $a in w*) s+="sleep ${a#w};"; continue;; esac; x=${a#*@}; [ "$x" = "$a" ] && x=128,128; y=${a%@*}; m=${y%%:*}; t=${y#*:}; [ "$t" = "$y" ] && t=130
 s+="echo $m ${x/,/ } > $F/in.txt; sleep $(python3 -c "print($t/1000)"); echo 0 128 128 > $F/in.txt; sleep .3;"; done; adb shell "$s";;
fps) adb shell "head -1 $F/perflog/*.csv; grep -v '^#' $F/perflog/*.csv | tail -n ${1:-10}";;
shot) adb exec-out screencap -p > $1;;
stop) adb shell am force-stop $P;;
esac
