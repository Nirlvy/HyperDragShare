package com.leaf.hyperdragshare.codex

import android.content.Context
import android.os.SystemClock
import android.util.DisplayMetrics
import android.view.MotionEvent
import android.view.WindowManager
import java.io.BufferedReader
import java.io.FileInputStream
import java.io.IOException
import java.io.InputStream
import java.io.InputStreamReader
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.Locale
import java.util.regex.Pattern

internal class RootTouchSource(private val context: Context, private val listener: Listener) {
    fun interface Listener {
        fun onPointerEvent(action: Int, x: Float, y: Float, eventTime: Long)
    }

    private val parser: EvdevTouchParser = EvdevTouchParser(this::onRawFrame)

    @Volatile
    private var running = false

    @Volatile
    private var ready = false

    @Volatile
    private var process: Process? = null

    @Volatile
    private var inputStream: InputStream? = null
    private var thread: Thread? = null

    private var rawMaxX = 0
    private var rawMaxY = 0
    @Volatile private var receivedDown = false
    private var discoveredDevices = ""
    private var rawFrameCount = 0L
    private var decodedInGesture = 0
    private var lastRotation = -1

    @Synchronized
    fun start() {
        if (thread != null) {
            return
        }
        ready = false
        running = true
        receivedDown = false
        discoveredDevices = ""
        rawFrameCount = 0L
        decodedInGesture = 0
        DragShareLog.d(TAG, "root input start requested")
        val started = Thread({ runLoop() }, "drag-share-root-input")
        started.isDaemon = true
        thread = started
        started.start()
    }

    @Synchronized
    fun stop() {
        if (!running) return
        running = false
        ready = false
        thread?.interrupt()
        // A Process pipe can hold its lock in read() until the writer dies. Never wait
        // on that lock in screen-off, unbind or retry callbacks on the main thread.
        val oldProcess = process
        val oldInput = inputStream
        process = null
        inputStream = null
        if (oldProcess != null || oldInput != null) {
            Thread({ release(oldProcess, oldInput) }, "drag-share-input-close").apply {
                isDaemon = true
                start()
            }
        }
    }

    fun isReady(): Boolean = ready
    fun hasReceivedDown(): Boolean = ready && receivedDown

    fun isAdoptedContact(): Boolean = parser.isAdoptedContact()

    private fun runLoop() {
        try {
            DragShareLog.d(TAG, "starting touchscreen discovery")
            val devicePath = findTouchDevice()
            if (devicePath == null) {
                log("no direct touchscreen device found")
                DragShareDiagnostics.captureInputFailure(
                    context,
                    "no touchscreen candidate",
                    discoveredDevices,
                    null,
                )
                return
            }
            if (!running) return
            val stream = openDevice(devicePath)
            synchronized(this) {
                inputStream = stream
                if (!running) return
                parser.adoptInProgressGesture()
                ready = true
            }
            val metrics = currentDisplayMetrics()
            log(
                "ready device=" + devicePath +
                    " raw=" + rawMaxX + "x" + rawMaxY +
                    " screen=" + metrics.widthPixels + "x" + metrics.heightPixels +
                    " eventSize=" + inputEventSize(),
            )
            DragShareLog.d(TAG, "starting evdev read loop path=" + devicePath)
            readEvents(stream)
        } catch (error: Throwable) {
            if (running) {
                log("input loop failed", error)
                DragShareDiagnostics.captureInputFailure(
                    context,
                    "input loop failed:" + error.javaClass.simpleName,
                    discoveredDevices,
                    null,
                )
            }
        } finally {
            if (running && !receivedDown) {
                DragShareLog.d(TAG, "input stream ended before a decoded pointer action")
                DragShareDiagnostics.captureInputFailure(
                    context,
                    "stream ended without decoded pointer action",
                    discoveredDevices,
                    null,
                )
            }
            try {
                // Only the reader touches its parser, even during teardown.
                parser.cancel()
            } finally {
                val resources = synchronized(this) {
                    running = false
                    ready = false
                    (process to inputStream).also {
                        process = null
                        inputStream = null
                        thread = null
                    }
                }
                release(resources.first, resources.second)
            }
        }
    }

