@file:JvmName("Main")

package dev.slimevr.testing

import com.pi4j.Pi4J
import com.pi4j.context.Context
import com.pi4j.io.i2c.I2CConfigBuilder
import com.pi4j.io.i2c.I2CProvider
import com.pi4j.io.spi.SpiProvider
import dev.slimevr.database.RemoteTestingDatabase
import dev.slimevr.hardware.Switchboard
import dev.slimevr.hardware.SwitchboardStage5
import dev.slimevr.hardware.SwitchboardStage6
import dev.slimevr.logger.LogManager
import dev.slimevr.testing.stage1.MainPanelTestingSuite
import dev.slimevr.testing.stage2.Stage2TestingSuite
import dev.slimevr.testing.stage3.Stage3Updater
import dev.slimevr.testing.stage4.ExtensionsPanelTestingSuite
import dev.slimevr.testing.stage5.ButterflyTrackerPanelTestingSuite
import dev.slimevr.testing.stage5.CalibrateADC
import dev.slimevr.testing.stage6.ButterflyDonglePanelTestingSuite
import dev.slimevr.testing.stage7.ButterflyChargerTestingSuite
import dev.slimevr.ui.stage1.TesterUI
import dev.slimevr.ui.stage2.Stage2UI
import dev.slimevr.ui.stage3.Stage3UpdaterUI
import dev.slimevr.ui.stage4.ExtensionsUpdaterUI
import dev.slimevr.ui.stage5.TesterButterflyTrackerUI
import dev.slimevr.ui.stage6.TesterButterflyDongleUI
import dev.slimevr.ui.stage7.TesterButterflyChargerUI
import java.io.File
import java.lang.Thread.sleep
import java.util.logging.Level
import java.util.logging.Logger
import kotlin.system.exitProcess

var pi4j: Context? = null

