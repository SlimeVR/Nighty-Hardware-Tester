#!/bin/bash

cd /home/rpi3/panel_tester
PROG="init;program $3 verify;reset;exit"
GDB="gdb port $4"
sudo \
	PROBE_SERIAL="$1" \
	PROBE_INTERFACE=$2 \
	openocd -d0 -f "openocd.cfg" -c "$GDB" -c "$PROG"