    private fun findTouchDevice(): String? {
        val tried = hashSetOf<String>()
        fun validPanel(path: String): Boolean {
            if (!running || !tried.add(path)) return false
            val ranges = try {
                readCoordinateRanges(path)
            } catch (error: IOException) {
                log("touchscreen range probe failed for $path", error)
                return false
            }
            if (ranges[0] <= 0 || ranges[1] <= 0) {
                log("missing multitouch range for $path")
                return false
            }
            rawMaxX = ranges[0]
            rawMaxY = ranges[1]
            return true
        }
        var devices = ""
        try {
            FileInputStream("/proc/bus/input/devices").use { stream ->
                devices = readText(stream)
            }
        } catch (_: IOException) {
            // Some Android builds deny the read; others return an empty filtered view.
        }
        discoveredDevices = devices
        DragShareLog.d(TAG, "host /proc/bus/input/devices:\n" + devices)

        val devicePath = findTouchDevicePath(devices, ::validPanel)
        if (devicePath != null) {
            return devicePath
        }

        if (!running) return null
        log("touchscreen hidden from host process; retrying device discovery as root")
        try {
            devices = runRootTextCommand("cat /proc/bus/input/devices")
        } catch (interrupted: InterruptedException) {
            Thread.currentThread().interrupt()
            throw IOException("Interrupted while finding touchscreen", interrupted)
        }
        discoveredDevices = devices
        DragShareLog.d(TAG, "root /proc/bus/input/devices:\n" + devices)
        return findTouchDevicePath(devices, ::validPanel)
    }

    private fun readCoordinateRanges(devicePath: String): IntArray {
        val output = runRootTextCommand("getevent -lp " + devicePath)
        if (DragShareLog.isDebugEnabled()) {
            DragShareLog.d(TAG, "input capability path=$devicePath\n" + DragShareDiagnostics.capabilitiesOnly(output))
        }
        DragShareDiagnostics.captureInputInventory(
            context,
            "root input range probe " + devicePath,
            discoveredDevices,
            output,
        )
        return intArrayOf(parseMaximum(MAX_X, output), parseMaximum(MAX_Y, output))
    }

    private fun parseMaximum(pattern: Pattern, value: CharSequence): Int {
        val matcher = pattern.matcher(value)
        if (!matcher.find()) {
            return -1
        }
        val maximum = matcher.group(1)
        return maximum?.toIntOrNull() ?: -1
    }

    private fun openDevice(devicePath: String): InputStream {
        try {
            val stream = FileInputStream(devicePath)
            DragShareLog.d(TAG, "opened input device directly path=" + devicePath)
            return stream
        } catch (directFailure: IOException) {
            DragShareLog.d(
                TAG,
                "direct input open failed path=" + devicePath +
                    " error=" + directFailure.javaClass.simpleName +
                    ':' + directFailure.message +
                    "; retrying through root",
            )
            val rootProcess = ProcessBuilder("su", "-c", "exec cat " + devicePath).start()
            trackProcess(rootProcess)
            DragShareLog.d(TAG, "opened input device through root cat path=" + devicePath)
            return rootProcess.inputStream
        }
    }

    private fun readEvents(stream: InputStream) {
        val eventSize = inputEventSize()
        val event = ByteArray(eventSize)
        while (running && readFully(stream, event)) {
            val buffer = ByteBuffer.wrap(event).order(ByteOrder.LITTLE_ENDIAN)
            if (eventSize == 24) {
                buffer.position(16)
            } else {
                buffer.position(8)
            }
            val type = buffer.short.toInt() and 0xffff
            val code = buffer.short.toInt() and 0xffff
            val value = buffer.int
            consumeEvent(type, code, value)
        }
    }

    private fun inputEventSize(): Int = if (android.os.Process.is64Bit()) 24 else 16

    private fun readFully(stream: InputStream, buffer: ByteArray): Boolean {
        var offset = 0
        while (running && offset < buffer.size) {
            val count = stream.read(buffer, offset, buffer.size - offset)
            if (count < 0) {
                return false
            }
            offset += count
        }
        return offset == buffer.size
    }

    private fun consumeEvent(type: Int, code: Int, value: Int) {
        if (DragShareLog.isDebugEnabled() && rawFrameCount < RAW_TRACE_FRAMES) {
            // A single decoded frame proves the axis layout; after that the trace only repeats.
            DragShareLog.d(
                TAG,
                "raw evdev event type=" + type + " code=" + code,
            )
            if (type == EvdevTouchParser.EV_SYN && code == EvdevTouchParser.SYN_REPORT) {
                rawFrameCount++
            }
        }
        parser.consume(type, code, value)
    }

    private fun onRawFrame(action: Int, rawX: Float, rawY: Float) {
        if (!running || rawMaxX <= 0 || rawMaxY <= 0) {
            return
        }
        val screenPoint = toScreenCoordinates(rawX, rawY)
        if (action == MotionEvent.ACTION_DOWN) {
            decodedInGesture = 0
        }
        decodedInGesture++
        if (action != MotionEvent.ACTION_MOVE) {
            DragShareLog.d(
                TAG,
                "decoded " + MotionEvent.actionToString(action) +
                    " frames=" + decodedInGesture +
                    " rotation=" + lastRotation,
            )
        }
        emit(action, screenPoint[0], screenPoint[1])
    }

