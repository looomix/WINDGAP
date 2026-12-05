package com.looomix.windgap.core

/**
 * The mihomo release compiled into libwg. Kept as a constant so the About page
 * can show it without dragging the 171 MB bridge library into the UI process
 * just to read a string; [com.looomix.windgap.KernelVersionTest] fails the build
 * if this drifts from android/bridge/go.mod.
 */
const val KERNEL_VERSION = "1.19.34"
