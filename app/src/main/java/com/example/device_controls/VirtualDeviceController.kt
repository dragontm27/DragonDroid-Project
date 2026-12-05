package com.example.device_controls

import com.example.virtualization_engine.VirtualizationEngine

object GuestKeyCodes {
    // X11 keysyms used by RFB KeyEvent
    const val POWER = 0x1008FF2A // XF86PowerOff
    const val VOLUME_UP = 0x1008FF13 // XF86AudioRaiseVolume
    const val VOLUME_DOWN = 0x1008FF11 // XF86AudioLowerVolume
}

class VirtualDeviceController(
    private val engine: VirtualizationEngine
) {
    suspend fun tapPower() {
        engine.sendHardwareKey(GuestKeyCodes.POWER, true)
        engine.sendHardwareKey(GuestKeyCodes.POWER, false)
    }

    suspend fun longPressPower(pressed: Boolean) {
        engine.sendHardwareKey(GuestKeyCodes.POWER, pressed)
    }

    suspend fun tapVolumeUp() {
        engine.sendHardwareKey(GuestKeyCodes.VOLUME_UP, true)
        engine.sendHardwareKey(GuestKeyCodes.VOLUME_UP, false)
    }

    suspend fun tapVolumeDown() {
        engine.sendHardwareKey(GuestKeyCodes.VOLUME_DOWN, true)
        engine.sendHardwareKey(GuestKeyCodes.VOLUME_DOWN, false)
    }

    suspend fun sendTouch(xNorm: Float, yNorm: Float, pressed: Boolean) {
        engine.sendTouchEvent(xNorm, yNorm, pressed)
    }
}