    private fun emit(action: Int, x: Float, y: Float) {
        if (action == MotionEvent.ACTION_DOWN && !receivedDown) {
            receivedDown = true
            log("first event action=" + MotionEvent.actionToString(action))
        }
        listener.onPointerEvent(action, x, y, SystemClock.uptimeMillis())
    }

    private fun toScreenCoordinates(rawX: Float, rawY: Float): FloatArray {
        val windowManager = context.getSystemService(Context.WINDOW_SERVICE) as WindowManager
        val metrics = currentDisplayMetrics()
        val rotation = windowManager.defaultDisplay.rotation
        lastRotation = rotation
        return GestureMath.mapRawPoint(
            rawX,
            rawY,
            rawMaxX,
            rawMaxY,
            metrics.widthPixels,
            metrics.heightPixels,
            rotation,
        )
    }

    private fun currentDisplayMetrics(): DisplayMetrics {
        val windowManager = context.getSystemService(Context.WINDOW_SERVICE) as WindowManager
        val metrics = DisplayMetrics()
        windowManager.defaultDisplay.getRealMetrics(metrics)
        return metrics
    }

    private fun trackProcess(child: Process) {
        synchronized(this) {
            if (running) {
                process = child
                return
            }
        }
        child.destroy()
        throw IOException("Reader stopped")
    }

    private fun runRootTextCommand(command: String): String {
        if (!running) throw IOException("Reader stopped")
        val child = ProcessBuilder("su", "-c", command).redirectErrorStream(true).start()
        trackProcess(child)
        return try {
            val output = child.inputStream.use(::readText)
            val exitCode = child.waitFor()
            if (exitCode != 0) throw IOException("Command failed ($exitCode): $output")
            output
        } finally {
            val owned = synchronized(this) {
                (process === child).also { if (it) process = null }
            }
            if (owned) child.destroy()
        }
    }

    private fun readText(stream: InputStream): String {
        val output = StringBuilder()
        BufferedReader(InputStreamReader(stream)).use { reader ->
            var line = reader.readLine()
            while (line != null) {
                output.append(line).append('\n')
                line = reader.readLine()
            }
        }
        return output.toString()
    }

    private fun release(child: Process?, stream: InputStream?) {
        runCatching { child?.destroy() }
        runCatching { stream?.close() }
    }

    companion object {
        private const val TAG = "DragShare/RootInput"
        private const val RAW_TRACE_FRAMES = 2L
        private val EVENT_HANDLER: Pattern = Pattern.compile("\\b(event\\d+)\\b")
        private val MAX_X: Pattern = Pattern.compile("ABS_MT_POSITION_X\\s*:.*?max\\s+(\\d+)")
        private val MAX_Y: Pattern = Pattern.compile("ABS_MT_POSITION_Y\\s*:.*?max\\s+(\\d+)")

        fun findTouchDevicePath(
            devices: CharSequence?,
            hasRanges: (String) -> Boolean = { true },
        ): String? {
            val direct = mutableListOf<String>()
            val named = mutableListOf<String>()
            for (block in devices.toString().split(Regex("(?:\\r?\\n){2,}"))) {
                val event = eventFromBlock(block) ?: continue
                val props = block.substringAfter("B: PROP=", "").substringBefore('\n').trim()
                    .substringAfterLast(' ').toLongOrNull(16) ?: 0L
                val name = block.substringAfter("N: Name=", "").substringBefore('\n').lowercase(Locale.ROOT)
                val path = "/dev/input/$event"
                when {
                    props and 2L != 0L || block.contains("INPUT_PROP_DIRECT") -> direct.add(path)
                    props and 1L == 0L && "touch" in name &&
                        "touchpad" !in name && "touch pad" !in name -> named.add(path)
                }
            }
            return (direct + named).firstOrNull(hasRanges)
        }

        private fun eventFromBlock(block: String): String? {
            // /proc prints the ABS bitmap as one 64-bit word or two 32-bit words.
            val words = block.substringAfter("B: ABS=", "").substringBefore('\n').trim().split(Regex("\\s+"))
            val axes = when (words.size) {
                1 -> words[0].toULongOrNull(16)?.toLong()
                2 -> words[0].toLongOrNull(16)?.shl(32)
                else -> null
            } ?: return null
            val positions = (1L shl EvdevTouchParser.ABS_MT_POSITION_X) or
                (1L shl EvdevTouchParser.ABS_MT_POSITION_Y)
            if (axes and positions != positions) return null
            for (line in block.split("\n")) {
                if (!line.startsWith("H: Handlers=")) {
                    continue
                }
                val matcher = EVENT_HANDLER.matcher(line)
                if (matcher.find()) {
                    return matcher.group(1)
                }
            }
            return null
        }

        private fun log(message: String) {
            DragShareLog.i(TAG, message)
        }

        private fun log(message: String, error: Throwable?) {
            DragShareLog.w(TAG, message, error)
        }
    }
}
