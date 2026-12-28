package android.content.pm

/** Which way of drawing there is, the desktop's map engine finds out by itself. */
object PackageManager { const val FEATURE_VULKAN_HARDWARE_VERSION = "vulkan"; fun hasSystemFeature(name: String, version: Int) = true }
