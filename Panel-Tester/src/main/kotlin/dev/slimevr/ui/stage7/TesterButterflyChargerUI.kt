package dev.slimevr.ui.stage7

import com.googlecode.lanterna.TerminalSize
import com.googlecode.lanterna.TextColor
import com.googlecode.lanterna.graphics.SimpleTheme
import com.googlecode.lanterna.gui2.*
import com.googlecode.lanterna.input.KeyStroke
import com.googlecode.lanterna.screen.Screen
import com.googlecode.lanterna.screen.TerminalScreen
import com.googlecode.lanterna.terminal.DefaultTerminalFactory
import com.googlecode.lanterna.terminal.Terminal
import dev.slimevr.logger.LogManager
import dev.slimevr.testing.TestStatus
import dev.slimevr.testing.destroy
import dev.slimevr.testing.stage7.ButterflyChargerTestingSuite
import dev.slimevr.ui.*
import java.util.logging.Logger
import java.util.concurrent.atomic.AtomicBoolean

class TesterButterflyChargerUI (
    globalLogger: Logger,
    val deviceLoggers: Array<Logger>
) {
    val fullLogHandler: LabelLogHandler
    val deviceLogHandlers: Array<LabelLogHandler>
    val testedDevicesUI: Array<TestingDeviceUI>
    val window = BasicWindow()

    init {
        LogManager.removeNonFileHandlers()
        // Setup terminal and screen layers
        val terminal: Terminal = DefaultTerminalFactory().createTerminal()
        val screen: Screen = TerminalScreen(terminal)

        screen.startScreen()
        // Create window to hold the panel
        window.theme = SimpleTheme(TextColor.ANSI.WHITE_BRIGHT, TextColor.ANSI.BLACK)
        window.setHints(listOf(Window.Hint.FULL_SCREEN, Window.Hint.FIT_TERMINAL_WINDOW, Window.Hint.NO_DECORATIONS))
        window.setCloseWindowWithEscape(true)

        // Create panel to hold components

        val gridSize = deviceLoggers.size / 2
        val mainPanel = Panel()
        mainPanel.setLayoutManager(GridLayout(gridSize)
            .apply{
                horizontalSpacing = 0
                leftMarginSize = 0
                rightMarginSize = 0
            })

        val devices = arrayOfNulls<TestingDeviceUI>(12)
        val handlers = arrayOfNulls<LabelLogHandler>(12)
        val panel = arrayOf(
            11, 1, 2, 3, 4, 5,
            12, 6, 7, 8, 9, 10
        )
        for (i in panel) {
            val testerPanel = Panel()
            val statusColorPanel = EmptySpace(TestStatus.DISCONNECTED.color, TerminalSize.ONE)
            var label = "Board $i"
            when(i) {
                11 -> label = "Board D"
                12 -> label = "Hubs"
            }
            val innerStatusPanel = Panel(GridLayout(2).apply {
                horizontalSpacing = 0
                leftMarginSize = 0
                rightMarginSize = 0
            })
            val idLabel = Label(label).setSize(TerminalSize.ONE)
            testerPanel.setLayoutManager(GridLayout(1)
                .apply{
                    leftMarginSize = 0
                    rightMarginSize = 0
                })
            testerPanel.addComponent(statusColorPanel, GridLayout.createHorizontallyFilledLayoutData())
            innerStatusPanel.addComponent(idLabel, GridLayout.createHorizontallyFilledLayoutData())
            val usbLabel = Label("").setSize(TerminalSize.ONE)
            innerStatusPanel.addComponent(usbLabel, GridLayout.createHorizontallyEndAlignedLayoutData(1))
            testerPanel.addComponent(innerStatusPanel, GridLayout.createHorizontallyFilledLayoutData())

            val logLabel = SlimyLabel("")
            val deviceLogHandler = LabelLogHandler(logLabel, 20)
            deviceLogHandler.formatter = OnlyTextLogFormatter()
            deviceLoggers[i - 1].addHandler(deviceLogHandler)
            //deviceLoggers[i - 1].useParentHandlers = false
            logLabel.setPreferredSize(TerminalSize(20, 10))

            testerPanel.addComponent(logLabel,
                GridLayout.createLayoutData(GridLayout.Alignment.FILL, GridLayout.Alignment.CENTER, true, true, 1, 1)
            )

            mainPanel.addComponent(
                testerPanel.withBorder(Borders.singleLine(label)),
                GridLayout.createHorizontallyFilledLayoutData()
            )

            handlers[i - 1] = deviceLogHandler
            devices[i - 1] = TestingDeviceUI(i, testerPanel, statusColorPanel, idLabel, usbLabel, logLabel)
        }
        testedDevicesUI = devices.map { it!! }.toTypedArray()
        deviceLogHandlers = handlers.map { it!! }.toTypedArray()

        val logLabel = SlimyLabel("")
        logLabel.setPreferredSize(TerminalSize(20, 30))
        fullLogHandler = LabelLogHandler(logLabel, 100)
        fullLogHandler.formatter = LabelLogFormatter()
        globalLogger.addHandler(fullLogHandler)
        mainPanel.addComponent(
            logLabel.withBorder(Borders.singleLine("Log")),
            GridLayout.createHorizontallyFilledLayoutData(gridSize)
        )

        window.component = mainPanel
        // Create gui and start gui
        Thread {
            val gui = MultiWindowTextGUI(screen, DefaultWindowManager(), EmptySpace(TextColor.ANSI.BLACK))
            //val gui = MultiWindowTextGUI(SeparateTextGUIThread.Factory(), screen)
            //(gui.getGUIThread() as AsynchronousTextGUIThread).start()
            gui.addWindowAndWait(window)
            destroy()
        }.start()
    }

    fun registerTestingSuite(suite: ButterflyChargerTestingSuite) {
        window.addWindowListener(object: WindowListenerAdapter() {
            override fun onInput(basePane: Window?, keyStroke: KeyStroke?, deliverEvent: AtomicBoolean?) {
                if(!suite.isReady())
                    return
                val ch = keyStroke?.character
                //val lch = ch?.lowercase()?.get(0)
                when (ch) {
                    null -> {}
                    ' ' -> {
                        suite.startTest()
                    }
                }
            }
        })
    }

    fun setStatus(device: Int, status: TestStatus) {
        testedDevicesUI[device].statusColorPanel.color = status.color
        testedDevicesUI[device].statusColorPanel.invalidate()
    }

    fun setID(device: Int, id: String) {
        testedDevicesUI[device].idLabel.text = id
    }

    fun setUSB(device: Int, usb: String) {
        testedDevicesUI[device].usbLabel.text = usb
    }

    fun clear(device: Int) {
        testedDevicesUI[device].idLabel.text = ""
        testedDevicesUI[device].usbLabel.text = ""
        testedDevicesUI[device].statusColorPanel.color = TestStatus.DISCONNECTED.color
        testedDevicesUI[device].statusColorPanel.invalidate()
        testedDevicesUI[device].logLabel?.text = ""
        deviceLogHandlers[device].clear()

    }

    fun clearAll() {
        //fullLogHandler.clear()
        for (i in deviceLoggers.indices)
            clear(i)
    }
}
