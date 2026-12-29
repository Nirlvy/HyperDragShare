package com.leaf.hyperdragshare.codex

import android.view.MotionEvent

/** Converts multi-touch evdev frames into one stable primary pointer stream. */
internal class EvdevTouchParser(private val listener: Listener) {
    fun interface Listener {
        fun onFrame(action: Int, rawX: Float, rawY: Float)
    }

    private val slotX = FloatArray(MAX_SLOTS)
    private val slotY = FloatArray(MAX_SLOTS)
    private val trackingId = IntArray(MAX_SLOTS)

    private var currentSlot = 0
    private var primarySlot = -1
    private var gestureActive = false
    private var buttonTouchSeen = false
    private var buttonTouchDown = false
    private var buttonDownEdge = false
    private var sawTrackingStart = false
    private var primaryLifted = false
    private var multiTouchDetected = false
    private var frameChanged = false
    // A driver may report BTN_TOUCH after either or both axes in the same SYN_REPORT.
    private var frameX = 0
    private var frameY = 0
    private var ignoreUntilAllPointersUp = false
    private var discardUntilReport = false
    private var waitForRelease = false
    private var waitForButton = false
    private var adoptInProgress = false
    private var lastX = Float.NaN
    private var lastY = Float.NaN

    init {
        resetSlots()
    }

    fun consume(type: Int, code: Int, value: Int) {
        if (type == EV_SYN && code == SYN_DROPPED) {
            // Input may have lost a lift or a second contact. A pipe provides no EVIOCG*
            // resync, so discard the broken report and require a new release boundary.
            val hadButton = buttonTouchSeen || waitForButton
            cancel()
            discardUntilReport = true
            waitForRelease = true
            waitForButton = hadButton
            return
        }
        if (discardUntilReport) {
            if (type == EV_SYN && code == SYN_REPORT) discardUntilReport = false
            return
        }
        if (waitForRelease) {
            if ((type == EV_KEY && code == BTN_TOUCH && value == 0) ||
                (!waitForButton && type == EV_ABS && code == ABS_MT_TRACKING_ID && value < 0)
            ) {
                waitForRelease = false
                waitForButton = false
                discardUntilReport = true
            }
            return
        }
        if (type == EV_ABS) {
            consumeAbsolute(code, value)
        } else if (type == EV_KEY && code == BTN_TOUCH) {
            buttonTouchSeen = true
            if (value != 0 && !buttonTouchDown) {
                buttonDownEdge = true
                for (slot in trackingId.indices) clearOldCoordinates(slot)
                adoptInProgress = false
            } else if (value == 0) {
                // A button-only device never sends the tracking release for our placeholder.
                for (slot in trackingId.indices) {
                    if (trackingId[slot] == ADOPTED_TRACKING_ID) trackingId[slot] = -1
                }
                adoptInProgress = false
            }
            buttonTouchDown = value != 0
            frameChanged = true
        } else if (type == EV_SYN && code == SYN_REPORT) {
            emitFrame()
        }
    }

    /**
     * Lets the next frame start a gesture from a touch that was already down when the device was
     * opened. Attaching mid gesture never sees the tracking start or the `BTN_TOUCH` edge that
     * normally begins one, so without this the whole gesture in progress would be dropped and the
     * pointer would only be followed again after the user lifted and pressed once more.
     */
    fun adoptInProgressGesture() {
        adoptInProgress = true
    }

    /** Queried synchronously by the frame callback to distinguish takeover from a new press. */
    fun isAdoptedContact(): Boolean =
        adoptInProgress && !buttonDownEdge && !sawTrackingStart &&
            primarySlot >= 0 && trackingId[primarySlot] == ADOPTED_TRACKING_ID

    fun cancel() {
        if (gestureActive && lastX.isFinite() && lastY.isFinite()) {
            listener.onFrame(MotionEvent.ACTION_CANCEL, lastX, lastY)
        }
        resetGesture()
        ignoreUntilAllPointersUp = false
        discardUntilReport = false
        waitForRelease = false
        waitForButton = false
        adoptInProgress = false
        resetSlots()
    }

