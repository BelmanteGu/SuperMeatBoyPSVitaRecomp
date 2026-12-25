#!/bin/bash
# lim.sh <command...>: runs a heavy command with at most 3 GB of memory (LIM_MEM), no swap, 2.5 processors and low priority, so that a
# build cannot take the computer down
exec systemd-run --user --scope --slice=ray.slice -q -p MemoryMax=${LIM_MEM:-3G} -p MemorySwapMax=0 -p CPUQuota=250% nice -n 15 ionice -c3 "$@"