fun main(args: Array<String>) {
    LogManager.initialize(File(""))
    Thread.setDefaultUncaughtExceptionHandler { t, e ->
        try {
            LogManager.global.log(Level.SEVERE, "Unhandled exception in ${t.name}", e)
        } catch (everythingDead: Throwable) {
            LogManager.exceptionsLogger.log(Level.SEVERE, "Error displaying unhanded exception", e)
            sleep(10000)
            exitProcess(-1)
        }
    }

    // Try adding program arguments via Run/Debug configuration.
    // Learn more about running applications: https://www.jetbrains.com/help/idea/running-applications.html.
    println("Program arguments: ${args.joinToString()}")

    val globalLogger = Logger.getLogger("")
    var dbAccessLogger = globalLogger
    val statusLogger = Logger.getLogger("status")
    val database: RemoteTestingDatabase by lazy {
        RemoteTestingDatabase(
            System.getenv("TESTER_RPC_URL"),
            System.getenv("TESTER_RPC_PASSWORD"),
            System.getenv("TESTER_NAME") ?: "slime-tester-1",
            System.getenv("TESTER_REPORT_TYPE"),
            dbAccessLogger
        )
    }

    val stage = System.getenv("TESTER_STAGE")?.toInt()
    if (stage == 2) {
        val testerUI = Stage2UI(globalLogger, statusLogger)
        sleep(500)
        val suite = Stage2TestingSuite(listOf(database), testerUI, globalLogger, statusLogger)
        suite.start()
    } else if(stage == 3) {
        val deviceLoggers = arrayOfNulls<Logger>(12)
        for (i in 1..deviceLoggers.size)
            deviceLoggers[i - 1] = Logger.getLogger("device-{$i}")
        val testerUI = Stage3UpdaterUI(globalLogger, deviceLoggers)
        sleep(500)
        val suite = Stage3Updater(
            listOf(database),
            testerUI,
            globalLogger,
            deviceLoggers,
            System.getenv("UPDATER_WIFI_SSID"),
            System.getenv("UPDATER_WIFI_PASS")
        )
        suite.start()
    } else if(stage == 4) {
        val devices = 20
        val deviceLoggers = arrayOfNulls<Logger>(devices)
        for (i in 1..deviceLoggers.size)
            deviceLoggers[i - 1] = Logger.getLogger("device-{$i}")
        val testerUI = ExtensionsUpdaterUI(globalLogger, deviceLoggers)
        sleep(500)
        val suite = ExtensionsPanelTestingSuite(listOf(database), testerUI, devices, globalLogger, deviceLoggers)
        suite.start()
    } else if (stage == 5) {
        pi4j = Pi4J.newAutoContext()
        val i2CProvider: I2CProvider = pi4j!!.provider("pigpio-i2c")
        val switchboard = SwitchboardStage5(pi4j!!, i2CProvider)
        val testerUi = TesterButterflyTrackerUI(globalLogger, statusLogger)
        val suite =
            ButterflyTrackerPanelTestingSuite(switchboard, listOf(database), testerUi, 20, globalLogger, statusLogger)
        suite.start()
        testerUi.registerTestingSuite(suite)
    } else if(stage == 555) {
        pi4j = Pi4J.newAutoContext()
        val i2CProvider: I2CProvider = pi4j!!.provider("pigpio-i2c")
        val switchboard = SwitchboardStage5(pi4j!!, i2CProvider)
        val cal = CalibrateADC(switchboard, LogManager.global)
        cal.calibrate()
        destroy()
    } else if (stage == 6) {
        pi4j = Pi4J.newAutoContext()
        val i2CProvider: I2CProvider = pi4j!!.provider("pigpio-i2c")
        val spiProvider: SpiProvider = pi4j!!.provider("pigpio-spi")
        val switchboard = SwitchboardStage6(pi4j!!, i2CProvider, spiProvider)
        val loggers = arrayOfNulls<Logger>(20)
        for (i in 1..loggers.size)
            loggers[i - 1] = Logger.getLogger("device-{$i}")
        val deviceLoggers: Array<Logger> = loggers.map { it!! }.toTypedArray()
        val uiGlobalLogger = Logger.getLogger("ui-log")
        uiGlobalLogger.parent = globalLogger
        dbAccessLogger = uiGlobalLogger
        val testerUi =
            TesterButterflyDongleUI(uiGlobalLogger, deviceLoggers)
        val suite =
            ButterflyDonglePanelTestingSuite(switchboard, listOf(database), testerUi, deviceLoggers, uiGlobalLogger)
        suite.start()
        testerUi.registerTestingSuite(suite)
    } else if (stage == 7) {
        pi4j = Pi4J.newAutoContext()
        val loggers = arrayOfNulls<Logger>(12)
        for (i in 1..loggers.size)
            loggers[i - 1] = Logger.getLogger("device-{$i}")
        val deviceLoggers: Array<Logger> = loggers.map { it!! }.toTypedArray()
        val uiGlobalLogger = Logger.getLogger("ui-log")
        uiGlobalLogger.parent = globalLogger
        dbAccessLogger = uiGlobalLogger
        val testerUi =
            TesterButterflyChargerUI(uiGlobalLogger, deviceLoggers)
        val suite =
            ButterflyChargerTestingSuite(listOf(database), testerUi, deviceLoggers, uiGlobalLogger)
        suite.start()
        testerUi.registerTestingSuite(suite)
    } else {
        pi4j = Pi4J.newAutoContext()
        val i2CProvider: I2CProvider = pi4j!!.provider("linuxfs-i2c")
        val switchboard = Switchboard(pi4j!!, i2CProvider)
        val testerUi = TesterUI(globalLogger, statusLogger)
        val suite =
            MainPanelTestingSuite(switchboard, listOf(database), testerUi, 20, globalLogger, statusLogger)
        suite.start()
        testerUi.registerTestingSuite(suite)
    }
}

fun destroy() {
    pi4j?.shutdown()
    sleep(200)
    exitProcess(0)
}
