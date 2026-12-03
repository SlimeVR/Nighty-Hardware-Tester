#!/bin/bash

cd ~/panel_tester
screen -m -S tester \
	sudo \
	TESTER_RPC_URL=https://board-tester.slimevr.io/api/rpc \
	TESTER_RPC_PASSWORD= \
	TESTER_REPORT_TYPE=btf-dongles-s2 \
	TESTER_NAME=butterfly-tester-3 \
	TESTER_STAGE=6 \
	TESTER_FIRMWARE_FILE=butterfly_dg1_full_0.1.0_202612032106.hex \
	TESTER_FIRMWARE_COMMIT=0.1.0 \
	java -cp "*" dev.slimevr.testing.Main 