    private fun consumeAbsolute(code: Int, value: Int) {
        if (code == ABS_MT_SLOT) {
            currentSlot = Math.max(0, Math.min(MAX_SLOTS - 1, value))
            return
        }
        if (code == ABS_MT_TRACKING_ID) {
            if (value < 0) {
                if (currentSlot == primarySlot) {
                    // Keep the last axes of this contact before its slot is cleared or reused.
                    if (gestureActive && !primaryLifted && hasCoordinates(primarySlot)) setLast(primarySlot)
                    primaryLifted = true
                }
                if (!gestureActive && trackingId[currentSlot] >= 0) {
                    // A partial press cannot finish assembling after the actual finger lifted.
                    buttonDownEdge = false
                    if (buttonTouchDown) ignoreUntilAllPointersUp = true
                }
                adoptInProgress = false
                trackingId[currentSlot] = -1
                slotX[currentSlot] = Float.NaN
                slotY[currentSlot] = Float.NaN
                val keep = (1 shl currentSlot).inv()
                frameX = frameX and keep
                frameY = frameY and keep
            } else {
                val previous = trackingId[currentSlot]
                if (gestureActive && (currentSlot != primarySlot || primaryLifted ||
                        (previous != ADOPTED_TRACKING_ID && previous != value))
                ) {
                    multiTouchDetected = true
                }
                if (previous < 0) {
                    clearOldCoordinates(currentSlot)
                } else if (previous != value && previous != ADOPTED_TRACKING_ID) {
                    slotX[currentSlot] = Float.NaN
                    slotY[currentSlot] = Float.NaN
                }
                trackingId[currentSlot] = value
                sawTrackingStart = true
                adoptInProgress = false
            }
            frameChanged = true
            return
        }
        if (code == ABS_MT_POSITION_X) {
            frameX = frameX or (1 shl currentSlot)
            slotX[currentSlot] = value.toFloat()
            frameChanged = true
        } else if (code == ABS_MT_POSITION_Y) {
            frameY = frameY or (1 shl currentSlot)
            slotY[currentSlot] = value.toFloat()
            frameChanged = true
        }
    }

    private fun emitFrame() {
        if (!frameChanged) {
            return
        }
        val trackedCount = trackedPointerCount()
        if (ignoreUntilAllPointersUp) {
            if (trackedCount == 0 && (!buttonTouchSeen || !buttonTouchDown)) {
                ignoreUntilAllPointersUp = false
                clearGestureSignals()
            }
            finishFrame()
            return
        }

        if (!gestureActive && buttonTouchSeen && !buttonTouchDown) {
            // A button release also closes a partial contact that never provided both axes.
            clearGestureSignals()
            adoptInProgress = false
            finishFrame()
            return
        }
        var candidate = firstTrackedSlotWithCoordinates()
        if (candidate < 0 && buttonTouchSeen && buttonTouchDown) {
            candidate = firstSlotWithCoordinates()
        }
        // A touch that was already down reports no tracking id and no button edge of its own, so
        // a bare coordinate pair is the only evidence it exists. A released button rules it out.
        val adopting = !gestureActive && adoptInProgress && candidate < 0 && trackedCount == 0 &&
            !(buttonTouchSeen && !buttonTouchDown)
        if (adopting) {
            candidate = firstSlotWithCoordinates()
        }

        if (!gestureActive) {
            if (trackedCount > 1) {
                ignoreUntilAllPointersUp = true
            } else if (candidate >= 0 && (sawTrackingStart || buttonDownEdge || adopting)) {
                if (trackingId[candidate] < 0) {
                    // The real tracking id was reported before the device was opened, so a
                    // placeholder keeps the lift and second finger checks below working until the
                    // kernel reports -1 for this slot.
                    trackingId[candidate] = ADOPTED_TRACKING_ID
                }
                primarySlot = candidate
                gestureActive = true
                setLast(candidate)
                listener.onFrame(MotionEvent.ACTION_DOWN, lastX, lastY)
            }
            finishFrame()
            return
        }

        if (trackedCount > 1 || multiTouchDetected) {
            emitCancelAndIgnore()
            finishFrame()
            return
        }

        val primaryTracked = primarySlot >= 0 && trackingId[primarySlot] >= 0
        val buttonReleased = buttonTouchSeen && !buttonTouchDown
        if (!primaryTracked || primaryLifted || buttonReleased) {
            // A BTN_TOUCH release can share a report with the last position. Never add a MOVE.
            if (primaryTracked && !primaryLifted && hasCoordinates(primarySlot)) setLast(primarySlot)
            emitUp()
            if (trackedCount > 0 || (buttonTouchSeen && buttonTouchDown)) {
                ignoreUntilAllPointersUp = true
            }
            finishFrame()
            return
        }

        if (hasCoordinates(primarySlot)) {
            val nextX = slotX[primarySlot]
            val nextY = slotY[primarySlot]
            if (nextX != lastX || nextY != lastY) {
                lastX = nextX
                lastY = nextY
                listener.onFrame(MotionEvent.ACTION_MOVE, lastX, lastY)
            }
        }
        finishFrame()
    }

