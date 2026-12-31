// API compatibility helpers for NPU Forge integration in Masa Ai.
package com.masaai.app.npuforge

import android.os.Build

internal fun socModelCompat(): String =
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) Build.SOC_MODEL else Build.HARDWARE
