Butterfly Tracker Tester hardware configuration, deploy and debugging.

=== Target hardware setup ===

1. Flash OS Image to SD card
	Target hardware: RPi4b
	RPi OS: Legacy 64-bit Lite (Debian Bookworm)
	Username: rpi4
	Add ssh key

Useful commands:
	sudo raspi-config
	cat /etc/os-release
	uname -m

2. Install Java (should be same major version as JVM toolchain for embedded debugging):
	sudo apt install -y i2c-tools vim git java-common libxi6 libxrender1 libxtst6
	curl -s "https://get.sdkman.io" | bash
	source "$HOME/.sdkman/bin/sdkman-init.sh"
	sdk update
	sdk list java
	sdk install java 17.0.19-zulu
	sdk use java 17.0.19-zulu
	sudo update-alternatives --install "/usr/bin/java" "java" "/home/rpi4/.sdkman/candidates/java/17.0.19-zulu/bin/java" 1

3. Install OpenOCD + Screen:
	sudo apt-get install openocd screen
	
4. Setup terminal font:
	sudo nano /etc/default/console-setup
	
	Terminus 6x12 8x14 8x16
	Fixed 8x13 8x14 8x16
	
5. Use raspi-config to:
	Enable I2C, SPI, GPIO control
	Enable Auto-login
5.1. Reboot:
	sudo reboot
	
6. Deploy shells, configs and gradle dependency jars to `~/panel_tester`
	
7. Configure autorun with `sudo nano ~/.bashrc`, append next lines:
	cd panel_tester/
	sh run.sh
	

8. Upload Full image of Tracker FW to `~/panel_tester`.
8.1. Check the commit hash of the app image build.
It can be lookup by Serial command `info` from the flashed tracker.
Reply example:
	SlimeVR Butterfly Tracker
	SlimeVR-Tracker-nRF 0.0.1-tdma+1
	Commit: 0.0.1-1-g056219c2f686
	Build: 2026-10-05 11:16:12
	
Here is APP_BUILD_VERSION as Commit string: "0.0.1" is a tag, "-1" appends for the number of commits on top of the tag, and "056219c2f686" is a git hash.
	
8.2. FW full image can be combined by mergehex (`C:\Program Files\Nordic Semiconductor\nrf-command-line-tools\bin\mergehex.exe` on Windows).
You will need bootloader.hex and skip_image_crc_nrf52833.hex to combine with the app firmware hex.
Merge bootloader with app image and skip image CRC fix:
	mergehex.exe -m bootloader.hex zephyr.hex skip_image_crc_nrf52833.hex -o zephyr_full.hex

9. Configure run.sh (debug.sh)
	TESTER_RPC_URL - API URL
	TESTER_RPC_PASSWORD - API password
	TESTER_REPORT_TYPE - DB report type
	TESTER_NAME - hostname
	TESTER_STAGE=5 - for Butterfly Tracker test
	TESTER_FIRMWARE_FILE - hex filename
	TESTER_FIRMWARE_COMMIT - substring of an app build version including the commit hash (APP_BUILD_VERSION)

IMPORTANT: All shell scripts should be with Unix style EOL

10. Setup onboard Pico 2 probes for SWD programming.
10.1. Flash multiptobe FW through UF2 bootloader.
DFU mode be activated by pluggin the power while holding the button.
After the flashing Composite USB device should present 10 CMSIS-DAP interfaces.
10.2. Configure multiprobes in `openocd1.cfg` and `openocd2.cfg` with USB Serial numbers.
Hint: Serials are logged on run.sh startup (in the order)
	
11. Setup Testing Dongle.
11.1. Flash bootloader and Dongle FW (tag 0.0.1)
Add fake devices into paired list to prevent trackers under the test to autopair.
via Serial commands:
	add 000000000001
	add 000000000002
	add 000000000003
	add 000000000004
	add 000000000005
	add 000000000006
	add 000000000007
	add 000000000008
	add 000000000009
	add 00000000000A
11.2. Plug the Dongle into USB 2.0 port of RPi
	
=== Development and debugging ===

1. Install extensions to VSCode
	Kotlin by JetBrains
	Gradle for Java
	Kotlin Debug

2. Put files from `Panel-Tester/deploy/dot_vscode` to `Panel-Tester/.vscode`

3. Use `Upload to Remote` launch to build and deploy to the target host

4. If Gradle build failed on :compileKotlin showing compiler doesn't support JDK version
	e: java.lang.IllegalArgumentException: 25.0.4.1
Enforce JDK path in project (Panel-Tester/gradle.properties) or system-wise (C:/Users/%USERNAME%/.gradle/gradle.properties)
	org.gradle.java.home=C:/Program Files/Java/jdk-17

5. `Remote Launch and Debug` can be used to embedded debugging on the target. But it is EXTREMELY slow.