    private fun emitUp() {
        if (gestureActive && lastX.isFinite() && lastY.isFinite()) {
            listener.onFrame(MotionEvent.ACTION_UP, lastX, lastY)
        }
        resetGesture()
    }

    private fun emitCancelAndIgnore() {
        if (gestureActive && lastX.isFinite() && lastY.isFinite()) {
            listener.onFrame(MotionEvent.ACTION_CANCEL, lastX, lastY)
        }
        resetGesture()
        ignoreUntilAllPointersUp = true
    }

    private fun setLast(slot: Int) {
        lastX = slotX[slot]
        lastY = slotY[slot]
    }

    private fun trackedPointerCount(): Int {
        var count = 0
        for (id in trackingId) {
            if (id >= 0) {
                count++
            }
        }
        return count
    }

    private fun firstTrackedSlotWithCoordinates(): Int {
        for (index in 0 until MAX_SLOTS) {
            if (trackingId[index] >= 0 && hasCoordinates(index)) {
                return index
            }
        }
        return -1
    }

    private fun firstSlotWithCoordinates(): Int {
        for (index in 0 until MAX_SLOTS) {
            if (hasCoordinates(index)) {
                return index
            }
        }
        return -1
    }

    private fun hasCoordinates(slot: Int): Boolean =
        slot >= 0 && slot < MAX_SLOTS && slotX[slot].isFinite() && slotY[slot].isFinite()

    private fun finishFrame() {
        if (gestureActive) {
            // Once a gesture is being tracked the parser is in step with the kernel again.
            adoptInProgress = false
        }
        frameChanged = false
        frameX = 0
        frameY = 0
        primaryLifted = false
        multiTouchDetected = false
        // Keep a real start until its coordinates arrive, but never beyond release.
        if (gestureActive || ignoreUntilAllPointersUp || !buttonTouchDown) buttonDownEdge = false
        if (gestureActive || ignoreUntilAllPointersUp || trackedPointerCount() == 0) sawTrackingStart = false
    }

    private fun clearGestureSignals() {
        sawTrackingStart = false
        buttonDownEdge = false
        primaryLifted = false
        multiTouchDetected = false
    }

    private fun resetGesture() {
        gestureActive = false
        primarySlot = -1
        primaryLifted = false
        lastX = Float.NaN
        lastY = Float.NaN
    }

    private fun clearOldCoordinates(slot: Int) {
        val bit = 1 shl slot
        if (frameX and bit == 0) slotX[slot] = Float.NaN
        if (frameY and bit == 0) slotY[slot] = Float.NaN
    }

    private fun resetSlots() {
        for (index in 0 until MAX_SLOTS) {
            trackingId[index] = -1
            slotX[index] = Float.NaN
            slotY[index] = Float.NaN
        }
        currentSlot = 0
        buttonTouchSeen = false
        buttonTouchDown = false
        frameChanged = false
        frameX = 0
        frameY = 0
        clearGestureSignals()
    }

    companion object {
        const val EV_SYN = 0
        const val EV_KEY = 1
        const val EV_ABS = 3
        const val SYN_REPORT = 0
        const val SYN_DROPPED = 3
        const val BTN_TOUCH = 330
        const val ABS_MT_SLOT = 47
        const val ABS_MT_POSITION_X = 53
        const val ABS_MT_POSITION_Y = 54
        const val ABS_MT_TRACKING_ID = 57

        private const val MAX_SLOTS = 16

        /** Stands in for the tracking id of an adopted touch, which was never reported. */
        private const val ADOPTED_TRACKING_ID = Int.MAX_VALUE
    }
}
