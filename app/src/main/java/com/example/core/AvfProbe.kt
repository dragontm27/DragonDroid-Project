package com.example.core

import android.content.Context
import android.content.pm.PackageManager

/** Reports whether Android Virtualization Framework is reachable from this (non-privileged) app. */
object AvfProbe {
    private const val MANAGE = "android.permission.MANAGE_VIRTUAL_MACHINE"
    private const val CUSTOM = "android.permission.USE_CUSTOM_VIRTUAL_MACHINE"

    @Suppress("UNCHECKED_CAST")
    fun describe(context: Context): String {
        val api = runCatching {
            val c = Class.forName("android.system.virtualmachine.VirtualMachineManager")
            val m = context.getSystemService(c as Class<Any>)
            if (m == null) {
                "service missing"
            } else {
                val caps = (c.getMethod("getCapabilities").invoke(m) as? Int) ?: -1
                "service present, capabilities=$caps (protected=${(caps and 1) != 0}, non-protected=${(caps and 2) != 0})"
            }
        }.getOrElse { "blocked (${it.javaClass.simpleName})" }
        fun granted(p: String) =
            context.checkSelfPermission(p) == PackageManager.PERMISSION_GRANTED
        return "$api; MANAGE_VIRTUAL_MACHINE=${granted(MANAGE)}; USE_CUSTOM_VIRTUAL_MACHINE=${granted(CUSTOM)}"
    }
}
